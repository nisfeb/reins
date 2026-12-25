// "send now" (v0.2.16): a send with inject joins the running turn. The SDK,
// checked against the real CLI (2026-10-13, SDK 0.3.173): an injected
// prompt folds into the running turn (one result) when that turn makes
// another model call (after a tool); when the turn ends first, it runs as
// a turn of its own with its own result. Either way the CLI's
// session_state_changed "idle" (CLAUDE_CODE_EMIT_SESSION_STATE_EVENTS)
// comes once, after all of it.
import test from 'node:test';
import assert from 'node:assert/strict';
import { EventEmitter } from 'node:events';
import { setTimeout as sleep } from 'node:timers/promises';
import { decodeMessage } from '../src/envelope.js';
import { frame, stringToCord } from '../src/jamcue.js';
import { ClaudeCodeDriver } from '../src/drivers/claude-code.js';
import { DeferredSession } from '../src/deferred.js';
import { FakeShip } from './fake-ship.js';
import { Harness } from '../src/harness.js';
import type { Driver, DriverSession } from '../src/driver.js';

const sid = { controller: '~zod', key: '0v1' };
const result = { type: 'result', subtype: 'success', total_cost_usd: 0,
  usage: { input_tokens: 1, output_tokens: 1, cache_read_input_tokens: 0 } };
const state = (s: string) => ({ type: 'system', subtype: 'session_state_changed', state: s });

function req(body: object) {
  return decodeMessage(frame([stringToCord('reins'),
    stringToCord(JSON.stringify({ v: 1, id: 'r', kind: 'req', body }))]));
}

// a scripted SDK: each step waits for the test, then yields its messages;
// prompts read as they come
// a function in a step runs there, between the messages around it
function scripted(got: string[], steps: Array<() => void>, script: any[][], seen: any[] = [],
                  o: { noState?: boolean } = {}) {
  return ({ prompt, options }: any) => {
    seen.push(options);
    return (async function* () {
      void (async () => { for await (const m of prompt) got.push(m.message.content[0].text); })();
      if (!o.noState) yield state('running');
      for (const msgs of script) {
        await new Promise<void>(r => steps.push(r));
        for (const m of msgs) {
          if (typeof m === 'function') { m(); await sleep(5); continue; }
          yield m;
        }
      }
      await new Promise(() => {});
    })();
  };
}

test('a send parses inject; none means a plain send', () => {
  assert.deepEqual(req({ action: 'send', sid, text: 'hi', images: [], inject: true }),
    { id: 'r', req: { action: 'send', sid, text: 'hi', images: [], inject: true } });
  assert.deepEqual(req({ action: 'send', sid, text: 'hi', images: [] }),
    { id: 'r', req: { action: 'send', sid, text: 'hi', images: [] } });
});

test('the driver asks the CLI for its session state events', async () => {
  const seen: any[] = [];
  const s = new ClaudeCodeDriver([{ id: 'a', configDir: '/c' }], scripted([], [], [], seen) as any)
    .start(sid, 'claude-code', '/tmp', '{}');
  await sleep(20);
  assert.equal(seen[0].env.CLAUDE_CODE_EMIT_SESSION_STATE_EVENTS, '1');
  s.kill();
});

test('an injected prompt that runs as its own turn keeps the session working until idle', async () => {
  const got: string[] = []; const steps: Array<() => void> = [];
  const s = new ClaudeCodeDriver([{ id: 'a', configDir: '/c' }],
    scripted(got, steps, [[result], [result], [state('idle')]]) as any)
    .start(sid, 'claude-code', '/tmp', '{}');
  const seen: boolean[] = [];
  s.events.on('turn', ({ working }: any) => seen.push(working));
  s.send('one'); await sleep(20);
  s.send('also this', [], { inject: true });
  s.send('later'); await sleep(20);
  assert.deepEqual(got, ['one', 'also this']);
  steps.shift()!(); await sleep(20);        // one's result: also this runs on
  assert.deepEqual(seen, [true]);
  assert.deepEqual(got, ['one', 'also this']);
  steps.shift()!(); await sleep(20);        // also this's result
  assert.deepEqual(seen, [true]);
  steps.shift()!(); await sleep(20);        // the CLI is idle: later goes
  assert.deepEqual(got, ['one', 'also this', 'later']);
  assert.deepEqual(seen, [true]);
  s.kill();
});

