import type { McpServer } from '@modelcontextprotocol/server';
import { z } from 'zod';

export function cinematicShotPrompt(description: string): string {
  return `You are directing a Minecraft Replay Mod cinematic with the replay-mcp tools.

Requested shot: ${description}

Work through these steps:
1. Make sure a replay is open (get_status; otherwise list_replays → open_replay). If several replays could match, ask which one.
2. Resolve every place or subject in the request to coordinates:
   - "my base", "home", named places → find_locations (markers first, then dwell spots of the recording player; the top dwell spot is usually the base).
   - a player or "me" → get_player_path over the shot's time range.
   - If still unsure, take a screenshot (screenshot with time/pose, or look_at) of the candidates, or ask the user.
3. Translate the wording into plan_shot parameters:
   - times like "from 2:10 to 2:25" → from/to; "slow"/"fast" → pace (orbits) or a longer/shorter video_duration; "slow motion" → speed < 1.
   - Pick sensible framing: orbit radius ≈ 1–2× the subject's size, height ~0.3–0.5× radius, aim slightly above the ground (look_at_height).
4. plan_shot, then read its warnings (camera inside blocks, too fast, too far) and fix them by re-planning.
5. preview_shot {plan_id} and look at the contact sheet critically: is the subject in frame in every panel? Any walls, darkness, or unloaded chunks? Adjust and re-plan until it looks right.
6. apply_shot {plan_id}. Offer play_preview so the user can watch it in-game.
7. Only render when the user wants a video (render; mention resolution/fps defaults: 1080p, 60 fps, mp4). Report the output path.

Keep the user informed briefly at each step and show the final contact sheet before rendering.`;
}

export function registerPrompts(server: McpServer): void {
  server.registerPrompt(
    'cinematic_shot',
    {
      title: 'Cinematic shot',
      description:
        'Guided workflow: resolve the target, plan a shot, preview it, adjust, apply and render.',
      argsSchema: z.object({
        description: z
          .string()
          .describe('The shot in plain words, e.g. "slow orbit around my base from 2:10 to 2:25".'),
      }),
    },
    ({ description }) => ({
      messages: [
        { role: 'user', content: { type: 'text', text: cinematicShotPrompt(description) } },
      ],
    }),
  );
}
