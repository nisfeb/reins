import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { setTimeout as sleep } from 'node:timers/promises';
import { FakeShip } from './fake-ship.js';
import { Harness } from '../src/harness.js';
import { EchoDriver } from '../src/drivers/echo.js';
import { ClaudeCodeDriver } from '../src/drivers/claude-code.js';
import { CapTracker } from '../src/caps.js';

const sid = (key: string) => ({ controller: '~zod', key });
const evs = (ship: FakeShip) => ship.received.filter((m: any) => 'event' in m).map((m: any) => m.event);
// the turn marks a session's outputs carry, in order
const turns = (ship: FakeShip, key: string) => evs(ship)
  .filter((e: any) => e.type === 'output' && e.sid.key === key)
  .map((e: any) => JSON.parse(e.content)).filter((o: any) => typeof o.turn === 'string').map((o: any) => o.turn);

async function up() {
  const ship = new FakeShip(); await ship.listen();
  const harness = new Harness(ship.sockPath, [new EchoDriver()], { reconnectMs: 50 });
  await harness.start(); await sleep(100);
  return { ship, harness };
}

test('a turn marks the session working, and its end marks it idle', async () => {
  const { ship, harness } = await up();
  ship.sendReq('r1', { action: 'start', sid: sid('0v1'), agentId: 'echo', cwd: '/tmp', opts: '{}' });
  await sleep(60);
  assert.deepEqual(turns(ship, '0v1'), []);              // a new session is idle, unsaid
  ship.sendReq('r2', { action: 'send', sid: sid('0v1'), text: 'hi', images: [] });
  await sleep(60);
  assert.deepEqual(turns(ship, '0v1'), ['working', 'idle']);
  // the idle mark comes after the turn's own end
  const kinds = evs(ship).filter((e: any) => e.sid?.key === '0v1').map((e: any) => e.type === 'status' ? e.detail : e.content);
  assert.ok(kinds.indexOf('turn done') < kinds.indexOf('{"turn":"idle"}'));
  await harness.stop(); await ship.close();
});

test('a turn waiting on a permission stays working; a kill ends it idle', async () => {
  const { ship, harness } = await up();
  ship.sendReq('r1', { action: 'start', sid: sid('0v1'), agentId: 'echo', cwd: '/tmp', opts: '{}' });
  ship.sendReq('r2', { action: 'send', sid: sid('0v1'), text: 'permit me', images: [] });
  await sleep(60);
  assert.deepEqual(turns(ship, '0v1'), ['working']);
  assert.equal(harness.workingSessions(), 1);
  ship.sendReq('r3', { action: 'kill', sid: sid('0v1') });
  await sleep(60);
  assert.deepEqual(turns(ship, '0v1'), ['working', 'idle']);
  const order = evs(ship).filter((e: any) => e.sid?.key === '0v1').map((e: any) => e.type === 'status' ? e.status : e.content);
  assert.ok(order.lastIndexOf('{"turn":"idle"}') < order.lastIndexOf('killed'));
  await harness.stop(); await ship.close();
});

test('only working sessions count as busy', async () => {
  const { ship, harness } = await up();
  ship.sendReq('r1', { action: 'start', sid: sid('0v1'), agentId: 'echo', cwd: '/tmp', opts: '{}' });
  ship.sendReq('r2', { action: 'start', sid: sid('0v2'), agentId: 'echo', cwd: '/tmp', opts: '{}' });
  ship.sendReq('r3', { action: 'send', sid: sid('0v1'), text: 'hi', images: [] });
  await sleep(60);
  assert.equal(harness.workingSessions(), 0);
  ship.sendReq('r4', { action: 'send', sid: sid('0v2'), text: 'permit', images: [] });
  await sleep(60);
  assert.equal(harness.workingSessions(), 1);
  await harness.stop(); await ship.close();
});

// claude: a fake query that holds each prompt until let go, then yields its result
function heldQuery(release: Array<() => void>) {
  return ({ prompt }: any) => (async function* () {
    for await (const _m of prompt) {
      yield { type: 'assistant', message: { content: [{ type: 'text', text: 'thinking' }] } };
      await new Promise<void>(r => release.push(r));
      yield { type: 'result', subtype: 'success', total_cost_usd: 0.1, usage: { input_tokens: 1, output_tokens: 1, cache_read_input_tokens: 0 } };
    }
  })();
}

test('the claude driver says working from the prompt to its result, also for queued prompts', async () => {
  const release: Array<() => void> = [];
  const s = new ClaudeCodeDriver([{ id: 'a', configDir: '/c' }], heldQuery(release) as any)
    .start(sid('0v1'), 'claude-code', '/tmp', '{}');
  const seen: boolean[] = [];
  s.events.on('turn', ({ working }: any) => seen.push(working));
  s.send('one'); s.send('two');
  await sleep(30);
  assert.deepEqual(seen, [true]);
  release.shift()!(); await sleep(30);       // one ends, two goes on: never idle in between
  assert.deepEqual(seen, [true]);
  release.shift()!(); await sleep(30);
  assert.deepEqual(seen, [true, false]);
  s.kill();
});

