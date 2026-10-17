import test from 'node:test';
import { EventEmitter } from 'node:events';
import { writeFileSync, existsSync } from 'node:fs';
import { join } from 'node:path';
import assert from 'node:assert/strict';
import { setTimeout as sleep } from 'node:timers/promises';
import { FakeShip } from './fake-ship.js';
import { Harness } from '../src/harness.js';
import { EchoDriver } from '../src/drivers/echo.js';
import type { Driver } from '../src/driver.js';

const sid = { controller: '~zod', key: '0v9' };

async function setup() {
  const ship = new FakeShip();
  await ship.listen();
  const harness = new Harness(ship.sockPath, [new EchoDriver()], { reconnectMs: 50 });
  await harness.start();
  await sleep(150);
  return { ship, harness };
}
function events(ship: FakeShip): any[] {
  return ship.received.filter((m: any) => 'event' in m).map((m: any) => m.event);
}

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
  await sleep(100);
  ship.sendReq('r2', { action: 'send', sid, text: 'yo' });
  await sleep(100);
  const evs = events(ship);
  assert.ok(evs.some(e => e.type === 'status' && e.status === 'running' && e.sid.key === '0v9'));
  assert.ok(evs.some(e => e.type === 'output' && e.content.includes('echo: yo')));
  ship.sendReq('r3', { action: 'kill', sid });
  await sleep(100);
  assert.ok(events(ship).some(e => e.type === 'status' && e.status === 'killed'));
  assert.deepEqual(harness.liveSids(), []);
  await harness.stop(); await ship.close();
});

test('unknown agentId / unknown sid / duplicate start → error events', async () => {
  const { ship, harness } = await setup();
  ship.sendReq('rA', { action: 'start', sid, agentId: 'nope', cwd: '', opts: '{}' });
  ship.sendReq('rB', { action: 'send', sid: { controller: '~zod', key: '0v77' }, text: 'x' });
  await sleep(100);
  ship.sendReq('rC', { action: 'start', sid, agentId: 'echo', cwd: '/tmp', opts: '{}' });
  await sleep(100);
  ship.sendReq('rD', { action: 'start', sid, agentId: 'echo', cwd: '/tmp', opts: '{}' });  // same sid again
  await sleep(100);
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
  await sleep(150);
  ship.sendReq('rX', { action: 'start', sid, agentId: 'bad', cwd: '', opts: '{}' });
  await sleep(100);
  assert.ok(events(ship).some(e => e.type === 'error' && e.reqId === 'rX' && e.sid?.key === sid.key));
  // daemon still alive: a subsequent request is served
  ship.sendReq('rY', { action: 'start', sid, agentId: 'echo', cwd: '/tmp', opts: '{}' });
  await sleep(100);
  assert.ok(events(ship).some(e => e.type === 'status' && e.status === 'running' && e.sid.key === '0v9'));
  await harness.stop(); await ship.close();
});

test('permission relay e2e: request fields reach the ship; verdict relays back', async () => {
  const { ship, harness } = await setup();
  ship.sendReq('r1', { action: 'start', sid, agentId: 'echo', cwd: '/tmp', opts: '{}' });
  await sleep(100);
  ship.sendReq('r2', { action: 'send', sid, text: 'please permit this' });
  await sleep(100);
  const perm = events(ship).find(e => e.type === 'permission-request');
  assert.deepEqual(perm, {
    type: 'permission-request', sid, reqId: 'perm-1', tool: 'dangerous-tool', input: '{"arg":1}',
  });
  ship.sendReq('r3', { action: 'permission', sid, reqId: 'perm-1', verdict: 'allow' });
  await sleep(100);
  assert.ok(events(ship).some(e => e.type === 'output' && e.content.includes('permission allow received')));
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
    await sleep(150);                      // let recordGitStart snapshot HEAD
    // dirty the tree, then end a turn: the git status event should carry it
    writeFileSync(join(dir, 'b.txt'), 'two\n');
    ship.sendReq('r2', { action: 'send', sid, text: 'yo' });
    await sleep(200);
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
    await sleep(100);
    ship.sendReq('r2', { action: 'send', sid, text: 'yo' });
    await sleep(200);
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
  await sleep(100);
  ship.dropConnection();
  await sleep(300);                       // client reconnects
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
  await sleep(150);
  ship.sendReq('r1', { action: 'login', account: 'work', token: '  sk-ant-oat-secret\n' } as any);
  await sleep(150);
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
  await sleep(150);
  ship.sendReq('r1', { action: 'login', account: 'work', token: 'FAKEabc\rdef\n' } as any);
  await sleep(150);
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
  await sleep(150);
  ship.sendReq('r1', { action: 'login', account: 'ghost', token: 'sk' } as any);
  await sleep(150);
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
  await sleep(150);
  ship.sendReq('r1', { action: 'start', sid, agentId: 'echo', cwd: '/tmp', opts: '{"project":"personal/reins"}' });
  ship.sendReq('r2', { action: 'send', sid, text: 'yo' });
  await sleep(300);
  const outs = events(ship).filter(e => e.type === 'output').map(e => e.content);
  const note = outs.findIndex(c => c.includes('fleet set reins:'));
  const echo = outs.findIndex(c => c.includes('echo: yo'));
  assert.ok(note >= 0 && echo > note);
  ship.sendReq('r3', { action: 'kill', sid });
  await sleep(150);
  assert.equal(s.log().at(-1), 'release reins');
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
  await sleep(150);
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
  await sleep(200);
  assert.equal(r.seen[0].env.FLEET_WHO, 'reins-zod-9');
  assert.match(r.seen[0].preamble, /fleet set reins:/);
  await f.done();
});

