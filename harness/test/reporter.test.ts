import test from 'node:test';
import assert from 'node:assert/strict';
import { Reporter } from '../src/reporter.js';
import { loadConfig } from '../src/config.js';

const cfg = { ...loadConfig('/nonexistent'), projectRoots: [] };

test('sendAll sends machine and projects; usage merges per window', () => {
  const sent: Array<[string, any]> = [];
  const r = new Reporter((k, b) => sent.push([k, b]), cfg, () => 0);
  r.sendAll();
  assert.deepEqual(sent.map(s => s[0]), ['machine', 'projects']);
  r.recordUsage('work', { status: 'allowed', rateLimitType: 'five_hour', utilization: 0.4, resetsAt: 100 });
  r.recordUsage('work', { status: 'allowed_warning', rateLimitType: 'seven_day', utilization: 0.8, resetsAt: 200 });
  const last = sent.at(-1)!;
  assert.equal(last[0], 'usage');
  assert.equal(last[1].account, 'work');
  assert.deepEqual(last[1].windows.map((w: any) => [w.window, w.utilization]), [['five_hour', 40], ['seven_day', 80]]);
  sent.length = 0;
  r.sendAll();
  assert.ok(sent.some(s => s[0] === 'usage' && s[1].account === 'work'));
});

test('usage without a window type is ignored', () => {
  const sent: Array<[string, any]> = [];
  const r = new Reporter((k, b) => sent.push([k, b]), cfg, () => 0);
  r.recordUsage('work', { status: 'allowed' });
  assert.equal(sent.length, 0);
});
