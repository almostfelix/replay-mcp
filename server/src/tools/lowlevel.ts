import type { McpServer } from '@modelcontextprotocol/server';
import { z } from 'zod';
import type { Pose, ScreenshotAt, Timeline } from '../bridge/types.js';
import { UserInputError } from '../errors.js';
import { lookAngles, unwrapYaws } from '../shots/geometry.js';
import { timelineDuration } from '../shots/spline.js';
import { analyzeTimeline, validateTimeline } from '../shots/validate.js';
import { formatTime } from '../time/time.js';
import type { AppContext } from './context.js';
import { summarizeAnalysis } from './shoot.js';
import {
  fmtPose,
  optionalTime,
  PoseArg,
  safe,
  textResult,
  time,
  TimeArg,
  Vec3Arg,
} from './util.js';

const LOCAL = { openWorldHint: false } as const;

/** Compact, readable timeline dump: one line per keyframe plus the JSON. */
export function describeTimeline(tl: Timeline): string {
  if (tl.positionKeyframes.length === 0 && tl.timeKeyframes.length === 0)
    return 'Timeline is empty.';
  const stride = Math.max(1, Math.ceil(tl.positionKeyframes.length / 40));
  const lines = [
    `Timeline: ${tl.interpolator}, ${tl.positionKeyframes.length} position + ${tl.timeKeyframes.length} time keyframes, ${formatTime(timelineDuration(tl))} of video.`,
    'Time keyframes (video → replay):',
    ...tl.timeKeyframes.map((k) => `  ${formatTime(k.videoMs)} → ${formatTime(k.replayMs)}`),
    'Position keyframes (video · pose):',
    ...tl.positionKeyframes
      .filter((_, i) => i % stride === 0 || i === tl.positionKeyframes.length - 1)
      .map(
        (k) =>
          `  ${formatTime(k.videoMs)} · ${fmtPose(k)}${k.spectate !== null ? ` · spectate ${k.spectate}` : ''}`,
      ),
  ];
  if (stride > 1)
    lines.push(`  (showing every ${stride}th position keyframe; use json:true for all)`);
  return lines.join('\n');
}

const KeyframeArg = z.object({
  video: TimeArg.describe('Video time of this keyframe.'),
  x: z.number(),
  y: z.number(),
  z: z.number(),
  yaw: z.number(),
  pitch: z.number().min(-90).max(90),
  roll: z.number().default(0),
  spectate: z
    .number()
    .int()
    .nullable()
    .default(null)
    .describe('Entity id to spectate at this keyframe, or null.'),
});

const TimeKeyframeArg = z.object({
  video: TimeArg.describe('Video time.'),
  replay: TimeArg.describe('Replay time shown at that video time.'),
});

