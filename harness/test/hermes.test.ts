import test from 'node:test';
import assert from 'node:assert/strict';
import { setTimeout as sleep } from 'node:timers/promises';
import { fileURLToPath } from 'node:url';
import { HermesDriver } from '../src/drivers/hermes.js';
import { waitFor } from './wait.js';

const fake = fileURLToPath(new URL('./fake-acp.mjs', import.meta.url));
const sid = { controller: '~zod', key: '0v1' };
let refreshes = 0;
const ok = { check: () => null, refresh: async () => { refreshes++; } };

function collect(s: any) {
  const ev: any[] = [];
  for (const k of ['output', 'status', 'permission-request']) s.events.on(k, (e: any) => ev.push([k, e]));
  return ev;
}

const outputs = (ev: any[]) => ev.filter(([k]) => k === 'output').map(([, e]) => JSON.parse(e.content).text).filter(t => t !== undefined);
const turnDone = (ev: any[], n = 1) => ev.filter(([k, e]) => k === 'status' && e.detail === 'turn done').length >= n;
const perm = (ev: any[]) => ev.find(([k]) => k === 'permission-request')?.[1];

test('a turn coalesces chunks into one output and ends with turn done', async () => {
  const s = new HermesDriver(process.execPath, ok, [fake]).start(sid, 'hermes', '/tmp', '{}');
  const ev = collect(s);
  try {
    refreshes = 0;
    s.send('there');
    await waitFor(() => turnDone(ev) && refreshes > 0, 10_000, 'turn done');
    assert.equal(refreshes, 1);
    assert.deepEqual(outputs(ev), ['hello there']);
  } finally { s.kill(); }
});

test('opts.env is allow-listed: FLEET_WHO passes, other keys are dropped', async () => {
  const s = new HermesDriver(process.execPath, ok, [fake]).start(sid, 'hermes', '/tmp',
    JSON.stringify({ env: { FLEET_WHO: '~fus', REINS_EVIL: 'yes' } }));
  const ev = collect(s);
  try {
    s.send('showenv');
    await waitFor(() => turnDone(ev), 10_000, 'turn done');
    assert.deepEqual(outputs(ev), ['hello showenv env ~fus/undefined']);
  } finally { s.kill(); }
});

test('permission requests map to reins verdicts', async () => {
  const s = new HermesDriver(process.execPath, ok, [fake]).start(sid, 'hermes', '/tmp', '{}');
  const ev = collect(s);
  try {
    s.send('permit me');
    await waitFor(() => perm(ev), 10_000, 'a permission request');
    const req = perm(ev);
    assert.equal(req.tool, 'rm -rf /tmp/x');
    s.answerPermission(req.reqId, 'allow');
    await waitFor(() => ev.some(([k, e]) => k === 'output' && e.content.includes('perm ok')), 10_000, 'perm ok');
  } finally { s.kill(); }
});

test('a prompt sent while a turn waits on a permission declines it and goes next, not refused', async () => {
  const s = new HermesDriver(process.execPath, ok, [fake]).start(sid, 'hermes', '/tmp', '{}');
  const ev = collect(s);
  try {
    s.send('permit me');
    await waitFor(() => perm(ev), 10_000, 'a permission request');
    s.send('next');
    await waitFor(() => turnDone(ev, 2), 10_000, 'both turns done');
    assert.ok(!ev.some(([k, e]) => k === 'status' && String(e.detail).startsWith('turn failed')), 'not refused');
    assert.ok(ev.some(([k, e]) => k === 'output' && JSON.parse(e.content).note?.startsWith('declined')));
    assert.deepEqual(outputs(ev).filter(Boolean), ['hello permit me', 'perm no', 'hello next']);
  } finally { s.kill(); }
});

