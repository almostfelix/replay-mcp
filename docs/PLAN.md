# replay-mcp — Plan

Let Claude drive Minecraft Replay Mod: *"slow orbit around my base from 2:10 to 2:25"*
→ camera path built, previewed, rendered to video.

Status: M0–M5 implemented and verified in game (v0.1.0); M6 partly done (CI, release workflow). **Authoritative bridge contract: `protocol/PROTOCOL.md`** (this table is the original sketch). Planned (2026-12-22). Research basis: Replay Mod source at `stable` 2.6.28
(`13ca343`), MCP spec 2026-07-28, MCP Fabric v1.1.0.

---

## 1. Key findings that shape the design

| Finding | Consequence |
|---|---|
| No existing live Replay Mod MCP/automation found. Closest: offline `.mcpr` timeline writers, ReplayModCinematics (GPL add-on, camera presets). | Build our own. Offline timeline writing is a viable fallback. |
| Replay Mod is GPL-3.0, has **no public API**, no Maven artifact, Fabric only (no NeoForge). `com.replaymod.*` names are stable across MC versions. | replay-mcp is **GPL-3.0**. Compile against a local Replay Mod jar; declare `depends: replaymod`; never bundle it. |
| The useful calls exist but are internal: `ReplayModReplay.startReplay`, `ReplayHandler.doJump`, `CameraEntity.setCameraPosRot`, `SPTimeline.addPositionKeyframe/addTimeKeyframe`, `RealtimeTimelinePlayer`, `VideoRenderer.renderVideo`, events `ReplayOpenedCallback` / `ReplayRenderCallback`. | A thin Java "adapter" layer isolates all Replay Mod calls (one place to fix on upgrades). |
| Preview playback logic in `GuiPathing` is private; render runs a **blocking** frame loop on the render thread; errors pop GUI screens; `doJump` is a no-op during playback/render. | Reimplement path validation + playback; run render as a job with a state machine that rejects conflicting commands; suppress/close error screens. |
| MCP Fabric (MIT) is a gameplay-control mod; not extensible; nothing for Replay Mod. Its **architecture** is right: localhost HTTP bridge in the mod + token discovery file + TS stdio MCP server. | Don't depend on or fork it. Copy the pattern. |
| MCP Java SDK in-JVM needs Jetty + Reactor + Jackson shading; Claude Desktop handles local HTTP servers poorly. TS SDK tracks spec fastest; Claude Code supports images, progress, tasks extension. | **Option B**: TypeScript stdio MCP server ↔ JSON-RPC bridge in the mod. |

---

## 2. Architecture

```
Claude Code / Desktop
      │ stdio (MCP 2026-07-28, TS SDK v2)
┌─────▼──────────────────────────────┐
│ server/  (TypeScript, Node ≥22)    │
│  - MCP tools/resources/prompts     │
│  - shot planner (orbit, dolly, …)  │  ← pure math, unit-tested
│  - path validation, time parsing   │
│  - bridge client + reconnect       │
└─────┬──────────────────────────────┘
      │ HTTP JSON-RPC  POST /rpc, GET /events (SSE)
      │ 127.0.0.1:<port>, bearer token from ~/.replay-mcp/bridge.json
┌─────▼──────────────────────────────┐
│ mod/  (Fabric, Java 21)            │
│  bridge/   JDK HttpServer + Gson   │  ← no extra deps (both ship with MC/JDK)
│  command/  typed handlers, state   │
│            machine, job registry   │
│  adapter/  ALL Replay Mod calls    │  ← only package touching com.replaymod
│  mixin/    suppress GUI popups     │
└─────┬──────────────────────────────┘
      │ marshalled onto client thread (MinecraftClient.submit / ReplayMod.runLater)
  Replay Mod 2.6.x  +  Minecraft
```

**Division of labour:** the mod is deliberately dumb ("set these keyframes", "seek to t",
"screenshot now"). All intelligence (shot geometry, defaults, validation messages written
for an LLM) lives in TypeScript, so it can change without restarting Minecraft.

### Threading rules (mod)
- Bridge thread receives RPC → `client.submit(...)` → wait on future with timeout.
- Never block the client thread on I/O. Screenshot encode/base64 happens off-thread.
- Render: started via `runLaterWithoutLock`; progress read from the `VideoRenderer`
  instance (captured in `ReplayRenderCallback.Pre`) **from the bridge thread**, because
  client tasks stall during render.
- "Wait until ready" is done by tick or frame callbacks completing futures (after seek, chunk load, replay open).

