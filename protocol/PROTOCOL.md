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
- `params` may be omitted, `null` or `{}` for methods without required parameters; all three are equivalent.
  Non-object params (e.g. an array) are rejected with -32600.

## Conventions

- Times are integer **milliseconds**. `replayMs` is a position in the recording. `videoMs` is a position
  in the output video / camera path timeline.
- Positions are doubles in world coordinates. Angles are degrees: `yaw` uses the Minecraft convention
  (0 = +Z/south, 90 = −X/west), `pitch` is positive looking down, `roll` 0 is level.
- `Pose = {x, y, z, yaw, pitch, roll}`. For the camera, `y` is where the picture is taken from (the eyes).
  Replay Mod itself stores the feet of its camera entity, 1.62 blocks lower; the bridge converts.
- Replays are referenced by **name**, meaning the file name without `.mcpr` inside the recordings
  folder. The bridge never accepts paths; names containing `/`, `\` or `..` are rejected.
- Output files go into the Replay Mod render folder (`<gameDir>/replay_videos/`). `outputName`
  is a bare file name stem, and the bridge appends the extension.

## Errors

Every error is a JSON-RPC error with `data: {kind, hint?, ...}`. `message` is human/LLM readable.
Codes: `INVALID_ARGUMENT` uses -32602; an unknown method uses -32601 with kind `NOT_FOUND`;
a malformed request uses -32600 (kind `INVALID_ARGUMENT`); every other kind uses -32000.
Clients should switch on `data.kind`, not on the code.

| kind | meaning | extra `data` |
|---|---|---|
| `NO_REPLAY` | no replay is open | |
| `BUSY` | the command isn't allowed in the current state | always `state: string` (the current state) |
| `INVALID_ARGUMENT` | bad params | `problems: string[]` whenever validation produced a list (e.g. timeline validation) |
| `NOT_FOUND` | unknown method / replay name / entity / job | |
| `TIMEOUT` | the game didn't complete the operation in time | |
| `FFMPEG_MISSING` | no ffmpeg for a video preset | |
| `REPLAY_MOD_ERROR` | Replay Mod threw; message carries the exception text | |
| `INTERNAL` | anything else | |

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
- With no replay open (`NO_REPLAY`, `OPENING`), `replay`, `replayMs`, `speed`, `paused`, `camera`,
  `spectating` and `timeline` are all `null`; every key is always present.
- `replay.recordingPlayerEntityId` is nullable. Replay Mod only knows it for recordings made on a
  server; singleplayer recordings report `null`. Find the recording player via `world.entities`
  (`types:["minecraft:player"]`) instead.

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
Replay Mod opens a replay playing at speed 1; a seek may leave playback paused (read `paused` from
`status` afterwards, or call `time.setSpeed` explicitly).

### `time.setSpeed {speed}` → `{speed, paused}` · speed 0 = pause; max 16.

### `camera.get` → Pose · `camera.set {pose}` → Pose (also stops spectating)
### `camera.spectate {entityId | null}` → `{spectating}`

### `world.entities {center?:{x,y,z}, radius?:number(=128), types?:string[], limit?:int(=50)}`
→ `{entities:[{id, uuid, type:"minecraft:player", name?, x,y,z, yaw,pitch, distance?}]}`
These are live entities at the current replay time, sorted by ascending distance to `center` (or to the
camera), then cut to `limit` (1..1000). `radius` may be any positive number (e.g. 100000 for "everything
loaded"); it defaults to 128 when omitted.

### `world.markers` → `{markers:[{name?, replayMs, pose?:Pose}]}`
Here `pose` is where the recording player stood (feet, like `world.entities`) and looked.

### `world.track {entityId, fromMs, toMs, stepMs(>=250)}` → `{points:[{replayMs, x,y,z, yaw,pitch}]}`
Uses Replay Mod's EntityPositionTracker. The first call per replay may take tens of seconds
(timeout 180 s). At most 2000 points. Points where the entity doesn't exist are omitted.

### `world.surface {x, z, radius(<=256), step(>=1)}` → `{step, origin:{x,z}, size, heights:int[][]}`
These are the top non-air block Y values (`heights[i][j]` at `origin.x + i*step`, `origin.z + j*step`),
with null where the chunk isn't loaded.

### `world.solid {points:[[x,y,z],...]}` (≤512) → `{solid:bool[]}` (true if the block's collision shape is non-empty)

### Skins

Players can wear another skin while the replay plays. The recording itself is never changed; the
choices are remembered per replay in `config/replaymcp-looks.json` and put back on when it is opened.

### `skins.list` → Skins
```json
{"folder":"C:/…/.minecraft/replay_skins",
 "skins":[{"name":"knight","size":64,"model":"wide","face":true},{"name":"holiday","problem":"a skin is 64x64 …"}],
 "worn":[{"player":"Steve","skin":"knight","model":"auto"},{"player":"Alex","account":"jeb_","model":"slim"}],
 "players":["Alex","Steve"]}
