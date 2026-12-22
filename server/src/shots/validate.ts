import type { Pose, Timeline } from '../bridge/types.js';
import { formatTime } from '../time/time.js';
import { distance } from './geometry.js';
import { samplePose, sampleReplayMs, timelineDuration } from './spline.js';

const INTERPOLATORS = new Set(['catmull-rom', 'cubic', 'linear']);

/** Camera speeds above these (blocks per video second) look jarring. */
export const FAST_SPEED = 30;
export const VERY_FAST_SPEED = 100;
/** Yaw rates above this (degrees per video second) are hard to watch. */
export const FAST_YAW_RATE = 120;

/**
 * Hard validation mirroring PROTOCOL.md (`timeline.set`). Returns problems; empty means valid.
 * `durationMs` is the open replay's duration, when known.
 */
export function validateTimeline(timeline: Timeline, durationMs?: number): string[] {
  const problems: string[] = [];
  if (!INTERPOLATORS.has(timeline.interpolator)) {
    problems.push(
      `interpolator must be catmull-rom, cubic or linear (got "${timeline.interpolator}")`,
    );
  }
  if (!Number.isFinite(timeline.alpha)) problems.push('alpha must be a finite number');

  const pos = timeline.positionKeyframes;
  const time = timeline.timeKeyframes;
  if (pos.length < 2) problems.push(`need at least 2 position keyframes (got ${pos.length})`);
  if (time.length < 2) problems.push(`need at least 2 time keyframes (got ${time.length})`);

  pos.forEach((k, i) => {
    for (const key of ['videoMs', 'x', 'y', 'z', 'yaw', 'pitch', 'roll'] as const) {
      if (!Number.isFinite(k[key]))
        problems.push(`positionKeyframes[${i}].${key} is not a finite number`);
    }
    if (k.videoMs < 0) problems.push(`positionKeyframes[${i}].videoMs is negative`);
    const prev = pos[i - 1];
    if (prev && !(k.videoMs > prev.videoMs)) {
      problems.push(
        `positionKeyframes[${i}].videoMs (${k.videoMs}) must be greater than the previous (${prev.videoMs})`,
      );
    }
  });

  time.forEach((k, i) => {
    if (!Number.isFinite(k.videoMs))
      problems.push(`timeKeyframes[${i}].videoMs is not a finite number`);
    if (!Number.isFinite(k.replayMs))
      problems.push(`timeKeyframes[${i}].replayMs is not a finite number`);
    if (k.videoMs < 0) problems.push(`timeKeyframes[${i}].videoMs is negative`);
    const prev = time[i - 1];
    if (prev && !(k.videoMs > prev.videoMs)) {
      problems.push(
        `timeKeyframes[${i}].videoMs (${k.videoMs}) must be greater than the previous (${prev.videoMs})`,
      );
    }
    if (k.replayMs < 0) problems.push(`timeKeyframes[${i}].replayMs is negative`);
    if (durationMs !== undefined && k.replayMs > durationMs) {
      problems.push(
        `timeKeyframes[${i}].replayMs ${formatTime(k.replayMs)} is past the end of the replay (${formatTime(durationMs)})`,
      );
    }
  });
  return problems;
}

export interface PathSample {
  videoMs: number;
  replayMs: number;
  pose: Pose;
}

export interface TimelineAnalysis {
  durationVideoMs: number;
  replayFromMs: number;
  replayToMs: number;
  positionKeyframes: number;
  timeKeyframes: number;
  /** Camera path length in blocks. */
  pathLength: number;
  /** Peak camera speed in blocks per video second. */
  maxSpeed: number;
  maxSpeedAtVideoMs: number;
  /** Peak yaw rate in degrees per video second. */
  maxYawRate: number;
  /** Evenly spaced samples along the path (for solid-block checks etc.). */
  samples: PathSample[];
  warnings: string[];
}

/**
 * Sample a (valid) timeline and derive metrics plus soft warnings.
 * Call {@link validateTimeline} first; this assumes ≥2 keyframes of each kind.
 */
export function analyzeTimeline(timeline: Timeline, sampleStepMs = 100): TimelineAnalysis {
  const durationVideoMs = timelineDuration(timeline);
  const steps = Math.min(2000, Math.max(2, Math.ceil(durationVideoMs / sampleStepMs)));
  const samples: PathSample[] = [];
  for (let i = 0; i <= steps; i++) {
    const videoMs = (durationVideoMs * i) / steps;
    samples.push({
      videoMs,
      replayMs: sampleReplayMs(timeline.timeKeyframes, videoMs),
      pose: samplePose(timeline.positionKeyframes, timeline.interpolator, videoMs),
    });
  }

  let pathLength = 0;
  let maxSpeed = 0;
  let maxSpeedAtVideoMs = 0;
  let maxYawRate = 0;
  for (let i = 1; i < samples.length; i++) {
    const a = samples[i - 1];
    const b = samples[i];
    if (!a || !b) continue;
    const dt = (b.videoMs - a.videoMs) / 1000;
    const d = distance(a.pose, b.pose);
    pathLength += d;
    if (dt > 0) {
      const speed = d / dt;
      if (speed > maxSpeed) {
        maxSpeed = speed;
        maxSpeedAtVideoMs = a.videoMs;
      }
      maxYawRate = Math.max(maxYawRate, Math.abs(b.pose.yaw - a.pose.yaw) / dt);
    }
  }

  const warnings: string[] = [];
  if (maxSpeed > VERY_FAST_SPEED) {
    warnings.push(
      `Camera moves extremely fast (${maxSpeed.toFixed(0)} blocks/s at video ${formatTime(maxSpeedAtVideoMs)}): chunks may not load and it will look like a teleport. Use a longer video duration or a shorter path.`,
    );
  } else if (maxSpeed > FAST_SPEED) {
    warnings.push(
      `Camera moves fast (${maxSpeed.toFixed(0)} blocks/s at video ${formatTime(maxSpeedAtVideoMs)}). Fine for a flyover, too fast for a calm shot.`,
    );
  }
  if (maxYawRate > FAST_YAW_RATE) {
    warnings.push(
      `Camera turns quickly (up to ${maxYawRate.toFixed(0)}°/s). Consider a slower pace or a larger radius.`,
    );
  }
  timeline.positionKeyframes.forEach((k, i) => {
    const prev = timeline.positionKeyframes[i - 1];
    if (prev && Math.abs(k.yaw - prev.yaw) > 180) {
      warnings.push(
        `Yaw jumps ${Math.abs(k.yaw - prev.yaw).toFixed(0)}° between keyframes ${i - 1} and ${i}; the camera will spin. Unwrap yaw (keep consecutive values within 180°).`,
      );
    }
  });
  if (durationVideoMs < 1000) warnings.push('The shot is shorter than 1 second of video.');

  const first = samples[0];
  const last = samples.at(-1);
  return {
    durationVideoMs,
    replayFromMs: first?.replayMs ?? 0,
    replayToMs: last?.replayMs ?? 0,
    positionKeyframes: timeline.positionKeyframes.length,
    timeKeyframes: timeline.timeKeyframes.length,
    pathLength,
    maxSpeed,
    maxSpeedAtVideoMs,
    maxYawRate,
    samples,
    warnings,
  };
}
