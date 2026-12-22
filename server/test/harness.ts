import { Client } from '@modelcontextprotocol/client';
import { InMemoryTransport } from '@modelcontextprotocol/server';
import { BridgeClient } from '../src/bridge/client.js';
import { createServer } from '../src/server.js';
import { createContext, type AppContext } from '../src/tools/context.js';
import { FakeBridge } from './fake-bridge.js';

export interface Harness {
  bridge: FakeBridge;
  client: Client;
  ctx: AppContext;
  /** Call a tool and return its first text block (throws if the tool errored unless allowError). */
  text(name: string, args?: Record<string, unknown>): Promise<string>;
  call(name: string, args?: Record<string, unknown>): ReturnType<Client['callTool']>;
  close(): Promise<void>;
}

export function firstText(result: Awaited<ReturnType<Client['callTool']>>): string {
  const block = result.content.find((c) => c.type === 'text');
  return block?.type === 'text' ? block.text : '';
}

/** Start a fake bridge and an MCP server+client pair connected in memory. */
export async function startHarness(bridge = new FakeBridge()): Promise<Harness> {
  const { bridgeFile } = await bridge.start();
  const ctx = createContext(new BridgeClient({ bridgeFile }));
  const server = createServer(ctx);
  const [serverTransport, clientTransport] = InMemoryTransport.createLinkedPair();
  await server.connect(serverTransport);
  const client = new Client({ name: 'test', version: '0.0.0' });
  await client.connect(clientTransport);
  const call: Harness['call'] = (name, args = {}) => client.callTool({ name, arguments: args });
  return {
    bridge,
    client,
    ctx,
    call,
    async text(name, args = {}) {
      const result = await call(name, args);
      const text = firstText(result);
      if (result.isError) throw new Error(`${name} failed: ${text}`);
      return text;
    },
    async close() {
      await client.close();
      await server.close();
      await bridge.stop();
    },
  };
}
