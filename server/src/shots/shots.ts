import type {
  Interpolator,
  Pose,
  PositionKeyframe,
  Timeline,
  TrackPoint,
  Vec3,
} from '../bridge/types.js';
import { UserInputError } from '../errors.js';
import { formatDuration, formatTime } from '../time/time.js';
import {
  add,
  bearingOffset,
  distance,
  ease,
  type Easing,
  horizontalDistance,
  lerp,
  lerpVec,
  lookAtPose,
  pitchOf,
  poseAt,
  round,
  scale,
  sub,
  unwrapAngle,
  unwrapPoses,
  vec,
  yawOf,
} from './geometry.js';
import { resolveTiming, type ResolvedTiming, type TimingSpec } from './timing.js';

/** Orbit pace presets in degrees of rotation per video second. */
export const ORBIT_PACE_DEG_PER_S = {
  'very-slow': 5,
  slow: 10,
  medium: 20,
  fast: 40,
} as const;
export type Pace = keyof typeof ORBIT_PACE_DEG_PER_S;

/** Radii above this are likely beyond render distance. */
export const FAR_RADIUS = 200;

/** A point, optionally with an explicit view direction. */
export interface AimedPoint extends Vec3 {
  yaw?: number | undefined;
  pitch?: number | undefined;
}

export interface OrbitSpec {
  type: 'orbit';
  center: Vec3;
  radius?: number | undefined;
  /** Camera height above center.y. */
  height?: number | undefined;
  /** Optional spiral: radius / height at the end of the shot. */
  endRadius?: number | undefined;
  endHeight?: number | undefined;
  /** Total rotation. Defaults from `pace`, else 360. */
  degrees?: number | undefined;
  pace?: Pace | undefined;
  /** As seen from above (north up). Default ccw. */
  direction?: 'cw' | 'ccw' | undefined;
  /** Bearing of the camera from the center, Minecraft-yaw style: 0 = south (+Z), 90 = west, 180 = north, 270 = east. */
  startAngle?: number | undefined;
  /** The camera looks at center.y + lookAtHeight. */
  lookAtHeight?: number | undefined;
  easing?: Easing | undefined;
}

export interface DollySpec {
  type: 'dolly';
  start: AimedPoint;
  end: AimedPoint;
  /** Keep looking at this point. Otherwise use start/end yaw+pitch, else face the direction of travel. */
  lookAt?: Vec3 | undefined;
  easing?: Easing | undefined;
}

export interface FlyoverSpec {
  type: 'flyover';
  start: Vec3;
  end: Vec3;
  /** Override the Y of both points. */
  altitude?: number | undefined;
  /** Degrees the camera looks down from the direction of travel. Default 30. */
  tilt?: number | undefined;
  lookAt?: Vec3 | undefined;
  easing?: Easing | undefined;
}

export interface CraneSpec {
  type: 'crane';
  /** Camera start position. */
  position: Vec3;
  /** Vertical travel in blocks (negative = descend). */
  rise: number;
  lookAt?: Vec3 | undefined;
  /** Used when lookAt is not given. */
  yaw?: number | undefined;
  pitchStart?: number | undefined;
  pitchEnd?: number | undefined;
  easing?: Easing | undefined;
}

export interface FollowSpec {
  type: 'follow';
  /** Entity track from world.track covering the shot's replay span. */
  track: readonly TrackPoint[];
  label?: string | undefined;
  /** Distance behind the entity. Default 6. */
  distance?: number | undefined;
  /** Height above the entity's feet. Default 3. */
  height?: number | undefined;
  /** Bearing around the entity relative to its heading: 0 = behind, 180 = in front, ±90 = sides. */
  angle?: number | undefined;
  /** The camera looks at the entity's position + this. Default 1.6 (eye level). */
  lookAtHeight?: number | undefined;
  /** Smoothing window in replay ms. Default 1500. */
  smoothingMs?: number | undefined;
  /** Fastest the camera may swing around the entity, in degrees per second of video. Default 45. */
  maxTurnRate?: number | undefined;
}

export interface StaticSpec {
  type: 'static';
  position: Vec3;
  lookAt?: Vec3 | undefined;
  yaw?: number | undefined;
  pitch?: number | undefined;
}

