import { describe, expect, it } from 'vitest';
import type { PositionKeyframe, TrackPoint, Vec3 } from '../src/bridge/types.js';
import { UserInputError } from '../src/errors.js';
import {
  distance,
  horizontalDistance,
  lookAngles,
  vec,
  wrapDegrees,
} from '../src/shots/geometry.js';
import { ORBIT_PACE_DEG_PER_S, planShot } from '../src/shots/shots.js';
import { samplePose } from '../src/shots/spline.js';
import { analyzeTimeline, validateTimeline } from '../src/shots/validate.js';

const center: Vec3 = { x: 100, y: 64, z: 200 };
const span = { fromMs: 130_000, toMs: 145_000 };

function bearing(k: PositionKeyframe): number {
  // Bearing of the camera from the center, Minecraft-yaw style.
  return Math.atan2(-(k.x - center.x), k.z - center.z) * (180 / Math.PI);
}

function expectYawContinuous(keyframes: readonly PositionKeyframe[]): void {
  for (let i = 1; i < keyframes.length; i++) {
    expect(Math.abs((keyframes[i]?.yaw ?? 0) - (keyframes[i - 1]?.yaw ?? 0))).toBeLessThanOrEqual(
      180,
    );
  }
}

function expectLooksAt(k: PositionKeyframe, target: Vec3): void {
  const want = lookAngles(k, target);
  expect(wrapDegrees(k.yaw - want.yaw)).toBeCloseTo(0, 1);
  expect(k.pitch).toBeCloseTo(want.pitch, 1);
}

describe('orbit', () => {
  it('builds the headline shot: slow orbit 2:10–2:25', () => {
    const shot = planShot({ type: 'orbit', center, pace: 'slow' }, span);
    const { timeline, timing } = shot;
    expect(timing).toMatchObject({
      replayFromMs: 130_000,
      replayToMs: 145_000,
      videoDurationMs: 15_000,
      speed: 1,
    });
    expect(timeline.timeKeyframes).toEqual([
      { videoMs: 0, replayMs: 130_000 },
      { videoMs: 15_000, replayMs: 145_000 },
    ]);
    expect(timeline.interpolator).toBe('catmull-rom');
    const pos = timeline.positionKeyframes;
    expect(pos[0]?.videoMs).toBe(0);
    expect(pos.at(-1)?.videoMs).toBe(15_000);
    // slow = 10°/s for 15 s = 150°
    expect(Math.abs(wrapDegrees(bearing(pos.at(-1)!) - bearing(pos[0]!)))).toBeCloseTo(150, 1);
    expect(shot.description).toContain('150°');
    expect(validateTimeline(timeline, 612_000)).toEqual([]);
  });

  it('keeps every keyframe on the circle, at height, looking at the target', () => {
    const { timeline } = planShot(
      { type: 'orbit', center, radius: 30, height: 10, degrees: 360, lookAtHeight: 2 },
      span,
    );
    for (const k of timeline.positionKeyframes) {
      expect(horizontalDistance(k, center)).toBeCloseTo(30, 2);
      expect(k.y).toBeCloseTo(74, 3);
      expectLooksAt(k, { ...center, y: 66 });
    }
  });

  it('uses at least 8 keyframes per 360° and keeps yaw continuous over multiple turns', () => {
    const { timeline } = planShot(
      { type: 'orbit', center, degrees: 1080 },
      { fromMs: 0, toMs: 60_000 },
    );
    const pos = timeline.positionKeyframes;
    expect(pos.length).toBeGreaterThanOrEqual(3 * 8 + 1);
    expectYawContinuous(pos);
    expect(Math.abs((pos.at(-1)?.yaw ?? 0) - (pos[0]?.yaw ?? 0))).toBeCloseTo(1080, 0);
  });

  it('direction: ccw decreases the bearing, cw increases it (seen from above, north up)', () => {
    const ccw = planShot({ type: 'orbit', center, degrees: 90, direction: 'ccw' }, span).timeline
      .positionKeyframes;
    const cw = planShot({ type: 'orbit', center, degrees: 90, direction: 'cw' }, span).timeline
      .positionKeyframes;
    // Start south of the target (start_angle 0).
    expect(ccw[0]?.z).toBeCloseTo(center.z + 24);
    // ccw from south heads east (+X); cw heads west (−X).
    expect((ccw[1]?.x ?? 0) - center.x).toBeGreaterThan(0);
    expect((cw[1]?.x ?? 0) - center.x).toBeLessThan(0);
    // Ends: ccw at east, cw at west.
    expect(ccw.at(-1)?.x).toBeCloseTo(center.x + 24, 3);
    expect(cw.at(-1)?.x).toBeCloseTo(center.x - 24, 3);
  });

  it('honours start_angle', () => {
    const pos = planShot({ type: 'orbit', center, degrees: 45, startAngle: 180 }, span).timeline
      .positionKeyframes;
    expect(pos[0]?.z).toBeCloseTo(center.z - 24, 3); // north of the target
    expect(Math.abs(wrapDegrees(pos[0]?.yaw ?? 0))).toBeCloseTo(0, 3); // looking south
  });

  it('defaults to a full turn without pace/degrees, and maps pace presets', () => {
    expect(planShot({ type: 'orbit', center }, span).description).toContain('360°');
    for (const [pace, rate] of Object.entries(ORBIT_PACE_DEG_PER_S)) {
      const shot = planShot(
        { type: 'orbit', center, pace: pace as keyof typeof ORBIT_PACE_DEG_PER_S },
        span,
      );
      expect(shot.description).toContain(`${rate * 15}°`);
    }
  });

  it('spirals when end radius/height differ', () => {
    const pos = planShot(
      { type: 'orbit', center, radius: 10, endRadius: 40, height: 2, endHeight: 30, degrees: 180 },
      span,
    ).timeline.positionKeyframes;
    expect(horizontalDistance(pos[0]!, center)).toBeCloseTo(10, 2);
    expect(horizontalDistance(pos.at(-1)!, center)).toBeCloseTo(40, 2);
    expect(pos.at(-1)?.y).toBeCloseTo(94, 2);
  });

  it('warns about very large radii', () => {
    expect(planShot({ type: 'orbit', center, radius: 250 }, span).warnings.join(' ')).toMatch(
      /render distance/,
    );
  });

  it('rejects non-positive degrees and radius', () => {
    expect(() => planShot({ type: 'orbit', center, degrees: -10 }, span)).toThrow(UserInputError);
    expect(() => planShot({ type: 'orbit', center, radius: 0 }, span)).toThrow(UserInputError);
  });
});

