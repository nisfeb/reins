import test from 'node:test';
import { EventEmitter } from 'node:events';
import { writeFileSync, existsSync } from 'node:fs';
import { join } from 'node:path';
import assert from 'node:assert/strict';
import { setTimeout as sleep } from 'node:timers/promises';
import { FakeShip } from './fake-ship.js';
import { waitFor } from './wait.js';
import { Harness } from '../src/harness.js';
import { EchoDriver } from '../src/drivers/echo.js';
import type { Driver } from '../src/driver.js';

const sid = { controller: '~zod', key: '0v9' };

async function setup() {
  const ship = new FakeShip();
  await ship.listen();
  const harness = new Harness(ship.sockPath, [new EchoDriver()], { reconnectMs: 50 });
  await harness.start();
  await hello(ship);
  return { ship, harness };
}
function events(ship: FakeShip): any[] {
  return ship.received.filter((m: any) => 'event' in m).map((m: any) => m.event);
}
const hello = (ship: FakeShip) => waitFor(() => events(ship).some(e => e.type === 'hello'), 5_000, 'hello');
const has = (ship: FakeShip, f: (e: any) => boolean, what?: string) => waitFor(() => events(ship).some(f), 5_000, what);
const running = (ship: FakeShip, key = sid.key) => has(ship, e => e.type === 'status' && e.status === 'running' && e.sid.key === key, `${key} running`);
const errored = (ship: FakeShip, reqId: string) => has(ship, e => e.type === 'error' && e.reqId === reqId, `error ${reqId}`);

test('sends hello with echo inventory on connect', async () => {
  const { ship, harness } = await setup();
  const hello = events(ship).find(e => e.type === 'hello');
  assert.ok(hello);
  assert.deepEqual(hello.drivers, ['echo']);
  assert.equal(hello.agents[0].id, 'echo');
  assert.deepEqual(hello.live, []);
  assert.ok(events(ship).some(e => e.type === 'report' && e.kind === 'machine'));
  await harness.stop(); await ship.close();
});

test('start → status running; send → output; kill → killed and removed from live', async () => {
  const { ship, harness } = await setup();
  ship.sendReq('r1', { action: 'start', sid, agentId: 'echo', cwd: '/tmp', opts: '{}' });
  await running(ship);
  ship.sendReq('r2', { action: 'send', sid, text: 'yo' });
  await has(ship, e => e.type === 'output' && e.content.includes('echo: yo'));
  ship.sendReq('r3', { action: 'kill', sid });
  await has(ship, e => e.type === 'status' && e.status === 'killed');
  assert.deepEqual(harness.liveSids(), []);
  await harness.stop(); await ship.close();
});

test('unknown agentId / unknown sid / duplicate start → error events', async () => {
  const { ship, harness } = await setup();
  ship.sendReq('rA', { action: 'start', sid, agentId: 'nope', cwd: '', opts: '{}' });
  ship.sendReq('rB', { action: 'send', sid: { controller: '~zod', key: '0v77' }, text: 'x' });
  await errored(ship, 'rA'); await errored(ship, 'rB');
  ship.sendReq('rC', { action: 'start', sid, agentId: 'echo', cwd: '/tmp', opts: '{}' });
  await running(ship);
  ship.sendReq('rD', { action: 'start', sid, agentId: 'echo', cwd: '/tmp', opts: '{}' });  // same sid again
  await errored(ship, 'rD');
  const errs = events(ship).filter(e => e.type === 'error');
  assert.ok(errs.some(e => e.reqId === 'rA'));
  assert.ok(errs.some(e => e.reqId === 'rB'));
  assert.ok(errs.some(e => e.reqId === 'rD' && e.msg.includes('duplicate session')));
  // each names the session it concerns
  assert.deepEqual(errs.find(e => e.reqId === 'rA').sid, sid);
  assert.deepEqual(errs.find(e => e.reqId === 'rB').sid, { controller: '~zod', key: '0v77' });
  assert.deepEqual(errs.find(e => e.reqId === 'rD').sid, sid);
  await harness.stop(); await ship.close();
});

test('driver start() throw → error event; daemon answers the next request', async () => {
  const ship = new FakeShip();
  await ship.listen();
  const bad: Driver = {
    type: 'bad',
    discover: () => Promise.resolve([{ id: 'bad', type: 'bad', name: 'Bad Agent', meta: '{}' }]),
    start: () => { throw new Error('boom'); },
  };
  const harness = new Harness(ship.sockPath, [new EchoDriver(), bad], { reconnectMs: 50 });
  await harness.start();
  await hello(ship);
  ship.sendReq('rX', { action: 'start', sid, agentId: 'bad', cwd: '', opts: '{}' });
  await errored(ship, 'rX');
  assert.ok(events(ship).some(e => e.type === 'error' && e.reqId === 'rX' && e.sid?.key === sid.key));
  // daemon still alive: a subsequent request is served
  ship.sendReq('rY', { action: 'start', sid, agentId: 'echo', cwd: '/tmp', opts: '{}' });
  await running(ship);
  await harness.stop(); await ship.close();
});

test('permission relay e2e: request fields reach the ship; verdict relays back', async () => {
  const { ship, harness } = await setup();
  ship.sendReq('r1', { action: 'start', sid, agentId: 'echo', cwd: '/tmp', opts: '{}' });
  await running(ship);
  ship.sendReq('r2', { action: 'send', sid, text: 'please permit this' });
  await has(ship, e => e.type === 'permission-request');
  const perm = events(ship).find(e => e.type === 'permission-request');
  assert.deepEqual(perm, {
    type: 'permission-request', sid, reqId: 'perm-1', tool: 'dangerous-tool', input: '{"arg":1}',
  });
  ship.sendReq('r3', { action: 'permission', sid, reqId: 'perm-1', verdict: 'allow' });
  await has(ship, e => e.type === 'output' && e.content.includes('permission allow received'));
  await harness.stop(); await ship.close();
});