export interface RevealSpec {
  type: 'reveal';
  target: Vec3;
  startDistance?: number | undefined;
  endDistance?: number | undefined;
  /** Height above target.y at the start/end. */
  startHeight?: number | undefined;
  endHeight?: number | undefined;
  /** Bearing of the camera from the target (Minecraft-yaw style). Default 0 (south). */
  bearing?: number | undefined;
  /** Optional sideways sweep in degrees during the pull-back. */
  sweep?: number | undefined;
  easing?: Easing | undefined;
}

export type ShotSpec =
  OrbitSpec | DollySpec | FlyoverSpec | CraneSpec | FollowSpec | StaticSpec | RevealSpec;
export type ShotType = ShotSpec['type'];

export interface ShotOptions {
  interpolator?: Interpolator | undefined;
  /** Duration of the open replay, for range checks. */
  replayDurationMs?: number | undefined;
}

export interface ShotResult {
  timeline: Timeline;
  timing: ResolvedTiming;
  /** One-line human description of the shot. */
  description: string;
  warnings: string[];
  /** Positions the camera looks at (for diagnostics). */
  focus?: Vec3 | undefined;
}

type PoseFn = (u: number) => Pose;

function fmtVec(v: Vec3): string {
  return `(${round(v.x, 1)}, ${round(v.y, 1)}, ${round(v.z, 1)})`;
}

function positive(value: number | undefined, fallback: number, name: string): number {
  const v = value ?? fallback;
  if (!(v > 0) || !Number.isFinite(v)) throw new UserInputError(`\`${name}\` must be > 0.`);
  return v;
}

function clampPitch(pitch: number): number {
  return Math.max(-90, Math.min(90, pitch));
}

/** Sample a pose function into keyframes at evenly spaced video times; progress is eased. */
function sampleKeyframes(
  fn: PoseFn,
  count: number,
  videoDurationMs: number,
  easing: Easing,
): PositionKeyframe[] {
  const n = Math.max(2, Math.round(count));
  const poses: (Pose & { videoMs: number })[] = [];
  for (let i = 0; i < n; i++) {
    const s = i / (n - 1);
    const videoMs = Math.round(s * videoDurationMs);
    poses.push({ ...fn(ease(s, easing)), videoMs });
  }
  return toKeyframes(dedupeTimes(poses));
}

function dedupeTimes<T extends { videoMs: number }>(items: T[]): T[] {
  const out: T[] = [];
  for (const item of items) {
    const prev = out.at(-1);
    if (prev && item.videoMs <= prev.videoMs) continue;
    out.push(item);
  }
  return out;
}

function toKeyframes(poses: readonly (Pose & { videoMs: number })[]): PositionKeyframe[] {
  return unwrapPoses(poses).map((p) => ({
    videoMs: p.videoMs,
    x: round(p.x),
    y: round(p.y),
    z: round(p.z),
    yaw: round(p.yaw),
    pitch: round(clampPitch(p.pitch)),
    roll: round(p.roll),
    spectate: null,
  }));
}

/** Keyframe count for a moving shot: ~1 per video second, 5..61. */
function movingKeyframeCount(videoDurationMs: number): number {
  return Math.min(61, Math.max(5, Math.ceil(videoDurationMs / 1000) + 1));
}

function timelineOf(
  keyframes: PositionKeyframe[],
  timing: ResolvedTiming,
  interpolator: Interpolator,
): Timeline {
  return {
    interpolator,
    alpha: 0.5,
    positionKeyframes: keyframes,
    timeKeyframes: [
      { videoMs: 0, replayMs: timing.replayFromMs },
      { videoMs: timing.videoDurationMs, replayMs: timing.replayToMs },
    ],
  };
}

function timingText(t: ResolvedTiming): string {
  const span =
    t.replayFromMs === t.replayToMs
      ? `frozen at ${formatTime(t.replayFromMs)}`
      : `replay ${formatTime(t.replayFromMs)}–${formatTime(t.replayToMs)}`;
  const speed = t.speed === 0 ? '' : t.speed === 1 ? ', real time' : `, ${round(t.speed, 2)}x`;
  return `${formatDuration(t.videoDurationMs)} video, ${span}${speed}`;
}

