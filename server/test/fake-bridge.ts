/**
 * In-memory implementation of the replay-mcp bridge protocol (protocol/PROTOCOL.md) for tests
 * and local development without Minecraft.
 *
 *   const bridge = new FakeBridge();
 *   const { bridgeFile } = await bridge.start();   // writes a discovery file in a temp dir
 *   // point BridgeClient / REPLAY_MCP_BRIDGE_FILE at bridgeFile
 *   await bridge.stop();
 */
import { randomBytes } from 'node:crypto';
import { mkdtemp, rm, writeFile } from 'node:fs/promises';
import { createServer, type IncomingMessage, type Server, type ServerResponse } from 'node:http';
import type { AddressInfo } from 'node:net';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import jpeg from 'jpeg-js';
import type {
  BridgeState,
  Entity,
  ErrorKind,
  Face,
  Marker,
  Pose,
  RenderStatus,
  ReplaySummary,
  SkinFile,
  Skins,
  Status,
  Timeline,
  TrackPoint,
  Vec3,
  WornSkin,
} from '../src/bridge/types.js';

export class FakeRpcError extends Error {
  constructor(
    readonly kind: ErrorKind,
    message: string,
    readonly extra: Record<string, unknown> = {},
  ) {
    super(message);
  }
}

export const RECORDING_PLAYER_ID = 12;
export const OTHER_PLAYER_ID = 34;
export const BASE: Vec3 = { x: 100, y: 64, z: 200 };
export const MINE: Vec3 = { x: 300, y: 40, z: -50 };

const DEFAULT_REPLAYS: ReplaySummary[] = [
  {
    name: '2026_12_01_base',
    durationMs: 612_000,
    date: '2026-12-01T18:00:00Z',
    serverName: 'Singleplayer',
    mcVersion: '26.1.2',
    sizeBytes: 12_345_678,
    players: ['Steve', 'Alex'],
  },
  {
    name: 'short_clip',
    durationMs: 30_000,
    date: '2026-11-20T10:00:00Z',
    serverName: 'Singleplayer',
    mcVersion: '26.1.2',
    sizeBytes: 1_000_000,
    players: [],
  },
];

function lerp(a: number, b: number, t: number): number {
  return a + (b - a) * t;
}

/** Synthetic path of the recording player: spawn → base (long stay) → mine → base. */
export function recordingPlayerAt(ms: number): Vec3 {
  const s = ms / 1000;
  const walk = (from: Vec3, to: Vec3, t0: number, t1: number): Vec3 => {
    const t = Math.min(1, Math.max(0, (s - t0) / (t1 - t0)));
    return { x: lerp(from.x, to.x, t), y: lerp(from.y, to.y, t), z: lerp(from.z, to.z, t) };
  };
  const jitter = (c: Vec3): Vec3 => ({
    x: c.x + 4 * Math.sin(s / 7),
    y: c.y,
    z: c.z + 4 * Math.cos(s / 11),
  });
  const spawn = { x: 0, y: 64, z: 0 };
  if (s < 60) return walk(spawn, BASE, 0, 60);
  if (s < 400) return jitter(BASE);
  if (s < 450) return walk(BASE, MINE, 400, 450);
  if (s < 550) return jitter(MINE);
  return walk(MINE, BASE, 550, 612);
}

export interface FakeBridgeOptions {
  replays?: ReplaySummary[];
  /**
   * Entity id Replay Mod reports for the recording player. Default: known (as for a server
   * recording). Pass null to simulate a singleplayer recording.
   */
  recordingPlayerEntityId?: number | null;
  /** Simulated render speed in frames per real second. */
  renderFps?: number;
  ffmpeg?: boolean;
}

interface RenderJob {
  jobId: string;
  outputPath: string;
  totalFrames: number;
  startedAt: number;
  state: RenderStatus['state'];
  cancelledFrames?: number;
  failure?: { kind: ErrorKind; message: string };
}

