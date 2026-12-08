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

// a fake SDK that records how many prompts it has been handed, and holds
// each turn until let go; a prompt arriving mid-turn joins that turn (one
// result for both), as Claude Code may fold a mid-turn message
function foldingQuery(got: string[], release: Array<() => void>) {
  return ({ prompt }: any) => (async function* () {
    const it = prompt[Symbol.asyncIterator]();
    const later: any[] = [];           // read after a turn ended: the next turn's
    let inTurn = false;
    let reading: Promise<void> | null = null;
    const read = () => reading ??= (async () => {
      const m = await it.next(); reading = null;
      if (m.done) { later.push(null); return; }
      if (inTurn) { got.push(m.value.message.content[0].text); void read(); }   // joins the turn
      else later.push(m.value);
    })();
    while (true) {
      while (!later.length) await read();
      const m = later.shift(); if (!m) return;
      got.push(m.message.content[0].text);
      inTurn = true; void read();
      await new Promise<void>(r => release.push(r));
      inTurn = false;
      yield { type: 'result', subtype: 'success', total_cost_usd: 0, usage: { input_tokens: 1, output_tokens: 1, cache_read_input_tokens: 0 } };
    }
  })();
}

test('prompts go to the SDK one at a time, so each result ends exactly one turn', async () => {
  const got: string[] = []; const release: Array<() => void> = [];
  const s = new ClaudeCodeDriver([{ id: 'a', configDir: '/c' }], foldingQuery(got, release) as any)
    .start(sid('0v1'), 'claude-code', '/tmp', '{}');
  const seen: boolean[] = [];
  s.events.on('turn', ({ working }: any) => seen.push(working));
  s.send('one'); s.send('two');
  await sleep(30);
  assert.deepEqual(got, ['one']);            // two waits for one's result
  release.shift()!(); await sleep(30);
  assert.deepEqual(got, ['one', 'two']);
  assert.deepEqual(seen, [true]);
  release.shift()!(); await sleep(30);
  assert.deepEqual(seen, [true, false]);
  s.kill();
});

// without the CLI's state events there is no telling when an injected
// prompt's turn ends (test/inject.test.ts has the CLI's way): it waits
test('without the CLI state events an injected prompt waits its turn', async () => {
  const got: string[] = []; const release: Array<() => void> = [];
  const s = new ClaudeCodeDriver([{ id: 'a', configDir: '/c' }], foldingQuery(got, release) as any)
    .start(sid('0v1'), 'claude-code', '/tmp', '{}');
  const seen: boolean[] = [];
  s.events.on('turn', ({ working }: any) => seen.push(working));
  s.send('one'); await sleep(20);
  (s as any).send('also this', [], { inject: true });
  await sleep(30);
  assert.deepEqual(got, ['one']);
  release.shift()!(); await sleep(30);
  assert.deepEqual(got, ['one', 'also this']);
  release.shift()!(); await sleep(30);
  assert.deepEqual(seen, [true, false]);
  s.kill();
});

// a fake SDK that dispatches a subagent (Task), ends its own main turn with
// a result, then (once let go) reports the subagent finished
function subagentQuery(release: Array<() => void>) {
  return ({ prompt }: any) => (async function* () {
    for await (const _m of prompt) {
      yield { type: 'assistant', message: { content: [{ type: 'tool_use', id: 't1', name: 'Task', input: { description: 'sub' } }] } };
      yield { type: 'system', subtype: 'task_started', task_id: 'task1', tool_use_id: 't1', subagent_type: 'general', description: 'sub' };
      yield { type: 'result', subtype: 'success', total_cost_usd: 0, usage: { input_tokens: 1, output_tokens: 1, cache_read_input_tokens: 0 } };
      await new Promise<void>(r => release.push(r));
      yield { type: 'system', subtype: 'task_updated', task_id: 'task1', patch: { status: 'completed' } };
    }
  })();
}

test('a session with a running subagent stays working until the subagent finishes', async () => {
  const release: Array<() => void> = [];
  const s = new ClaudeCodeDriver([{ id: 'a', configDir: '/c' }], subagentQuery(release) as any)
    .start(sid('0v1'), 'claude-code', '/tmp', '{}');
  const seen: boolean[] = [];
  s.events.on('turn', ({ working }: any) => seen.push(working));
  s.send('go'); await sleep(30);
  assert.deepEqual(seen, [true]);            // main result came, subagent still running: not idle
  release.shift()!(); await sleep(30);       // subagent finishes
  assert.deepEqual(seen, [true, false]);
  s.kill();
});

