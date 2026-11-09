import test from 'node:test';
import assert from 'node:assert/strict';
import { setTimeout as sleep } from 'node:timers/promises';
import { ClaudeCodeDriver } from '../src/drivers/claude-code.js';

const sid = { controller: '~zod', key: '0v1' };
const accounts = [{ id: 'personal', configDir: '/c/p' }];

// yields each step; a number is a pause in ms
function scripted(steps: any[]) {
  return ({ prompt }: any) => (async function* () {
    for await (const _m of prompt) {
      for (const s of steps) { if (typeof s === 'number') await sleep(s); else yield s; }
      return;
    }
  })();
}

async function run(steps: any[], wait = 100) {
  const s = new ClaudeCodeDriver(accounts, scripted(steps) as any).start(sid, 'claude-code', '/tmp', '{}');
  const outs: any[] = [];
  s.events.on('output', (e: any) => outs.push(JSON.parse(e.content)));
  s.send('go');
  await sleep(wait);
  s.kill();
  return outs;
}

const started = { type: 'system', subtype: 'task_started', task_id: 'a1', tool_use_id: 'tu1',
  description: 'Find the bug', subagent_type: 'Explore', prompt: 'look' };
const sub = (content: any[]) => ({ type: 'assistant', parent_tool_use_id: 'tu1', message: { content } });

test('a subagent shows as start, activity and finish blocks, never its own stream', async () => {
  const outs = await run([
    { type: 'assistant', parent_tool_use_id: null, message: { content: [
      { type: 'tool_use', id: 'tu1', name: 'Task', input: { description: 'Find the bug', subagent_type: 'Explore' } }] } },
    started,
    sub([{ type: 'text', text: 'I will look in src.\nStarting with the parser that seems likely to be at fault here because ' + 'x'.repeat(200) }]),
    sub([{ type: 'tool_use', id: 's1', name: 'Grep', input: { pattern: 'TODO' } }]),
    { type: 'user', parent_tool_use_id: 'tu1', message: { content: [{ type: 'tool_result', tool_use_id: 's1', content: 'lots' }] } },
    { type: 'system', subtype: 'task_notification', task_id: 'a1', tool_use_id: 'tu1', status: 'completed',
      output_file: '/x', summary: 'Found it in parser.ts', usage: { total_tokens: 1234, tool_uses: 3, duration_ms: 72000 } },
  ]);
  const t0 = Date.now();
  const subs = outs.filter(o => o.subagent).map(o => o.subagent);
  // every block carries when the task started here, the same each time, so a
  // client's timer counts from it rather than from when it looked
  const startedAt = subs[0].startedAt;
  assert.ok(typeof startedAt === 'number' && startedAt <= t0 && t0 - startedAt < 10_000, String(startedAt));
  assert.ok(subs.every(x => x.startedAt === startedAt));
  assert.deepEqual(subs[0], { id: 'a1', type: 'Explore', description: 'Find the bug', status: 'running', activity: '', startedAt });
  assert.deepEqual(subs.at(-1), { id: 'a1', type: 'Explore', description: 'Find the bug', status: 'done',
    activity: 'Grep TODO', tokens: 1234, durationMs: 72000, summary: 'Found it in parser.ts', startedAt });
  // the subagent's text, tool call and result never reach the log
  assert.ok(!outs.some(o => o.text));
  assert.ok(!outs.some(o => o.tool?.id === 's1' || o.toolResult?.id === 's1'));
  assert.ok(outs.some(o => o.tool?.id === 'tu1'));   // the parent's Task call does
});

test('progress is throttled to one block per subagent per 2 s, with the latest kept', async () => {
  const progress = (n: number) => ({ type: 'system', subtype: 'task_progress', task_id: 'a1', tool_use_id: 'tu1',
    description: 'Find the bug', subagent_type: 'Explore', last_tool_name: `Tool${n}`,
    usage: { total_tokens: n * 100, tool_uses: n, duration_ms: n * 1000 } });
  const steps: any[] = [started];
  for (let n = 1; n <= 30; n++) { steps.push(progress(n), 10); }
  steps.push(...Array.from({ length: 50 }, () => sub([{ type: 'text', text: 'chatter' }])), 2500);
  const outs = await run(steps, 2700);
  const subs = outs.filter(o => o.subagent).map(o => o.subagent);
  assert.ok(subs.length <= 3, `got ${subs.length} blocks`);
  assert.equal(subs.at(-1).activity, 'chatter');   // the trailing block carries the newest state
  assert.equal(subs.at(-1).tokens, 3000);
});

