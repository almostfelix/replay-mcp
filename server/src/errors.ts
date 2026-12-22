import type { BridgeState, ErrorKind } from './bridge/types.js';

/**
 * Base class for errors that should be shown to the model as a tool error
 * (message + optional hint), not as a crash.
 */
export class ReplayMcpError extends Error {
  override name = 'ReplayMcpError';
  readonly hint: string | undefined;

  constructor(message: string, hint?: string, options?: ErrorOptions) {
    super(message, options);
    this.hint = hint;
  }
}

/** Bad input from the caller that we detected before talking to Minecraft. */
export class UserInputError extends ReplayMcpError {
  override name = 'UserInputError';
}

export const START_MINECRAFT_HINT =
  'Start Minecraft with Replay Mod and the Replay MCP mod installed (Fabric, Minecraft 26.1.x). ' +
  'The mod starts its bridge automatically when the game launches; then retry. ' +
  'Run check_environment once the game is up.';

/** Minecraft / the mod isn't running or reachable. */
export class BridgeUnavailableError extends ReplayMcpError {
  override name = 'BridgeUnavailableError';

  constructor(detail: string, options?: ErrorOptions) {
    super(`Can't reach Minecraft: ${detail}`, START_MINECRAFT_HINT, options);
  }
}

/** The bridge answered but not in the way the protocol says (wrong version, bad JSON, 401...). */
export class BridgeProtocolError extends ReplayMcpError {
  override name = 'BridgeProtocolError';
}

const DEFAULT_HINTS: Record<ErrorKind, string | undefined> = {
  NO_REPLAY: 'Open a replay first: call list_replays, then open_replay.',
  BUSY: 'Wait for the current operation to finish (get_status), or stop it with stop_preview / cancel_render.',
  INVALID_ARGUMENT: undefined,
  NOT_FOUND: undefined,
  TIMEOUT: 'Minecraft took too long. Make sure the game window is not minimised, then retry.',
  FFMPEG_MISSING:
    'Install ffmpeg and make sure it is on PATH (or configure it in Replay Mod settings), or use preset "png-sequence".',
  REPLAY_MOD_ERROR: 'Replay Mod reported an error; check the game log for details.',
  INTERNAL: undefined,
};

/** Default advice for an error kind, if there is any. */
export function hintForKind(kind: ErrorKind): string | undefined {
  return DEFAULT_HINTS[kind];
}

/** A JSON-RPC error returned by the bridge, mapped from `data.kind`. */
export class BridgeRpcError extends ReplayMcpError {
  override name = 'BridgeRpcError';
  readonly kind: ErrorKind;
  readonly code: number;
  readonly state: BridgeState | undefined;
  readonly problems: string[];

  constructor(args: {
    message: string;
    code: number;
    kind: ErrorKind;
    hint?: string | undefined;
    state?: BridgeState | undefined;
    problems?: string[] | undefined;
  }) {
    super(args.message, args.hint ?? DEFAULT_HINTS[args.kind]);
    this.kind = args.kind;
    this.code = args.code;
    this.state = args.state;
    this.problems = args.problems ?? [];
  }
}

/** Render an error as compact text for a tool result. */
export function describeError(error: unknown): string {
  if (error instanceof ReplayMcpError) {
    const lines = [error.message];
    if (error instanceof BridgeRpcError) {
      if (error.state) lines.push(`State: ${error.state}`);
      for (const problem of error.problems) lines.push(`- ${problem}`);
    }
    if (error.hint) lines.push(`Hint: ${error.hint}`);
    return lines.join('\n');
  }
  if (error instanceof Error) return `Unexpected error: ${error.message}`;
  return `Unexpected error: ${String(error)}`;
}
