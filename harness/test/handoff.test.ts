import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, mkdirSync, writeFileSync, readFileSync, existsSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { setTimeout as sleep } from 'node:timers/promises';
import { EventEmitter } from 'node:events';
import {
  projectSlug, readBundle, writeBundle, chunk, joinChunks, ExportSession, ImportSession, CopySession,
  HANDOFF_MAX_BYTES,
} from '../src/handoff.js';
import { FakeShip } from './fake-ship.js';
import { Harness } from '../src/harness.js';
import { loadConfig } from '../src/config.js';

const tmp = () => mkdtempSync(join(tmpdir(), 'reins-handoff-'));
const SID = '02ee1622-6752-4830-b8f2-5ccce5f6a48e';

// a Claude account dir holding one session's transcript and a subagent's
function account(cwd: string, lines: object[] = [{ type: 'user', cwd, message: 'hi' }, { type: 'assistant', cwd }]) {
  const dir = tmp();
  const proj = join(dir, 'projects', projectSlug(cwd));
  mkdirSync(join(proj, SID, 'subagents'), { recursive: true });
  writeFileSync(join(proj, `${SID}.jsonl`), lines.map(l => JSON.stringify(l)).join('\n') + '\n');
  writeFileSync(join(proj, SID, 'subagents', 'agent-a1.jsonl'), JSON.stringify({ type: 'user', cwd }) + '\n');
  return dir;
}

function collect(s: { events: EventEmitter }) {
  const outs: any[] = []; const st: any[] = [];
  s.events.on('output', (e: any) => outs.push(JSON.parse(e.content)));
  s.events.on('status', (e: any) => st.push(e));
  return { outs, st };
}

test('a project slug is the cwd with every other character a dash, as Claude Code makes it', () => {
  assert.equal(projectSlug('/home/sneagan/software/personal/reins'), '-home-sneagan-software-personal-reins');
  assert.equal(projectSlug('/home/u/my.proj_2'), '-home-u-my-proj-2');
});

test('a bundle carries the transcript and its subagents, and lands under the target cwd translated', () => {
  const src = account('/w/a/reins');
  const b = readBundle(src, '/w/a/reins', SID);
  assert.deepEqual(b.files.map(f => f.rel).sort(), [`${SID}.jsonl`, `${SID}/subagents/agent-a1.jsonl`]);
  const dst = tmp();
  const cwd = tmp();   // the project checkout on the target, at another path
  const n = writeBundle(b, dst, cwd, '/w/a/reins', SID);
  assert.equal(n, 2);
  const lines = readFileSync(join(dst, 'projects', projectSlug(cwd), `${SID}.jsonl`), 'utf8').trim().split('\n').map(l => JSON.parse(l));
  assert.deepEqual(lines.map(l => l.cwd), [cwd, cwd]);
  assert.ok(existsSync(join(dst, 'projects', projectSlug(cwd), SID, 'subagents', 'agent-a1.jsonl')));
});

test('chunks rejoin only when every piece arrived and the checksum matches', () => {
  const data = Buffer.from('x'.repeat(1000));
  const { pieces, sha256 } = chunk(data, 300);
  assert.equal(pieces.length, Math.ceil(data.toString('base64').length / 300));
  assert.deepEqual(joinChunks(pieces, sha256), data);
  assert.equal(joinChunks(pieces.slice(1), sha256), null);
  const bad = [...pieces]; bad[0] = 'AAAA' + bad[0].slice(4);
  assert.equal(joinChunks(bad, sha256), null);
});

test('export sends the bundle in chunks with a checksum, then is done', async () => {
  const cwd = '/w/a/reins';
  const src = account(cwd);
  const s = new ExportSession(JSON.stringify({ account: 'claude1', cwd, claudeSession: SID }), [{ id: 'claude1', configDir: src }], 200);
  const { outs, st } = collect(s);
  await sleep(50);
  const pieces = outs.filter(o => o.handoffChunk).map(o => o.handoffChunk);
  const ready = outs.find(o => o.handoffReady).handoffReady;
  assert.equal(pieces.length, ready.n);
  assert.deepEqual(pieces.map(p => p.i), pieces.map((_, i) => i));
  const data = joinChunks(pieces.map(p => p.data), ready.sha256);
  assert.ok(data);
  assert.equal(JSON.parse(data!.toString()).files.length, 2);
  assert.equal(st.at(-1).status, 'done');
});

