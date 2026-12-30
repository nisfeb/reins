// File checkpoints and rewind: the driver's side against a fake SDK, the
// harness's control turns, and what a restart keeps.
import test from 'node:test';
import assert from 'node:assert/strict';
import { EventEmitter } from 'node:events';
import { mkdtempSync, readFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { setTimeout as sleep } from 'node:timers/promises';
import { ClaudeCodeDriver, rewindPreview } from '../src/drivers/claude-code.js';
import { NO_REWIND, rewindCommand, turnHash, type Driver } from '../src/driver.js';
import { FakeShip } from './fake-ship.js';
import { Harness } from '../src/harness.js';

const sid = { controller: '~zod', key: '0v1' };
const accounts = [{ id: 'a', configDir: '/c/a' }];
const ID = '11111111-2222-4333-8444-555555555555';

// An SDK that says each prompt back (as the CLI does under
// replay-user-messages), answers it, and ends the turn; [hold] keeps a turn
// open until it is let go. rewindFiles answers from [dry] and [real].
function fakeSdk(o: { dry?: any; real?: any; tool?: any; hold?: Promise<void>; rewindWait?: Promise<void>; throws?: string; replay?: boolean } = {}) {
  const seen: any[] = [], options: any[] = [], rewinds: Array<[string, boolean]> = [];
  const fn = ({ prompt, options: op }: any) => {
    options.push(op);
    const gen = (async function* () {
      yield { type: 'system', subtype: 'init', session_id: 'sess-1' };
      // history said again at a resume: no message of this run
      yield { type: 'user', isReplay: true, uuid: 'old-uuid', message: { content: [{ type: 'text', text: 'before' }] }, parent_tool_use_id: null };
      for await (const m of prompt) {
        seen.push(m);
        if (o.replay !== false) yield { type: 'user', isReplay: true, uuid: m.uuid, message: m.message, parent_tool_use_id: null };
        yield { type: 'assistant', message: { content: [{ type: 'text', text: 'ok' }, ...(o.tool ? [o.tool] : [])] } };
        if (o.hold) await o.hold;
        yield { type: 'result', subtype: 'success' };
      }
    })();
    return Object.assign(gen, {
      rewindFiles: async (id: string, opt?: { dryRun?: boolean }) => {
        rewinds.push([id, opt?.dryRun === true]);
        if (o.rewindWait) await o.rewindWait;
        if (o.throws) throw new Error(o.throws);
        return opt?.dryRun ? (o.dry ?? { canRewind: true, filesChanged: ['/w/a.txt'], insertions: 2, deletions: 1 })
          : (o.real ?? { canRewind: true, skippedLinks: 0 });
      },
    });
  };
  return { fn: fn as any, seen, options, rewinds };
}

function begin(sdk: ReturnType<typeof fakeSdk>, opts: object = {}) {
  const s: any = new ClaudeCodeDriver(accounts, sdk.fn).start(sid, 'claude-code', '/w', JSON.stringify(opts));
  const outs: any[] = [], evs: any[] = [];
  s.events.on('output', (e: any) => outs.push(JSON.parse(e.content)));
  for (const k of ['checkpoint-dirs', 'rewind-note', 'turn']) s.events.on(k, (e: any) => evs.push([k, e]));
  const of = (key: string) => outs.filter(x => key in x).map(x => x[key]);
  return { s, outs, evs, of };
}
const textOf = (m: any) => m.message.content[0].text;

test('"/rewind <id> [confirm]" is a control turn; anything else is not', () => {
  assert.deepEqual(rewindCommand(`/rewind ${ID}`), { id: ID, confirm: false });
  assert.deepEqual(rewindCommand(`  /rewind  ${ID.toUpperCase()}  confirm `), { id: ID, confirm: true });
  for (const t of ['/rewind', `/rewind ${ID} now`, `/rewind ${ID}confirm`, '/rewind abc', `please /rewind ${ID}`, `/rewind ${ID} confirm x`]) {
    assert.equal(rewindCommand(t), null, t);
  }
});

test('the turn hash is FNV-1a over the trimmed text, as the app computes it', () => {
  assert.equal(turnHash(''), '811c9dc5');
  assert.equal(turnHash('a'), 'e40c292c');
  assert.equal(turnHash('foobar'), 'bf9cf968');
  assert.equal(turnHash('  fix the tëst 🙂\n'), '7aa1a7ea');
  assert.equal(turnHash('fix the tëst 🙂'), '7aa1a7ea');
});

test('every session checkpoints, and each user message the SDK takes is told with its id', async () => {
  const sdk = fakeSdk();
  const { s, of } = begin(sdk, { preamble: 'PRE' });
  s.send(' first one ');
  await sleep(30);
  s.send('second');
  await sleep(30);
  assert.equal(sdk.options[0].enableFileCheckpointing, true);
  assert.deepEqual(sdk.options[0].extraArgs, { 'replay-user-messages': null });
  const cps = of('checkpoint');
  // the id is the uuid the message went to the SDK with; the hash is of
  // what the user sent, not of the preamble put before it
  assert.deepEqual(cps, [
    { id: sdk.seen[0].uuid, n: 1, h: turnHash('first one') },
    { id: sdk.seen[1].uuid, n: 2, h: turnHash('second') },
  ]);
  assert.match(sdk.seen[0].uuid, /^[0-9a-f-]{36}$/);
  assert.notEqual(sdk.seen[0].uuid, sdk.seen[1].uuid);
  assert.equal(textOf(sdk.seen[0]), 'PRE\n\n first one ');
});

test('no checkpoint is told for a message the SDK did not say back', async () => {
  const sdk = fakeSdk({ replay: false });
  const { s, of } = begin(sdk);
  s.send('hi');
  await sleep(30);
  assert.deepEqual(of('checkpoint'), []);
  assert.deepEqual(of('text'), ['ok']);
});

test('a resumed session counts its checkpoints on', async () => {
  const sdk = fakeSdk();
  const { s, of } = begin(sdk, { checkpoints: 7 });
  s.send('hi');
  await sleep(30);
  assert.equal(of('checkpoint')[0].n, 8);
});

test('a dry run says what a rewind would change and changes nothing', async () => {
  const sdk = fakeSdk({ dry: { canRewind: true, filesChanged: Array.from({ length: 60 }, (_, i) => `/w/f${i}`), insertions: 5, deletions: 3 } });
  const { s, of, evs } = begin(sdk);
  s.send('hi');
  await sleep(30);
  s.rewind(ID, false);
  await sleep(30);
  assert.deepEqual(sdk.rewinds, [[ID, true]]);
  const [r] = of('rewind');
  assert.equal(r.id, ID);
  assert.equal(r.preview.canRewind, true);
  assert.equal(r.preview.files, 60);
  assert.equal(r.preview.filesChanged.length, 50);
  assert.deepEqual([r.preview.insertions, r.preview.deletions], [5, 3]);
  assert.equal('all' in r.preview, false);
  assert.deepEqual(of('rewound'), []);
  assert.deepEqual(of('note'), []);
  assert.ok(!evs.some(([k]) => k === 'rewind-note'));
  // and it opened no turn: one working, one idle, from the message alone
  assert.deepEqual(evs.filter(([k]) => k === 'turn').map(([, e]) => e.working), [true, false]);
  assert.equal(sdk.seen.length, 1);
});

test('a dry run for a message with no checkpoint says why', async () => {
  const sdk = fakeSdk({ dry: { canRewind: false, error: 'No file checkpoint found for this message.' } });
  const { s, of } = begin(sdk);
  await sleep(20);
  s.rewind(ID, false);
  await sleep(30);
  assert.deepEqual(of('rewind'), [{ id: ID, preview: { canRewind: false, filesChanged: [], files: 0, insertions: 0, deletions: 0,
    error: 'No file checkpoint found for this message.' } }]);
  // confirmed, it is refused the same way and nothing is restored
  s.rewind(ID, true);
  await sleep(30);
  assert.deepEqual(sdk.rewinds, [[ID, true], [ID, true]]);
  assert.deepEqual(of('rewound'), [{ id: ID, error: 'No file checkpoint found for this message.' }]);
  assert.match(of('note')[0], /files not rewound: No file checkpoint/);
});

test('a confirmed rewind restores, says so, and tells the model with the next message only', async () => {
  const sdk = fakeSdk({ dry: { canRewind: true, filesChanged: Array.from({ length: 12 }, (_, i) => `/w/f${i}`), insertions: 4, deletions: 9 },
    real: { canRewind: true, skippedLinks: 1 } });
  const { s, of, evs } = begin(sdk);
  s.send('make   the\nfiles');
  await sleep(30);
  const id = of('checkpoint')[0].id;
  s.rewind(id, true);
  await sleep(30);
  assert.deepEqual(sdk.rewinds, [[id, true], [id, false]]);   // the dry run names the files, then the real one
  const [r] = of('rewound');
  assert.deepEqual({ ...r, filesChanged: r.filesChanged.length }, { id, n: 1, files: 12, filesChanged: 10, insertions: 4, deletions: 9, skippedLinks: 1 });
  assert.match(of('note')[0], /^12 files rewound to before message 1; 1 file left alone .*; the conversation is as it was$/);
  assert.equal(sdk.seen.length, 1);   // no turn of the model's
  const kept = evs.filter(([k]) => k === 'rewind-note').map(([, e]) => e.note);
  assert.equal(kept.length, 1);
  s.send('carry on');
  await sleep(30);
  const said = textOf(sdk.seen[1]);
  assert.match(said, /^\[reins\] The user rewound this session's files, not the conversation: /);
  assert.match(said, /before message 1 \("make the files"\)/);
  assert.match(said, /Restored: \/w\/f0, .*\/w\/f9 and 2 more\.\n\ncarry on$/);
  assert.equal(said.split('\n\n')[0], kept[0]);
  // told once: the harness is told to drop it, and the next message is plain
  assert.deepEqual(evs.filter(([k]) => k === 'rewind-note').map(([, e]) => e.note), [kept[0], '']);
  assert.equal(of('checkpoint')[1].h, turnHash('carry on'));
  s.send('again');
  await sleep(30);
  assert.equal(textOf(sdk.seen[2]), 'again');
  // a message of images alone gets the word as a text block of its own
  s.rewind(id, true);
  await sleep(30);
  s.send('', [{ mime: 'image/png', data: 'AAAA' }]);
  await sleep(30);
  assert.deepEqual(sdk.seen[3].message.content.map((b: any) => b.type), ['text', 'image']);
  assert.match(sdk.seen[3].message.content[0].text, /^\[reins\] The user rewound/);
});

test('a rewind note a restart kept goes with the resumed session\'s first message', async () => {
  const sdk = fakeSdk();
  const { s } = begin(sdk, { rewindNote: '[reins] rewound earlier.' });
  s.send('hello');
  await sleep(30);
  assert.equal(textOf(sdk.seen[0]), '[reins] rewound earlier.\n\nhello');
});

test('a rewind is refused while a turn is in flight, dry or confirmed', async () => {
  let go!: () => void;
  const sdk = fakeSdk({ hold: new Promise<void>(r => { go = r; }) });
  const { s, of } = begin(sdk);
  s.send('work');
  await sleep(30);
  s.rewind(ID, false);
  s.rewind(ID, true);
  await sleep(30);
  assert.deepEqual(sdk.rewinds, []);   // the SDK was never asked
  assert.match(of('rewind')[0].preview.error, /a turn is running/);
  assert.equal(of('rewind')[0].preview.canRewind, false);
  assert.match(of('rewound')[0].error, /a turn is running/);
  assert.match(of('note')[0], /files not rewound: a turn is running/);
  go();
  await sleep(30);
  s.rewind(ID, false);
  await sleep(30);
  assert.deepEqual(sdk.rewinds, [[ID, true]]);
});

test('no turn starts while a rewind runs, and a second rewind is refused', async () => {
  let go!: () => void;
  const sdk = fakeSdk({ rewindWait: new Promise<void>(r => { go = r; }) });
  const { s, of } = begin(sdk);
  await sleep(20);
  s.rewind(ID, true);
  await sleep(20);
  s.rewind(ID, true);
  s.send('next');
  await sleep(30);
  assert.equal(sdk.seen.length, 0);   // held back
  assert.match(of('rewound')[0].error, /already running/);
  go();
  await sleep(40);
  assert.equal(sdk.seen.length, 1);
  assert.equal(of('rewound')[1].files, 1);
  // it goes with the rewind's word to the model
  assert.match(textOf(sdk.seen[0]), /^\[reins\] The user rewound[\s\S]*\n\nnext$/);
});

test('a rewind that throws or hangs is an error, and turns go on', async () => {
  const sdk = fakeSdk({ throws: 'file checkpointing is not enabled' });
  const a = begin(sdk);
  await sleep(20);
  a.s.rewind(ID, false);
  await sleep(20);
  a.s.rewind(ID, true);
  await sleep(30);
  assert.deepEqual(a.of('rewind')[0].preview, { canRewind: false, error: 'file checkpointing is not enabled' });
  assert.equal(a.of('rewound')[0].error, 'file checkpointing is not enabled');
  const hung = fakeSdk({ rewindWait: new Promise<void>(() => {}) });
  const b = begin(hung);
  b.s.rewindMs = 40;
  await sleep(20);
  b.s.rewind(ID, true);
  b.s.send('after');
  await sleep(120);
  assert.match(b.of('rewound')[0].error, /took too long/);
  assert.equal(hung.seen.length, 1);
  assert.equal(textOf(hung.seen[0]), 'after');   // nothing was rewound: nothing to tell
});

test('a session without the SDK\'s rewind says it cannot', async () => {
  const fn = ({ prompt }: any) => (async function* () { for await (const _ of prompt) { /* never */ } })();
  const s: any = new ClaudeCodeDriver(accounts, fn as any).start(sid, 'claude-code', '/w', '{}');
  const outs: any[] = [];
  s.events.on('output', (e: any) => outs.push(JSON.parse(e.content)));
  await sleep(20);
  s.rewind(ID, false);
  await sleep(20);
  assert.match(outs.find(o => o.rewind).rewind.preview.error, /cannot rewind/);
});

test('the preview of a rewind is bounded and total', () => {
  assert.deepEqual({ ...rewindPreview(undefined) }, { canRewind: false, filesChanged: [], files: 0, insertions: 0, deletions: 0 });
  const p = rewindPreview({ canRewind: true, filesChanged: ['a', 3 as any, 'b'], insertions: -1, deletions: 2.7 });
  assert.deepEqual({ ...p }, { canRewind: true, filesChanged: ['a', 'b'], files: 2, insertions: 0, deletions: 2 });
  assert.deepEqual(p.all, ['a', 'b']);
  assert.equal(JSON.stringify(p).includes('all'), false);
});

test('the directories of edited files are told, once each, and carried over a resume', async () => {
  const sdk = fakeSdk({ tool: { type: 'tool_use', id: 't1', name: 'Edit', input: { file_path: '/else/where/x.ts', old_string: 'a', new_string: 'b' } } });
  const { s, evs } = begin(sdk, { checkpointDirs: ['/kept/dir', 7, 'relative'] });
  assert.deepEqual(s.checkpointDirs(), ['/kept/dir']);
  s.send('edit');
  await sleep(30);
  s.send('edit again');
  await sleep(30);
  assert.deepEqual(s.checkpointDirs(), ['/kept/dir', '/else/where']);
  assert.deepEqual(evs.filter(([k]) => k === 'checkpoint-dirs').map(([, e]) => e.dirs), [['/kept/dir', '/else/where']]);
  // a relative path is the cwd's; a tool that edits nothing is not noted
  const rel = fakeSdk({ tool: { type: 'tool_use', id: 't2', name: 'Write', input: { file_path: 'sub/y.ts', content: '' } } });
  const b = begin(rel);
  b.s.send('w');
  await sleep(30);
  assert.deepEqual(b.s.checkpointDirs(), ['/w/sub']);
  const bash = fakeSdk({ tool: { type: 'tool_use', id: 't3', name: 'Bash', input: { command: 'rm x', file_path: '/no' } } });
  const c = begin(bash);
  c.s.send('w');
  await sleep(30);
  assert.deepEqual(c.s.checkpointDirs(), []);
});

// a Claude-like driver for the harness: sessions that record what they get
function recording(withRewind = true) {
  const started: any[] = [];
  const d: Driver = {
    type: 'claude-code', reportsTurns: true,
    discover: async () => [{ id: 'claude-code', type: 'claude-code', name: 'Claude', meta: '{}' }],
    start: (_sid: any, _a: any, _cwd: string, opts: string) => {
      const events = new EventEmitter();
      const s: any = { events, sent: [] as string[], rewinds: [] as Array<[string, boolean]>, opts: JSON.parse(opts), answerPermission() {},
        send(t: string) { s.sent.push(t); },
        kill() { events.emit('status', { status: 'killed', detail: '' }); } };
      if (withRewind) s.rewind = (id: string, confirm: boolean) => { s.rewinds.push([id, confirm]); };
      started.push(s);
      queueMicrotask(() => {
        events.emit('status', { status: 'running', detail: '' });
        events.emit('output', { content: JSON.stringify({ claudeSession: 'cs-1' }) });
      });
      return s;
    },
  } as any;
  return { d, started };
}
async function up(d: Driver) {
  const ship = new FakeShip();
  await ship.listen();
  const file = join(mkdtempSync(join(tmpdir(), 'reins-ck-')), 'sessions.json');
  const harness = new Harness(ship.sockPath, [d], { reconnectMs: 50, stateFile: file } as any);
  await harness.start();
  await sleep(150);
  const evs = () => ship.received.filter((m: any) => 'event' in m).map((m: any) => m.event);
  return { ship, harness, file, evs, done: async () => { await harness.stop(); await ship.close(); } };
}

test('the harness takes a rewind turn itself: the session is asked, the model is not', async () => {
  const { d, started } = recording();
  const h = await up(d);
  try {
    h.ship.sendReq('r1', { action: 'start', sid, agentId: 'claude-code', cwd: '/w/p', opts: '{}' });
    await sleep(80);
    h.ship.sendReq('r2', { action: 'send', sid, text: `/rewind ${ID}`, images: [], inject: true });
    h.ship.sendReq('r3', { action: 'send', sid, text: `/rewind ${ID} confirm`, images: [] });
    h.ship.sendReq('r4', { action: 'send', sid, text: '/rewind', images: [] });   // the CLI's own command: a turn
    await sleep(80);
    assert.deepEqual(started[0].rewinds, [[ID, false], [ID, true]]);
    assert.deepEqual(started[0].sent, ['/rewind']);
    // a control turn is not a turn in flight for a restart to resume
    const kept = () => JSON.parse(readFileSync(h.file, 'utf8')).sessions[0];
    // what the session says of its checkpoints is kept for a resume
    started[0].events.emit('output', { content: JSON.stringify({ checkpoint: { id: ID, n: 4, h: 'x' } }) });
    started[0].events.emit('checkpoint-dirs', { dirs: ['/w/p/src'] });
    started[0].events.emit('rewind-note', { note: '[reins] rewound' });
    assert.deepEqual([kept().opts.checkpoints, kept().opts.checkpointDirs, kept().opts.rewindNote], [4, ['/w/p/src'], '[reins] rewound']);
    started[0].events.emit('rewind-note', { note: '' });
    assert.equal('rewindNote' in kept().opts, false);
    // a run gone on with another account resumes on that one
    started[0].events.emit('output', { content: JSON.stringify({ account: 'spare' }) });
    assert.equal(kept().opts.account, 'spare');
    // and a conversation not logged yet can still be resumed
    started[0].events.emit('conversation', { id: 'c9' });
    assert.equal(kept().claudeSession, 'c9');
    started[0].events.emit('conversation', { id: '' });
    assert.equal(kept().claudeSession, undefined);
    // the checkpoint reaches the ship as the session said it
    await sleep(30);
    assert.ok(h.evs().some((e: any) => e.type === 'output' && e.content === JSON.stringify({ checkpoint: { id: ID, n: 4, h: 'x' } })));
  } finally { await h.done(); }
});

test('an agent with no checkpoints answers a rewind turn with a line, and opens no turn', async () => {
  const { d, started } = recording(false);
  const h = await up(d);
  try {
    h.ship.sendReq('r1', { action: 'start', sid, agentId: 'claude-code', cwd: '/w/p', opts: '{}' });
    await sleep(80);
    h.ship.sendReq('r2', { action: 'send', sid, text: `/rewind ${ID}`, images: [] });
    await sleep(80);
    assert.deepEqual(started[0].sent, []);
    assert.ok(h.evs().some((e: any) => e.type === 'output' && e.content === NO_REWIND));
  } finally { await h.done(); }
});
