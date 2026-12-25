import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { setTimeout as sleep } from 'node:timers/promises';
import {
  Goals, goalCommand, parseJudge, judgePrompt, GOAL_TURNS_DEFAULT, GOAL_MAX, type GoalDeps, type GoalState,
} from '../src/goal.js';
import { Harness } from '../src/harness.js';
import { EchoDriver } from '../src/drivers/echo.js';
import { FakeShip } from './fake-ship.js';

const until = async (f: () => boolean, ms = 2000) => {
  const end = Date.now() + ms;
  while (!f()) { if (Date.now() > end) throw new Error('timed out'); await sleep(5); }
};

test('the goal command: set, status, resume, stop and errors', () => {
  assert.equal(goalCommand('set a /goal'), null);
  assert.equal(goalCommand('/goals'), null);
  assert.deepEqual(goalCommand('/goal'), { status: true });
  assert.deepEqual(goalCommand(' /goal stop '), { stop: true });
  assert.deepEqual(goalCommand('/goal resume'), { resume: true });
  assert.deepEqual(goalCommand('/goal make the tests pass'), { start: { goal: 'make the tests pass', turns: GOAL_TURNS_DEFAULT } });
  assert.deepEqual(goalCommand('/goal turns=5 ship it\nand tag it'), { start: { goal: 'ship it\nand tag it', turns: 5 } });
  assert.ok('error' in goalCommand('/goal turns=0 x')!);
  assert.ok('error' in goalCommand('/goal turns=500 x')!);
  // a long brief goes through; past the cap the refusal says how long it was
  assert.ok('start' in goalCommand('/goal ' + 'x'.repeat(11000))!);
  assert.deepEqual(goalCommand('/goal ' + 'x'.repeat(GOAL_MAX + 1)), { error: `/goal: not set, the goal is ${GOAL_MAX + 1} characters and the most is ${GOAL_MAX}` });
  assert.ok('error' in goalCommand('/goal turns=3')!);
});

test('the judge answer is its last verdict line', () => {
  assert.deepEqual(parseJudge('DONE: tests pass'), { kind: 'done', text: 'tests pass' });
  assert.deepEqual(parseJudge('thinking\n**CONTINUE:** run the linter'), { kind: 'continue', text: 'run the linter' });
  assert.deepEqual(parseJudge('blocked - which account?'), { kind: 'blocked', text: 'which account?' });
  assert.equal(parseJudge('it looks fine to me'), null);
  // a long reply is cut to its end
  const p = judgePrompt('g', 'a'.repeat(7000) + 'THE END', 2, 5);
  assert.ok(p.includes('THE END') && p.includes('Turn 2 of at most 5') && p.length < 6300);
});

function rig(answers: Array<string | Error>) {
  const raised: string[] = [];
  const notes: string[] = [], sent: string[] = [], asked: string[] = [];
  let kept: GoalState | null = null;
  let canSend = true;
  const deps: GoalDeps = {
    ask: (_k, _s, prompt) => {
      asked.push(prompt);
      const a = answers.shift();
      if (a === undefined) return new Promise(() => {});
      return a instanceof Error ? Promise.reject(a) : Promise.resolve(a);
    },
    send: (_k, text) => { if (canSend) sent.push(text); return canSend; },
    note: (_k, text) => notes.push(text),
    keep: (_k, g) => { kept = g; },
    raise: (_k, why) => raised.push(why),
  };
  const goals = new Goals(deps);
  const out = (text: string) => goals.output('k', JSON.stringify({ text }));
  return { goals, notes, sent, asked, raised, out, kept: () => kept, block: () => { canSend = false; } };
}

test('a goal runs until the judge says done, telling the log each step', async () => {
  const r = rig(['CONTINUE: now run the tests', 'DONE: all 12 tests pass']);
  r.goals.command('k', goalCommand('/goal turns=5 fix the parser')!);
  assert.match(r.sent[0], /fix the parser/);
  assert.deepEqual(r.kept(), { goal: 'fix the parser', turns: 5, turn: 1 });
  r.out('I fixed it.');
  r.goals.turnEnded('k');
  await until(() => r.sent.length === 2);
  assert.match(r.asked[0], /I fixed it/);
  assert.match(r.sent[1], /turn 2 of 5\] now run the tests/);
  assert.equal(r.kept()?.turn, 2);
  r.goals.turnEnded('k');
  await until(() => !r.goals.has('k'));
  assert.equal(r.kept(), null);
  assert.ok(r.notes.some(n => /goal done after 2 turns: all 12 tests pass/.test(n)), r.notes.join('\n'));
});

test('the budget ends a goal the judge would carry on', async () => {
  const r = rig(['CONTINUE: more']);
  r.goals.command('k', goalCommand('/goal turns=1 x')!);
  r.goals.turnEnded('k');
  await until(() => !r.goals.has('k'));
  assert.equal(r.sent.length, 1);
  assert.ok(r.notes.some(n => /1-turn budget/.test(n)));
});