test('with caps, a queued prompt released at a result keeps the session working', async () => {
  const t = new CapTracker({ perDayUsd: 100 }, join(mkdtempSync(join(tmpdir(), 'reins-turn-')), 's.json'));
  const release: Array<() => void> = [];
  const s = new ClaudeCodeDriver([{ id: 'a', configDir: '/c' }], heldQuery(release) as any, t)
    .start(sid('0v1'), 'claude-code', '/tmp', '{}');
  const seen: boolean[] = [];
  s.events.on('turn', ({ working }: any) => seen.push(working));
  s.send('one'); s.send('two');
  await sleep(30);
  release.shift()!(); await sleep(30);
  assert.deepEqual(seen, [true]);
  release.shift()!(); await sleep(30);
  assert.deepEqual(seen, [true, false]);
  s.kill();
});

test('the claude driver declares that it reports its turns', () => {
  const s = new ClaudeCodeDriver([{ id: 'a', configDir: '/c' }], heldQuery([]) as any).start(sid('0v1'), 'claude-code', '/tmp', '{}');
  assert.equal(s.reportsTurns, true);
  s.kill();
});

test('a first prompt refused over a cap never marks the session working', async () => {
  const t = new CapTracker({ perDayUsd: 0.05 }, join(mkdtempSync(join(tmpdir(), 'reins-turn-')), 's.json'));
  t.afterTurn(t.session(), 0.1, 10);         // over the day's cap already
  const ship = new FakeShip(); await ship.listen();
  const harness = new Harness(ship.sockPath, [new ClaudeCodeDriver([{ id: 'a', configDir: '/c' }], heldQuery([]) as any, t)], { reconnectMs: 50 });
  await harness.start(); await sleep(100);
  ship.sendReq('r1', { action: 'start', sid: sid('0v1'), agentId: 'claude-code', cwd: '/tmp', opts: '{}' });
  await sleep(50);
  ship.sendReq('r2', { action: 'send', sid: sid('0v1'), text: 'one', images: [] });
  await sleep(50);
  assert.deepEqual(turns(ship, '0v1'), []);
  assert.equal(harness.workingSessions(), 0);
  await harness.stop(); await ship.close();
});

test('an inferred driver counts prompts: idle only once every one has ended', async () => {
  const { ship, harness } = await up();
  ship.sendReq('r1', { action: 'start', sid: sid('0v1'), agentId: 'echo', cwd: '/tmp', opts: '{}' });
  ship.sendReq('r2', { action: 'send', sid: sid('0v1'), text: 'permit me', images: [] });
  ship.sendReq('r3', { action: 'send', sid: sid('0v1'), text: 'hi', images: [] });
  await sleep(80);
  assert.deepEqual(turns(ship, '0v1'), ['working']);    // the permit turn is still open
  await harness.stop(); await ship.close();
});

test('a turn silent too long is marked unknown, logged, and still blocks; a kill clears it', async () => {
  const ship = new FakeShip(); await ship.listen();
  const harness = new Harness(ship.sockPath, [new EchoDriver()], { reconnectMs: 50, turnQuietMs: 100 } as any);
  await harness.start(); await sleep(100);
  ship.sendReq('r1', { action: 'start', sid: sid('0v1'), agentId: 'echo', cwd: '/tmp', opts: '{}' });
  ship.sendReq('r2', { action: 'send', sid: sid('0v1'), text: 'permit me', images: [] });
  await sleep(300);
  assert.deepEqual(turns(ship, '0v1'), ['working', 'unknown']);
  assert.equal(harness.workingSessions(), 1);
  ship.sendReq('r3', { action: 'kill', sid: sid('0v1') });
  await sleep(60);
  assert.deepEqual(turns(ship, '0v1'), ['working', 'unknown', 'idle']);
  await harness.stop(); await ship.close();
});

test('a turn refused over a cap leaves the session idle', async () => {
  const t = new CapTracker({ perDayUsd: 0.05 }, join(mkdtempSync(join(tmpdir(), 'reins-turn-')), 's.json'));
  const release: Array<() => void> = [];
  const s = new ClaudeCodeDriver([{ id: 'a', configDir: '/c' }], heldQuery(release) as any, t)
    .start(sid('0v1'), 'claude-code', '/tmp', '{}');
  const seen: boolean[] = [];
  s.events.on('turn', ({ working }: any) => seen.push(working));
  s.send('one'); await sleep(30);
  release.shift()!(); await sleep(30);       // $0.10 spent: over the cap
  s.send('two'); await sleep(30);
  assert.deepEqual(seen, [true, false]);
  s.kill();
});