/** Build the canonical bridge timeline for a high-level shot. Pure; throws UserInputError on bad specs. */
export function planShot(
  spec: ShotSpec,
  timingSpec: TimingSpec,
  options: ShotOptions = {},
): ShotResult {
  const timing = resolveTiming(timingSpec, options.replayDurationMs);
  const interpolator = options.interpolator ?? 'catmull-rom';
  const result = buildShot(spec, timing);
  return {
    timeline: timelineOf(result.keyframes, timing, interpolator),
    timing,
    description: `${result.description}; ${timingText(timing)}.`,
    warnings: [...timing.warnings, ...result.warnings],
    focus: result.focus,
  };
}

interface BuiltShot {
  keyframes: PositionKeyframe[];
  description: string;
  warnings: string[];
  focus?: Vec3 | undefined;
}

function buildShot(spec: ShotSpec, timing: ResolvedTiming): BuiltShot {
  switch (spec.type) {
    case 'orbit':
      return orbit(spec, timing);
    case 'dolly':
      return dolly(spec, timing);
    case 'flyover':
      return flyover(spec, timing);
    case 'crane':
      return crane(spec, timing);
    case 'follow':
      return follow(spec, timing);
    case 'static':
      return staticShot(spec, timing);
    case 'reveal':
      return reveal(spec, timing);
  }
}

export function orbit(spec: OrbitSpec, timing: ResolvedTiming): BuiltShot {
  const radius = positive(spec.radius, 24, 'radius');
  const endRadius = positive(spec.endRadius, radius, 'end_radius');
  const height = spec.height ?? 8;
  const endHeight = spec.endHeight ?? height;
  const videoSeconds = timing.videoDurationMs / 1000;
  const degrees =
    spec.degrees ?? (spec.pace ? ORBIT_PACE_DEG_PER_S[spec.pace] * videoSeconds : 360);
  if (!Number.isFinite(degrees) || degrees <= 0) {
    throw new UserInputError('`degrees` must be > 0 (use `direction` to reverse).');
  }
  const direction = spec.direction ?? 'ccw';
  // Increasing Minecraft-yaw bearing goes south → west → north → east, i.e. clockwise seen from above.
  const sign = direction === 'cw' ? 1 : -1;
  const start = spec.startAngle ?? 0;
  const target = add(spec.center, vec(0, spec.lookAtHeight ?? 0, 0));

  const fn: PoseFn = (u) => {
    const bearing = start + sign * degrees * u;
    const r = lerp(radius, endRadius, u);
    const h = lerp(height, endHeight, u);
    const pos = add(add(spec.center, scale(bearingOffset(bearing), r)), vec(0, h, 0));
    return lookAtPose(pos, target);
  };
  const count = Math.max(4, Math.ceil(degrees / 30)) + 1;
  const keyframes = sampleKeyframes(fn, count, timing.videoDurationMs, spec.easing ?? 'linear');

  const warnings: string[] = [];
  if (Math.max(radius, endRadius) > FAR_RADIUS) {
    warnings.push(
      `Radius ${Math.max(radius, endRadius)} blocks is very large; the target may be beyond render distance and look foggy or unloaded.`,
    );
  }
  if (Math.max(radius, endRadius) < 2)
    warnings.push('Radius under 2 blocks: the camera will be very close to the target.');
  const degPerSecond = degrees / videoSeconds;
  const spiral =
    endRadius !== radius || endHeight !== height
      ? `, spiralling to radius ${round(endRadius, 1)}, height ${round(endHeight, 1)}`
      : '';
  return {
    keyframes,
    description: `Orbit ${direction} ${round(degrees, 1)}° around ${fmtVec(spec.center)} at radius ${round(radius, 1)}, ${round(height, 1)} blocks above${spiral} (${round(degPerSecond, 1)}°/s)`,
    warnings,
    focus: target,
  };
}

function aimFor(point: AimedPoint, travel: Vec3): { yaw: number; pitch: number } {
  return {
    yaw: point.yaw ?? yawOf(travel),
    pitch: point.pitch ?? pitchOf(travel),
  };
}

