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
./gradlew integrationTest        # records a fixture replay and runs the in-game bridge self test

# End to end: MCP server ↔ mod ↔ Replay Mod (needs a desktop session and ffmpeg on PATH)
cd mod && ./gradlew runClientGameTest   # once, records mod/build/fixtures/selftest.mcpr
cd mod && ./gradlew runE2eClient        # leave the game running
cd server && npm run test:e2e           # images in server/e2e-output/
```

Run the end-to-end test when you change a tool, the bridge client or the mod, and look at the
images it saves. See [server/README.md](server/README.md#end-to-end-test).

Point Claude Code at your local build:

```bash
claude mcp add replay -- node /absolute/path/to/replay-mcp/server/dist/index.js
```

## Commits & PRs

Small focused PRs, imperative commit subjects ("Add crane shot"), tests for new behaviour.
CI must be green. By contributing you agree your work is licensed under GPL-3.0-or-later.

## Releasing (maintainers)

1. Bump `version` in `mod/gradle.properties` and `server/package.json` (they must match).
2. Move the `[Unreleased]` changelog entries under the new version.
3. Commit, then tag and push: `git tag -a v0.2.0 -m "Replay MCP 0.2.0" && git push origin v0.2.0`.

The `release` workflow checks the versions match the tag, builds and tests both halves,
creates the GitHub release with the mod jar and publishes `replaymod-mcp` to npm through
trusted publishing (no token; configured once on npmjs.com for `release.yml`).