test('turn end in a git cwd reports git state on a status event (F2)', async () => {
  const { execFileSync } = await import('node:child_process');
  const { mkdtempSync, writeFileSync, rmSync } = await import('node:fs');
  const { tmpdir } = await import('node:os');
  const dir = mkdtempSync(join(tmpdir(), 'reins-harness-git-'));
  const g = (...a: string[]) => execFileSync('git', ['-C', dir, ...a], { encoding: 'utf8' });
  g('init', '-q', '-b', 'main'); g('config', 'user.email', 't@e.com'); g('config', 'user.name', 't');
  writeFileSync(join(dir, 'a.txt'), 'one\n'); g('add', '.'); g('commit', '-q', '-m', 'first');
  const { ship, harness } = await setup();
  try {
    ship.sendReq('r1', { action: 'start', sid, agentId: 'echo', cwd: dir, opts: '{}' });
    await waitFor(() => harness.gitStartOf(sid), 5_000, 'the start snapshot');
    // dirty the tree, then end a turn: the git status event should carry it
    writeFileSync(join(dir, 'b.txt'), 'two\n');
    ship.sendReq('r2', { action: 'send', sid, text: 'yo' });
    await has(ship, e => e.type === 'status' && e.detail === 'git' && e.git, 'the git status');
    const git = events(ship).find(e => e.type === 'status' && e.detail === 'git' && e.git);
    assert.ok(git, 'a status event carries the git field');
    assert.equal(git.git.branch, 'main');
    assert.equal(git.git.dirty, 1);
    assert.equal(git.git.commits, 0);
    assert.equal(git.git.ahead, 0);
  } finally {
    await harness.stop(); await ship.close();
    rmSync(dir, { recursive: true, force: true });
  }
});

test('turn end in a non-git cwd emits no git status event (F2)', async () => {
  const { mkdtempSync, rmSync } = await import('node:fs');
  const { tmpdir } = await import('node:os');
  const dir = mkdtempSync(join(tmpdir(), 'reins-harness-nogit-'));
  const { ship, harness } = await setup();
  try {
    ship.sendReq('r1', { action: 'start', sid, agentId: 'echo', cwd: dir, opts: '{}' });
    await running(ship);
    ship.sendReq('r2', { action: 'send', sid, text: 'yo' });
    await has(ship, e => e.type === 'status' && e.detail === 'turn done');
    await sleep(200);   // a git report would follow the turn's end
    assert.ok(!events(ship).some(e => e.type === 'status' && e.detail === 'git'),
      'no git status event for a non-git cwd');
    // the ordinary turn-end status still goes out
    assert.ok(events(ship).some(e => e.type === 'status' && e.detail === 'turn done'));
  } finally {
    await harness.stop(); await ship.close();
    rmSync(dir, { recursive: true, force: true });
  }
});

test('hello after reconnect lists live sessions', async () => {
  const { ship, harness } = await setup();
  ship.sendReq('r1', { action: 'start', sid, agentId: 'echo', cwd: '/tmp', opts: '{}' });
  await waitFor(() => harness.liveSids().length === 1);
  ship.dropConnection();
  await waitFor(() => events(ship).filter(e => e.type === 'hello').length >= 2, 5_000, 'a second hello');   // client reconnects
  const hellos = events(ship).filter(e => e.type === 'hello');
  assert.ok(hellos.length >= 2);
  assert.deepEqual(hellos.at(-1).live, [sid]);
  await harness.stop(); await ship.close();
});