export class FakeBridge {
  readonly token = randomBytes(32).toString('hex');
  readonly calls: { method: string; params: Record<string, unknown> }[] = [];
  /** Throw this error from the next call of a method. */
  readonly failures = new Map<string, FakeRpcError>();
  replays: ReplaySummary[];
  state: BridgeState = 'NO_REPLAY';
  openReplay: ReplaySummary | undefined;
  replayMs = 0;
  speed = 1;
  paused = false;
  /** Replay Mod may leave playback paused after a jump; simulate that. */
  pauseOnSeek = true;
  recordingPlayerEntityId: number | null;
  /** Whether the second player (Alex) is in the replay. */
  otherPlayerPresent = true;
  /** Make the next render fail with this error kind. */
  renderFailure: { kind: ErrorKind; message: string } | undefined;
  camera: Pose = { x: 0, y: 80, z: 0, yaw: 0, pitch: 0, roll: 0 };
  spectating: number | null = null;
  timeline: Timeline = emptyTimeline();
  undoStack: Timeline[] = [];
  markers: Marker[] = [
    {
      name: 'Base',
      replayMs: 120_000,
      pose: { x: 110, y: 75, z: 210, yaw: 135, pitch: 20, roll: 0 },
    },
    { name: 'Mine entrance', replayMs: 455_000 },
  ];
  /** Blocks considered solid: y below this is solid ground. */
  groundY = 63;
  skinFiles: SkinFile[] = [
    { name: 'knight', size: 64, model: 'wide' },
    { name: 'holiday', problem: 'a skin is 64x64 pixels, this picture is 640x480' },
  ];
  worn: WornSkin[] = [];
  faces: Face[] = [];
  /** Whether the players' skins have a face the mod recognises. */
  faceFound = new Map([
    ['Steve', true],
    ['Alex', true],
  ]);
  existingOutputs = new Set<string>();
  renders = new Map<string, RenderJob>();
  ffmpeg: boolean;
  private readonly renderFps: number;
  private server: Server | undefined;
  private dir: string | undefined;
  private sseClients = new Set<ServerResponse>();
  private renderTimer: NodeJS.Timeout | undefined;
  private previewTimer: NodeJS.Timeout | undefined;
  private jobCounter = 0;
  port = 0;
  bridgeFile = '';

  constructor(options: FakeBridgeOptions = {}) {
    this.replays = options.replays ?? DEFAULT_REPLAYS.map((r) => ({ ...r }));
    this.renderFps = options.renderFps ?? 3000;
    this.ffmpeg = options.ffmpeg ?? true;
    this.recordingPlayerEntityId =
      options.recordingPlayerEntityId === undefined
        ? RECORDING_PLAYER_ID
        : options.recordingPlayerEntityId;
  }

  async start(): Promise<{ port: number; bridgeFile: string; token: string }> {
    this.server = createServer((req, res) => {
      void this.handle(req, res);
    });
    await new Promise<void>((resolve) => this.server?.listen(0, '127.0.0.1', resolve));
    this.port = (this.server.address() as AddressInfo).port;
    this.dir = await mkdtemp(join(tmpdir(), 'replay-mcp-fake-'));
    this.bridgeFile = join(this.dir, 'bridge.json');
    await this.writeDiscovery();
    return { port: this.port, bridgeFile: this.bridgeFile, token: this.token };
  }

  async writeDiscovery(overrides: Record<string, unknown> = {}): Promise<void> {
    await writeFile(
      this.bridgeFile,
      JSON.stringify({
        protocolVersion: 1,
        port: this.port,
        token: this.token,
        pid: process.pid,
        modVersion: '0.1.0-fake',
        minecraftVersion: '26.1.2',
        replayModVersion: '2.6.28',
        startedAt: new Date().toISOString(),
        ...overrides,
      }),
    );
  }

  /** Stop the HTTP server but leave the discovery file behind (simulates a crashed game). */
  async crash(): Promise<void> {
    clearInterval(this.renderTimer);
    clearTimeout(this.previewTimer);
    for (const client of this.sseClients) client.end();
    this.sseClients.clear();
    await new Promise<void>((resolve) => {
      if (!this.server?.listening) {
        resolve();
        return;
      }
      this.server.closeAllConnections();
      this.server.close(() => {
        resolve();
      });
    });
  }