export function dolly(spec: DollySpec, timing: ResolvedTiming): BuiltShot {
  const travel = sub(spec.end, spec.start);
  const length = distance(spec.start, spec.end);
  let fn: PoseFn;
  if (spec.lookAt) {
    const target = spec.lookAt;
    fn = (u) => lookAtPose(lerpVec(spec.start, spec.end, u), target);
  } else {
    const a = aimFor(spec.start, length > 1e-6 ? travel : vec(0, 0, 1));
    const b = aimFor(spec.end, length > 1e-6 ? travel : vec(0, 0, 1));
    const endYaw = unwrapAngle(b.yaw, a.yaw);
    fn = (u) =>
      poseAt(lerpVec(spec.start, spec.end, u), lerp(a.yaw, endYaw, u), lerp(a.pitch, b.pitch, u));
  }
  const keyframes = sampleKeyframes(
    fn,
    movingKeyframeCount(timing.videoDurationMs),
    timing.videoDurationMs,
    spec.easing ?? 'ease-in-out',
  );
  const warnings =
    length < 0.5 ? ['Start and end are almost the same point; use a static shot instead.'] : [];
  return {
    keyframes,
    description: `Dolly ${round(length, 1)} blocks from ${fmtVec(spec.start)} to ${fmtVec(spec.end)}${spec.lookAt ? `, looking at ${fmtVec(spec.lookAt)}` : ''}`,
    warnings,
    focus: spec.lookAt,
  };
}

export function flyover(spec: FlyoverSpec, timing: ResolvedTiming): BuiltShot {
  const start = spec.altitude === undefined ? spec.start : { ...spec.start, y: spec.altitude };
  const end = spec.altitude === undefined ? spec.end : { ...spec.end, y: spec.altitude };
  const travel = sub(end, start);
  const length = distance(start, end);
  if (horizontalDistance(start, end) < 1) {
    throw new UserInputError(
      'A flyover needs start and end at least 1 block apart horizontally (use crane for vertical moves).',
    );
  }
  const tilt = spec.tilt ?? 30;
  let fn: PoseFn;
  if (spec.lookAt) {
    const target = spec.lookAt;
    fn = (u) => lookAtPose(lerpVec(start, end, u), target);
  } else {
    const yaw = yawOf(travel);
    const pitch = clampPitch(pitchOf(travel) + tilt);
    fn = (u) => poseAt(lerpVec(start, end, u), yaw, pitch);
  }
  const keyframes = sampleKeyframes(
    fn,
    movingKeyframeCount(timing.videoDurationMs),
    timing.videoDurationMs,
    spec.easing ?? 'linear',
  );
  return {
    keyframes,
    description: `Flyover ${round(length, 1)} blocks from ${fmtVec(start)} to ${fmtVec(end)}${spec.lookAt ? `, looking at ${fmtVec(spec.lookAt)}` : `, tilted ${round(tilt, 1)}° down`}`,
    warnings: [],
    focus: spec.lookAt,
  };
}

export function crane(spec: CraneSpec, timing: ResolvedTiming): BuiltShot {
  if (!Number.isFinite(spec.rise) || spec.rise === 0) {
    throw new UserInputError('`rise` must be a non-zero number of blocks (negative descends).');
  }
  const end = add(spec.position, vec(0, spec.rise, 0));
  let fn: PoseFn;
  if (spec.lookAt) {
    const target = spec.lookAt;
    fn = (u) => lookAtPose(lerpVec(spec.position, end, u), target);
  } else {
    const yaw = spec.yaw ?? 0;
    const p0 = spec.pitchStart ?? 0;
    const p1 = spec.pitchEnd ?? p0;
    fn = (u) => poseAt(lerpVec(spec.position, end, u), yaw, lerp(p0, p1, u));
  }
  const keyframes = sampleKeyframes(
    fn,
    movingKeyframeCount(timing.videoDurationMs),
    timing.videoDurationMs,
    spec.easing ?? 'ease-in-out',
  );
  return {
    keyframes,
    description: `Crane ${spec.rise > 0 ? 'up' : 'down'} ${round(Math.abs(spec.rise), 1)} blocks from ${fmtVec(spec.position)}${spec.lookAt ? `, looking at ${fmtVec(spec.lookAt)}` : ''}`,
    warnings: [],
    focus: spec.lookAt,
  };
}

export function staticShot(spec: StaticSpec, timing: ResolvedTiming): BuiltShot {
  const pose = spec.lookAt
    ? lookAtPose(spec.position, spec.lookAt)
    : poseAt(spec.position, spec.yaw ?? 0, spec.pitch ?? 0);
  const keyframes = toKeyframes([
    { ...pose, videoMs: 0 },
    { ...pose, videoMs: timing.videoDurationMs },
  ]);
  return {
    keyframes,
    description: `Static camera at ${fmtVec(spec.position)}${spec.lookAt ? ` looking at ${fmtVec(spec.lookAt)}` : ` (yaw ${round(pose.yaw, 1)}, pitch ${round(pose.pitch, 1)})`}`,
    warnings: [],
    focus: spec.lookAt,
  };
}

