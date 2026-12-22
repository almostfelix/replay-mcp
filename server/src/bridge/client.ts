import { z } from 'zod';
import {
  BridgeProtocolError,
  BridgeRpcError,
  BridgeUnavailableError,
  ReplayMcpError,
} from '../errors.js';
import { defaultBridgeFile, readBridgeInfo } from './discovery.js';
import type {
  BridgeInfo,
  BridgeMethod,
  BridgeState,
  ErrorKind,
  ParamsOf,
  ResultOf,
} from './types.js';

/** Per-method timeouts in ms. Seeks, opening replays and entity tracking can be slow. */
export const METHOD_TIMEOUTS: Partial<Record<BridgeMethod, number>> = {
  status: 5_000,
  'replay.open': 75_000,
  'replay.close': 30_000,
  'time.seek': 60_000,
  'world.track': 190_000,
  'world.surface': 30_000,
  screenshot: 60_000,
  'render.start': 30_000,
};
export const DEFAULT_TIMEOUT_MS = 15_000;

export interface BridgeClientOptions {
  /** Discovery file path. Defaults to $REPLAY_MCP_BRIDGE_FILE or ~/.replay-mcp/bridge.json. */
  bridgeFile?: string;
  /** Override timeouts per method (ms). */
  timeouts?: Partial<Record<BridgeMethod, number>>;
  /** Injected fetch (tests). */
  fetch?: typeof fetch;
}

export interface CallOptions {
  timeoutMs?: number;
  signal?: AbortSignal;
}

const ERROR_KINDS = [
  'NO_REPLAY',
  'BUSY',
  'INVALID_ARGUMENT',
  'NOT_FOUND',
  'TIMEOUT',
  'FFMPEG_MISSING',
  'REPLAY_MOD_ERROR',
  'INTERNAL',
] as const satisfies readonly ErrorKind[];

const RpcResponseSchema = z.union([
  z.object({ jsonrpc: z.literal('2.0'), id: z.unknown(), result: z.unknown() }),
  z.object({
    jsonrpc: z.literal('2.0'),
    id: z.unknown(),
    error: z.object({
      code: z.number(),
      message: z.string(),
      data: z
        .object({
          kind: z.string().optional(),
          hint: z.string().optional(),
          state: z.string().optional(),
          problems: z.array(z.string()).optional(),
        })
        .loose()
        .optional(),
    }),
  }),
]);

/** Why a request never got an answer: lets the client decide whether re-discovery may help. */
class TransportFailure extends Error {
  constructor(
    readonly reason: 'connect' | 'unauthorized',
    message: string,
    options?: ErrorOptions,
  ) {
    super(message, options);
  }
}

/**
 * JSON-RPC client for the Replay MCP mod's localhost bridge.
 *
 * The discovery file is read lazily and re-read whenever a request can't be
 * delivered (connection refused, 401), so restarting Minecraft is handled
 * transparently.
 */
export class BridgeClient {
  readonly bridgeFile: string;
  private readonly timeouts: Partial<Record<BridgeMethod, number>>;
  private readonly fetchImpl: typeof fetch;
  private info: BridgeInfo | undefined;
  private nextId = 1;

  constructor(options: BridgeClientOptions = {}) {
    this.bridgeFile = options.bridgeFile ?? defaultBridgeFile();
    this.timeouts = { ...METHOD_TIMEOUTS, ...options.timeouts };
    this.fetchImpl = options.fetch ?? fetch;
  }

  /** Current discovery info (reads the file if needed). */
  async getInfo(refresh = false): Promise<BridgeInfo> {
    if (refresh || this.info === undefined) {
      this.info = undefined;
      this.info = await readBridgeInfo(this.bridgeFile);
    }
    return this.info;
  }

  /** Base URL of the bridge, e.g. http://127.0.0.1:51234. */
  async baseUrl(refresh = false): Promise<string> {
    const info = await this.getInfo(refresh);
    return `http://127.0.0.1:${info.port}`;
  }

  /** Call a bridge method. Throws {@link BridgeRpcError}, {@link BridgeUnavailableError}, … */
  async call<M extends BridgeMethod>(
    method: M,
    ...args: undefined extends ParamsOf<M>
      ? [params?: ParamsOf<M>, options?: CallOptions]
      : [params: ParamsOf<M>, options?: CallOptions]
  ): Promise<ResultOf<M>> {
    const [params, options] = args;
    const timeoutMs = options?.timeoutMs ?? this.timeouts[method] ?? DEFAULT_TIMEOUT_MS;

    let info = await this.getInfo();
    try {
      return await this.send(info, method, params, timeoutMs, options?.signal);
    } catch (error) {
      if (!(error instanceof TransportFailure)) throw error;
      // Minecraft may have restarted with a new port/token: re-read discovery and retry once.
      const previous = info;
      info = await this.getInfo(true);
      if (info.port === previous.port && info.token === previous.token) {
        throw this.transportError(error, info);
      }
      try {
        return await this.send(info, method, params, timeoutMs, options?.signal);
      } catch (retryError) {
        if (retryError instanceof TransportFailure) throw this.transportError(retryError, info);
        throw retryError;
      }
    }
  }

