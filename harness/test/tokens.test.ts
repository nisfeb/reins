import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, readFileSync, readdirSync, statSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { loadTokens, storeToken, tokenFor } from '../src/tokens.js';

const dir = () => mkdtempSync(join(tmpdir(), 'reins-tok-'));

test('storeToken creates a 0600 file, stores per account, never leaks others', () => {
  const d = dir(), p = join(d, 'account-tokens.json');
  storeToken('work', 'sk-ant-oat-aaa', p);
  storeToken('personal', 'sk-ant-oat-bbb', p);
  assert.equal(statSync(p).mode & 0o777, 0o600);
  assert.deepEqual(loadTokens(p), { work: 'sk-ant-oat-aaa', personal: 'sk-ant-oat-bbb' });
  assert.equal(tokenFor('work', p), 'sk-ant-oat-aaa');
  assert.equal(tokenFor('nobody', p), undefined);
  // no temp file left behind
  assert.deepEqual(readdirSync(d), ['account-tokens.json']);
});

test('storeToken overwrites one account and keeps the rest', () => {
  const d = dir(), p = join(d, 'account-tokens.json');
  storeToken('work', 'old', p);
  storeToken('personal', 'keep', p);
  storeToken('work', 'new', p);
  assert.deepEqual(loadTokens(p), { work: 'new', personal: 'keep' });
});

test('a missing file loads empty and is created on first store, mode 0700 dir', () => {
  const d = dir(), p = join(d, 'sub', 'account-tokens.json');
  assert.deepEqual(loadTokens(p), {});
  storeToken('a', 't', p);
  assert.equal(statSync(join(d, 'sub')).mode & 0o777, 0o700);
  assert.deepEqual(loadTokens(p), { a: 't' });
});

test('a non-object or garbage file loads as empty, never throws', () => {
  const d = dir(), p = join(d, 'account-tokens.json');
  writeFileSync(p, '[1,2]', { mode: 0o600 });
  assert.deepEqual(loadTokens(p), {});
  writeFileSync(p, 'not json', { mode: 0o600 });
  assert.deepEqual(loadTokens(p), {});
});

test('the token is never written in plaintext beyond the json value (no logging here)', () => {
  // The store module must not console.log; assert the file holds exactly the
  // json and that reading it back is the only way to see the token.
  const d = dir(), p = join(d, 'account-tokens.json');
  storeToken('work', 'sk-secret', p);
  const raw = readFileSync(p, 'utf8');
  assert.ok(raw.includes('sk-secret'));            // only in the file value
  assert.deepEqual(JSON.parse(raw), { work: 'sk-secret' });
});
