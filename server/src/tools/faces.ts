import type { McpServer } from '@modelcontextprotocol/server';
import { z } from 'zod';
import { EXPRESSIONS, type Expression, type Face, type FaceCue } from '../bridge/types.js';
import { UserInputError } from '../errors.js';
import { formatTime } from '../time/time.js';
import { requireReplay, type AppContext } from './context.js';
import { resolvePlayerName, sameName } from './tracks.js';
import { optionalTime, safe, textResult, time, TimeArg } from './util.js';

/** Length of cues that are over by themselves; the others stay until something else is asked for. */
const DEFAULT_LENGTH_MS: Partial<Record<Expression, number>> = {
  blink: 230,
  'wink-left': 450,
  'wink-right': 450,
  talk: 2000,
};

/** x: 1 = the player's own left; y: 1 = down. */
const DIRECTIONS: Record<string, readonly [number, number]> = {
  ahead: [0, 0],
  left: [1, 0],
  right: [-1, 0],
  up: [0, -1],
  down: [0, 1],
  'up-left': [1, -1],
  'up-right': [-1, -1],
  'down-left': [1, 1],
  'down-right': [-1, 1],
};

const CueArg = z.object({
  expression: z.enum(EXPRESSIONS),
  at: TimeArg.describe('Replay time it starts.'),
  until: TimeArg.optional().describe(
    'Replay time it ends. Without until/for, moods, look and closed stay on; blinks and winks end by themselves and talk lasts 2 s.',
  ),
  for: TimeArg.optional().describe('How long it lasts, instead of `until`.'),
  look: z
    .string()
    .optional()
    .describe(
      `For "look": ${Object.keys(DIRECTIONS).join(', ')} (left and right are the player's own), "camera", or a player name to keep looking at.`,
    ),
  strength: z.number().min(0).max(1).default(1).describe('0 = not at all, 1 = fully.'),
});

function describeCue(cue: FaceCue): string {
  let what: string = cue.expression;
  if (cue.lookAt !== undefined) what = `look at ${cue.lookAt}`;
  else if (cue.expression === 'look') {
    const named = Object.entries(DIRECTIONS).find(
      ([, [x, y]]) => x === (cue.lookX ?? 0) && y === (cue.lookY ?? 0),
    );
    what = `look ${named?.[0] ?? `x ${cue.lookX ?? 0} y ${cue.lookY ?? 0}`}`;
  }
  const when =
    cue.toMs === null
      ? `from ${formatTime(cue.fromMs)} on`
      : `${formatTime(cue.fromMs)}–${formatTime(cue.toMs)}`;
  return `${what} ${when}${cue.strength === 1 ? '' : ` (strength ${cue.strength})`}`;
}

function describeFace(face: Face): string {
  const lines = [
    `${face.player} (${face.idle ? 'blinks naturally' : 'no natural blinking'})`,
    ...face.cues.map((c) => `- ${describeCue(c)}`),
  ];
  if (face.found === false)
    lines.push(
      `Warning: ${face.player} wears a skin without a face file, so their face can't move. Dress them (set_skin) in one that list_skins says can make expressions. The skill make-skin-compatible in the Replay MCP repository explains how to make any skin such a one.`,
    );
  return lines.join('\n');
}

