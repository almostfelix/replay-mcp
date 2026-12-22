import type { McpServer } from '@modelcontextprotocol/server';
import { describeError } from './errors.js';
import type { AppContext } from './tools/context.js';

interface JsonResource {
  name: string;
  uri: string;
  title: string;
  description: string;
  read: (ctx: AppContext) => Promise<unknown>;
}

const RESOURCES: JsonResource[] = [
  {
    name: 'replays',
    uri: 'replay://replays',
    title: 'Replays',
    description: 'All Replay Mod recordings with duration, date, server and players.',
    read: (ctx) => ctx.bridge.call('replays.list'),
  },
  {
    name: 'current-status',
    uri: 'replay://current/status',
    title: 'Current status',
    description:
      'State of the replay viewer: open replay, time, camera, timeline size, render progress.',
    read: (ctx) => ctx.bridge.call('status'),
  },
  {
    name: 'current-timeline',
    uri: 'replay://current/timeline',
    title: 'Current timeline',
    description: 'The camera path and time keyframes of the open replay (bridge timeline JSON).',
    read: (ctx) => ctx.bridge.call('timeline.get'),
  },
  {
    name: 'current-markers',
    uri: 'replay://current/markers',
    title: 'Markers',
    description: 'Replay Mod markers in the open replay.',
    read: (ctx) => ctx.bridge.call('world.markers'),
  },
];

/** Register read-only JSON resources. Errors (e.g. Minecraft not running) are returned as JSON, not thrown. */
export function registerResources(server: McpServer, ctx: AppContext): void {
  for (const res of RESOURCES) {
    server.registerResource(
      res.name,
      res.uri,
      { title: res.title, description: res.description, mimeType: 'application/json' },
      async (uri) => {
        let body: unknown;
        try {
          body = await res.read(ctx);
        } catch (error) {
          body = { error: describeError(error) };
        }
        return {
          contents: [
            { uri: uri.href, mimeType: 'application/json', text: JSON.stringify(body, null, 2) },
          ],
        };
      },
    );
  }
}
