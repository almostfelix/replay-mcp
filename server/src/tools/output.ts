import type { McpServer, ServerContext } from '@modelcontextprotocol/server';
import { z } from 'zod';
import { subscribeEvents } from '../bridge/events.js';
import type { RenderPreset, RenderStatus } from '../bridge/types.js';
import { hintForKind } from '../errors.js';
import { formatDuration, formatTime } from '../time/time.js';
import type { AppContext } from './context.js';
import { parseResolution, safe, textResult, time, TimeArg } from './util.js';

const PRESETS = [
  'mp4',
  'mp4-fast',
  'webm',
  'mkv-lossless',
  'png-sequence',
] as const satisfies readonly RenderPreset[];
const POLL_MS = 2_000;

/** "Output: file" or, for png-sequence (a folder per PROTOCOL.md), "Output folder: ...". */
export function describeOutput(outputPath: string): string {
  const base =
    outputPath
      .replace(/[\\/]+$/, '')
      .split(/[\\/]/)
      .at(-1) ?? '';
  const isFolder = /[\\/]$/.test(outputPath) || !base.includes('.');
  return isFolder ? `Output folder (one PNG per frame): ${outputPath}` : `Output: ${outputPath}`;
}

export function describeRender(s: RenderStatus): string {
  const pct = s.totalFrames > 0 ? ((100 * s.framesDone) / s.totalFrames).toFixed(0) : '0';
  const lines = [
    `Render ${s.jobId}: ${s.state} · ${s.framesDone}/${s.totalFrames} frames (${pct}%) · ${formatDuration(s.elapsedMs)} elapsed`,
    describeOutput(s.outputPath),
  ];
  if (s.error || s.errorKind) {
    lines.push(`Error${s.errorKind ? ` (${s.errorKind})` : ''}: ${s.error ?? 'render failed'}`);
    const hint = s.errorKind ? hintForKind(s.errorKind) : undefined;
    if (hint) lines.push(`Hint: ${hint}`);
  }
  if (s.state === 'RUNNING' && s.framesDone > 0 && s.totalFrames > s.framesDone) {
    const remaining = (s.elapsedMs / s.framesDone) * (s.totalFrames - s.framesDone);
    lines.push(`About ${formatDuration(remaining)} remaining.`);
  }
  return lines.join('\n');
}

interface WaitOptions {
  maxWaitMs: number;
  onProgress: (framesDone: number, totalFrames: number) => Promise<void>;
  signal: AbortSignal;
}

/** Wait for a render job to leave RUNNING, using SSE progress events with polling as a fallback. */
export async function waitForRender(
  ctx: AppContext,
  jobId: string,
  opts: WaitOptions,
): Promise<RenderStatus> {
  const deadline = Date.now() + opts.maxWaitMs;
  let lastFrames = -1;
  const report = async (framesDone: number, totalFrames: number): Promise<void> => {
    if (framesDone === lastFrames) return;
    lastFrames = framesDone;
    await opts.onProgress(framesDone, totalFrames);
  };

  let wake: (() => void) | undefined;
  let interrupt: (() => void) | undefined;
  const onAbort = (): void => interrupt?.();
  opts.signal.addEventListener('abort', onAbort, { once: true });
  const subscription = subscribeEvents(ctx.bridge, (event, payload) => {
    if (event !== 'render.progress') return;
    const p = payload as { jobId: string; framesDone: number; totalFrames: number };
    if (p.jobId !== jobId) return;
    void report(p.framesDone, p.totalFrames).catch(() => undefined);
    wake?.();
  });
  try {
    for (;;) {
      const status = await ctx.bridge.call('render.status', { jobId });
      await report(status.framesDone, status.totalFrames);
      if (status.state !== 'RUNNING') return status;
      if (Date.now() >= deadline || opts.signal.aborted) return status;
      await new Promise<void>((resolve) => {
        const timer = setTimeout(resolve, Math.min(POLL_MS, Math.max(0, deadline - Date.now())));
        interrupt = () => {
          clearTimeout(timer);
          resolve();
        };
        // A progress event means things are moving: re-poll soon for the authoritative state.
        wake = () => {
          clearTimeout(timer);
          setTimeout(resolve, 250);
        };
      });
      wake = undefined;
      interrupt = undefined;
    }
  } finally {
    opts.signal.removeEventListener('abort', onAbort);
    subscription.close();
  }
}

function progressSender(mcp: ServerContext): (done: number, total: number) => Promise<void> {
  const token = mcp.mcpReq._meta?.progressToken;
  return async (done, total) => {
    if (token === undefined) return;
    await mcp.mcpReq.notify({
      method: 'notifications/progress',
      params: {
        progressToken: token,
        progress: done,
        total,
        message: `Rendered ${done}/${total} frames`,
      },
    });
  };
}