test('blocked pauses; the owner reply carries on, and an interrupt waits for them', async () => {
  const r = rig(['BLOCKED: which account should it use?', 'CONTINUE: go on', 'DONE: ok']);
  r.goals.command('k', goalCommand('/goal x')!);
  r.goals.turnEnded('k');
  await until(() => r.notes.some(n => /needs you: which account/.test(n)));
  assert.equal(r.goals.state('k')?.paused, 'needs you: which account should it use?');
  // a turn end with no word from the owner asks nothing
  r.goals.turnEnded('k');
  assert.equal(r.asked.length, 1);
  r.goals.sent('k');
  r.goals.turnEnded('k');
  await until(() => r.sent.length === 2);
  // the owner stops the turn: the end of that turn does not carry on
  r.goals.interrupted('k');
  r.goals.turnEnded('k');
  assert.equal(r.asked.length, 2);
  r.goals.command('k', { resume: true });
  await until(() => !r.goals.has('k'));
});

test('a judge that fails or answers nonsense pauses the goal', async () => {
  const r = rig([new Error('timeout'), 'hmm', 'still no']);
  r.goals.command('k', goalCommand('/goal x')!);
  r.goals.turnEnded('k');
  await until(() => r.notes.some(n => /judge did not answer \(timeout\)/.test(n)));
  r.goals.command('k', { resume: true });
  await until(() => r.notes.some(n => /no verdict/.test(n)));
  assert.equal(r.asked.length, 3);   // nonsense is asked once more
});

test('stop drops it, a second goal is refused, and a restored goal waits paused', async () => {
  const r = rig([]);
  r.goals.command('k', goalCommand('/goal x')!);
  r.goals.command('k', goalCommand('/goal y')!);
  assert.ok(r.notes.some(n => /already set/.test(n)));
  r.goals.command('k', { stop: true });
  assert.equal(r.goals.has('k'), false);
  assert.equal(r.kept(), null);
  r.goals.restore('k', { goal: 'x', turns: 9, turn: 4 });
  assert.equal(r.goals.state('k')?.paused, 'the harness restarted');
  r.goals.turnEnded('k');
  assert.equal(r.asked.length, 0);
  // a session that cannot take the first turn sets no goal
  const b = rig([]);
  b.block();
  b.goals.command('k', goalCommand('/goal x')!);
  assert.equal(b.goals.has('k'), false);
});

// an echo agent with a judge that says done at once
class JudgedEcho extends EchoDriver {
  start(...a: Parameters<EchoDriver['start']>) {
    const s = super.start(...a);
    return Object.assign(s, { ask: async () => 'DONE: echoed' });
  }
}

test('the harness runs /goal on a session with a judge', async () => {
  const ship = new FakeShip();
  await ship.listen();
  const harness = new Harness(ship.sockPath, [new JudgedEcho()], {
    reconnectMs: 50, turnQuietMs: 30, stateFile: join(mkdtempSync(join(tmpdir(), 'reins-goal-')), 's.json'),
  } as any);
  await harness.start();
  try {
    await until(() => ship.received.some((m: any) => m.event?.type === 'hello'), 3000);
    const outs = (key: string) => ship.received.filter((m: any) => m.event?.type === 'output' && m.event.sid?.key === key).map((m: any) => m.event.content as string);
    const sid = { controller: '~zod', key: '0v1' };
    ship.sendReq('a', { action: 'start', sid, agentId: 'echo', cwd: '/tmp', opts: '{}' });
    await until(() => ship.received.some((m: any) => m.event?.type === 'status' && m.event.sid?.key === '0v1' && m.event.status === 'running'), 3000);
    ship.sendReq('b', { action: 'send', sid, text: '/goal turns=3 say hi' });
    await until(() => outs('0v1').some(c => c.includes('goal done after 1 turn: echoed')), 3000);
    assert.ok(outs('0v1').some(c => c.includes('[reins goal] say hi')), outs('0v1').join('\n'));
  } finally { await harness.stop(); await ship.close(); }
});

test('/ship is a goal that takes the work to its release, with notes', () => {
  const c = goalCommand('/ship') as any;
  assert.match(c.start.goal, /pull request[\s\S]*CI[\s\S]*Merge[\s\S]*release/);
  assert.match(c.start.goal, /does not cover a force-push/);
  assert.match((goalCommand('/ship no release yet') as any).start.goal, /My notes: no release yet$/);
  assert.ok('error' in goalCommand('/ship ' + 'x'.repeat(GOAL_MAX))!);
  assert.equal(goalCommand('/shipping'), null);
});

test('a goal raises its hand when it needs the owner, not when it is done', async () => {
  const r = rig(['BLOCKED: which account?']);
  r.goals.command('k', goalCommand('/goal x')!);
  r.out('hm'); r.goals.turnEnded('k');
  await until(() => r.raised.length === 1);
  assert.deepEqual(r.raised, ['which account?']);
  const d = rig(['DONE: yes']);
  d.goals.command('k', goalCommand('/goal x')!);
  d.out('ok'); d.goals.turnEnded('k');
  await until(() => d.notes.some(n => n.startsWith('goal done')));
  assert.deepEqual(d.raised, []);
});
