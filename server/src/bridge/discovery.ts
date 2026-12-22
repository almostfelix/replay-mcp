import { readFile } from 'node:fs/promises';
import { homedir } from 'node:os';
import { join } from 'node:path';
import { z } from 'zod';
import { BridgeProtocolError, BridgeUnavailableError } from '../errors.js';
import { PROTOCOL_VERSION, type BridgeInfo } from './types.js';

export const BRIDGE_FILE_ENV = 'REPLAY_MCP_BRIDGE_FILE';

/** Path of the discovery file: $REPLAY_MCP_BRIDGE_FILE or ~/.replay-mcp/bridge.json. */
export function defaultBridgeFile(env: NodeJS.ProcessEnv = process.env): string {
  const override = env[BRIDGE_FILE_ENV];
  if (override !== undefined && override.trim() !== '') return override;
  return join(homedir(), '.replay-mcp', 'bridge.json');
}

const BridgeInfoSchema = z.object({
  protocolVersion: z.number().int(),
  port: z.number().int().min(1).max(65_535),
  token: z.string().min(1),
  pid: z.number().int().optional(),
  modVersion: z.string().optional(),
  minecraftVersion: z.string().optional(),
  replayModVersion: z.string().optional(),
  startedAt: z.string().optional(),
});

/** Read and validate the discovery file. */
export async function readBridgeInfo(file: string): Promise<BridgeInfo> {
  let raw: string;
  try {
    raw = await readFile(file, 'utf8');
  } catch (error) {
    const code = error instanceof Error && 'code' in error ? String(error.code) : '';
    if (code === 'ENOENT') {
      throw new BridgeUnavailableError(
        `the discovery file ${file} does not exist, so Minecraft (with the Replay MCP mod) is not running.`,
        { cause: error },
      );
    }
    throw new BridgeUnavailableError(
      `can't read the discovery file ${file} (${code || 'error'}).`,
      {
        cause: error,
      },
    );
  }

  let json: unknown;
  try {
    json = JSON.parse(raw.replace(/^\uFEFF/, ''));
  } catch (error) {
    throw new BridgeUnavailableError(
      `the discovery file ${file} is not valid JSON (the game may still be writing it).`,
      { cause: error },
    );
  }

  const parsed = BridgeInfoSchema.safeParse(json);
  if (!parsed.success) {
    throw new BridgeProtocolError(
      `The discovery file ${file} has an unexpected format: ${parsed.error.issues
        .map((i) => `${i.path.join('.')}: ${i.message}`)
        .join('; ')}`,
      'Update the Replay MCP mod and this MCP server to matching versions.',
    );
  }

  const info = parsed.data;
  if (info.protocolVersion !== PROTOCOL_VERSION) {
    throw new BridgeProtocolError(
      `The Replay MCP mod speaks bridge protocol v${info.protocolVersion}, but this server speaks v${PROTOCOL_VERSION}.`,
      'Update the Replay MCP mod and the replay-mcp server to matching versions.',
    );
  }
  return info;
}
