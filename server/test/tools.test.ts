import jpeg from 'jpeg-js';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import { BASE } from './fake-bridge.js';
import { firstText, startHarness, type Harness } from './harness.js';

let h: Harness;
beforeEach(async () => {
  h = await startHarness();
});
afterEach(async () => {
  await h.close();
});

function imageOf(result: Awaited<ReturnType<Harness['call']>>): { data: string; mimeType: string } {
  const block = result.content.find((c) => c.type === 'image');
  if (block?.type !== 'image') throw new Error('no image in result');
  return block;
}

function planId(text: string): string {
  const id = /Plan (p\d+)/.exec(text)?.[1];
  if (!id) throw new Error(`no plan id in: ${text}`);
  return id;
}

describe('discovery surface', () => {
  it('lists every tool with a description and an object input schema', async () => {
    const { tools } = await h.client.listTools();
    const names = tools.map((t) => t.name).sort();
    expect(names).toEqual(
      [
        'apply_shot',
        'cancel_render',
        'check_environment',
        'clear_expressions',
        'clear_timeline',
        'close_replay',
        'find_locations',
        'get_player_path',
        'get_status',
        'get_timeline',
        'list_expressions',
        'list_replays',
        'list_skins',
        'look_at',
        'open_replay',
        'plan_shot',
        'play_preview',
        'preview_shot',
        'render',
        'render_status',
        'screenshot',
        'seek',
        'set_skin',
        'set_camera',
        'set_expressions',
        'set_speed',
        'set_timeline',
        'stop_preview',
        'undo_timeline',
      ].sort(),
    );
    for (const tool of tools) {
      expect(tool.description?.length ?? 0).toBeGreaterThan(20);
      expect(tool.inputSchema.type).toBe('object');
    }
  });

  it('exposes resources and the cinematic_shot prompt', async () => {
    const { resources } = await h.client.listResources();
    expect(resources.map((r) => r.uri).sort()).toEqual([
      'replay://current/markers',
      'replay://current/status',
      'replay://current/timeline',
      'replay://replays',
    ]);
    const replays = await h.client.readResource({ uri: 'replay://replays' });
    const first = replays.contents[0];
    expect(first && 'text' in first ? first.text : '').toContain('2026_12_01_base');
    const markers = await h.client.readResource({ uri: 'replay://current/markers' });
    const m = markers.contents[0];
    expect(m && 'text' in m ? m.text : '').toContain('No replay is open');

    const prompt = await h.client.getPrompt({
      name: 'cinematic_shot',
      arguments: { description: 'slow orbit' },
    });
    const msg = prompt.messages[0]?.content;
    expect(msg?.type === 'text' ? msg.text : '').toContain('preview_shot');
  });
});

