import test from 'node:test';
import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { EventEmitter } from 'node:events';
import { existsSync, mkdirSync, mkdtempSync, readFileSync, readdirSync, rmSync, statSync, writeFileSync } from 'node:fs';
import { execFileSync } from 'node:child_process';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { setTimeout as sleep } from 'node:timers/promises';
import { projectSlug, HANDOFF_MAX_BYTES, CHUNK_CHARS } from '../src/handoff.js';
import { MOVE_BLOCK, MOVE_EXPORT, MOVE_IMPORT, MoveExportSession, MoveImportSession, type MoveExportDeps, type MovedSession } from '../src/move.js';
import { MoveRefused, prepare, stateTree } from '../src/move-work.js';
import { CLAUDE_FEATURES } from '../src/drivers/claude-code.js';
import { loadConfig } from '../src/config.js';
import { FakeShip } from './fake-ship.js';
import { Harness } from '../src/harness.js';
import type { Driver } from '../src/driver.js';
import { KEY, TAG, TEMP, dirty, git, rig } from './move-rig.js';

const SID = '02ee1622-6752-4830-b8f2-5ccce5f6a48e';
const OF = { controller: '~zod', key: KEY };
const tmp = () => mkdtempSync(join(tmpdir(), 'reins-mv-'));

// a Claude account dir holding the session's transcript ([lines] of [pad] characters) and a subagent's
function account(cwd: string, lines = 3, pad = 10) {
  const dir = tmp();
  const proj = join(dir, 'projects', projectSlug(cwd));
  mkdirSync(join(proj, SID, 'subagents'), { recursive: true });
  const text = Array.from({ length: lines }, (_, i) => JSON.stringify({ type: i % 2 ? 'assistant' : 'user', cwd, sessionId: SID, n: i, message: 'x'.repeat(pad) })).join('\n') + '\n';
  writeFileSync(join(proj, `${SID}.jsonl`), text);
  writeFileSync(join(proj, SID, 'subagents', 'agent-a1.jsonl'), JSON.stringify({ type: 'user', cwd }) + '\n');
  writeFileSync(join(proj, SID, 'blob.bin'), Buffer.from([0xff, 0xfe, 0x00, 0x0a, 0x80]));
  return dir;
}

function collect(s: { events: EventEmitter }) {
  const outs: any[] = []; const st: any[] = [];
  s.events.on('output', (e: any) => outs.push(JSON.parse(e.content)));
  s.events.on('status', (e: any) => st.push(e));
  const ended = () => st.some(x => x.status === 'done' || x.status === 'failed');
  const has = (k: string) => outs.find(o => o[k])?.[k];
  return { outs, st, ended, has };
}
async function until(f: () => unknown, ms = 20_000) {
  for (const t0 = Date.now(); !f();) {
    if (Date.now() - t0 > ms) throw new Error('waited too long');
    await sleep(5);
  }
}

// machine A's end of a move of a session working in [cwd]
function exporter(r: ReturnType<typeof rig>, configDir: string, o: { live?: Partial<MovedSession> | string | null; opts?: object; deps?: Partial<MoveExportDeps>; cwd?: string } = {}) {
  const log = { held: [] as boolean[], ended: 0 };
  const cwd = o.cwd ?? r.src;
  const live = o.live === undefined ? null : typeof o.live === 'string' || o.live === null ? o.live
    : { cwd, claudeSession: SID, account: 'a', idle: true, tasks: [], ...o.live };
  const s = new MoveExportSession(JSON.stringify({ of: OF, cwd, claudeSession: SID, account: 'a', ...o.opts }), '~zod', {
    ...r.d, accounts: [{ id: 'a', configDir }], hosts: [], roots: [join(r.base, 'a', 'personal')],
    find: () => live, hold: (_of, on) => { log.held.push(on); }, end: () => { log.ended++; },
    summary: async () => 'THE SUMMARY', ...o.deps });
  return { s, log, ...collect(s) };
}
function importer(r: ReturnType<typeof rig>, configDir: string, ex: ReturnType<typeof exporter>, o: { opts?: object; block?: number; busy?: () => string[] } = {}) {
  const t = ex.has('moveTranscript');
  const s = new MoveImportSession(JSON.stringify({ account: 'b', claudeSession: t.claudeSession, srcCwd: t.srcCwd, n: t.n, sha256: t.sha256, bytes: t.bytes,
    work: ex.has('moveCarried').work, ...o.opts }), { accounts: [{ id: 'b', configDir }], block: o.block,
    prepare: w => prepare({ ...r.pd, busy: o.busy ?? (() => []) }, w) });
  return { s, ...collect(s) };
}
const chunksOf = (ex: ReturnType<typeof exporter>) => ex.outs.filter(o => o.handoffChunk).map(o => o.handoffChunk);

