import type { BridgeClient } from './client.js';
import type { BridgeEvents } from './types.js';

export type BridgeEventHandler = <E extends keyof BridgeEvents>(
  event: E,
  payload: BridgeEvents[E],
) => void;

export interface EventSubscription {
  /** Resolves once the stream is connected (or rejects if it can't connect). */
  ready: Promise<void>;
  close(): void;
}

interface SseMessage {
  event: string;
  data: string;
}

/** Incremental parser for a text/event-stream body. */
export class SseParser {
  private buffer = '';
  private event = '';
  private data: string[] = [];

  /** Feed a chunk; returns the complete messages it finished. */
  push(chunk: string): SseMessage[] {
    this.buffer += chunk;
    const out: SseMessage[] = [];
    let newline: number;
    while ((newline = this.buffer.search(/\r\n|\r|\n/)) >= 0) {
      const line = this.buffer.slice(0, newline);
      const sepLength = this.buffer.startsWith('\r\n', newline) ? 2 : 1;
      this.buffer = this.buffer.slice(newline + sepLength);
      if (line === '') {
        if (this.data.length > 0) {
          out.push({ event: this.event || 'message', data: this.data.join('\n') });
        }
        this.event = '';
        this.data = [];
        continue;
      }
      if (line.startsWith(':')) continue; // comment / ping
      const colon = line.indexOf(':');
      const field = colon < 0 ? line : line.slice(0, colon);
      let value = colon < 0 ? '' : line.slice(colon + 1);
      if (value.startsWith(' ')) value = value.slice(1);
      if (field === 'event') this.event = value;
      else if (field === 'data') this.data.push(value);
    }
    return out;
  }
}

const KNOWN_EVENTS = new Set<string>(['state', 'render.progress']);

/**
 * Subscribe to GET /events. The stream is closed by {@link EventSubscription.close};
 * errors after connecting end the subscription silently (callers keep polling as a fallback).
 */
export function subscribeEvents(
  bridge: BridgeClient,
  handler: BridgeEventHandler,
  fetchImpl: typeof fetch = fetch,
): EventSubscription {
  const controller = new AbortController();

  const ready = (async () => {
    const info = await bridge.getInfo();
    const res = await fetchImpl(`http://127.0.0.1:${info.port}/events`, {
      headers: { authorization: `Bearer ${info.token}`, accept: 'text/event-stream' },
      signal: controller.signal,
    });
    if (!res.ok || !res.body) {
      await res.body?.cancel();
      throw new Error(`event stream failed: HTTP ${res.status}`);
    }
    const body = res.body;
    void (async () => {
      const parser = new SseParser();
      const decoder = new TextDecoder();
      try {
        for await (const chunk of body as AsyncIterable<Uint8Array>) {
          for (const message of parser.push(decoder.decode(chunk, { stream: true }))) {
            if (!KNOWN_EVENTS.has(message.event)) continue;
            let payload: unknown;
            try {
              payload = JSON.parse(message.data);
            } catch {
              continue;
            }
            handler(message.event as keyof BridgeEvents, payload as never);
          }
        }
      } catch {
        // Stream aborted or dropped; subscribers fall back to polling.
      }
    })();
  })();
  // Avoid unhandled rejections when callers ignore `ready`.
  ready.catch(() => undefined);

  return {
    ready,
    close: () => {
      controller.abort();
    },
  };
}
