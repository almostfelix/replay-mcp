import { writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import { tmpdir } from 'node:os';
import { afterEach, describe, expect, it } from 'vitest';
import { BridgeClient } from '../src/bridge/client.js';
import { defaultBridgeFile, readBridgeInfo } from '../src/bridge/discovery.js';
import { BridgeProtocolError, BridgeRpcError, BridgeUnavailableError } from '../src/errors.js';
import { FakeBridge, FakeRpcError } from './fake-bridge.js';

const bridges: FakeBridge[] = [];
async function fake(): Promise<FakeBridge> {
  const b = new FakeBridge();
  bridges.push(b);
  await b.start();
  return b;
}
afterEach(async () => {
  await Promise.all(bridges.splice(0).map((b) => b.stop()));
});

describe('discovery', () => {
  it('honours REPLAY_MCP_BRIDGE_FILE', () => {
    expect(defaultBridgeFile({ REPLAY_MCP_BRIDGE_FILE: '/x/bridge.json' })).toBe('/x/bridge.json');
    expect(defaultBridgeFile({})).toMatch(/\.replay-mcp[\\/]bridge\.json$/);
  });

  it('explains a missing file', async () => {
    await expect(readBridgeInfo(join(tmpdir(), 'definitely-missing-bridge.json'))).rejects.toThrow(
      BridgeUnavailableError,
    );
  });

  it('rejects other protocol versions and malformed files', async () => {
    const b = await fake();
    await b.writeDiscovery({ protocolVersion: 2 });
    await expect(readBridgeInfo(b.bridgeFile)).rejects.toThrow(/protocol v2/);
    await writeFile(b.bridgeFile, '{"port": "nope"}');
    await expect(readBridgeInfo(b.bridgeFile)).rejects.toThrow(BridgeProtocolError);
    await writeFile(b.bridgeFile, '{not json');
    await expect(readBridgeInfo(b.bridgeFile)).rejects.toThrow(/not valid JSON/);
  });

  it('accepts a BOM-prefixed file', async () => {
    const b = await fake();
    await writeFile(
      b.bridgeFile,
      `\uFEFF${JSON.stringify({ protocolVersion: 1, port: b.port, token: b.token })}`,
    );
    expect((await readBridgeInfo(b.bridgeFile)).port).toBe(b.port);
  });
});

describe('BridgeClient', () => {
  it('calls methods with the bearer token', async () => {
    const b = await fake();
    const client = new BridgeClient({ bridgeFile: b.bridgeFile });
    const status = await client.call('status');
    expect(status.state).toBe('NO_REPLAY');
    expect(await client.health()).toBe(true);
  });

  it('maps JSON-RPC errors to typed errors with hints', async () => {
    const b = await fake();
    const client = new BridgeClient({ bridgeFile: b.bridgeFile });
    const error = await client.call('time.seek', { replayMs: 0 }).catch((e: unknown) => e);
    expect(error).toBeInstanceOf(BridgeRpcError);
    expect((error as BridgeRpcError).kind).toBe('NO_REPLAY');
    expect((error as BridgeRpcError).hint).toMatch(/open_replay/);

    b.open();
    b.failures.set('render.start', new FakeRpcError('BUSY', 'Rendering.', { state: 'RENDERING' }));
    const busy = (await client
      .call('render.start', { outputName: 'x' })
      .catch((e: unknown) => e)) as BridgeRpcError;
    expect(busy.kind).toBe('BUSY');
    expect(busy.state).toBe('RENDERING');
  });

  it('carries validation problems', async () => {
    const b = await fake();
    b.open();
    const client = new BridgeClient({ bridgeFile: b.bridgeFile });
    const error = (await client
      .call('timeline.set', {
        timeline: { interpolator: 'linear', alpha: 0.5, positionKeyframes: [], timeKeyframes: [] },
      })
      .catch((e: unknown) => e)) as BridgeRpcError;
    expect(error.kind).toBe('INVALID_ARGUMENT');
    expect(error.code).toBe(-32602);
    expect(error.problems.length).toBeGreaterThan(0);
  });

  it('reports null replay fields while no replay is open', async () => {
    const b = await fake();
    const client = new BridgeClient({ bridgeFile: b.bridgeFile });
    const status = await client.call('status');
    expect(status).toEqual({
      state: 'NO_REPLAY',
      replay: null,
      replayMs: null,
      speed: null,
      paused: null,
      camera: null,
      spectating: null,
      timeline: null,
      render: null,
    });
  });

  it('reports unknown methods', async () => {
    const b = await fake();
    const client = new BridgeClient({ bridgeFile: b.bridgeFile });
    // @ts-expect-error deliberately unknown method
    const error = (await client.call('nope').catch((e: unknown) => e)) as BridgeRpcError;
    expect(error.code).toBe(-32601);
    expect(error.kind).toBe('NOT_FOUND');
  });

  it('maps error codes to kinds when data.kind is missing', async () => {
    const b = await fake();
    const kindFor = async (code: number): Promise<string> => {
      const fetchWithCode: typeof fetch = () =>
        Promise.resolve(
          new Response(JSON.stringify({ jsonrpc: '2.0', id: 1, error: { code, message: 'x' } })),
        );
      const client = new BridgeClient({ bridgeFile: b.bridgeFile, fetch: fetchWithCode });
      const error = (await client.call('status').catch((e: unknown) => e)) as BridgeRpcError;
      return error.kind;
    };
    expect(await kindFor(-32602)).toBe('INVALID_ARGUMENT');
    expect(await kindFor(-32600)).toBe('INVALID_ARGUMENT');
    expect(await kindFor(-32601)).toBe('NOT_FOUND');
    expect(await kindFor(-32000)).toBe('INTERNAL');
  });

  it('follows Minecraft to a new port/token after a restart', async () => {
    const first = await fake();
    const client = new BridgeClient({ bridgeFile: first.bridgeFile });
    await client.call('status');
    const file = first.bridgeFile;
    // "Restart": a second bridge takes over the same discovery file; the first goes away.
    const second = new FakeBridge();
    bridges.push(second);
    await second.start();
    second.bridgeFile = file;
    await first.crash();
    await second.writeDiscovery();
    second.open();
    const status = await client.call('status');
    expect(status.state).toBe('IDLE');
  });

  it('gives an actionable error for a stale discovery file', async () => {
    const b = await fake();
    const client = new BridgeClient({ bridgeFile: b.bridgeFile });
    await b.crash();
    const error = await client.call('status').catch((e: unknown) => e);
    expect(error).toBeInstanceOf(BridgeUnavailableError);
    expect((error as BridgeUnavailableError).message).toMatch(/stale discovery file/);
    expect((error as BridgeUnavailableError).hint).toMatch(/Start Minecraft/);
  });

  it('re-reads the token after a 401', async () => {
    const b = await fake();
    await writeFile(
      b.bridgeFile,
      JSON.stringify({ protocolVersion: 1, port: b.port, token: 'wrong' }),
    );
    const client = new BridgeClient({ bridgeFile: b.bridgeFile });
    await client.getInfo();
    await b.writeDiscovery();
    expect((await client.call('status')).state).toBe('NO_REPLAY');
  });

  it('fails clearly on a persistent 401', async () => {
    const b = await fake();
    await writeFile(
      b.bridgeFile,
      JSON.stringify({ protocolVersion: 1, port: b.port, token: 'wrong' }),
    );
    const client = new BridgeClient({ bridgeFile: b.bridgeFile });
    await expect(client.call('status')).rejects.toThrow(/401/);
  });

  it('times out per method', async () => {
    const b = await fake();
    const slowFetch: typeof fetch = (_input, init) =>
      new Promise((_resolve, reject) => {
        init?.signal?.addEventListener('abort', () => {
          reject(new Error('aborted'));
        });
      });
    const client = new BridgeClient({
      bridgeFile: b.bridgeFile,
      fetch: slowFetch,
      timeouts: { status: 50 },
    });
    const error = (await client.call('status').catch((e: unknown) => e)) as BridgeRpcError;
    expect(error.kind).toBe('TIMEOUT');
  });
});
