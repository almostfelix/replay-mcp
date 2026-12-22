import type { CallToolResult, ContentBlock } from '@modelcontextprotocol/server';
import { z } from 'zod';
import type { Pose, Status, Vec3 } from '../bridge/types.js';
import { describeError, UserInputError } from '../errors.js';
import { asOpenStatus } from './context.js';
import { round } from '../shots/geometry.js';
import { formatTime, parseTime, TimeParseError, type TimeInput } from '../time/time.js';

/** Time argument accepted by every tool: "2:10", "1:02:03", "130s", "1500ms", or seconds. */
export const TimeArg = z
  .union([z.string(), z.number().nonnegative()])
  .describe('Time: "2:10" (m:ss), "1:02:03", "130s", "130.5s", "1500ms", or a number of seconds.');

export const Vec3Arg = z
  .object({ x: z.number(), y: z.number(), z: z.number() })
  .describe('World coordinates {x, y, z}.');

export const PoseArg = z
  .object({
    x: z.number(),
    y: z.number(),
    z: z.number(),
    yaw: z
      .number()
      .optional()
      .describe('Degrees. 0 = facing south (+Z), 90 = west, 180 = north, -90 = east.'),
    pitch: z
      .number()
      .min(-90)
      .max(90)
      .optional()
      .describe('Degrees. Positive looks down, 90 = straight down.'),
  })
  .describe('A camera position with optional view direction.');

/** Parse a tool time argument, converting parse failures into tool-facing errors. */
export function time(input: TimeInput, name: string): number {
  try {
    return parseTime(input);
  } catch (error) {
    if (error instanceof TimeParseError) throw new UserInputError(`\`${name}\`: ${error.message}`);
    throw error;
  }
}

export function optionalTime(input: TimeInput | undefined, name: string): number | undefined {
  return input === undefined ? undefined : time(input, name);
}

export function textResult(text: string, extra: ContentBlock[] = []): CallToolResult {
  return { content: [{ type: 'text', text }, ...extra] };
}

export function errorResult(error: unknown): CallToolResult {
  return { content: [{ type: 'text', text: describeError(error) }], isError: true };
}

/** Wrap a tool handler so thrown errors become tool error results instead of protocol errors. */
export function safe<A extends unknown[]>(
  fn: (...args: A) => Promise<CallToolResult>,
): (...args: A) => Promise<CallToolResult> {
  return async (...args: A) => {
    try {
      return await fn(...args);
    } catch (error) {
      return errorResult(error);
    }
  };
}

export function fmtNum(n: number, decimals = 1): string {
  return String(round(n, decimals));
}

export function fmtVec(v: Vec3, decimals = 1): string {
  return `(${fmtNum(v.x, decimals)}, ${fmtNum(v.y, decimals)}, ${fmtNum(v.z, decimals)})`;
}

export function fmtPose(p: Pose): string {
  const roll = p.roll ? ` roll ${fmtNum(p.roll)}` : '';
  return `${fmtVec(p)} yaw ${fmtNum(p.yaw)} pitch ${fmtNum(p.pitch)}${roll}`;
}

/** Compact multi-line status text. */
export function fmtStatus(s: Status): string {
  const lines = [`State: ${s.state}`];
  const open = asOpenStatus(s);
  if (open) {
    const { replay, timeline: t } = open;
    lines.push(
      `Replay: ${replay.name} (${formatTime(replay.durationMs)} long, ${replay.serverName}, ${replay.date}, MC ${replay.mcVersion})`,
      `Time: ${formatTime(open.replayMs)} · ${open.paused ? 'paused' : `playing at speed ${open.speed}`}`,
    );
    if (open.camera) lines.push(`Camera: ${fmtPose(open.camera)}`);
    if (open.spectating !== null) lines.push(`Spectating entity ${open.spectating}`);
    if (replay.recordingPlayerEntityId !== null) {
      lines.push(`Recording player entity id: ${replay.recordingPlayerEntityId}`);
    }
    lines.push(
      t.positionKeyframes + t.timeKeyframes === 0
        ? 'Timeline: empty'
        : `Timeline: ${t.positionKeyframes} position + ${t.timeKeyframes} time keyframes, ${formatTime(t.durationVideoMs)} of video`,
    );
  } else {
    lines.push('No replay open. Use list_replays and open_replay.');
  }
  if (s.render) {
    const pct = s.render.totalFrames > 0 ? (100 * s.render.framesDone) / s.render.totalFrames : 0;
    lines.push(
      `Rendering job ${s.render.jobId}: ${s.render.framesDone}/${s.render.totalFrames} frames (${pct.toFixed(0)}%)`,
    );
  }
  return lines.join('\n');
}

/** Parse "1080p", "720p", "4k", "1920x1080" into even pixel dimensions. */
export function parseResolution(input: string): { width: number; height: number } {
  const presets: Record<string, [number, number]> = {
    '480p': [854, 480],
    '720p': [1280, 720],
    '1080p': [1920, 1080],
    '1440p': [2560, 1440],
    '2k': [2560, 1440],
    '4k': [3840, 2160],
    '2160p': [3840, 2160],
  };
  const key = input.trim().toLowerCase();
  const preset = presets[key];
  if (preset) return { width: preset[0], height: preset[1] };
  const match = /^(\d{2,5})\s*[x×*]\s*(\d{2,5})$/.exec(key);
  if (!match) {
    throw new UserInputError(
      `Unknown resolution "${input}". Use 720p, 1080p, 1440p, 4k or WIDTHxHEIGHT.`,
    );
  }
  const width = Number(match[1]);
  const height = Number(match[2]);
  if (width % 2 || height % 2)
    throw new UserInputError('Width and height must be even numbers (video encoders need that).');
  if (width < 16 || height < 16 || width > 7680 || height > 4320) {
    throw new UserInputError('Resolution must be between 16x16 and 7680x4320.');
  }
  return { width, height };
}
