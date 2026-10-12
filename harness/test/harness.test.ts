import test from 'node:test';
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
  assert.ok(events(ship).some(e => e.type === 'error' && e.reqId === 'rX'));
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
