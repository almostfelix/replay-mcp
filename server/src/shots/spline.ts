import type { Pose, PositionKeyframe, TimeKeyframe, Timeline } from '../bridge/types.js';

/**
 * Client-side evaluation of a canonical timeline. Used to analyse paths (length, speed,
 * solid-block checks) and to preview plans that haven't been applied yet. It approximates
 * Replay Mod's own interpolation closely for the dense keyframes our planners emit; the
 * bridge's `timeline.sample` is authoritative once a timeline is applied.
 */

const CHANNELS = ['x', 'y', 'z', 'yaw', 'pitch', 'roll'] as const;
type Channel = (typeof CHANNELS)[number];

/** Index i such that times[i] <= t < times[i+1] (clamped). */
function segmentIndex(times: readonly number[], t: number): number {
  let lo = 0;
  let hi = times.length - 2;
  while (lo < hi) {
    const mid = (lo + hi + 1) >> 1;
    if ((times[mid] ?? 0) <= t) lo = mid;
    else hi = mid - 1;
  }
  return Math.max(0, lo);
}

/** Cubic Hermite with Catmull-Rom tangents on a non-uniform time grid. */
function hermite(times: readonly number[], values: readonly number[], t: number): number {
  const n = times.length;
  const i = segmentIndex(times, t);
  const t0 = times[i] ?? 0;
  const t1 = times[i + 1] ?? t0;
  const p0 = values[i] ?? 0;
  const p1 = values[i + 1] ?? p0;
  const h = t1 - t0;
  if (h <= 0) return p0;
  const tangent = (k: number): number => {
    const prev = Math.max(0, k - 1);
    const next = Math.min(n - 1, k + 1);
    const dt = (times[next] ?? 0) - (times[prev] ?? 0);
    return dt > 0 ? ((values[next] ?? 0) - (values[prev] ?? 0)) / dt : 0;
  };
  const m0 = tangent(i) * h;
  const m1 = tangent(i + 1) * h;
  const s = (t - t0) / h;
  const s2 = s * s;
  const s3 = s2 * s;
  return (
    (2 * s3 - 3 * s2 + 1) * p0 + (s3 - 2 * s2 + s) * m0 + (-2 * s3 + 3 * s2) * p1 + (s3 - s2) * m1
  );
}

function linear(times: readonly number[], values: readonly number[], t: number): number {
  const i = segmentIndex(times, t);
  const t0 = times[i] ?? 0;
  const t1 = times[i + 1] ?? t0;
  const p0 = values[i] ?? 0;
  const p1 = values[i + 1] ?? p0;
  if (t1 <= t0) return p0;
  const s = (t - t0) / (t1 - t0);
  return p0 + (p1 - p0) * s;
}

/** Evaluate the camera pose at `videoMs` (clamped to the keyframe range). */
export function samplePose(
  keyframes: readonly PositionKeyframe[],
  interpolator: Timeline['interpolator'],
  videoMs: number,
): Pose {
  const first = keyframes[0];
  const last = keyframes.at(-1);
  if (!first || !last) throw new Error('timeline has no position keyframes');
  if (keyframes.length === 1 || videoMs <= first.videoMs) return pick(first);
  if (videoMs >= last.videoMs) return pick(last);
  const times = keyframes.map((k) => k.videoMs);
  const fn = interpolator === 'linear' ? linear : hermite;
  const out = { x: 0, y: 0, z: 0, yaw: 0, pitch: 0, roll: 0 };
  for (const ch of CHANNELS) {
    out[ch] = fn(
      times,
      keyframes.map((k) => k[ch]),
      videoMs,
    );
  }
  return out;
}

/** Replay time at `videoMs` (time keyframes are always linear). */
export function sampleReplayMs(keyframes: readonly TimeKeyframe[], videoMs: number): number {
  const first = keyframes[0];
  const last = keyframes.at(-1);
  if (!first || !last) throw new Error('timeline has no time keyframes');
  if (videoMs <= first.videoMs) return first.replayMs;
  if (videoMs >= last.videoMs) return last.replayMs;
  return linear(
    keyframes.map((k) => k.videoMs),
    keyframes.map((k) => k.replayMs),
    videoMs,
  );
}

function pick(k: Record<Channel, number>): Pose {
  return { x: k.x, y: k.y, z: k.z, yaw: k.yaw, pitch: k.pitch, roll: k.roll };
}

/** Video duration covered by a timeline (max of both keyframe lists). */
export function timelineDuration(timeline: Timeline): number {
  return Math.max(
    timeline.positionKeyframes.at(-1)?.videoMs ?? 0,
    timeline.timeKeyframes.at(-1)?.videoMs ?? 0,
  );
}