test('cap refusal fails the start without spawning', async () => {
  const capped = { check: () => 'over daily cap ($5.00)', refresh: async () => {} };
  const s = new HermesDriver('/nonexistent/hermes', capped).start(sid, 'hermes', '/tmp', '{}');
  const ev = collect(s);
  await waitFor(() => ev.some(([k, e]) => k === 'status' && e.status === 'failed'));
  assert.ok(ev.some(([k, e]) => k === 'status' && e.status === 'failed' && e.detail.includes('cap')));
});

test('kill emits exactly one terminal status', async () => {
  const s = new HermesDriver(process.execPath, ok, [fake]).start(sid, 'hermes', '/tmp', '{}');
  const ev = collect(s);
  const terminal = () => ev.filter(([k, e]) => k === 'status' && ['done', 'failed', 'killed'].includes(e.status));
  try {
    s.send('there');
    await waitFor(() => turnDone(ev), 10_000, 'turn done');
  } finally { s.kill(); }
  await waitFor(() => terminal().length > 0);
  await sleep(100);   // nothing further comes
  assert.equal(terminal().length, 1);
  assert.equal(terminal()[0][1].status, 'killed');
});

test('an empty cwd fails the start without spawning', async () => {
  const s = new HermesDriver('/nonexistent/hermes', ok).start(sid, 'hermes', '', '{}');
  const ev = collect(s);
  await waitFor(() => ev.length > 0);
  assert.deepEqual(ev.map(([, e]) => [e.status, e.detail]), [['failed', 'no directory to work in']]);
});

test('kill before the deferred spawn never starts the child', async () => {
  const s = new HermesDriver('/nonexistent/hermes', ok).start(sid, 'hermes', '/tmp', '{}');
  const ev = collect(s);
  s.kill();
  await sleep(50);
  assert.deepEqual(ev.map(([, e]) => e.status), ['killed']);
});

test('child exiting mid-turn ends the session and later sends do not hang', async () => {
  // the child inherits the harness env (opts.env cannot carry this)
  process.env.FAKE_EXIT = '1';
  const s = new HermesDriver(process.execPath, ok, [fake]).start(sid, 'hermes', '/tmp', '{}');
  const ev = collect(s);
  const statuses = () => ev.filter(([k]) => k === 'status').map(([, e]) => e.status);
  try {
    s.send('there');
    await waitFor(() => statuses().includes('failed'), 10_000, 'the session to fail');
    assert.deepEqual(statuses(), ['running', 'failed']);
    s.send('again');
    await sleep(50);
    assert.deepEqual(statuses(), ['running', 'failed']);
  } finally { delete process.env.FAKE_EXIT; s.kill(); }
});

test('a turn reports its tokens and OpenRouter cost as a usage block', async () => {
  const s = new HermesDriver(process.execPath, ok, [fake]).start(sid, 'hermes', '/tmp', '{}');
  const ev = collect(s);
  const usage = () => ev.filter(([k, e]) => k === 'output' && e.content.includes('"usage"')).map(([, e]) => JSON.parse(e.content).usage);
  try {
    s.send('usage one');
    await waitFor(() => turnDone(ev, 1), 10_000, 'turn one');
    s.send('usage two');
    await waitFor(() => turnDone(ev, 2), 10_000, 'turn two');
    s.send('tokens only');
    await waitFor(() => turnDone(ev, 3), 10_000, 'turn three');
    const us = usage();
    assert.equal(us.length, 3);
    assert.deepEqual(us[0], { inputTokens: 100, outputTokens: 50, cacheRead: 25, cacheWrite: 0, costUsd: 0.12 });
    assert.equal(us[1].costUsd.toFixed(2), '0.12');   // the cost is cumulative; each turn reports its share
    assert.deepEqual(us[2], { inputTokens: 20, outputTokens: 10, cacheRead: 0, cacheWrite: 0 });
  } finally { s.kill(); }
});

