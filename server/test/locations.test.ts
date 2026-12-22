import { describe, expect, it } from 'vitest';
import type { TrackPoint } from '../src/bridge/types.js';
import { findDwellClusters, trackLength } from '../src/locations.js';
import { BASE, MINE, recordingPlayerAt } from './fake-bridge.js';

function track(fromMs: number, toMs: number, stepMs: number): TrackPoint[] {
  const out: TrackPoint[] = [];
  for (let t = fromMs; t <= toMs; t += stepMs)
    out.push({ replayMs: t, ...recordingPlayerAt(t), yaw: 0, pitch: 0 });
  return out;
}

describe('findDwellClusters', () => {
  it('ranks the base first and the mine second', () => {
    const clusters = findDwellClusters(track(0, 612_000, 1000));
    expect(clusters.length).toBeGreaterThanOrEqual(2);
    const [base, mine] = clusters;
    expect(Math.hypot((base?.center.x ?? 0) - BASE.x, (base?.center.z ?? 0) - BASE.z)).toBeLessThan(
      8,
    );
    expect(Math.hypot((mine?.center.x ?? 0) - MINE.x, (mine?.center.z ?? 0) - MINE.z)).toBeLessThan(
      8,
    );
    expect(base?.dwellMs).toBeGreaterThan(300_000);
    expect(base?.share).toBeGreaterThan(0.5);
    expect(base?.visits).toBe(2); // before and after the mine trip
  });

  it('does not over-weight samples separated by gaps (entity absent)', () => {
    const points: TrackPoint[] = [
      { replayMs: 0, x: 0, y: 64, z: 0, yaw: 0, pitch: 0 },
      { replayMs: 1000, x: 0, y: 64, z: 0, yaw: 0, pitch: 0 },
      { replayMs: 2000, x: 0, y: 64, z: 0, yaw: 0, pitch: 0 },
      // absent for 10 minutes, then shows up elsewhere for 5 s
      ...Array.from({ length: 6 }, (_, i) => ({
        replayMs: 602_000 + i * 1000,
        x: 500,
        y: 64,
        z: 500,
        yaw: 0,
        pitch: 0,
      })),
    ];
    const clusters = findDwellClusters(points);
    expect(clusters[0]?.center.x).toBe(500);
  });

  it('handles empty input and respects the limit', () => {
    expect(findDwellClusters([])).toEqual([]);
    expect(findDwellClusters(track(0, 612_000, 1000), { limit: 1 })).toHaveLength(1);
  });
});

describe('trackLength', () => {
  it('sums segment lengths', () => {
    const pts: TrackPoint[] = [
      { replayMs: 0, x: 0, y: 0, z: 0, yaw: 0, pitch: 0 },
      { replayMs: 1, x: 3, y: 4, z: 0, yaw: 0, pitch: 0 },
      { replayMs: 2, x: 3, y: 4, z: 10, yaw: 0, pitch: 0 },
    ];
    expect(trackLength(pts)).toBe(15);
  });
});