  /** GET /health without auth. Resolves to true if the bridge answers. */
  async health(timeoutMs = 2_000): Promise<boolean> {
    try {
      const url = `${await this.baseUrl(true)}/health`;
      const res = await this.fetchImpl(url, { signal: AbortSignal.timeout(timeoutMs) });
      return res.ok;
    } catch {
      return false;
    }
  }

  private transportError(error: TransportFailure, info: BridgeInfo): ReplayMcpError {
    if (error.reason === 'unauthorized') {
      return new BridgeProtocolError(
        'The bridge rejected our token (HTTP 401) even after re-reading the discovery file.',
        `Another program may be using port ${info.port}, or ${this.bridgeFile} is stale. Restart Minecraft.`,
      );
    }
    return new BridgeUnavailableError(
      `nothing answers on 127.0.0.1:${info.port} (from ${this.bridgeFile}). ` +
        'Minecraft is probably closed or crashed and left a stale discovery file.',
      { cause: error },
    );
  }

  private async send<M extends BridgeMethod>(
    info: BridgeInfo,
    method: M,
    params: ParamsOf<M> | undefined,
    timeoutMs: number,
    signal: AbortSignal | undefined,
  ): Promise<ResultOf<M>> {
    const id = this.nextId++;
    const body = JSON.stringify({ jsonrpc: '2.0', id, method, params: params ?? {} });
    const timeoutSignal = AbortSignal.timeout(timeoutMs);
    const combined = signal ? AbortSignal.any([signal, timeoutSignal]) : timeoutSignal;

    let res: Response;
    try {
      res = await this.fetchImpl(`http://127.0.0.1:${info.port}/rpc`, {
        method: 'POST',
        headers: { 'content-type': 'application/json', authorization: `Bearer ${info.token}` },
        body,
        signal: combined,
      });
    } catch (error) {
      if (timeoutSignal.aborted) throw this.timeoutError(method, timeoutMs);
      if (signal?.aborted) throw new ReplayMcpError(`Request ${method} was cancelled.`);
      throw new TransportFailure('connect', `fetch failed for ${method}`, { cause: error });
    }

    if (res.status === 401) {
      await res.body?.cancel();
      throw new TransportFailure('unauthorized', 'HTTP 401');
    }

    let text: string;
    try {
      text = await res.text();
    } catch (error) {
      if (timeoutSignal.aborted) throw this.timeoutError(method, timeoutMs);
      throw new BridgeUnavailableError(`the connection dropped while calling ${method}.`, {
        cause: error,
      });
    }

    let json: unknown;
    try {
      json = JSON.parse(text);
    } catch {
      throw new BridgeProtocolError(
        `The bridge returned non-JSON for ${method} (HTTP ${res.status}): ${text.slice(0, 200)}`,
      );
    }

    const parsed = RpcResponseSchema.safeParse(json);
    if (!parsed.success) {
      throw new BridgeProtocolError(
        `The bridge returned a malformed JSON-RPC response for ${method} (HTTP ${res.status}).`,
      );
    }
    const response = parsed.data;
    if ('error' in response) {
      const { code, message, data } = response.error;
      const kind = toErrorKind(data?.kind, code);
      throw new BridgeRpcError({
        message,
        code,
        kind,
        hint: data?.hint,
        state: data?.state as BridgeState | undefined,
        problems: data?.problems,
      });
    }
    // Trust boundary: the bridge implements PROTOCOL.md; results are typed by the method map.
    return response.result as ResultOf<M>;
  }

  private timeoutError(method: string, timeoutMs: number): BridgeRpcError {
    return new BridgeRpcError({
      message: `Minecraft didn't answer ${method} within ${Math.round(timeoutMs / 1000)} s.`,
      code: -32000,
      kind: 'TIMEOUT',
    });
  }
}

function toErrorKind(kind: string | undefined, code: number): ErrorKind {
  const known = ERROR_KINDS.find((k) => k === kind);
  if (known) return known;
  // PROTOCOL.md: -32602 bad params, -32600 malformed request, -32601 unknown method.
  if (code === -32602 || code === -32600) return 'INVALID_ARGUMENT';
  if (code === -32601) return 'NOT_FOUND';
  return 'INTERNAL';
}