test('task_updated ends a subagent that never sends a notification; housekeeping tasks are hidden', async () => {
  const outs = await run([
    started,
    { type: 'system', subtype: 'task_updated', task_id: 'a1', patch: { status: 'killed' } },
    { type: 'system', subtype: 'task_started', task_id: 'h1', description: 'tidy', skip_transcript: true },
  ]);
  const subs = outs.filter(o => o.subagent).map(o => o.subagent);
  assert.deepEqual(subs.map(s => [s.id, s.status]), [['a1', 'running'], ['a1', 'stopped']]);
});

test('identical progress sends nothing new, and blocks are at most one per 5 s', async () => {
  const same = { type: 'system', subtype: 'task_progress', task_id: 'a1', tool_use_id: 'tu1',
    description: 'Find the bug', subagent_type: 'Explore', last_tool_name: 'Grep' };
  const steps: any[] = [started];
  for (let n = 0; n < 20; n++) steps.push(same, 150);   // ~3 s of the same state
  const outs = await run([...steps, sub([{ type: 'text', text: 'new state' }]), 300], 3600);
  const subs = outs.filter(o => o.subagent?.status === 'running').map(o => o.subagent);
  // the start, then nothing: 5 s has not passed and a repeat is never resent
  assert.deepEqual(subs.map(s => s.activity), ['']);
});

test('a killed session stops its running subagents with a final block', async () => {
  const s = new ClaudeCodeDriver(accounts, scripted([started, 150]) as any).start(sid, 'claude-code', '/tmp', '{}');
  const outs: any[] = [];
  const order: string[] = [];
  s.events.on('output', (e: any) => { outs.push(JSON.parse(e.content)); order.push('output'); });
  s.events.on('status', (e: any) => order.push(e.status));
  s.send('go');
  await sleep(50);
  s.kill();
  await sleep(300);
  const subs = outs.filter(o => o.subagent).map(o => o.subagent);
  assert.deepEqual(subs.map(x => x.status), ['running', 'stopped']);
  assert.equal(order.at(-1), 'killed', order.join(','));   // nothing after the terminal status
});

test('a summarized subagent is dropped; its late stream is still consumed', async () => {
  const { Subagents } = await import('../src/subagents.js');
  const sent: any[] = [];
  const subs = new Subagents(c => sent.push(JSON.parse(c).subagent));
  for (let i = 0; i < 50; i++) {
    subs.handle({ ...started, task_id: `a${i}`, tool_use_id: `tu${i}` });
    subs.handle({ type: 'system', subtype: 'task_notification', task_id: `a${i}`, status: 'completed', summary: 'ok' });
  }
  assert.equal((subs as any).subs.size, 0);
  assert.equal((subs as any).byToolUse.size, 0);
  assert.equal(subs.handle({ ...sub([{ type: 'text', text: 'late' }]), parent_tool_use_id: 'tu3' }), true);
  assert.equal(subs.anyRunning(), false);
  // one still running is found by its tool use, and keeps the session working
  subs.handle({ ...started, task_id: 'live', tool_use_id: 'tuL' });
  subs.handle({ ...sub([{ type: 'tool_use', id: 'x', name: 'Grep', input: { pattern: 'p' } }]), parent_tool_use_id: 'tuL' });
  assert.equal(subs.anyRunning(), true);
  subs.stopAll();
  assert.equal(sent.filter(s => s.id === 'live').at(-1).status, 'stopped');
});

test('running lists what still runs, oldest first, for an update to name', async () => {
  const { Subagents } = await import('../src/subagents.js');
  const subs = new Subagents(() => {});
  subs.handle({ type: 'system', subtype: 'task_started', task_id: 'b1', description: 'poll TestFlight', task_type: 'local_bash' });
  await sleep(5);
  subs.handle({ ...started, task_id: 'a2', tool_use_id: 'tu2' });
  subs.handle({ ...started, task_id: 'a3', tool_use_id: 'tu3' });
  subs.handle({ type: 'system', subtype: 'task_notification', task_id: 'a3', status: 'completed', summary: 'ok' });
  const r = subs.running();
  assert.deepEqual(r.map(x => [x.type, x.description]), [['local_bash', 'poll TestFlight'], ['Explore', 'Find the bug']]);
  assert.ok(r[0]!.startedAt < r[1]!.startedAt);
  subs.stopAll();
  assert.deepEqual(subs.running(), []);
});
