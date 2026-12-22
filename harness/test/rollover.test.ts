import test from 'node:test';
import assert from 'node:assert/strict';
import { EventEmitter } from 'node:events';
import { mkdtempSync, readFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { setTimeout as sleep } from 'node:timers/promises';
import { FakeShip } from './fake-ship.js';
import { Harness } from '../src/harness.js';
import type { Driver } from '../src/driver.js';
import { askSummary, carriedPreamble, summaryIn, SUMMARY_PROMPT } from '../src/rollover.js';
import { stopTaskCommand } from '../src/driver.js';

test('the summary is the last handoff block, or all the text without tags', () => {
  assert.equal(summaryIn('thinking\n<handoff>old</handoff>\nmore\n<handoff>\n the one \n</handoff>\nbye'), 'the one');
  assert.equal(summaryIn('  just prose  '), 'just prose');
  assert.equal(summaryIn(''), '');
  assert.match(carriedPreamble('S'), /carries on from an earlier one[\s\S]*<handoff>\nS\n<\/handoff>$/);
});

// a session that answers a prompt with [says], then goes idle
function talker(says: string[] | null, o: { end?: boolean } = {}) {
  const events = new EventEmitter();
  const sent: string[] = [];
  const s: any = { events, sent, killed: false, answerPermission() {},
    send(t: string) {
      sent.push(t);
      queueMicrotask(() => {
        events.emit('turn', { working: true });
        if (o.end) return events.emit('status', { status: 'failed', detail: 'x' });
        if (says === null) return;
        for (const t of says) events.emit('output', { content: JSON.stringify({ text: t }) });
        events.emit('output', { content: JSON.stringify({ tool: { name: 'Read' } }) });
        events.emit('turn', { working: false });
      });
    },
    kill() { s.killed = true; events.emit('status', { status: 'killed', detail: '' }); } };
  return s;
}

test('a session is asked for its summary and answers with what it said until idle', async () => {
  const s = talker(['Here it is.', '<handoff>goal: ship it\nnext: tests</handoff>']);
  assert.equal(await askSummary(s, 1000), 'goal: ship it\nnext: tests');
  assert.equal(s.sent[0], SUMMARY_PROMPT);
  assert.equal(s.events.listenerCount('output'), 0);   // nothing left listening
  await assert.rejects(askSummary(talker([]), 1000), /wrote no summary/);
  await assert.rejects(askSummary(talker(null), 60), /took too long/);
  await assert.rejects(askSummary(talker(['x'], { end: true }), 1000), /ended before its summary/);
});

// a Claude-like driver whose sessions answer the summary prompt
function claudeLike(answer: string[] | null = ['<handoff>THE SUMMARY</handoff>']) {
  const started: any[] = [];
  const d: Driver = {
    type: 'claude-code', reportsTurns: true,
    discover: async () => [{ id: 'claude-code', type: 'claude-code', name: 'Claude', meta: '{}' }],
    start: (sid: any, _a: any, cwd: string, opts: string) => {
      const s = talker(answer);
      Object.assign(s, { sid, cwd, opts: JSON.parse(opts), stopped: [] as string[], stopTask(id: string) { s.stopped.push(id); } });
      started.push(s);
      queueMicrotask(() => {
        s.events.emit('status', { status: 'running', detail: '' });
        s.events.emit('output', { content: JSON.stringify({ claudeSession: `cs-${started.length}` }) });
      });
      return s;
    },
  } as any;
  return { d, started };
}
const until = async (ok: () => boolean, ms = 5000) => {
  const end = Date.now() + ms;
  while (!ok()) { if (Date.now() > end) throw new Error('timed out'); await sleep(10); }
};
const A = { controller: '~zod', key: '0va' }, B = { controller: '~zod', key: '0vb' };
async function up(d: Driver, extra: object = {}) {
  const ship = new FakeShip();
  await ship.listen();
  const file = join(mkdtempSync(join(tmpdir(), 'reins-roll-')), 'sessions.json');
  const harness = new Harness(ship.sockPath, [d], { reconnectMs: 50, stateFile: file, ...extra } as any);
  await harness.start();
  const evs = () => ship.received.filter((m: any) => 'event' in m).map((m: any) => m.event);
  await until(() => evs().some((e: any) => e.type === 'hello'));
  return { ship, harness, file, evs };
}

test('a rollover ends the old session and starts the new one with its summary', async () => {
  const { d, started } = claudeLike();
  const h = await up(d);
  try {
    h.ship.sendReq('r1', { action: 'start', sid: A, agentId: 'claude-code', cwd: '/w/p', opts: JSON.stringify({ account: 'a', model: 'm' }) });
    await until(() => h.evs().some((e: any) => e.type === 'output' && e.sid?.key === '0va' && e.content.includes('cs-1')));
    h.ship.sendReq('r2', { action: 'start', sid: B, agentId: 'claude-code', cwd: '/w/p',
      opts: JSON.stringify({ account: 'a', model: 'm', rolloverFrom: '~zod/0va' }) });
    const notes = (key: string) => h.evs().filter((e: any) => e.type === 'output' && e.sid.key === key)
      .map((e: any) => JSON.parse(e.content).note).filter(Boolean);
    await until(() => started.length === 2 && notes('0vb').some((n: string) => /carrying on from an earlier session/.test(n)));
    assert.equal(started.length, 2);
    assert.equal(started[0].sent[0], SUMMARY_PROMPT);
    assert.equal(started[0].killed, true);
    assert.match(started[1].opts.preamble, /<handoff>\nTHE SUMMARY\n<\/handoff>/);
    assert.equal(started[1].opts.rolloverFrom, undefined);
    assert.equal(started[1].opts.model, 'm');
    assert.equal(started[1].cwd, '/w/p');
    assert.deepEqual(notes('0va'), ['writing a handoff summary for a fresh session', 'continued in a fresh session; this one is closed']);
    assert.ok(notes('0vb').some((n: string) => /carrying on from an earlier session/.test(n)));
    // only the new one is kept for a resume, and without the rollover key
    const kept = JSON.parse(readFileSync(h.file, 'utf8')).sessions;
    assert.deepEqual(kept.map((k: any) => k.sid.key), ['0vb']);
    assert.equal(kept[0].opts.rolloverFrom, undefined);
    assert.equal(kept[0].opts.preamble, undefined);
  } finally { await h.harness.stop(); await h.ship.close(); }
});

test('a rollover that cannot be made fails the new session and leaves the old one alone', async () => {
  const { d, started } = claudeLike([]);   // says nothing
  const h = await up(d);
  try {
    h.ship.sendReq('r1', { action: 'start', sid: A, agentId: 'claude-code', cwd: '/w/p', opts: '{}' });
    await until(() => h.evs().some((e: any) => e.type === 'output' && e.sid?.key === '0va' && e.content.includes('cs-1')));
    h.ship.sendReq('r2', { action: 'start', sid: B, agentId: 'claude-code', cwd: '/w/p', opts: JSON.stringify({ rolloverFrom: '~zod/0va' }) });
    h.ship.sendReq('r3', { action: 'start', sid: { controller: '~zod', key: '0vc' }, agentId: 'claude-code', cwd: '/w/p', opts: JSON.stringify({ rolloverFrom: '~zod/0vnone' }) });
    h.ship.sendReq('r4', { action: 'start', sid: { controller: '~nec', key: '0vd' }, agentId: 'claude-code', cwd: '/w/p', opts: JSON.stringify({ rolloverFrom: '~zod/0va' }) });
    const failed = (key: string) => h.evs().filter((e: any) => e.type === 'status' && e.sid.key === key).at(-1);
    await until(() => failed('0vb')?.status === 'failed' && failed('0vc')?.status === 'failed' && failed('0vd')?.status === 'failed');
    assert.equal(started.length, 1);
    assert.equal(started[0].killed, false);
    assert.match(failed('0vb').detail, /wrote no summary/);
    assert.match(failed('0vc').detail, /no live session/);
    assert.match(failed('0vd').detail, /another controller/);
    assert.equal(failed('0vb').status, 'failed');
  } finally { await h.harness.stop(); await h.ship.close(); }
});

test('"/stop-task <id>" stops that task and opens no turn', async () => {
  assert.equal(stopTaskCommand('/stop-task abc-123'), 'abc-123');
  assert.equal(stopTaskCommand(' /stop-task  t1 '), 't1');
  for (const t of ['/stop-task', '/stop-task a b', 'stop-task a', '/stop-task ../x', 'please /stop-task a']) assert.equal(stopTaskCommand(t), null, t);
  const { d, started } = claudeLike();
  const h = await up(d);
  try {
    h.ship.sendReq('r1', { action: 'start', sid: A, agentId: 'claude-code', cwd: '/w/p', opts: '{}' });
    await until(() => started.length === 1);
    h.ship.sendReq('r2', { action: 'send', sid: A, text: '/stop-task task-9', images: [], inject: true });
    await until(() => started[0].stopped.length === 1);
    assert.deepEqual(started[0].stopped, ['task-9']);
    assert.deepEqual(started[0].sent, []);
  } finally { await h.harness.stop(); await h.ship.close(); }
});

test('a rollover\'s summary is kept until the first message has carried it, and a restart before then starts with it', async () => {
  // sessions here name no conversation until told to, as before a first message
  const started: any[] = [];
  const d: Driver = {
    type: 'claude-code', reportsTurns: true,
    discover: async () => [{ id: 'claude-code', type: 'claude-code', name: 'Claude', meta: '{}' }],
    start: (sid: any, _a: any, cwd: string, opts: string) => {
      const s = talker(['<handoff>THE SUMMARY</handoff>']);
      Object.assign(s, { sid, cwd, opts: JSON.parse(opts) });
      started.push(s);
      queueMicrotask(() => {
        s.events.emit('status', { status: 'running', detail: '' });
        if (sid.key === '0va') s.events.emit('output', { content: JSON.stringify({ claudeSession: 'cs-old' }) });
      });
      return s;
    },
  } as any;
  const h = await up(d);
  h.ship.sendReq('r1', { action: 'start', sid: A, agentId: 'claude-code', cwd: '/w/p', opts: '{}' });
  await until(() => h.evs().some((e: any) => e.type === 'output' && e.sid?.key === '0va' && e.content.includes('cs-old')));
  h.ship.sendReq('r2', { action: 'start', sid: B, agentId: 'claude-code', cwd: '/w/p', opts: JSON.stringify({ model: 'm', rolloverFrom: '~zod/0va' }) });
  const kept = () => JSON.parse(readFileSync(h.file, 'utf8')).sessions;
  await until(() => started.length === 2 && kept().length === 1 && kept()[0].sid.key === '0vb' && typeof kept()[0].opts.carried === 'string');
  assert.deepEqual(kept().map((k: any) => k.sid.key), ['0vb']);
  assert.match(kept()[0].opts.carried, /THE SUMMARY/);
  assert.equal(kept()[0].claudeSession, undefined);
  // the harness dies before any message: the state file stays as it was
  const saved = readFileSync(h.file);
  await h.harness.stop(); await h.ship.close();
  (await import('node:fs')).writeFileSync(h.file, saved);
  const ship2 = new FakeShip(); await ship2.listen();
  const again = new Harness(ship2.sockPath, [d], { reconnectMs: 50, stateFile: h.file } as any);
  await again.start();
  await until(() => started.length === 3);
  try {
    const back = started.at(-1);
    assert.equal(back.sid.key, '0vb');
    assert.match(back.opts.preamble, /THE SUMMARY/);
    assert.equal(back.opts.resume, undefined);
    assert.equal(back.opts.carried, undefined);
    assert.equal(back.opts.model, 'm');
    // its first message takes the summary along, but it stays kept until
    // the conversation that message went into is on record
    ship2.sendReq('r3', { action: 'send', sid: B, text: 'hello', images: [] });
    await until(() => back.sent.length === 1);
    assert.match(kept()[0].opts.carried, /THE SUMMARY/);
    back.events.emit('output', { content: JSON.stringify({ claudeSession: 'cs-new' }) });
    await until(() => kept()[0].claudeSession === 'cs-new');
    assert.equal(kept()[0].opts.carried, undefined);
    assert.equal(kept()[0].claudeSession, 'cs-new');
  } finally { await again.stop(); await ship2.close(); }
});