  /** Stop the server and delete the temp directory with the discovery file. */
  async stop(): Promise<void> {
    await this.crash();
    if (this.dir) await rm(this.dir, { recursive: true, force: true });
    this.dir = undefined;
  }

  /** Open a replay directly (test setup shortcut). */
  open(name = '2026_12_01_base'): void {
    const replay = this.replays.find((r) => r.name === name);
    if (!replay) throw new Error(`no fake replay ${name}`);
    this.openReplay = replay;
    this.state = 'IDLE';
    this.replayMs = 0;
    this.speed = 1;
    this.paused = false;
    this.timeline = emptyTimeline();
    this.undoStack = [];
  }

  status(): Status {
    const job = [...this.renders.values()].find((j) => j.state === 'RUNNING');
    const render = job
      ? { jobId: job.jobId, framesDone: this.framesDone(job), totalFrames: job.totalFrames }
      : null;
    const replay = this.openReplay;
    // PROTOCOL.md: every key present; replay-specific ones null while no replay is open.
    if (!replay || this.state === 'NO_REPLAY' || this.state === 'OPENING') {
      return {
        state: this.state,
        replay: null,
        replayMs: null,
        speed: null,
        paused: null,
        camera: null,
        spectating: null,
        timeline: null,
        render,
      };
    }
    return {
      state: this.state,
      replay: {
        name: replay.name,
        durationMs: replay.durationMs,
        recordingPlayerEntityId: this.recordingPlayerEntityId,
        serverName: replay.serverName,
        date: replay.date,
        mcVersion: replay.mcVersion,
      },
      replayMs: this.replayMs,
      speed: this.speed,
      paused: this.paused,
      camera: { ...this.camera },
      spectating: this.spectating,
      timeline: {
        positionKeyframes: this.timeline.positionKeyframes.length,
        timeKeyframes: this.timeline.timeKeyframes.length,
        durationVideoMs: duration(this.timeline),
      },
      render: job
        ? { jobId: job.jobId, framesDone: this.framesDone(job), totalFrames: job.totalFrames }
        : null,
    };
  }

  private async handle(req: IncomingMessage, res: ServerResponse): Promise<void> {
    const url = req.url ?? '/';
    if (req.method === 'GET' && url === '/health') {
      json(res, 200, { ok: true, protocolVersion: 1 });
      return;
    }
    if (req.headers.authorization !== `Bearer ${this.token}`) {
      json(res, 401, { error: 'unauthorized' });
      return;
    }
    if (req.method === 'GET' && url === '/events') {
      res.writeHead(200, { 'content-type': 'text/event-stream', 'cache-control': 'no-cache' });
      res.write(': connected\n\n');
      this.sseClients.add(res);
      req.on('close', () => this.sseClients.delete(res));
      return;
    }
    if (req.method !== 'POST' || url !== '/rpc') {
      json(res, 404, { error: 'not found' });
      return;
    }

    const chunks: Buffer[] = [];
    for await (const chunk of req) chunks.push(chunk as Buffer);
    let body: { id?: unknown; method?: unknown; params?: unknown };
    try {
      body = JSON.parse(Buffer.concat(chunks).toString('utf8')) as typeof body;
    } catch {
      json(res, 400, { error: 'bad json' });
      return;
    }
    const id = body.id ?? null;
    const method = typeof body.method === 'string' ? body.method : '';
    if (
      body.params !== undefined &&
      body.params !== null &&
      (typeof body.params !== 'object' || Array.isArray(body.params))
    ) {
      json(res, 200, {
        jsonrpc: '2.0',
        id,
        error: {
          code: -32600,
          message: 'params must be an object',
          data: { kind: 'INVALID_ARGUMENT' },
        },
      });
      return;
    }
    const params = (body.params ?? {}) as Record<string, unknown>;
    this.calls.push({ method, params });
    try {
      const failure = this.failures.get(method);
      if (failure) {
        this.failures.delete(method);
        throw failure;
      }
      const result = this.dispatch(method, params);
      json(res, 200, { jsonrpc: '2.0', id, result });
    } catch (error) {
      if (error instanceof FakeRpcError) {
        json(res, 200, {
          jsonrpc: '2.0',
          id,
          error: {
            code: error.kind === 'INVALID_ARGUMENT' ? -32602 : -32000,
            message: error.message,
            data: { kind: error.kind, ...error.extra },
          },
        });
      } else if (error instanceof MethodNotFound) {
        json(res, 200, {
          jsonrpc: '2.0',
          id,
          error: {
            code: -32601,
            message: `Unknown method ${method}`,
            data: { kind: 'NOT_FOUND' },
          },
        });
      } else {
        json(res, 200, {
          jsonrpc: '2.0',
          id,
          error: { code: -32000, message: String(error), data: { kind: 'INTERNAL' } },
        });
      }
    }
  }

