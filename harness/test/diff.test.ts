import test from 'node:test';
import assert from 'node:assert/strict';
import { unifiedDiff } from '../src/diff.js';

test('a one-line change gets a hunk with context', () => {
  const { diff, truncated } = unifiedDiff('a\nb\nc\n', 'a\nB\nc\n');
  assert.equal(truncated, false);
  assert.deepEqual(diff.split('\n'), ['@@ -1,3 +1,3 @@', ' a', '-b', '+B', ' c']);
});

test('new content against nothing is all additions', () => {
  const { diff } = unifiedDiff('', 'x\ny');
  assert.deepEqual(diff.split('\n'), ['@@ -0,0 +1,2 @@', '+x', '+y']);
});

test('far-apart changes make separate hunks', () => {
  const old = Array.from({ length: 20 }, (_, i) => `l${i}`);
  const neu = [...old];
  neu[1] = 'X'; neu[18] = 'Y';
  const lines = unifiedDiff(old.join('\n'), neu.join('\n')).diff.split('\n');
  assert.equal(lines.filter(l => l.startsWith('@@')).length, 2);
  assert.equal(lines[0], '@@ -1,5 +1,5 @@');
  assert.ok(lines.includes('-l18') && lines.includes('+Y'));
});

test('identical text is an empty diff', () => {
  assert.equal(unifiedDiff('same', 'same').diff, '');
});

test('a long diff is capped and flagged', () => {
  const neu = Array.from({ length: 500 }, (_, i) => `n${i}`).join('\n');
  const { diff, truncated } = unifiedDiff('', neu, 200);
  assert.equal(truncated, true);
  assert.equal(diff.split('\n').length, 200);
});

test('huge rewrites fall back to minus-then-plus without blowing up', () => {
  const a = Array.from({ length: 4000 }, (_, i) => `a${i}`).join('\n');
  const b = Array.from({ length: 4000 }, (_, i) => `b${i}`).join('\n');
  const { diff, truncated } = unifiedDiff(a, b);
  assert.equal(truncated, true);
  assert.ok(diff.startsWith('@@ -1,4000 +1,4000 @@\n-a0'));
});