// relay the chunks as the app does: in order, asking for more after each window
async function relay(ex: ReturnType<typeof exporter>, im: ReturnType<typeof importer>, tamper?: (i: number, data: string) => string) {
  const t = ex.has('moveTranscript');
  await until(() => im.has('movePrepared') || im.ended());
  for (let i = 0; i < t.n && !im.ended(); i++) {
    await until(() => chunksOf(ex).length > i || ex.ended());
    const c = chunksOf(ex)[i];
    assert.equal(c.i, i);
    im.s.send(tamper ? tamper(i, c.data) : c.data);
    if ((i + 1) % t.window === 0 && i + 1 < t.n) ex.s.send('more');
  }
  await until(() => im.ended());
}

test('the harness says it can move sessions', () => {
  assert.ok(CLAUDE_FEATURES.includes('move'));
});

test('a move carries the work and the transcript, and ends the source only when told the target is up', async () => {
  const r = rig();
  dirty(r.src);
  const from = account(r.src), to = tmp();
  const ex = exporter(r, from, { live: {} });
  await until(() => ex.has('movePreflight') || ex.ended());
  const pre = ex.has('movePreflight');
  assert.deepEqual([pre.cwd, pre.claudeSession, pre.live, pre.branch, pre.dirty, pre.push, pre.remote], [r.src, SID, true, 'master', true, false, r.remote]);
  assert.deepEqual(pre.project, { root: 'personal', rel: 'proj' });
  // what will leave the machine without ever having been committed
  assert.equal(pre.untracked.count, 3);
  assert.ok(pre.untracked.first.includes('new file.txt'));
  assert.equal(pre.transcript.files, 3);
  // nothing is pushed for a look, and nothing held: the session takes turns until the go
  assert.equal(git(r.remote, 'for-each-ref', '--format=%(refname)'), 'refs/heads/master');
  assert.deepEqual(ex.log.held, []);
  assert.equal(ex.s.inFlight(), null);
  ex.s.send('go');
  await until(() => ex.has('moveTranscript') || ex.ended());
  // held from the go, and in flight until it ends
  assert.deepEqual(ex.log.held, [true]);
  assert.equal(ex.s.inFlight(), r.src);
  assert.equal(ex.has('moveCarried').work.temp.branch, TEMP);
  const im = importer(r, to, ex);
  await relay(ex, im);
  assert.equal(im.st.at(-1).status, 'done', im.st.at(-1).detail);
  const prep = im.has('movePrepared');
  assert.deepEqual([prep.how, prep.cwd, prep.restored], ['clone', r.dst, true]);
  assert.deepEqual(im.has('handoffImported'), { files: 3 });
  // the transcript, under the target's account for the target's directory, its cwd lines moved
  const proj = join(to, 'projects', projectSlug(r.dst));
  const lines = readFileSync(join(proj, `${SID}.jsonl`), 'utf8').trim().split('\n').map(l => JSON.parse(l));
  assert.deepEqual(lines.map(l => l.cwd), [r.dst, r.dst, r.dst]);
  assert.deepEqual(JSON.parse(readFileSync(join(proj, SID, 'subagents', 'agent-a1.jsonl'), 'utf8')), { type: 'user', cwd: r.dst });
  assert.deepEqual(readFileSync(join(proj, SID, 'blob.bin')), Buffer.from([0xff, 0xfe, 0x00, 0x0a, 0x80]));
  assert.equal(statSync(join(proj, `${SID}.jsonl`)).mode & 0o777, 0o600);
  assert.deepEqual(readdirSync(proj).filter(f => f.startsWith('.')), []);   // no partial file left
  // the source is untouched and still held: the target is not up yet
  assert.equal(ex.log.ended, 0);
  assert.ok(!ex.ended());
  assert.equal(ex.st.at(-1).detail, 'sent; the session here ends once the target has it');
  ex.s.send('done');
  await until(() => ex.ended());
  assert.equal(ex.st.at(-1).status, 'done');
  assert.equal(ex.log.ended, 1);
  assert.deepEqual([ex.s.inFlight(), im.s.inFlight()], [null, null]);
  assert.deepEqual(ex.has('moveEnded'), { ended: true });
  assert.equal(git(r.remote, 'for-each-ref', '--format=%(refname)'), 'refs/heads/master');
});