test('export refuses a missing transcript or one over the cap', async () => {
  const s = new ExportSession(JSON.stringify({ account: 'claude1', cwd: '/nope', claudeSession: SID }), [{ id: 'claude1', configDir: tmp() }]);
  const { st } = collect(s);
  await sleep(30);
  assert.equal(st.at(-1).status, 'failed');
  assert.match(st.at(-1).detail, /no transcript/);
  const big = account('/w/b', [{ type: 'user', cwd: '/w/b', pad: 'x'.repeat(HANDOFF_MAX_BYTES) }]);
  const s2 = new ExportSession(JSON.stringify({ account: 'a', cwd: '/w/b', claudeSession: SID }), [{ id: 'a', configDir: big }]);
  const r2 = collect(s2);
  await sleep(200);
  assert.match(r2.st.at(-1).detail, /too large/);
});

test('import refuses when the project is missing on the target', async () => {
  const s = new ImportSession(JSON.stringify({ account: 'a', cwd: '/no/such/checkout', srcCwd: '/w', claudeSession: SID, n: 1, sha256: 'x' }), [{ id: 'a', configDir: tmp() }]);
  const { st } = collect(s);
  await sleep(30);
  assert.equal(st.at(-1).status, 'failed');
  assert.match(st.at(-1).detail, /project missing on this machine/);
});

test('import writes the bundle once all chunks arrive, and refuses a bad checksum', async () => {
  const src = account('/w/a/reins');
  const data = Buffer.from(JSON.stringify(readBundle(src, '/w/a/reins', SID)));
  const { pieces, sha256 } = chunk(data, 100);
  const dst = tmp(); const cwd = tmp();
  const s = new ImportSession(JSON.stringify({ account: 'b', cwd, srcCwd: '/w/a/reins', claudeSession: SID, n: pieces.length, sha256 }), [{ id: 'b', configDir: dst }]);
  const { outs, st } = collect(s);
  for (const p of pieces) s.send(p);
  await sleep(30);
  assert.equal(st.at(-1).status, 'done');
  assert.ok(outs.some(o => o.handoffImported?.files === 2));
  assert.ok(existsSync(join(dst, 'projects', projectSlug(cwd), `${SID}.jsonl`)));
  const s2 = new ImportSession(JSON.stringify({ account: 'b', cwd, srcCwd: '/w', claudeSession: SID, n: pieces.length, sha256: 'f'.repeat(64) }), [{ id: 'b', configDir: tmp() }]);
  const r2 = collect(s2);
  for (const p of pieces) s2.send(p);
  await sleep(30);
  assert.equal(r2.st.at(-1).status, 'failed');
  assert.match(r2.st.at(-1).detail, /checksum/);
});

test('on one machine, an account switch copies the transcript locally', async () => {
  const cwd = tmp();
  const from = account(cwd); const to = tmp();
  const s = new CopySession(JSON.stringify({ fromAccount: 'claude1', toAccount: 'claude2', cwd, claudeSession: SID }),
    [{ id: 'claude1', configDir: from }, { id: 'claude2', configDir: to }]);
  const { st } = collect(s);
  await sleep(30);
  assert.equal(st.at(-1).status, 'done');
  assert.ok(existsSync(join(to, 'projects', projectSlug(cwd), `${SID}.jsonl`)));
});

test('the harness routes the handoff agents, which are not in its inventory', async () => {
  const cwd = '/w/a/reins';
  const src = account(cwd);
  const ship = new FakeShip(); await ship.listen();
  const cfg = { ...loadConfig('/nonexistent'), accounts: [{ id: 'claude1', configDir: src }] };
  const harness = new Harness(ship.sockPath, [], { reconnectMs: 50, cfg });
  await harness.start(); await sleep(150);
  const sid = { controller: '~zod', key: '0v9' };
  ship.sendReq('r1', { action: 'start', sid, agentId: 'handoff-export', cwd, opts: JSON.stringify({ account: 'claude1', cwd, claudeSession: SID }) });
  await sleep(150);
  const evs = ship.received.filter((m: any) => 'event' in m).map((m: any) => m.event);
  assert.ok(evs.some(e => e.type === 'output' && e.content.includes('handoffReady')));
  assert.ok(evs.some(e => e.type === 'status' && e.status === 'done'));
  const hello = evs.find(e => e.type === 'hello');
  assert.ok(!hello.agents.some((a: any) => a.id.startsWith('handoff')));
  await harness.stop(); await ship.close();
});

