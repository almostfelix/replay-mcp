import type { Pose, Vec3 } from '../bridge/types.js';

export const DEG = Math.PI / 180;

export function vec(x: number, y: number, z: number): Vec3 {
  return { x, y, z };
}

export function add(a: Vec3, b: Vec3): Vec3 {
  return { x: a.x + b.x, y: a.y + b.y, z: a.z + b.z };
}

export function sub(a: Vec3, b: Vec3): Vec3 {
  return { x: a.x - b.x, y: a.y - b.y, z: a.z - b.z };
}

export function scale(a: Vec3, k: number): Vec3 {
  return { x: a.x * k, y: a.y * k, z: a.z * k };
}

export function lerp(a: number, b: number, t: number): number {
  return a + (b - a) * t;
}

export function lerpVec(a: Vec3, b: Vec3, t: number): Vec3 {
  return { x: lerp(a.x, b.x, t), y: lerp(a.y, b.y, t), z: lerp(a.z, b.z, t) };
}

export function length(a: Vec3): number {
  return Math.hypot(a.x, a.y, a.z);
}

export function distance(a: Vec3, b: Vec3): number {
  return length(sub(a, b));
}

export function horizontalDistance(a: Vec3, b: Vec3): number {
  return Math.hypot(a.x - b.x, a.z - b.z);
}

/** Round to a fixed number of decimals (keeps keyframe JSON compact). */
export function round(value: number, decimals = 3): number {
  const k = 10 ** decimals;
  const r = Math.round(value * k) / k;
  return Object.is(r, -0) ? 0 : r;
}

/** Normalise an angle into (-180, 180]. */
export function wrapDegrees(deg: number): number {
  let d = deg % 360;
  if (d <= -180) d += 360;
  if (d > 180) d -= 360;
  return d;
}

/**
 * Minecraft yaw of a direction vector: 0 = +Z (south), 90 = −X (west), ±180 = −Z (north), −90 = +X (east).
 * yaw = atan2(−dx, dz).
 */
export function yawOf(direction: Vec3): number {
  return Math.atan2(-direction.x, direction.z) / DEG;
}

/** Minecraft pitch of a direction vector: positive looks down. pitch = −atan2(dy, horizontal). */
export function pitchOf(direction: Vec3): number {
  return -Math.atan2(direction.y, Math.hypot(direction.x, direction.z)) / DEG;
}

/** Unit direction for a Minecraft yaw/pitch. Inverse of {@link yawOf}/{@link pitchOf}. */
export function directionOf(yaw: number, pitch: number): Vec3 {
  const cp = Math.cos(pitch * DEG);
  return { x: -Math.sin(yaw * DEG) * cp, y: -Math.sin(pitch * DEG), z: Math.cos(yaw * DEG) * cp };
}

/** Horizontal unit offset for a bearing measured like Minecraft yaw (0 = +Z, 90 = −X). */
export function bearingOffset(bearingDeg: number): Vec3 {
  return { x: -Math.sin(bearingDeg * DEG), y: 0, z: Math.cos(bearingDeg * DEG) };
}

/** Yaw and pitch for a camera at `from` looking at `target`. */
export function lookAngles(from: Vec3, target: Vec3): { yaw: number; pitch: number } {
  const d = sub(target, from);
  if (Math.hypot(d.x, d.z) < 1e-9) {
    // Straight up/down: yaw is arbitrary.
    return { yaw: 0, pitch: d.y > 0 ? -90 : d.y < 0 ? 90 : 0 };
  }
  return { yaw: yawOf(d), pitch: pitchOf(d) };
}

/** Shift `yaw` by a multiple of 360 so it is within 180° of `reference`. */
export function unwrapAngle(yaw: number, reference: number): number {
  return reference + wrapDegrees(yaw - reference);
}

/**
 * Unwrap a sequence of yaw angles so consecutive values never jump by more than 180°.
 * Replay Mod interpolates yaw literally, so −179 → 179 would otherwise spin the camera 358°.
 */
export function unwrapYaws(yaws: readonly number[]): number[] {
  const out: number[] = [];
  for (const yaw of yaws) {
    const prev = out.at(-1);
    out.push(prev === undefined ? yaw : unwrapAngle(yaw, prev));
  }
  return out;
}

/** Apply {@link unwrapYaws} to a list of poses (returns new objects). */
export function unwrapPoses<T extends { yaw: number }>(
  poses: readonly T[],
  startNear?: number,
): T[] {
  const out: T[] = [];
  let prev = startNear;
  for (const pose of poses) {
    const yaw = prev === undefined ? pose.yaw : unwrapAngle(pose.yaw, prev);
    out.push({ ...pose, yaw });
    prev = yaw;
  }
  return out;
}

export function poseAt(position: Vec3, yaw: number, pitch: number, roll = 0): Pose {
  return { x: position.x, y: position.y, z: position.z, yaw, pitch, roll };
}

/** Pose at `position` looking at `target`. */
export function lookAtPose(position: Vec3, target: Vec3, roll = 0): Pose {
  const { yaw, pitch } = lookAngles(position, target);
  return poseAt(position, yaw, pitch, roll);
}

export type Easing = 'linear' | 'ease-in' | 'ease-out' | 'ease-in-out';

/** Easing curve on [0,1]. */
export function ease(t: number, easing: Easing): number {
  const x = Math.min(1, Math.max(0, t));
  switch (easing) {
    case 'linear':
      return x;
    case 'ease-in':
      return x * x * x;
    case 'ease-out':
      return 1 - (1 - x) ** 3;
    case 'ease-in-out':
      // Smootherstep: zero velocity and acceleration at both ends.
      return x * x * x * (x * (x * 6 - 15) + 10);
  }
}