test('a transcript over the old cap streams through a file, a few chunks at a time', async () => {
  const r = rig();
  const from = account(r.src, 2200, 10_000), to = tmp();
  const size = statSync(join(from, 'projects', projectSlug(r.src), `${SID}.jsonl`)).size;
  assert.ok(size > HANDOFF_MAX_BYTES, String(size));
  const ex = exporter(r, from);
  await until(() => ex.has('movePreflight') || ex.ended());
  assert.equal(ex.has('movePreflight').live, false);   // a finished session moves too, by what the start says of it
  ex.s.send('go');
  await until(() => ex.has('moveTranscript') || ex.ended());
  const t = ex.has('moveTranscript');
  assert.equal(t.n, Math.ceil(t.bytes / MOVE_BLOCK));
  assert.ok(t.n > 140 && t.bytes > size);
  // only the first window is sent until more is asked for
  await until(() => chunksOf(ex).length === t.window);
  await sleep(100);
  assert.equal(chunksOf(ex).length, 8);
  assert.ok(chunksOf(ex).every(c => c.data.length <= CHUNK_CHARS));
  const im = importer(r, to, ex);
  await until(() => im.has('movePrepared'));
  // while it arrives: one partial file under the account's project dir, mode 600
  const proj = join(to, 'projects', projectSlug(r.dst));
  const part = readdirSync(proj).filter(f => f.endsWith('.part'));
  assert.equal(part.length, 1);
  assert.equal(statSync(join(proj, part[0])).mode & 0o777, 0o600);
  await relay(ex, im);
  assert.equal(im.st.at(-1).status, 'done', im.st.at(-1).detail);
  assert.equal(chunksOf(ex).length, t.n);
  const sha = (p: string) => createHash('sha256').update(readFileSync(p)).digest('hex');
  // the same bytes but for each line's cwd, which is now the target's
  const want = createHash('sha256').update(readFileSync(join(from, 'projects', projectSlug(r.src), `${SID}.jsonl`), 'utf8').replaceAll(JSON.stringify(r.src), JSON.stringify(r.dst))).digest('hex');
  assert.equal(sha(join(proj, `${SID}.jsonl`)), want);
  assert.deepEqual(readdirSync(proj).sort(), [SID, `${SID}.jsonl`]);
  ex.s.send('done');
  await until(() => ex.ended());
  assert.deepEqual(ex.has('moveEnded'), { ended: false });
});

test('a transcript that fails its checksum writes nothing and leaves no partial file', async () => {
  const r = rig();
  const from = account(r.src, 40, 20_000), to = tmp();
  const ex = exporter(r, from);
  await until(() => ex.has('movePreflight'));
  ex.s.send('go');
  await until(() => ex.has('moveTranscript'));
  const im = importer(r, to, ex);
  // one chunk arrives changed, the same length
  await relay(ex, im, (i, data) => (i === 2 ? `${data[0] === 'A' ? 'B' : 'A'}${data.slice(1)}` : data));
  assert.equal(im.st.at(-1).status, 'failed');
  assert.match(im.st.at(-1).detail, /failed its checksum.*the project is ready in .*no transcript was written/);
  const proj = join(to, 'projects', projectSlug(r.dst));
  assert.deepEqual(readdirSync(proj), []);
  // a chunk that is not base64, and one too many bytes
  const im2 = importer(r, to, ex);
  await until(() => im2.has('movePrepared'));
  im2.s.send('!!!! not base64 !!!!');
  await until(() => im2.ended());
  assert.match(im2.st.at(-1).detail, /chunk 1 of \d+ is not what was sent/);
  assert.deepEqual(readdirSync(proj), []);
});

test('an import that is ended part-way removes its partial file, and one whose sizes do not fit never starts', async () => {
  const r = rig();
  const from = account(r.src, 40, 20_000), to = tmp();
  const ex = exporter(r, from);
  await until(() => ex.has('movePreflight'));
  ex.s.send('go');
  await until(() => chunksOf(ex).length > 1);
  const im = importer(r, to, ex);
  await until(() => im.has('movePrepared'));
  im.s.send(chunksOf(ex)[0].data);
  const proj = join(to, 'projects', projectSlug(r.dst));
  assert.equal(readdirSync(proj).length, 1);
  im.s.kill();
  assert.deepEqual(readdirSync(proj), []);
  for (const [opts, why] of [[{ n: 1e9 }, /does not fit/], [{ bytes: 1e15 }, /too large/], [{ sha256: 'x' }, /checksum/], [{ claudeSession: '../x' }, /bad session id/],
    [{ work: { url: 'ext::sh -c id' } }, /malformed move/], [{ account: 'nobody' }, /unknown account/]] as const) {
    const bad = importer(r, to, ex, { opts });
    await until(() => bad.ended());
    assert.match(bad.st.at(-1).detail, why);
    assert.equal(bad.has('movePrepared'), undefined);
  }
});

