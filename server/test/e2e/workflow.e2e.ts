/**
 * End-to-end test: MCP client → built server (node dist/index.js, stdio) → real mod bridge →
 * Replay Mod, against the fixture replay recorded by the mod's game test.
 *
 * Needs a running dev client with the fixture (see server/README.md, "End-to-end test"):
 *   cd mod && ./gradlew runClientGameTest   # once, records build/fixtures/selftest.mcpr
 *   cd mod && ./gradlew runE2eClient        # leave running
 *   cd server && npm run test:e2e
 *
 * Images (contact sheets, screenshot, a frame of the rendered video) go to server/e2e-output/.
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
const serverDir = resolve(here, '../..');
const outputDir = join(serverDir, 'e2e-output');
const bridgeFile =
  process.env.REPLAY_MCP_BRIDGE_FILE ?? resolve(serverDir, '../mod/build/run/e2e/bridge.json');
const replayName = process.env.REPLAY_MCP_E2E_REPLAY ?? 'selftest';
const LONG = { timeout: 600_000 };

type ToolResult = Awaited<ReturnType<Client['callTool']>>;

let client: Client;
const log = (line: string): void => {
  console.log(line);
};

function textOf(result: ToolResult): string {
  return result.content.flatMap((c) => (c.type === 'text' ? [c.text] : [])).join('\n');
}

function imagesOf(result: ToolResult): Buffer[] {
  return result.content.flatMap((c) => (c.type === 'image' ? [Buffer.from(c.data, 'base64')] : []));
}

/** Call a tool like Claude would, log the exchange and fail on tool errors. */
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

async function saveImage(result: ToolResult, file: string): Promise<string> {
  const [image] = imagesOf(result);
  expect(image, `${file}: tool returned no image`).toBeDefined();
  const path = join(outputDir, file);
  await writeFile(path, image ?? Buffer.alloc(0));
  log(`   saved ${path}`);
  return path;
}

function vec(match: RegExpExecArray | null): { x: number; y: number; z: number } {
  expect(match).not.toBeNull();
  return { x: Number(match?.[1]), y: Number(match?.[2]), z: Number(match?.[3]) };
}

async function waitForBridge(timeoutMs: number): Promise<void> {
  const deadline = Date.now() + timeoutMs;
  while (Date.now() < deadline) {
    try {
      const info = JSON.parse((await readFile(bridgeFile, 'utf8')).replace(/^\uFEFF/, '')) as {
        port: number;
      };
      const res = await fetch(`http://127.0.0.1:${info.port}/health`);
      if (res.ok) return;
    } catch {
      // not up yet
    }
    await new Promise((r) => setTimeout(r, 2000));
  }
  throw new Error(
    `No bridge at ${bridgeFile}. Start the e2e client: cd mod && ./gradlew runE2eClient`,
  );
}

const PLAN_ID = /Plan (p\d+)/;
const NUM = '(-?[\\d.]+)';
const VEC = `\\(${NUM}, ${NUM}, ${NUM}\\)`;

