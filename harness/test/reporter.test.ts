import test from 'node:test';
import assert from 'node:assert/strict';
import { setTimeout as sleep } from 'node:timers/promises';
import { Reporter } from '../src/reporter.js';
import { loadConfig } from '../src/config.js';

const cfg = { ...loadConfig('/nonexistent'), projectRoots: [] };

test('sendAll sends machine and projects; usage merges per window', async () => {
  const sent: Array<[string, any]> = [];
  const r = new Reporter((k, b) => sent.push([k, b]), cfg, () => 0);
  r.sendAll();
  await sleep(50);
  assert.deepEqual(sent.map(s => s[0]), ['machine', 'projects']);
  r.recordUsage('work', { status: 'allowed', rateLimitType: 'five_hour', utilization: 0.4, resetsAt: 100 });
  r.recordUsage('work', { status: 'allowed_warning', rateLimitType: 'seven_day', utilization: 0.8, resetsAt: 200 });
  const last = sent.at(-1)!;
  assert.equal(last[0], 'usage');
  assert.equal(last[1].account, 'work');
  assert.deepEqual(last[1].windows.map((w: any) => [w.window, w.utilization]), [['five_hour', 40], ['seven_day', 80]]);
  sent.length = 0;
  r.sendAll();
  await sleep(50);
  assert.ok(sent.some(s => s[0] === 'usage' && s[1].account === 'work'));
});

test('projectsSoon coalesces a burst into one projects report', async () => {
  const sent: string[] = [];
  const r = new Reporter(k => sent.push(k), cfg, () => 0, { projectsSoonMs: 30 });
  for (let i = 0; i < 5; i++) r.projectsSoon();
  assert.deepEqual(sent, []);
  await sleep(80);
  assert.deepEqual(sent, ['projects']);
  r.projectsSoon(); r.stop();   // a stop drops a pending one
  await sleep(80);
  assert.deepEqual(sent, ['projects']);
});

test('usage without a window type is ignored', () => {
  const sent: Array<[string, any]> = [];
  const r = new Reporter((k, b) => sent.push([k, b]), cfg, () => 0);
  r.recordUsage('work', { status: 'allowed' });
  assert.equal(sent.length, 0);
});

test('usage without utilization keeps the previous value and reset', () => {
  const sent: Array<[string, any]> = [];
  const r = new Reporter((k, b) => sent.push([k, b]), cfg, () => 0);
  r.recordUsage('work', { status: 'allowed', rateLimitType: 'five_hour', utilization: 0.8, resetsAt: 300 });
  r.recordUsage('work', { status: 'allowed_warning', rateLimitType: 'five_hour' });
  const w = sent.at(-1)![1].windows[0];
  assert.equal(w.utilization, 80);
  assert.equal(w.resetsAt, 300);
  assert.equal(w.status, 'allowed_warning');
});

test('a usage with no utilization in a new window does not keep the old one\'s', () => {
  const sent: Array<[string, any]> = [];
  const r = new Reporter((k, b) => sent.push([k, b]), cfg, () => 0);
  r.recordUsage('work', { status: 'allowed_warning', rateLimitType: 'five_hour', utilization: 0.95, resetsAt: 300 });
  r.recordUsage('work', { status: 'allowed', rateLimitType: 'five_hour', resetsAt: 300 + 5 * 3600 });
  assert.equal(sent.at(-1)![1].windows[0].utilization, 0);
});

test('several windows from one event go as one report', () => {
  const sent: Array<[string, any]> = [];
  const r = new Reporter((k, b) => sent.push([k, b]), cfg, () => 0);
  r.recordUsages('work', [
    { status: 'allowed', rateLimitType: 'five_hour', utilization: 0.1, resetsAt: 300 },
    { status: 'allowed', rateLimitType: 'seven_day', utilization: 0.2, resetsAt: 900 },
    { status: 'allowed', rateLimitType: 'overage' },
  ]);
  const usage = sent.filter(([k]) => k === 'usage');
  assert.equal(usage.length, 1);
  assert.deepEqual(usage[0][1].windows.map((w: any) => w.window), ['five_hour', 'seven_day']);
  r.recordUsages('work', [{ status: 'allowed', rateLimitType: 'overage' }]);   // nothing to store, nothing sent
  assert.equal(sent.filter(([k]) => k === 'usage').length, 1);
});

test('the first real reset after a guessed one keeps the window\'s use', () => {
  const sent: Array<[string, any]> = [];
  const r = new Reporter((k, b) => sent.push([k, b]), cfg, () => 0);
  r.recordUsage('work', { status: 'allowed', rateLimitType: 'five_hour', utilization: 0.4 });   // reset guessed
  r.recordUsage('work', { status: 'allowed', rateLimitType: 'five_hour', resetsAt: 123_456 });
  const w = sent.at(-1)![1].windows[0];
  assert.equal(w.utilization, 40);
  assert.equal(w.resetsAt, 123_456);
});

test('NaN and negative values become non-negative integers', () => {
  const sent: Array<[string, any]> = [];
  const r = new Reporter((k, b) => sent.push([k, b]), cfg, () => 0);
  r.recordUsage('a', { status: 'x', rateLimitType: 'five_hour', utilization: NaN, resetsAt: -5 });
  r.recordUsage('a', { status: 'x', rateLimitType: 'seven_day', utilization: -1, resetsAt: Infinity });
  const ws = sent.at(-1)![1].windows;
  for (const w of ws) { assert.equal(w.utilization, 0); assert.equal(w.resetsAt, 0); }
});

test('a new window with no resetsAt is not reported as already reset', () => {
  const sent: Array<[string, any]> = [];
  const r = new Reporter((k, b) => sent.push([k, b]), cfg, () => 0);
  const now = Math.floor(Date.now() / 1000);
  r.recordUsage('work', { status: 'rejected', rateLimitType: 'five_hour' });
  const w = sent.at(-1)![1].windows[0];
  assert.ok(w.resetsAt >= now + 5 * 3600 - 5 && w.resetsAt <= now + 5 * 3600 + 5);
});

test('seven_day_overage_included reaches the desk unchanged; overage alone does not', () => {
  const sent: Array<[string, any]> = [];
  const r = new Reporter((k, b) => sent.push([k, b]), cfg, () => 0);
  r.recordUsage('work', { status: 'allowed', rateLimitType: 'overage', utilization: 0.1, resetsAt: 50 });
  assert.equal(sent.length, 0);
  r.recordUsage('work', { status: 'allowed_warning', rateLimitType: 'seven_day_overage_included', utilization: 0.9, resetsAt: 400 });
  assert.deepEqual(sent.at(-1)![1].windows,
    [{ window: 'seven_day_overage_included', utilization: 90, resetsAt: 400, status: 'allowed_warning' }]);
});

test('each machine tick after the first runs onTick', async () => {
  let ticks = 0;
  const r = new Reporter(() => {}, cfg, () => 0, { machineMs: 30, run: async () => ({ stdout: '', stderr: '' }) as any,
    onTick: async () => { ticks++; } });
  r.start();
  await sleep(100);
  r.stop();
  assert.ok(ticks >= 2, `ticked ${ticks}`);
});
