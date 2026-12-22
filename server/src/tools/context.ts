import type { BridgeClient } from '../bridge/client.js';
import type { OpenStatus, Status, TrackPoint } from '../bridge/types.js';
import { BridgeUnavailableError, ReplayMcpError } from '../errors.js';
import type { ShotResult, ShotType } from '../shots/shots.js';
import type { TimelineAnalysis } from '../shots/validate.js';

export interface StoredPlan {
  id: string;
  type: ShotType;
  /** Replay the plan was made for (if known). */
  replayName: string | undefined;
  shot: ShotResult;
  analysis: TimelineAnalysis;
  warnings: string[];
  createdAt: number;
}

/** In-memory store of planned shots (most recent N). */
export class PlanStore {
  private readonly plans = new Map<string, StoredPlan>();
  private counter = 0;

  constructor(private readonly capacity = 32) {}

  add(plan: Omit<StoredPlan, 'id' | 'createdAt'>): StoredPlan {
    const id = `p${++this.counter}`;
    const stored: StoredPlan = { ...plan, id, createdAt: Date.now() };
    this.plans.set(id, stored);
    while (this.plans.size > this.capacity) {
      const oldest = this.plans.keys().next().value;
      if (oldest === undefined) break;
      this.plans.delete(oldest);
    }
    return stored;
  }

  get(id: string): StoredPlan {
    const plan = this.plans.get(id.trim());
    if (!plan) {
      const known = [...this.plans.keys()].slice(-5).join(', ') || 'none';
      throw new ReplayMcpError(
        `Unknown plan id "${id}".`,
        `Recent plan ids: ${known}. Plans live in memory and are lost when the MCP server restarts; call plan_shot again.`,
      );
    }
    return plan;
  }

  latest(): StoredPlan | undefined {
    return [...this.plans.values()].at(-1);
  }
}

export interface AppContext {
  bridge: BridgeClient;
  plans: PlanStore;
  /** Cached entity tracks keyed by `${replay}:${entityId}:${step}`. */
  trackCache: Map<string, TrackPoint[]>;
  /** Recording player inferred per replay name (when the replay doesn't say). */
  recorderCache: Map<string, { entityId: number; label: string }>;
}

export function createContext(bridge: BridgeClient): AppContext {
  return { bridge, plans: new PlanStore(), trackCache: new Map(), recorderCache: new Map() };
}

/**
 * Narrow a status to one with an open replay. The replay-specific fields are null while no
 * replay is open (PROTOCOL.md); defensively fill them in if a bridge leaves one out.
 */
export function asOpenStatus(status: Status): OpenStatus | undefined {
  if (!status.replay) return undefined;
  return {
    ...status,
    replay: status.replay,
    replayMs: status.replayMs ?? 0,
    speed: status.speed ?? 0,
    paused: status.paused ?? false,
    timeline: status.timeline ?? { positionKeyframes: 0, timeKeyframes: 0, durationVideoMs: 0 },
  };
}

/** Status with an open replay, or a clear error. */
export async function requireReplay(ctx: AppContext): Promise<OpenStatus> {
  const status = asOpenStatus(await ctx.bridge.call('status'));
  if (!status) {
    throw new ReplayMcpError(
      'No replay is open.',
      'Call list_replays, then open_replay with one of the names.',
    );
  }
  return status;
}

/** Status if the bridge is reachable, otherwise undefined (for tools that work offline). */
export async function tryStatus(ctx: AppContext): Promise<Status | undefined> {
  try {
    return await ctx.bridge.call('status');
  } catch (error) {
    if (error instanceof BridgeUnavailableError) return undefined;
    throw error;
  }
}
