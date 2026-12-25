import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { setTimeout as sleep } from 'node:timers/promises';
import { AUTO_NO_ANSWER, AutoAllow, autoAnswer, waitLabel } from '../src/auto-allow.js';
import { decodeAnswers, splitAnswers } from '../src/driver.js';
import { HARNESS_CONFIG_AGENT, parseConfigRequest } from '../src/harness-config.js';
import { loadConfig, type ConfigSections } from '../src/config.js';
import { Harness } from '../src/harness.js';
import { EchoDriver } from '../src/drivers/echo.js';
import { FakeShip } from './fake-ship.js';

test('a plain request is allowed by its own reqId, once, never always', () => {
  assert.equal(autoAnswer('perm-3+always', 'Bash', '{"command":"ls"}'), 'perm-3+always');
});

test('a question is answered with the no-answer line for each question it asked', () => {
  const input = JSON.stringify({ questions: [{ question: 'Which branch?' }, { question: 'Push it?' }] });
  const a = autoAnswer('perm-1+answers', 'AskUserQuestion', input);
  const { reqId, answers } = splitAnswers(a);
  assert.equal(reqId, 'perm-1+answers');
  assert.deepEqual(decodeAnswers(answers!, JSON.parse(input)), { 'Which branch?': AUTO_NO_ANSWER, 'Push it?': AUTO_NO_ANSWER });
  // no questions to answer: a plain allow
  assert.equal(autoAnswer('perm-2+answers', 'AskUserQuestion', '{}'), 'perm-2+answers');
});

test('wait labels', () => {
  assert.equal(waitLabel(30), '30 s');
  assert.equal(waitLabel(120), '2 min');
  assert.equal(waitLabel(90), '1 min 30 s');
});

test('the timer allows after the wait; an answer, a turn end or turning it off cancels it', async () => {
  let secs: number | null = 2;
  const fired: string[] = [];
  const a = new AutoAllow(() => secs, (key, answer) => fired.push(`${key} ${answer}`), 10);
  a.asked('s1', 'perm-1', 'Bash', '{}');
  a.asked('s1', 'perm-2+always', 'Edit', '{}');
  a.asked('s2', 'perm-1', 'Bash', '{}');
  a.answered('s1', 'perm-2+always:always');   // the ship's answer, with always on it
  a.dropped('s2');
  await sleep(60);
  assert.deepEqual(fired, ['s1 perm-1']);
  assert.equal(a.open('s1'), 0);
  a.asked('s1', 'perm-3', 'Bash', '{}');
  a.clear();
  await sleep(60);
  assert.deepEqual(fired, ['s1 perm-1']);
  // off: nothing is timed
  secs = null;
  a.asked('s1', 'perm-4', 'Bash', '{}');
  assert.equal(a.open('s1'), 0);
});

test('settings take autoAllowSeconds: null or 10 to 540 whole seconds', () => {
  const OFF: ConfigSections = { claudeCaps: null, backups: null, shell: false, shellControllers: [], autoAllowSeconds: null };
  const r = (v: unknown) => parseConfigRequest(JSON.stringify({ action: 'set', autoAllowSeconds: v }), OFF);
  assert.deepEqual(r(120), { action: 'set', patch: { autoAllowSeconds: 120 } });
  assert.deepEqual(r(null), { action: 'set', patch: { autoAllowSeconds: null } });
  for (const bad of [9, 541, 30.5, '60', true]) assert.ok('error' in r(bad), String(bad));
});

test('loading drops a bad autoAllowSeconds with a warning', () => {
  const d = mkdtempSync(join(tmpdir(), 'reins-aa-'));
  const p = join(d, 'harness.json');
  writeFileSync(p, JSON.stringify({ autoAllowSeconds: 5 }));
  const warned: string[] = [];
  assert.equal(loadConfig(p, w => warned.push(w)).autoAllowSeconds, null);
  assert.ok(warned.some(w => w.includes('autoAllowSeconds')));
  writeFileSync(p, JSON.stringify({ autoAllowSeconds: 60 }));
  assert.equal(loadConfig(p, () => {}).autoAllowSeconds, 60);
});

// the harness end to end: echo asks on "permit"; a second is 10 ms here
async function rig(cfg: object) {
  const dir = mkdtempSync(join(tmpdir(), 'reins-aa-h-'));
  const cfgPath = join(dir, 'harness.json');
  writeFileSync(cfgPath, JSON.stringify(cfg), { mode: 0o600 });
  const ship = new FakeShip();
  await ship.listen();
  const harness = new Harness(ship.sockPath, [new EchoDriver()],
    { reconnectMs: 50, cfg: loadConfig(cfgPath, () => {}), cfgPath, stateFile: join(dir, 'state.json'), autoAllowUnitMs: 10 });
  await harness.start();
  await sleep(150);
  const evs = () => ship.received.filter((m: any) => 'event' in m).map((m: any) => m.event);
  const outs = (key: string) => evs().filter((e: any) => e.sid?.key === key && e.type === 'output').map((e: any) => e.content as string);
  return { ship, harness, evs, outs, done: async () => { await harness.stop(); await ship.close(); } };
}

test('an unanswered request is allowed by the harness, with a note in the log', async () => {
  const r = await rig({ autoAllowSeconds: 10 });
  try {
    const sid = { controller: '~zod', key: '0v1' };
    r.ship.sendReq('a', { action: 'start', sid, agentId: 'echo', cwd: '/tmp', opts: '{}' });
    await sleep(80);
    r.ship.sendReq('b', { action: 'send', sid, text: 'please permit this' });
    await sleep(60);
    assert.ok(!r.outs('0v1').some(c => c.includes('permission allow received')), 'not before the wait');
    await sleep(200);
    const o = r.outs('0v1');
    assert.ok(o.some(c => c.includes('auto-allowed dangerous-tool: no answer in 10 s')), o.join('\n'));
    assert.ok(o.some(c => c.includes('permission allow received')));
  } finally { await r.done(); }
});

test('an answer from the ship stops the timer; turned off from settings, nothing is allowed', async () => {
  const r = await rig({ autoAllowSeconds: 10 });
  try {
    const sid = { controller: '~zod', key: '0v1' };
    r.ship.sendReq('a', { action: 'start', sid, agentId: 'echo', cwd: '/tmp', opts: '{}' });
    await sleep(80);
    r.ship.sendReq('b', { action: 'send', sid, text: 'please permit this' });
    await sleep(30);
    r.ship.sendReq('c', { action: 'permission', sid, reqId: 'perm-1', verdict: 'deny' });
    await sleep(250);
    assert.ok(!r.outs('0v1').some(c => c.includes('auto-allowed')));
    // off, live
    r.ship.sendReq('d', { action: 'start', sid: { controller: '~zod', key: '0vc' }, agentId: HARNESS_CONFIG_AGENT, cwd: '',
      opts: JSON.stringify({ action: 'set', autoAllowSeconds: null }), owner: true });
    const applied = () => r.outs('0vc').map(c => JSON.parse(c)).find((c: any) => c.harnessConfig);
    for (let i = 0; i < 100 && !applied(); i++) await sleep(50);   // a loaded CI machine is slow
    assert.deepEqual(applied()?.applied, ['autoAllowSeconds']);
    r.ship.sendReq('e', { action: 'send', sid, text: 'permit again' });
    await sleep(250);
    assert.ok(!r.outs('0v1').some(c => c.includes('auto-allowed')));
  } finally { await r.done(); }
});