test('pseudo-agent sessions (update, handoff) never count as working', async () => {
  const { ship, harness } = await up();
  ship.sendReq('r1', { action: 'start', sid: sid('0v1'), agentId: 'handoff-import', cwd: '/tmp',
    opts: JSON.stringify({ cwd: '/tmp', n: 2, claudeSession: '0123abcd-0000-0000-0000-000000000000' }) });   // lingers, waiting for chunks
  ship.sendReq('r2', { action: 'start', sid: sid('0v2'), agentId: 'echo', cwd: '/tmp', opts: '{}' });
  await sleep(60);
  assert.equal(harness.workingSessions(), 0);
  ship.sendReq('r3', { action: 'send', sid: sid('0v2'), text: 'permit', images: [] });
  await sleep(60);
  assert.equal(harness.workingSessions(), 1);
  await harness.stop(); await ship.close();
});

// a fake SDK whose query exposes interrupt(), and whose turn never ends on
// its own (so only interrupt stops it)
function interruptibleQuery(flag: { hit: boolean }) {
  return ({ prompt }: any) => {
    const gen = (async function* () {
      for await (const _m of prompt) {
        yield { type: 'assistant', message: { content: [{ type: 'text', text: 'thinking' }] } };
        await new Promise<void>(() => {});   // this turn never finishes by itself
      }
    })();
    (gen as any).interrupt = async () => { flag.hit = true; };
    return gen;
  };
}

test('interrupt stops the running turn and keeps the session, emitting a note', async () => {
  const flag = { hit: false };
  const s = new ClaudeCodeDriver([{ id: 'a', configDir: '/c' }], interruptibleQuery(flag) as any)
    .start(sid('0v1'), 'claude-code', '/tmp', '{}');
  const out: string[] = [];
  s.events.on('output', ({ content }: any) => out.push(content));
  s.send('go'); await sleep(30);
  ;(s as any).interrupt(); await sleep(30);
  assert.equal(flag.hit, true);                                   // query.interrupt() was called
  assert.ok(out.some(c => c.includes('stopped by you')));         // and the session reported it
  s.kill();
});

test('a silent turn stays working while the session runs a background task, and goes unknown once it has none', async () => {
  const ship = new FakeShip(); await ship.listen();
  // an echo session that says it has a task running until told otherwise
  let running = [{ type: 'local_bash', description: 'wait for CI', startedAt: 0 }];
  const echo = new EchoDriver();
  const start = echo.start.bind(echo);
  echo.start = (...a: Parameters<typeof start>) => Object.assign(start(...a), { tasks: () => running });
  const harness = new Harness(ship.sockPath, [echo], { reconnectMs: 50, turnQuietMs: 100 } as any);
  await harness.start(); await sleep(100);
  ship.sendReq('r1', { action: 'start', sid: sid('0v1'), agentId: 'echo', cwd: '/tmp', opts: '{}' });
  ship.sendReq('r2', { action: 'send', sid: sid('0v1'), text: 'permit me', images: [] });
  await sleep(450);   // several quiet periods
  assert.deepEqual(turns(ship, '0v1'), ['working']);
  running = [];
  await sleep(300);
  assert.deepEqual(turns(ship, '0v1'), ['working', 'unknown']);
  await harness.stop(); await ship.close();
});

test('a silent turn stays working while a permission request waits on the user', async () => {
  const ship = new FakeShip(); await ship.listen();
  let asking = true;
  const echo = new EchoDriver();
  const start = echo.start.bind(echo);
  echo.start = (...a: Parameters<typeof start>) => Object.assign(start(...a), { asking: () => asking });
  const harness = new Harness(ship.sockPath, [echo], { reconnectMs: 50, turnQuietMs: 100 } as any);
  await harness.start(); await sleep(100);
  ship.sendReq('r1', { action: 'start', sid: sid('0v1'), agentId: 'echo', cwd: '/tmp', opts: '{}' });
  ship.sendReq('r2', { action: 'send', sid: sid('0v1'), text: 'permit me', images: [] });
  await sleep(450);
  assert.deepEqual(turns(ship, '0v1'), ['working']);
  asking = false;
  await sleep(300);
  assert.deepEqual(turns(ship, '0v1'), ['working', 'unknown']);
  await harness.stop(); await ship.close();
});