  private requireReplay(): ReplaySummary {
    if (!this.openReplay) throw new FakeRpcError('NO_REPLAY', 'No replay is open.');
    return this.openReplay;
  }

  private requireIdle(): void {
    this.requireReplay();
    if (this.state !== 'IDLE') {
      throw new FakeRpcError('BUSY', `Not allowed while ${this.state}.`, { state: this.state });
    }
  }

  private dispatch(method: string, p: Record<string, unknown>): unknown {
    switch (method) {
      case 'status':
        return this.status();
      case 'env.check':
        return {
          ffmpeg: this.ffmpeg ? { found: true, path: '/usr/bin/ffmpeg' } : { found: false },
          window: { width: 1920, height: 1080, focused: true },
          replayModVersion: '2.6.28',
          minecraftVersion: '26.1.2',
          recordingsDir: '/game/replay_recordings',
          rendersDir: '/game/replay_videos',
        };
      case 'replays.list':
        return { replays: this.replays };
      case 'replay.open': {
        const name = String(p.name);
        if (/[/\\]|\.\./.test(name))
          throw new FakeRpcError('INVALID_ARGUMENT', 'Names must not contain paths.');
        if (!this.replays.some((r) => r.name === name)) {
          throw new FakeRpcError('NOT_FOUND', `No replay named "${name}".`);
        }
        this.open(name);
        return this.status();
      }
      case 'replay.close':
        this.openReplay = undefined;
        this.state = 'NO_REPLAY';
        return this.status();
      case 'time.seek': {
        this.requireIdle();
        const ms = num(p.replayMs, 'replayMs');
        if (ms < 0 || ms > this.requireReplay().durationMs) {
          throw new FakeRpcError('INVALID_ARGUMENT', 'replayMs out of range.');
        }
        this.replayMs = ms;
        if (this.pauseOnSeek) this.paused = true;
        return { replayMs: ms };
      }
      case 'time.setSpeed': {
        const speed = num(p.speed, 'speed');
        if (speed < 0 || speed > 16)
          throw new FakeRpcError('INVALID_ARGUMENT', 'speed must be 0..16');
        if (speed > 0) this.speed = speed;
        this.paused = speed === 0;
        return { speed: this.speed, paused: this.paused };
      }
      case 'camera.get':
        this.requireReplay();
        return { ...this.camera };
      case 'camera.set':
        this.requireReplay();
        this.camera = p.pose as Pose;
        this.spectating = null;
        return { ...this.camera };
      case 'camera.spectate':
        this.requireReplay();
        this.spectating = (p.entityId as number | null) ?? null;
        return { spectating: this.spectating };
      case 'world.entities':
        this.requireReplay();
        return { entities: this.entities(p) };
      case 'world.markers':
        this.requireReplay();
        return { markers: this.markers };
      case 'world.track':
        return { points: this.track(p) };
      case 'world.surface': {
        this.requireReplay();
        const radius = num(p.radius, 'radius');
        const step = num(p.step, 'step');
        const size = Math.floor((2 * radius) / step) + 1;
        return {
          step,
          origin: { x: num(p.x, 'x') - radius, z: num(p.z, 'z') - radius },
          size,
          heights: Array.from({ length: size }, () =>
            Array.from({ length: size }, () => this.groundY),
          ),
        };
      }
      case 'world.solid': {
        this.requireReplay();
        const points = p.points as [number, number, number][];
        if (points.length > 512) throw new FakeRpcError('INVALID_ARGUMENT', 'at most 512 points');
        return { solid: points.map(([, y]) => Math.floor(y) <= this.groundY) };
      }
      case 'skins.list':
        this.requireReplay();
        return this.skins();
      case 'skins.set': {
        this.requireIdle();
        const { player, skin, account, model } = p as unknown as WornSkin;
        if ((skin === undefined) === (account === undefined))
          throw new FakeRpcError('INVALID_ARGUMENT', 'give either skin or account');
        if (skin !== undefined && !this.skinFiles.some((s) => s.name === skin))
          throw new FakeRpcError('NOT_FOUND', `No skin "${skin}" in the skins folder`);
        this.undress(player);
        this.worn.push({ player, ...(skin ? { skin } : { account: account ?? '' }), model });
        return this.skins();
      }
      case 'skins.reset':
        this.requireIdle();
        this.undress(p.player as string | undefined);
        return this.skins();
      case 'faces.list':
        this.requireReplay();
        return { faces: this.faces };
      case 'faces.set': {
        this.requireIdle();
        const { player, idle, cues } = p as unknown as Face;
        this.faces = this.faces.filter((f) => f.player !== player);
        if (idle || cues.length > 0)
          this.faces.push({ player, idle, cues, found: this.faceFound.get(player) ?? null });
        return { faces: this.faces };
      }
      case 'timeline.get':
        this.requireReplay();
        return this.timeline;
      case 'timeline.set': {
        this.requireReplay();
        const tl = p.timeline as Timeline;
        const problems = validate(tl, this.requireReplay().durationMs);
        if (problems.length) {
          throw new FakeRpcError('INVALID_ARGUMENT', 'Timeline is invalid.', { problems });
        }
        this.pushUndo();
        this.timeline = structuredClone(tl);
        return { ok: true, durationVideoMs: duration(tl) };
      }
      case 'timeline.clear':
        this.requireReplay();
        this.pushUndo();
        this.timeline = emptyTimeline();
        return { ok: true };
      case 'timeline.undo': {
        this.requireReplay();
        const prev = this.undoStack.pop();
        if (!prev) throw new FakeRpcError('NOT_FOUND', 'Nothing to undo.');
        this.timeline = prev;
        return prev;
      }
      case 'timeline.sample': {
        this.requireReplay();
        return this.sample(num(p.videoMs, 'videoMs'));
      }
      case 'preview.play': {
        this.requireIdle();
        if (this.timeline.positionKeyframes.length < 2) {
          throw new FakeRpcError('INVALID_ARGUMENT', 'No camera path to play.');
        }
        this.setState('PREVIEWING');
        this.previewTimer = setTimeout(() => {
          this.setState('IDLE');
        }, 300);
        return { ok: true };
      }
      case 'preview.stop':
        clearTimeout(this.previewTimer);
        if (this.state === 'PREVIEWING') this.setState('IDLE');
        return { ok: true };
      case 'screenshot':
        return this.screenshot(p);
      case 'render.start':
        return this.startRender(p);
      case 'render.status':
        return this.renderStatus(String(p.jobId));
      case 'render.cancel': {
        const job = this.job(String(p.jobId));
        if (job.state === 'RUNNING') {
          job.cancelledFrames = this.framesDone(job);
          job.state = 'CANCELLED';
          this.setState('IDLE');
        }
        return this.renderStatus(job.jobId);
      }
      default:
        throw new MethodNotFound();
    }
  }

