import type { TrackPoint, Vec3 } from './bridge/types.js';

export interface DwellCluster {
  /** Mean position of the samples in the cluster. */
  center: Vec3;
  /** Total time spent there, in replay ms. */
  dwellMs: number;
  /** Share of the tracked time (0..1). */
  share: number;
  firstMs: number;
  lastMs: number;
  /** Separate visits (gaps > 30 s start a new visit). */
  visits: number;
  /** Bounding box of the samples (x/z). */
  extent: { minX: number; maxX: number; minZ: number; maxZ: number };
}

export interface DwellOptions {
  cellSize?: number;
  /** Max clusters to return. */
  limit?: number;
}

const VISIT_GAP_MS = 30_000;

/**
 * Rank places by how long the entity stayed there ("base"/"home" heuristic).
 * Positions are binned into `cellSize` cells on x/z; each sample counts for the time until the
 * next one. Neighbouring hot cells are merged so a base straddling a boundary is one result.
 */
export function findDwellClusters(
  points: readonly TrackPoint[],
  options: DwellOptions = {},
): DwellCluster[] {
  const cellSize = options.cellSize ?? 16;
  const limit = options.limit ?? 5;
  const sorted = [...points].sort((a, b) => a.replayMs - b.replayMs);
  if (sorted.length === 0) return [];

  // Typical sample spacing caps the weight of a sample followed by a gap (entity absent).
  const gaps = sorted.slice(1).map((p, i) => p.replayMs - (sorted[i]?.replayMs ?? p.replayMs));
  const typicalGap = median(gaps) ?? 1000;

  interface Cell {
    key: string;
    ix: number;
    iz: number;
    weight: number;
    sx: number;
    sy: number;
    sz: number;
    samples: TrackPoint[];
  }
  const cells = new Map<string, Cell>();
  sorted.forEach((p, i) => {
    const next = sorted[i + 1];
    const weight = next ? Math.min(next.replayMs - p.replayMs, typicalGap * 2) : typicalGap;
    const ix = Math.floor(p.x / cellSize);
    const iz = Math.floor(p.z / cellSize);
    const key = `${ix},${iz}`;
    let cell = cells.get(key);
    if (!cell) {
      cell = { key, ix, iz, weight: 0, sx: 0, sy: 0, sz: 0, samples: [] };
      cells.set(key, cell);
    }
    cell.weight += weight;
    cell.sx += p.x * weight;
    cell.sy += p.y * weight;
    cell.sz += p.z * weight;
    cell.samples.push(p);
  });

  // Greedy merge: take the hottest unassigned cell, absorb unassigned neighbours (8-connected).
  const ranked = [...cells.values()].sort((a, b) => b.weight - a.weight);
  const assigned = new Set<string>();
  const totalWeight = ranked.reduce((sum, c) => sum + c.weight, 0);
  const clusters: DwellCluster[] = [];
  for (const seed of ranked) {
    if (assigned.has(seed.key)) continue;
    const members = [seed];
    assigned.add(seed.key);
    for (let dx = -1; dx <= 1; dx++) {
      for (let dz = -1; dz <= 1; dz++) {
        const neighbour = cells.get(`${seed.ix + dx},${seed.iz + dz}`);
        if (neighbour && !assigned.has(neighbour.key) && neighbour.weight <= seed.weight) {
          members.push(neighbour);
          assigned.add(neighbour.key);
        }
      }
    }
    const weight = members.reduce((s, c) => s + c.weight, 0);
    const samples = members.flatMap((c) => c.samples).sort((a, b) => a.replayMs - b.replayMs);
    let visits = 0;
    let prevMs = -Infinity;
    for (const s of samples) {
      if (s.replayMs - prevMs > VISIT_GAP_MS) visits++;
      prevMs = s.replayMs;
    }
    clusters.push({
      center: {
        x: members.reduce((s, c) => s + c.sx, 0) / weight,
        y: members.reduce((s, c) => s + c.sy, 0) / weight,
        z: members.reduce((s, c) => s + c.sz, 0) / weight,
      },
      dwellMs: weight,
      share: totalWeight > 0 ? weight / totalWeight : 0,
      firstMs: samples[0]?.replayMs ?? 0,
      lastMs: samples.at(-1)?.replayMs ?? 0,
      visits,
      extent: {
        minX: Math.min(...samples.map((s) => s.x)),
        maxX: Math.max(...samples.map((s) => s.x)),
        minZ: Math.min(...samples.map((s) => s.z)),
        maxZ: Math.max(...samples.map((s) => s.z)),
      },
    });
    if (clusters.length >= limit) break;
  }
  return clusters;
}

function median(values: readonly number[]): number | undefined {
  if (values.length === 0) return undefined;
  const sorted = [...values].sort((a, b) => a - b);
  return sorted[Math.floor(sorted.length / 2)];
}

/** Total horizontal+vertical distance travelled along a track. */
export function trackLength(points: readonly TrackPoint[]): number {
  let total = 0;
  for (let i = 1; i < points.length; i++) {
    const a = points[i - 1];
    const b = points[i];
    if (a && b) total += Math.hypot(b.x - a.x, b.y - a.y, b.z - a.z);
  }
  return total;
}