describe('inspect tools', () => {
  it('lists, opens and closes replays', async () => {
    expect(await h.text('list_replays')).toMatch(/2026_12_01_base — 10:12\.000/);
    const opened = await h.text('open_replay', { name: '2026_12_01_base' });
    expect(opened).toMatch(/State: IDLE/);
    expect(await h.text('get_status')).toMatch(/Replay: 2026_12_01_base/);
    expect(await h.text('close_replay')).toMatch(/No replay open/);
  });

  it('reports unknown replays as tool errors', async () => {
    const r = await h.call('open_replay', { name: 'nope' });
    expect(r.isError).toBe(true);
    expect(firstText(r)).toMatch(/No replay named/);
  });

  it('find_locations ranks the base first and lists markers and players', async () => {
    h.bridge.open();
    const text = await h.text('find_locations', {});
    expect(text).toMatch(/- Base at 2:00\.000/);
    const firstCandidate = /1\. \(([-\d.]+), ([-\d.]+), ([-\d.]+)\)/.exec(text);
    expect(firstCandidate).not.toBeNull();
    expect(Math.abs(Number(firstCandidate?.[1]) - BASE.x)).toBeLessThan(8);
    expect(Math.abs(Number(firstCandidate?.[3]) - BASE.z)).toBeLessThan(8);
    expect(text).toMatch(/Alex \(id 34\)/);
    expect(text).toMatch(/Start of recording: \(0, 64, 0\)/);
    expect(text).toMatch(/- "Storage" \(armor_stand, id 98\) at \(104, 64, 198\)/);
    expect(text).not.toMatch(/"cow"|cow, id/);

    const filtered = await h.text('find_locations', { query: 'mine', include_track: false });
    expect(filtered).toMatch(/Mine entrance/);
    expect(filtered).not.toMatch(/- Base at/);
  });

  it('get_player_path resolves "me" and player names', async () => {
    h.bridge.open();
    const me = await h.text('get_player_path', { player: 'me', from: '0:00', to: '1:00' });
    expect(me).toMatch(/the recording player \(id 12\)/);
    const alex = await h.text('get_player_path', {
      player: 'alex',
      from: '0:10',
      to: '0:20',
      step: '1s',
    });
    expect(alex).toMatch(/Alex \(id 34\): 11 positions/);
    const missing = await h.call('get_player_path', { player: 'Notch' });
    expect(missing.isError).toBe(true);
    expect(firstText(missing)).toMatch(/Players present now: Steve, Alex/);
  });

  it('infers the recording player of a singleplayer recording', async () => {
    h.bridge.recordingPlayerEntityId = null;
    h.bridge.otherPlayerPresent = false;
    h.bridge.open();
    const status = await h.text('get_status');
    expect(status).not.toMatch(/Recording player entity id/);
    const text = await h.text('find_locations', {});
    expect(text).toMatch(/Recording player: Steve \(the only player in the replay\), entity id 12/);
    const firstCandidate = /1\. \(([-\d.]+), ([-\d.]+), ([-\d.]+)\)/.exec(text);
    expect(Math.abs(Number(firstCandidate?.[1]) - BASE.x)).toBeLessThan(8);
    expect(text).toMatch(/Other players at 0:00\.000: none/);
    const me = await h.text('get_player_path', { player: 'me', from: '0:00', to: '1:00' });
    expect(me).toMatch(/Steve \(the only player in the replay\) \(id 12\)/);
  });

  it('asks which player is "me" when a singleplayer replay has several players', async () => {
    h.bridge.recordingPlayerEntityId = null;
    h.bridge.open();
    const text = await h.text('find_locations', {});
    expect(text).toMatch(/Recording player: unknown/);
    expect(text).toMatch(/Steve \(id 12\), Alex \(id 34\)/);
    expect(text).toMatch(/Ask the user/);
    expect(text).not.toMatch(/spent the most time/);
    const me = await h.call('get_player_path', { player: 'me' });
    expect(me.isError).toBe(true);
    expect(firstText(me)).toMatch(/2 players are in it: Steve \(id 12\), Alex \(id 34\)/);
    expect(firstText(me)).toMatch(/Hint: Ask the user which player they are/);
    const follow = await h.call('plan_shot', { type: 'follow', entity: 'me', from: 0, to: 5 });
    expect(follow.isError).toBe(true);
    expect(firstText(follow)).toMatch(/Ask the user/);
  });

  it('samples other times when no player is present at the current time', async () => {
    h.bridge.recordingPlayerEntityId = null;
    h.bridge.otherPlayerPresent = false;
    h.bridge.open();
    h.bridge.replayMs = 100_000;
    // Simulate the recorder being absent at 1:40 only.
    const original = h.bridge['entities'].bind(h.bridge);
    h.bridge['entities'] = (p: Record<string, unknown>) =>
      h.bridge.replayMs === 100_000 ? [] : original(p);
    const me = await h.text('get_player_path', { player: 'me', from: '0:00', to: '0:10' });
    expect(me).toMatch(/Steve \(the only player in the replay\) \(id 12\)/);
    const seeks = h.bridge.calls
      .filter((c) => c.method === 'time.seek')
      .map((c) => c.params.replayMs);
    expect(seeks.at(-1)).toBe(100_000);
    expect(h.bridge.replayMs).toBe(100_000);
  });

  it('needs an open replay for find_locations', async () => {
    const r = await h.call('find_locations', {});
    expect(r.isError).toBe(true);
    expect(firstText(r)).toMatch(/open_replay/);
  });
});