// -- review fixes --
import { symlinkSync, writeFileSync as wfs } from 'node:fs';
import { CHUNK_CHARS } from '../src/handoff.js';

test('import writes only the session transcript and its own directory', () => {
  const dst = tmp(); const cwd = tmp();
  for (const rel of ['other.jsonl', `${SID}-x.jsonl`, '../escape.jsonl', `x/${SID}.jsonl`]) {
    assert.throws(() => writeBundle({ files: [{ rel, data: Buffer.from('{}').toString('base64') }] }, dst, cwd, cwd, SID), /not part of/, rel);
  }
  assert.throws(() => writeBundle({ files: [] }, dst, cwd, cwd, '../bad'), /bad session id/);
});

test('symlinks are refused on import and skipped on export', () => {
  const cwd = '/w/a/reins';
  const src = account(cwd);
  const proj = join(src, 'projects', projectSlug(cwd));
  const secret = join(tmp(), 'secret.txt'); wfs(secret, 'top secret');
  symlinkSync(secret, join(proj, SID, 'subagents', 'link.jsonl'));
  const b = readBundle(src, cwd, SID);
  assert.ok(!b.files.some(f => f.rel.endsWith('link.jsonl')));
  // a target whose project dir is a symlink is refused
  const dst = tmp(); const tcwd = tmp();
  mkdirSync(join(dst, 'projects'), { recursive: true });
  symlinkSync(tmp(), join(dst, 'projects', projectSlug(tcwd)));
  assert.throws(() => writeBundle(b, dst, tcwd, cwd, SID), /symlink/);
});

test('an existing transcript is replaced only by one that keeps all of it', () => {
  const cwd = tmp();
  const old = [{ type: 'user', cwd, sessionId: SID, message: 'old' }];
  const grown = [...old, { type: 'assistant', cwd, sessionId: SID, message: 'new' }];
  const main = (dir: string) => join(dir, 'projects', projectSlug(cwd), `${SID}.jsonl`);
  // handed back after it went on elsewhere: it grows, nothing lost
  const dst = account(cwd, old);
  writeBundle(readBundle(account(cwd, grown), cwd, SID), dst, cwd, cwd, SID);
  assert.match(readFileSync(main(dst), 'utf8'), /new/);
  // the same again: left as it is
  writeBundle(readBundle(account(cwd, grown), cwd, SID), dst, cwd, cwd, SID);
  assert.match(readFileSync(main(dst), 'utf8'), /new/);
  // an older copy, or another history, over it: refused, nothing written
  const before = readFileSync(main(dst), 'utf8');
  const sideBefore = readFileSync(join(dst, 'projects', projectSlug(cwd), SID, 'subagents', 'agent-a1.jsonl'), 'utf8');
  for (const lines of [old, [{ type: 'user', cwd, sessionId: SID, message: 'forked' }]]) {
    const src = account(cwd, lines);
    wfs(join(src, 'projects', projectSlug(cwd), SID, 'subagents', 'agent-a1.jsonl'), 'changed\n');
    assert.throws(() => writeBundle(readBundle(src, cwd, SID), dst, cwd, cwd, SID), /holds what the handoff does not/);
    assert.equal(readFileSync(main(dst), 'utf8'), before);
    assert.equal(readFileSync(join(dst, 'projects', projectSlug(cwd), SID, 'subagents', 'agent-a1.jsonl'), 'utf8'), sideBefore);
  }
  const other = account(cwd, [{ type: 'user', cwd, sessionId: 'someone-else', message: 'theirs' }]);
  assert.throws(() => writeBundle(readBundle(account(cwd, grown), cwd, SID), other, cwd, cwd, SID), /another session/);
});