describe('timing', () => {
  it('slow motion doubles the video length', () => {
    const shot = planShot({ type: 'orbit', center }, { ...span, speed: 0.5 });
    expect(shot.timing.videoDurationMs).toBe(30_000);
    expect(shot.timeline.timeKeyframes.at(-1)).toEqual({ videoMs: 30_000, replayMs: 145_000 });
  });

  it('explicit video duration overrides speed', () => {
    const shot = planShot({ type: 'orbit', center }, { ...span, speed: 4, videoDurationMs: 5_000 });
    expect(shot.timing.videoDurationMs).toBe(5_000);
    expect(shot.timing.speed).toBe(3);
  });

  it('frozen time needs a video duration', () => {
    expect(() => planShot({ type: 'orbit', center }, { fromMs: 1000 })).toThrow(/video_duration/);
    const shot = planShot({ type: 'orbit', center }, { fromMs: 1000, videoDurationMs: 8000 });
    expect(shot.timeline.timeKeyframes).toEqual([
      { videoMs: 0, replayMs: 1000 },
      { videoMs: 8000, replayMs: 1000 },
    ]);
    expect(shot.description).toContain('frozen');
  });

  it('rejects reversed spans and spans past the end of the replay', () => {
    expect(() => planShot({ type: 'orbit', center }, { fromMs: 5000, toMs: 1000 })).toThrow(
      /before/,
    );
    expect(() =>
      planShot(
        { type: 'orbit', center },
        { fromMs: 0, toMs: 700_000 },
        { replayDurationMs: 612_000 },
      ),
    ).toThrow(/only/);
  });

  it('warns about extreme timelapses', () => {
    const shot = planShot(
      { type: 'orbit', center },
      { fromMs: 0, toMs: 600_000, videoDurationMs: 10_000 },
    );
    expect(shot.warnings.join(' ')).toMatch(/timelapse/);
  });
});

