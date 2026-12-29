import type { McpServer } from '@modelcontextprotocol/server';
import { z } from 'zod';
import type { Skins, WornSkin } from '../bridge/types.js';
import { UserInputError } from '../errors.js';
import { requireReplay, type AppContext } from './context.js';
import { resolvePlayerName, sameName } from './tracks.js';
import { safe, textResult } from './util.js';

function describeWorn(w: WornSkin): string {
  const what = w.skin === undefined ? `the skin of account ${w.account}` : `"${w.skin}"`;
  return `${w.player} wears ${what}${w.model === 'auto' ? '' : ` (${w.model} arms)`}`;
}

export function describeSkins(info: Skins): string {
  const lines = [
    `Skins folder: ${info.folder}`,
    info.skins.length === 0
      ? 'No skins there yet. Put skin PNGs into the folder; no restart needed.'
      : 'Available:',
    ...info.skins.map((s) =>
      s.problem === undefined
        ? `- ${s.name} (${s.size}x${s.size}, ${s.model} arms${s.face ? ', can make expressions' : ''})${s.faceProblem === undefined ? '' : `: no expressions, ${s.faceProblem}`}`
        : `- ${s.name}: can't be used, ${s.problem}`,
    ),
    info.worn.length === 0 ? 'Everyone wears the recorded skin.' : 'Changed in this replay:',
    ...info.worn.map((w) => `- ${describeWorn(w)}`),
    `Players here now: ${info.players.join(', ') || 'none'}`,
  ];
  return lines.join('\n');
}

export function registerSkinTools(server: McpServer, ctx: AppContext): void {
  server.registerTool(
    'list_skins',
    {
      title: 'List skins',
      description:
        'List the skin files that players can wear, the folder to put more into, and which players of the open replay wear another skin.',
      inputSchema: z.object({}),
      annotations: { readOnlyHint: true, openWorldHint: false },
    },
    safe(async () => {
      await requireReplay(ctx);
      return textResult(describeSkins(await ctx.bridge.call('skins.list')));
    }),
  );

  server.registerTool(
    'set_skin',
    {
      title: 'Change a skin',
      description:
        'Give a player another skin in the open replay, for previews, screenshots and renders. Use `skin` for a file from list_skins, ' +
        '`account` for the skin of a Minecraft account, or `reset` for the recorded one. ' +
        'Works on recordings that already exist, does not change them, and is remembered per replay.',
      inputSchema: z.object({
        player: z.string().min(1).describe('Player name, or "me" for the recording player.'),
        skin: z.string().optional().describe('Name of a skin from list_skins (without .png).'),
        account: z
          .string()
          .regex(/^\w{1,16}$/)
          .optional()
          .describe('Minecraft account whose current skin to use (looked up at Mojang).'),
        reset: z.boolean().default(false).describe('Give the recorded skin back.'),
        model: z
          .enum(['auto', 'slim', 'wide'])
          .default('auto')
          .describe('Arm width: slim (3 pixels, like Alex) or wide (4, like Steve).'),
      }),
      annotations: { idempotentHint: true, openWorldHint: true },
    },
    safe(async ({ player, skin, account, reset, model }) => {
      if ([skin !== undefined, account !== undefined, reset].filter(Boolean).length !== 1)
        throw new UserInputError('Give exactly one of `skin`, `account` and `reset`.');
      const status = await requireReplay(ctx);
      const name = await resolvePlayerName(ctx, status, player);
      if (reset) {
        await ctx.bridge.call('skins.reset', { player: name });
        return textResult(`${name} wears the recorded skin again.`);
      }
      const info = await ctx.bridge.call('skins.set', {
        player: name,
        ...(skin === undefined ? {} : { skin }),
        ...(account === undefined ? {} : { account }),
        model,
      });
      const worn = info.worn.find((w) => sameName(w.player, name));
      const absent = info.players.some((p) => sameName(p, name))
        ? ''
        : `\nNote: nobody called ${name} is there at the current replay time (players now: ${info.players.join(', ') || 'none'}). Check the name if that is unexpected.`;
      return textResult(`${worn ? describeWorn(worn) : name}.${absent}`);
    }),
  );
}