export function registerLowLevelTools(server: McpServer, ctx: AppContext): void {
  server.registerTool(
    'seek',
    {
      title: 'Seek',
      description:
        'Jump the replay to a time. Seeking backwards restarts the replay internally and can take several seconds. The camera stays where it is. ' +
        'Playback may be left paused afterwards; the result says whether it is.',
      inputSchema: z.object({ time: TimeArg }),
      annotations: LOCAL,
    },
    safe(async (args) => {
      const { replayMs } = await ctx.bridge.call('time.seek', {
        replayMs: time(args.time, 'time'),
      });
      // Replay Mod may leave playback paused after a jump (PROTOCOL.md): report what it did.
      const { paused, speed } = await ctx.bridge.call('status');
      const playback =
        paused === true
          ? 'Playback is paused (use set_speed to play).'
          : paused === false
            ? `Playback is running at speed ${speed ?? 1}.`
            : '';
      return textResult(`Replay is at ${formatTime(replayMs)}. ${playback}`.trim());
    }),
  );

  server.registerTool(
    'set_speed',
    {
      title: 'Set playback speed',
      description:
        'Set replay playback speed for live viewing: 0 pauses, 1 is real time, up to 16.',
      inputSchema: z.object({ speed: z.number().min(0).max(16) }),
      annotations: LOCAL,
    },
    safe(async ({ speed }) => {
      const r = await ctx.bridge.call('time.setSpeed', { speed });
      return textResult(r.paused ? 'Playback paused.' : `Playback speed ${r.speed}x.`);
    }),
  );

  server.registerTool(
    'set_camera',
    {
      title: 'Set camera',
      description:
        'Move the free camera to a position. yaw/pitch/roll default to the current values. Stops spectating. ' +
        'Yaw: 0 = south (+Z), 90 = west, 180 = north, -90 = east. Pitch: positive looks down.',
      inputSchema: z.object({
        x: z.number(),
        y: z.number(),
        z: z.number(),
        yaw: z.number().optional(),
        pitch: z.number().min(-90).max(90).optional(),
        roll: z.number().optional(),
      }),
      annotations: LOCAL,
    },
    safe(async ({ x, y, z: zz, yaw, pitch, roll }) => {
      const needCurrent = yaw === undefined || pitch === undefined || roll === undefined;
      const current = needCurrent ? await ctx.bridge.call('camera.get') : undefined;
      const pose: Pose = {
        x,
        y,
        z: zz,
        yaw: yaw ?? current?.yaw ?? 0,
        pitch: pitch ?? current?.pitch ?? 0,
        roll: roll ?? current?.roll ?? 0,
      };
      const result = await ctx.bridge.call('camera.set', { pose });
      return textResult(`Camera: ${fmtPose(result)}`);
    }),
  );

  server.registerTool(
    'look_at',
    {
      title: 'Point camera at',
      description:
        'Turn the camera to look at a point. Optionally move it first with `from`. Handy before screenshot.',
      inputSchema: z.object({
        target: Vec3Arg,
        from: Vec3Arg.optional().describe('Camera position (default: keep the current position).'),
      }),
      annotations: LOCAL,
    },
    safe(async ({ target, from }) => {
      const current = await ctx.bridge.call('camera.get');
      const position = from ?? current;
      const { yaw, pitch } = lookAngles(position, target);
      const [unwrapped = yaw] = unwrapYaws([current.yaw, yaw]).slice(1);
      const result = await ctx.bridge.call('camera.set', {
        pose: { x: position.x, y: position.y, z: position.z, yaw: unwrapped, pitch, roll: 0 },
      });
      return textResult(`Camera: ${fmtPose(result)}`);
    }),
  );

  server.registerTool(
    'screenshot',
    {
      title: 'Screenshot',
      description:
        'Capture what the replay camera sees (no HUD/GUI) as an image. Optionally first seek to `time` and/or move to `pose`, ' +
        'or sample the applied timeline at `video_time`. Default 1280x720 JPEG; max 1920x1080.',
      inputSchema: z.object({
        time: TimeArg.optional().describe('Replay time to show.'),
        pose: PoseArg.optional().describe(
          'Camera position (yaw/pitch default to the current ones).',
        ),
        video_time: TimeArg.optional().describe(
          'Sample the applied timeline at this video time (ignores time/pose).',
        ),
        width: z.number().int().min(64).max(1920).default(1280),
        height: z.number().int().min(36).max(1080).default(720),
        format: z.enum(['jpeg', 'png']).default('jpeg'),
      }),
      annotations: { readOnlyHint: true, openWorldHint: false },
    },
    safe(async (args) => {
      let at: ScreenshotAt | undefined;
      if (args.video_time !== undefined) {
        at = { videoMs: time(args.video_time, 'video_time') };
      } else if (args.time !== undefined || args.pose !== undefined) {
        const replayMs = optionalTime(args.time, 'time');
        let pose: Pose | undefined;
        if (args.pose) {
          const needCurrent = args.pose.yaw === undefined || args.pose.pitch === undefined;
          const current = needCurrent ? await ctx.bridge.call('camera.get') : undefined;
          pose = {
            x: args.pose.x,
            y: args.pose.y,
            z: args.pose.z,
            yaw: args.pose.yaw ?? current?.yaw ?? 0,
            pitch: args.pose.pitch ?? current?.pitch ?? 0,
            roll: 0,
          };
        }
        at = {};
        if (replayMs !== undefined) at.replayMs = replayMs;
        if (pose) at.pose = pose;
      }
      const shot = await ctx.bridge.call('screenshot', {
        width: args.width,
        height: args.height,
        format: args.format,
        ...(at ? { at } : {}),
      });
      return textResult(
        `Replay ${formatTime(shot.replayMs)} · camera ${fmtPose(shot.pose)} · ${shot.width}x${shot.height}`,
        [{ type: 'image', data: shot.base64, mimeType: shot.mimeType }],
      );
    }),
  );

  server.registerTool(
    'get_timeline',
    {
      title: 'Get timeline',
      description: 'Show the current camera path and time keyframes of the open replay.',
      inputSchema: z.object({
        json: z.boolean().default(false).describe('Also include the raw timeline JSON.'),
      }),
      annotations: { readOnlyHint: true, openWorldHint: false },
    },
    safe(async ({ json }) => {
      const tl = await ctx.bridge.call('timeline.get');
      const text = describeTimeline(tl);
      return textResult(json ? `${text}\n\nJSON:\n${JSON.stringify(tl)}` : text);
    }),
  );

  server.registerTool(
    'set_timeline',
    {
      title: 'Set raw timeline',
      description:
        'Escape hatch: replace the timeline with explicit keyframes. Prefer plan_shot + apply_shot. ' +
        'Needs ≥2 position and ≥2 time keyframes with strictly increasing video times. Yaw is interpolated literally, so keep consecutive yaws within 180° ' +
        '(set unwrap_yaw to fix that automatically). Undo with undo_timeline.',
      inputSchema: z.object({
        position_keyframes: z.array(KeyframeArg).min(2),
        time_keyframes: z.array(TimeKeyframeArg).min(2),
        interpolator: z.enum(['catmull-rom', 'cubic', 'linear']).default('catmull-rom'),
        unwrap_yaw: z.boolean().default(true),
      }),
      annotations: { openWorldHint: false },
    },
    safe(async (args) => {
      const pos = args.position_keyframes.map((k, i) => ({
        videoMs: time(k.video, `position_keyframes[${i}].video`),
        x: k.x,
        y: k.y,
        z: k.z,
        yaw: k.yaw,
        pitch: k.pitch,
        roll: k.roll,
        spectate: k.spectate,
      }));
      const yaws = args.unwrap_yaw ? unwrapYaws(pos.map((k) => k.yaw)) : pos.map((k) => k.yaw);
      const timeline: Timeline = {
        interpolator: args.interpolator,
        alpha: 0.5,
        positionKeyframes: pos.map((k, i) => ({ ...k, yaw: yaws[i] ?? k.yaw })),
        timeKeyframes: args.time_keyframes.map((k, i) => ({
          videoMs: time(k.video, `time_keyframes[${i}].video`),
          replayMs: time(k.replay, `time_keyframes[${i}].replay`),
        })),
      };
      const status = await ctx.bridge.call('status');
      const problems = validateTimeline(timeline, status.replay?.durationMs);
      if (problems.length)
        throw new UserInputError(`Timeline is invalid:\n- ${problems.join('\n- ')}`);
      const analysis = analyzeTimeline(timeline);
      const result = await ctx.bridge.call('timeline.set', { timeline });
      const warnings = analysis.warnings.length
        ? `\nWarnings:\n- ${analysis.warnings.join('\n- ')}`
        : '';
      return textResult(
        `Timeline set (${formatTime(result.durationVideoMs)} of video).\n${summarizeAnalysis(analysis)}${warnings}`,
      );
    }),
  );

  server.registerTool(
    'clear_timeline',
    {
      title: 'Clear timeline',
      description: 'Remove all keyframes from the timeline (undoable with undo_timeline).',
      inputSchema: z.object({}),
      annotations: { destructiveHint: true, openWorldHint: false },
    },
    safe(async () => {
      await ctx.bridge.call('timeline.clear');
      return textResult('Timeline cleared. undo_timeline restores it.');
    }),
  );

  server.registerTool(
    'undo_timeline',
    {
      title: 'Undo timeline change',
      description:
        'Restore the timeline from before the last apply_shot / set_timeline / clear_timeline (up to 20 steps).',
      inputSchema: z.object({}),
      annotations: { openWorldHint: false },
    },
    safe(async () => {
      const tl = await ctx.bridge.call('timeline.undo');
      return textResult(`Restored the previous timeline.\n${describeTimeline(tl)}`);
    }),
  );
}
