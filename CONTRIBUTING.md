# Contributing

Thanks for helping! The repo has two halves that talk over a small, documented protocol:

| Path | What | Stack |
|---|---|---|
| `mod/` | Fabric client mod, embeds the bridge inside Minecraft and is the only code touching Replay Mod | Java, Fabric Loom, Gradle |
| `server/` | MCP server Claude talks to; shot planning, validation, contact sheets | TypeScript, Node ≥ 22 |
| `protocol/PROTOCOL.md` | The bridge contract between the two | — |

## Ground rules

- **Protocol first.** Any change to bridge methods goes into `protocol/PROTOCOL.md` in the same
  PR as both implementations.
- **Keep the mod dumb.** Geometry, defaults and LLM-facing wording belong in `server/`, so they can
  change without restarting Minecraft. The mod exposes small, precise primitives.
- **Only `mod/.../adapter/` imports `com.replaymod.*`.** Replay Mod has no public API; keeping every
  call in one package is what makes upgrades survivable.
- Tool descriptions are part of the product: write them for a model that has never seen the code.

## Development

```bash
# MCP server
cd server && npm ci && npm test && npm run lint && npm run build

# Mod (downloads Replay Mod from Modrinth's maven at build time)
cd mod && ./gradlew build        # jar in mod/build/libs/
./gradlew runClient              # dev client with Replay Mod + Replay MCP
```

Point Claude Code at your local build:

```bash
claude mcp add replay -- node /absolute/path/to/replay-mcp/server/dist/index.js
```

## Commits & PRs

Small focused PRs, imperative commit subjects ("Add crane shot"), tests for new behaviour.
CI must be green. By contributing you agree your work is licensed under GPL-3.0-or-later.