describe('shot workflow', () => {
  it('plan → preview (contact sheet) → apply → preview applied → play → render', async () => {
    h.bridge.open();
    const plan = await h.text('plan_shot', {
      type: 'orbit',
      target: BASE,
      from: '2:10',
      to: '2:25',
      pace: 'slow',
      radius: 20,
      height: 10,
    });
    expect(plan).toMatch(/Orbit ccw 150°/);
    expect(plan).toMatch(/15s video, replay 2:10\.000–2:25\.000, real time/);
    expect(plan).toMatch(/No warnings/);
    const id = planId(plan);
    // Not applied yet.
    expect(h.bridge.timeline.positionKeyframes).toHaveLength(0);

    const preview = await h.call('preview_shot', { plan_id: id, samples: 4, width: 320 });
    expect(preview.isError).toBeFalsy();
    const img = imageOf(preview);
    expect(img.mimeType).toBe('image/jpeg');
    const sheet = jpeg.decode(Buffer.from(img.data, 'base64'), { useTArray: true });
    expect(sheet.width).toBe(2 * 320 + 3 * 6);
    expect(firstText(preview)).toMatch(/#4 video 0:14\.999 · replay 2:24\.999/);
    const shots = h.bridge.calls.filter((c) => c.method === 'screenshot');
    expect(shots).toHaveLength(4);
    expect(shots[0]?.params).toMatchObject({ width: 320, height: 180, at: { replayMs: 130_000 } });

    expect(await h.text('apply_shot', { plan_id: id })).toMatch(/Applied plan p1 \(replace\)/);
    expect(h.bridge.timeline.timeKeyframes).toEqual([
      { videoMs: 0, replayMs: 130_000 },
      { videoMs: 15_000, replayMs: 145_000 },
    ]);
    const applied = await h.call('preview_shot', { samples: 3 });
    expect(applied.isError).toBeFalsy();
    expect(h.bridge.calls.filter((c) => c.method === 'screenshot').at(-1)?.params).toMatchObject({
      at: { videoMs: 14_999 },
    });

    expect(await h.text('play_preview')).toMatch(/playing/);
    expect(h.bridge.state).toBe('PREVIEWING');
    expect(await h.text('stop_preview')).toMatch(/stopped/);

    const progress: number[] = [];
    const render = await h.client.callTool(
      { name: 'render', arguments: { output_name: 'base-orbit', resolution: '720p', fps: 30 } },
      { onprogress: (p) => progress.push(p.progress) },
    );
    expect(firstText(render)).toMatch(/Render finished/);
    expect(firstText(render)).toMatch(/base-orbit\.mp4/);
    expect(progress.length).toBeGreaterThan(0);
    expect(progress.at(-1)).toBe(450);
    expect(h.bridge.calls.find((c) => c.method === 'render.start')?.params).toMatchObject({
      outputName: 'base-orbit',
      width: 1280,
      height: 720,
      fps: 30,
      preset: 'mp4',
      overwrite: false,
    });

    // A second render with the same name needs overwrite.
    const again = await h.call('render', { output_name: 'base-orbit' });
    expect(again.isError).toBe(true);
    expect(firstText(again)).toMatch(/already exists/);
  });

  it('warns when the camera path goes underground', async () => {
    h.bridge.open();
    const plan = await h.text('plan_shot', {
      type: 'orbit',
      target: { x: 0, y: 64, z: 0 },
      from: 10,
      to: 20,
      height: -10,
    });
    expect(plan).toMatch(/inside solid blocks/);
  });

  it('plans offline (no Minecraft) with a warning', async () => {
    await h.bridge.crash();
    const plan = await h.text('plan_shot', {
      type: 'reveal',
      target: BASE,
      from: '1:00',
      to: '1:10',
    });
    expect(plan).toMatch(/Reveal: pull back/);
    expect(plan).toMatch(/Minecraft is not connected/);
  });

  it('validates shot parameters with helpful errors', async () => {
    h.bridge.open();
    const missing = await h.call('plan_shot', { type: 'orbit', from: '2:10', to: '2:25' });
    expect(firstText(missing)).toMatch(/needs `target`/);
    const badTime = await h.call('plan_shot', { type: 'orbit', target: BASE, from: '2:xx' });
    expect(firstText(badTime)).toMatch(/Can't read time "2:xx"/);
    const tooLong = await h.call('plan_shot', {
      type: 'orbit',
      target: BASE,
      from: '9:00',
      to: '20:00',
    });
    expect(firstText(tooLong)).toMatch(/only 10:12\.000 long/);
    const unknown = await h.call('apply_shot', { plan_id: 'p99' });
    expect(firstText(unknown)).toMatch(/Unknown plan id/);
  });

  it('plans a follow shot from the entity track', async () => {
    h.bridge.open();
    const plan = await h.text('plan_shot', {
      type: 'follow',
      entity: 'me',
      from: '0:05',
      to: '0:50',
    });
    expect(plan).toMatch(/Follow the recording player/);
    const track = h.bridge.calls.find((c) => c.method === 'world.track');
    expect(track?.params).toMatchObject({ entityId: 12, fromMs: 5000, toMs: 50_000 });
  });

  it('appends shots and undoes changes', async () => {
    h.bridge.open();
    const a = planId(
      await h.text('plan_shot', {
        type: 'static',
        position: { x: 0, y: 80, z: 0 },
        look_at: BASE,
        from: 10,
        to: 15,
      }),
    );
    const b = planId(await h.text('plan_shot', { type: 'orbit', target: BASE, from: 20, to: 30 }));
    await h.text('apply_shot', { plan_id: a });
    expect(await h.text('apply_shot', { plan_id: b, mode: 'append', transition: '2s' })).toMatch(
      /0:17\.000 of video/,
    );
    expect(h.bridge.timeline.timeKeyframes.map((k) => k.videoMs)).toEqual([0, 5000, 7000, 17_000]);
    expect(await h.text('undo_timeline')).toMatch(/0:05\.000 of video/);
    expect(await h.text('clear_timeline')).toMatch(/cleared/);
    expect(await h.text('get_timeline')).toBe('Timeline is empty.');
  });
});

describe('low-level tools', () => {
  beforeEach(() => {
    h.bridge.open();
  });

  it('seeks, sets speed and moves the camera', async () => {
    expect(await h.text('seek', { time: '2:10' })).toBe(
      'Replay is at 2:10.000. Playback is paused (use set_speed to play).',
    );
    expect(h.bridge.replayMs).toBe(130_000);
    h.bridge.pauseOnSeek = false;
    await h.text('set_speed', { speed: 2 });
    expect(await h.text('seek', { time: '2:00' })).toBe(
      'Replay is at 2:00.000. Playback is running at speed 2.',
    );
    expect(await h.text('set_speed', { speed: 0 })).toBe('Playback paused.');
    expect(await h.text('set_camera', { x: 1, y: 2, z: 3, yaw: 45 })).toMatch(
      /\(1, 2, 3\) yaw 45 pitch 0/,
    );
    await h.text('look_at', { target: { x: 1, y: 2, z: 13 } });
    expect(h.bridge.camera.yaw).toBeCloseTo(0);
  });

  it('look_at unwraps yaw relative to the current camera', async () => {
    h.bridge.camera = { x: 0, y: 64, z: 0, yaw: 530, pitch: 0, roll: 0 };
    await h.text('look_at', { target: { x: 0, y: 64, z: -10 } }); // north = ±180
    expect(h.bridge.camera.yaw).toBeCloseTo(540);
  });

  it('takes screenshots as image content', async () => {
    const r = await h.call('screenshot', {
      time: '1:00',
      pose: { x: 0, y: 90, z: 0 },
      width: 320,
      height: 180,
    });
    expect(imageOf(r).mimeType).toBe('image/jpeg');
    expect(firstText(r)).toMatch(/Replay 1:00\.000 · camera \(0, 90, 0\)/);
    expect(h.bridge.calls.at(-1)?.params).toMatchObject({
      at: { replayMs: 60_000, pose: { x: 0, y: 90, z: 0 } },
    });
  });

  it('sets a raw timeline with yaw unwrapping and local validation', async () => {
    const ok = await h.text('set_timeline', {
      position_keyframes: [
        { video: 0, x: 0, y: 70, z: 0, yaw: 170, pitch: 0 },
        { video: '5s', x: 10, y: 70, z: 0, yaw: -170, pitch: 0 },
      ],
      time_keyframes: [
        { video: 0, replay: '1:00' },
        { video: '5s', replay: '1:05' },
      ],
    });
    expect(ok).toMatch(/Timeline set \(0:05\.000/);
    expect(h.bridge.timeline.positionKeyframes[1]?.yaw).toBe(190);

    const bad = await h.call('set_timeline', {
      position_keyframes: [
        { video: 5, x: 0, y: 70, z: 0, yaw: 0, pitch: 0 },
        { video: 1, x: 0, y: 70, z: 0, yaw: 0, pitch: 0 },
      ],
      time_keyframes: [
        { video: 0, replay: 0 },
        { video: 1, replay: 99_999 },
      ],
    });
    expect(bad.isError).toBe(true);
    expect(firstText(bad)).toMatch(/greater than the previous/);
    expect(firstText(bad)).toMatch(/past the end/);
  });

  it('reports BUSY with state and hint', async () => {
    h.bridge.state = 'RENDERING';
    const r = await h.call('seek', { time: 5 });
    expect(r.isError).toBe(true);
    expect(firstText(r)).toMatch(/State: RENDERING/);
    expect(firstText(r)).toMatch(/Hint:/);
  });
});

describe('output tools', () => {
  it('render without waiting, then status and cancel', async () => {
    h.bridge.open();
    const id = planId(await h.text('plan_shot', { type: 'orbit', target: BASE, from: 0, to: 60 }));
    await h.text('apply_shot', { plan_id: id });
    const started = await h.text('render', {
      output_name: 'long',
      wait: false,
      preset: 'png-sequence',
    });
    expect(started).toMatch(/Started render r1: 3600 frames/);
    expect(await h.text('render_status', { job_id: 'r1' })).toMatch(/Render r1: (RUNNING|DONE)/);
    expect(await h.text('cancel_render', { job_id: 'r1' })).toMatch(/Render r1: (CANCELLED|DONE)/);
    expect(await h.text('render_status', { job_id: 'r1' })).toMatch(
      /Output folder \(one PNG per frame\): \/game\/replay_videos\/long\//,
    );
  });

  it('reports a failed render with its error kind', async () => {
    h.bridge.open();
    const id = planId(await h.text('plan_shot', { type: 'orbit', target: BASE, from: 0, to: 5 }));
    await h.text('apply_shot', { plan_id: id });
    h.bridge.renderFailure = { kind: 'REPLAY_MOD_ERROR', message: 'encoder crashed' };
    const r = await h.call('render', { output_name: 'broken' });
    expect(r.isError).toBe(true);
    const text = firstText(r);
    expect(text).toMatch(/Render failed/);
    expect(text).toMatch(/Error \(REPLAY_MOD_ERROR\): encoder crashed/);
    expect(text).toMatch(/Hint: Replay Mod reported an error/);
    expect(text).toMatch(/Output: \/game\/replay_videos\/broken\.mp4/);
  });

  it('rejects path-like output names and bad resolutions', async () => {
    h.bridge.open();
    expect((await h.call('render', { output_name: '../evil' })).isError).toBe(true);
    const res = await h.call('render', { output_name: 'ok', resolution: '1081x7' });
    expect(firstText(res)).toMatch(/Unknown resolution|even/);
  });

  it('explains missing ffmpeg', async () => {
    h.bridge.open();
    h.bridge.ffmpeg = false;
    const id = planId(await h.text('plan_shot', { type: 'orbit', target: BASE, from: 0, to: 5 }));
    await h.text('apply_shot', { plan_id: id });
    const r = await h.call('render', { output_name: 'x' });
    expect(firstText(r)).toMatch(/ffmpeg/);
    expect(firstText(r)).toMatch(/png-sequence/);
    expect(await h.text('check_environment')).toMatch(/ffmpeg: NOT FOUND/);
  });

  it('check_environment summarises the setup', async () => {
    const text = await h.text('check_environment');
    expect(text).toMatch(/Bridge: connected/);
    expect(text).toMatch(/Minecraft 26\.1\.2 · Replay Mod 2\.6\.28 · Replay MCP mod 0\.1\.0-fake/);
  });
});

describe('skins', () => {
  it('lists the folder, the usable skins and what is wrong with the others', async () => {
    h.bridge.open();
    const text = await h.text('list_skins');
    expect(text).toMatch(/replay_skins/);
    expect(text).toMatch(/- knight \(64x64, wide arms\)/);
    expect(text).toMatch(/- holiday: can't be used, .*640x480/);
    expect(text).toMatch(/Everyone wears the recorded skin/);
  });

  it('dresses players by name and gives the recorded skin back', async () => {
    h.bridge.open();
    expect(await h.text('set_skin', { player: 'steve', skin: 'knight' })).toBe(
      'Steve wears "knight".',
    );
    expect(await h.text('set_skin', { player: 'Alex', account: 'jeb_', model: 'slim' })).toBe(
      'Alex wears the skin of account jeb_ (slim arms).',
    );
    expect(await h.text('list_skins')).toMatch(/Changed in this replay:\n- Steve .*\n- Alex /);
    expect(await h.text('set_skin', { player: 'steve', reset: true })).toMatch(/recorded skin/);
    expect(h.bridge.worn.map((w) => w.player)).toEqual(['Alex']);
  });

  it('knows "me" and warns about players who are not there', async () => {
    h.bridge.open();
    expect(await h.text('set_skin', { player: 'me', skin: 'knight' })).toMatch(/^Steve wears/);
    expect(await h.text('set_skin', { player: 'Stev', skin: 'knight' })).toMatch(
      /nobody called Stev .*Alex/s,
    );
  });

  it('rejects unclear requests and unknown skins', async () => {
    h.bridge.open();
    expect(firstText(await h.call('set_skin', { player: 'Steve' }))).toMatch(/exactly one/);
    const r = await h.call('set_skin', { player: 'Steve', skin: 'nope' });
    expect(r.isError).toBe(true);
    expect(firstText(r)).toMatch(/No skin "nope"/);
  });
});

describe('expressions', () => {
  it('adds cues with sensible lengths and shows them', async () => {
    h.bridge.open();
    const text = await h.text('set_expressions', {
      player: 'steve',
      cues: [
        { expression: 'laugh', at: '0:14' },
        { expression: 'wink-left', at: '0:15' },
        { expression: 'look', at: 16, for: '2s', look: 'alex' },
        { expression: 'look', at: 18, until: 19, look: 'up-right' },
        { expression: 'talk', at: 20, until: '0:21.5', strength: 0.5 },
      ],
    });
    expect(h.bridge.faces[0]?.cues).toEqual([
      { fromMs: 14_000, toMs: null, expression: 'laugh', strength: 1 },
      { fromMs: 15_000, toMs: 15_450, expression: 'wink-left', strength: 1 },
      { fromMs: 16_000, toMs: 18_000, expression: 'look', strength: 1, lookAt: 'Alex' },
      { fromMs: 18_000, toMs: 19_000, expression: 'look', strength: 1, lookX: -1, lookY: -1 },
      { fromMs: 20_000, toMs: 21_500, expression: 'talk', strength: 0.5 },
    ]);
    expect(text).toMatch(/Steve \(blinks naturally\)/);
    expect(text).toMatch(/laugh from 0:14\.000 on/);
    expect(text).toMatch(/look at Alex 0:16\.000–0:18\.000/);
  });

  it('keeps earlier cues unless asked to replace them, and clears a time range', async () => {
    h.bridge.open();
    const cue = (at: number, expression = 'sad'): object => ({ expression, at, for: 1 });
    await h.text('set_expressions', { player: 'Alex', cues: [cue(1), cue(5)] });
    await h.text('set_expressions', { player: 'Alex', cues: [cue(9, 'angry')], idle: false });
    expect(h.bridge.faces[0]).toMatchObject({ idle: false, cues: [{}, {}, {}] });
    await h.text('clear_expressions', { player: 'Alex', from: 4, to: 7 });
    expect(h.bridge.faces[0]?.cues.map((c) => c.fromMs)).toEqual([1000, 9000]);
    await h.text('set_expressions', { player: 'Alex', cues: [cue(3)], replace: true });
    expect(h.bridge.faces[0]?.cues.map((c) => c.fromMs)).toEqual([3000]);
    await h.text('clear_expressions', { player: 'Alex' });
    expect(h.bridge.faces).toEqual([]);
    expect(await h.text('list_expressions')).toMatch(/Nobody/);
  });

  it('says when a skin has no recognisable face and rejects impossible cues', async () => {
    h.bridge.open();
    h.bridge.faceFound.set('Alex', false);
    expect(
      await h.text('set_expressions', { player: 'Alex', cues: [{ expression: 'laugh', at: 1 }] }),
    ).toMatch(/without a face file/i);
    const bad = async (cue: object): Promise<string> =>
      firstText(await h.call('set_expressions', { player: 'Steve', cues: [cue] }));
    expect(await bad({ expression: 'look', at: 1 })).toMatch(/`look`/);
    expect(await bad({ expression: 'laugh', at: 5, until: 4 })).toMatch(/after/);
    expect(await bad({ expression: 'laugh', at: 5, until: 6, for: 1 })).toMatch(/either/);
    expect(await bad({ expression: 'laugh', at: '99:00' })).toMatch(/ends at/);
  });
});

describe('Minecraft not running', () => {
  it('every bridge-backed tool returns an actionable error instead of crashing', async () => {
    await h.bridge.stop();
    for (const name of ['list_replays', 'get_status', 'check_environment', 'seek', 'screenshot']) {
      const r = await h.call(name, name === 'seek' ? { time: 1 } : {});
      expect(r.isError, name).toBe(true);
      expect(firstText(r), name).toMatch(/Start Minecraft with Replay Mod/);
    }
  });
});