### Mod state machine
`NO_REPLAY → OPENING → IDLE ⇄ PREVIEWING`, `IDLE → RENDERING → IDLE`, `* → CLOSING`.
Every command declares which states it's allowed in; otherwise it returns a structured
error like `{code:"BUSY", state:"RENDERING", hint:"call render_cancel or wait"}`.

---

## 3. Bridge protocol (mod side, v1)

JSON-RPC 2.0 over `POST /rpc`. `GET /events` streams `state` and `render.progress`.
`GET /health` needs no auth. The discovery file `~/.replay-mcp/bridge.json` holds
`{port, token, pid, modVersion, protocolVersion, mcVersion, replayModVersion}`.
The port is chosen at launch and the file is deleted on shutdown.

| Method | Notes |
|---|---|
| `status` | state, open replay, current/total time, camera pose, speed, paused |
| `replays.list` | files in recording folder + metaData (duration, date, server, players) |
| `replay.open {file}` / `replay.close` | `startReplay(file, checkModCompat=false, async=true)` |
| `time.seek {replayMs}` / `time.setSpeed {speed}` | resolves when the jump completes (backward jumps restart the replay) |
| `camera.get` / `camera.set {x,y,z,yaw,pitch,roll}` / `camera.spectate {entityId}` | |
| `world.entities {near?, types?}` | live entities at current time |
| `world.track {entityId, fromMs, toMs, stepMs}` | via `EntityPositionTracker` (slow first load → job) |
| `world.markers` | `replayFile.getMarkers()` |
| `world.surface {x,z,radius}` | heightmap samples, for picking camera heights or avoiding terrain |
| `timeline.get` / `timeline.set {json}` / `timeline.clear` | Replay Mod `timelines.json` format; snapshot before replacing (undo) |
| `timeline.saveAs {name}` / `timeline.load {name}` | named timelines in the replay file |
| `preview.play {fromMs?}` / `preview.stop` | `RealtimeTimelinePlayer`, for the human watching |
| `screenshot {w,h, pose?, replayMs?, format}` | optionally seek+pose first; returns JPEG/PNG base64 |
| `render.start {settings}` → jobId, `render.status`, `render.cancel` | `VideoRenderer` with `RenderSettings`; ffmpeg preflight |
| `env.check` | ffmpeg found? window focused/size? Replay Mod version supported? |

---

## 4. MCP surface (what Claude sees)

Tools are designed for intent, not 1:1 with RPC. Times accept `"2:10"`, `"130s"` or ms.

**Inspect**
- `list_replays`, `open_replay(name)`, `get_status`
- `find_locations(query?)` → markers, recording player's positions (e.g. where they spent the most time, which is a "base" heuristic), named players. Used to resolve "my base".
- `get_player_path(player, from, to)`

**Shoot (high level, the main entry point)**
- `plan_shot(type, target, from, to, options)` → keyframes **plus** a description, without applying them.
  Types: `orbit` (center, radius, height, degrees, direction), `dolly`/`flyover` (a→b),
  `crane`, `follow` (entity, offset), `static`, `reveal` (pull-back).
  "slow" maps to a degrees/sec default; video duration defaults to the replay span (1:1 time)
  unless `speed`/`video_duration` is given.
- `apply_shot(plan_id | keyframes, mode: replace|append)`
- `preview_shot(samples=6)` → contact sheet image (screenshots at evenly spaced path times). **This is how Claude checks its own work.**
- `play_preview()` / `stop_preview()` plays it in-game for the user.

**Low level (escape hatch)**
- `seek`, `set_camera`, `screenshot`, `get_timeline`, `set_keyframes`, `clear_timeline`, `undo_timeline`

**Output**
- `render(preset, resolution, fps, output_name)` → task (MCP tasks extension) with progress,
  fallback `render_status(job)`; returns output path.

**Resources:** `replay://list`, `replay://current/timeline`, `replay://current/markers`.
**Prompt:** `cinematic_shot`, a guided workflow: resolve target → plan → preview → confirm → render.

### Shot math notes (server/src/shots)
- MC yaw: `yaw = atan2(-dx, dz)` in degrees, pitch = `-atan2(dy, horiz)`. **Unwrap yaw** so
  consecutive keyframes never jump ±360° (otherwise the camera spins).
- Orbit: ≥8 keyframes per 360° with Catmull-Rom; linear interpolation for time keyframes.
- Validation before apply: ≥2 position and ≥2 time keyframes, non-decreasing timestamps,
  replay times within duration, camera not inside solid blocks (check with `world.surface`
  or a block query), warn if the radius puts the target out of render distance.

---

## 5. Repo layout