  private skins(): Skins {
    const players = this.entities({ radius: 1e6, types: ['minecraft:player'] });
    return {
      folder: '/game/replay_skins',
      skins: this.skinFiles,
      worn: this.worn,
      players: players.flatMap((e) => e.name ?? []),
    };
  }

  private undress(player: string | undefined): void {
    this.worn = this.worn.filter(
      (w) => player !== undefined && w.player.toLowerCase() !== player.toLowerCase(),
    );
  }

  private pushUndo(): void {
    this.undoStack.push(structuredClone(this.timeline));
    if (this.undoStack.length > 20) this.undoStack.shift();
  }

  private setState(state: BridgeState): void {
    this.state = state;
    this.emit('state', this.status());
  }

  emit(event: string, payload: unknown): void {
    for (const client of this.sseClients)
      client.write(`event: ${event}\ndata: ${JSON.stringify(payload)}\n\n`);
  }

  private entities(p: Record<string, unknown>): Entity[] {
    const recorder = recordingPlayerAt(this.replayMs);
    const all: Entity[] = [
      {
        id: RECORDING_PLAYER_ID,
        uuid: 'uuid-steve',
        type: 'minecraft:player',
        name: 'Steve',
        ...recorder,
        yaw: 0,
        pitch: 0,
      },
      ...(this.otherPlayerPresent
        ? [
            {
              id: OTHER_PLAYER_ID,
              uuid: 'uuid-alex',
              type: 'minecraft:player',
              name: 'Alex',
              x: 50,
              y: 64,
              z: 50,
              yaw: 90,
              pitch: 0,
            },
          ]
        : []),
      { id: 99, uuid: 'uuid-cow', type: 'minecraft:cow', x: 105, y: 64, z: 205, yaw: 0, pitch: 0 },
      {
        id: 98,
        uuid: 'uuid-stand',
        type: 'minecraft:armor_stand',
        name: 'Storage',
        x: 104,
        y: 64,
        z: 198,
        yaw: 0,
        pitch: 0,
      },
    ];
    const center = (p.center as Vec3 | undefined) ?? this.camera;
    const radius = typeof p.radius === 'number' ? p.radius : 128;
    const types = p.types as string[] | undefined;
    const limit = typeof p.limit === 'number' ? p.limit : 50;
    return all
      .map((e) => ({ ...e, distance: Math.hypot(e.x - center.x, e.y - center.y, e.z - center.z) }))
      .filter((e) => e.distance <= radius && (!types || types.includes(e.type)))
      .sort((a, b) => a.distance - b.distance)
      .slice(0, limit);
  }

