import type { Entity, OpenStatus, TrackPoint } from '../bridge/types.js';
import { ReplayMcpError } from '../errors.js';
import { formatTime } from '../time/time.js';
import type { AppContext } from './context.js';

const SELF_ALIASES = new Set(['me', 'self', 'recording', 'recorder', 'recording player', 'player']);
const MAX_POINTS = 2000;
export const MIN_STEP_MS = 250;
/** Replay positions (fractions of the duration) checked when no player is present right now. */
const SAMPLE_FRACTIONS = [0.05, 0.5, 0.95] as const;

export interface ResolvedEntity {
  entityId: number;
  label: string;
}

export interface PlayerCandidate {
  entityId: number;
  name: string | undefined;
}

/**
 * The replay doesn't say who recorded it and several players are present, so "me" is ambiguous.
 * The message lists the players so the model can ask the user which one they are.
 */
export class AmbiguousRecordingPlayerError extends ReplayMcpError {
  override name = 'AmbiguousRecordingPlayerError';

  constructor(readonly candidates: readonly PlayerCandidate[]) {
    super(
      `This replay doesn't record which player made it, and ${candidates.length} players are in it: ` +
        `${candidates.map(fmtCandidate).join(', ')}.`,
      'Ask the user which player they are, then pass that player name or entity id instead of "me".',
    );
  }
}

function fmtCandidate(c: PlayerCandidate): string {
  return `${c.name ?? 'unnamed player'} (id ${c.entityId})`;
}

async function playersNow(ctx: AppContext): Promise<Entity[]> {
  const { entities } = await ctx.bridge.call('world.entities', {
    types: ['minecraft:player'],
    radius: 100_000,
    limit: 100,
  });
  return entities;
}

/**
 * The player who recorded the replay. Replay Mod only knows its entity id for server
 * recordings (`recordingPlayerEntityId`); for singleplayer recordings (null) it is the only
 * player entity in the replay. Looks at the current time first and, if no player is there,
 * at a few sampled times (seeking, then returning to the original time).
 * Throws {@link AmbiguousRecordingPlayerError} when several players are present.
 */
export async function resolveRecordingPlayer(
  ctx: AppContext,
  status: OpenStatus,
): Promise<ResolvedEntity> {
  const known = status.replay.recordingPlayerEntityId;
  if (known !== null) return { entityId: known, label: 'the recording player' };
  const cached = ctx.recorderCache.get(status.replay.name);
  if (cached) return cached;

  const found = new Map<number, PlayerCandidate>();
  const collect = (entities: Entity[]): number => {
    for (const e of entities) {
      if (found.get(e.id)?.name === undefined) found.set(e.id, { entityId: e.id, name: e.name });
    }
    return found.size;
  };
  collect(await playersNow(ctx));
  if (found.size === 0 && status.state === 'IDLE') {
    const original = status.replayMs;
    try {
      for (const fraction of SAMPLE_FRACTIONS) {
        const replayMs = Math.round(status.replay.durationMs * fraction);
        await ctx.bridge.call('time.seek', { replayMs });
        // Stop early once the answer can only be "ambiguous".
        if (collect(await playersNow(ctx)) > 1) break;
      }
    } finally {
      await ctx.bridge.call('time.seek', { replayMs: original }).catch(() => undefined);
    }
  }

  const candidates = [...found.values()];
  const only = candidates[0];
  if (candidates.length === 1 && only) {
    const resolved = {
      entityId: only.entityId,
      label: `${only.name ?? 'the recording player'} (the only player in the replay)`,
    };
    ctx.recorderCache.set(status.replay.name, resolved);
    return resolved;
  }
  if (candidates.length === 0) {
    throw new ReplayMcpError(
      `No player entity found in this replay (checked ${formatTime(status.replayMs)} and ${SAMPLE_FRACTIONS.length} other times).`,
      'Seek to a time when the player is visible and retry, or pass a player name or entity id.',
    );
  }
  throw new AmbiguousRecordingPlayerError(candidates);
}

/**
 * Resolve "me" / a player name / an entity id to an entity id.
 * Names are looked up among players present at the current replay time.
 */
export async function resolveEntity(
  ctx: AppContext,
  status: OpenStatus,
  who: string | number,
): Promise<ResolvedEntity> {
  if (typeof who === 'number' || /^\d+$/.test(who.trim())) {
    const entityId = Number(who);
    return { entityId, label: `entity ${entityId}` };
  }
  const name = who.trim();
  if (SELF_ALIASES.has(name.toLowerCase())) return resolveRecordingPlayer(ctx, status);
  const entities = await playersNow(ctx);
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

/**
 * Resolve "me" / a player name to the name the game knows the player by. A name that nobody has
 * right now is kept as it is: the player may only show up later in the replay.
 */
export async function resolvePlayerName(
  ctx: AppContext,
  status: OpenStatus,
  who: string,
): Promise<string> {
  const name = who.trim();
  const isSelf = SELF_ALIASES.has(name.toLowerCase());
  const players = await playersNow(ctx);
  if (!isSelf) return players.find((e) => sameName(e.name, name))?.name ?? name;
  const { entityId } = await resolveRecordingPlayer(ctx, status);
  const self = players.find((e) => e.id === entityId)?.name;
  if (self) return self;
  throw new ReplayMcpError(
    'The recording player is not there at the current replay time, so their name is unknown.',
    'Pass the player name instead of "me", or seek to a time when they are there.',
  );
}

export function sameName(a: string | undefined, b: string): boolean {
  return a?.toLowerCase() === b.toLowerCase();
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