test('a transcript the target already holds more of is never overwritten', async () => {
  const r = rig();
  const from = account(r.src), to = tmp();
  const ex = exporter(r, from);
  await until(() => ex.has('movePreflight'));
  ex.s.send('go');
  await until(() => ex.has('moveTranscript'));
  // the same session went on there, on its own
  const proj = join(to, 'projects', projectSlug(r.dst));
  mkdirSync(proj, { recursive: true });
  const theirs = JSON.stringify({ type: 'user', cwd: r.dst, sessionId: SID, n: 0, message: 'another history' }) + '\n';
  writeFileSync(join(proj, `${SID}.jsonl`), theirs);
  const im = importer(r, to, ex);
  await relay(ex, im);
  assert.match(im.st.at(-1).detail, /holds what the move does not/);
  assert.equal(readFileSync(join(proj, `${SID}.jsonl`), 'utf8'), theirs);
  assert.deepEqual(readdirSync(proj), [`${SID}.jsonl`]);
});

test('a move is refused while the session works, runs a background task, or sits under a project host', async () => {
  const r = rig();
  const from = account(r.src);
  const cases: Array<[Parameters<typeof exporter>[2], string, RegExp]> = [
    [{ live: { idle: false } }, 'busy', /middle of a turn/],
    [{ live: { tasks: ['npm test'] } }, 'background', /still runs a background task \(npm test\)/],
    [{ live: 'that session is not a Claude conversation with something to move yet' }, 'not-movable', /not a Claude conversation/],
    [{ live: {}, deps: { hosts: [{ root: join(r.base, 'a'), ssh: 'u@far' } as any] } }, 'project-host', /project host root .*u@far.*remote jobs would stay behind/],
    [{ live: {}, deps: { max: 100 } }, 'too-large', /too large to move.*continue in a fresh session there instead/],
    [{ live: {}, opts: { of: { controller: '~nec', key: KEY } } }, '', /another controller/],
    [{ opts: { claudeSession: '' } }, 'no-conversation', /no Claude conversation/],
    [{ opts: { fresh: true } }, 'not-live', /only a running session can write the summary/],
  ];
  for (const [o, reason, why] of cases) {
    const ex = exporter(r, from, o);
    await until(() => ex.ended());
    assert.equal(ex.st.at(-1).status, 'failed');
    assert.match(ex.st.at(-1).detail, why);
    if (reason) assert.equal(ex.has('moveRefused').reason, reason);
    assert.ok(!ex.log.held.includes(true), reason);   // never held, nothing to undo
  }
  // with no remote the reason is one the app offers the plain handoff for
  git(r.src, 'remote', 'remove', 'origin');
  const ex = exporter(r, from, { live: {} });
  await until(() => ex.ended());
  assert.equal(ex.has('moveRefused').reason, 'no-remote');
  assert.match(ex.st.at(-1).detail, /no git remote/);
});

test('a session that started working after the look is not carried', async () => {
  const r = rig();
  const from = account(r.src);
  const live: any = { cwd: r.src, claudeSession: SID, account: 'a', idle: true, tasks: [] };
  const ex = exporter(r, from, { deps: { find: () => live } });
  await until(() => ex.has('movePreflight'));
  live.idle = false;
  ex.s.send('go');
  await until(() => ex.ended());
  assert.equal(ex.has('moveRefused').reason, 'busy');
  assert.deepEqual(ex.log.held, []);   // never held: the look holds nothing, and the go was refused
  assert.equal(git(r.remote, 'for-each-ref', '--format=%(refname)'), 'refs/heads/master');
});

test('a look that is never confirmed holds nothing, however it ends', async () => {
  const r = rig();
  for (const how of ['silence', 'kill', 'abort'] as const) {
    const ex = exporter(r, account(r.src), { live: {}, deps: how === 'silence' ? { idleMs: 200 } : {} });
    await until(() => ex.has('movePreflight'));
    if (how === 'kill') ex.s.kill(); else if (how === 'abort') ex.s.send('abort');
    await until(() => ex.ended());
    assert.deepEqual(ex.log.held, [], how);
    assert.equal(ex.s.inFlight(), null);
  }
  // a go that finds another move holding the session frees nothing of that move's
  const ex = exporter(r, account(r.src), { live: {}, deps: { hold: () => { throw new MoveRefused('moving', 'that session is already being moved'); } } });
  await until(() => ex.has('movePreflight'));
  ex.s.send('go');
  await until(() => ex.ended());
  assert.equal(ex.has('moveRefused').reason, 'moving');
  assert.equal(git(r.remote, 'for-each-ref', '--format=%(refname)'), 'refs/heads/master');
  rmSync(r.base, { recursive: true, force: true });
});

