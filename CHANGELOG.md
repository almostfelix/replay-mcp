# Changelog

All notable changes to this project are documented here. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/) and the project uses
[Semantic Versioning](https://semver.org/).

## [Unreleased]

## [0.4.2] - 2026-12-29

### Changed
- Players close their eyes when they laugh.

## [0.4.1] - 2026-12-29

The mod and the server work as in 0.4.0.

### Changed
- The `make-skin-compatible` skill gives a face a nose only if the original skin has one. To remove a nose from a face
  file you already have, delete its `nose` line and dress the player again with `set_skin`.

## [0.4.0] - 2026-12-29

Update both halves together.

### Changed
- **Expressions need a face file.** The mod no longer guesses where the eyes are: a skin can make expressions when
  `<skin>.face.json` lies next to it in `replay_skins/`. Other skins keep their normal face, also in replays with
  saved expressions.
- All faces are redrawn in the style of Minecraft: Story Mode: large eyes with lids, raised eyebrows and nose, and
  mouths that are real holes in the head with teeth and a tongue inside. Everything moves smoothly instead of in steps.
- Fewer moods, each easy to tell apart: neutral, laugh, sad, angry, surprised, smirk, scared and sleepy. Saved replays
  that use one of the 15 removed moods show the closest of these.
- Moods have their own timing: shock snaps in, sadness and sleepiness creep in, eyebrows move before the mouth, and one
  mood turns straight into the next.

### Added
- The skill `make-skin-compatible`, with which Claude writes and checks the face file of a skin.
- `list_skins` says which skins can make expressions.
- 3D glasses that slip with the expression, and hollow eyes for masks.

### Fixed
- Mannequins that stand in for a player wear the player's changed skin and expression.

## [0.3.0] - 2026-12-28

Update both halves together: the mod in `mods/` and the MCP server.

### Added
- 16 more expressions: grin, happy, smirk, evil, love, shy, kiss, silly, crying, furious, disgusted, scared,
  scream, hurt, confused and bored.

### Changed
- Mouths are curved, with lips, teeth and a tongue, instead of being made of bars.

## [0.2.0] - 2026-12-25

Update both halves together: the mod in `mods/` and the MCP server.

### Added
- Faces: players can smile, laugh, look sad, angry, surprised or sleepy, wink, blink, look at the camera or at
  each other, and talk, at any time of the replay (`set_expressions`, `list_expressions`,
  `clear_expressions`). The mod repaints the skin; no resource pack or other mod is needed.
- Players can wear another skin in a replay: put PNGs into `replay_skins/` or name a Minecraft account
  (`list_skins`, `set_skin`). It works on existing recordings, leaves them unchanged and is remembered per
  replay.
- Staged-scene e2e test (`npm run test:e2e:staged`). It films a scene acted out by
  [Carpet Actors](https://github.com/almostfelix/carpet-actors), fake players that move like real people.
  They were developed here and now have their own repository.

### Fixed
- The camera is where the tools say it is. Every shot was taken 1.62 blocks (a player's eye height) too
  high. Shots planned with explicit heights now come out that much lower than before.
- Screenshots and previews no longer show the pause menu when the Minecraft window is in the
  background.

### Changed
- npm releases use trusted publishing (no token) with provenance.

## [0.1.0] - 2026-12-22

First release. Minecraft 26.1–26.1.2, Replay Mod 2.6.28, Fabric Loader ≥ 0.20.1.

### Added
- Fabric mod (Minecraft 26.1.x, Replay Mod 2.6.28) embedding a token-protected localhost bridge.
- MCP server with replay inspection, shot planning (orbit, dolly, flyover, crane, follow, static, reveal),
  contact-sheet previews, timeline editing and video rendering with progress.
- Bridge protocol v1 (`protocol/PROTOCOL.md`).
- `find_locations` lists custom-named entities (name tags, labelled armor stands).
- End-to-end test of the MCP server against a real Minecraft (`npm run test:e2e`,
  `./gradlew runE2eClient`).

### Fixed
- "me" works for singleplayer recordings: the recording player is the only player in the replay;
  with several players the tools list them so Claude can ask.
- Screenshots right after a backward seek no longer show chunks that are still fading in.
- Follow shots no longer swing round when the entity starts moving; camera turn rate is capped
  (`max_turn_rate`, default 45°/s).
- Opening a replay right after game start no longer crashes ("Block models not yet initialized").

[Unreleased]: https://github.com/almostfelix/replay-mcp/compare/v0.4.2...HEAD
[0.4.2]: https://github.com/almostfelix/replay-mcp/compare/v0.4.1...v0.4.2
[0.4.1]: https://github.com/almostfelix/replay-mcp/compare/v0.4.0...v0.4.1
[0.4.0]: https://github.com/almostfelix/replay-mcp/compare/v0.3.0...v0.4.0
[0.3.0]: https://github.com/almostfelix/replay-mcp/compare/v0.2.0...v0.3.0
[0.2.0]: https://github.com/almostfelix/replay-mcp/compare/v0.1.0...v0.2.0
[0.1.0]: https://github.com/almostfelix/replay-mcp/releases/tag/v0.1.0
