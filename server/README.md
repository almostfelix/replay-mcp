# replaymod-mcp

An [MCP](https://modelcontextprotocol.io) server that lets Claude direct **Minecraft Replay Mod**:

> "Slow orbit around my base from 2:10 to 2:25, then render it in 1080p."

Claude finds your base from the recording, plans the camera path, checks its own framing on a
contact sheet of screenshots, writes the keyframes into Replay Mod's timeline and renders the video.

```
Claude Code / Desktop ──stdio (MCP)──▶ replaymod-mcp ──HTTP JSON-RPC (127.0.0.1)──▶ Replay MCP mod ──▶ Replay Mod
```

This package is the MCP server half. It needs the **Replay MCP Fabric mod** running inside Minecraft
(see the repository root). All shot geometry and validation live here, in TypeScript, so they can
change without restarting the game.

## Requirements

- Node.js 22 or newer
- Minecraft **26.1.x** with Fabric Loader, [Replay Mod](https://www.replaymod.com/) and the Replay MCP mod
- [ffmpeg](https://ffmpeg.org/) on `PATH` for video presets (`png-sequence` works without it)

The MCP server starts fine without Minecraft. Tools then answer with a clear "start Minecraft" error
until the game is running, and pick the game up automatically when it starts (or restarts).

## Install

### Claude Code

```sh
claude mcp add replay -- npx -y replaymod-mcp
```

From a local checkout instead:

```sh
cd server
npm install
npm run build
claude mcp add replay -- node /absolute/path/to/replay-mcp/server/dist/index.js
```

### Claude Desktop

Add this to `claude_desktop_config.json` (Settings → Developer → Edit Config):

```json
{
  "mcpServers": {
    "replay": {
      "command": "npx",
      "args": ["-y", "replaymod-mcp"]
    }
  }
}
```

For a local build, use `"command": "node"` and `"args": ["C:\\path\\to\\replay-mcp\\server\\dist\\index.js"]`.

## Usage

Start Minecraft, then just ask:

- "List my replays and open the newest one."
- "Where is my base in this replay?"
- "Slow orbit around my base from 2:10 to 2:25."
- "Follow me from 4:00 to 4:30 from behind, a bit higher."
- "Show me a preview, then render it as base-orbit in 1080p 60 fps."

The `cinematic_shot` prompt walks Claude through the whole workflow:
resolve target → `plan_shot` → `preview_shot` → adjust → `apply_shot` → `render`.

Times can be written as `"2:10"`, `"1:02:03"`, `"130s"`, `"130.5s"`, `"1500ms"` or a number of
seconds. Coordinates use Minecraft's axes: +X east, +Z south, Y up. Yaw 0 faces south, 90 faces west,
and positive pitch looks down.

## Tools

| Group     | Tool                                    | What it does                                                                                                          |
| --------- | --------------------------------------- | --------------------------------------------------------------------------------------------------------------------- |
| Inspect   | `list_replays`                          | Recordings with duration, date, server and players                                                                    |
|           | `open_replay` / `close_replay`          | Open a replay by name, or close it                                                                                    |
|           | `get_status`                            | State, replay time, camera, timeline size and render progress                                                         |
|           | `find_locations`                        | Markers, named entities, the places the recording player spent most time (the "my base" heuristic), spawn, players    |
|           | `get_player_path`                       | A player's or entity's positions over a time range                                                                    |
| Shoot     | `plan_shot`                             | Builds an orbit, dolly, flyover, crane, follow, static or reveal shot without applying it. Returns stats and warnings |
|           | `apply_shot`                            | Writes a plan into the timeline (`replace` or `append`)                                                               |
|           | `preview_shot`                          | Contact sheet of screenshots along a plan or the applied timeline, which Claude uses to check its own work            |
|           | `play_preview` / `stop_preview`         | Plays the path in the game window for you                                                                             |
| Skins     | `list_skins`, `set_skin`                | Dress players in a PNG from `replay_skins/` or in a Minecraft account's skin, or give the recorded one back           |
| Faces     | `set_expressions`                       | Smile, laugh, wink, look, talk and more at given replay times                                                         |
|           | `list_expressions`, `clear_expressions` | Show what faces do, or remove it                                                                                      |
| Low level | `seek`, `set_speed`                     | Replay time and playback speed                                                                                        |
|           | `set_camera`, `look_at`, `screenshot`   | Free camera control and inline images (no HUD)                                                                        |
|           | `get_timeline`, `set_timeline`          | Read the raw keyframes, or replace them (yaw unwrapped automatically)                                                 |
|           | `clear_timeline`, `undo_timeline`       | Clear the timeline, or step back through up to 20 changes                                                             |
| Output    | `render`                                | Renders to `replay_videos/` with progress notifications and returns the output path                                   |
|           | `render_status`, `cancel_render`        | Check on a render job, or cancel it                                                                                   |
|           | `check_environment`                     | Bridge connection, versions, ffmpeg, window and folders                                                               |

**Resources:** `replay://replays`, `replay://current/status`, `replay://current/timeline`,
`replay://current/markers` (JSON).

### Shot types

| Type      | Key parameters                                                                                                                                                                          |
| --------- | --------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `orbit`   | `target`, `radius` (24), `height` (8), `degrees` or `pace` (very-slow 5°/s, slow 10°/s, medium 20°/s, fast 40°/s), `direction` (ccw), `start_angle`, `end_radius`/`end_height` (spiral) |
| `dolly`   | `start`, `end` (optionally with yaw/pitch), `look_at`                                                                                                                                   |
| `flyover` | `start`, `end`, `altitude`, `tilt` (30° down)                                                                                                                                           |
| `crane`   | `position`, `rise`, `look_at` or `pitch_start`/`pitch_end`                                                                                                                              |
| `follow`  | `entity` ("me", a player name or an id), `distance` (6), `follow_height` (3), `angle`, `smoothing`, `max_turn_rate` (45°/s)                                                             |
| `static`  | `position`, plus `look_at` or yaw/pitch                                                                                                                                                 |
| `reveal`  | `target`, `start_distance` (4) → `end_distance` (40), `height` → `end_height`, `sweep`                                                                                                  |

Every shot takes `from`/`to` (replay time) and optionally `speed` (0.5 is slow motion) or
`video_duration`. By default the video runs in real time. Plans are checked for camera speed,
sharp turns, very large radii and, when the game is running, whether the camera passes through
solid blocks.

## Configuration

| Environment variable     | Default                     | Meaning                                                                            |
| ------------------------ | --------------------------- | ---------------------------------------------------------------------------------- |
| `REPLAY_MCP_BRIDGE_FILE` | `~/.replay-mcp/bridge.json` | Discovery file written by the mod (port + token). Set the same value for the game. |

The server writes logs to stderr only. stdout carries MCP messages.

## Troubleshooting

- **"Can't reach Minecraft: the discovery file … does not exist"**: Minecraft isn't running, or
  the Replay MCP mod isn't installed. Start the game and retry. You don't need to restart Claude.
- **"nothing answers on 127.0.0.1:…, stale discovery file"**: the game crashed and left the file
  behind. Start Minecraft again; the mod overwrites it.
- **"protocol vN"**: the mod and this server are different versions. Update both.
- **Black or stale screenshots**: keep the Minecraft window un-minimised. Run `check_environment`.
- **`FFMPEG_MISSING`**: install ffmpeg and put it on `PATH`, or render with `preset: "png-sequence"`.
- **`BUSY`**: a preview or render is running. Use `stop_preview` or `cancel_render`, or wait.
- **Long first `find_locations`**: Replay Mod indexes entity positions the first time, which can take tens of
  seconds. Later calls are cached.

## Development

```sh
npm install
npm run build      # tsc → dist/
npm test           # vitest: unit tests plus contract tests against an in-memory fake bridge
npm run lint       # eslint (typescript-eslint strict, type-checked)
npm run typecheck
npm run format
```

`test/fake-bridge.ts` implements the bridge protocol in memory (HTTP + SSE + discovery file), so
you can work on tools without Minecraft. The contract lives in
[`protocol/PROTOCOL.md`](../protocol/PROTOCOL.md).

"me" means the recording player. Replay Mod only knows its entity id for recordings made on a
server; for singleplayer recordings the server takes the only player entity in the replay, and
if there are several it lists them so Claude can ask which one is you.

### End-to-end test

`npm run test:e2e` drives the built server over stdio with the MCP client, against a real
Minecraft with the mod and Replay Mod, the way Claude would: `check_environment`, `list_replays`,
`open_replay`, `find_locations` (marker, the "Base" armor stand, the player), a slow orbit around
the base with `preview_shot` contact sheets, `apply_shot`, `get_timeline`, `play_preview` /
`stop_preview`, `screenshot`, a 640x360 mp4 `render`, a follow shot of "me" and `close_replay`.
It is not part of `npm test`. It needs a desktop session and `ffmpeg` on `PATH`.

```sh
cd mod
./gradlew runClientGameTest   # once: records the fixture replay build/fixtures/selftest.mcpr
./gradlew runE2eClient        # dev client with the fixture; leave it running
# in another terminal
cd server
npm run test:e2e
```

The test waits up to 4 minutes for the game (`REPLAY_MCP_E2E_WAIT_MS`) and reads the discovery
file at `mod/build/run/e2e/bridge.json` unless `REPLAY_MCP_BRIDGE_FILE` says otherwise.
`REPLAY_MCP_E2E_REPLAY` picks another replay (default `selftest`). It logs every tool call and
its result, and saves the contact sheets, the screenshot and a frame of the rendered video in
`server/e2e-output/`: look at them, a passing run should show the gold "base" in every frame.
The video itself lands in `mod/build/run/e2e/replay_videos/e2e-orbit.mp4`.

## License

GPL-3.0-or-later. Replay Mod is GPL-3.0, and this project is a companion to it.
