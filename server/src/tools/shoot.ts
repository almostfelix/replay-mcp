import type { CallToolResult, ContentBlock, McpServer } from '@modelcontextprotocol/server';
import { z } from 'zod';
import type { Pose, ScreenshotAt, Status, Timeline } from '../bridge/types.js';
import { BridgeUnavailableError, UserInputError } from '../errors.js';
import { composeContactSheet } from '../image/contactSheet.js';
import { ORBIT_PACE_DEG_PER_S, planShot, type AimedPoint, type ShotSpec } from '../shots/shots.js';
import { samplePose, sampleReplayMs, timelineDuration } from '../shots/spline.js';
import { analyzeTimeline, validateTimeline, type TimelineAnalysis } from '../shots/validate.js';
import { formatTime } from '../time/time.js';
import { asOpenStatus, tryStatus, type AppContext, type StoredPlan } from './context.js';
import { getTrack, resolveEntity } from './tracks.js';
import {
  fmtNum,
  fmtPose,
  optionalTime,
  PoseArg,
  safe,
  textResult,
  time,
  TimeArg,
  Vec3Arg,
} from './util.js';

const SHOT_TYPES = ['orbit', 'dolly', 'flyover', 'crane', 'follow', 'static', 'reveal'] as const;
const EASINGS = ['linear', 'ease-in', 'ease-out', 'ease-in-out'] as const;