export function reveal(spec: RevealSpec, timing: ResolvedTiming): BuiltShot {
  const d0 = positive(spec.startDistance, 4, 'start_distance');
  const d1 = positive(spec.endDistance, 40, 'end_distance');
  const h0 = spec.startHeight ?? 1;
  const h1 = spec.endHeight ?? d1 * 0.6;
  const bearing = spec.bearing ?? 0;
  const sweep = spec.sweep ?? 0;
  const target = spec.target;
  const fn: PoseFn = (u) => {
    const b = bearing + sweep * u;
    const pos = add(
      add(target, scale(bearingOffset(b), lerp(d0, d1, u))),
      vec(0, lerp(h0, h1, u), 0),
    );
    return lookAtPose(pos, target);
  };
  const count = Math.max(
    movingKeyframeCount(timing.videoDurationMs),
    Math.ceil(Math.abs(sweep) / 30) + 1,
  );
  const keyframes = sampleKeyframes(
    fn,
    count,
    timing.videoDurationMs,
    spec.easing ?? 'ease-in-out',
  );
  const warnings: string[] = [];
  if (d1 <= d0)
    warnings.push(
      'end_distance is not larger than start_distance, so this pushes in rather than revealing.',
    );
  if (d1 > FAR_RADIUS) warnings.push(`End distance ${d1} blocks may be beyond render distance.`);
  return {
    keyframes,
    description: `Reveal: pull back from ${round(d0, 1)} to ${round(d1, 1)} blocks and rise from ${round(h0, 1)} to ${round(h1, 1)} above ${fmtVec(target)}${sweep ? ` while sweeping ${round(sweep, 1)}°` : ''}`,
    warnings,
    focus: target,
  };
}

/** Centered moving average by time (window in ms) over `values`. */
function smoothByTime(
  times: readonly number[],
  values: readonly number[],
  windowMs: number,
): number[] {
  if (windowMs <= 0) return [...values];
  const half = windowMs / 2;
  const out: number[] = [];
  let lo = 0;
  let hi = 0;
  let sum = 0;
  for (let i = 0; i < times.length; i++) {
    const t = times[i] ?? 0;
    while (hi < times.length && (times[hi] ?? 0) <= t + half) sum += values[hi++] ?? 0;
    while ((times[lo] ?? 0) < t - half) sum -= values[lo++] ?? 0;
    out.push(sum / Math.max(1, hi - lo));
  }
  return out;
}

/** Clamps how fast an (unwrapped) angle series may change, in degrees per second of `times`. */
function limitTurnRate(
  times: readonly number[],
  angles: readonly number[],
  maxDegPerSecond: number,
): number[] {
  const out: number[] = [];
  for (let i = 0; i < angles.length; i++) {
    const target = angles[i] ?? 0;
    const prev = out.at(-1);
    if (prev === undefined || !(maxDegPerSecond > 0)) {
      out.push(target);
      continue;
    }
    const maxStep = (maxDegPerSecond * ((times[i] ?? 0) - (times[i - 1] ?? 0))) / 1000;
    out.push(prev + Math.max(-maxStep, Math.min(maxStep, target - prev)));
  }
  return out;
}

const FOLLOW_MAX_KEYFRAMES = 300;

