import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, readFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { loginAndVerify } from '../src/login.js';
import { loadTokens } from '../src/tokens.js';

const dir = () => mkdtempSync(join(tmpdir(), 'reins-login-'));

// a stubbed `claude auth status --json` run: records what it was called with
function fakeRun(stdout: string, calls: any[] = []) {
  return async (cmd: string, args: string[], opts: any) => { calls.push({ cmd, args, opts }); return { stdout }; };
}

test('loginAndVerify stores the token (0600 file) and parses loggedIn true', async () => {
  const d = dir(), p = join(d, 'account-tokens.json');
  const calls: any[] = [];
  const run = fakeRun(JSON.stringify({ loggedIn: true, authMethod: 'oauth' }), calls);
  const r = await loginAndVerify('work', 'sk-ant-oat-xyz', '/c/work', { run, binary: '/fake/claude', path: p });
  assert.equal(r.loggedIn, true);
  assert.equal(r.account, 'work');
  // the token was stored
  assert.deepEqual(loadTokens(p), { work: 'sk-ant-oat-xyz' });
  // verification got the account's config dir and the token in the env, never argv
  assert.deepEqual(calls[0].args, ['auth', 'status', '--json']);
  assert.equal(calls[0].opts.env.CLAUDE_CONFIG_DIR, '/c/work');
  assert.equal(calls[0].opts.env.CLAUDE_CODE_OAUTH_TOKEN, 'sk-ant-oat-xyz');
  assert.equal(calls[0].args.join(' ').includes('sk-ant-oat-xyz'), false);
});

test('loginAndVerify parses loggedIn false as still logged out', async () => {
  const d = dir(), p = join(d, 'account-tokens.json');
  const run = fakeRun(JSON.stringify({ loggedIn: false }));
  const r = await loginAndVerify('work', 'bad-token', '/c/work', { run, binary: '/fake/claude', path: p });
  assert.equal(r.loggedIn, false);
  assert.match(r.detail, /logged out.*not stored/);
  // a token that does not work is never stored
  assert.deepEqual(loadTokens(p), {});
});

test('a bad token never replaces a working one', async () => {
  const d = dir(), p = join(d, 'account-tokens.json');
  await loginAndVerify('work', 'good', '/c/work', { run: fakeRun(JSON.stringify({ loggedIn: true })), binary: '/fake/claude', path: p });
  const calls: any[] = [];
  const r = await loginAndVerify('work', 'bad', '/c/work', { run: fakeRun(JSON.stringify({ loggedIn: false }), calls), binary: '/fake/claude', path: p });
  assert.equal(r.loggedIn, false);
  // verified with the new token, in the env only
  assert.equal(calls[0].opts.env.CLAUDE_CODE_OAUTH_TOKEN, 'bad');
  assert.deepEqual(loadTokens(p), { work: 'good' });
  const failing = async () => { throw new Error('boom'); };
  await loginAndVerify('work', 'worse', '/c/work', { run: failing, binary: '/fake/claude', path: p });
  assert.deepEqual(loadTokens(p), { work: 'good' });
});

test('a verify failure redacts the token from the error detail', async () => {
  const d = dir(), p = join(d, 'account-tokens.json');
  const run = async () => { throw new Error('boom with sk-ant-oat-leak in it'); };
  const r = await loginAndVerify('work', 'sk-ant-oat-leak', '/c/work', { run, binary: '/fake/claude', path: p });
  assert.equal(r.loggedIn, false);
  assert.equal(r.detail.includes('sk-ant-oat-leak'), false);
  assert.match(r.detail, /\[redacted\]/);
  assert.deepEqual(loadTokens(p), {});
});

test('no bundled binary reports unverified but still stored', async () => {
  const d = dir(), p = join(d, 'account-tokens.json');
  const r = await loginAndVerify('work', 'tok', '/c/work', { binary: null, path: p });
  assert.equal(r.loggedIn, false);
  assert.match(r.detail, /unverified/);
  assert.deepEqual(loadTokens(p), { work: 'tok' });
});

test('a non-zero exit whose stdout still says loggedIn true counts as logged in', async () => {
  const d = dir(), p = join(d, 'account-tokens.json');
  const run = async () => { const e: any = new Error('exit 1'); e.stdout = JSON.stringify({ loggedIn: true }); throw e; };
  const r = await loginAndVerify('work', 'tok', '/c/work', { run, binary: '/fake/claude', path: p });
  assert.equal(r.loggedIn, true);
  assert.deepEqual(loadTokens(p), { work: 'tok' });
});

test('accountLogin reads the email of a logged-in account, with its token in the env', async () => {
  const { accountLogin } = await import('../src/login.js');
  const calls: any[] = [];
  const run = fakeRun(JSON.stringify({ loggedIn: true, email: 'me@x.io' }), calls);
  assert.deepEqual(await accountLogin('/c/work', 'tok', { run, binary: '/fake/claude' }), { loggedIn: true, email: 'me@x.io' });
  assert.equal(calls[0].opts.env.CLAUDE_CONFIG_DIR, '/c/work');
  assert.equal(calls[0].opts.env.CLAUDE_CODE_OAUTH_TOKEN, 'tok');
  // no stored token: the dir's own login, and no token key at all
  const calls2: any[] = [];
  await accountLogin('/c/work', undefined, { run: fakeRun('{}', calls2), binary: '/fake/claude' });
  assert.equal(calls2[0].opts.env.CLAUDE_CODE_OAUTH_TOKEN, process.env.CLAUDE_CODE_OAUTH_TOKEN);
  // a setup-token login: in, with no email to say whose
  assert.deepEqual(await accountLogin('/c', 'tok', { run: fakeRun(JSON.stringify({ loggedIn: true, authMethod: 'oauth_token' })), binary: '/b' }),
    { loggedIn: true, email: null });
  // logged out: out, and no email even if one is printed
  assert.deepEqual(await accountLogin('/c', undefined, { run: fakeRun(JSON.stringify({ loggedIn: false, email: 'me@x.io' })), binary: '/b' }),
    { loggedIn: false, email: null });
  // garbage, a failing run, or no binary: unknown (null)
  assert.equal(await accountLogin('/c', undefined, { run: fakeRun('not json'), binary: '/b' }), null);
  assert.equal(await accountLogin('/c', undefined, { run: async () => { throw new Error('boom'); }, binary: '/b' }), null);
  assert.equal(await accountLogin('/c', undefined, { binary: null }), null);
});