export const PlanShotInput = z.object({
  type: z
    .enum(SHOT_TYPES)
    .describe(
      'orbit: circle around `target`. dolly: straight move `start`→`end` (optionally looking at `look_at`). ' +
        'flyover: fly `start`→`end` looking forward and down. crane: vertical move from `position` by `rise`. ' +
        'follow: chase `entity` from behind. static: fixed camera at `position`. reveal: start close to `target`, pull back and rise.',
    ),
  from: TimeArg.describe('Replay time where the shot starts, e.g. "2:10".'),
  to: TimeArg.optional().describe(
    'Replay time where the shot ends, e.g. "2:25". Omit to freeze time (then give video_duration).',
  ),
  speed: z
    .number()
    .positive()
    .optional()
    .describe(
      'Replay speed during the shot: 0.5 = slow motion, 2 = double speed. Default 1 (video length = replay span).',
    ),
  video_duration: TimeArg.optional().describe('Exact output length; overrides `speed`.'),
  target: Vec3Arg.optional().describe(
    'orbit: the center to circle. reveal: what to reveal. Others: used as look_at if look_at is missing.',
  ),
  look_at: Vec3Arg.optional().describe(
    'dolly/flyover/crane/static: keep the camera pointed at this point.',
  ),
  radius: z
    .number()
    .positive()
    .optional()
    .describe('orbit: distance from target in blocks (default 24).'),
  height: z
    .number()
    .optional()
    .describe(
      'orbit/reveal: camera height above target.y (orbit default 8, reveal default 1 at start).',
    ),
  end_radius: z
    .number()
    .positive()
    .optional()
    .describe('orbit: radius at the end (spiral in/out).'),
  end_height: z
    .number()
    .optional()
    .describe(
      'orbit/reveal: height above target at the end (orbit: spiral up/down; reveal default 0.6 × end_distance).',
    ),
  degrees: z
    .number()
    .positive()
    .optional()
    .describe('orbit: total rotation (default from `pace`, else 360).'),
  pace: z
    .enum(['very-slow', 'slow', 'medium', 'fast'])
    .optional()
    .describe(
      `orbit: rotation speed when degrees is not given (${Object.entries(ORBIT_PACE_DEG_PER_S)
        .map(([k, v]) => `${k} ${v}°/s`)
        .join(', ')}). Use for words like "slow orbit".`,
    ),
  direction: z
    .enum(['cw', 'ccw'])
    .optional()
    .describe('orbit: clockwise or counter-clockwise seen from above (default ccw).'),
  start_angle: z
    .number()
    .optional()
    .describe(
      'orbit/reveal: compass bearing of the camera from the target at the start, in Minecraft yaw degrees: 0 = camera south of target, 90 = west, 180 = north, 270 = east. Default 0.',
    ),
  sweep: z
    .number()
    .optional()
    .describe('reveal: sideways rotation in degrees while pulling back (default 0).'),
  look_at_height: z
    .number()
    .optional()
    .describe(
      "orbit: aim this many blocks above target.y (default 0). follow: above the entity's feet (default 1.6).",
    ),
  start: PoseArg.optional().describe('dolly/flyover: start position (dolly: optional yaw/pitch).'),
  end: PoseArg.optional().describe('dolly/flyover: end position (dolly: optional yaw/pitch).'),
  altitude: z.number().optional().describe('flyover: fly at this Y (overrides start/end y).'),
  tilt: z
    .number()
    .min(-90)
    .max(90)
    .optional()
    .describe('flyover: degrees to look down from the travel direction (default 30).'),
  position: PoseArg.optional().describe(
    'crane: start position. static: camera position (yaw/pitch used when no look_at).',
  ),
  rise: z.number().optional().describe('crane: blocks to move up (negative = down).'),
  pitch_start: z
    .number()
    .min(-90)
    .max(90)
    .optional()
    .describe('crane without look_at: pitch at the start.'),
  pitch_end: z
    .number()
    .min(-90)
    .max(90)
    .optional()
    .describe('crane without look_at: pitch at the end.'),
  entity: z
    .union([z.string(), z.number().int()])
    .optional()
    .describe(
      'follow: "me" (the recording player; for singleplayer recordings the only player in the replay), a player name present now, or an entity id.',
    ),
  distance: z
    .number()
    .positive()
    .optional()
    .describe('follow: blocks behind the entity (default 6).'),
  follow_height: z
    .number()
    .optional()
    .describe('follow: camera height above the entity (default 3).'),
  angle: z
    .number()
    .optional()
    .describe(
      'follow: angle around the entity relative to its heading: 0 behind, 90/-90 sides, 180 in front.',
    ),
  smoothing: TimeArg.optional().describe(
    'follow: smoothing window for the entity path (default 1.5s).',
  ),
  max_turn_rate: z
    .number()
    .positive()
    .optional()
    .describe(
      'follow: fastest the camera may swing around the entity when it changes direction, in degrees per second of video (default 45; lower = calmer).',
    ),
  start_distance: z
    .number()
    .positive()
    .optional()
    .describe('reveal: starting distance from target (default 4).'),
  end_distance: z
    .number()
    .positive()
    .optional()
    .describe('reveal: final distance from target (default 40).'),
  easing: z
    .enum(EASINGS)
    .optional()
    .describe('Speed curve of the camera move (orbit/flyover default linear, others ease-in-out).'),
  interpolator: z
    .enum(['catmull-rom', 'linear'])
    .optional()
    .describe('Camera path interpolation (default catmull-rom = smooth).'),
  check_terrain: z
    .boolean()
    .default(true)
    .describe('Warn if the path passes through solid blocks (needs Minecraft).'),
});
export type PlanShotArgs = z.infer<typeof PlanShotInput>;

function need<T>(value: T | undefined, what: string, type: string): T {
  if (value === undefined) throw new UserInputError(`A ${type} shot needs \`${what}\`.`);
  return value;
}

function aimed(p: z.infer<typeof PoseArg>): AimedPoint {
  return { x: p.x, y: p.y, z: p.z, yaw: p.yaw, pitch: p.pitch };
}

