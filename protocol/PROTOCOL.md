# replay-mcp bridge protocol — v1

This is the contract between the Fabric mod (`mod/`, the **bridge**) and the MCP server (`server/`,
the **client**). Both sides implement exactly this. Change this document first, then the code.

## Transport

- The HTTP server inside Minecraft listens on `127.0.0.1` only, on an ephemeral port by
  default. Config `port` in `config/replaymcp.json` overrides it (0 = ephemeral).
- **Discovery file:** `~/.replay-mcp/bridge.json`. The env var `REPLAY_MCP_BRIDGE_FILE` overrides the path
  on both sides. The mod writes it after the server binds and deletes it on clean shutdown.
  ```json
  {"protocolVersion":1,"port":51234,"token":"<64 hex chars>","pid":1234,
   "modVersion":"0.1.0","minecraftVersion":"26.1.2","replayModVersion":"2.6.28",
   "startedAt":"2026-12-22T17:00:00Z"}
  ```
  The token is 32 random bytes in hex, regenerated on each launch.
- `GET /health` needs no auth and returns `{"ok":true,"protocolVersion":1}`.
- `POST /rpc` needs `Authorization: Bearer <token>` (otherwise 401). The body is a single JSON-RPC 2.0
  request (no batches). The response is always HTTP 200 with a JSON-RPC response, except for 401 and 400 on bad JSON.
- `GET /events` needs auth. It is a Server-Sent Events stream with `event:` names `state` and `render.progress`
  (payloads below) and a `: ping` comment every 15 s.

## Conventions

- Times are integer **milliseconds**. `replayMs` is a position in the recording. `videoMs` is a position
  in the output video / camera path timeline.
- Positions are doubles in world coordinates. Angles are degrees: `yaw` uses the Minecraft convention
  (0 = +Z/south, 90 = −X/west), `pitch` is positive looking down, `roll` 0 is level.
- `Pose = {x, y, z, yaw, pitch, roll}`.
- Replays are referenced by **name**, meaning the file name without `.mcpr` inside the recordings
  folder. The bridge never accepts paths; names containing `/`, `\` or `..` are rejected.
- Output files go into the Replay Mod render folder (`<gameDir>/replay_videos/`). `outputName`
  is a bare file name stem, and the bridge appends the extension.

## Errors

Every error is a JSON-RPC error with `code: -32000` (or the standard -32600/-32601/-32602) and
`data: {kind, hint?}`. `message` is human/LLM readable.

| kind | meaning |
|---|---|
| `NO_REPLAY` | no replay is open |
| `BUSY` | the command isn't allowed in the current state (`data.state` included) |
| `INVALID_ARGUMENT` | bad params (e.g. timeline validation failed; `data.problems: string[]`) |
| `NOT_FOUND` | unknown replay name / entity / job |
| `TIMEOUT` | the game didn't complete the operation in time |
| `FFMPEG_MISSING` | no ffmpeg for a video preset |
| `REPLAY_MOD_ERROR` | Replay Mod threw; message carries the exception text |
| `INTERNAL` | anything else |

## States

`NO_REPLAY`, `OPENING`, `IDLE`, `PREVIEWING`, `RENDERING`, `CLOSING`.
The `state` event payload is the same object as the `status` result.

## Methods

### `status` → Status
```json
{"state":"IDLE","replay":{"name":"2026_12_01_base","durationMs":612000,"recordingPlayerEntityId":12,
  "serverName":"Singleplayer","date":"2026-12-01T18:00:00Z","mcVersion":"26.1.2"} | null,
 "replayMs":130000,"speed":1.0,"paused":false,
 "camera":Pose | null,"spectating":entityId | null,
 "timeline":{"positionKeyframes":8,"timeKeyframes":2,"durationVideoMs":15000},
 "render":{"jobId":"r1","framesDone":10,"totalFrames":450} | null}
