# Replay MCP mod

The Minecraft half of Replay MCP: a client-only Fabric mod for **Minecraft 26.1.x** that
runs a small JSON-RPC bridge inside the game, so the MCP server in [`../server`](../server)
can drive [Replay Mod](https://www.replaymod.com/). The bridge implements
[`../protocol/PROTOCOL.md`](../protocol/PROTOCOL.md).

## Requirements

- **JDK 25.** Minecraft 26.1 and Fabric Loom 1.20 both need it. The Gradle daemon asks for a
  Java 25 toolchain (`gradle/gradle-daemon-jvm.properties`), so Gradle itself can start on an
  older JDK, but a JDK 25 must be installed (or downloadable through toolchain auto-provisioning).
- Internet access on the first build. Minecraft, Fabric and Replay Mod
  (`maven.modrinth:replaymod:26.1-2.6.28`, from the Modrinth Maven) are downloaded by Gradle.
- For the integration test: a desktop session (or Xvfb) and `ffmpeg` on `PATH`.

## Build

```sh
./gradlew build          # compile, unit tests, mod jar
```

The mod jar lands in **`build/libs/replaymcp-<version>.jar`** (the `-sources` jar next to it is
for IDEs). Copy it into `.minecraft/mods/` together with Fabric API and Replay Mod 2.6.28.

## Run

```sh
./gradlew runClient      # development client with Fabric API and Replay Mod
```

The game directory is `run/`. Recordings go into `run/replay_recordings/`, renders into
`run/replay_videos/`. On start the mod writes `~/.replay-mcp/bridge.json` (port and token).
`REPLAY_MCP_BRIDGE_FILE` overrides that path. Settings live in `run/config/replaymcp.json`:

```json
{ "enabled": true, "port": 0 }
```

`port: 0` picks a free port on each launch.

## Tests

| Command | What it does |
|---|---|
| `./gradlew test` | JUnit 5 unit tests for the pure logic: JSON-RPC parsing, params, state machine, dispatcher, timeline parsing and validation, names, discovery file, config. |
| `./gradlew runClientGameTest` | Fabric client game test: creates a world, builds a small gold "base", records it with Replay Mod and saves the replay to `build/fixtures/selftest.mcpr`. It also smoke-tests the bridge with no replay open. |
| `./gradlew runSelfTest` | Starts a normal client with that fixture and calls every bridge method over HTTP: open, seek, camera, entities, track, timeline, preview, screenshots, a real render and cancel. Fails unless `build/selftest/report.json` says `passed`. |
| `./gradlew integrationTest` | Both of the above, in order. |
| `./gradlew runE2eClient` | A plain dev client with the fixture in `build/run/e2e/` and the discovery file at `build/run/e2e/bridge.json`, for the MCP server's end-to-end test (`cd server && npm run test:e2e`). |

`build/selftest/` also gets the screenshots taken during the run (`*.jpg`, `*.png`) and a
frame extracted from the rendered video, so you can check the framing by eye.

The self test is a separate run instead of a game test because a paused replay stops game
ticks, and client game tests only regain control on ticks.

Both runs open a real game window. On a headless Linux machine, wrap them in Xvfb:

```sh
sudo apt-get install -y xvfb mesa-utils libgl1-mesa-dri ffmpeg
xvfb-run -a -s "-screen 0 1920x1080x24" ./gradlew integrationTest
```

## Layout

```
src/main/java/io/github/almostfelix/replaymcp/
  ReplayMcpClient   entrypoint: config, bridge, discovery file, shutdown
  bridge/           HTTP server (JDK HttpServer), JSON-RPC, auth, SSE events, discovery file
  command/          state machine, dispatcher, params, one handler class per method group
  model/            plain records and pure logic (timeline, validation, names, ...)
  config/           config/replaymcp.json
  adapter/          the only package that touches Replay Mod and Minecraft classes
  mixin/            hooks that let players and their stand-ins wear another skin and make faces
src/gametest/       fixture recorder (client game test) and the HTTP self test
src/test/           unit tests
```

Game calls run on the client thread through `adapter/ClientThread`. Waits that must keep working
while a replay is paused count rendered frames instead of ticks (`adapter/FrameWaiter`).
