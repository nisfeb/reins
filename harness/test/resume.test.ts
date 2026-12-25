import test from 'node:test';
import assert from 'node:assert/strict';
import { EventEmitter } from 'node:events';
import { mkdtempSync, readFileSync, statSync, writeFileSync, existsSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { setTimeout as sleep } from 'node:timers/promises';
import { FakeShip } from './fake-ship.js';
import { stub } from './fleet-stub.js';
import { waitFor } from './wait.js';
import { Control } from '../src/control.js';
import { Harness } from '../src/harness.js';
import { loadConfig } from '../src/config.js';
import type { Driver } from '../src/driver.js';
import { execFileSync } from 'node:child_process';

const sid = { controller: '~zod', key: '0v9' };

function events(ship: FakeShip): any[] {
  return ship.received.filter((m: any) => 'event' in m).map((m: any) => m.event);
}

// a stand-in for the Claude Code driver: records starts and sends, and
// lets the test emit what the real one would. It says running, then the
// CLI's init names the session; silent says nothing, hung only running.
// [agent] an ACP one instead (antigravity, hermes), which names its acpSession
function claudeLike(o: { silent?: boolean; hung?: boolean; agent?: string } = {}) {
  const agent = o.agent ?? 'claude-code';
  const idKey = agent === 'claude-code' ? 'claudeSession' : 'acpSession';
  const started: { sid: any; cwd: string; opts: any; ev: EventEmitter; sent: string[]; killed: boolean }[] = [];
  const d: Driver = {
    type: agent,
    discover: async () => [{ id: agent, type: agent, name: agent, meta: '{}' }],
    start: (s, _a, cwd, opts) => {
      const ev = new EventEmitter();
      const rec = { sid: s, cwd, opts: JSON.parse(opts), ev, sent: [] as string[], killed: false };
      started.push(rec);
      if (!o.silent) queueMicrotask(() => {
        ev.emit('status', { status: 'running', detail: '' });
        if (!o.hung) ev.emit('output', { content: JSON.stringify({ [idKey]: rec.opts.resume ?? 'cs-new' }) });
      });
      return { events: ev, send(t: string) { rec.sent.push(t); }, answerPermission() {},
        kill() { rec.killed = true; ev.emit('status', { status: 'killed', detail: '' }); } };
    },
  };
  return { d, started };
}

// a crash: the process dies, so the state file stays as it was (a
// graceful stop would settle it)
async function crash(h: { ship: FakeShip; harness: Harness }, file: string) {
  const saved = readFileSync(file);
  await h.harness.stop(); await h.ship.close();
  writeFileSync(file, saved);
}

function stateDir() { return mkdtempSync(join(tmpdir(), 'reins-state-')); }

async function harnessWith(d: Driver, stateFile: string, extra: Record<string, unknown> = {}) {
  const ship = new FakeShip();
  await ship.listen();
  const harness = new Harness(ship.sockPath, [d], { reconnectMs: 50, stateFile, ...extra } as any);
  await harness.start();
  await sleep(150);
  return { ship, harness };
}

test('a running Claude session is kept in a private state file, current with its session, mode and model', async () => {
  const { d, started } = claudeLike();
  const file = join(stateDir(), 'sessions.json');
  const { ship, harness } = await harnessWith(d, file);
  ship.sendReq('r1', { action: 'start', sid, agentId: 'claude-code', cwd: '/w/p',
    opts: JSON.stringify({ account: 'work', project: 'personal/p', permissionMode: 'default' }) });
  await sleep(80);
  const ev = started[0].ev;
  ev.emit('output', { content: JSON.stringify({ claudeSession: 'cs-1' }) });
  ev.emit('output', { content: JSON.stringify({ mode: 'plan' }) });
  ev.emit('output', { content: JSON.stringify({ model: 'opus' }) });
  ship.sendReq('r2', { action: 'send', sid, text: 'go' });
  await sleep(50);
  assert.equal(statSync(file).mode & 0o777, 0o600);
  const saved = JSON.parse(readFileSync(file, 'utf8'));
  assert.deepEqual(saved.sessions, [{ sid, agentId: 'claude-code', cwd: '/w/p',
    opts: { account: 'work', project: 'personal/p', permissionMode: 'plan', model: 'opus' },
    claudeSession: 'cs-1', inFlight: true }]);
  ev.emit('status', { status: 'running', detail: 'turn done' });
  await sleep(30);
  assert.equal(JSON.parse(readFileSync(file, 'utf8')).sessions[0].inFlight, false);
  ev.emit('status', { status: 'done', detail: '' });   // a terminal status forgets it
  await sleep(30);
  assert.deepEqual(JSON.parse(readFileSync(file, 'utf8')).sessions, []);
  await harness.stop(); await ship.close();
});

test('a graceful stop keeps Claude sessions and sends no terminal status for them', async () => {
  const { d, started } = claudeLike();
  const file = join(stateDir(), 'sessions.json');
  const { ship, harness } = await harnessWith(d, file);
  ship.sendReq('r1', { action: 'start', sid, agentId: 'claude-code', cwd: '/w', opts: '{}' });
  await sleep(80);
  started[0].ev.emit('output', { content: JSON.stringify({ claudeSession: 'cs-2' }) });
  await sleep(30);
  await harness.stop();
  await sleep(30);
  assert.ok(started[0].killed);
  assert.ok(!events(ship).some(e => e.type === 'status' && ['done', 'failed', 'killed'].includes(e.status)));
  assert.equal(JSON.parse(readFileSync(file, 'utf8')).sessions[0].claudeSession, 'cs-2');
  await ship.close();
});

test('on start, kept sessions come back under the same sid, resumed, with a note and no prompt', async () => {
  const file = join(stateDir(), 'sessions.json');
  writeFileSync(file, JSON.stringify({ sessions: [
    { sid, agentId: 'claude-code', cwd: '/w/p', opts: { account: 'work', permissionMode: 'plan', model: 'opus', preamble: 'old' },
      claudeSession: 'cs-3', inFlight: true },
    { sid: { controller: '~zod', key: '0v8' }, agentId: 'claude-code', cwd: '/w', opts: {}, inFlight: false },  // never got a session id
  ] }));
  const { d, started } = claudeLike();
  const { ship, harness } = await harnessWith(d, file);
  await sleep(100);
  const hello = events(ship).find(e => e.type === 'hello');
  assert.deepEqual(hello.live, [sid]);   // the ship keeps it running, not lost
  assert.equal(started.length, 1);
  assert.deepEqual(started[0].sid, sid);
  assert.deepEqual(started[0].opts, { account: 'work', permissionMode: 'plan', model: 'opus', resume: 'cs-3' });
  assert.deepEqual(started[0].sent, []);
  const outs = events(ship).filter(e => e.type === 'output' && e.sid.key === '0v9').map(e => JSON.parse(e.content));
  const note = outs.find(o => o.note);
  assert.match(note.note, /^resumed after harness restart/);
  assert.match(note.note, /interrupted; send a message to continue/);
  assert.ok(events(ship).some(e => e.type === 'status' && e.sid.key === '0v9' && e.status === 'running'));
  assert.deepEqual(JSON.parse(readFileSync(file, 'utf8')).sessions.map((s: any) => s.sid.key), ['0v9']);
  await harness.stop(); await ship.close();
});

test('a resumed session strips one-shot handoff note and emits the exact quiet resumed note when idle', async () => {
  const file = join(stateDir(), 'sessions.json');
  writeFileSync(file, JSON.stringify({ sessions: [
    { sid, agentId: 'claude-code', cwd: '/w/p',
      opts: { account: 'work', permissionMode: 'plan', note: 'handed off from ~lodnyd' },
      claudeSession: 'cs-4', inFlight: false },
  ] }));
  const { d, started } = claudeLike();
  const { ship, harness } = await harnessWith(d, file);
  await sleep(100);
  assert.equal(started.length, 1);
  assert.deepEqual(started[0].opts, { account: 'work', permissionMode: 'plan', resume: 'cs-4' });
  const outs = events(ship).filter(e => e.type === 'output' && e.sid.key === '0v9').map(e => JSON.parse(e.content));
  assert.deepEqual(outs.filter(o => o.note).map(o => o.note), ['resumed after harness restart']);
  await harness.stop(); await ship.close();
});

test('a resumed fleet session keeps its claim: no stale release, no claim again, no reset', async () => {
  const s = stub();
  const cfg = { ...loadConfig('/nonexistent'), fleet: { bin: s.bin, sets: { 'personal/reins': 'reins' } } };
  process.env.FLEET_HOME = s.home;
  try {
    const file = join(stateDir(), 'sessions.json');
    const { d, started } = claudeLike();
    // first life: a fleet session claims the set
    const one = await harnessWith(d, file, { cfg });
    one.ship.sendReq('r1', { action: 'start', sid, agentId: 'claude-code', cwd: '/w',
      opts: JSON.stringify({ project: 'personal/reins' }) });
    await sleep(300);
    started[0].ev.emit('output', { content: JSON.stringify({ claudeSession: 'cs-4' }) });
    await sleep(30);
    const who = started[0].opts.env.FLEET_WHO;
    assert.ok(who);
    assert.equal((await new Control((one.harness as any).controlApi()).answer(JSON.stringify({ op: 'ships', args: { session: sid.key } }))).ok, true);
    await one.harness.stop(); await one.ship.close();
    assert.equal(readFileSync(join(s.home, 'claims', 'reins'), 'utf8').trim(), who);   // not released on a graceful stop
    const before = s.log().length;
    // second life
    const two = await harnessWith(d, file, { cfg });
    await sleep(200);
    assert.equal(started.length, 2);
    assert.equal(started[1].opts.env.FLEET_WHO, who);
    assert.equal(started[1].opts.resume, 'cs-4');
    assert.ok(!('preamble' in started[1].opts));
    assert.deepEqual(s.log().slice(before).filter(l => /reset|release/.test(l)), []);
    assert.equal(readFileSync(join(s.home, 'claims', 'reins'), 'utf8').trim(), who);
    await two.harness.stop(); await two.ship.close();
  } finally { delete process.env.FLEET_HOME; }
});

test('a resumed fleet session whose start throws releases its claim', async () => {
  const s = stub();
  const cfg = { ...loadConfig('/nonexistent'), fleet: { bin: s.bin, sets: { 'personal/reins': 'reins' } } };
  process.env.FLEET_HOME = s.home;
  try {
    const file = join(stateDir(), 'sessions.json');
    const { d, started } = claudeLike();
    const one = await harnessWith(d, file, { cfg });
    one.ship.sendReq('r1', { action: 'start', sid, agentId: 'claude-code', cwd: '/w',
      opts: JSON.stringify({ project: 'personal/reins' }) });
    await sleep(300);
    const who = started[0].opts.env.FLEET_WHO;
    assert.ok(who);
    assert.equal((await new Control((one.harness as any).controlApi()).answer(JSON.stringify({ op: 'ships', args: { session: sid.key } }))).ok, true);
    await one.harness.stop(); await one.ship.close();
    assert.equal(readFileSync(join(s.home, 'claims', 'reins'), 'utf8').trim(), who);
    // second life: the driver cannot start it
    const broken: Driver = { ...d, start: () => { throw new Error('spawn failed'); } };
    const two = await harnessWith(broken, file, { cfg });
    await sleep(300);
    const held = existsSync(join(s.home, 'claims', 'reins'));
    await two.harness.stop(); await two.ship.close();
    assert.equal(held, false);
  } finally { delete process.env.FLEET_HOME; }
});

test('an Antigravity or Hermes session is kept with its ACP session, so a restart brings it back', async () => {
  for (const agent of ['antigravity', 'hermes']) {
    const { d, started } = claudeLike({ agent });
    const file = join(stateDir(), 'sessions.json');
    const a = await harnessWith(d, file);
    a.ship.sendReq('r1', { action: 'start', sid, agentId: agent, cwd: '/w/p', opts: JSON.stringify({ project: 'personal/p' }) });
    await sleep(80);
    started[0].ev.emit('output', { content: JSON.stringify({ acpSession: 'as-1' }) });
    await sleep(30);
    assert.deepEqual(a.harness.restartBlockers(), [], `${agent}: idle, and it comes back, so it holds no restart`);
    await a.harness.stop(); await a.ship.close();
    const saved = JSON.parse(readFileSync(file, 'utf8')).sessions;
    assert.deepEqual(saved.map((s: any) => [s.agentId, s.acpSession, s.claudeSession]), [[agent, 'as-1', undefined]]);
    const b = await harnessWith(d, file);
    await sleep(100);
    assert.equal(started.length, 2, agent);
    assert.deepEqual(started[1].sid, sid);
    assert.deepEqual(started[1].opts, { project: 'personal/p', resume: 'as-1' });
    const outs = events(b.ship).filter(e => e.type === 'output' && e.sid.key === sid.key).map(e => JSON.parse(e.content));
    assert.match(outs.find(o => o.note)?.note ?? '', /^resumed after harness restart/);
    await b.harness.stop(); await b.ship.close();
  }
});

test('an ACP session with no session id yet is not kept across a restart: it would end', async () => {
  const { d } = claudeLike({ agent: 'antigravity', hung: true });
  const file = join(stateDir(), 'sessions.json');
  const { ship, harness } = await harnessWith(d, file);
  ship.sendReq('r1', { action: 'start', sid, agentId: 'antigravity', cwd: '/w/p', opts: '{}' });
  await sleep(80);
  assert.deepEqual(harness.restartBlockers(), ['p: idle, would end']);
  await harness.stop(); await ship.close();
});

test('a session started as a resume is kept before its first turn, so a restart brings it back', async () => {
  const { d, started } = claudeLike();
  const file = join(stateDir(), 'sessions.json');
  const { ship, harness } = await harnessWith(d, file);
  ship.sendReq('r1', { action: 'start', sid, agentId: 'claude-code', cwd: '/w/p',
    opts: JSON.stringify({ account: 'work', resume: 'cs-old' }) });
  await sleep(80);
  assert.equal(started.length, 1);
  const saved = JSON.parse(readFileSync(file, 'utf8'));
  assert.equal(saved.sessions[0].claudeSession, 'cs-old');
  await harness.stop(); await ship.close();
});

test('a resumed session knows its cwd and its HEAD at the resume', async () => {
  const repo = mkdtempSync(join(tmpdir(), 'reins-resume-git-'));
  const g = (...a: string[]) => execFileSync('git', ['-C', repo, ...a], { encoding: 'utf8',
    env: { ...process.env, GIT_AUTHOR_NAME: 't', GIT_AUTHOR_EMAIL: 't@t', GIT_COMMITTER_NAME: 't', GIT_COMMITTER_EMAIL: 't@t' } }).trim();
  g('init', '-q'); g('commit', '-q', '--allow-empty', '-m', 'one');
  const file = join(stateDir(), 'sessions.json');
  writeFileSync(file, JSON.stringify({ sessions: [
    { sid, agentId: 'claude-code', cwd: repo, opts: {}, claudeSession: 'cs-9', inFlight: false },
  ] }));
  const { d } = claudeLike();
  const { ship, harness } = await harnessWith(d, file);
  await waitFor(() => harness.gitStartOf(sid), 5_000, 'the start HEAD');
  assert.equal(harness.gitStartOf(sid), g('rev-parse', 'HEAD'));
  await harness.stop(); await ship.close();
});

test('a resumed session counts from its first start, not from the restart', async () => {
  const repo = mkdtempSync(join(tmpdir(), 'reins-resume-git-'));
  const g = (...a: string[]) => execFileSync('git', ['-C', repo, ...a], { encoding: 'utf8',
    env: { ...process.env, GIT_AUTHOR_NAME: 't', GIT_AUTHOR_EMAIL: 't@t', GIT_COMMITTER_NAME: 't', GIT_COMMITTER_EMAIL: 't@t' } }).trim();
  g('init', '-q'); g('commit', '-q', '--allow-empty', '-m', 'one');
  const first = g('rev-parse', 'HEAD');
  const file = join(stateDir(), 'sessions.json');
  const { d } = claudeLike();
  const h = await harnessWith(d, file, { worktrees: { run: async () => ({ stdout: `worktree ${repo}\nHEAD ${first}\nbranch refs/heads/main\n\n` }) } });
  h.ship.sendReq('r1', { action: 'start', sid, agentId: 'claude-code', cwd: repo, opts: '{}' });
  // git runs beside the start: slow on a loaded machine
  const read = () => existsSync(file) ? JSON.parse(readFileSync(file, 'utf8')).sessions[0] : undefined;
  await waitFor(() => read()?.gitStart && read()?.worktreesAtStart, 5_000, 'the start snapshots');
  const kept = read();
  assert.equal(kept.gitStart, first);
  assert.deepEqual(kept.worktreesAtStart, [repo]);
  // the session commits, then the harness restarts
  g('commit', '-q', '--allow-empty', '-m', 'two');
  writeFileSync(file, JSON.stringify({ sessions: [{ ...kept, claudeSession: 'cs-1' }] }));
  await crash(h, file);
  const h2 = await harnessWith(d, file);
  await sleep(100);
  assert.equal(h2.harness.gitStartOf(sid), first);
  await h2.harness.stop(); await h2.ship.close();
});

test('a missing or broken state file starts with nothing kept', async () => {
  const dir = stateDir();
  const { d, started } = claudeLike();
  writeFileSync(join(dir, 'bad.json'), 'not json');
  for (const f of [join(dir, 'none.json'), join(dir, 'bad.json')]) {
    const { ship, harness } = await harnessWith(d, f);
    assert.equal(started.length, 0);
    await harness.stop(); await ship.close();
  }
  assert.ok(!existsSync(join(dir, 'none.json')) || JSON.parse(readFileSync(join(dir, 'none.json'), 'utf8')).sessions.length === 0);
});

test('a session that never comes up is tried three times on resume, then dropped', async () => {
  const file = join(stateDir(), 'sessions.json');
  writeFileSync(file, JSON.stringify({ sessions: [
    { sid, agentId: 'claude-code', cwd: '/w', opts: {}, claudeSession: 'cs-9', inFlight: false },
  ] }));
  const { d, started } = claudeLike();   // starts, but never reports a session id or a turn
  for (let life = 0; life < 5; life++) {
    const h = await harnessWith(d, file);
    await sleep(60);
    await crash(h, file);
  }
  assert.equal(started.length, 3);
  assert.deepEqual(JSON.parse(readFileSync(file, 'utf8')).sessions, []);
});

test('the attempt count is saved before the start and cleared once the session reports in', async () => {
  const file = join(stateDir(), 'sessions.json');
  writeFileSync(file, JSON.stringify({ sessions: [
    { sid, agentId: 'claude-code', cwd: '/w', opts: {}, claudeSession: 'cs-9', inFlight: false, attempts: 2 },
  ] }));
  let seen: number | undefined;
  const { d, started } = claudeLike();
  const wrapped: Driver = { ...d, start: (...a) => { seen = JSON.parse(readFileSync(file, 'utf8')).sessions[0].attempts; return d.start(...a); } };
  const { ship, harness } = await harnessWith(wrapped, file);
  await sleep(60);
  assert.equal(seen, 3);
  // its init report comes on every resume, so it does not count as coming up
  started[0].ev.emit('output', { content: JSON.stringify({ claudeSession: 'cs-10' }) });
  await sleep(30);
  assert.equal(JSON.parse(readFileSync(file, 'utf8')).sessions[0].attempts, 3);
  assert.equal(JSON.parse(readFileSync(file, 'utf8')).sessions[0].claudeSession, 'cs-10');
  // a turn's output does
  started[0].ev.emit('output', { content: JSON.stringify({ text: 'hi' }) });
  await sleep(30);
  assert.equal(JSON.parse(readFileSync(file, 'utf8')).sessions[0].attempts, undefined);
  await harness.stop(); await ship.close();
});

test('an end from the ship forgets a kept session even if it never stops', async () => {
  const file = join(stateDir(), 'sessions.json');
  const d: Driver = {
    type: 'claude-code',
    discover: async () => [{ id: 'claude-code', type: 'claude-code', name: 'C', meta: '{}' }],
    start: () => ({ events: new EventEmitter(), send() {}, answerPermission() {}, kill() {} }),
  };
  const { ship, harness } = await harnessWith(d, file);
  ship.sendReq('r1', { action: 'start', sid, agentId: 'claude-code', cwd: '/w', opts: '{}' });
  await sleep(50);
  assert.equal(JSON.parse(readFileSync(file, 'utf8')).sessions.length, 1);
  ship.sendReq('r2', { action: 'kill', sid });
  await sleep(50);
  assert.deepEqual(JSON.parse(readFileSync(file, 'utf8')).sessions, []);
  await harness.stop(); await ship.close();
});

test('a session that inits and then crashes the harness still gives up after three resumes', async () => {
  const file = join(stateDir(), 'sessions.json');
  writeFileSync(file, JSON.stringify({ sessions: [
    { sid, agentId: 'claude-code', cwd: '/w', opts: {}, claudeSession: 'cs-9', inFlight: false },
  ] }));
  const { d, started } = claudeLike();
  for (let life = 0; life < 5; life++) {
    const h = await harnessWith(d, file);
    await sleep(60);
    started.at(-1)?.ev.emit('output', { content: JSON.stringify({ claudeSession: `cs-9-${life}` }) });
    await sleep(20);
    await crash(h, file);   // no turn output
  }
  assert.equal(started.length, 3);
  assert.deepEqual(JSON.parse(readFileSync(file, 'utf8')).sessions, []);
});

test('an idle resumed session outlives any number of graceful restarts', async () => {
  const file = join(stateDir(), 'sessions.json');
  writeFileSync(file, JSON.stringify({ sessions: [
    { sid, agentId: 'claude-code', cwd: '/w', opts: {}, claudeSession: 'cs-9', inFlight: false },
  ] }));
  const { d, started } = claudeLike();   // comes up, never takes a turn
  for (let life = 0; life < 5; life++) {
    const { ship, harness } = await harnessWith(d, file);
    await sleep(60);
    await harness.stop(); await ship.close();
  }
  assert.equal(started.length, 5);
  const [k] = JSON.parse(readFileSync(file, 'utf8')).sessions;
  assert.equal(k.attempts, undefined);
});

test('a resume that never comes up is dropped after three, graceful stops or not', async () => {
  const file = join(stateDir(), 'sessions.json');
  writeFileSync(file, JSON.stringify({ sessions: [
    { sid, agentId: 'claude-code', cwd: '/w', opts: {}, claudeSession: 'cs-9', inFlight: false },
  ] }));
  const { d, started } = claudeLike({ silent: true });
  for (let life = 0; life < 5; life++) {
    const { ship, harness } = await harnessWith(d, file);
    await sleep(60);
    await harness.stop(); await ship.close();
  }
  assert.equal(started.length, 3);
  assert.deepEqual(JSON.parse(readFileSync(file, 'utf8')).sessions, []);
});

test('a resume that says running but never inits is dropped after three', async () => {
  const file = join(stateDir(), 'sessions.json');
  writeFileSync(file, JSON.stringify({ sessions: [
    { sid, agentId: 'claude-code', cwd: '/w', opts: {}, claudeSession: 'cs-9', inFlight: false },
  ] }));
  const { d, started } = claudeLike({ hung: true });
  for (let life = 0; life < 5; life++) {
    const { ship, harness } = await harnessWith(d, file);
    await sleep(60);
    await harness.stop(); await ship.close();
  }
  assert.equal(started.length, 3);
  assert.deepEqual(JSON.parse(readFileSync(file, 'utf8')).sessions, []);
});

test('kept sessions live in their own file; the client logins in sessions.json survive', async () => {
  const { KeptSessions } = await import('../src/persist.js');
  const dir = mkdtempSync(join(tmpdir(), 'reins-kept-'));
  const legacy = join(dir, 'sessions.json');
  const own = join(dir, 'harness-sessions.json');
  // the desktop client's login store, plus one entry an older harness kept there
  const logins = { sessions: [{ ship: '~zod', shipUrl: 'http://z', cookieName: 'c', cookieValue: 'v' },
    { sid: { controller: '~zod', key: '0v1' }, agentId: 'claude-code', cwd: '/tmp', opts: {} }] };
  writeFileSync(legacy, JSON.stringify(logins));
  const k = new KeptSessions(own, legacy);
  assert.equal(k.all().length, 1); // the old harness entry is carried over
  k.put({ sid: { controller: '~zod', key: '0v2' }, agentId: 'claude-code', cwd: '/tmp', opts: {} } as any);
  assert.deepEqual(JSON.parse(readFileSync(legacy, 'utf8')), logins); // never written
  assert.equal(JSON.parse(readFileSync(own, 'utf8')).sessions.length, 2);
  // once its own file exists, the legacy file is not read again
  assert.equal(new KeptSessions(own, legacy).all().length, 2);
});

test('an override of the cost cap is kept for a resume', async () => {
  const { d, started } = claudeLike();
  const file = join(stateDir(), 'harness-sessions.json');
  const { ship, harness } = await harnessWith({ ...d, start: (...a: any[]) => {
    const s: any = (d.start as any)(...a); s.overrideCap = () => {}; return s; } } as any, file);
  ship.sendReq('r1', { action: 'start', sid, agentId: 'claude-code', cwd: '/w', opts: '{}' });
  await sleep(60);
  ship.sendReq('r2', { action: 'send', sid, text: '/override-cap' });
  await sleep(60);
  assert.equal(JSON.parse(readFileSync(file, 'utf8')).sessions[0].opts.overrideCap, true);
  assert.equal(started.length, 1);
  await harness.stop(); await ship.close();
});

test('kept sessions are marked idle: on a graceful stop and on the start that resumes them', async () => {
  const { d, started } = claudeLike();
  const file = join(stateDir(), 'sessions.json');
  const a = await harnessWith(d, file);
  a.ship.sendReq('r1', { action: 'start', sid, agentId: 'claude-code', cwd: '/w', opts: '{}' });
  await sleep(80);
  started[0].ev.emit('output', { content: JSON.stringify({ claudeSession: 'cs-9' }) });
  a.ship.sendReq('r2', { action: 'send', sid, text: 'go' });   // a turn in flight
  await sleep(50);
  const marks = (ship: FakeShip) => events(ship).filter(e => e.type === 'output' && e.sid.key === '0v9')
    .map(e => JSON.parse(e.content)).filter(o => typeof o.turn === 'string').map(o => o.turn);
  assert.deepEqual(marks(a.ship), ['working']);
  await a.harness.stop();
  await sleep(30);
  assert.deepEqual(marks(a.ship), ['working', 'idle']);
  await a.ship.close();
  const b = await harnessWith(claudeLike().d, file);
  await sleep(100);
  assert.deepEqual(marks(b.ship), ['idle']);
  await b.harness.stop(); await b.ship.close();
});

// v0.2.16 queue: a harness that died mid-turn (no graceful stop) still
// says idle, on its next start, for every session it kept, so the ship's
// queue is never held by a stale working mark
test('a crash mid-turn: the next start says idle for each kept session', async () => {
  const { d, started } = claudeLike();
  const file = join(stateDir(), 'sessions.json');
  const a = await harnessWith(d, file);
  a.ship.sendReq('r1', { action: 'start', sid, agentId: 'claude-code', cwd: '/w', opts: '{}' });
  await sleep(80);
  started[0].ev.emit('output', { content: JSON.stringify({ claudeSession: 'cs-9' }) });
  a.ship.sendReq('r2', { action: 'send', sid, text: 'go' });
  await sleep(50);
  // no stop: the process is gone as if killed; its state file stays
  const b = await harnessWith(claudeLike().d, file);
  await sleep(100);
  const marks = events(b.ship).filter(e => e.type === 'output' && e.sid.key === '0v9')
    .map(e => JSON.parse(e.content)).filter(o => typeof o.turn === 'string').map(o => o.turn);
  assert.deepEqual(marks, ['idle']);
  await b.harness.stop(); await b.ship.close();
  await a.ship.close();
  // the first harness is still in this process: let it go now, after the
  // check (its own stop would mark the session idle on its own ship)
  await a.harness.stop();
});

test('a resumed session can still be reviewed', async () => {
  const file = join(stateDir(), 'sessions.json');
  writeFileSync(file, JSON.stringify({ sessions: [
    { sid, agentId: 'claude-code', cwd: '/w/p', opts: {}, claudeSession: 'cs-4', inFlight: false },
  ] }));
  const { d } = claudeLike();
  const { ship, harness } = await harnessWith(d, file);
  await sleep(100);
  ship.sendReq('r1', { action: 'send', sid, text: '/review stop' });
  await sleep(100);
  const notes = events(ship).filter(e => e.type === 'output' && e.sid.key === '0v9').map(e => JSON.parse(e.content).note).filter(Boolean);
  assert.ok(!notes.some((n: string) => /only a Claude or Antigravity/.test(n)), notes.join(' | '));
  assert.ok(notes.some((n: string) => /no review is running/.test(n)), notes.join(' | '));
  await harness.stop(); await ship.close();
});

test('a resumed session keeps its title', async () => {
  const { d, started } = claudeLike();
  const file = join(stateDir(), 'sessions.json');
  const a = await harnessWith(d, file);
  a.ship.sendReq('r1', { action: 'start', sid, agentId: 'claude-code', cwd: '/w/p', opts: '{}' });
  await sleep(80);
  started[0].ev.emit('output', { content: JSON.stringify({ sessionTitle: 'csv export bug' }) });
  await sleep(30);
  await crash(a, file);
  const b = await harnessWith(d, file);
  assert.equal(started[1].opts.title, 'csv export bug');
  assert.equal((b.harness as any).row(`${sid.controller}/${sid.key}`)?.title, 'csv export bug');
  await b.harness.stop(); await b.ship.close();
});

// a session at work holds a pausing update; what is sent to an idle one
// meanwhile waits
async function paused(file: string) {
  const { d, started } = claudeLike();
  const h = await harnessWith(d, file);
  const other = { controller: '~zod', key: '0v8' };
  for (const s of [sid, other]) h.ship.sendReq(`s${s.key}`, { action: 'start', sid: s, agentId: 'claude-code', cwd: '/w/p', opts: '{}' });
  await waitFor(() => started.length === 2, 5_000, 'both starts');
  h.ship.sendReq('w', { action: 'send', sid: other, text: 'long job', images: [] });
  await waitFor(() => started.some(r => r.sent.includes('long job')), 5_000, 'the long job');
  (h.harness as any).holdTurns('u', true);
  h.ship.sendReq('q', { action: 'send', sid, text: 'next thing', images: [] });
  h.ship.sendReq('w2', { action: 'send', sid: other, text: 'steer', images: [] });
  await waitFor(() => started.some(r => r.sent.includes('steer'))
    && events(h.ship).some(e => String(e.content).includes('held: the harness')), 5_000, 'the held note');
  const idle = started.find(r => r.sid.key === sid.key)!;
  assert.deepEqual(idle.sent, []);
  assert.deepEqual(started.find(r => r.sid.key === other.key)!.sent, ['long job', 'steer']);
  assert.ok(events(h.ship).some(e => e.sid?.key === sid.key && String(e.content).includes('held: the harness')));
  return { ...h, started, idle };
}

test('a turn held for a restart goes to the resumed session', async () => {
  const file = join(stateDir(), 'sessions.json');
  const a = await paused(file);
  await a.harness.stop(); await a.ship.close();
  assert.deepEqual(a.idle.sent, []);
  const { d, started } = claudeLike();
  const b = await harnessWith(d, file);
  assert.deepEqual(started.find(r => r.sid.key === sid.key)!.sent, ['next thing']);
  assert.ok(!readFileSync(file, 'utf8').includes('next thing'));
  await b.harness.stop(); await b.ship.close();
});

test('a held turn is sent when the update is called off, or the hold runs out', async () => {
  const a = await paused(join(stateDir(), 'sessions.json'));
  (a.harness as any).holdTurns('u', false);
  assert.deepEqual(a.idle.sent, ['next thing']);
  // turn over: idle again, and held by a second update whose hold expires
  a.harness.holdMs = 40;
  (a.harness as any).sessions.get('~zod/0v9').turns.mark = 'idle';
  (a.harness as any).holdTurns('u2', true);
  a.ship.sendReq('q2', { action: 'send', sid, text: 'third', images: [] });
  await sleep(20);
  assert.deepEqual(a.idle.sent, ['next thing']);
  await sleep(60);
  assert.deepEqual(a.idle.sent, ['next thing', 'third']);
  await a.harness.stop(); await a.ship.close();
});