test('a project filed where the target would not take it is refused at the look, before any push', async () => {
  const r = rig();
  const root = join(r.base, 'a', 'personal');
  const clone = (...under: string[]) => {
    const dir = join(root, ...under);
    mkdirSync(join(dir, '..'), { recursive: true });
    execFileSync('git', ['clone', '-q', r.remote, dir], { stdio: 'ignore' });
    writeFileSync(join(dir, 'a.txt'), 'changed\n');   // something a go would push
    return dir;
  };
  const cases: Array<[string, RegExp]> = [
    [clone('my proj'), /directory name a move does not carry \("my proj"\).*no spaces.*nothing was pushed/],
    [clone('one', 'two', 'three', 'deep'), /4 directories under its project root \(one\/two\/three\/deep\); a move carries one at most 3 deep; nothing was pushed/],
  ];
  for (const [cwd, why] of cases) {
    const ex = exporter(r, account(cwd), { live: {}, cwd });
    await until(() => ex.ended());
    assert.equal(ex.st.at(-1).status, 'failed');
    assert.match(ex.st.at(-1).detail, why);
    assert.equal(ex.has('moveRefused').reason, 'project-path');
    assert.equal(ex.has('movePreflight'), undefined);
    assert.deepEqual(ex.log.held, []);
  }
  // under no root, the name alone is the path, and held to the same rule
  const loose = exporter(r, account(cases[0][0]), { live: {}, cwd: cases[0][0], deps: { roots: [] } });
  await until(() => loose.ended());
  assert.equal(loose.has('moveRefused').reason, 'project-path');
  assert.equal(git(r.remote, 'for-each-ref', '--format=%(refname)'), 'refs/heads/master');
  // three deep is carried, and what it sends the target takes
  const fine = clone('one', 'two', 'ok');
  const ex = exporter(r, account(fine), { live: {}, cwd: fine });
  await until(() => ex.has('movePreflight') || ex.ended());
  assert.deepEqual(ex.has('movePreflight').project, { root: 'personal', rel: 'one/two/ok' });
  ex.s.send('go');
  await until(() => ex.has('moveTranscript') || ex.ended());
  const im = importer(r, tmp(), ex, { opts: { n: 0, sha256: '', bytes: 0 } });
  await until(() => im.ended());
  assert.equal(im.st.at(-1).status, 'done', im.st.at(-1).detail);
  // made on a target that had no one/two/ yet
  assert.equal(im.has('movePrepared').cwd, join(r.roots[1], 'one', 'two', 'ok'));
  ex.s.kill();
  await until(() => ex.ended());
  rmSync(r.base, { recursive: true, force: true });
});

test('a project root whose own name the target would not take is not named, and the move goes on', async () => {
  const r = rig();
  const root = join(r.base, 'a', 'my root'), cwd = join(root, 'proj');
  mkdirSync(root);
  execFileSync('git', ['clone', '-q', r.remote, cwd], { stdio: 'ignore' });
  writeFileSync(join(cwd, 'a.txt'), 'changed\n');
  const ex = exporter(r, account(cwd), { live: {}, cwd, deps: { roots: [root] } });
  await until(() => ex.has('movePreflight') || ex.ended());
  assert.deepEqual(ex.has('movePreflight').project, { root: '', rel: 'proj' });
  ex.s.send('go');
  await until(() => ex.has('moveTranscript') || ex.ended());
  const im = importer(r, tmp(), ex, { opts: { n: 0, sha256: '', bytes: 0 } });
  await until(() => im.ended());
  assert.equal(im.st.at(-1).status, 'done', im.st.at(-1).detail);
  assert.equal(im.has('movePrepared').cwd, join(r.roots[0], 'proj'));   // under the first root, none being named
  ex.s.kill();
  await until(() => ex.ended());
  rmSync(r.base, { recursive: true, force: true });
});

test('a move that fails after the target deleted the temporary branch has nothing left to delete by hand', async () => {
  for (const how of ['abort', 'kill'] as const) {
    const r = rig();
    dirty(r.src);
    const ex = exporter(r, account(r.src), { live: {} });
    await until(() => ex.has('movePreflight'));
    ex.s.send('go');
    await until(() => ex.has('moveTranscript'));
    // the target restored the work and deleted the branch, then failed on the transcript
    const im = importer(r, tmp(), ex);
    await until(() => im.has('movePrepared') || im.ended());
    assert.equal(git(r.remote, 'for-each-ref', '--format=%(refname)'), 'refs/heads/master');
    im.s.send('not what was sent');
    await until(() => im.ended());
    assert.equal(im.st.at(-1).status, 'failed');
    if (how === 'kill') ex.s.kill(); else ex.s.send('abort');
    await until(() => ex.ended());
    assert.equal(ex.st.at(-1).detail, how === 'kill' ? 'ended' : 'the move was stopped; the session here is as it was');
    assert.deepEqual(ex.log.held, [true, false]);
    rmSync(r.base, { recursive: true, force: true });
  }
});

