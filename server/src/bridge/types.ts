/**
 * TypeScript mirror of protocol/PROTOCOL.md (bridge protocol v1).
 * Keep this file in sync with the spec; the spec is the source of truth.
 */

export const PROTOCOL_VERSION = 1;

export interface Vec3 {
  x: number;
  y: number;
  z: number;
}

/** Camera pose. Yaw: 0 = +Z (south), 90 = −X (west). Pitch: positive looks down. */
export interface Pose extends Vec3 {
  yaw: number;
  pitch: number;
  roll: number;
}

export type BridgeState = 'NO_REPLAY' | 'OPENING' | 'IDLE' | 'PREVIEWING' | 'RENDERING' | 'CLOSING';

export type ErrorKind =
  | 'NO_REPLAY'
  | 'BUSY'
  | 'INVALID_ARGUMENT'
  | 'NOT_FOUND'
  | 'TIMEOUT'
  | 'FFMPEG_MISSING'
  | 'REPLAY_MOD_ERROR'
  | 'INTERNAL';

export interface ReplayInfo {
  name: string;
  durationMs: number;
  /** Only known for recordings made on a server; null for singleplayer recordings. */
  recordingPlayerEntityId: number | null;
  serverName: string;
  date: string;
  mcVersion: string;
}

export interface TimelineSummary {
  positionKeyframes: number;
  timeKeyframes: number;
  durationVideoMs: number;
}

/**
 * Bridge status. Every key is always present; with no replay open (`NO_REPLAY`, `OPENING`)
 * `replay`, `replayMs`, `speed`, `paused`, `camera`, `spectating` and `timeline` are null.
 */
export interface Status {
  state: BridgeState;
  replay: ReplayInfo | null;
  replayMs: number | null;
  speed: number | null;
  paused: boolean | null;
  camera: Pose | null;
  spectating: number | null;
  timeline: TimelineSummary | null;
  render: { jobId: string; framesDone: number; totalFrames: number } | null;
}

/** Status while a replay is open: the replay-specific fields are known. */
export interface OpenStatus extends Status {
  replay: ReplayInfo;
  replayMs: number;
  speed: number;
  paused: boolean;
  timeline: TimelineSummary;
}

export interface EnvCheck {
  ffmpeg: { found: boolean; path?: string };
  window: { width: number; height: number; focused: boolean };
  replayModVersion: string;
  minecraftVersion: string;
  recordingsDir: string;
  rendersDir: string;
}

export interface ReplaySummary {
  name: string;
  durationMs: number;
  date: string;
  serverName: string;
  mcVersion: string;
  sizeBytes: number;
  players: string[];
}

export interface Entity {
  id: number;
  uuid: string;
  type: string;
  name?: string;
  x: number;
  y: number;
  z: number;
  yaw: number;
  pitch: number;
  distance?: number;
}

export interface Marker {
  name?: string;
  replayMs: number;
  pose?: Pose;
}

export interface TrackPoint {
  replayMs: number;
  x: number;
  y: number;
  z: number;
  yaw: number;
  pitch: number;
}

export interface Surface {
  step: number;
  origin: { x: number; z: number };
  size: number;
  heights: (number | null)[][];
}

export type SkinModel = 'auto' | 'slim' | 'wide';

/** A PNG in the skins folder; `problem` says why it can't be used. */
export interface SkinFile {
  name: string;
  size?: number;
  model?: 'slim' | 'wide';
  problem?: string;
  /** Whether a face file lies next to it, so that it can make expressions. */
  face?: boolean;
  /** What is wrong with the face file. */
  faceProblem?: string;
}

/** What a player wears instead of the recorded skin: a file (`skin`) or an account's skin. */
export interface WornSkin {
  player: string;
  skin?: string;
  account?: string;
  model: SkinModel;
}

export interface Skins {
  folder: string;
  skins: SkinFile[];
  worn: WornSkin[];
  /** Names of the players present at the current replay time. */
  players: string[];
}

export const EXPRESSIONS = [
  'neutral',
  'smile',
  'grin',
  'happy',
  'laugh',
  'smirk',
  'evil',
  'love',
  'shy',
  'kiss',
  'silly',
  'sad',
  'crying',
  'angry',
  'furious',
  'disgusted',
  'surprised',
  'scared',
  'scream',
  'hurt',
  'confused',
  'bored',
  'sleepy',
  'blink',
  'wink-left',
  'wink-right',
  'closed',
  'look',
  'talk',
] as const;
export type Expression = (typeof EXPRESSIONS)[number];

/** One thing a face does; `toMs` null keeps it up. */
export interface FaceCue {
  fromMs: number;
  toMs: number | null;
  expression: Expression;
  strength: number;
  /** For `look`: 1 = to the player's own left, -1 = right. */
  lookX?: number;
  /** For `look`: 1 = down, -1 = up. */
  lookY?: number;
  /** For `look`: "camera" or a player name. */
  lookAt?: string;
}

export interface Face {
  player: string;
  /** Blinks and glances around by itself. */
  idle: boolean;
  cues: FaceCue[];
  /** Whether the skin has a face file, so that it can make expressions; null while the player isn't there. */
  found: boolean | null;
}

