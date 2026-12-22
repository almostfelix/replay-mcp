import { describe, expect, it } from 'vitest';
import type { Timeline } from '../src/bridge/types.js';
import { analyzeTimeline, validateTimeline } from '../src/shots/validate.js';

const kf = (videoMs: number, x = 0, yaw = 0) => ({
  videoMs,
  x,
  y: 70,
  z: 0,
  yaw,
  pitch: 0,
  roll: 0,
  spectate: null,
});

function timeline(overrides: Partial<Timeline> = {}): Timeline {
  return {
    interpolator: 'catmull-rom',
    alpha: 0.5,
    positionKeyframes: [kf(0), kf(5000, 10)],
    timeKeyframes: [
      { videoMs: 0, replayMs: 1000 },
      { videoMs: 5000, replayMs: 6000 },
    ],
    ...overrides,
  };
}

describe('validateTimeline', () => {
  it('accepts a minimal valid timeline', () => {
    expect(validateTimeline(timeline(), 10_000)).toEqual([]);
  });

  it('requires two keyframes of each kind', () => {
    const problems = validateTimeline(timeline({ positionKeyframes: [kf(0)], timeKeyframes: [] }));
    expect(problems).toHaveLength(2);
  });

  it('requires strictly increasing video times', () => {
    const problems = validateTimeline(timeline({ positionKeyframes: [kf(0), kf(0, 5)] }));
    expect(problems.join()).toMatch(/greater than the previous/);
  });

  it('checks replay range and finiteness', () => {
    const problems = validateTimeline(
      timeline({
        positionKeyframes: [kf(0), { ...kf(1000), x: Number.NaN }],
        timeKeyframes: [
          { videoMs: 0, replayMs: -5 },
          { videoMs: 1000, replayMs: 20_000 },
        ],
      }),
      10_000,
    );
    expect(problems.join('\n')).toMatch(/x is not a finite/);
    expect(problems.join('\n')).toMatch(/negative/);
    expect(problems.join('\n')).toMatch(/past the end/);
  });

  it('rejects unknown interpolators', () => {
    expect(
      validateTimeline(timeline({ interpolator: 'bezier' as Timeline['interpolator'] })),
    ).toHaveLength(1);
  });
});

describe('analyzeTimeline', () => {
  it('warns about yaw jumps larger than 180° between keyframes', () => {
    const a = analyzeTimeline(timeline({ positionKeyframes: [kf(0, 0, 170), kf(5000, 1, -170)] }));
    expect(a.warnings.join(' ')).toMatch(/Yaw jumps/);
  });

  it('reports replay range and duration', () => {
    const a = analyzeTimeline(timeline());
    expect(a.durationVideoMs).toBe(5000);
    expect(a.replayFromMs).toBe(1000);
    expect(a.replayToMs).toBe(6000);
    expect(a.pathLength).toBeCloseTo(10, 3);
  });
});