```
`face` tells whether a face file lies next to the skin (see Faces); `faceProblem` says what is wrong with one.
`skins` are the PNGs in `folder` (at most 500), `players` the names of the players present at the
current replay time.

### `skins.set {player, skin | account, model?:"auto"|"slim"|"wide"(="auto")}` → Skins
Exactly one of `skin` (a bare name from `skins.list`, without `.png`) and `account` (a Minecraft account
whose current skin is loaded from Mojang). `player` is a player name, upper and lower case are the same;
it may be someone who isn't there yet. Skins are 64×64, the old 64×32, or a multiple up to 1024.
`model` is the arm width: `slim` is 3 pixels, `wide` 4, and `auto` goes by the skin.
`NOT_FOUND` if there is no such skin or account. The recorded cape stays.

### `skins.reset {player?}` → Skins
Gives the player, or everyone, the recorded skin back.

### Faces

The mod can animate the faces of players while the replay plays: eyes with lids, raised eyebrows and nose, and a mouth
that opens into the head, with teeth and a tongue. This needs a skin from `skins.set` with a face
file next to it, `knight.face.json` for `knight.png`, which says where these go and which colours they have
(`.claude/skills/make-skin-compatible/SKILL.md` has the format). It is read whenever the skin is put on.
Mannequins with the name of a player look like that player. Like skins this never changes the recording and is remembered per replay.
What a face looks like depends only on the replay time, so previews, screenshots and renders agree.

### `faces.list` → Faces
```json
{"faces":[{"player":"Steve","idle":true,"found":true,"cues":[
  {"fromMs":14000,"toMs":null,"expression":"laugh","strength":1},
  {"fromMs":15000,"toMs":15450,"expression":"wink-left","strength":1},
  {"fromMs":16000,"toMs":18000,"expression":"look","strength":1,"lookAt":"Alex"}]}]}
```
`found` is false if the skin has no face file (the face then stays as it is), and null
while the player isn't there.

### `faces.set {player, idle?:bool(=true), cues:[Cue]}` → Faces
Replaces everything the player's face does; `idle:false` with no cues removes it. At most 1000 cues.
- `idle`: blink and glance around naturally, apart from the cues.
- Cue: `fromMs`, `toMs` (null = keep it up), `expression`, `strength` (0..1, default 1).
- `expression`, by the part of the face it moves:
  - mood: `neutral`, `laugh`, `sad`, `angry`, `surprised`, `smirk`, `scared`, `sleepy`. The other moods of 0.3.0 are
    still accepted and become the closest of these, for example `crying` becomes `sad`. Each mood has its own speed
    (`surprised` is there in 0.15 s, `sad` takes 1.4 s); the eyebrows move first and the mouth last. A mood that starts
    within 0.1 s of the end of another one takes over without a neutral face between.
  - lids: `blink`, `wink-left`, `wink-right`, `closed`
  - eyes: `look`, with `lookX` (1 = all the way to the player's own left, -1 = right) and `lookY` (1 = down,
    -1 = up), or with `lookAt`: `"camera"` or the name of a player to keep looking at
  - mouth: `talk`
- Cues for different parts combine. Of several for the same part the one that started last wins, and when
  it is over the earlier one shows again.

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
`at` is optional: `{replayMs?, pose?}` (either or both) or `{videoMs}` (alone). `videoMs` samples the
timeline and applies the resulting replayMs and pose. With both `replayMs` and `pose`, the bridge seeks
first and then poses the camera. The bridge seeks or poses first (only in `IDLE`), waits for chunks and
frames, and captures **without GUI/HUD**: it hides the GUI for a few frames and reads back a normal
rendered frame (entities and name tags included), cropped to the requested aspect ratio and scaled.
→ `{mimeType, base64, width, height, replayMs, pose}`. Max 1920×1080.

### Rendering

`render.start {outputName, overwrite?(=false), width?(=1920), height?(=1080), fps?(=60),
  preset?:"mp4"|"mp4-fast"|"webm"|"mkv-lossless"|"png-sequence"(="mp4"), bitrateKbps?(=20000)}`
→ `{jobId, outputPath, totalFrames}`. Requires `IDLE` and a valid timeline. It fails with `INVALID_ARGUMENT`
if the file exists and `overwrite` is false, and with `FFMPEG_MISSING` before starting if a video preset has no ffmpeg.

`render.status {jobId}` → `{jobId, state:"RUNNING"|"DONE"|"FAILED"|"CANCELLED", framesDone, totalFrames,
  outputPath, error?, errorKind?, elapsedMs}`. This is answerable while rendering (read from the bridge thread).
`errorKind` is an error kind from the table above, present when `state` is `FAILED`.
For `png-sequence`, `outputPath` is a folder (`<rendersDir>/<outputName>/`) holding one PNG per frame.

`render.cancel {jobId}` → render.status result.

`render.progress` event: `{jobId, framesDone, totalFrames}`, at most 2 per second.
