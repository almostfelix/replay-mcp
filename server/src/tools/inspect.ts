import type { McpServer } from '@modelcontextprotocol/server';
import { z } from 'zod';
import { findDwellClusters, trackLength } from '../locations.js';
import { ReplayMcpError } from '../errors.js';
import { formatDuration, formatTime } from '../time/time.js';
import { requireReplay, type AppContext } from './context.js';
import {
  AmbiguousRecordingPlayerError,
  autoStep,
  getTrack,
  resolveEntity,
  resolveRecordingPlayer,
  type ResolvedEntity,
} from './tracks.js';
import {
  fmtNum,
  fmtPose,
  fmtStatus,
  fmtVec,
  optionalTime,
  safe,
  textResult,
  TimeArg,
} from './util.js';

const READ_ONLY = { readOnlyHint: true, openWorldHint: false } as const;

export function registerInspectTools(server: McpServer, ctx: AppContext): void {
  server.registerTool(
    'list_replays',
    {
      title: 'List replays',
      description:
        'List the Replay Mod recordings (.mcpr) available in Minecraft, with duration, date, server and players. ' +
        'Use the `name` with open_replay.',
      inputSchema: z.object({}),
      annotations: READ_ONLY,
    },
    safe(async () => {
      const { replays } = await ctx.bridge.call('replays.list');
      if (replays.length === 0) {
        return textResult(
          'No replays found. Record one with Replay Mod first (it records automatically when enabled), then retry.',
        );
      }
      const sorted = [...replays].sort((a, b) => b.date.localeCompare(a.date));
      const lines = sorted.map((r) => {
        const players = r.players.length ? ` · players: ${r.players.join(', ')}` : '';
        const size = `${(r.sizeBytes / 1_048_576).toFixed(1)} MB`;
        return `- ${r.name} — ${formatTime(r.durationMs)} · ${r.date} · ${r.serverName} · MC ${r.mcVersion} · ${size}${players}`;
      });
      return textResult(`${replays.length} replay(s), newest first:\n${lines.join('\n')}`);
    }),
  );

  server.registerTool(
    'open_replay',
    {
      title: 'Open replay',
      description:
        'Open a replay in the Replay Mod viewer by name (from list_replays). Closes any open replay first. ' +
        'Takes a few seconds to tens of seconds while the world loads.',
      inputSchema: z.object({
        name: z.string().min(1).describe('Replay name exactly as listed by list_replays.'),
      }),
      annotations: { openWorldHint: false },
    },
    safe(async ({ name }) => {
      const status = await ctx.bridge.call('replay.open', { name });
      return textResult(
        `${fmtStatus(status)}\n\nNext: find_locations to find places such as the player's base, or seek + screenshot to look around.`,
      );
    }),
  );

  server.registerTool(
    'close_replay',
    {
      title: 'Close replay',
      description:
        'Close the open replay and return to the main menu. The timeline is saved by Replay Mod.',
      inputSchema: z.object({}),
      annotations: { openWorldHint: false },
    },
    safe(async () => textResult(fmtStatus(await ctx.bridge.call('replay.close')))),
  );

  server.registerTool(
    'get_status',
    {
      title: 'Get status',
      description:
        'Current state: open replay, replay time, playback speed, camera pose, timeline size and render progress.',
      inputSchema: z.object({}),
      annotations: READ_ONLY,
    },
    safe(async () => textResult(fmtStatus(await ctx.bridge.call('status')))),
  );

  server.registerTool(
    'find_locations',
    {
      title: 'Find locations',
      description:
        'Find notable places in the open replay so phrases like "my base" or "the farm" can be turned into coordinates. ' +
        'Returns: Replay Mod markers (named keyframes the user placed), the places where the recording player spent the most time ' +
        '(ranked by dwell time; the top one is usually their base/home), where the recording started, and other players present at the current time. ' +
        'Also lists custom-named entities (name tags, labelled armor stands) present at the current time. ' +
        'Singleplayer recordings do not name the recording player; it is then taken to be the only player in the replay. ' +
        'If several players are present the result lists them: ask the user which one they are. ' +
        'The first call per replay can take tens of seconds while Replay Mod indexes entity positions. ' +
        'If the result is ambiguous, ask the user or take screenshots of the candidates.',
      inputSchema: z.object({
        query: z
          .string()
          .optional()
          .describe('Optional text to match against marker names, e.g. "base", "farm".'),
        include_track: z
          .boolean()
          .default(true)
          .describe(
            "Analyse the recording player's movement for dwell spots (slower on first call).",
          ),
      }),
      annotations: READ_ONLY,
    },
    safe(async ({ query, include_track }) => {
      const status = await requireReplay(ctx);
      const replay = status.replay;
      const sections: string[] = [];

      const { markers } = await ctx.bridge.call('world.markers');
      const q = query?.trim().toLowerCase();
      const matching = q ? markers.filter((m) => m.name?.toLowerCase().includes(q)) : markers;
      if (markers.length === 0) {
        sections.push('Markers: none in this replay.');
      } else {
        const shown = (matching.length ? matching : markers).slice(0, 30);
        const header =
          q && matching.length === 0
            ? `Markers: none match "${query ?? ''}"; all ${markers.length} markers:`
            : `Markers${q ? ` matching "${query ?? ''}"` : ''} (${shown.length}):`;
        sections.push(
          [
            header,
            ...shown.map(
              (m) =>
                `- ${m.name ?? '(unnamed)'} at ${formatTime(m.replayMs)}${m.pose ? ` · camera ${fmtPose(m.pose)}` : ''}`,
            ),
          ].join('\n'),
        );
      }

      let recorder: ResolvedEntity | undefined;
      try {
        recorder = await resolveRecordingPlayer(ctx, status);
      } catch (error) {
        if (error instanceof AmbiguousRecordingPlayerError) {
          sections.push(
            `Recording player: unknown. ${error.message} Ask the user which one they are; ` +
              'then use get_player_path with that name to find where they spent their time.',
          );
        } else if (error instanceof ReplayMcpError) {
          sections.push(`Recording player: not found (${error.message}).`);
        } else {
          throw error;
        }
      }
      if (recorder)
        sections.push(`Recording player: ${recorder.label}, entity id ${recorder.entityId}.`);

      if (include_track && recorder) {
        const points = await getTrack(
          ctx,
          replay.name,
          recorder.entityId,
          0,
          replay.durationMs,
          autoStep(replay.durationMs),
        );
        if (points.length === 0) {
          sections.push('Recording player: no positions tracked.');
        } else {
          const clusters = findDwellClusters(points, { limit: 5 });
          const lines = clusters.map((c, i) => {
            const size = Math.max(c.extent.maxX - c.extent.minX, c.extent.maxZ - c.extent.minZ);
            return `${i + 1}. ${fmtVec(c.center)} — ${formatDuration(c.dwellMs)} (${(c.share * 100).toFixed(0)}% of the replay), ${c.visits} visit(s), first ${formatTime(c.firstMs)}, last ${formatTime(c.lastMs)}, spread ~${fmtNum(size, 0)} blocks`;
          });
          const first = points[0];
          const last = points.at(-1);
          sections.push(
            [
              'Where the recording player spent the most time (likely base/home first):',
              ...lines,
              first ? `Start of recording: ${fmtVec(first)} at ${formatTime(first.replayMs)}` : '',
              last ? `End of recording: ${fmtVec(last)} at ${formatTime(last.replayMs)}` : '',
              `Total distance travelled: ${fmtNum(trackLength(points), 0)} blocks.`,
            ]
              .filter(Boolean)
              .join('\n'),
          );
        }
      }

      const { entities: everything } = await ctx.bridge.call('world.entities', {
        radius: 100_000,
        limit: 1000,
      });
      const entities = everything.filter((e) => e.type === 'minecraft:player');
      const others = entities.filter((e) => e.id !== recorder?.entityId);
      // Custom-named entities (name tags, labelled armor stands) often mark places.
      const named = everything.filter((e) => e.type !== 'minecraft:player' && e.name).slice(0, 30);
      if (named.length) {
        sections.push(
          [
            `Named entities at ${formatTime(status.replayMs)} (name tags often mark places):`,
            ...named.map(
              (e) =>
                `- "${e.name ?? ''}" (${e.type.replace(/^minecraft:/, '')}, id ${e.id}) at ${fmtVec(e)}`,
            ),
          ].join('\n'),
        );
      }
      sections.push(
        others.length
          ? [
              `Other players at ${formatTime(status.replayMs)}:`,
              ...others.map((e) => `- ${e.name ?? `entity ${e.id}`} (id ${e.id}) at ${fmtVec(e)}`),
            ].join('\n')
          : `Other players at ${formatTime(status.replayMs)}: none.`,
      );

      sections.push(
        "Tip: Y is the player's feet; for an orbit, aim around +2 above that, or use world-level structure height.",
      );
      return textResult(sections.join('\n\n'));
    }),
  );

  server.registerTool(
    'get_player_path',
    {
      title: 'Get player path',
      description:
        "Positions of a player or entity over a replay time range (via Replay Mod's entity tracker). " +
        'Use to find where someone went, when they arrived somewhere, or to plan a follow shot.',
      inputSchema: z.object({
        player: z
          .union([z.string(), z.number().int()])
          .default('me')
          .describe(
            '"me" for the recording player (for singleplayer recordings: the only player in the replay), a player name present at the current time, or an entity id.',
          ),
        from: TimeArg.optional().describe('Start time (default: start of the replay).'),
        to: TimeArg.optional().describe('End time (default: end of the replay).'),
        step: TimeArg.optional().describe('Sampling interval (default: automatic, min 0.25 s).'),
        max_rows: z
          .number()
          .int()
          .min(2)
          .max(200)
          .default(40)
          .describe('Maximum positions listed in the output.'),
      }),
      annotations: READ_ONLY,
    },
    safe(async ({ player, from, to, step, max_rows }) => {
      const status = await requireReplay(ctx);
      const fromMs = optionalTime(from, 'from') ?? 0;
      const toMs = Math.min(
        optionalTime(to, 'to') ?? status.replay.durationMs,
        status.replay.durationMs,
      );
      if (toMs <= fromMs) return textResult('`to` must be after `from`.');
      const entity = await resolveEntity(ctx, status, player);
      const stepMs = optionalTime(step, 'step') ?? autoStep(toMs - fromMs, 500);
      const points = await getTrack(ctx, status.replay.name, entity.entityId, fromMs, toMs, stepMs);
      if (points.length === 0) {
        return textResult(
          `${entity.label} (id ${entity.entityId}) is not present between ${formatTime(fromMs)} and ${formatTime(toMs)}.`,
        );
      }
      const stride = Math.max(1, Math.ceil(points.length / max_rows));
      const rows = points.filter((_, i) => i % stride === 0 || i === points.length - 1);
      const xs = points.map((p) => p.x);
      const zs = points.map((p) => p.z);
      const ys = points.map((p) => p.y);
      const header = [
        `${entity.label} (id ${entity.entityId}): ${points.length} positions ${formatTime(points[0]?.replayMs ?? fromMs)}–${formatTime(points.at(-1)?.replayMs ?? toMs)}`,
        `Distance travelled: ${fmtNum(trackLength(points), 0)} blocks · x ${fmtNum(Math.min(...xs), 0)}..${fmtNum(Math.max(...xs), 0)}, y ${fmtNum(Math.min(...ys), 0)}..${fmtNum(Math.max(...ys), 0)}, z ${fmtNum(Math.min(...zs), 0)}..${fmtNum(Math.max(...zs), 0)}`,
        'time · x y z · yaw',
      ];
      const body = rows.map(
        (p) =>
          `${formatTime(p.replayMs)} · ${fmtNum(p.x)} ${fmtNum(p.y)} ${fmtNum(p.z)} · ${fmtNum(p.yaw, 0)}`,
      );
      return textResult([...header, ...body].join('\n'));
    }),
  );
}
