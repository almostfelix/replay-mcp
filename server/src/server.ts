import { McpServer } from '@modelcontextprotocol/server';
import { BridgeClient, type BridgeClientOptions } from './bridge/client.js';
import { registerPrompts } from './prompts.js';
import { registerResources } from './resources.js';
import { createContext, type AppContext } from './tools/context.js';
import { registerFaceTools } from './tools/faces.js';
import { registerInspectTools } from './tools/inspect.js';
import { registerLowLevelTools } from './tools/lowlevel.js';
import { registerOutputTools } from './tools/output.js';
import { registerShootTools } from './tools/shoot.js';
import { registerSkinTools } from './tools/skins.js';
import { NAME, VERSION } from './version.js';

export const INSTRUCTIONS = `Controls Minecraft Replay Mod: open recordings, find places, plan camera shots, preview them and render videos.
Start with get_status (or check_environment if anything fails). For any cinematic request use: find_locations / get_player_path → plan_shot → preview_shot → apply_shot → render.
Times accept "2:10", "1:02:03", "130s", "1500ms" or seconds. Coordinates: +X east, +Z south, Y up. Yaw 0 = south, 90 = west; pitch positive looks down.`;

/** Build an MCP server instance. Shares `ctx` so plans survive across connections in one process. */
export function createServer(ctx: AppContext): McpServer {
  const server = new McpServer(
    { name: NAME, version: VERSION, title: 'Replay MCP' },
    {
      capabilities: { tools: {}, resources: {}, prompts: {} },
      instructions: INSTRUCTIONS,
    },
  );
  registerInspectTools(server, ctx);
  registerShootTools(server, ctx);
  registerLowLevelTools(server, ctx);
  registerSkinTools(server, ctx);
  registerFaceTools(server, ctx);
  registerOutputTools(server, ctx);
  registerResources(server, ctx);
  registerPrompts(server);
  return server;
}

/** Convenience: context + server from bridge options. */
export function createServerWithBridge(options: BridgeClientOptions = {}): {
  server: McpServer;
  ctx: AppContext;
} {
  const ctx = createContext(new BridgeClient(options));
  return { server: createServer(ctx), ctx };
}