describe('dolly / flyover / crane / static / reveal', () => {
  it('dolly moves in a straight line and keeps looking at look_at', () => {
    const target = vec(0, 64, 0);
    const { timeline } = planShot(
      { type: 'dolly', start: vec(-20, 70, 20), end: vec(20, 70, 20), lookAt: target },
      span,
    );
    const pos = timeline.positionKeyframes;
    expect(pos[0]).toMatchObject({ x: -20, y: 70, z: 20 });
    expect(pos.at(-1)).toMatchObject({ x: 20, y: 70, z: 20 });
    for (const k of pos) {
      expect(k.z).toBeCloseTo(20);
      expectLooksAt(k, target);
    }
    expectYawContinuous(pos);
  });

  it('dolly without look_at faces the direction of travel, eased by default', () => {
    const { timeline } = planShot(
      { type: 'dolly', start: vec(0, 70, 0), end: vec(0, 70, 50) },
      span,
    );
    const pos = timeline.positionKeyframes;
    for (const k of pos) expect(wrapDegrees(k.yaw)).toBeCloseTo(0); // south
    // ease-in-out: the first step covers less distance than a middle step
    const first = distance(pos[0]!, pos[1]!);
    const mid = Math.floor(pos.length / 2);
    expect(first).toBeLessThan(distance(pos[mid]!, pos[mid + 1]!));
  });

  it('dolly interpolates explicit yaw the short way round', () => {
    const { timeline } = planShot(
      {
        type: 'dolly',
        start: { x: 0, y: 70, z: 0, yaw: 170, pitch: 0 },
        end: { x: 10, y: 70, z: 0, yaw: -170, pitch: 10 },
      },
      span,
    );
    expect(timeline.positionKeyframes.at(-1)?.yaw).toBeCloseTo(190);
    expectYawContinuous(timeline.positionKeyframes);
  });

  it('flyover looks forward and down by tilt', () => {
    const { timeline } = planShot(
      { type: 'flyover', start: vec(0, 0, 0), end: vec(100, 0, 0), altitude: 120, tilt: 35 },
      span,
    );
    for (const k of timeline.positionKeyframes) {
      expect(k.y).toBe(120);
      expect(k.yaw).toBeCloseTo(-90); // east
      expect(k.pitch).toBeCloseTo(35);
    }
    expect(() =>
      planShot({ type: 'flyover', start: vec(0, 0, 0), end: vec(0, 50, 0) }, span),
    ).toThrow(UserInputError);
  });

  it('crane rises vertically', () => {
    const { timeline } = planShot(
      { type: 'crane', position: vec(5, 64, 5), rise: 30, lookAt: vec(5, 64, 25) },
      span,
    );
    const pos = timeline.positionKeyframes;
    expect(pos[0]?.y).toBe(64);
    expect(pos.at(-1)?.y).toBe(94);
    for (const k of pos) {
      expect(k.x).toBe(5);
      expect(k.z).toBe(5);
    }
    expect((pos.at(-1)?.pitch ?? 0) > (pos[0]?.pitch ?? 0)).toBe(true);
    expect(() => planShot({ type: 'crane', position: vec(0, 0, 0), rise: 0 }, span)).toThrow(
      UserInputError,
    );
  });

  it('static holds one pose for the whole shot', () => {
    const { timeline } = planShot(
      { type: 'static', position: vec(0, 80, 0), lookAt: center },
      span,
    );
    expect(timeline.positionKeyframes).toHaveLength(2);
    const [a, b] = timeline.positionKeyframes;
    expect({ ...a, videoMs: 0 }).toEqual({ ...b, videoMs: 0 });
    expect(b?.videoMs).toBe(15_000);
  });

  it('reveal pulls back and rises while looking at the target', () => {
    const { timeline } = planShot(
      {
        type: 'reveal',
        target: center,
        startDistance: 3,
        endDistance: 50,
        startHeight: 1,
        endHeight: 25,
      },
      span,
    );
    const pos = timeline.positionKeyframes;
    expect(horizontalDistance(pos[0]!, center)).toBeCloseTo(3, 2);
    expect(horizontalDistance(pos.at(-1)!, center)).toBeCloseTo(50, 2);
    expect(pos.at(-1)?.y).toBeCloseTo(89, 2);
    for (const k of pos) expectLooksAt(k, center);
  });
});