test('an injected prompt folded into the turn ends with its one result and idle', async () => {
  const got: string[] = []; const steps: Array<() => void> = [];
  const s = new ClaudeCodeDriver([{ id: 'a', configDir: '/c' }],
    scripted(got, steps, [[result, state('idle')]]) as any)
    .start(sid, 'claude-code', '/tmp', '{}');
  const seen: boolean[] = [];
  s.events.on('turn', ({ working }: any) => seen.push(working));
  s.send('one'); await sleep(20);
  s.send('also this', [], { inject: true }); await sleep(20);
  steps.shift()!(); await sleep(20);
  assert.deepEqual(seen, [true, false]);
  s.kill();
});

test('DeferredSession replays a send with inject', async () => {
  const calls: any[] = [];
  const real = { events: new EventEmitter(), send: (t: string, i?: any, o?: any) => calls.push([t, i, o]),
    answerPermission() {}, kill() {} };
  let resolve!: (f: any) => void;
  const d = new DeferredSession(new Promise(r => { resolve = r; }));
  d.send('a', [], { inject: true });
  resolve(() => real);
  await new Promise(r => setImmediate(r));
  assert.deepEqual(calls, [['a', [], { inject: true }]]);
});

test('the harness hands inject from the ship to the session', async () => {
  const calls: any[] = [];
  const driver: Driver = {
    type: 'rec', reportsTurns: true,
    discover: async () => [{ id: 'rec', type: 'rec', name: 'rec', meta: '' }],
    start(): DriverSession {
      return { events: new EventEmitter(), reportsTurns: true,
        send: (t: string, _i?: any, o?: any) => { calls.push([t, o?.inject === true]); },
        answerPermission() {}, kill() {} } as any;
    },
  };
  const ship = new FakeShip(); await ship.listen();
  const harness = new Harness(ship.sockPath, [driver], { reconnectMs: 50 });
  try {
    await harness.start(); await sleep(150);
    ship.sendReq('r1', { action: 'start', sid, agentId: 'rec', cwd: '/tmp', opts: '{}' });
    await sleep(80);
    ship.sendReq('r2', { action: 'send', sid, text: 'now', images: [], inject: true });
    ship.sendReq('r3', { action: 'send', sid, text: 'plain', images: [] });
    await sleep(80);
    assert.deepEqual(calls, [['now', true], ['plain', false]]);
  } finally { await harness.stop(); await ship.close(); }
});

test('with the CLI state events every turn ends at its idle, not at its result', async () => {
  const got: string[] = []; const steps: Array<() => void> = [];
  const s = new ClaudeCodeDriver([{ id: 'a', configDir: '/c' }],
    scripted(got, steps, [[result], [state('idle')]]) as any)
    .start(sid, 'claude-code', '/tmp', '{}');
  const seen: boolean[] = [];
  s.events.on('turn', ({ working }: any) => seen.push(working));
  s.send('one'); await sleep(20);
  steps.shift()!(); await sleep(20);
  assert.deepEqual(seen, [true]);            // a result alone ends nothing
  steps.shift()!(); await sleep(20);
  assert.deepEqual(seen, [true, false]);
  s.kill();
});

test('an inject that races a turn end runs as a turn of its own', async () => {
  const got: string[] = []; const steps: Array<() => void> = [];
  let s: any = null;
  // the CLI had ended the turn (its result and idle not yet read) when
  // the inject came: the CLI then runs it as a new turn
  const inject = () => s.send('late', [], { inject: true });
  s = new ClaudeCodeDriver([{ id: 'a', configDir: '/c' }],
    scripted(got, steps, [[inject, result, state('idle'), state('running'), result, state('idle')]]) as any)
    .start(sid, 'claude-code', '/tmp', '{}');
  const seen: boolean[] = [];
  s.events.on('turn', ({ working }: any) => seen.push(working));
  s.send('one'); await sleep(20);
  steps.shift()!(); await sleep(40);
  assert.deepEqual(got, ['one', 'late']);
  assert.deepEqual(seen, [true, false, true, false]);
  s.kill();
});