/** Turn tool arguments into a shot spec (fetching the entity track for follow shots). */
async function buildSpec(
  args: PlanShotArgs,
  ctx: AppContext,
  status: Status | undefined,
): Promise<ShotSpec> {
  const lookAt = args.look_at ?? args.target;
  switch (args.type) {
    case 'orbit':
      return {
        type: 'orbit',
        center: need(args.target, 'target', 'orbit'),
        radius: args.radius,
        height: args.height,
        endRadius: args.end_radius,
        endHeight: args.end_height,
        degrees: args.degrees,
        pace: args.pace,
        direction: args.direction,
        startAngle: args.start_angle,
        lookAtHeight: args.look_at_height,
        easing: args.easing,
      };
    case 'dolly':
      return {
        type: 'dolly',
        start: aimed(need(args.start, 'start', 'dolly')),
        end: aimed(need(args.end, 'end', 'dolly')),
        lookAt,
        easing: args.easing,
      };
    case 'flyover':
      return {
        type: 'flyover',
        start: need(args.start, 'start', 'flyover'),
        end: need(args.end, 'end', 'flyover'),
        altitude: args.altitude,
        tilt: args.tilt,
        lookAt,
        easing: args.easing,
      };
    case 'crane': {
      const position = need(args.position, 'position', 'crane');
      return {
        type: 'crane',
        position,
        rise: need(args.rise, 'rise', 'crane'),
        lookAt,
        yaw: position.yaw,
        pitchStart: args.pitch_start ?? position.pitch,
        pitchEnd: args.pitch_end,
        easing: args.easing,
      };
    }
    case 'static': {
      const position = need(args.position, 'position', 'static');
      return { type: 'static', position, lookAt, yaw: position.yaw, pitch: position.pitch };
    }
    case 'reveal':
      return {
        type: 'reveal',
        target: need(args.target, 'target', 'reveal'),
        startDistance: args.start_distance,
        endDistance: args.end_distance,
        startHeight: args.height,
        endHeight: args.end_height,
        bearing: args.start_angle,
        sweep: args.sweep,
        easing: args.easing,
      };
    case 'follow': {
      if (!status)
        throw new BridgeUnavailableError('a follow shot needs the entity path from Minecraft.');
      const open = asOpenStatus(status);
      if (!open)
        throw new UserInputError('Open a replay first (follow shots read entity positions).');
      const replay = open.replay;
      const entity = await resolveEntity(ctx, open, args.entity ?? 'me');
      const fromMs = time(args.from, 'from');
      const toMs = optionalTime(args.to, 'to') ?? fromMs;
      const track = await getTrack(ctx, replay.name, entity.entityId, fromMs, toMs, 250);
      return {
        type: 'follow',
        track,
        label: entity.label,
        distance: args.distance,
        height: args.follow_height,
        angle: args.angle,
        lookAtHeight: args.look_at_height,
        smoothingMs: optionalTime(args.smoothing, 'smoothing'),
        maxTurnRate: args.max_turn_rate,
      };
    }
  }
}

/** Sample the path and ask Minecraft which positions are inside solid blocks. */
async function terrainWarnings(ctx: AppContext, analysis: TimelineAnalysis): Promise<string[]> {
  const stride = Math.max(1, Math.ceil(analysis.samples.length / 256));
  const samples = analysis.samples.filter((_, i) => i % stride === 0);
  const { solid } = await ctx.bridge.call('world.solid', {
    points: samples.map((s) => [s.pose.x, s.pose.y + 0.1, s.pose.z] as [number, number, number]),
  });
  const hits = samples.filter((_, i) => solid[i] === true);
  const first = hits[0];
  if (!first) return [];
  const pct = Math.round((100 * hits.length) / samples.length);
  return [
    `Camera is inside solid blocks for ~${pct}% of the path (first at video ${formatTime(first.videoMs)}, ${fmtPose(first.pose)}). ` +
      'Raise the height, change the radius/bearing, or pick other points. (Checked against blocks at the current replay time.)',
  ];
}

export function summarizeAnalysis(a: TimelineAnalysis): string {
  return [
    `Keyframes: ${a.positionKeyframes} position, ${a.timeKeyframes} time · video ${formatTime(a.durationVideoMs)} · replay ${formatTime(a.replayFromMs)}–${formatTime(a.replayToMs)}`,
    `Path: ${fmtNum(a.pathLength)} blocks · max speed ${fmtNum(a.maxSpeed)} blocks/s · max turn ${fmtNum(a.maxYawRate, 0)}°/s`,
    `Start: ${fmtPose(a.samples[0]?.pose ?? zeroPose())}`,
    `End:   ${fmtPose(a.samples.at(-1)?.pose ?? zeroPose())}`,
  ].join('\n');
}

