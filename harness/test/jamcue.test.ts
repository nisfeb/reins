import test from 'node:test';
import assert from 'node:assert/strict';
import { jam, cue, cordToString, stringToCord, frame, deframe } from '../src/jamcue.js';

test('atom round-trip', () => {
  for (const n of [0n, 1n, 2n, 19n, 581949843n, 2n ** 200n + 7n]) {
    assert.equal(cue(jam(n)), n);
  }
});

test('cell round-trip', () => {
  const noun = [1n, [2n, 3n]] as [bigint, [bigint, bigint]];
  assert.deepEqual(cue(jam(noun)), noun);
});

test('known vector: jam(0) is 2', () => {
  assert.equal(jam(0n), 2n);
});

test('cord conversion', () => {
  assert.equal(cordToString(stringToCord('reins')), 'reins');
});

test('newt frame round-trip', () => {
  const noun: [bigint, bigint] = [stringToCord('reins'), stringToCord('{"v":1}')];
  const result = deframe(frame(noun));
  assert.ok(result !== null);
  const { noun: out, rest } = result;
  assert.deepEqual(out, noun);
  assert.equal(rest.length, 0);
});

test('perf smoke: 200KB string cord round-trips through frame/deframe in under 2s', () => {
  const big = 'reins perf smoke '.repeat(12_000).slice(0, 200_000);   // 200KB
  // CPU time, not wall time: a loaded machine (parallel runs) slows the
  // clock, not the work; a quadratic codec still blows the bound
  const t0 = process.cpuUsage();
  const cord = stringToCord(big);
  const buf = frame([stringToCord('reins'), cord]);
  const got = deframe(buf);
  const used = process.cpuUsage(t0);
  const elapsed = (used.user + used.system) / 1000;
  assert.ok(got !== null);
  const [, out] = got.noun as [bigint, bigint];
  assert.equal(cordToString(out), big);
  assert.ok(elapsed < 2000, `round-trip took ${elapsed.toFixed(0)}ms (bound 2000ms)`);
});

test('deframe: malformed bitstream (all-zero body) throws rather than hanging', () => {
  // Header says 1 body byte; body is 0x00. The zero-run in rub() has no
  // terminating 1-bit within the declared length, so without a bounds check
  // this loops forever. With the fix it must throw synchronously.
  assert.throws(
    () => deframe(Uint8Array.from([0x00, 0x01, 0x00, 0x00, 0x00, 0x00])),
    /cue: ran off end/,
  );
});

test('pinned against urbit jam', () => {
  // Verified against ~zod dojo: (jam [%reins 'hello']) => 70.623.051.704.114.934.080.700.707.053.057
  assert.equal(
    jam([stringToCord('reins'), stringToCord('hello')]),
    70623051704114934080700707053057n,
  );
  // Verified against ~zod dojo: (jam [0 0]) => 41
  assert.equal(jam([0n, 0n]), 41n);
});