test('a busy set still starts the session with the busy note and no release', async () => {
  const r = recorder();
  const f = await fleetSetup([r.d], { busy: true });
  f.ship.sendReq('r1', fleetStart);
  await sleep(200);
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
  await sleep(50);
  f.ship.sendReq('r2', { action: 'kill', sid });
  await sleep(700);
  assert.equal(f.s.log().at(-1), 'release reins');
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
  await sleep(300);
  assert.ok(events(f.ship).some(e => e.type === 'status' && e.status === 'failed'));
  assert.equal(f.s.log().at(-1), 'release reins');
  await f.done();
});

test('two terminal statuses release once', async () => {
  const r = recorder(ev => { ev.emit('status', { status: 'done', detail: '' }); ev.emit('status', { status: 'killed', detail: '' }); });
  const f = await fleetSetup([r.d]);
  f.ship.sendReq('r1', fleetStart);
  await sleep(300);
  assert.equal(f.s.log().filter(l => l.startsWith('release')).length, 1);
  await f.done();
});

test('non-object opts JSON is treated as empty', async () => {
  const f = await fleetSetup([new EchoDriver()]);
  f.ship.sendReq('r1', { ...fleetStart, opts: 'null' });
  await sleep(150);
  assert.ok(events(f.ship).some(e => e.type === 'status' && e.status === 'running'));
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
  await sleep(150);
  const other = { controller: '~zod', key: '0v10' };
  ship.sendReq('m1', { action: 'start', sid, agentId: 'moded', cwd: '/tmp', opts: '{}' });
  ship.sendReq('m2', { action: 'start', sid: other, agentId: 'echo', cwd: '/tmp', opts: '{}' });
  await sleep(100);
  ship.sendReq('m3', { action: 'mode', sid, mode: 'plan' });
  await sleep(100);
  assert.deepEqual(modes, ['plan']);
  ship.sendReq('m4', { action: 'mode', sid: { controller: '~zod', key: '0v77' }, mode: 'plan' });
  await sleep(100);
  assert.ok(events(ship).some(e => e.type === 'error' && e.reqId === 'm4'));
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
  await sleep(150);
  ship2.sendReq('p1', { action: 'start', sid, agentId: 'plain', cwd: '/tmp', opts: '{}' });
  await sleep(100);
  ship2.sendReq('p2', { action: 'mode', sid, mode: 'auto' });
  await sleep(100);
  assert.ok(events(ship2).some(e => e.type === 'output' && e.sid.key === '0v9'
    && e.content === JSON.stringify({ text: 'this agent has no permission modes' })));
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
  await sleep(150);
  const other = { controller: '~zod', key: '0v11' };
  ship.sendReq('s1', { action: 'start', sid, agentId: 'modeled', cwd: '/tmp', opts: '{}' });
  ship.sendReq('s2', { action: 'start', sid: other, agentId: 'plain', cwd: '/tmp', opts: '{}' });
  await sleep(100);
  ship.sendReq('m1', { action: 'model', sid, model: 'opus' });
  await sleep(100);
  assert.deepEqual(models, ['opus']);
  assert.deepEqual(sent, []);   // a switch, not a turn
  ship.sendReq('m2', { action: 'model', sid: other, model: 'opus' });
  ship.sendReq('m3', { action: 'model', sid: { controller: '~zod', key: '0v77' }, model: 'opus' });
  await sleep(100);
  assert.ok(events(ship).some(e => e.type === 'output' && e.sid.key === '0v11' && e.content.includes('model')));
  assert.ok(events(ship).some(e => e.type === 'error' && e.reqId === 'm3'));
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
  await sleep(150);
  const other = { controller: '~zod', key: '0v10' };
  ship.sendReq('a', { action: 'start', sid, agentId: 'modelled', cwd: '/tmp', opts: '{}' });
  ship.sendReq('b', { action: 'start', sid: other, agentId: 'plain', cwd: '/tmp', opts: '{}' });
  await sleep(100);
  ship.sendReq('c', { action: 'send', sid, text: '/model sonnet' });
  ship.sendReq('d', { action: 'send', sid, text: '/models are cool' });
  ship.sendReq('e', { action: 'send', sid: other, text: '/model opus' });
  await sleep(100);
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
  await sleep(50);
  f.ship.sendReq('r2', { action: 'send', sid, text: '/model haiku' });   // prepare still running
  await sleep(600);
  f.ship.sendReq('r3', { action: 'send', sid, text: '/model opus' });
  await sleep(100);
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
  await sleep(150);
  ship.sendReq('a', { action: 'start', sid, agentId: 'm', cwd: '/tmp', opts: '{}' });
  await sleep(100);
  for (const [i, t] of ['  /model sonnet ', '/model claude-opus-4-1-20250805', '/model default',
    '/model gpt-5', '/model ../../etc'].entries()) ship.sendReq(`s${i}`, { action: 'send', sid, text: t });
  await sleep(150);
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
  await sleep(150);
  ship.sendReq('a', { action: 'start', sid, agentId: 'm', cwd: '/tmp', opts: '{}' });
  await sleep(50);
  ship.sendReq('b', { action: 'send', sid, text: '  /override-cap ' });
  await sleep(50);
  assert.equal(overrides, 1);
  assert.deepEqual(sent, []);
  meta = '{"caps":2}';
  await harness.refreshInventory();
  await sleep(50);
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
  const harness = new Harness(ship.sockPath, [new EchoDriver()], { reconnectMs: 50, worktrees: { cwds: () => [] } });
  await harness.start();
  await sleep(150);
  ship.sendReq('r1', { action: 'start', sid, agentId: 'echo', cwd: main, opts: '{}' });
  await sleep(200);
  const made = join(base, 'made');
  git(main, 'worktree', 'add', '-q', '-b', 'made', made);
  ship.sendReq('r2', { action: 'kill', sid });
  for (let i = 0; i < 40 && existsSync(made); i++) await sleep(50);
  assert.equal(existsSync(made), false);
  assert.ok(existsSync(there));

  // two sessions in the repo: ending the first keeps what the second,
  // started later, may have made; ending the second then takes it
  const one = { controller: '~zod', key: '0vwt1' }, two = { controller: '~zod', key: '0vwt2' };
  ship.sendReq('r3', { action: 'start', sid: one, agentId: 'echo', cwd: main, opts: '{}' });
  await sleep(200);
  ship.sendReq('r4', { action: 'start', sid: two, agentId: 'echo', cwd: main, opts: '{}' });
  await sleep(200);
  const theirs = join(base, 'theirs');
  git(main, 'worktree', 'add', '-q', '-b', 'theirs', theirs);
  ship.sendReq('r5', { action: 'kill', sid: one });
  await sleep(500);
  assert.ok(existsSync(theirs));
  ship.sendReq('r6', { action: 'kill', sid: two });
  for (let i = 0; i < 40 && existsSync(theirs); i++) await sleep(50);
  assert.equal(existsSync(theirs), false);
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
  await sleep(150);
  const projects = () => events(ship).filter(e => e.type === 'report' && e.kind === 'projects').length;
  const before = projects();
  // a changes look that waits on nothing: no turns, no git start, and its end rescans nothing
  const look = { controller: '~zod', key: '0vlook' };
  ship.sendReq('r1', { action: 'start', sid: look, agentId: 'changes', cwd: repo, opts: JSON.stringify({ action: 'list', count: 1 }) });
  await sleep(300);
  assert.equal(harness.gitStartOf(look), undefined);
  assert.equal(projects(), before);
  // three agents ending together: one rescan
  const keys = ['0va', '0vb', '0vc'].map(key => ({ controller: '~zod', key }));
  keys.forEach((k, i) => ship.sendReq(`s${i}`, { action: 'start', sid: k, agentId: 'echo', cwd: repo, opts: '{}' }));
  await sleep(150);
  assert.ok(harness.gitStartOf(keys[0]));
  keys.forEach((k, i) => ship.sendReq(`k${i}`, { action: 'kill', sid: k }));
  await sleep(400);
  assert.equal(projects(), before + 1);
  await harness.stop(); await ship.close();
});

test('a git report that lands after its session ended is dropped, not sent as running', async () => {
  const { waitFor } = await import('./wait.js');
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
  const { waitFor } = await import('./wait.js');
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
  const { waitFor } = await import('./wait.js');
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
