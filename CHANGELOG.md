# Changelog

All notable changes to this project are documented here. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/) and the project uses
[Semantic Versioning](https://semver.org/).

## [Unreleased]

### Added
- Fabric mod (Minecraft 26.1.x, Replay Mod 2.6.28) embedding a token-protected localhost bridge.
- MCP server with replay inspection, shot planning (orbit, dolly, crane, follow, static, reveal),
  contact-sheet previews, timeline editing and video rendering with progress.
- Bridge protocol v1 (`protocol/PROTOCOL.md`).
- `find_locations` lists custom-named entities (name tags, labelled armor stands).
- End-to-end test of the MCP server against a real Minecraft (`npm run test:e2e`,
  `./gradlew runE2eClient`).

### Fixed
- "me" works for singleplayer recordings: the recording player is the only player in the replay;
  with several players the tools list them so Claude can ask.
- Screenshots right after a backward seek no longer show chunks that are still fading in.
