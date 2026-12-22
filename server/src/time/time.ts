/**
 * Human-friendly time parsing and formatting.
 *
 * Accepted inputs (all resolve to integer milliseconds):
 *   "2:10"        → 130 000   (m:ss)
 *   "1:02:03"     → 3 723 000 (h:mm:ss)
 *   "2:10.5"      → 130 500   (fractional seconds)
 *   "130s"        → 130 000
 *   "130.5s"      → 130 500
 *   "1500ms"      → 1 500
 *   "2m10s"       → 130 000
 *   "2m", "1h"    → minutes / hours
 *   130, "130"    → 130 000   (plain numbers are seconds)
 */

export class TimeParseError extends Error {
  override readonly name = 'TimeParseError';
}

/** A time value as a tool caller may supply it. */
export type TimeInput = string | number;

const UNIT_MS: Record<string, number> = {
  ms: 1,
  s: 1_000,
  sec: 1_000,
  m: 60_000,
  min: 60_000,
  h: 3_600_000,
};

const NUMBER = String.raw`\d+(?:\.\d+)?|\.\d+`;
const COLON_RE = new RegExp(String.raw`^(\d+):(\d{1,2})(?::(\d{1,2}))?(?:\.(\d+))?$`);
const UNITS_RE = new RegExp(String.raw`^(?:(${NUMBER})\s*(ms|sec|min|s|m|h))+$`);
const UNIT_PART_RE = new RegExp(String.raw`(${NUMBER})\s*(ms|sec|min|s|m|h)`, 'g');
const PLAIN_RE = new RegExp(String.raw`^(?:${NUMBER})$`);

/** Parse a time value into integer milliseconds. Throws {@link TimeParseError} on bad input. */
export function parseTime(input: TimeInput): number {
  if (typeof input === 'number') {
    if (!Number.isFinite(input) || input < 0) {
      throw new TimeParseError(`Time must be a non-negative number of seconds, got ${input}.`);
    }
    return Math.round(input * 1000);
  }

  const text = input.trim().toLowerCase().replace(/\s+/g, '');
  if (text === '') throw new TimeParseError('Time is empty.');

  const colon = COLON_RE.exec(text);
  if (colon) {
    const [, a, b, c, frac] = colon;
    const parts = [a, b, c].filter((p): p is string => p !== undefined).map(Number);
    let seconds: number;
    if (parts.length === 2) {
      const [m = 0, s = 0] = parts;
      if (s >= 60) throw new TimeParseError(`Seconds must be < 60 in "${input}".`);
      seconds = m * 60 + s;
    } else {
      const [h = 0, m = 0, s = 0] = parts;
      if (m >= 60 || s >= 60)
        throw new TimeParseError(`Minutes/seconds must be < 60 in "${input}".`);
      seconds = h * 3600 + m * 60 + s;
    }
    const fraction = frac === undefined ? 0 : Number(`0.${frac}`);
    return Math.round((seconds + fraction) * 1000);
  }

  if (UNITS_RE.test(text)) {
    let ms = 0;
    for (const match of text.matchAll(UNIT_PART_RE)) {
      const [, value = '0', unit = 's'] = match;
      ms += Number(value) * (UNIT_MS[unit] ?? 1000);
    }
    return Math.round(ms);
  }

  if (PLAIN_RE.test(text)) return Math.round(Number(text) * 1000);

  throw new TimeParseError(
    `Can't read time "${input}". Use "2:10", "1:02:03", "130s", "130.5s", "1500ms" or a number of seconds.`,
  );
}

/** Parse an optional time value. */
export function parseOptionalTime(input: TimeInput | undefined): number | undefined {
  return input === undefined ? undefined : parseTime(input);
}

/** Format milliseconds as "m:ss.mmm" (or "h:mm:ss.mmm" past an hour). Negative values get a "-" prefix. */
export function formatTime(ms: number): string {
  const sign = ms < 0 ? '-' : '';
  const total = Math.round(Math.abs(ms));
  const millis = total % 1000;
  const totalSeconds = Math.floor(total / 1000);
  const s = totalSeconds % 60;
  const totalMinutes = Math.floor(totalSeconds / 60);
  const m = totalMinutes % 60;
  const h = Math.floor(totalMinutes / 60);
  const ss = String(s).padStart(2, '0');
  const mmm = String(millis).padStart(3, '0');
  return h > 0
    ? `${sign}${h}:${String(m).padStart(2, '0')}:${ss}.${mmm}`
    : `${sign}${totalMinutes}:${ss}.${mmm}`;
}

/** Compact duration: "15s", "1.5s", "2m 05s". */
export function formatDuration(ms: number): string {
  const seconds = ms / 1000;
  if (seconds < 60) {
    const rounded = Math.round(seconds * 10) / 10;
    return `${rounded}s`;
  }
  const m = Math.floor(seconds / 60);
  const s = Math.round(seconds - m * 60);
  return `${m}m ${String(s).padStart(2, '0')}s`;
}
