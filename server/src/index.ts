#!/usr/bin/env node
/**
 * replay-mcp: MCP server (stdio) for Minecraft Replay Mod.
 * stdout carries MCP messages only; all logging goes to stderr.
 */
import { serveStdio } from '@modelcontextprotocol/server/stdio';
import { BridgeClient } from './bridge/client.js';
import { BRIDGE_FILE_ENV, defaultBridgeFile } from './bridge/discovery.js';
import { createServer } from './server.js';
import { createContext } from './tools/context.js';
import { NAME, VERSION } from './version.js';

const HELP = `${NAME} ${VERSION} — MCP server for Minecraft Replay Mod

Usage:
  replay-mcp            Start the MCP server on stdio (configure it in Claude Code / Claude Desktop)
  replay-mcp --version  Print the version
  replay-mcp --help     Show this help

Claude Code:
  claude mcp add replay -- npx -y ${NAME}

Environment:
  ${BRIDGE_FILE_ENV}   Path of the bridge discovery file (default ~/.replay-mcp/bridge.json)

Requires Minecraft 26.1.x with Fabric, Replay Mod and the Replay MCP mod. The server starts
without Minecraft; tools report a clear error until the game is running.
`;

function log(message: string): void {
  process.stderr.write(`[${NAME}] ${message}\n`);
}

function main(argv: readonly string[]): void {
  if (argv.includes('--version') || argv.includes('-v')) {
    process.stdout.write(`${VERSION}\n`);
    return;
  }
  if (argv.includes('--help') || argv.includes('-h')) {
    process.stdout.write(HELP);
    return;
  }
  const unknown = argv.filter((a) => a.startsWith('-'));
  if (unknown.length) {
    process.stderr.write(`Unknown option(s): ${unknown.join(' ')}\n\n${HELP}`);
    process.exitCode = 2;
    return;
  }

  const bridge = new BridgeClient();
  const ctx = createContext(bridge);
  serveStdio(() => createServer(ctx), {
    onerror: (error) => {
      log(`transport error: ${error.message}`);
    },
  });
  log(`${VERSION} running on stdio; bridge discovery file: ${defaultBridgeFile()}`);
}

process.on('uncaughtException', (error) => {
  log(`uncaught exception: ${error.stack ?? error.message}`);
});
process.on('unhandledRejection', (reason) => {
  log(
    `unhandled rejection: ${reason instanceof Error ? (reason.stack ?? reason.message) : String(reason)}`,
  );
});

main(process.argv.slice(2));
