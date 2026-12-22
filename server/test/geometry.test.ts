import { describe, expect, it } from 'vitest';
import {
  bearingOffset,
  directionOf,
  ease,
  lookAngles,
  pitchOf,
  round,
  unwrapAngle,
  unwrapYaws,
  vec,
  wrapDegrees,
  yawOf,
} from '../src/shots/geometry.js';

describe('Minecraft yaw/pitch convention', () => {
  it('maps compass directions to yaw', () => {
    expect(yawOf(vec(0, 0, 1))).toBeCloseTo(0); // south (+Z)
    expect(yawOf(vec(-1, 0, 0))).toBeCloseTo(90); // west (−X)
    expect(Math.abs(yawOf(vec(0, 0, -1)))).toBeCloseTo(180); // north
    expect(yawOf(vec(1, 0, 0))).toBeCloseTo(-90); // east
  });

  it('pitch is positive looking down', () => {
    expect(pitchOf(vec(1, -1, 0))).toBeCloseTo(45);
    expect(pitchOf(vec(1, 1, 0))).toBeCloseTo(-45);
    expect(pitchOf(vec(0, 0, 1))).toBeCloseTo(0);
  });

  it('directionOf inverts yawOf/pitchOf', () => {
    for (const [yaw, pitch] of [
      [0, 0],
      [90, 30],
      [-135, -20],
      [170, 60],
    ] as const) {
      const d = directionOf(yaw, pitch);
      expect(wrapDegrees(yawOf(d) - yaw)).toBeCloseTo(0);
      expect(pitchOf(d)).toBeCloseTo(pitch);
    }
  });

  it('bearingOffset points the way yaw does', () => {
    const o = bearingOffset(90);
    expect(o.x).toBeCloseTo(-1);
    expect(o.z).toBeCloseTo(0);
  });

  it('lookAngles from a camera to a target', () => {
    const a = lookAngles(vec(0, 10, 0), vec(0, 0, 10));
    expect(a.yaw).toBeCloseTo(0);
    expect(a.pitch).toBeCloseTo(45);
    expect(lookAngles(vec(0, 10, 0), vec(0, 0, 0)).pitch).toBe(90);
    expect(lookAngles(vec(0, 0, 0), vec(0, 5, 0)).pitch).toBe(-90);
  });
});

describe('yaw unwrapping', () => {
  it('wraps into (-180, 180]', () => {
    expect(wrapDegrees(190)).toBe(-170);
    expect(wrapDegrees(-190)).toBe(170);
    expect(wrapDegrees(180)).toBe(180);
    expect(wrapDegrees(-180)).toBe(180);
    expect(wrapDegrees(720)).toBe(0);
  });

  it('keeps continuity across ±180', () => {
    expect(unwrapYaws([170, -175, -160])).toEqual([170, 185, 200]);
    expect(unwrapYaws([-170, 175, 160])).toEqual([-170, -185, -200]);
  });

  it('never jumps more than 180 between neighbours over several turns', () => {
    const raw = Array.from({ length: 100 }, (_, i) => wrapDegrees(i * 37));
    const out = unwrapYaws(raw);
    for (let i = 1; i < out.length; i++) {
      expect(Math.abs((out[i] ?? 0) - (out[i - 1] ?? 0))).toBeLessThanOrEqual(180);
      expect(wrapDegrees((out[i] ?? 0) - (raw[i] ?? 0))).toBeCloseTo(0);
    }
    expect(out.at(-1)).toBeCloseTo(99 * 37);
  });

  it('unwrapAngle picks the closest equivalent', () => {
    expect(unwrapAngle(-179, 540)).toBe(541);
    expect(unwrapAngle(10, -350)).toBe(-350);
  });
});

describe('helpers', () => {
  it('round drops negative zero', () => {
    expect(Object.is(round(-0.0001), 0)).toBe(true);
    expect(round(1.23456, 2)).toBe(1.23);
  });

  it('easing curves hit the endpoints and stay monotonic', () => {
    for (const e of ['linear', 'ease-in', 'ease-out', 'ease-in-out'] as const) {
      expect(ease(0, e)).toBe(0);
      expect(ease(1, e)).toBe(1);
      let prev = 0;
      for (let t = 0; t <= 1.0001; t += 0.05) {
        const v = ease(t, e);
        expect(v).toBeGreaterThanOrEqual(prev - 1e-12);
        prev = v;
      }
    }
    expect(ease(0.5, 'ease-in-out')).toBeCloseTo(0.5);
  });
});