test('a move stopped, ended or left alone deletes the temporary branch and frees the session', async () => {
  for (const how of ['abort', 'kill', 'silence', 'abort keep'] as const) {
    const r = rig();
    dirty(r.src);
    const status = git(r.src, 'status', '--porcelain');
    const ex = exporter(r, account(r.src), { live: {}, deps: how === 'silence' ? { idleMs: 400 } : {} });
    await until(() => ex.has('movePreflight'));
    ex.s.send('go');
    await until(() => ex.has('moveTranscript'));
    assert.equal(git(r.remote, 'rev-parse', `refs/heads/${TEMP}`), ex.has('moveCarried').work.temp.commit);
    if (how === 'kill') ex.s.kill(); else if (how !== 'silence') ex.s.send(how);
    await until(() => ex.ended());
    assert.equal(ex.st.at(-1).status, 'failed');
    if (how === 'silence') assert.match(ex.st.at(-1).detail, /not carried on within/);
    // kept only when the target said its restore did not match
    assert.equal(git(r.remote, 'for-each-ref', '--format=%(refname)'), how === 'abort keep' ? `refs/heads/master\nrefs/heads/${TEMP}` : 'refs/heads/master', how);
    if (how === 'abort keep') assert.match(ex.st.at(-1).detail, /was left on/);
    assert.deepEqual(ex.log.held, [true, false]);
    assert.equal(ex.log.ended, 0);
    assert.equal(git(r.src, 'status', '--porcelain'), status);
  }
});

test('over the cap, a fresh session there gets the summary and the work, and no transcript', async () => {
  const r = rig();
  dirty(r.src);
  const ex = exporter(r, account(r.src), { live: {}, opts: { fresh: true }, deps: { max: 100 } });
  await until(() => ex.has('movePreflight') || ex.ended());
  assert.deepEqual([ex.has('movePreflight').fresh, ex.has('movePreflight').transcript], [true, null]);
  ex.s.send('go');
  await until(() => ex.has('moveTranscript') || ex.ended());
  assert.match(ex.has('moveSummary').preamble, /carries on from one on another machine[\s\S]*<handoff>\nTHE SUMMARY\n<\/handoff>$/);
  assert.equal(ex.has('moveTranscript').n, 0);
  const to = tmp();
  const im = importer(r, to, ex);
  await until(() => im.ended());
  assert.equal(im.st.at(-1).status, 'done');
  assert.equal(await stateTree(r.d, im.has('movePrepared').cwd), ex.has('moveCarried').work.tree);
  assert.ok(!existsSync(join(to, 'projects')));
});

// -- two harnesses, as two machines ----------------------------------------

// a Claude-like driver: sessions that say their conversation id and go idle
function claudeLike() {
  const started: any[] = [];
  const d: Driver = {
    type: 'claude-code', reportsTurns: true,
    discover: async () => [{ id: 'claude-code', type: 'claude-code', name: 'Claude', meta: '{}' }],
    start: (sid: any, _a: any, cwd: string, opts: string) => {
      const events = new EventEmitter();
      const o = JSON.parse(opts);
      const s: any = { events, sid, cwd, opts: o, sent: [] as string[], killed: false, answerPermission() {},
        send(t: string) { s.sent.push(t); queueMicrotask(() => { events.emit('turn', { working: true }); if (!s.hang) events.emit('turn', { working: false }); }); },
        kill() { s.killed = true; events.emit('status', { status: 'killed', detail: '' }); } };
      started.push(s);
      queueMicrotask(() => {
        events.emit('status', { status: 'running', detail: '' });
        events.emit('output', { content: JSON.stringify({ claudeSession: o.resume ?? SID }) });
      });
      return s;
    },
  } as any;
  return { d, started };
}
async function machine(r: ReturnType<typeof rig>, roots: string[], account: string) {
  const ship = new FakeShip();
  await ship.listen();
  const { d, started } = claudeLike();
  const cfg = { ...loadConfig('/nonexistent'), accounts: [{ id: 'main', configDir: account }], projectRoots: roots };
  const harness = new Harness(ship.sockPath, [d], { reconnectMs: 50, cfg, stateFile: join(tmp(), 'sessions.json'), move: { harnessDir: r.harnessDir } } as any);
  await harness.start();
  await sleep(150);
  const of = (key: string) => ship.received.filter((m: any) => 'event' in m && m.event.sid?.key === key).map((m: any) => m.event);
  const outs = (key: string) => of(key).filter((e: any) => e.type === 'output').map((e: any) => JSON.parse(e.content));
  const has = (key: string, k: string) => outs(key).find(o => o[k])?.[k];
  const last = (key: string) => of(key).filter((e: any) => e.type === 'status').at(-1);
  const ended = (key: string) => ['done', 'failed', 'killed'].includes(last(key)?.status);
  let n = 0;
  const req = (body: object) => ship.sendReq(`r${n++}`, body);
  return { ship, harness, started, outs, has, last, ended, req, stop: async () => { await harness.stop(); await ship.close(); } };
}
const sid = (key: string) => ({ controller: '~zod', key });