export function registerOutputTools(server: McpServer, ctx: AppContext): void {
  server.registerTool(
    'render',
    {
      title: 'Render video',
      description:
        "Render the applied timeline to a video file in Minecraft's replay_videos folder. Requires an applied timeline (apply_shot) and an idle replay. " +
        'By default waits until the render finishes, reporting progress, and returns the output path. ' +
        'Rendering blocks the game window; it runs faster than real time only for simple scenes. ' +
        'If waiting ends early (max_wait), the render keeps going: use render_status / cancel_render with the job id.',
      inputSchema: z.object({
        output_name: z
          .string()
          .regex(
            /^[A-Za-z0-9][A-Za-z0-9 _.-]{0,99}$/,
            'Use letters, digits, space, _ . - only (no folders, no extension).',
          )
          .describe('File name without extension, e.g. "base-orbit".'),
        preset: z
          .enum(PRESETS)
          .default('mp4')
          .describe(
            'mp4 (H.264, default), mp4-fast (quicker, larger), webm, mkv-lossless, png-sequence (no ffmpeg needed).',
          ),
        resolution: z
          .string()
          .default('1080p')
          .describe('"720p", "1080p", "1440p", "4k" or "WIDTHxHEIGHT".'),
        fps: z.number().int().min(10).max(240).default(60),
        bitrate_kbps: z
          .number()
          .int()
          .min(500)
          .max(500_000)
          .optional()
          .describe('Video bitrate (default 20000).'),
        overwrite: z
          .boolean()
          .default(false)
          .describe('Replace an existing file with the same name.'),
        wait: z
          .boolean()
          .default(true)
          .describe('Wait for completion (true) or return the job id immediately (false).'),
        max_wait: TimeArg.default('30:00').describe(
          'Stop waiting after this long (the render continues). Default 30 minutes.',
        ),
      }),
      annotations: { openWorldHint: false },
    },
    safe(async (args, mcp: ServerContext) => {
      const { width, height } = parseResolution(args.resolution);
      const started = await ctx.bridge.call('render.start', {
        outputName: args.output_name,
        overwrite: args.overwrite,
        width,
        height,
        fps: args.fps,
        preset: args.preset,
        ...(args.bitrate_kbps === undefined ? {} : { bitrateKbps: args.bitrate_kbps }),
      });
      const head = `Started render ${started.jobId}: ${started.totalFrames} frames at ${width}x${height} ${args.fps} fps (${args.preset}) → ${started.outputPath}`;
      if (!args.wait) {
        return textResult(
          `${head}\nCheck progress with render_status {job_id:"${started.jobId}"}.`,
        );
      }
      const final = await waitForRender(ctx, started.jobId, {
        maxWaitMs: time(args.max_wait, 'max_wait'),
        onProgress: progressSender(mcp),
        signal: mcp.mcpReq.signal,
      });
      if (final.state === 'DONE') {
        return textResult(
          `Render finished in ${formatDuration(final.elapsedMs)}.\n${describeOutput(final.outputPath)}`,
        );
      }
      if (final.state === 'RUNNING') {
        return textResult(
          `${describeRender(final)}\nStill rendering; stopped waiting. Use render_status {job_id:"${final.jobId}"} or cancel_render.`,
        );
      }
      return {
        content: [
          { type: 'text', text: `Render ${final.state.toLowerCase()}.\n${describeRender(final)}` },
        ],
        isError: final.state === 'FAILED',
      };
    }),
  );

  server.registerTool(
    'render_status',
    {
      title: 'Render status',
      description: 'Progress of a render job started with render.',
      inputSchema: z.object({ job_id: z.string() }),
      annotations: { readOnlyHint: true, openWorldHint: false },
    },
    safe(async ({ job_id }) =>
      textResult(describeRender(await ctx.bridge.call('render.status', { jobId: job_id }))),
    ),
  );

  server.registerTool(
    'cancel_render',
    {
      title: 'Cancel render',
      description: 'Cancel a running render job. The partial output file may remain.',
      inputSchema: z.object({ job_id: z.string() }),
      annotations: { destructiveHint: true, openWorldHint: false },
    },
    safe(async ({ job_id }) =>
      textResult(describeRender(await ctx.bridge.call('render.cancel', { jobId: job_id }))),
    ),
  );

  server.registerTool(
    'check_environment',
    {
      title: 'Check environment',
      description:
        'Diagnose the setup: is Minecraft with the Replay MCP mod reachable, versions, ffmpeg availability (needed for video presets), ' +
        'window size/focus, and the recordings/render folders. Run this first when something does not work.',
      inputSchema: z.object({}),
      annotations: { readOnlyHint: true, openWorldHint: false },
    },
    safe(async () => {
      const info = await ctx.bridge.getInfo(true);
      const env = await ctx.bridge.call('env.check');
      const status = await ctx.bridge.call('status');
      const lines = [
        `Bridge: connected on 127.0.0.1:${info.port} (protocol v${info.protocolVersion}, discovery file ${ctx.bridge.bridgeFile})`,
        `Minecraft ${env.minecraftVersion} · Replay Mod ${env.replayModVersion}${info.modVersion ? ` · Replay MCP mod ${info.modVersion}` : ''}`,
        env.ffmpeg.found
          ? `ffmpeg: found${env.ffmpeg.path ? ` at ${env.ffmpeg.path}` : ''}`
          : 'ffmpeg: NOT FOUND. Video presets will fail; install ffmpeg (on PATH) or use preset "png-sequence".',
        `Window: ${env.window.width}x${env.window.height}${env.window.focused ? '' : ' (not focused; keep it un-minimised for screenshots and renders)'}`,
        `Recordings folder: ${env.recordingsDir}`,
        `Render output folder: ${env.rendersDir}`,
        `State: ${status.state}${status.replay ? ` · replay ${status.replay.name} at ${formatTime(status.replayMs ?? 0)}` : ''}`,
      ];
      return textResult(lines.join('\n'));
    }),
  );
}