describe('replay-mcp end to end (real Minecraft)', () => {
  let base: { x: number; y: number; z: number };
  let durationMs = 0;
  let orbitPlan = '';

  beforeAll(async () => {
    await mkdir(outputDir, { recursive: true });
    await waitForBridge(Number(process.env.REPLAY_MCP_E2E_WAIT_MS ?? 240_000));
    const env: Record<string, string> = {};
    for (const [k, v] of Object.entries(process.env)) if (v !== undefined) env[k] = v;
    env.REPLAY_MCP_BRIDGE_FILE = bridgeFile;
    client = new Client({ name: 'replay-mcp-e2e', version: '0.0.0' });
    await client.connect(
      new StdioClientTransport({
        command: process.execPath,
        args: [join(serverDir, 'dist/index.js')],
        env,
        stderr: 'inherit',
      }),
    );
    log(`Connected to the MCP server; bridge file ${bridgeFile}`);
  }, 300_000);

  afterAll(async () => {
    await client.callTool({ name: 'close_replay', arguments: {} }).catch(() => undefined);
    await client.close();
  });

  it('check_environment', async () => {
    const text = textOf(await tool('check_environment'));
    expect(text).toMatch(/Bridge: connected/);
    expect(text).toMatch(/Minecraft 26\.1/);
    expect(text).toMatch(/ffmpeg: found/);
  });

  it('list_replays and open_replay', async () => {
    const list = textOf(await tool('list_replays'));
    expect(list).toContain(`- ${replayName} — `);
    const opened = textOf(await tool('open_replay', { name: replayName }));
    expect(opened).toMatch(/State: IDLE/);
    const status = textOf(await tool('get_status'));
    expect(status).toMatch(new RegExp(`Replay: ${replayName} \\((\\d+):(\\d+)\\.(\\d+) long`));
    const m = /\((\d+):(\d+)\.(\d+) long/.exec(status);
    durationMs = (Number(m?.[1]) * 60 + Number(m?.[2])) * 1000 + Number(m?.[3]);
    expect(durationMs).toBeGreaterThan(8000);
  });

  it('find_locations finds the marker, the base and the player', async () => {
    // Look around mid-replay, as Claude would, so the labelled base is loaded.
    await tool('seek', { time: Math.round(durationMs / 2000) });
    const text = textOf(await tool('find_locations', {}));
    expect(text).toMatch(/- base at /i);
    expect(text).toMatch(/Recording player: \S+ \(the only player in the replay\), entity id \d+/);
    expect(text).toMatch(/spent the most time/);
    const named = new RegExp(`- "Base" \\(armor_stand, id \\d+\\) at ${VEC}`).exec(text);
    base = vec(named);
    const dwell = vec(new RegExp(`1\\. ${VEC}`).exec(text));
    expect(Math.hypot(dwell.x - base.x, dwell.z - base.z)).toBeLessThan(16);
  });

  it('plan_shot: slow orbit around the base', async () => {
    const from = Math.round(durationMs * 0.35) / 1000;
    const to = Math.round(durationMs * 0.85) / 1000;
    const text = textOf(
      await tool('plan_shot', {
        type: 'orbit',
        target: { x: base.x, y: base.y + 2, z: base.z },
        from,
        to,
        pace: 'slow',
        radius: 14,
        height: 7,
      }),
    );
    orbitPlan = PLAN_ID.exec(text)?.[1] ?? '';
    expect(orbitPlan).not.toBe('');
    expect(text).not.toMatch(/inside solid blocks/);
  });

  it('preview_shot returns a contact sheet of the orbit', async () => {
    const result = await tool('preview_shot', { plan_id: orbitPlan, samples: 6, width: 480 });
    expect(textOf(result)).toMatch(/#6 video/);
    await saveImage(result, 'orbit-contact-sheet.jpg');
  });

  it('apply_shot and get_timeline', async () => {
    expect(textOf(await tool('apply_shot', { plan_id: orbitPlan }))).toMatch(/Applied plan/);
    const tl = textOf(await tool('get_timeline'));
    expect(tl).toMatch(/position/i);
    expect(textOf(await tool('get_status'))).toMatch(
      /Timeline: \d+ position \+ \d+ time keyframes/,
    );
    const applied = await tool('preview_shot', { samples: 4, width: 320 });
    await saveImage(applied, 'orbit-applied-contact-sheet.jpg');
  });

  it('play_preview and stop_preview', async () => {
    await tool('play_preview');
    await new Promise((r) => setTimeout(r, 1500));
    expect(textOf(await tool('get_status'))).toMatch(/State: PREVIEWING/);
    await tool('stop_preview');
    await new Promise((r) => setTimeout(r, 500));
    expect(textOf(await tool('get_status'))).toMatch(/State: IDLE/);
  });

  it('screenshot of the base from the orbit start', async () => {
    const result = await tool('screenshot', { video_time: 0, width: 960, height: 540 });
    expect(textOf(result)).toMatch(/960x540/);
    await saveImage(result, 'screenshot.jpg');
  });

  it('render: short 640x360 mp4', async () => {
    const text = textOf(
      await tool('render', {
        output_name: 'e2e-orbit',
        resolution: '640x360',
        preset: 'mp4',
        fps: 30,
        overwrite: true,
      }),
    );
    expect(text).toMatch(/Render finished/);
    const path = /Output: (.+)$/m.exec(text)?.[1]?.trim() ?? '';
    expect(existsSync(path), `${path} exists`).toBe(true);
    const size = statSync(path).size;
    log(`   video ${path}: ${size} bytes`);
    expect(size).toBeGreaterThan(10_000);
    const frame = join(outputDir, 'render-frame.jpg');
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
    log(`   saved ${frame}`);
  });

  it('follow shot of "me"', async () => {
    const from = Math.round(durationMs * 0.3) / 1000;
    const to = Math.round(durationMs * 0.8) / 1000;
    const text = textOf(await tool('plan_shot', { type: 'follow', entity: 'me', from, to }));
    const id = PLAN_ID.exec(text)?.[1] ?? '';
    expect(id).not.toBe('');
    const preview = await tool('preview_shot', { plan_id: id, samples: 4, width: 320 });
    await saveImage(preview, 'follow-contact-sheet.jpg');
    const path = textOf(await tool('get_player_path', { player: 'me', step: '1s' }));
    expect(path).toMatch(/the only player in the replay/);
    // The fixture player walks a few blocks after the marker.
    expect(Number(/Distance travelled: ([\d.]+) blocks/.exec(path)?.[1])).toBeGreaterThanOrEqual(2);
  });

  it('close_replay', async () => {
    expect(textOf(await tool('close_replay'))).toMatch(/No replay open/);
  });
});