```

### `env.check` → `{ffmpeg:{found:bool, path?:string}, window:{width,height,focused}, replayModVersion, minecraftVersion, recordingsDir, rendersDir}`

### `replays.list` → `{replays:[{name, durationMs, date, serverName, mcVersion, sizeBytes, players:[string]}]}`
`players` is the player names from metaData if present, otherwise `[]`.

### `replay.open {name}` → Status
Closes any open replay first. Resolves once the world is loaded and state is `IDLE`
(timeout 60 s). Passes `checkModCompat=false`, so no compat GUI appears.

### `replay.close` → Status

### `time.seek {replayMs}` → `{replayMs}`
Allowed only in `IDLE`. Resolves after the jump completes and chunks have had ≥5 frames to render.
A backward seek restarts the replay internally and may take seconds. The camera position is kept.

### `time.setSpeed {speed}` → `{speed, paused}` · speed 0 = pause; max 16.

### `camera.get` → Pose · `camera.set {pose}` → Pose (also stops spectating)
### `camera.spectate {entityId | null}` → `{spectating}`

### `world.entities {center?:{x,y,z}, radius?:number(=128), types?:string[], limit?:int(=50)}`
→ `{entities:[{id, uuid, type:"minecraft:player", name?, x,y,z, yaw,pitch, distance?}]}`
These are live entities at the current replay time, sorted by distance to `center` (or to the camera).

### `world.markers` → `{markers:[{name?, replayMs, pose?:Pose}]}`

### `world.track {entityId, fromMs, toMs, stepMs(>=250)}` → `{points:[{replayMs, x,y,z, yaw,pitch}]}`
Uses Replay Mod's EntityPositionTracker. The first call per replay may take tens of seconds
(timeout 180 s). At most 2000 points. Points where the entity doesn't exist are omitted.

### `world.surface {x, z, radius(<=256), step(>=1)}` → `{step, origin:{x,z}, size, heights:int[][]}`
These are the top non-air block Y values (`heights[i][j]` at `origin.x + i*step`, `origin.z + j*step`),
with null where the chunk isn't loaded.

### `world.solid {points:[[x,y,z],...]}` (≤512) → `{solid:bool[]}` (true if the block's collision shape is non-empty)

### Timeline

The canonical timeline JSON exchanged over the bridge (simpler than Replay Mod's internal format):
```json
{"interpolator":"catmull-rom" | "cubic" | "linear", "alpha":0.5,
 "positionKeyframes":[{"videoMs":0, "x":..,"y":..,"z":..,"yaw":..,"pitch":..,"roll":0, "spectate":null}],
 "timeKeyframes":[{"videoMs":0, "replayMs":130000}]}
```
- `interpolator` applies to the position path. The time path always uses linear interpolation.
- Validation (`INVALID_ARGUMENT` with `problems`): at least 2 of each keyframe type,
  `videoMs` strictly increasing within each list, `replayMs` within `[0, durationMs]`, finite numbers.
- Yaw is taken as given (no wrapping), so the client must unwrap it for continuity.

`timeline.get` → Timeline (empty lists if none) ·
`timeline.set {timeline}` → `{ok:true, durationVideoMs}`: replaces the current timeline and pushes the
previous one onto the undo stack (depth 20) ·
`timeline.clear` → `{ok:true}` (also undoable) · `timeline.undo` → Timeline (`NOT_FOUND` if the stack is empty).
Timelines are persisted to the replay file through Replay Mod's normal autosave.

`timeline.sample {videoMs}` → `{pose:Pose, replayMs}` evaluates the current timeline using Replay Mod's
own interpolation.

### `preview.play {fromVideoMs?:int}` → `{ok:true}` · state goes to `PREVIEWING` and back to `IDLE` when done.
### `preview.stop` → `{ok:true}`

### `screenshot {width?(=1280), height?(=720), format?:"jpeg"|"png"(="jpeg"), quality?(=0.85), at?}`
`at` is optional: `{replayMs?, pose?}` or `{videoMs}`. `videoMs` samples the timeline and applies the
resulting replayMs and pose. The bridge seeks or poses first (only in `IDLE`), waits for chunks and frames,
and captures **without GUI/HUD**.
→ `{mimeType, base64, width, height, replayMs, pose}`. Max 1920×1080.

### Rendering

`render.start {outputName, overwrite?(=false), width?(=1920), height?(=1080), fps?(=60),
  preset?:"mp4"|"mp4-fast"|"webm"|"mkv-lossless"|"png-sequence"(="mp4"), bitrateKbps?(=20000)}`
→ `{jobId, outputPath, totalFrames}`. Requires `IDLE` and a valid timeline. It fails with `INVALID_ARGUMENT`
if the file exists and `overwrite` is false, and with `FFMPEG_MISSING` before starting if a video preset has no ffmpeg.

`render.status {jobId}` → `{jobId, state:"RUNNING"|"DONE"|"FAILED"|"CANCELLED", framesDone, totalFrames,
  outputPath, error?, elapsedMs}`. This is answerable while rendering (read from the bridge thread).

`render.cancel {jobId}` → render.status result.

`render.progress` event: `{jobId, framesDone, totalFrames}`, at most 2 per second.