  private track(p: Record<string, unknown>): TrackPoint[] {
    const replay = this.requireReplay();
    const entityId = num(p.entityId, 'entityId');
    const fromMs = num(p.fromMs, 'fromMs');
    const toMs = Math.min(num(p.toMs, 'toMs'), replay.durationMs);
    const stepMs = num(p.stepMs, 'stepMs');
    if (stepMs < 250) throw new FakeRpcError('INVALID_ARGUMENT', 'stepMs must be >= 250');
    const points: TrackPoint[] = [];
    for (let t = fromMs; t <= toMs && points.length < 2000; t += stepMs) {
      if (entityId === RECORDING_PLAYER_ID) {
        points.push({ replayMs: t, ...recordingPlayerAt(t), yaw: 0, pitch: 0 });
      } else if (entityId === OTHER_PLAYER_ID) {
        points.push({ replayMs: t, x: 50 + t / 1000, y: 64, z: 50, yaw: -90, pitch: 0 });
      } else {
        throw new FakeRpcError('NOT_FOUND', `No entity ${entityId}.`);
      }
    }
    return points;
  }

  private sample(videoMs: number): { pose: Pose; replayMs: number } {
    const pos = this.timeline.positionKeyframes;
    const time = this.timeline.timeKeyframes;
    if (pos.length < 2 || time.length < 2)
      throw new FakeRpcError('INVALID_ARGUMENT', 'Timeline is empty.');
    const interp = <T extends { videoMs: number }>(list: T[], key: (k: T) => number): number => {
      const first = list[0];
      const last = list.at(-1);
      if (!first || !last) return 0;
      if (videoMs <= first.videoMs) return key(first);
      if (videoMs >= last.videoMs) return key(last);
      const i = list.findIndex(
        (k, j) => k.videoMs <= videoMs && (list[j + 1]?.videoMs ?? Infinity) > videoMs,
      );
      const a = list[i] ?? first;
      const b = list[i + 1] ?? last;
      return lerp(key(a), key(b), (videoMs - a.videoMs) / (b.videoMs - a.videoMs));
    };
    return {
      pose: {
        x: interp(pos, (k) => k.x),
        y: interp(pos, (k) => k.y),
        z: interp(pos, (k) => k.z),
        yaw: interp(pos, (k) => k.yaw),
        pitch: interp(pos, (k) => k.pitch),
        roll: interp(pos, (k) => k.roll),
      },
      replayMs: Math.round(interp(time, (k) => k.replayMs)),
    };
  }

