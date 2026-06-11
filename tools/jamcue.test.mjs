import test from 'node:test';
import assert from 'node:assert/strict';
import { jam, cue, cordToString, stringToCord, frame, deframe } from './jamcue.mjs';

test('atom round-trip', () => {
  for (const n of [0n, 1n, 2n, 19n, 581949843n, 2n ** 200n + 7n]) {
    assert.equal(cue(jam(n)), n);
  }
});

test('cell round-trip', () => {
  const noun = [1n, [2n, 3n]];
  assert.deepEqual(cue(jam(noun)), noun);
});

test('known vector: jam(0) is 2', () => {
  assert.equal(jam(0n), 2n);
});

test('cord conversion', () => {
  assert.equal(cordToString(stringToCord('reins')), 'reins');
});

test('newt frame round-trip', () => {
  const noun = [stringToCord('reins'), stringToCord('{"v":1}')];
  const { noun: out, rest } = deframe(frame(noun));
  assert.deepEqual(out, noun);
  assert.equal(rest.length, 0);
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
