import { describe, expect, it } from 'vitest';
import { formatDuration, formatTime, parseTime, TimeParseError } from '../src/time/time.js';

describe('parseTime', () => {
  it.each([
    ['2:10', 130_000],
    ['0:05', 5_000],
    ['1:02:03', 3_723_000],
    ['2:10.5', 130_500],
    ['2:10.250', 130_250],
    ['130s', 130_000],
    ['130.5s', 130_500],
    ['1500ms', 1_500],
    ['2m10s', 130_000],
    ['2m 10s', 130_000],
    ['1h', 3_600_000],
    ['1.5min', 90_000],
    ['130', 130_000],
    ['  12.25 ', 12_250],
    ['.5s', 500],
    ['10 SEC', 10_000],
  ])('parses %j as %d ms', (input, expected) => {
    expect(parseTime(input)).toBe(expected);
  });

  it('treats numbers as seconds', () => {
    expect(parseTime(130)).toBe(130_000);
    expect(parseTime(0.25)).toBe(250);
    expect(parseTime(0)).toBe(0);
  });

  it.each(['', 'abc', '2:75', '1:60:00', '-5', '5x', '1:2:3:4', '2:10s'])('rejects %j', (input) => {
    expect(() => parseTime(input)).toThrow(TimeParseError);
  });

  it('rejects negative and non-finite numbers', () => {
    expect(() => parseTime(-1)).toThrow(TimeParseError);
    expect(() => parseTime(Number.NaN)).toThrow(TimeParseError);
    expect(() => parseTime(Number.POSITIVE_INFINITY)).toThrow(TimeParseError);
  });
});

describe('formatTime', () => {
  it.each([
    [0, '0:00.000'],
    [130_000, '2:10.000'],
    [130_500, '2:10.500'],
    [59_999, '0:59.999'],
    [3_723_004, '1:02:03.004'],
    [-1_500, '-0:01.500'],
    [612_000, '10:12.000'],
  ])('formats %d as %s', (ms, expected) => {
    expect(formatTime(ms)).toBe(expected);
  });

  it('round-trips through parseTime', () => {
    for (const ms of [0, 1, 999, 130_000, 3_723_004, 7_200_123]) {
      expect(parseTime(formatTime(ms))).toBe(ms);
    }
  });
});

describe('formatDuration', () => {
  it('formats short and long durations', () => {
    expect(formatDuration(15_000)).toBe('15s');
    expect(formatDuration(1_500)).toBe('1.5s');
    expect(formatDuration(125_000)).toBe('2m 05s');
  });
});