  private screenshot(p: Record<string, unknown>): unknown {
    const at = p.at as { replayMs?: number; pose?: Pose; videoMs?: number } | undefined;
    if (at) {
      this.requireIdle();
      if (at.videoMs !== undefined) {
        const s = this.sample(at.videoMs);
        this.replayMs = s.replayMs;
        this.camera = s.pose;
      } else {
        if (at.replayMs !== undefined) this.replayMs = at.replayMs;
        if (at.pose) this.camera = at.pose;
      }
    } else {
      this.requireReplay();
    }
    const width = typeof p.width === 'number' ? p.width : 1280;
    const height = typeof p.height === 'number' ? p.height : 720;
    if (width > 1920 || height > 1080) throw new FakeRpcError('INVALID_ARGUMENT', 'Max 1920x1080.');
    const data = Buffer.alloc(width * height * 4);
    const hue = (this.replayMs / 1000) % 255;
    for (let i = 0; i < width * height; i++) {
      const y = Math.floor(i / width);
      data[i * 4] = hue;
      data[i * 4 + 1] = y < height / 2 ? 160 : 80; // sky / ground
      data[i * 4 + 2] = y < height / 2 ? 230 : 40;
      data[i * 4 + 3] = 255;
    }
    const encoded = jpeg.encode({ width, height, data }, 70);
    return {
      mimeType: 'image/jpeg',
      base64: encoded.data.toString('base64'),
      width,
      height,
      replayMs: this.replayMs,
      pose: { ...this.camera },
    };
  }

  private startRender(p: Record<string, unknown>): unknown {
    this.requireIdle();
    const problems = validate(this.timeline, this.requireReplay().durationMs);
    if (problems.length)
      throw new FakeRpcError('INVALID_ARGUMENT', 'No valid timeline.', { problems });
    const name = String(p.outputName);
    const preset = typeof p.preset === 'string' ? p.preset : 'mp4';
    if (preset !== 'png-sequence' && !this.ffmpeg) {
      throw new FakeRpcError('FFMPEG_MISSING', 'ffmpeg was not found.');
    }
    const ext =
      preset === 'webm'
        ? 'webm'
        : preset === 'mkv-lossless'
          ? 'mkv'
          : preset === 'png-sequence'
            ? ''
            : 'mp4';
    // png-sequence writes a folder of frames; video presets a single file.
    const outputPath = `/game/replay_videos/${name}${ext ? `.${ext}` : '/'}`;
    if (this.existingOutputs.has(outputPath) && p.overwrite !== true) {
      throw new FakeRpcError('INVALID_ARGUMENT', `${outputPath} already exists.`);
    }
    const fps = typeof p.fps === 'number' ? p.fps : 60;
    const totalFrames = Math.ceil((duration(this.timeline) / 1000) * fps);
    const jobId = `r${++this.jobCounter}`;
    const job: RenderJob = {
      jobId,
      outputPath,
      totalFrames,
      startedAt: Date.now(),
      state: 'RUNNING',
    };
    this.renders.set(jobId, job);
    this.setState('RENDERING');
    const failure = this.renderFailure;
    this.renderFailure = undefined;
    if (failure) job.failure = failure;
    clearInterval(this.renderTimer);
    this.renderTimer = setInterval(() => {
      if (job.state !== 'RUNNING') {
        clearInterval(this.renderTimer);
        return;
      }
      const framesDone = this.framesDone(job);
      this.emit('render.progress', { jobId, framesDone, totalFrames });
      if (job.failure) {
        job.cancelledFrames = framesDone;
        job.state = 'FAILED';
        clearInterval(this.renderTimer);
        this.setState('IDLE');
      } else if (framesDone >= totalFrames) {
        job.state = 'DONE';
        this.existingOutputs.add(outputPath);
        clearInterval(this.renderTimer);
        this.setState('IDLE');
      }
    }, 50);
    return { jobId, outputPath, totalFrames };
  }

