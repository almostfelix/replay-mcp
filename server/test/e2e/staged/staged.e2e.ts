/**
 * End-to-end test on the staged two-actor replay (Carpet fake players "Steve" and "Alex", recorded
 * by the mod's runStagedSceneGameTest; the scene is from github.com/almostfelix/carpet-actors).
 * Checks that replay-mcp can find and film the actors: find_locations lists both, a follow shot of
 * Alex (by name: with several players "me" is ambiguous), an orbit of the base, and a 640x360
 * render of the follow shot.
 *
 *   cd mod && ./gradlew runStagedSceneGameTest   # once, records build/fixtures/staged.mcpr
 *                                                # (needs carpet-actors checked out next to this repo)
 *   cd mod && ./gradlew runE2eClient             # leave running (copies staged.mcpr too)
 *   cd server && npm run test:e2e:staged
 *
 * Contact sheets and a frame of the video go to server/e2e-output/staged-*.
 */
import { execFileSync } from 'node:child_process';
import { existsSync, statSync } from 'node:fs';
import { mkdir, readFile, writeFile } from 'node:fs/promises';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { Client } from '@modelcontextprotocol/client';
import { StdioClientTransport } from '@modelcontextprotocol/client/stdio';
import { afterAll, beforeAll, describe, expect, it } from 'vitest';

const here = dirname(fileURLToPath(import.meta.url));
const serverDir = resolve(here, '../../..');
const outputDir = join(serverDir, 'e2e-output');
const bridgeFile =
  process.env.REPLAY_MCP_BRIDGE_FILE ?? resolve(serverDir, '../mod/build/run/e2e/bridge.json');
const replayName = process.env.REPLAY_MCP_E2E_STAGED_REPLAY ?? 'staged';
const LONG = { timeout: 600_000 };

type ToolResult = Awaited<ReturnType<Client['callTool']>>;

let client: Client;
const log = (line: string): void => {
  console.log(line);
};

function textOf(result: ToolResult): string {
  return result.content.flatMap((c) => (c.type === 'text' ? [c.text] : [])).join('\n');
}

async function tool(name: string, args: Record<string, unknown> = {}): Promise<ToolResult> {
  const started = Date.now();
  const result = await client.callTool({ name, arguments: args }, LONG);
  const text = textOf(result);
  const secs = ((Date.now() - started) / 1000).toFixed(1);
  log(`\n── ${name} ${JSON.stringify(args)} (${secs} s)${result.isError ? ' ERROR' : ''}`);
  log(text.replace(/^/gm, '   '));
  if (result.isError) throw new Error(`${name} failed:\n${text}`);
  return result;
}

async function saveImage(result: ToolResult, file: string): Promise<void> {
  const image = result.content.find((c) => c.type === 'image');
  expect(image, `${file}: tool returned no image`).toBeDefined();
  const path = join(outputDir, file);
  await writeFile(path, image?.type === 'image' ? Buffer.from(image.data, 'base64') : '');
  log(`   saved ${path}`);
}

async function waitForBridge(timeoutMs: number): Promise<void> {
  const deadline = Date.now() + timeoutMs;
  while (Date.now() < deadline) {
    try {
      const info = JSON.parse((await readFile(bridgeFile, 'utf8')).replace(/^\uFEFF/, '')) as {
        port: number;
      };
      if ((await fetch(`http://127.0.0.1:${info.port}/health`)).ok) return;
    } catch {
      // not up yet
    }
    await new Promise((r) => setTimeout(r, 2000));
  }
  throw new Error(
    `No bridge at ${bridgeFile}. Start the e2e client: cd mod && ./gradlew runE2eClient`,
  );
}

/** "m:ss.mmm" → seconds. */
function seconds(match: RegExpExecArray | null): number {
  expect(match).not.toBeNull();
  return Number(match?.[1]) * 60 + Number(match?.[2]) + Number(match?.[3]) / 1000;
}

const PLAN_ID = /Plan (p\d+)/;
const NUM = '(-?[\\d.]+)';
const TIME = '(\\d+):(\\d+)\\.(\\d+)';