test('between two harnesses: the source keeps its session until the target is up, and refuses it turns meanwhile', async () => {
  const r = rig();
  const accA = account(r.src), accB = tmp();
  const a = await machine(r, [join(r.base, 'a', 'personal')], accA);
  const b = await machine(r, r.roots, accB);
  try {
    a.req({ action: 'start', sid: sid(KEY), agentId: 'claude-code', cwd: r.src, opts: JSON.stringify({ account: 'main' }) });
    await until(() => a.has(KEY, 'claudeSession'));
    // the session edits without committing
    dirty(r.src);
    // the app: look, then go
    a.req({ action: 'start', sid: sid('0vex'), agentId: MOVE_EXPORT, cwd: r.src, opts: JSON.stringify({ of: sid(KEY) }) });
    await until(() => a.has('0vex', 'movePreflight') || a.ended('0vex'));
    assert.equal(a.has('0vex', 'movePreflight').live, true);
    assert.equal(a.has('0vex', 'movePreflight').account, 'main');
    // the look holds nothing: until the go the session takes turns, and a restart is not held
    a.req({ action: 'send', sid: sid(KEY), text: 'one more thing', images: [] });
    await until(() => a.started[0].sent.length === 1);
    assert.ok(!a.outs(KEY).some(o => /being moved to another machine/.test(o.text ?? '')));
    await until(() => a.harness.workingSessions() === 0);
    assert.deepEqual(a.harness.restartBlockers(), []);
    a.req({ action: 'send', sid: sid('0vex'), text: 'go', images: [] });
    await until(() => a.has('0vex', 'moveTranscript') || a.ended('0vex'));
    const t = a.has('0vex', 'moveTranscript'), work = a.has('0vex', 'moveCarried').work;
    // from the go: a restart nobody asked for waits for the move, named as its other blockers are
    assert.deepEqual(a.harness.restartBlockers(), ['proj: session being moved to another machine']);
    assert.deepEqual([a.harness.restartHolders(), a.harness.workingSessions()], [1, 1]);
    // a second move of it is refused while this one runs
    a.req({ action: 'start', sid: sid('0vex2'), agentId: MOVE_EXPORT, cwd: r.src, opts: JSON.stringify({ of: sid(KEY) }) });
    await until(() => a.ended('0vex2'));
    assert.match(a.last('0vex2').detail, /already being moved/);
    // a message to the session now would be left behind: not sent
    a.req({ action: 'send', sid: sid(KEY), text: 'carry on', images: [] });
    await until(() => a.outs(KEY).some(o => /being moved to another machine/.test(o.text ?? '')));
    assert.deepEqual(a.started[0].sent, ['one more thing']);
    // machine B: the project is not there; a session works in nothing yet
    b.req({ action: 'start', sid: sid('0vim'), agentId: MOVE_IMPORT, cwd: '', opts: JSON.stringify({ account: 'main', claudeSession: t.claudeSession, srcCwd: t.srcCwd, n: t.n, sha256: t.sha256, bytes: t.bytes, work }) });
    await until(() => b.has('0vim', 'movePrepared') || b.ended('0vim'));
    const prep = b.has('0vim', 'movePrepared');
    assert.deepEqual([prep.how, prep.cwd], ['clone', r.dst]);
    // the target's end holds a restart there for as long as it runs
    assert.deepEqual(b.harness.restartBlockers(), ['proj: session being moved here']);
    const chunks = a.outs('0vex').filter(o => o.handoffChunk).map(o => o.handoffChunk);
    assert.equal(chunks.length, t.n);
    for (const c of chunks) b.req({ action: 'send', sid: sid('0vim'), text: c.data, images: [] });
    await until(() => b.ended('0vim'));
    assert.equal(b.last('0vim').status, 'done', b.last('0vim').detail);
    await until(() => b.harness.restartBlockers().length === 0);
    assert.equal(a.harness.restartHolders(), 1);   // the source still waits for its done
    // the conversation resumes there, in the new directory
    b.req({ action: 'start', sid: sid('0vnew'), agentId: 'claude-code', cwd: prep.cwd, opts: JSON.stringify({ account: 'main', resume: t.claudeSession }) });
    await until(() => b.has('0vnew', 'claudeSession'));
    assert.deepEqual([b.started[0].cwd, b.started[0].opts.resume], [r.dst, SID]);
    assert.ok(existsSync(join(accB, 'projects', projectSlug(r.dst), `${SID}.jsonl`)));
    assert.equal(readFileSync(join(r.dst, 'new file.txt'), 'utf8'), 'untracked, with a space\n');
    // up there, and only now does the source end
    assert.equal(a.started[0].killed, false);
    assert.ok(a.harness.liveSids().some(s => s.key === KEY));
    a.req({ action: 'send', sid: sid('0vex'), text: 'done', images: [] });
    await until(() => a.ended('0vex'));
    assert.equal(a.last('0vex').status, 'done');
    assert.equal(a.started[0].killed, true);
    assert.equal(a.last(KEY).status, 'killed');
    assert.ok(a.outs(KEY).some(o => /moved to another machine/.test(o.note ?? '')));
    assert.ok(!a.harness.liveSids().some(s => s.key === KEY));
    assert.deepEqual(a.harness.restartBlockers(), []);
    assert.equal(git(r.remote, 'for-each-ref', '--format=%(refname)'), 'refs/heads/master');
    // a session now working in the clone sends the next move there to a worktree
    assert.equal(git(r.dst, 'status', '--porcelain').length > 0, true);
  } finally { await a.stop(); await b.stop(); }
});

