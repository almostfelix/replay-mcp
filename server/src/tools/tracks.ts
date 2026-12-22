import type { Status, TrackPoint } from '../bridge/types.js';
import { ReplayMcpError } from '../errors.js';
import type { AppContext } from './context.js';

const SELF_ALIASES = new Set(['me', 'self', 'recording', 'recorder', 'recording player', 'player']);
const MAX_POINTS = 2000;
export const MIN_STEP_MS = 250;

export interface ResolvedEntity {
  entityId: number;
  label: string;
}

/**
 * Resolve "me" / a player name / an entity id to an entity id.
 * Names are looked up among players present at the current replay time.
 */
export async function resolveEntity(
  ctx: AppContext,
  status: Status & { replay: NonNullable<Status['replay']> },
  who: string | number,
): Promise<ResolvedEntity> {
  if (typeof who === 'number' || /^\d+$/.test(who.trim())) {
    const entityId = Number(who);
    return { entityId, label: `entity ${entityId}` };
  }
  const name = who.trim();
  if (SELF_ALIASES.has(name.toLowerCase())) {
    const id = status.replay.recordingPlayerEntityId;
    if (id === null) {
      throw new ReplayMcpError(
        'This replay has no recording player entity (e.g. it was recorded from a server-side camera).',
        'Pass a player name or entity id instead (see find_locations for players present).',
      );
    }
    return { entityId: id, label: 'the recording player' };
  }
  const { entities } = await ctx.bridge.call('world.entities', {
    types: ['minecraft:player'],
    radius: 100_000,
    limit: 100,
  });
  const match = entities.find((e) => e.name?.toLowerCase() === name.toLowerCase());
  if (match) return { entityId: match.id, label: match.name ?? name };
  const present = entities
    .map((e) => e.name)
    .filter((n): n is string => n !== undefined)
    .join(', ');
  throw new ReplayMcpError(
    `No player named "${name}" is present at the current replay time.`,
    present
      ? `Players present now: ${present}. Or use "me" for the recording player, or seek to a time when ${name} is online.`
      : 'No other players are present right now. Use "me" for the recording player, or seek to a time when they are online.',
  );
}

/** Pick a step that keeps the track under the bridge's point limit. */
export function autoStep(spanMs: number, target = 1000): number {
  return Math.max(MIN_STEP_MS, Math.ceil(spanMs / Math.min(target, MAX_POINTS)));
}

/** Fetch an entity track via world.track (cached per replay/entity/span/step). */
export async function getTrack(
  ctx: AppContext,
  replayName: string,
  entityId: number,
  fromMs: number,
  toMs: number,
  stepMs: number,
): Promise<TrackPoint[]> {
  const step = Math.max(MIN_STEP_MS, Math.round(stepMs), Math.ceil((toMs - fromMs) / MAX_POINTS));
  const key = `${replayName}:${entityId}:${fromMs}:${toMs}:${step}`;
  const cached = ctx.trackCache.get(key);
  if (cached) return cached;
  const { points } = await ctx.bridge.call('world.track', { entityId, fromMs, toMs, stepMs: step });
  ctx.trackCache.set(key, points);
  if (ctx.trackCache.size > 64) {
    const oldest = ctx.trackCache.keys().next().value;
    if (oldest !== undefined) ctx.trackCache.delete(oldest);
  }
  return points;
}
