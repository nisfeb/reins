import test from 'node:test';
import assert from 'node:assert/strict';
import { writeFileSync, readFileSync, existsSync, rmSync } from 'node:fs';
import { join, dirname } from 'node:path';
import { Fleet } from '../src/fleet.js';
import { stub } from './fleet-stub.js';

test('a set with no snapshot on this machine is not used', () => {
  const s = stub({ noSnaps: true });
  const f = new Fleet(s.bin, { 'personal/reins': 'reins' }, s.home);
  assert.equal(f.setFor('personal/reins'), null);
});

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
  assert.match(r.note, /claimed by orrery-3/);
  assert.deepEqual(s.log(), []);   // no claim, no reset
  assert.equal(readFileSync(join(s.home, 'claims', 'reins'), 'utf8').trim(), 'orrery-3');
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

test('a failed reset releases the claim and says reset failed', async () => {
  const s = stub({ resetFails: true });
  const r = await new Fleet(s.bin, {}, s.home).prepare('reins', 'reins-abc');
  assert.equal(r.ok, false);
  assert.match(r.note, /reset/);
  assert.doesNotMatch(r.note, /busy/);
  assert.equal(s.log().at(-1), 'release reins');
});

test('describe failing after a claim releases the claim', async () => {
  const s = stub();
  rmSync(join(dirname(s.bin), 'sets.conf'));
  const r = await new Fleet(s.bin, {}, s.home).prepare('reins', 'reins-abc');
  assert.equal(r.ok, false);
  assert.equal(s.log().at(-1), 'release reins');
});

test('release leaves a claim that someone else took over', async () => {
  const s = stub();
  const f = new Fleet(s.bin, {}, s.home);
  await f.prepare('reins', 'reins-abc');
  writeFileSync(join(s.home, 'claims', 'reins'), 'orrery-3\n');
  await f.release('reins', 'reins-abc');
  assert.ok(!s.log().some(l => l.startsWith('release')));
  assert.equal(readFileSync(join(s.home, 'claims', 'reins'), 'utf8').trim(), 'orrery-3');
});