function zeroPose(): Pose {
  return { x: 0, y: 0, z: 0, yaw: 0, pitch: 0, roll: 0 };
}

function warningsText(warnings: readonly string[]): string {
  return warnings.length
    ? `\nWarnings:\n${warnings.map((w) => `- ${w}`).join('\n')}`
    : '\nNo warnings.';
}

/** Concatenate `next` after `current`, with a short camera transition between them. */
export function appendTimeline(current: Timeline, next: Timeline, transitionMs: number): Timeline {
  if (current.positionKeyframes.length === 0 && current.timeKeyframes.length === 0) return next;
  const offset = timelineDuration(current) + Math.max(1, Math.round(transitionMs));
  return {
    interpolator: next.interpolator,
    alpha: next.alpha,
    positionKeyframes: [
      ...current.positionKeyframes,
      ...next.positionKeyframes.map((k) => ({ ...k, videoMs: k.videoMs + offset })),
    ],
    timeKeyframes: [
      ...current.timeKeyframes,
      ...next.timeKeyframes.map((k) => ({ ...k, videoMs: k.videoMs + offset })),
    ],
  };
}

interface PreviewSample {
  videoMs: number;
  replayMs: number;
  at: ScreenshotAt;
}

function evenlySpaced(durationMs: number, count: number): number[] {
  if (count <= 1) return [0];
  // Stay 1 ms inside the end so the last frame is on the path, not after it.
  return Array.from({ length: count }, (_, i) =>
    Math.round((i * Math.max(0, durationMs - 1)) / (count - 1)),
  );
}

/** Capture screenshots and compose them into a labelled contact sheet. */
async function contactSheet(
  ctx: AppContext,
  samples: readonly PreviewSample[],
  cellWidth: number,
  title: string,
): Promise<CallToolResult> {
  const cellHeight = Math.round((cellWidth * 9) / 16 / 2) * 2;
  const shots: { jpeg: Buffer; label: string; sample: PreviewSample; pose: Pose }[] = [];
  for (const [i, sample] of samples.entries()) {
    const shot = await ctx.bridge.call('screenshot', {
      width: cellWidth,
      height: cellHeight,
      format: 'jpeg',
      quality: 0.85,
      at: sample.at,
    });
    shots.push({
      jpeg: Buffer.from(shot.base64, 'base64'),
      label: `#${i + 1} V${formatTime(sample.videoMs).replace(/\.\d+$/, '')} R${formatTime(shot.replayMs).replace(/\.\d+$/, '')}`,
      sample,
      pose: shot.pose,
    });
  }
  const legend = shots.map(
    (s, i) =>
      `#${i + 1} video ${formatTime(s.sample.videoMs)} · replay ${formatTime(s.sample.replayMs)} · ${fmtPose(s.pose)}`,
  );
  const text = `${title}\n${legend.join('\n')}\nLabels: V = video time, R = replay time.`;

  let images: ContentBlock[];
  try {
    const sheet = composeContactSheet(
      shots.map((s) => ({ jpeg: s.jpeg, label: s.label })),
      { cellWidth, quality: 80 },
    );
    images = [{ type: 'image', data: sheet.toString('base64'), mimeType: 'image/jpeg' }];
  } catch {
    // Fall back to separate frames if decoding/composing fails (e.g. unexpected image format).
    images = shots.map((s) => ({
      type: 'image',
      data: s.jpeg.toString('base64'),
      mimeType: 'image/jpeg',
    }));
  }
  return textResult(text, images);
}