```
replay-mcp/
  mod/                  Gradle + Fabric Loom, Java 21
    libs/               local Replay Mod jar (gitignored; fetched by script)
    src/main/java/dev/replaymcp/{bridge,command,adapter,mixin}
    src/gametest/       Fabric client gametests
  server/               TypeScript, @modelcontextprotocol/server v2, zod
    src/{tools,shots,bridge,time}/
    test/               vitest; fake-bridge contract tests
  protocol/             bridge protocol spec + JSON Schemas (source of truth for both sides)
  fixtures/             small .mcpr test replays (recorded by us)
  scripts/              fetch-replaymod, dev-run, package
  docs/
  LICENSE               GPL-3.0
```

---

## 6. Milestones

Each one ends with something demoable.

**M0 — Spike (1–2 days). Kill the biggest risk first.**
Minimal Fabric mod plus Replay Mod in the dev runtime. A client command `/rmcp test` that opens a
fixture replay, seeks to 2:10, adds 2 time + 8 orbit position keyframes via `SPTimeline`,
plays the preview, and starts a 5 s 720p render.
*Exit:* all of it works from code with no GUI clicks. Note every private/GUI coupling hit.

**M1 — Bridge + status.** HTTP bridge, token discovery, `status`, `replays.list`,
`replay.open/close`, state machine. TS server skeleton with `list_replays`, `open_replay` and `get_status`,
registered in Claude Code (`claude mcp add replay -- node server/dist/index.js`).
*Exit:* Claude opens a replay by name.

**M2 — Time, camera, screenshot.** `seek`, `set_camera`, `screenshot` with inline images.
*Exit:* "show me what's happening at 2:10 from above" works.

**M3 — Timelines + shot planner.** `timeline.*` RPCs, the orbit/dolly/follow/static planners,
validation, `apply_shot`, `preview_shot` contact sheet, undo.
*Exit:* the headline prompt produces a correct orbit that Claude verified via the contact sheet.

**M4 — Locations.** Markers, entity tracks, the "my base" heuristic, `find_locations`.
*Exit:* "my base" resolves without the user giving coordinates (or Claude asks a sensible question).

**M5 — Render.** Render jobs, progress/tasks, ffmpeg preflight, GUI-popup suppression,
output naming and overwrite protection.
*Exit:* an end-to-end prompt → mp4 on disk, with progress shown in Claude Code.

**M6 — Hardening + release.** Gametests in CI (xvfb), README with setup (Replay Mod +
ffmpeg + `claude mcp add`), npm package `replay-mcp`, Modrinth release, optional MCPB for
Claude Desktop. A second MC version if wanted.

---

## 7. Testing strategy
- **server:** vitest unit tests for shot math (yaw unwrap, orbit geometry, time parsing) and
  contract tests against a fake bridge built from `protocol/` schemas.
- **mod:** JUnit for pure parts (JSON mapping, state machine); Fabric **client gametests**
  that load a fixture `.mcpr`, run commands over the real bridge, and assert on state and screenshots.
- **manual checklist** per release: the headline prompt, a backward seek, cancelling a render, Minecraft not
  running, a stale discovery file, a second Minecraft instance.

---

## 8. Risks

| Risk | Mitigation |
|---|---|
| Replay Mod internals change | All calls in `adapter/`; pin to a supported version range; check the version at startup; the M0 spike documents each coupling |
| Blocking render / thread misuse | State machine; progress read from the bridge thread; no client tasks while rendering |
| Multi-version maintenance (yarn vs Mojang names on 26.x) | Ship **one** MC version first (26.1.x); add Stonecutter only when a second is needed |
| Bad LLM-authored paths | Server-side planner + validation + contact-sheet preview before render |
| GUI popups / modal states (mod-compat warning, ffmpeg missing, render done) | Pass `checkModCompat=false`; `env.check` preflight; mixin or auto-close screens; report as structured errors |
| Security: a local process controlling the game | 127.0.0.1 only, bearer token, file readable only by the user, no arbitrary file paths (sandboxed to the recording and render folders), no code-exec tool |
| GPL obligations | GPL-3.0 repo; don't redistribute Replay Mod |

---

## 9. Open questions (need the user's answer)
1. ~~Minecraft version~~ → **decided: 26.1.x** (dev against 26.1.2, Replay Mod 26.1-2.6.28).
2. Client: Claude Code only, or Claude Desktop too (MCPB packaging)?
3. Do you place Replay Mod **markers** at places like your base? (That's the easiest way to resolve "my base".)
4. Is GPL-3.0 licensing fine?
5. Is ffmpeg already installed for Replay Mod rendering?
