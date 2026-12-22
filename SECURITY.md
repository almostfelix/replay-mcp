# Security

Replay MCP lets a local process control your Minecraft client. It is designed so that only
processes running as **your user on your machine** can do that:

- The bridge inside Minecraft listens on `127.0.0.1` only.
- Every request needs a random bearer token, regenerated each launch and stored in
  `~/.replay-mcp/bridge.json`.
- The bridge accepts replay **names**, never file paths, and only writes renders into
  Replay Mod's own `replay_videos` folder. There is no command or code-execution tool.

## Reporting a vulnerability

Please use GitHub's [private vulnerability reporting](../../security/advisories/new) rather
than a public issue. You'll get an answer within a week.