export function registerFaceTools(server: McpServer, ctx: AppContext): void {
  /** What the face of `player` does now, and their name as the game knows it. */
  async function current(who: string): Promise<{ name: string; face: Face | undefined }> {
    const status = await requireReplay(ctx);
    const name = await resolvePlayerName(ctx, status, who);
    const { faces } = await ctx.bridge.call('faces.list');
    const face = faces.find((f) => sameName(f.player, name));
    return { name: face?.player ?? name, face };
  }

  async function toCue(arg: z.infer<typeof CueArg>, index: number): Promise<FaceCue> {
    const status = await requireReplay(ctx);
    const where = `cues[${index}]`;
    const fromMs = time(arg.at, `${where}.at`);
    if (fromMs > status.replay.durationMs)
      throw new UserInputError(
        `\`${where}\` starts at ${formatTime(fromMs)}, but the replay ends at ${formatTime(status.replay.durationMs)}.`,
      );
    if (arg.until !== undefined && arg.for !== undefined)
      throw new UserInputError(`\`${where}\`: give either \`until\` or \`for\`.`);
    const length = optionalTime(arg.for, `${where}.for`) ?? DEFAULT_LENGTH_MS[arg.expression];
    const toMs =
      optionalTime(arg.until, `${where}.until`) ?? (length === undefined ? null : fromMs + length);
    if (toMs !== null && toMs <= fromMs)
      throw new UserInputError(`\`${where}\` has to end after it starts.`);
    const cue: FaceCue = { fromMs, toMs, expression: arg.expression, strength: arg.strength };
    if (arg.expression !== 'look') return cue;
    if (arg.look === undefined)
      throw new UserInputError(
        `\`${where}\` needs \`look\`: a direction, "camera" or a player name.`,
      );
    const target = arg.look.trim();
    const direction = DIRECTIONS[target.toLowerCase()];
    if (direction) return { ...cue, lookX: direction[0], lookY: direction[1] };
    const lookAt =
      target.toLowerCase() === 'camera' ? 'camera' : await resolvePlayerName(ctx, status, target);
    return { ...cue, lookAt };
  }

  server.registerTool(
    'set_expressions',
    {
      title: 'Animate a face',
      description:
        "Make a player's face act in the open replay: laugh, sad, angry, surprised, smirk, scared, sleepy or neutral, plus wink, blink, close the eyes, look somewhere, talk. " +
        'Each cue has a replay time. Moods, eyes, lids and mouth combine, so someone can be angry, talk and look at another player at once. ' +
        'It needs a skin with a face file next to it: put one on with set_skin first (list_skins says which can make expressions). ' +
        'Players with cues also blink naturally (`idle`). Works on existing recordings without changing them, in previews, screenshots and renders, and is remembered per replay. ' +
        'Faces are small: use close shots (follow or static, 1.5 to 3 blocks away, at eye height 1.6).',
      inputSchema: z.object({
        player: z.string().min(1).describe('Player name, or "me" for the recording player.'),
        cues: z.array(CueArg).default([]),
        replace: z
          .boolean()
          .default(false)
          .describe('Drop the cues this player already has instead of adding to them.'),
        idle: z.boolean().optional().describe('Blink and glance around naturally (default true).'),
      }),
      annotations: { openWorldHint: false },
    },
    safe(async ({ player, cues, replace, idle }) => {
      const { name, face } = await current(player);
      const added: FaceCue[] = [];
      for (const [i, cue] of cues.entries()) added.push(await toCue(cue, i));
      const { faces } = await ctx.bridge.call('faces.set', {
        player: name,
        idle: idle ?? face?.idle ?? true,
        cues: [...(replace ? [] : (face?.cues ?? [])), ...added].sort(
          (a, b) => a.fromMs - b.fromMs,
        ),
      });
      const result = faces.find((f) => sameName(f.player, name));
      return textResult(result ? describeFace(result) : `${name}'s face stays as it is.`);
    }),
  );

  server.registerTool(
    'clear_expressions',
    {
      title: 'Clear expressions',
      description:
        "Remove what a player's face does: everything (also the natural blinking), or only the cues that start between `from` and `to`.",
      inputSchema: z.object({
        player: z.string().min(1).describe('Player name, or "me" for the recording player.'),
        from: TimeArg.optional(),
        to: TimeArg.optional(),
      }),
      annotations: { destructiveHint: true, openWorldHint: false },
    },
    safe(async (args) => {
      const { name, face } = await current(args.player);
      if (!face) return textResult(`${name}'s face doesn't do anything.`);
      const from = optionalTime(args.from, 'from');
      const to = optionalTime(args.to, 'to');
      const all = from === undefined && to === undefined;
      const kept = face.cues.filter(
        (c) => !all && (c.fromMs < (from ?? 0) || c.fromMs > (to ?? Infinity)),
      );
      await ctx.bridge.call('faces.set', { player: name, idle: !all && face.idle, cues: kept });
      return textResult(
        all
          ? `${name} has the face of the skin again.`
          : `Removed ${face.cues.length - kept.length} of ${face.cues.length} cues of ${name}.`,
      );
    }),
  );

  server.registerTool(
    'list_expressions',
    {
      title: 'List expressions',
      description: "Show what the players' faces do in the open replay, with replay times.",
      inputSchema: z.object({}),
      annotations: { readOnlyHint: true, openWorldHint: false },
    },
    safe(async () => {
      await requireReplay(ctx);
      const { faces } = await ctx.bridge.call('faces.list');
      return textResult(
        faces.length === 0
          ? "Nobody's face does anything yet. Use set_expressions."
          : faces.map(describeFace).join('\n\n'),
      );
    }),
  );
}