test('export checks the size before reading, import caps chunk count, size and length', async () => {
  const big = account('/w/b');
  wfs(join(big, 'projects', projectSlug('/w/b'), SID, 'subagents', 'huge.jsonl'), Buffer.alloc(HANDOFF_MAX_BYTES + 1, 32));
  const s = new ExportSession(JSON.stringify({ account: 'a', cwd: '/w/b', claudeSession: SID }), [{ id: 'a', configDir: big }]);
  const r = collect(s); await sleep(100);
  assert.match(r.st.at(-1).detail, /too large/);
  assert.ok(!r.outs.some(o => o.handoffChunk));
  const cwd = tmp();
  const tooMany = new ImportSession(JSON.stringify({ account: 'a', cwd, claudeSession: SID, n: 10_000, sha256: 'x' }), [{ id: 'a', configDir: tmp() }]);
  const r2 = collect(tooMany); await sleep(30);
  assert.match(r2.st.at(-1).detail, /too many chunks/);
  // a huge or odd count is refused before anything is allocated for it
  for (const [n, why] of [[2 ** 32, /too many chunks/], [1e15, /too many chunks/], [2.5, /no chunks/], [-3, /no chunks/], ['x', /no chunks/]] as const) {
    let bad!: ImportSession;
    assert.doesNotThrow(() => { bad = new ImportSession(JSON.stringify({ account: 'a', cwd, claudeSession: SID, n, sha256: 'x' }), [{ id: 'a', configDir: tmp() }]); });
    const rb = collect(bad); await sleep(10);
    assert.match(rb.st.at(-1).detail, why, String(n));
  }
  const one = new ImportSession(JSON.stringify({ account: 'a', cwd, claudeSession: SID, n: 1, sha256: 'x' }), [{ id: 'a', configDir: tmp() }]);
  const r3 = collect(one); await sleep(10);
  one.send('A'.repeat(CHUNK_CHARS + 1));
  await sleep(10);
  assert.match(r3.st.at(-1).detail, /chunk too long/);
});

test('an empty account means the first configured one', async () => {
  const cwd = tmp();
  const from = account(cwd); const to = tmp();
  const s = new CopySession(JSON.stringify({ fromAccount: '', toAccount: 'claude2', cwd, claudeSession: SID }),
    [{ id: 'claude1', configDir: from }, { id: 'claude2', configDir: to }]);
  const r = collect(s); await sleep(30);
  assert.equal(r.st.at(-1).status, 'done');
});

test('sidecar files travel as bytes', () => {
  const cwd = '/w/a/reins';
  const src = account(cwd);
  const bin = Buffer.from([0xff, 0xfe, 0x00, 0x80]);
  wfs(join(src, 'projects', projectSlug(cwd), SID, 'blob.bin'), bin);
  const b = readBundle(src, cwd, SID);
  const dst = tmp(); const tcwd = tmp();
  writeBundle(b, dst, tcwd, cwd, SID);
  assert.deepEqual(readFileSync(join(dst, 'projects', projectSlug(tcwd), SID, 'blob.bin')), bin);
});

test('a symlinked transcript is refused rather than written through', () => {
  const cwd = tmp();
  const src = account(cwd, [{ type: 'user', cwd, sessionId: SID }, { type: 'assistant', cwd, sessionId: SID }]);
  const b = readBundle(src, cwd, SID);
  const dst = tmp();
  const proj = join(dst, 'projects', projectSlug(cwd));
  mkdirSync(proj, { recursive: true });
  const victim = join(tmp(), 'victim.txt'); wfs(victim, 'keep me');
  symlinkSync(victim, join(proj, `${SID}.jsonl`));
  assert.throws(() => writeBundle(b, dst, cwd, cwd, SID), /symlink/);
  assert.equal(readFileSync(victim, 'utf8'), 'keep me');
});

test('bundle entries must be strings before anything is decoded', () => {
  const dst = tmp(); const cwd = tmp();
  for (const f of [{ rel: `${SID}.jsonl`, data: { length: 2e9 } }, { rel: 5, data: 'AA==' }, { rel: `${SID}.jsonl` }]) {
    assert.throws(() => writeBundle({ files: [f as any] }, dst, cwd, cwd, SID), /malformed/);
  }
  assert.throws(() => writeBundle({ files: 'nope' } as any, dst, cwd, cwd, SID), /malformed/);
});
