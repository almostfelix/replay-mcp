# Replay MCP

**Direct Minecraft [Replay Mod](https://www.replaymod.com/) cinematics by talking to Claude.**

> "Slow orbit around my base from 2:10 to 2:25, then render it in 1080p."

Claude opens the replay, works out where your base is from the recording, plans the camera path,
checks its own framing on a contact sheet of screenshots, writes the keyframes into Replay Mod's
timeline and renders the video. You can watch the path play in the game window at any point.

[![server](https://github.com/almostfelix/replay-mcp/actions/workflows/server.yml/badge.svg)](https://github.com/almostfelix/replay-mcp/actions/workflows/server.yml)
[![mod](https://github.com/almostfelix/replay-mcp/actions/workflows/mod.yml/badge.svg)](https://github.com/almostfelix/replay-mcp/actions/workflows/mod.yml)
[![License: GPL v3](https://img.shields.io/badge/License-GPLv3-blue.svg)](LICENSE)
![Minecraft 26.1](https://img.shields.io/badge/Minecraft-26.1.x-62B47A)

## How it works

```
Claude Code / Desktop
      │  MCP over stdio
      ▼
replaymod-mcp  (server/, TypeScript)      shot planning, validation, contact sheets
      │  JSON-RPC over HTTP, 127.0.0.1 + bearer token
      ▼
Replay MCP mod (mod/, Fabric, Java)       runs inside Minecraft
      │
      ▼
Replay Mod 2.6.x
```

The two halves share a small, documented contract: [`protocol/PROTOCOL.md`](protocol/PROTOCOL.md).
The mod exposes precise primitives (seek, camera, timeline, screenshot, render). All the
"cinematography" lives in the MCP server, so it improves without a game restart.

## Requirements

| | |
|---|---|
| Minecraft | **26.1 – 26.1.2** (Java Edition) with [Fabric Loader](https://fabricmc.net/use/) ≥ 0.20.1 |
| Mods | [Fabric API](https://modrinth.com/mod/fabric-api), [Replay Mod](https://modrinth.com/mod/replaymod) 2.6.28, **Replay MCP** (this repo) |
| Node.js | 22 or newer (for the MCP server) |
| ffmpeg | on `PATH` for video output, the same as Replay Mod itself needs ([guide](https://www.replaymod.com/docs/#installing-ffmpeg)) |

## Install

1. **Mod:** download `replaymcp-<version>.jar` from [Releases](https://github.com/almostfelix/replay-mcp/releases)
   and put it in `.minecraft/mods/` next to Fabric API and Replay Mod.
2. **MCP server:** register it with your client.

   **Claude Code**
   ```sh
   claude mcp add replay -- npx -y replaymod-mcp
   ```

   **Claude Desktop**: add to `claude_desktop_config.json`
   ```json
   { "mcpServers": { "replay": { "command": "npx", "args": ["-y", "replaymod-mcp"] } } }
   ```
3. Start Minecraft. The server finds the game automatically, even if you start the game later or restart it.

## Things to ask

- "List my replays and open the newest one."
- "Where's my base in this replay?"
- "Slow orbit around my base from 2:10 to 2:25."
- "Follow me from 4:00 to 4:30 from behind and a bit above. Half speed."
- "Fly over the village at 40 blocks high, starting at 1:00 for 12 seconds."
- "Show me a preview." / "Lower the camera by 5 blocks and try again."
- "Give Alex the skin `knight`." / "Make Steve look like the account jeb_."
- "Steve winks at 0:14, then looks at Alex and laughs."
- "Render it as `base-orbit` in 1080p at 60 fps."

Shot types: **orbit, dolly, flyover, crane, follow, static, reveal**. You can always drop down to
raw keyframes, free camera and screenshots too. The full tool reference is in
[`server/README.md`](server/README.md).

## Skins

Players can wear another skin than the one they were recorded in. Put skin PNGs into `replay_skins/` in
your game folder, or name a Minecraft account, and tell Claude who should wear what. It works on
recordings you already have, never changes them, and is remembered for each replay.

## Faces

Players can act with their faces: 22 moods such as smile, laugh, smirk, love, crying, furious, scared or
confused, and they can wink, blink, look at the camera or at another player, and talk. Tell Claude who does what and when; between that they blink by themselves. It
works on existing recordings without any resource pack. Go close: a face is only half a block wide.

A skin needs a small face file next to it that says where its eyes and mouth are, for example
`knight.face.json` for `knight.png`. The skill
[make-skin-compatible](.claude/skills/make-skin-compatible/SKILL.md) in this repository lets Claude make one
for any skin that has a face; without it a skin keeps its normal face.

## Staging scenes

Replay Mod can only move the camera. What happens in a recording was decided when it was recorded. To
get a scene with players doing things on cue, record it with
[**Carpet Actors**](https://github.com/almostfelix/carpet-actors): fake players that move like real people
and act out a scene you or Claude wrote. Then edit the replay with the tools above.

## Safety

The bridge listens on `127.0.0.1` only and requires a per-launch random token
(`~/.replay-mcp/bridge.json`). It takes replay **names**, never paths, writes renders only into
`replay_videos/`, reads skins only from
`replay_skins/`, and has no command or code execution. See [SECURITY.md](SECURITY.md).

## Development

```sh
cd server && npm ci && npm test          # MCP server; tests use an in-memory fake bridge
cd mod && ./gradlew build                # mod; Replay Mod is fetched from Modrinth's Maven
cd mod && ./gradlew runClient            # dev client with Replay Mod + Replay MCP
cd mod && ./gradlew integrationTest      # records a replay and drives every bridge method in-game
```

See [CONTRIBUTING.md](CONTRIBUTING.md), the [design plan](docs/PLAN.md) and the
[mod README](mod/README.md).

## Status

Early (0.3). Targets Minecraft 26.1.x and Replay Mod 2.6.28 only. Replay Mod has no public API, so
Replay MCP depends on its internals, and new Replay Mod releases may need an update here.

## License

[GPL-3.0-or-later](LICENSE). Replay MCP is an independent companion to Replay Mod (GPL-3.0) and is
not affiliated with the Replay Mod authors or Mojang.