test('without the CLI state events an inject waits as a plain send', async () => {
  const got: string[] = []; const steps: Array<() => void> = [];
  const s = new ClaudeCodeDriver([{ id: 'a', configDir: '/c' }],
    scripted(got, steps, [[result], [result]], [], { noState: true }) as any)
    .start(sid, 'claude-code', '/tmp', '{}');
  const seen: boolean[] = [];
  s.events.on('turn', ({ working }: any) => seen.push(working));
  s.send('one'); await sleep(20);
  s.send('now', [], { inject: true }); await sleep(20);
  assert.deepEqual(got, ['one']);
  steps.shift()!(); await sleep(20);
  assert.deepEqual(got, ['one', 'now']);
  assert.deepEqual(seen, [true]);
  steps.shift()!(); await sleep(20);
  assert.deepEqual(seen, [true, false]);
  s.kill();
});

// v0.2.16 review: the CLI may not say idle for a while after a result (a
// background task it waits on; checked against the real CLI, SDK 0.3.173,
// scratchpad r4-turn-probe-*.txt). The turn then ends a moment after the
// result (5 s; shorter here), and a turn the CLI starts by itself (the
// background task's end) shows as working until its own end.
test('a result with no CLI idle ends the turn after a while', async () => {
  const got: string[] = []; const steps: Array<() => void> = [];
  const s: any = new ClaudeCodeDriver([{ id: 'a', configDir: '/c' }],
    scripted(got, steps, [[result], [{ type: 'assistant', message: { content: [{ type: 'text', text: 'later' }] } }, result, state('idle')]]) as any)
    .start(sid, 'claude-code', '/tmp', '{}');
  s.settleMs = 50;
  const seen: boolean[] = [];
  s.events.on('turn', ({ working }: any) => seen.push(working));
  s.send('one'); await sleep(20);
  steps.shift()!(); await sleep(20);
  assert.deepEqual(seen, [true]);
  await sleep(80);
  assert.deepEqual(seen, [true, false]);
  steps.shift()!(); await sleep(30);
  assert.deepEqual(seen, [true, false, true, false]);
  s.kill();
});

test('a new turn after a result (an inject run on its own) keeps working past the wait', async () => {
  const got: string[] = []; const steps: Array<() => void> = [];
  const s: any = new ClaudeCodeDriver([{ id: 'a', configDir: '/c' }],
    scripted(got, steps, [[result, { type: 'system', subtype: 'init', session_id: 'x' }], [result], [state('idle')]]) as any)
    .start(sid, 'claude-code', '/tmp', '{}');
  s.settleMs = 50;
  const seen: boolean[] = [];
  s.events.on('turn', ({ working }: any) => seen.push(working));
  s.send('one'); await sleep(20);
  s.send('also', [], { inject: true });
  steps.shift()!(); await sleep(100);
  assert.deepEqual(seen, [true]);        // the CLI began the inject's turn
  steps.shift()!(); await sleep(20);
  steps.shift()!(); await sleep(20);
  assert.deepEqual(seen, [true, false]);
  s.kill();
});

// a reply is the user's answer to a raised hand, also where the session was
// working already, so no turn mark moves: into the running turn, and after a
// turn that left a background task running
const raise = { type: 'assistant', message: { content: [{ type: 'text', text: '[needs-attention: pick one]' }] } };
for (const [when, script] of [
  ['into the running turn', [raise]],
  ['while a background task runs on', [
    { type: 'system', subtype: 'task_started', task_id: 'b1', description: 'npm test', task_type: 'local_bash' },
    raise, result, state('idle')]],
] as const) test(`a reply sent now clears needs-attention ${when}`, async () => {
  const got: string[] = []; const steps: Array<() => void> = [];
  const s = new ClaudeCodeDriver([{ id: 'a', configDir: '/c' }], scripted(got, steps, [[...script]]) as any)
    .start(sid, 'claude-code', '/tmp', '{}');
  const seen: string[] = []; const turns: boolean[] = [];
  s.events.on('status', ({ attention }: any) => { if (attention !== undefined) seen.push(attention); });
  s.events.on('turn', ({ working }: any) => turns.push(working));
  s.send('one'); await sleep(20);
  steps.shift()!(); await sleep(20);
  assert.deepEqual(seen, ['pick one']);
  s.send('the first', [], { inject: true }); await sleep(20);
  assert.deepEqual(got, ['one', 'the first']);
  assert.deepEqual(turns, [true]);
  assert.deepEqual(seen, ['pick one', '']);
  s.kill();
});