export type Interpolator = 'catmull-rom' | 'cubic' | 'linear';

export interface PositionKeyframe {
  videoMs: number;
  x: number;
  y: number;
  z: number;
  yaw: number;
  pitch: number;
  roll: number;
  spectate: number | null;
}

export interface TimeKeyframe {
  videoMs: number;
  replayMs: number;
}

export interface Timeline {
  interpolator: Interpolator;
  alpha: number;
  positionKeyframes: PositionKeyframe[];
  timeKeyframes: TimeKeyframe[];
}

export type ScreenshotAt = { replayMs?: number; pose?: Pose } | { videoMs: number };

export interface Screenshot {
  mimeType: string;
  base64: string;
  width: number;
  height: number;
  replayMs: number;
  pose: Pose;
}

export type RenderPreset = 'mp4' | 'mp4-fast' | 'webm' | 'mkv-lossless' | 'png-sequence';

export interface RenderStartParams {
  outputName: string;
  overwrite?: boolean;
  width?: number;
  height?: number;
  fps?: number;
  preset?: RenderPreset;
  bitrateKbps?: number;
}

export type RenderJobState = 'RUNNING' | 'DONE' | 'FAILED' | 'CANCELLED';

export interface RenderStatus {
  jobId: string;
  state: RenderJobState;
  framesDone: number;
  totalFrames: number;
  /** For png-sequence this is a folder holding one PNG per frame. */
  outputPath: string;
  error?: string;
  /** Error kind (see ErrorKind), present when state is FAILED. */
  errorKind?: ErrorKind;
  elapsedMs: number;
}

export interface RenderProgressEvent {
  jobId: string;
  framesDone: number;
  totalFrames: number;
}

type NoParams = Record<string, never> | undefined;

/** Every bridge method with its params and result types. */
export interface BridgeMethods {
  status: { params: NoParams; result: Status };
  'env.check': { params: NoParams; result: EnvCheck };
  'replays.list': { params: NoParams; result: { replays: ReplaySummary[] } };
  'replay.open': { params: { name: string }; result: Status };
  'replay.close': { params: NoParams; result: Status };
  'time.seek': { params: { replayMs: number }; result: { replayMs: number } };
  'time.setSpeed': { params: { speed: number }; result: { speed: number; paused: boolean } };
  'camera.get': { params: NoParams; result: Pose };
  'camera.set': { params: { pose: Pose }; result: Pose };
  'camera.spectate': { params: { entityId: number | null }; result: { spectating: number | null } };
  'world.entities': {
    params: { center?: Vec3; radius?: number; types?: string[]; limit?: number };
    result: { entities: Entity[] };
  };
  'world.markers': { params: NoParams; result: { markers: Marker[] } };
  'world.track': {
    params: { entityId: number; fromMs: number; toMs: number; stepMs: number };
    result: { points: TrackPoint[] };
  };
  'world.surface': {
    params: { x: number; z: number; radius: number; step: number };
    result: Surface;
  };
  'world.solid': { params: { points: [number, number, number][] }; result: { solid: boolean[] } };
  'skins.list': { params: NoParams; result: Skins };
  'skins.set': {
    params: { player: string; skin?: string; account?: string; model?: SkinModel };
    result: Skins;
  };
  'skins.reset': { params: { player?: string }; result: Skins };
  'faces.list': { params: NoParams; result: { faces: Face[] } };
  'faces.set': {
    params: { player: string; idle?: boolean; cues: FaceCue[] };
    result: { faces: Face[] };
  };
  'timeline.get': { params: NoParams; result: Timeline };
  'timeline.set': { params: { timeline: Timeline }; result: { ok: true; durationVideoMs: number } };
  'timeline.clear': { params: NoParams; result: { ok: true } };
  'timeline.undo': { params: NoParams; result: Timeline };
  'timeline.sample': { params: { videoMs: number }; result: { pose: Pose; replayMs: number } };
  'preview.play': { params: { fromVideoMs?: number } | undefined; result: { ok: true } };
  'preview.stop': { params: NoParams; result: { ok: true } };
  screenshot: {
    params: {
      width?: number;
      height?: number;
      format?: 'jpeg' | 'png';
      quality?: number;
      at?: ScreenshotAt;
    };
    result: Screenshot;
  };
  'render.start': {
    params: RenderStartParams;
    result: { jobId: string; outputPath: string; totalFrames: number };
  };
  'render.status': { params: { jobId: string }; result: RenderStatus };
  'render.cancel': { params: { jobId: string }; result: RenderStatus };
}

export type BridgeMethod = keyof BridgeMethods;
export type ParamsOf<M extends BridgeMethod> = BridgeMethods[M]['params'];
export type ResultOf<M extends BridgeMethod> = BridgeMethods[M]['result'];

/** Contents of the discovery file written by the mod. */
export interface BridgeInfo {
  protocolVersion: number;
  port: number;
  token: string;
  pid?: number;
  modVersion?: string;
  minecraftVersion?: string;
  replayModVersion?: string;
  startedAt?: string;
}

/** Events streamed from GET /events. */
export interface BridgeEvents {
  state: Status;
  'render.progress': RenderProgressEvent;
}