export function registerShootTools(server: McpServer, ctx: AppContext): void {
  server.registerTool(
    'plan_shot',
    {
      title: 'Plan a camera shot',
      description:
        'Main entry point for cinematography. Builds a camera path for a high-level shot (orbit, dolly, flyover, crane, follow, static, reveal) ' +
        'over a replay time range, WITHOUT applying it. Returns a plan id plus a summary: keyframe count, durations, path length, max camera speed and warnings ' +
        '(e.g. camera inside blocks, too fast, radius too large). ' +
        'Typical flow: resolve coordinates (find_locations / get_player_path) → plan_shot → preview_shot(plan_id) → adjust and re-plan → apply_shot → render. ' +
        'Example "slow orbit around my base from 2:10 to 2:25": {type:"orbit", target:{x,y,z of base}, from:"2:10", to:"2:25", pace:"slow"}. ' +
        'Coordinates: +X east, +Z south, Y up. Default timing is real time (video length = to − from).',
      inputSchema: PlanShotInput,
      annotations: { readOnlyHint: true, openWorldHint: false },
    },
    safe(async (args) => {
      const status = await tryStatus(ctx);
      const spec = await buildSpec(args, ctx, status);
      const shot = planShot(
        spec,
        {
          fromMs: time(args.from, 'from'),
          toMs: optionalTime(args.to, 'to'),
          speed: args.speed,
          videoDurationMs: optionalTime(args.video_duration, 'video_duration'),
        },
        { interpolator: args.interpolator, replayDurationMs: status?.replay?.durationMs },
      );
      const problems = validateTimeline(shot.timeline, status?.replay?.durationMs);
      if (problems.length) {
        throw new UserInputError(`The planned timeline is invalid:\n- ${problems.join('\n- ')}`);
      }
      const analysis = analyzeTimeline(shot.timeline);
      const warnings = [...shot.warnings, ...analysis.warnings];
      if (!status) {
        warnings.push(
          'Minecraft is not connected, so the replay length and terrain were not checked.',
        );
      } else if (!status.replay) {
        warnings.push('No replay is open, so the replay length and terrain were not checked.');
      } else if (args.check_terrain) {
        warnings.push(...(await terrainWarnings(ctx, analysis)));
      }
      const plan = ctx.plans.add({
        type: args.type,
        replayName: status?.replay?.name,
        shot,
        analysis,
        warnings,
      });
      return textResult(
        [
          `Plan ${plan.id} (${args.type}, not applied yet)`,
          shot.description,
          summarizeAnalysis(analysis),
        ].join('\n') +
          warningsText(warnings) +
          `\nNext: preview_shot {plan_id:"${plan.id}"} to check framing, then apply_shot {plan_id:"${plan.id}"}.`,
      );
    }),
  );

  server.registerTool(
    'apply_shot',
    {
      title: 'Apply a planned shot',
      description:
        'Write a planned shot into the Replay Mod timeline (camera path + time keyframes). mode "replace" (default) replaces the timeline; ' +
        '"append" adds the shot after the existing timeline with a short transition. The previous timeline can be restored with undo_timeline.',
      inputSchema: z.object({
        plan_id: z.string().describe('Plan id from plan_shot, e.g. "p1".'),
        mode: z.enum(['replace', 'append']).default('replace'),
        transition: TimeArg.optional().describe(
          'append only: camera travel time between the shots (default 1s).',
        ),
      }),
      annotations: { destructiveHint: false, openWorldHint: false },
    },
    safe(async ({ plan_id, mode, transition }) => {
      const plan = ctx.plans.get(plan_id);
      let timeline = plan.shot.timeline;
      if (mode === 'append') {
        const current = await ctx.bridge.call('timeline.get');
        timeline = appendTimeline(
          current,
          timeline,
          optionalTime(transition, 'transition') ?? 1000,
        );
      }
      const status = await ctx.bridge.call('status');
      if (plan.replayName && status.replay && status.replay.name !== plan.replayName) {
        throw new UserInputError(
          `Plan ${plan.id} was made for replay "${plan.replayName}", but "${status.replay.name}" is open. Re-plan for this replay.`,
        );
      }
      const problems = validateTimeline(timeline, status.replay?.durationMs);
      if (problems.length)
        throw new UserInputError(`Timeline is invalid:\n- ${problems.join('\n- ')}`);
      const result = await ctx.bridge.call('timeline.set', { timeline });
      return textResult(
        `Applied plan ${plan.id} (${mode}). Timeline is now ${formatTime(result.durationVideoMs)} of video with ` +
          `${timeline.positionKeyframes.length} position and ${timeline.timeKeyframes.length} time keyframes.\n` +
          'Next: preview_shot (no plan_id) to verify in-game, play_preview to show the user, or render.',
      );
    }),
  );

  server.registerTool(
    'preview_shot',
    {
      title: 'Preview a shot as a contact sheet',
      description:
        'Check your work visually: takes screenshots at evenly spaced moments along a shot and returns them as one labelled contact-sheet image ' +
        '(V = video time, R = replay time) plus the camera pose of each frame. With plan_id it previews a plan that is not applied yet; ' +
        'without it previews the current timeline. Each frame seeks the replay, so this takes a few seconds per frame.',
      inputSchema: z.object({
        plan_id: z
          .string()
          .optional()
          .describe('Plan to preview; omit to preview the applied timeline.'),
        samples: z
          .number()
          .int()
          .min(1)
          .max(12)
          .default(6)
          .describe('Number of frames (default 6).'),
        width: z
          .number()
          .int()
          .min(160)
          .max(960)
          .default(480)
          .describe('Width of each frame in pixels (default 480).'),
      }),
      annotations: { readOnlyHint: true, openWorldHint: false },
    },
    safe(async ({ plan_id, samples, width }) => {
      let previews: PreviewSample[];
      let title: string;
      if (plan_id !== undefined) {
        const plan: StoredPlan = ctx.plans.get(plan_id);
        const tl = plan.shot.timeline;
        previews = evenlySpaced(timelineDuration(tl), samples).map((videoMs) => {
          const replayMs = Math.round(sampleReplayMs(tl.timeKeyframes, videoMs));
          const pose = samplePose(tl.positionKeyframes, tl.interpolator, videoMs);
          return { videoMs, replayMs, at: { replayMs, pose } };
        });
        title = `Preview of plan ${plan.id} (${plan.type}, not applied): ${samples} frame(s).`;
      } else {
        const tl = await ctx.bridge.call('timeline.get');
        if (tl.positionKeyframes.length < 2 || tl.timeKeyframes.length < 2) {
          throw new UserInputError(
            'The timeline is empty or incomplete. Pass plan_id to preview a plan, or apply_shot first.',
          );
        }
        previews = evenlySpaced(timelineDuration(tl), samples).map((videoMs) => ({
          videoMs,
          replayMs: Math.round(sampleReplayMs(tl.timeKeyframes, videoMs)),
          at: { videoMs },
        }));
        title = `Preview of the applied timeline: ${samples} frame(s).`;
      }
      return contactSheet(ctx, previews, width, title);
    }),
  );

  server.registerTool(
    'play_preview',
    {
      title: 'Play preview in game',
      description:
        'Play the applied camera path in the Minecraft window in real time so the user can watch it. Returns immediately; use stop_preview to stop. ' +
        'You cannot see this playback yourself — use preview_shot for that.',
      inputSchema: z.object({
        from: TimeArg.optional().describe('Video time to start from (default 0).'),
      }),
      annotations: { openWorldHint: false },
    },
    safe(async ({ from }) => {
      const fromVideoMs = optionalTime(from, 'from');
      await ctx.bridge.call('preview.play', fromVideoMs === undefined ? {} : { fromVideoMs });
      return textResult('Preview is playing in the Minecraft window.');
    }),
  );

  server.registerTool(
    'stop_preview',
    {
      title: 'Stop preview',
      description: 'Stop in-game path playback started by play_preview.',
      inputSchema: z.object({}),
      annotations: { openWorldHint: false },
    },
    safe(async () => {
      await ctx.bridge.call('preview.stop');
      return textResult('Preview stopped.');
    }),
  );
}