export function follow(spec: FollowSpec, timing: ResolvedTiming): BuiltShot {
  const pts = [...spec.track]
    .filter((p) => p.replayMs >= timing.replayFromMs - 1 && p.replayMs <= timing.replayToMs + 1)
    .sort((a, b) => a.replayMs - b.replayMs);
  const label = spec.label ?? 'entity';
  if (pts.length < 2) {
    throw new UserInputError(
      `The ${label} has fewer than 2 tracked positions between ${formatTime(timing.replayFromMs)} and ${formatTime(timing.replayToMs)} (not present then?). Check get_player_path.`,
    );
  }
  if (timing.speed === 0) {
    throw new UserInputError('A follow shot needs replay time to move (from < to).');
  }
  const dist = spec.distance ?? 6;
  const height = spec.height ?? 3;
  const angle = spec.angle ?? 0;
  const lookAtHeight = spec.lookAtHeight ?? 1.6;
  const window = spec.smoothingMs ?? 1500;

  const times = pts.map((p) => p.replayMs);
  const sx = smoothByTime(
    times,
    pts.map((p) => p.x),
    window,
  );
  const sy = smoothByTime(
    times,
    pts.map((p) => p.y),
    window,
  );
  const sz = smoothByTime(
    times,
    pts.map((p) => p.z),
    window,
  );

  // Heading from smoothed movement; hold the last heading while (nearly) standing still.
  const movementHeading = (i: number): number | undefined => {
    const prev = Math.max(0, i - 1);
    const next = Math.min(pts.length - 1, i + 1);
    const dt = ((times[next] ?? 0) - (times[prev] ?? 0)) / 1000;
    const dx = (sx[next] ?? 0) - (sx[prev] ?? 0);
    const dz = (sz[next] ?? 0) - (sz[prev] ?? 0);
    return dt > 0 && Math.hypot(dx, dz) / dt > 0.5 ? yawOf(vec(dx, 0, dz)) : undefined;
  };
  // Start from the first real movement direction rather than where the entity happens to face,
  // otherwise the camera swings round as soon as it starts walking.
  let heading = pts[0]?.yaw ?? 0;
  for (let i = 0; i < pts.length; i++) {
    const h = movementHeading(i);
    if (h !== undefined) {
      heading = h;
      break;
    }
  }
  const rawHeadings: number[] = [];
  for (let i = 0; i < pts.length; i++) {
    const h = movementHeading(i);
    heading = unwrapAngle(h ?? heading, heading);
    rawHeadings.push(heading);
  }
  const headings = limitTurnRate(
    times,
    smoothByTime(times, rawHeadings, window),
    // The limit is per second of video; samples are spaced in replay time (replay = video × speed).
    (spec.maxTurnRate ?? 45) / timing.speed,
  );

  // Decimate to at most one keyframe per 250 video ms and FOLLOW_MAX_KEYFRAMES overall.
  const minGapVideoMs = Math.max(250, timing.videoDurationMs / FOLLOW_MAX_KEYFRAMES);
  const poses: (Pose & { videoMs: number })[] = [];
  let lastVideoMs = -Infinity;
  for (let i = 0; i < pts.length; i++) {
    const rawVideo = ((times[i] ?? 0) - timing.replayFromMs) / timing.speed;
    const videoMs = Math.round(Math.min(timing.videoDurationMs, Math.max(0, rawVideo)));
    const isLast = i === pts.length - 1;
    if (!isLast && videoMs - lastVideoMs < minGapVideoMs) continue;
    const subject = vec(sx[i] ?? 0, sy[i] ?? 0, sz[i] ?? 0);
    const camera = add(
      add(subject, scale(bearingOffset((headings[i] ?? 0) + 180 + angle), dist)),
      vec(0, height, 0),
    );
    const pose = lookAtPose(camera, add(subject, vec(0, lookAtHeight, 0)));
    poses.push({ ...pose, videoMs });
    lastVideoMs = videoMs;
  }
  // Pin the path to the full video span.
  const first = poses[0];
  const last = poses.at(-1);
  if (first) first.videoMs = 0;
  if (last && poses.length > 1) last.videoMs = timing.videoDurationMs;
  let keyframes = toKeyframes(dedupeTimes(poses));
  if (keyframes.length < 2 && first) {
    keyframes = toKeyframes([first, { ...first, videoMs: timing.videoDurationMs }]);
  }

  const warnings: string[] = [];
  const firstTrack = times[0] ?? 0;
  const lastTrack = times.at(-1) ?? 0;
  if (firstTrack - timing.replayFromMs > 1000 || timing.replayToMs - lastTrack > 1000) {
    warnings.push(
      `The ${label} is only tracked from ${formatTime(firstTrack)} to ${formatTime(lastTrack)}; the camera holds still outside that range.`,
    );
  }
  return {
    keyframes,
    description: `Follow ${label} from ${round(dist, 1)} blocks ${angle === 0 ? 'behind' : `at ${round(angle, 1)}° from behind`}, ${round(height, 1)} above (${pts.length} track points, smoothed over ${formatDuration(window)})`,
    warnings,
  };
}