test('an allow_always option is offered and picked by ":always"', async () => {
  const s = new HermesDriver(process.execPath, ok, [fake]).start(sid, 'hermes', '/tmp', '{}');
  const ev = collect(s);
  try {
    s.send('permit always');
    await waitFor(() => perm(ev), 10_000, 'a permission request');
    const req = perm(ev);
    assert.match(req.reqId, /\+always$/);
    s.answerPermission(`${req.reqId}:always`, 'allow');
    await waitFor(() => ev.some(([k, e]) => k === 'output' && e.content.includes('perm ever')), 10_000, 'perm ever');
  } finally { s.kill(); }
});

test('a plain allow never picks allow_always, even when it is the only allow', async () => {
  const s = new HermesDriver(process.execPath, ok, [fake]).start(sid, 'hermes', '/tmp', '{}');
  const ev = collect(s);
  try {
    s.send('permit always only');
    await waitFor(() => perm(ev), 10_000, 'a permission request');
    s.answerPermission(perm(ev).reqId, 'allow');
    await waitFor(() => ev.some(([k, e]) => k === 'output' && e.content.includes('perm cancelled')), 10_000, 'perm cancelled');
  } finally { s.kill(); }
});

// a start with FAKE_CAPS set for the fake's spawn only
function startWith(caps: string, opts: object) {
  const saved = process.env.FAKE_CAPS;
  process.env.FAKE_CAPS = caps;
  const s = new HermesDriver(process.execPath, ok, [fake]).start(sid, 'hermes', '/tmp', JSON.stringify(opts));
  queueMicrotask(() => { if (saved === undefined) delete process.env.FAKE_CAPS; else process.env.FAKE_CAPS = saved; });
  return { s, ev: collect(s) };
}
const said = (ev: any[]) => ev.filter(([k]) => k === 'output').map(([, e]) => JSON.parse(e.content));

test('a new session logs its ACP session id, for a restart to resume', async () => {
  const { s, ev } = startWith('resume', {});
  try {
    s.send('which');
    await waitFor(() => turnDone(ev), 10_000, 'turn done');
    assert.deepEqual(said(ev).filter(o => !('usage' in o)), [{ acpSession: 's1' }, { text: 's1' }]);
  } finally { s.kill(); }
});

test('a start given a session id resumes that conversation where the agent can', async () => {
  const { s, ev } = startWith('resume load', { resume: 'old1' });
  try {
    s.send('which');
    await waitFor(() => turnDone(ev), 10_000, 'turn done');
    assert.deepEqual(said(ev), [{ acpSession: 'old1' }, { text: 'old1' }]);
  } finally { s.kill(); }
});

test('a resume that replays the conversation, as Hermes does, does not show it again', async () => {
  const { s, ev } = startWith('resume replay', { resume: 'old1' });
  try {
    s.send('which');
    await waitFor(() => turnDone(ev), 10_000, 'turn done');
    assert.deepEqual(said(ev), [{ acpSession: 'old1' }, { text: 'old1' }]);
  } finally { s.kill(); }
});

test('an agent that only loads replays the conversation, which is not shown again', async () => {
  const { s, ev } = startWith('load', { resume: 'old1' });
  try {
    s.send('which');
    await waitFor(() => turnDone(ev), 10_000, 'turn done');
    assert.deepEqual(said(ev), [{ acpSession: 'old1' }, { text: 'old1' }]);
  } finally { s.kill(); }
});

test('an agent that cannot resume, or a resume that fails, starts afresh and says so', async () => {
  for (const [caps, resume, why, now] of [['', 'old1', /cannot resume/, 's1'], ['resume', 'gone', /gone not found/, 's1'],
    ['load', 'gone', /gone not found/, 's1'], ['resume', 'lost', /did not find it/, 's9']] as const) {
    const { s, ev } = startWith(caps, { resume });
    try {
      s.send('which');
      await waitFor(() => turnDone(ev), 10_000, 'turn done');
      const o = said(ev);
      assert.match(o[0].note ?? '', why, `${caps}: ${JSON.stringify(o)}`);
      assert.match(o[0].note, /started a new conversation/);
      assert.deepEqual(o.slice(1), [{ acpSession: now }, { text: now }]);
    } finally { s.kill(); }
  }
});