import { stub } from './fleet-stub.js';
import { loadConfig } from '../src/config.js';
import { mkdtempSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { loadTokens, storeToken } from '../src/tokens.js';

// a fast login verifier stub: stores a token that works (as the real one
// does) and returns a fixed verdict, so the test never runs the bundled binary
function fakeLogin(ok: boolean) {
  return async (account: string, token: string, _configDir: string, o: any) => {
    if (ok) storeToken(account, token, o.path);
    return { account, loggedIn: ok, detail: ok ? 'logged in' : 'still logged out' };
  };
}

test('a login request stores the account token (0600) and reports a login result', async () => {
  const cfgDir = mkdtempSync(join(tmpdir(), 'reins-h-login-'));
  const cfgPath = join(cfgDir, 'harness.json');
  const cfg = { ...loadConfig('/nonexistent'), accounts: [{ id: 'work', configDir: cfgDir }] };
  const ship = new FakeShip();
  await ship.listen();
  const harness = new Harness(ship.sockPath, [new EchoDriver()], { reconnectMs: 50, cfg, cfgPath, loginFn: fakeLogin(true) });
  await harness.start();
  await hello(ship);
  ship.sendReq('r1', { action: 'login', account: 'work', token: '  sk-ant-oat-secret\n' } as any);
  await has(ship, e => e.type === 'report' && e.kind === 'login');
  // the token landed in account-tokens.json beside harness.json
  assert.deepEqual(loadTokens(join(cfgDir, 'account-tokens.json')), { work: 'sk-ant-oat-secret' });
  // a login report came back, naming the account, with the verdict
  const rep = events(ship).find(e => e.type === 'report' && e.kind === 'login');
  assert.ok(rep, 'a login report was emitted');
  assert.equal(rep.body.account, 'work');
  assert.equal(rep.body.loggedIn, true);
  // the report body never carries the token
  assert.equal(JSON.stringify(rep.body).includes('sk-ant-oat-secret'), false);
  await harness.stop(); await ship.close();
});

test('a login token with a control character inside is refused before any check, never echoed', async () => {
  const cfgDir = mkdtempSync(join(tmpdir(), 'reins-h-login3-'));
  const cfgPath = join(cfgDir, 'harness.json');
  const cfg = { ...loadConfig('/nonexistent'), accounts: [{ id: 'work', configDir: cfgDir }] };
  const ship = new FakeShip();
  await ship.listen();
  let checked = 0;
  const loginFn = async (account: string) => { checked++; return { account, loggedIn: true, detail: 'logged in' }; };
  const harness = new Harness(ship.sockPath, [new EchoDriver()], { reconnectMs: 50, cfg, cfgPath, loginFn });
  await harness.start();
  await hello(ship);
  ship.sendReq('r1', { action: 'login', account: 'work', token: 'FAKEabc\rdef\n' } as any);
  await has(ship, e => e.type === 'report' && e.kind === 'login');
  const rep = events(ship).find(e => e.type === 'report' && e.kind === 'login');
  assert.ok(rep);
  assert.equal(rep.body.loggedIn, false);
  assert.match(rep.body.detail, /control characters.*not stored/);
  assert.equal(checked, 0);
  const text = JSON.stringify(rep.body);
  assert.equal(text.includes('FAKEabc'), false);
  assert.equal(text.includes('def'), false);
  assert.deepEqual(loadTokens(join(cfgDir, 'account-tokens.json')), {});
  await harness.stop(); await ship.close();
});

test('a login for an unknown account reports logged out and stores nothing', async () => {
  const cfgDir = mkdtempSync(join(tmpdir(), 'reins-h-login2-'));
  const cfgPath = join(cfgDir, 'harness.json');
  const cfg = { ...loadConfig('/nonexistent'), accounts: [{ id: 'work', configDir: cfgDir }] };
  const ship = new FakeShip();
  await ship.listen();
  // loginFn would never be reached for an unknown account; still inject it
  const harness = new Harness(ship.sockPath, [new EchoDriver()], { reconnectMs: 50, cfg, cfgPath, loginFn: fakeLogin(true) });
  await harness.start();
  await hello(ship);
  ship.sendReq('r1', { action: 'login', account: 'ghost', token: 'sk' } as any);
  await has(ship, e => e.type === 'report' && e.kind === 'login');
  const rep = events(ship).find(e => e.type === 'report' && e.kind === 'login');
  assert.ok(rep);
  assert.equal(rep.body.loggedIn, false);
  assert.deepEqual(loadTokens(join(cfgDir, 'account-tokens.json')), {});
  await harness.stop(); await ship.close();
});

test('a project with a fleet set gets a claim, a note, and a release', async () => {
  const s = stub();
  const cfg = { ...loadConfig('/nonexistent'), fleet: { bin: s.bin, sets: { 'personal/reins': 'reins' } } };
  process.env.FLEET_HOME = s.home;
  const ship = new FakeShip();
  await ship.listen();
  const harness = new Harness(ship.sockPath, [new EchoDriver()], { reconnectMs: 50, cfg });
  await harness.start();
  await hello(ship);
  ship.sendReq('r1', { action: 'start', sid, agentId: 'echo', cwd: '/tmp', opts: '{"project":"personal/reins"}' });
  ship.sendReq('r2', { action: 'send', sid, text: 'yo' });
  await has(ship, e => e.type === 'output' && e.content.includes('echo: yo'), 'the echo');
  const outs = events(ship).filter(e => e.type === 'output').map(e => e.content);
  const note = outs.findIndex(c => c.includes('fleet set reins:'));
  const echo = outs.findIndex(c => c.includes('echo: yo'));
  assert.ok(note >= 0 && echo > note);
  ship.sendReq('r3', { action: 'kill', sid });
  await waitFor(() => s.log().at(-1) === 'release reins', 5_000, 'the release');
  delete process.env.FLEET_HOME;
  await harness.stop(); await ship.close();
});

async function fleetSetup(drivers: Driver[], o: Parameters<typeof stub>[0] = {}) {
  const s = stub(o);
  const cfg = { ...loadConfig('/nonexistent'), fleet: { bin: s.bin, sets: { 'personal/reins': 'reins' } } };
  process.env.FLEET_HOME = s.home;
  const ship = new FakeShip();
  await ship.listen();
  const harness = new Harness(ship.sockPath, drivers, { reconnectMs: 50, cfg, pier: '/piers/zod' });
  await harness.start();
  await hello(ship);
  return { s, ship, harness, done: async () => { delete process.env.FLEET_HOME; await harness.stop(); await ship.close(); } };
}
const fleetStart = { action: 'start', sid, agentId: 'echo', cwd: '/tmp', opts: '{"project":"personal/reins"}' };

function recorder(behave: (events: EventEmitter) => void = () => {}) {
  const seen: any[] = [];
  const d: Driver = {
    type: 'echo',
    discover: async () => [{ id: 'echo', type: 'echo', name: 'Rec', meta: '{}' }],
    start: (_sid, _a, _c, opts) => {
      seen.push(JSON.parse(opts));
      const events = new EventEmitter();
      queueMicrotask(() => behave(events));
      return { events, send() {}, answerPermission() {}, kill() {} };
    },
  };
  return { d, seen };
}

test('driver gets FLEET_WHO and the fleet note as preamble', async () => {
  const r = recorder();
  const f = await fleetSetup([r.d]);
  f.ship.sendReq('r1', fleetStart);
  await waitFor(() => r.seen.length > 0, 5_000, 'the start');
  assert.equal(r.seen[0].env.FLEET_WHO, 'reins-zod-9');
  assert.match(r.seen[0].preamble, /fleet set reins:/);
  await f.done();
});

test('a busy set still starts the session with the busy note and no release', async () => {
  const r = recorder();
  const f = await fleetSetup([r.d], { busy: true });
  f.ship.sendReq('r1', fleetStart);
  await waitFor(() => r.seen.length > 0 && events(f.ship).some(e => e.type === 'output'), 5_000, 'the start');
  const outs = events(f.ship).filter(e => e.type === 'output').map(e => e.content);
  assert.match(outs[0], /busy/);
  assert.deepEqual(r.seen[0].env, {});
  assert.ok(!f.s.log().some(l => l.startsWith('release')));
  await f.done();
});

test('kill while prepare runs releases the claim afterwards, never starting the agent', async () => {
  const r = recorder();
  const f = await fleetSetup([r.d], { claimDelay: 0.3 });
  f.ship.sendReq('r1', fleetStart);
  f.ship.sendReq('r2', { action: 'kill', sid });   // after the start, while its claim is prepared
  await waitFor(() => f.s.log().at(-1) === 'release reins', 5_000, 'the release');
  assert.equal(r.seen.length, 0);
  await f.done();
});

test('start releases our own stale claims, not another harness\'s', async () => {
  const s = stub();
  writeFileSync(join(s.home, 'claims', 'reins'), 'reins-zod-old\n');
  writeFileSync(join(s.home, 'claims', 'mud'), 'reins-tyr-live\n');
  const cfg = { ...loadConfig('/nonexistent'), fleet: { bin: s.bin, sets: { 'personal/reins': 'reins', 'p/mud': 'mud' } } };
  process.env.FLEET_HOME = s.home;
  const ship = new FakeShip();
  await ship.listen();
  const harness = new Harness(ship.sockPath, [new EchoDriver()], { reconnectMs: 50, cfg, pier: '/piers/zod' });
  await harness.start();
  assert.ok(!existsSync(join(s.home, 'claims', 'reins')));
  assert.ok(existsSync(join(s.home, 'claims', 'mud')));
  delete process.env.FLEET_HOME;
  await harness.stop(); await ship.close();
});

test('a driver whose start throws fails the session and releases the claim', async () => {
  const d: Driver = { type: 'echo', discover: async () => [{ id: 'echo', type: 'echo', name: 'X', meta: '{}' }],
    start: () => { throw new Error('kaboom'); } };
  const f = await fleetSetup([d]);
  f.ship.sendReq('r1', fleetStart);
  await has(f.ship, e => e.type === 'status' && e.status === 'failed');
  await waitFor(() => f.s.log().at(-1) === 'release reins', 5_000, 'the release');
  await f.done();
});

test('two terminal statuses release once', async () => {
  const r = recorder(ev => { ev.emit('status', { status: 'done', detail: '' }); ev.emit('status', { status: 'killed', detail: '' }); });
  const f = await fleetSetup([r.d]);
  f.ship.sendReq('r1', fleetStart);
  await waitFor(() => f.s.log().some(l => l.startsWith('release')), 5_000, 'the release');
  await sleep(200);   // no second one follows
  assert.equal(f.s.log().filter(l => l.startsWith('release')).length, 1);
  await f.done();
});

test('non-object opts JSON is treated as empty', async () => {
  const f = await fleetSetup([new EchoDriver()]);
  f.ship.sendReq('r1', { ...fleetStart, opts: 'null' });
  await has(f.ship, e => e.type === 'status' && e.status === 'running');
  await f.done();
});

test('mode → setMode on the session; no setMode → a note; unknown sid → error', async () => {
  const ship = new FakeShip();
  await ship.listen();
  const modes: string[] = [];
  const moded: Driver = {
    type: 'moded',
    discover: () => Promise.resolve([{ id: 'moded', type: 'moded', name: 'Moded', meta: '{}' }]),
    start: () => ({ events: new EventEmitter(), send() {}, answerPermission() {}, kill() {},
      setMode: (m: string) => { modes.push(m); } }),
  };
  const harness = new Harness(ship.sockPath, [new EchoDriver(), moded], { reconnectMs: 50 });
  await harness.start();
  await hello(ship);
  const other = { controller: '~zod', key: '0v10' };
  ship.sendReq('m1', { action: 'start', sid, agentId: 'moded', cwd: '/tmp', opts: '{}' });
  ship.sendReq('m2', { action: 'start', sid: other, agentId: 'echo', cwd: '/tmp', opts: '{}' });
  await waitFor(() => harness.liveSids().length === 2);
  ship.sendReq('m3', { action: 'mode', sid, mode: 'plan' });
  await waitFor(() => modes.length > 0);
  assert.deepEqual(modes, ['plan']);
  ship.sendReq('m4', { action: 'mode', sid: { controller: '~zod', key: '0v77' }, mode: 'plan' });
  await errored(ship, 'm4');
  await harness.stop(); await ship.close();

  // a session without setMode: the harness answers with a note
  const ship2 = new FakeShip();
  await ship2.listen();
  const plain: Driver = {
    type: 'plain',
    discover: () => Promise.resolve([{ id: 'plain', type: 'plain', name: 'Plain', meta: '{}' }]),
    start: () => ({ events: new EventEmitter(), send() {}, answerPermission() {}, kill() {} }),
  };
  const h2 = new Harness(ship2.sockPath, [plain], { reconnectMs: 50 });
  await h2.start();
  await hello(ship2);
  ship2.sendReq('p1', { action: 'start', sid, agentId: 'plain', cwd: '/tmp', opts: '{}' });
  await waitFor(() => h2.liveSids().length === 1);
  ship2.sendReq('p2', { action: 'mode', sid, mode: 'auto' });
  await has(ship2, e => e.type === 'output' && e.sid.key === '0v9'
    && e.content === JSON.stringify({ text: 'this agent has no permission modes' }));
  await h2.stop(); await ship2.close();
});

test('model (protocol 13) → setModel on the session, no user turn; no setModel → a note', async () => {
  const ship = new FakeShip();
  await ship.listen();
  const models: string[] = [], sent: string[] = [];
  const modeled: Driver = {
    type: 'modeled',
    discover: () => Promise.resolve([{ id: 'modeled', type: 'modeled', name: 'Modeled', meta: '{}' }]),
    start: () => ({ events: new EventEmitter(), send(t: string) { sent.push(t); }, answerPermission() {}, kill() {},
      setModel: (m: string) => { models.push(m); } }),
  };
  const plain: Driver = {
    type: 'plain',
    discover: () => Promise.resolve([{ id: 'plain', type: 'plain', name: 'Plain', meta: '{}' }]),
    start: () => ({ events: new EventEmitter(), send() {}, answerPermission() {}, kill() {} }),
  };
  const harness = new Harness(ship.sockPath, [modeled, plain], { reconnectMs: 50 });
  await harness.start();
  await hello(ship);
  const other = { controller: '~zod', key: '0v11' };
  ship.sendReq('s1', { action: 'start', sid, agentId: 'modeled', cwd: '/tmp', opts: '{}' });
  ship.sendReq('s2', { action: 'start', sid: other, agentId: 'plain', cwd: '/tmp', opts: '{}' });
  await waitFor(() => harness.liveSids().length === 2);
  ship.sendReq('m1', { action: 'model', sid, model: 'opus' });
  await waitFor(() => models.length > 0);
  assert.deepEqual(models, ['opus']);
  assert.deepEqual(sent, []);   // a switch, not a turn
  ship.sendReq('m2', { action: 'model', sid: other, model: 'opus' });
  ship.sendReq('m3', { action: 'model', sid: { controller: '~zod', key: '0v77' }, model: 'opus' });
  await has(ship, e => e.type === 'output' && e.sid.key === '0v11' && e.content.includes('model'));
  await errored(ship, 'm3');
  await harness.stop(); await ship.close();
});

test('a "/model x" turn switches the model; without setModel it gets a note', async () => {
  const ship = new FakeShip();
  await ship.listen();
  const models: string[] = [];
  const sent: string[] = [];
  const modelled: Driver = {
    type: 'modelled',
    discover: () => Promise.resolve([{ id: 'modelled', type: 'modelled', name: 'M', meta: '{}' },
      { id: 'plain', type: 'modelled', name: 'P', meta: '{}' }]),
    start: (_s, agentId) => ({ events: new EventEmitter(), send(t: string) { sent.push(t); }, answerPermission() {}, kill() {},
      ...(agentId === 'modelled' ? { setModel: (m: string) => { models.push(m); } } : {}) }),
  };
  const harness = new Harness(ship.sockPath, [modelled], { reconnectMs: 50 });
  await harness.start();
  await hello(ship);
  const other = { controller: '~zod', key: '0v10' };
  ship.sendReq('a', { action: 'start', sid, agentId: 'modelled', cwd: '/tmp', opts: '{}' });
  ship.sendReq('b', { action: 'start', sid: other, agentId: 'plain', cwd: '/tmp', opts: '{}' });
  await waitFor(() => harness.liveSids().length === 2);
  ship.sendReq('c', { action: 'send', sid, text: '/model sonnet' });
  ship.sendReq('d', { action: 'send', sid, text: '/models are cool' });
  ship.sendReq('e', { action: 'send', sid: other, text: '/model opus' });
  await has(ship, e => e.type === 'output' && e.sid.key === '0v10');
  assert.deepEqual(models, ['sonnet']);
  assert.deepEqual(sent, ['/models are cool']);
  assert.ok(events(ship).some(e => e.type === 'output' && e.sid.key === '0v10'
    && e.content === JSON.stringify({ text: 'this agent cannot switch models' })));
  await harness.stop(); await ship.close();
});

test('a fleet session passes /model through, even before the driver session exists', async () => {
  const models: string[] = [];
  const d: Driver = { type: 'echo', discover: async () => [{ id: 'echo', type: 'echo', name: 'M', meta: '{}' }],
    start: () => ({ events: new EventEmitter(), send() {}, answerPermission() {}, kill() {},
      setModel: (m: string) => { models.push(m); } }) };
  const f = await fleetSetup([d], { claimDelay: 0.3 });
  f.ship.sendReq('r1', fleetStart);
  f.ship.sendReq('r2', { action: 'send', sid, text: '/model haiku' });   // prepare still running
  await waitFor(() => models.length === 1, 5_000, 'the queued switch');
  f.ship.sendReq('r3', { action: 'send', sid, text: '/model opus' });
  await waitFor(() => models.length === 2);
  assert.deepEqual(models, ['haiku', 'opus']);
  await f.done();
});

test('/model takes only known aliases or claude-* ids, trimmed; others get a note', async () => {
  const ship = new FakeShip();
  await ship.listen();
  const models: string[] = [];
  const sent: string[] = [];
  const d: Driver = { type: 'm', discover: async () => [{ id: 'm', type: 'm', name: 'M', meta: '{}' }],
    start: () => ({ events: new EventEmitter(), send(t: string) { sent.push(t); }, answerPermission() {}, kill() {},
      setModel: (m: string) => { models.push(m); } }) };
  const harness = new Harness(ship.sockPath, [d], { reconnectMs: 50 });
  await harness.start();
  await hello(ship);
  ship.sendReq('a', { action: 'start', sid, agentId: 'm', cwd: '/tmp', opts: '{}' });
  await waitFor(() => harness.liveSids().length === 1);
  for (const [i, t] of ['  /model sonnet ', '/model claude-opus-4-1-20250805', '/model default',
    '/model gpt-5', '/model ../../etc'].entries()) ship.sendReq(`s${i}`, { action: 'send', sid, text: t });
  await waitFor(() => models.length === 3
    && events(ship).filter(e => e.type === 'output' && e.content.includes('unknown model')).length === 2);
  assert.deepEqual(models, ['sonnet', 'claude-opus-4-1-20250805', 'default']);
  assert.deepEqual(sent, []);
  const notes = events(ship).filter(e => e.type === 'output' && e.content.includes('unknown model'));
  assert.equal(notes.length, 2);
  await harness.stop(); await ship.close();
});

test('"/override-cap" goes to the session, and a fresh inventory goes out on request', async () => {
  const ship = new FakeShip();
  await ship.listen();
  let overrides = 0;
  const sent: string[] = [];
  let meta = '{"caps":1}';
  const d: Driver = { type: 'm', discover: async () => [{ id: 'm', type: 'm', name: 'M', meta }],
    start: () => ({ events: new EventEmitter(), send(t: string) { sent.push(t); }, answerPermission() {}, kill() {},
      overrideCap: () => { overrides++; } }) };
  const harness = new Harness(ship.sockPath, [d], { reconnectMs: 50 });
  await harness.start();
  await hello(ship);
  ship.sendReq('a', { action: 'start', sid, agentId: 'm', cwd: '/tmp', opts: '{}' });
  await waitFor(() => harness.liveSids().length === 1);
  ship.sendReq('b', { action: 'send', sid, text: '  /override-cap ' });
  await waitFor(() => overrides > 0);
  assert.equal(overrides, 1);
  assert.deepEqual(sent, []);
  meta = '{"caps":2}';
  await harness.refreshInventory();
  await has(ship, e => e.type === 'inventory');
  const inv = events(ship).filter(e => e.type === 'inventory').at(-1);
  assert.equal(inv.agents[0].meta, '{"caps":2}');
  await harness.stop(); await ship.close();
});

test('ending a session removes the clean merged worktrees made while it ran', async () => {
  const { mkdtempSync } = await import('node:fs');
  const { tmpdir } = await import('node:os');
  const { execFileSync } = await import('node:child_process');
  const env = { ...process.env, GIT_AUTHOR_NAME: 't', GIT_AUTHOR_EMAIL: 't@t', GIT_COMMITTER_NAME: 't', GIT_COMMITTER_EMAIL: 't@t' };
  const git = (dir: string, ...a: string[]) => execFileSync('git', ['-C', dir, ...a], { env, encoding: 'utf8' });
  const base = mkdtempSync(join(tmpdir(), 'reins-wt-'));
  const main = join(base, 'main');
  execFileSync('git', ['init', '-q', '-b', 'master', main]);
  writeFileSync(join(main, 'a'), '1\n'); git(main, 'add', '.'); git(main, 'commit', '-q', '-m', 'a');
  const there = join(base, 'there');
  git(main, 'worktree', 'add', '-q', '-b', 'there', there);   // before the session: stays

  const ship = new FakeShip();
  await ship.listen();
  // counts the worktree lists done: one at each start, one at each reap
  const { runFile } = await import('../src/reports.js');
  let listed = 0;
  const run: typeof runFile = async (cmd, args, o) => {
    const r = await runFile(cmd, args, o);
    if (args.includes('worktree') && args.includes('list')) listed++;
    return r;
  };
  const harness = new Harness(ship.sockPath, [new EchoDriver()], { reconnectMs: 50, worktrees: { cwds: () => [], run } });
  await harness.start();
  await hello(ship);
  ship.sendReq('r1', { action: 'start', sid, agentId: 'echo', cwd: main, opts: '{}' });
  await waitFor(() => listed === 1, 5_000, 'the start list');
  const made = join(base, 'made');
  git(main, 'worktree', 'add', '-q', '-b', 'made', made);
  ship.sendReq('r2', { action: 'kill', sid });
  await waitFor(() => !existsSync(made), 5_000, 'the reap');
  assert.ok(existsSync(there));

  // two sessions in the repo: ending the first keeps what the second,
  // started later, may have made; ending the second then takes it
  const one = { controller: '~zod', key: '0vwt1' }, two = { controller: '~zod', key: '0vwt2' };
  ship.sendReq('r3', { action: 'start', sid: one, agentId: 'echo', cwd: main, opts: '{}' });
  await waitFor(() => listed === 3, 5_000, 'the first start list');
  ship.sendReq('r4', { action: 'start', sid: two, agentId: 'echo', cwd: main, opts: '{}' });
  await waitFor(() => listed === 4, 5_000, 'the second start list');
  const theirs = join(base, 'theirs');
  git(main, 'worktree', 'add', '-q', '-b', 'theirs', theirs);
  ship.sendReq('r5', { action: 'kill', sid: one });
  await waitFor(() => listed === 5, 5_000, 'the first reap');
  await sleep(100);   // the reap decides with no more git
  assert.ok(existsSync(theirs));
  ship.sendReq('r6', { action: 'kill', sid: two });
  await waitFor(() => !existsSync(theirs), 5_000, 'the second reap');
  assert.ok(existsSync(there));
  await harness.stop(); await ship.close();
});

test('session ends rescan projects once, and only for agents; a pseudo-agent gets no turns or git snapshot', async () => {
  const { ChangesDriver } = await import('../src/changes.js');
  const { mkdtempSync } = await import('node:fs');
  const { tmpdir } = await import('node:os');
  const { execFileSync } = await import('node:child_process');
  const repo = mkdtempSync(join(tmpdir(), 'reins-pseudo-'));
  execFileSync('git', ['-C', repo, '-c', 'user.name=T', '-c', 'user.email=t@x', 'init', '-q']);
  execFileSync('git', ['-C', repo, '-c', 'user.name=T', '-c', 'user.email=t@x', 'commit', '-q', '--allow-empty', '-m', 'a']);
  const ship = new FakeShip();
  await ship.listen();
  const harness = new Harness(ship.sockPath, [new EchoDriver(), new ChangesDriver()], { reconnectMs: 50, projectsSoonMs: 100 });
  await harness.start();
  await hello(ship);
  const projects = () => events(ship).filter(e => e.type === 'report' && e.kind === 'projects').length;
  await waitFor(() => projects() > 0, 10_000, 'the first projects report');   // the hello's own
  const before = projects();
  // a changes look that waits on nothing: no turns, no git start, and its end rescans nothing
  const look = { controller: '~zod', key: '0vlook' };
  ship.sendReq('r1', { action: 'start', sid: look, agentId: 'changes', cwd: repo, opts: JSON.stringify({ action: 'list', count: 1 }) });
  await has(ship, e => e.type === 'status' && e.sid.key === look.key && e.status === 'done', 'the look');
  await sleep(250);   // past projectsSoonMs: no rescan came
  assert.equal(harness.gitStartOf(look), undefined);
  assert.equal(projects(), before);
  // three agents ending together: one rescan
  const keys = ['0va', '0vb', '0vc'].map(key => ({ controller: '~zod', key }));
  keys.forEach((k, i) => ship.sendReq(`s${i}`, { action: 'start', sid: k, agentId: 'echo', cwd: repo, opts: '{}' }));
  await waitFor(() => keys.every(k => harness.gitStartOf(k)), 5_000, 'the start snapshots');
  keys.forEach((k, i) => ship.sendReq(`k${i}`, { action: 'kill', sid: k }));
  await waitFor(() => projects() > before, 10_000, 'the rescan');
  await sleep(250);   // past projectsSoonMs: no second one
  assert.equal(projects(), before + 1);
  await harness.stop(); await ship.close();
});

test('a git report that lands after its session ended is dropped, not sent as running', async () => {
  let release!: () => void;
  const gate = new Promise<void>(r => { release = r; });
  const asked: string[] = [];
  const gitRun = async (_cmd: string, args: string[]) => {
    const sub = args.slice(args.indexOf('-C') + 2).join(' ');
    asked.push(sub);
    if (sub === 'rev-parse HEAD') return { stdout: 'a'.repeat(40) + '\n' };
    if (sub === 'rev-parse --abbrev-ref HEAD') return { stdout: 'main\n' };
    if (sub.startsWith('status')) { await gate; return { stdout: '' }; }
    throw new Error('no upstream');
  };
  let ev!: EventEmitter;
  const d: Driver = { type: 'g', discover: async () => [{ id: 'g', type: 'g', name: 'G', meta: '{}' }],
    start: () => { ev = new EventEmitter(); return { events: ev, send() {}, answerPermission() {}, kill() {} }; } };
  const ship = new FakeShip();
  await ship.listen();
  const harness = new Harness(ship.sockPath, [d], { reconnectMs: 50, gitRun });
  try {
    await harness.start();
    await waitFor(() => events(ship).some(e => e.type === 'hello'));
    ship.sendReq('r1', { action: 'start', sid, agentId: 'g', cwd: '/repo', opts: '{}' });
    await waitFor(() => ev && harness.gitStartOf(sid));
    ev.emit('status', { status: 'running', detail: 'turn done' });
    await waitFor(() => asked.some(a => a.startsWith('status')), 5_000, 'git status');
    ev.emit('status', { status: 'done', detail: 'ended' });
    await waitFor(() => events(ship).some(e => e.type === 'status' && e.status === 'done'));
    release();
    await sleep(100);
    assert.ok(!events(ship).some(e => e.type === 'status' && e.detail === 'git'),
      'no running git status after the terminal one');
  } finally { release(); await harness.stop(); await ship.close(); }
});

test('a login stored beside a custom harness.json is the token sessions and login checks read', async () => {
  const { ClaudeCodeDriver } = await import('../src/drivers/claude-code.js');
  const { tokensBeside, tokenPath } = await import('../src/tokens.js');
  const cfgDir = mkdtempSync(join(tmpdir(), 'reins-h-tokpath-'));
  const cfgPath = join(cfgDir, 'custom.json');
  assert.notEqual(tokenPath(cfgPath), tokenPath());
  const accounts = [{ id: 'work', configDir: cfgDir }];
  const cfg = { ...loadConfig('/nonexistent'), accounts };
  const looked: Array<string | undefined> = [];
  const claude = new ClaudeCodeDriver(accounts, (() => {}) as any, null, tokensBeside(cfgPath),
    async (_dir, token) => { looked.push(token); return { loggedIn: !!token, email: null }; });
  const ship = new FakeShip();
  await ship.listen();
  const harness = new Harness(ship.sockPath, [claude], { reconnectMs: 50, cfg, cfgPath, loginFn: fakeLogin(true) });
  harness.onLogin = () => void claude.refreshLogins();
  try {
    await harness.start();
    await waitFor(() => events(ship).some(e => e.type === 'hello'));
    ship.sendReq('r1', { action: 'login', account: 'work', token: 'sk-ant-oat-custom' } as any);
    await waitFor(() => looked.length > 0, 5_000, 'a login check');
    assert.deepEqual(looked, ['sk-ant-oat-custom']);
    assert.deepEqual(loadTokens(join(cfgDir, 'account-tokens.json')), { work: 'sk-ant-oat-custom' });
  } finally { await harness.stop(); await ship.close(); }
});

test('a request that does not parse is answered with an error naming its session', async () => {
  const { ship, harness } = await setup();
  try {
    ship.sendReq('bad1', { action: 'model', sid, model: 'claude-' + 'a'.repeat(80) });
    ship.sendReq('bad2', { action: 'frobnicate' });
    await waitFor(() => events(ship).filter(e => e.type === 'error').length >= 2);
    const errs = events(ship).filter(e => e.type === 'error');
    assert.deepEqual(errs.find(e => e.reqId === 'bad1').sid, sid);
    assert.match(errs.find(e => e.reqId === 'bad1').msg, /bad request body/);
    assert.equal(errs.find(e => e.reqId === 'bad2').sid, undefined);
  } finally { await harness.stop(); await ship.close(); }
});

test('a general session skips fleet sets and git tracking and falls back to tmpdir', async () => {
  const s = stub();
  const cfg = { ...loadConfig('/nonexistent'), fleet: { bin: s.bin, sets: { 'personal/reins': 'reins' } } };
  process.env.FLEET_HOME = s.home;
  let gitCalls = 0;
  const gitRun = async () => { gitCalls++; return { stdout: '' }; };
  const cwds: string[] = [];
  let ev!: EventEmitter;
  const d: Driver = {
    type: 'echo',
    discover: async () => [{ id: 'echo', type: 'echo', name: 'Rec', meta: '{}' }],
    start: (_sid, _a, cwd) => {
      cwds.push(cwd);
      ev = new EventEmitter();
      queueMicrotask(() => ev.emit('status', { status: 'running', detail: '' }));
      return { events: ev, send() {}, answerPermission() {}, kill() { ev.emit('status', { status: 'killed', detail: '' }); } };
    },
  };
  const ship = new FakeShip();
  await ship.listen();
  const harness = new Harness(ship.sockPath, [d], { reconnectMs: 50, cfg, gitRun });
  try {
    await harness.start();
    await hello(ship);
    ship.sendReq('g1', { action: 'start', sid, agentId: 'echo', cwd: '', opts: JSON.stringify({ general: true, project: 'personal/reins' }) });
    await has(ship, e => e.type === 'status' && e.status === 'running');
    assert.deepEqual(cwds, [tmpdir()]);
    assert.deepEqual(s.log(), []);   // no fleet claim/reset
    ev.emit('status', { status: 'running', detail: 'turn done' });
    await sleep(50);
    assert.equal(gitCalls, 0);
    assert.equal(harness.gitStartOf(sid), undefined);
    assert.ok(harness.restartBlockers().some(b => b.startsWith('general:')));
  } finally {
    delete process.env.FLEET_HOME;
    await harness.stop(); await ship.close();
  }
});

test('a general session runs in a hidden scratch directory in the first project root that exists', async () => {
  const { GENERAL_DIR } = await import('../src/harness.js');
  const root = mkdtempSync(join(tmpdir(), 'reins-roots-'));
  const cfg = { ...loadConfig('/nonexistent'), projectRoots: [join(root, 'missing'), root] };
  const harness = new Harness(join(root, 'no.sock'), [], { cfg });
  const dir = harness.generalDir();
  assert.equal(dir, join(root, GENERAL_DIR));
  assert.ok(existsSync(dir));
  assert.equal(new Harness(join(root, 'no.sock'), [], { cfg: loadConfig('/nonexistent') }).generalDir(), tmpdir());
});

test('a goal on a session that cannot ask a model is judged by the harness', async () => {
  const ship = new FakeShip();
  await ship.listen();
  const asked: string[] = [];
  const harness = new Harness(ship.sockPath, [new EchoDriver()], { reconnectMs: 50,
    judge: async (_system, prompt) => { asked.push(prompt); return 'DONE: it echoed'; } });
  await harness.start();
  await hello(ship);
  ship.sendReq('r1', { action: 'start', sid, agentId: 'echo', cwd: '/tmp', opts: '{}' });
  await running(ship);
  ship.sendReq('r2', { action: 'send', sid, text: '/goal say hi' });
  await has(ship, e => e.type === 'output' && e.content.includes('goal done after 1 turn: it echoed'), 'goal done');
  assert.ok(asked[0].startsWith('Goal: say hi'));
  await harness.stop(); await ship.close();
});

test('a goal on a wrapped session with no judge of its own is judged by the harness', async () => {
  // agy sessions reach the harness inside a DeferredSession, which always has ask
  const { DeferredSession } = await import('../src/deferred.js');
  class Wrapped extends EchoDriver {
    start(s: any, a: string, c: string, o: string) { return new DeferredSession(Promise.resolve(() => super.start(s, a, c, o))); }
  }
  const ship = new FakeShip();
  await ship.listen();
  const harness = new Harness(ship.sockPath, [new Wrapped()], { reconnectMs: 50,
    judge: async () => 'DONE: judged by the harness' });
  await harness.start();
  await hello(ship);
  ship.sendReq('r1', { action: 'start', sid, agentId: 'echo', cwd: '/tmp', opts: '{}' });
  await running(ship);
  ship.sendReq('r2', { action: 'send', sid, text: '/goal say hi' });
  await has(ship, e => e.type === 'output' && e.content.includes('goal done after 1 turn: judged by the harness'), 'goal done');
  await harness.stop(); await ship.close();
});

test('the account judge asks Sonnet as the first account, with its token', async () => {
  const { accountJudge } = await import('../src/harness.js');
  let seen: any;
  const fake = (a: any) => (async function* () { seen = a; yield { type: 'result', subtype: 'success', result: 'DONE: ok' }; })();
  const judge = accountJudge(() => ({ id: 'claude2', configDir: '/cfg/two' }), fake, id => `tok-${id}`);
  assert.equal(await judge('sys', 'Goal: x'), 'DONE: ok');
  assert.equal(seen.options.model, 'sonnet');
  assert.equal(seen.options.env.CLAUDE_CONFIG_DIR, '/cfg/two');
  assert.equal(seen.options.env.CLAUDE_CODE_OAUTH_TOKEN, 'tok-claude2');
  await assert.rejects(accountJudge(() => undefined, fake)('sys', 'p'), /no Claude account/);
});