describe('follow', () => {
  // Walk east along +X at 4 blocks/s, with a 180° turn halfway (wrap-around test for heading).
  const track: TrackPoint[] = [];
  for (let t = 0; t <= 20_000; t += 250) {
    const s = t / 1000;
    const x = s <= 10 ? s * 4 : 40 - (s - 10) * 4;
    track.push({ replayMs: 100_000 + t, x, y: 64, z: 0, yaw: s <= 10 ? -90 : 90, pitch: 0 });
  }

  it('stays behind and above the entity, looking at it', () => {
    const shot = planShot(
      { type: 'follow', track, distance: 6, height: 3, smoothingMs: 0 },
      { fromMs: 100_000, toMs: 108_000 },
    );
    const pos = shot.timeline.positionKeyframes;
    expect(pos[0]?.videoMs).toBe(0);
    expect(pos.at(-1)?.videoMs).toBe(8_000);
    // Moving east: camera is west of (behind) the subject.
    const mid = pos[Math.floor(pos.length / 2)]!;
    const subjectX = (mid.videoMs / 1000) * 4;
    expect(mid.x).toBeCloseTo(subjectX - 6, 0);
    expect(mid.y).toBeCloseTo(67, 1);
    expect(wrapDegrees(mid.yaw)).toBeCloseTo(-90, 0); // looking east
    expectYawContinuous(pos);
  });

  it('keeps yaw continuous through a turn-around and limits keyframe density', () => {
    const shot = planShot({ type: 'follow', track }, { fromMs: 100_000, toMs: 120_000 });
    const pos = shot.timeline.positionKeyframes;
    expectYawContinuous(pos);
    for (let i = 1; i < pos.length - 1; i++) {
      expect((pos[i]?.videoMs ?? 0) - (pos[i - 1]?.videoMs ?? 0)).toBeGreaterThanOrEqual(250);
    }
    expect(validateTimeline(shot.timeline)).toEqual([]);
  });

  it('starts behind the walking direction when the entity stands still first', () => {
    // Stands at x=0 facing north (yaw 180) for 2 s, then walks east at 4 blocks/s.
    const standThenWalk: TrackPoint[] = [];
    for (let t = 0; t <= 8_000; t += 250) {
      const x = t <= 2_000 ? 0 : ((t - 2_000) / 1000) * 4;
      standThenWalk.push({ replayMs: 100_000 + t, x, y: 64, z: 0, yaw: 180, pitch: 0 });
    }
    const shot = planShot(
      { type: 'follow', track: standThenWalk, smoothingMs: 0 },
      { fromMs: 100_000, toMs: 108_000 },
    );
    const pos = shot.timeline.positionKeyframes;
    // Already behind (west of) the subject while it stands, so no swing when it starts walking.
    expect(pos[0]!.x).toBeCloseTo(-6, 0);
    for (const k of pos) expect(wrapDegrees(k.yaw)).toBeCloseTo(-90, 0);
  });

  it('limits how fast the camera swings round on a sudden turn', () => {
    const shot = planShot(
      { type: 'follow', track, smoothingMs: 0, maxTurnRate: 45 },
      { fromMs: 100_000, toMs: 120_000 },
    );
    const pos = shot.timeline.positionKeyframes;
    for (let i = 1; i < pos.length; i++) {
      const dt = (pos[i]!.videoMs - pos[i - 1]!.videoMs) / 1000 || 1;
      expect(Math.abs(pos[i]!.yaw - pos[i - 1]!.yaw) / dt).toBeLessThanOrEqual(45 * 1.15);
    }
  });

  it('errors when the entity is absent', () => {
    expect(() => planShot({ type: 'follow', track: [] }, { fromMs: 0, toMs: 5000 })).toThrow(
      /fewer than 2/,
    );
  });

  it('warns when the track does not cover the whole span', () => {
    const shot = planShot({ type: 'follow', track }, { fromMs: 95_000, toMs: 110_000 });
    expect(shot.warnings.join(' ')).toMatch(/only tracked/);
  });
});

describe('analysis', () => {
  it('measures path length and speed of an orbit', () => {
    const { timeline } = planShot(
      { type: 'orbit', center, radius: 20, degrees: 360 },
      { fromMs: 0, toMs: 30_000 },
    );
    const a = analyzeTimeline(timeline);
    expect(a.pathLength).toBeGreaterThan(2 * Math.PI * 20 * 0.97);
    expect(a.pathLength).toBeLessThan(2 * Math.PI * 20 * 1.05);
    expect(a.maxSpeed).toBeLessThan(6);
    expect(a.warnings).toEqual([]);
  });

  it('flags extremely fast cameras', () => {
    const { timeline } = planShot(
      { type: 'dolly', start: vec(0, 70, 0), end: vec(1000, 70, 0) },
      { fromMs: 0, toMs: 2000 },
    );
    expect(analyzeTimeline(timeline).warnings.join(' ')).toMatch(/extremely fast/);
  });

  it('the evaluated path passes through the keyframes', () => {
    const { timeline } = planShot({ type: 'orbit', center, degrees: 200 }, span);
    for (const k of timeline.positionKeyframes) {
      const p = samplePose(timeline.positionKeyframes, timeline.interpolator, k.videoMs);
      expect(p.x).toBeCloseTo(k.x, 6);
      expect(p.yaw).toBeCloseTo(k.yaw, 6);
    }
  });
});