  private framesDone(job: RenderJob): number {
    if (job.cancelledFrames !== undefined) return job.cancelledFrames;
    if (job.state === 'DONE') return job.totalFrames;
    return Math.min(
      job.totalFrames,
      Math.floor(((Date.now() - job.startedAt) / 1000) * this.renderFps),
    );
  }

  private job(jobId: string): RenderJob {
    const job = this.renders.get(jobId);
    if (!job) throw new FakeRpcError('NOT_FOUND', `No render job ${jobId}.`);
    return job;
  }

  private renderStatus(jobId: string): RenderStatus {
    const job = this.job(jobId);
    return {
      jobId,
      state: job.state,
      framesDone: this.framesDone(job),
      totalFrames: job.totalFrames,
      outputPath: job.outputPath,
      ...(job.state === 'FAILED' && job.failure
        ? { error: job.failure.message, errorKind: job.failure.kind }
        : {}),
      elapsedMs: Date.now() - job.startedAt,
    };
  }
}

class MethodNotFound extends Error {}

function emptyTimeline(): Timeline {
  return { interpolator: 'catmull-rom', alpha: 0.5, positionKeyframes: [], timeKeyframes: [] };
}

function duration(tl: Timeline): number {
  return Math.max(tl.positionKeyframes.at(-1)?.videoMs ?? 0, tl.timeKeyframes.at(-1)?.videoMs ?? 0);
}

function num(value: unknown, name: string): number {
  if (typeof value !== 'number' || !Number.isFinite(value)) {
    throw new FakeRpcError('INVALID_ARGUMENT', `${name} must be a finite number.`);
  }
  return value;
}

/** Independent re-implementation of the PROTOCOL.md timeline validation rules. */
function validate(tl: Timeline, durationMs: number): string[] {
  const problems: string[] = [];
  if (tl.positionKeyframes.length < 2) problems.push('need >= 2 position keyframes');
  if (tl.timeKeyframes.length < 2) problems.push('need >= 2 time keyframes');
  const increasing = (list: { videoMs: number }[]): boolean =>
    list.every((k, i) => i === 0 || k.videoMs > (list[i - 1]?.videoMs ?? -Infinity));
  if (!increasing(tl.positionKeyframes)) problems.push('position videoMs not strictly increasing');
  if (!increasing(tl.timeKeyframes)) problems.push('time videoMs not strictly increasing');
  if (tl.timeKeyframes.some((k) => k.replayMs < 0 || k.replayMs > durationMs))
    problems.push('replayMs out of range');
  const finite = tl.positionKeyframes.every((k) =>
    [k.videoMs, k.x, k.y, k.z, k.yaw, k.pitch, k.roll].every(Number.isFinite),
  );
  if (!finite) problems.push('non-finite number');
  return problems;
}

function json(res: ServerResponse, status: number, body: unknown): void {
  res.writeHead(status, { 'content-type': 'application/json' });
  res.end(JSON.stringify(body));
}