describe('staged scene end to end (real Minecraft)', () => {
  let duration = 0;
  let spawnAt = 0;
  let arriveAt = 0;
  let base = { x: 0, y: 0, z: 0 };
  let followPlan = '';

  beforeAll(async () => {
    await mkdir(outputDir, { recursive: true });
    await waitForBridge(Number(process.env.REPLAY_MCP_E2E_WAIT_MS ?? 240_000));
    const env: Record<string, string> = {};
    for (const [k, v] of Object.entries(process.env)) if (v !== undefined) env[k] = v;
    env.REPLAY_MCP_BRIDGE_FILE = bridgeFile;
    client = new Client({ name: 'replay-mcp-e2e-staged', version: '0.0.0' });
    await client.connect(
      new StdioClientTransport({
        command: process.execPath,
        args: [join(serverDir, 'dist/index.js')],
        env,
        stderr: 'inherit',
      }),
    );
  }, 300_000);

  afterAll(async () => {
    await client.callTool({ name: 'close_replay', arguments: {} }).catch(() => undefined);
    await client.close();
  });

  it('opens the staged replay', async () => {
    expect(textOf(await tool('open_replay', { name: replayName }))).toMatch(/State: IDLE/);
    const status = textOf(await tool('get_status'));
    duration = seconds(new RegExp(`\\(${TIME} long`).exec(status));
    expect(duration).toBeGreaterThan(10);
  });

  it('find_locations lists both actors, the beat markers and the base', async () => {
    const first = textOf(await tool('find_locations', {}));
    spawnAt = seconds(new RegExp(`- actors_spawn at ${TIME}`).exec(first));
    arriveAt = seconds(new RegExp(`- arrive at ${TIME}`).exec(first));
    expect(arriveAt).toBeGreaterThan(spawnAt);
    // Look while both actors stand at the base.
    await tool('seek', { time: Math.min(arriveAt + 1, duration - 1) });
    const text = textOf(await tool('find_locations', { include_track: false }));
    expect(text).toMatch(/- Steve \(id \d+\) at /);
    expect(text).toMatch(/- Alex \(id \d+\) at /);
    const named = new RegExp(`- "Base" \\(armor_stand, id \\d+\\) at \\(${NUM}, ${NUM}, ${NUM}\\)`);
    const m = named.exec(text);
    expect(m).not.toBeNull();
    base = { x: Number(m?.[1]), y: Number(m?.[2]), z: Number(m?.[3]) };
  });

  it('get_player_path shows Alex travelling to the base', async () => {
    await tool('seek', { time: spawnAt + 1 });
    const path = textOf(
      await tool('get_player_path', {
        player: 'Alex',
        from: spawnAt,
        to: Math.min(arriveAt + 1, duration),
        step: '0.5s',
      }),
    );
    expect(Number(/Distance travelled: ([\d.]+) blocks/.exec(path)?.[1])).toBeGreaterThan(8);
  });

  it('follow shot of Alex, previewed', async () => {
    const from = spawnAt + 1;
    const to = Math.min(arriveAt + 1.5, duration - 0.5);
    await tool('seek', { time: from });
    const text = textOf(await tool('plan_shot', { type: 'follow', entity: 'Alex', from, to }));
    followPlan = PLAN_ID.exec(text)?.[1] ?? '';
    expect(followPlan).not.toBe('');
    await saveImage(
      await tool('preview_shot', { plan_id: followPlan, samples: 6, width: 480 }),
      'staged-follow-alex.jpg',
    );
  });

  it('orbit of the base while the actors talk, previewed', async () => {
    const from = Math.min(arriveAt + 0.5, duration - 4);
    const to = Math.min(from + 6, duration - 0.5);
    const text = textOf(
      await tool('plan_shot', {
        type: 'orbit',
        target: { x: base.x, y: base.y + 2, z: base.z },
        from,
        to,
        radius: 12,
        height: 5,
      }),
    );
    const id = PLAN_ID.exec(text)?.[1] ?? '';
    expect(id).not.toBe('');
    await saveImage(
      await tool('preview_shot', { plan_id: id, samples: 6, width: 480 }),
      'staged-orbit.jpg',
    );
  });

  it('renders the follow shot at 640x360', async () => {
    expect(textOf(await tool('apply_shot', { plan_id: followPlan }))).toMatch(/Applied plan/);
    const text = textOf(
      await tool('render', {
        output_name: 'staged-follow-alex',
        resolution: '640x360',
        preset: 'mp4',
        fps: 30,
        overwrite: true,
      }),
    );
    expect(text).toMatch(/Render finished/);
    const path = /Output: (.+)$/m.exec(text)?.[1]?.trim() ?? '';
    expect(existsSync(path), `${path} exists`).toBe(true);
    expect(statSync(path).size).toBeGreaterThan(10_000);
    const frame = join(outputDir, 'staged-render-frame.jpg');
    execFileSync('ffmpeg', [
      '-y',
      '-loglevel',
      'error',
      '-ss',
      '1',
      '-i',
      path,
      '-frames:v',
      '1',
      frame,
    ]);
    log(`   video ${path}, frame ${frame}`);
  });
});
