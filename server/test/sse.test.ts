import { describe, expect, it } from 'vitest';
import { SseParser } from '../src/bridge/events.js';

describe('SseParser', () => {
  it('parses events split across chunks, ignores comments', () => {
    const p = new SseParser();
    expect(p.push(': ping\n\nevent: render.prog')).toEqual([]);
    expect(p.push('ress\ndata: {"jobId":"r1",')).toEqual([]);
    const out = p.push('"framesDone":5}\n\nevent: state\r\ndata: {}\r\n\r\n');
    expect(out).toEqual([
      { event: 'render.progress', data: '{"jobId":"r1","framesDone":5}' },
      { event: 'state', data: '{}' },
    ]);
  });

  it('joins multi-line data and defaults the event name', () => {
    const p = new SseParser();
    expect(p.push('data: a\ndata: b\n\n')).toEqual([{ event: 'message', data: 'a\nb' }]);
  });
});
