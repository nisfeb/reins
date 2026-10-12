import test from 'node:test';
import assert from 'node:assert/strict';
import { writeFileSync, existsSync } from 'node:fs';
import { join } from 'node:path';
import { Fleet } from '../src/fleet.js';
import { stub } from './fleet-stub.js';

test('describe reads ships and ports from sets.conf', () => {
  const s = stub();
  const f = new Fleet(s.bin, { 'personal/reins': 'reins' }, s.home);
  assert.equal(f.setFor('personal/reins'), 'reins');
  assert.equal(f.setFor('personal/other'), null);
  assert.deepEqual(f.describe('reins').ships, [{ ship: '~fus', port: 8131 }, { ship: '~dux', port: 8132 }]);
});

test('prepare claims then resets to compiled', async () => {
  const s = stub();
  const r = await new Fleet(s.bin, {}, s.home).prepare('reins', 'reins-abc');
  assert.equal(r.ok, true);
  assert.deepEqual(s.log(), ['--as reins-abc claim reins reins-abc', '--as reins-abc reset reins compiled']);
});

test('prepare falls back to the golden snapshot', async () => {
  const s = stub({ noCompiled: true });
  const r = await new Fleet(s.bin, {}, s.home).prepare('reins', 'reins-abc');
  assert.equal(r.ok, true);
  assert.equal(s.log().at(-1), '--as reins-abc reset reins');
});

test('a busy set is reported and never reset or forced', async () => {
  const s = stub({ busy: true });
  const r = await new Fleet(s.bin, {}, s.home).prepare('reins', 'reins-abc');
  assert.equal(r.ok, false);
  assert.match(r.note, /busy/);
  assert.deepEqual(s.log(), ['--as reins-abc claim reins reins-abc']);
  assert.ok(!s.log().some(l => l.includes('--force')));
});

test('releases stale reins claims on startup', async () => {
  const s = stub();
  writeFileSync(join(s.home, 'claims', 'reins'), 'reins-old\n');
  writeFileSync(join(s.home, 'claims', 'other'), 'orrery-3\n');
  const f = new Fleet(s.bin, { a: 'reins', b: 'other' }, s.home);
  assert.deepEqual(await f.releaseStale(), ['reins']);
  assert.ok(!existsSync(join(s.home, 'claims', 'reins')));
  assert.ok(existsSync(join(s.home, 'claims', 'other')));
});
