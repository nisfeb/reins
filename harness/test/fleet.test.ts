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

test('holderTag names the harness by its pier, short and filesystem safe', async () => {
  const { holderTag } = await import('../src/fleet.js');
  assert.equal(holderTag('/home/u/piers/lodnyd-bonrev-ramhex-simsup--mintuc-malrev-nomfer-daplyd'), 'lodnyd-daplyd');
  assert.equal(holderTag('/home/u/piers/zod/'), 'zod');
  assert.equal(holderTag('/p/~sampel-palnet'), 'sampel-palnet');
  assert.equal(holderTag('/p/We ird!'), 'weird');
  const a = holderTag(undefined, '/tmp/a/reins.sock');
  assert.match(a, /^h[0-9a-f]{8}$/);
  assert.notEqual(a, holderTag(undefined, '/tmp/b/reins.sock'));
});

test('claims carry this harness\'s identity', () => {
  const s = stub();
  const f = new Fleet(s.bin, {}, s.home, 'zod');
  assert.equal(f.who('0v1.abcde.fghij'), 'reins-zod-1abcdefghij');
});

test('startup releases only our own stale claims; another harness\'s and old-format ones survive', async () => {
  const s = stub();
  writeFileSync(join(s.home, 'claims', 'reins'), 'reins-zod-old\n');     // ours
  writeFileSync(join(s.home, 'claims', 'mud'), 'reins-tyr-live\n');      // another harness on this machine
  writeFileSync(join(s.home, 'claims', 'legacy'), 'reins-abc12\n');      // old format: logged, kept
  writeFileSync(join(s.home, 'claims', 'other'), 'orrery-3\n');
  const f = new Fleet(s.bin, { a: 'reins', b: 'mud', c: 'legacy', d: 'other' }, s.home, 'zod');
  assert.deepEqual(await f.releaseStale(), ['reins']);
  assert.ok(!existsSync(join(s.home, 'claims', 'reins')));
  for (const set of ['mud', 'legacy', 'other']) assert.ok(existsSync(join(s.home, 'claims', set)), set);
});
