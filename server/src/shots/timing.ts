import { UserInputError } from '../errors.js';
import { formatTime } from '../time/time.js';

export interface TimingSpec {
  /** Replay time where the shot starts. */
  fromMs: number;
  /** Replay time where the shot ends. Omit (or equal to fromMs) to freeze time. */
  toMs?: number | undefined;
  /** Replay-time speed factor: 0.5 = slow motion (video is twice the span). Default 1. */
  speed?: number | undefined;
  /** Explicit output video length; overrides `speed`. Required when time is frozen. */
  videoDurationMs?: number | undefined;
}

export interface ResolvedTiming {
  replayFromMs: number;
  replayToMs: number;
  videoDurationMs: number;
  /** Replay ms per video ms (0 when time is frozen). */
  speed: number;
  warnings: string[];
}

export const MIN_VIDEO_MS = 100;
/** Above this replay/video ratio we warn: fast-forwarding a replay is slow to render. */
export const TIMELAPSE_WARN_SPEED = 16;

/**
 * Map a replay span [from, to] onto a video duration.
 * Default is 1:1. `speed` scales it, `videoDurationMs` fixes the output length.
 */
export function resolveTiming(spec: TimingSpec, replayDurationMs?: number): ResolvedTiming {
  const from = Math.round(spec.fromMs);
  const to = Math.round(spec.toMs ?? spec.fromMs);
  if (from < 0) throw new UserInputError('`from` must not be negative.');
  if (to < from) {
    throw new UserInputError(
      `\`to\` (${formatTime(to)}) is before \`from\` (${formatTime(from)}). Replay time only runs forwards in a shot.`,
    );
  }
  if (replayDurationMs !== undefined && to > replayDurationMs) {
    throw new UserInputError(
      `The shot ends at ${formatTime(to)} but the replay is only ${formatTime(replayDurationMs)} long.`,
    );
  }
  const span = to - from;

  let videoDurationMs: number;
  if (spec.videoDurationMs !== undefined) {
    videoDurationMs = Math.round(spec.videoDurationMs);
  } else if (span === 0) {
    throw new UserInputError(
      'Replay time is frozen (from == to), so give `video_duration` to say how long the shot lasts.',
    );
  } else {
    const speed = spec.speed ?? 1;
    if (!(speed > 0)) throw new UserInputError('`speed` must be greater than 0.');
    videoDurationMs = Math.round(span / speed);
  }
  if (videoDurationMs < MIN_VIDEO_MS) {
    throw new UserInputError(
      `The video would be only ${videoDurationMs} ms long; make it at least 100 ms.`,
    );
  }
  const speed = span / videoDurationMs;
  const warnings: string[] = [];
  if (speed > TIMELAPSE_WARN_SPEED) {
    warnings.push(
      `This is a ${speed.toFixed(0)}x timelapse; Replay Mod has to simulate the whole span, so previews and renders will be slow.`,
    );
  }
  return { replayFromMs: from, replayToMs: to, videoDurationMs, speed, warnings };
}
