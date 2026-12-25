# Security

Replay MCP lets a local process control your Minecraft client. It is designed so that only
processes running as **your user on your machine** can do that:

- The bridge inside Minecraft listens on `127.0.0.1` only.
- Every request needs a random bearer token, regenerated each launch and stored in
  `~/.replay-mcp/bridge.json`.
- The bridge accepts replay **names**, never file paths, and only writes renders into
  Replay Mod's own `replay_videos` folder. There is no command or code-execution tool.
- Skins are read only from the game's `replay_skins` folder, by name. Which skins a replay uses is saved
  in `config/replaymcp-looks.json`.
- The only request to the internet is the one for a Minecraft account's skin, made when you ask for that
  account (and when a replay that uses it is opened). It goes to Mojang through the game's own code.

## Reporting a vulnerability

Please use GitHub's [private vulnerability reporting](../../security/advisories/new) rather
than a public issue. You'll get an answer within a week.
