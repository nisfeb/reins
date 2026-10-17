import test from 'node:test';
import assert from 'node:assert/strict';
import { setTimeout as sleep } from 'node:timers/promises';
import { fileURLToPath } from 'node:url';
import { HermesDriver } from '../src/drivers/hermes.js';

const fake = fileURLToPath(new URL('./fake-acp.mjs', import.meta.url));
const sid = { controller: '~zod', key: '0v1' };
let refreshes = 0;
const ok = { check: () => null, refresh: async () => { refreshes++; } };

function collect(s: any) {
  const ev: any[] = [];
  for (const k of ['output', 'status', 'permission-request']) s.events.on(k, (e: any) => ev.push([k, e]));
  return ev;
}

test('a turn coalesces chunks into one output and ends with turn done', async () => {
  const s = new HermesDriver(process.execPath, ok, [fake]).start(sid, 'hermes', '/tmp', '{}');
  const ev = collect(s);
  refreshes = 0;
  s.send('there');
  await sleep(400);
  assert.equal(refreshes, 1);
  const outs = ev.filter(([k]) => k === 'output').map(([, e]) => JSON.parse(e.content).text);
  assert.deepEqual(outs, ['hello there']);
  assert.ok(ev.some(([k, e]) => k === 'status' && e.detail === 'turn done'));
  s.kill();
});

test('opts.env is allow-listed: FLEET_WHO passes, other keys are dropped', async () => {
  const s = new HermesDriver(process.execPath, ok, [fake]).start(sid, 'hermes', '/tmp',
    JSON.stringify({ env: { FLEET_WHO: '~fus', REINS_EVIL: 'yes' } }));
  const ev = collect(s);
  s.send('showenv');
  await sleep(400);
  const outs = ev.filter(([k]) => k === 'output').map(([, e]) => JSON.parse(e.content).text);
  assert.deepEqual(outs, ['hello showenv env ~fus/undefined']);
  s.kill();
});

test('permission requests map to reins verdicts', async () => {
  const s = new HermesDriver(process.execPath, ok, [fake]).start(sid, 'hermes', '/tmp', '{}');
  const ev = collect(s);
  s.send('permit me');
  await sleep(300);
  const req = ev.find(([k]) => k === 'permission-request')![1];
  assert.equal(req.tool, 'rm -rf /tmp/x');
  s.answerPermission(req.reqId, 'allow');
  await sleep(300);
  assert.ok(ev.some(([k, e]) => k === 'output' && e.content.includes('perm ok')));
  s.kill();
});

test('cap refusal fails the start without spawning', async () => {
  const capped = { check: () => 'over daily cap ($5.00)', refresh: async () => {} };
  const s = new HermesDriver('/nonexistent/hermes', capped).start(sid, 'hermes', '/tmp', '{}');
  const ev = collect(s);
  await sleep(20);
  assert.ok(ev.some(([k, e]) => k === 'status' && e.status === 'failed' && e.detail.includes('cap')));
});

test('kill emits exactly one terminal status', async () => {
  const s = new HermesDriver(process.execPath, ok, [fake]).start(sid, 'hermes', '/tmp', '{}');
  const ev = collect(s);
  s.send('there');
  await sleep(300);
  s.kill();
  await sleep(300);
  const terminal = ev.filter(([k, e]) => k === 'status' && ['done', 'failed', 'killed'].includes(e.status));
  assert.equal(terminal.length, 1);
  assert.equal(terminal[0][1].status, 'killed');
});

test('an empty cwd fails the start without spawning', async () => {
  const s = new HermesDriver('/nonexistent/hermes', ok).start(sid, 'hermes', '', '{}');
  const ev = collect(s);
  await sleep(20);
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
  try {
    s.send('there');
    await sleep(500);
  } finally { delete process.env.FAKE_EXIT; }
  const st = ev.filter(([k]) => k === 'status').map(([, e]) => e.status);
  assert.deepEqual(st, ['running', 'failed']);
  s.send('again');
  await sleep(50);
  assert.deepEqual(ev.filter(([k]) => k === 'status').map(([, e]) => e.status), ['running', 'failed']);
});

test('a turn reports its tokens and OpenRouter cost as a usage block', async () => {
  const s = new HermesDriver(process.execPath, ok, [fake]).start(sid, 'hermes', '/tmp', '{}');
  const ev = collect(s);
  try {
  s.send('usage one');
  await sleep(300);
  s.send('usage two');
  await sleep(300);
  s.send('tokens only');
  await sleep(300);
  const us = ev.filter(([k, e]) => k === 'output' && e.content.includes('"usage"')).map(([, e]) => JSON.parse(e.content).usage);
  assert.equal(us.length, 3);
  assert.deepEqual(us[0], { inputTokens: 100, outputTokens: 50, cacheRead: 25, costUsd: 0.12 });
  assert.equal(us[1].costUsd.toFixed(2), '0.12');   // the cost is cumulative; each turn reports its share
  assert.deepEqual(us[2], { inputTokens: 20, outputTokens: 10, cacheRead: 0 });
  } finally { s.kill(); }
});

test('an allow_always option is offered and picked by ":always"', async () => {
  const s = new HermesDriver(process.execPath, ok, [fake]).start(sid, 'hermes', '/tmp', '{}');
  const ev = collect(s);
  try {
    s.send('permit always');
    await sleep(300);
    const req = ev.find(([k]) => k === 'permission-request')![1];
    assert.match(req.reqId, /\+always$/);
    s.answerPermission(`${req.reqId}:always`, 'allow');
    await sleep(300);
    assert.ok(ev.some(([k, e]) => k === 'output' && e.content.includes('perm ever')));
  } finally { s.kill(); }
});

test('a plain allow never picks allow_always, even when it is the only allow', async () => {
  const s = new HermesDriver(process.execPath, ok, [fake]).start(sid, 'hermes', '/tmp', '{}');
  const ev = collect(s);
  try {
    s.send('permit always only');
    await sleep(300);
    const req = ev.find(([k]) => k === 'permission-request')![1];
    s.answerPermission(req.reqId, 'allow');
    await sleep(300);
    assert.ok(ev.some(([k, e]) => k === 'output' && e.content.includes('perm undefined')));
  } finally { s.kill(); }
});