test('between two harnesses: a move that fails on the target leaves the source session running and usable', async () => {
  const r = rig();
  const a = await machine(r, [join(r.base, 'a', 'personal')], account(r.src));
  const b = await machine(r, [], tmp());   // nowhere to clone into
  try {
    a.req({ action: 'start', sid: sid(KEY), agentId: 'claude-code', cwd: r.src, opts: '{}' });
    await until(() => a.has(KEY, 'claudeSession'));
    dirty(r.src);
    const status = git(r.src, 'status', '--porcelain');
    a.req({ action: 'start', sid: sid('0vex'), agentId: MOVE_EXPORT, cwd: r.src, opts: JSON.stringify({ of: sid(KEY) }) });
    await until(() => a.has('0vex', 'movePreflight') || a.ended('0vex'));
    a.req({ action: 'send', sid: sid('0vex'), text: 'go', images: [] });
    await until(() => a.has('0vex', 'moveTranscript') || a.ended('0vex'));
    const t = a.has('0vex', 'moveTranscript'), work = a.has('0vex', 'moveCarried').work;
    b.req({ action: 'start', sid: sid('0vim'), agentId: MOVE_IMPORT, cwd: '', opts: JSON.stringify({ account: 'main', claudeSession: t.claudeSession, srcCwd: t.srcCwd, n: t.n, sha256: t.sha256, bytes: t.bytes, work }) });
    await until(() => b.ended('0vim'));
    assert.equal(b.last('0vim').status, 'failed');
    assert.equal(b.has('0vim', 'moveFailed').reason, 'no-root');
    a.req({ action: 'send', sid: sid('0vex'), text: 'abort', images: [] });
    await until(() => a.ended('0vex'));
    assert.match(a.last('0vex').detail, /the session here is as it was$/);
    // as it was: alive, taking turns, its files and the remote untouched
    assert.equal(a.started[0].killed, false);
    a.req({ action: 'send', sid: sid(KEY), text: 'carry on', images: [] });
    await until(() => a.started[0].sent.length === 1);
    assert.equal(git(r.src, 'status', '--porcelain'), status);
    assert.equal(git(r.remote, 'for-each-ref', '--format=%(refname)'), 'refs/heads/master');
  } finally { await a.stop(); await b.stop(); }
});

test('the target puts a moved session in a worktree when a live session works in the checkout', async () => {
  const r = rig();
  const a = await machine(r, [join(r.base, 'a', 'personal')], account(r.src));
  const b = await machine(r, r.roots, tmp());
  try {
    const { execFileSync } = await import('node:child_process');
    execFileSync('git', ['clone', '-q', r.remote, r.dst], { stdio: 'ignore' });
    b.req({ action: 'start', sid: sid('0vthere'), agentId: 'claude-code', cwd: r.dst, opts: '{}' });
    await until(() => b.has('0vthere', 'claudeSession'));
    dirty(r.src);
    a.req({ action: 'start', sid: sid('0vex'), agentId: MOVE_EXPORT, cwd: r.src, opts: JSON.stringify({ of: sid(KEY), cwd: r.src, claudeSession: SID, account: 'main' }) });
    await until(() => a.has('0vex', 'movePreflight') || a.ended('0vex'));
    a.req({ action: 'send', sid: sid('0vex'), text: 'go', images: [] });
    await until(() => a.has('0vex', 'moveTranscript') || a.ended('0vex'));
    const t = a.has('0vex', 'moveTranscript'), work = a.has('0vex', 'moveCarried').work;
    b.req({ action: 'start', sid: sid('0vim'), agentId: MOVE_IMPORT, cwd: '', opts: JSON.stringify({ account: 'main', claudeSession: t.claudeSession, srcCwd: t.srcCwd, n: 0, sha256: '', bytes: 0, work }) });
    await until(() => b.ended('0vim'));
    const prep = b.has('0vim', 'movePrepared');
    assert.deepEqual([prep.how, prep.cwd, prep.branch], ['worktree', join(r.roots[1], `proj-move-${TAG}`), `move/${TAG}`]);
    assert.equal(git(r.dst, 'status', '--porcelain'), '');
  } finally { await a.stop(); await b.stop(); }
});
