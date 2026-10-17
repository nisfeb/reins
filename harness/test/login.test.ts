import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { loginAndVerify, checkToken, accountLogin, forgetChecks, useEnvProxy, cleanToken, redact } from '../src/login.js';
import { loadTokens } from '../src/tokens.js';

const dir = () => mkdtempSync(join(tmpdir(), 'reins-login-'));

// a stubbed API: answers by path, recording each request
type Answer = number | { status: number; body?: unknown } | Error;
function fakeApi(answers: Record<string, Answer>, calls: { url: string; init: RequestInit }[] = []) {
  return async (url: string, init: RequestInit) => {
    calls.push({ url, init });
    const path = new URL(url).pathname;
    const a = answers[path] ?? 404;
    if (a instanceof Error) throw a;
    const { status, body } = typeof a === 'number' ? { status: a, body: {} } : a;
    return new Response(JSON.stringify(body ?? {}), { status });
  };
}
const PROFILE = '/api/oauth/profile', COUNT = '/v1/messages/count_tokens';
const headers = (c: { init: RequestInit }) => c.init.headers as Record<string, string>;

// a stubbed `claude auth status --json` run: records what it was called with
function fakeRun(stdout: string, calls: any[] = []) {
  return async (cmd: string, args: string[], opts: any) => { calls.push({ cmd, args, opts }); return { stdout }; };
}

test('checkToken reads the profile: valid and named by its email, the token only in the header', async () => {
  const calls: any[] = [];
  const f = fakeApi({ [PROFILE]: { status: 200, body: { account: { email_address: 'me@x.io' } } } }, calls);
  assert.deepEqual(await checkToken('sk-ant-oat-xyz', { fetch: f }), { status: 'valid', email: 'me@x.io' });
  assert.equal(calls.length, 1);
  assert.equal(calls[0].url, 'https://api.anthropic.com/api/oauth/profile');
  assert.equal(headers(calls[0]).Authorization, 'Bearer sk-ant-oat-xyz');
  assert.equal(headers(calls[0])['anthropic-beta'], 'oauth-2025-04-20');
  assert.equal(calls[0].url.includes('sk-ant-oat-xyz'), false);
});

test('a setup-token refused the profile is checked with a token count', async () => {
  const calls: any[] = [];
  const f = fakeApi({ [PROFILE]: 403, [COUNT]: 200 }, calls);
  assert.deepEqual(await checkToken('tok', { fetch: f }), { status: 'valid', email: null });
  assert.equal(calls[1].init.method, 'POST');
  assert.equal(headers(calls[1]).Authorization, 'Bearer tok');
  assert.equal(headers(calls[1])['anthropic-version'], '2023-06-01');
  // refused by both: invalid
  for (const s of [401, 403]) {
    const r = await checkToken('bad', { fetch: fakeApi({ [PROFILE]: 401, [COUNT]: s }) });
    assert.equal(r.status, 'invalid');
  }
});

test('an API out of reach or erroring is unknown, never invalid, and the error is redacted', async () => {
  const down = fakeApi({ [PROFILE]: new Error('connect failed for sk-ant-oat-leak') });
  const r = await checkToken('sk-ant-oat-leak', { fetch: down });
  assert.equal(r.status, 'unknown');
  assert.equal((r as any).detail.includes('sk-ant-oat-leak'), false);
  assert.match((r as any).detail, /\[redacted\]/);
  assert.equal((await checkToken('t', { fetch: fakeApi({ [PROFILE]: 403, [COUNT]: new Error('timeout') }) })).status, 'unknown');
  assert.equal((await checkToken('t', { fetch: fakeApi({ [PROFILE]: 500, [COUNT]: 529 }) })).status, 'unknown');
  // a hang times out
  const hang = (_u: string, init: RequestInit) => new Promise<Response>((_, rej) =>
    init.signal!.addEventListener('abort', () => rej(new Error('aborted'))));
  assert.equal((await checkToken('t', { fetch: hang, timeoutMs: 20 })).status, 'unknown');
});

test('a token count past auth (bad request, unknown model, rate limit) is valid; a 5xx is unknown', async () => {
  for (const s of [400, 404, 413, 422, 429]) {
    assert.deepEqual(await checkToken('t', { fetch: fakeApi({ [PROFILE]: 403, [COUNT]: s }) }), { status: 'valid', email: null }, `count ${s}`);
  }
  for (const s of [500, 502, 503, 529]) {
    assert.equal((await checkToken('t', { fetch: fakeApi({ [PROFILE]: 403, [COUNT]: s }) })).status, 'unknown', `count ${s}`);
  }
});

test('an unverifiable token is stored when the account has none, and says so', async () => {
  forgetChecks();
  const d = dir(), p = join(d, 'account-tokens.json');
  const r = await loginAndVerify('work', 'maybe', '/c/work', { fetch: fakeApi({ [PROFILE]: new Error('offline') }), path: p });
  assert.equal(r.loggedIn, false);
  assert.match(r.detail, /^stored, could not verify: .*offline/);
  assert.deepEqual(loadTokens(p), { work: 'maybe' });
  // another account's token does not count as this one's
  const r2 = await loginAndVerify('home', 'other', '/c/home', { fetch: fakeApi({ [PROFILE]: 500, [COUNT]: 503 }), path: p });
  assert.match(r2.detail, /^stored, could not verify/);
  assert.deepEqual(loadTokens(p), { work: 'maybe', home: 'other' });
});

test('useEnvProxy turns on Node proxy support only for a set proxy not already heeded', () => {
  const calls: unknown[] = [];
  const set = (env: NodeJS.ProcessEnv) => { calls.push(env); };
  assert.equal(useEnvProxy({}, set), false);
  assert.equal(useEnvProxy({ HTTPS_PROXY: 'http://p:3128', NODE_USE_ENV_PROXY: '1' }, set), false);
  assert.equal(useEnvProxy({ HTTPS_PROXY: 'http://p:3128' }, null), false);
  assert.equal(calls.length, 0);
  const env = { https_proxy: 'http://p:3128' };
  assert.equal(useEnvProxy(env, set), true);
  assert.deepEqual(calls, [env]);
});

test('a token is trimmed, and one with whitespace or control characters inside is refused', () => {
  assert.deepEqual(cleanToken('  sk-ant-oat-xyz\n'), { token: 'sk-ant-oat-xyz' });
  for (const t of ['FAKEabc\rdef\n', 'a b', 'a\tb', 'a\u0000b', 'a\u007fb']) {
    const r = cleanToken(t);
    assert.ok('error' in r, JSON.stringify(t));
  }
  assert.ok('error' in cleanToken(' \n'));
});

test('loginAndVerify refuses a token with a control character before any request', async () => {
  forgetChecks();
  const d = dir(), p = join(d, 'account-tokens.json');
  const calls: any[] = [];
  const r = await loginAndVerify('work', 'FAKEabc\rdef\n', '/c/work', { fetch: fakeApi({ [PROFILE]: 200 }, calls), path: p });
  assert.equal(r.loggedIn, false);
  assert.equal(calls.length, 0);
  const text = JSON.stringify(r);
  assert.equal(text.includes('FAKEabc'), false);
  assert.equal(text.includes('def'), false);
  assert.deepEqual(loadTokens(p), {});
  // a pasted token is stored trimmed
  await loginAndVerify('work', ' sk-ant-oat-xyz\n', '/c/work', { fetch: fakeApi({ [PROFILE]: 200 }), path: p });
  assert.deepEqual(loadTokens(p), { work: 'sk-ant-oat-xyz' });
});

test('redact hides the token trimmed, and any run of 12 or more of its characters', () => {
  const tok = 'sk-ant-oat01-ABCDEFGHIJKLMNOP\n';
  assert.equal(redact('bad header: sk-ant-oat01-ABCDEFGHIJKLMNOP', tok), 'bad header: [redacted]');
  assert.equal(redact('cut: sk-ant-oat01-ABC...', tok), 'cut: [redacted]...');
  assert.equal(redact('tail GHIJKLMNOP and DEFGHIJKLMNOP', tok), 'tail GHIJKLMNOP and [redacted]');
  assert.equal(redact('x ' + tok + ' y', tok), 'x [redacted] y');
  assert.equal(redact('short tok here', 'tok'), 'short [redacted] here');
  assert.equal(redact('nothing', ''), 'nothing');
});

test('loginAndVerify stores a token the API takes (and says whose)', async () => {
  forgetChecks();
  const d = dir(), p = join(d, 'account-tokens.json');
  const f = fakeApi({ [PROFILE]: { status: 200, body: { account: { email_address: 'me@x.io' } } } });
  const r = await loginAndVerify('work', 'sk-ant-oat-xyz', '/c/work', { fetch: f, path: p });
  assert.equal(r.loggedIn, true);
  assert.equal(r.email, 'me@x.io');
  assert.match(r.detail, /me@x\.io/);
  assert.deepEqual(loadTokens(p), { work: 'sk-ant-oat-xyz' });
});

test('a refused or unverifiable token never replaces a working one', async () => {
  forgetChecks();
  const d = dir(), p = join(d, 'account-tokens.json');
  await loginAndVerify('work', 'good', '/c/work', { fetch: fakeApi({ [PROFILE]: 200 }), path: p });
  const bad = await loginAndVerify('work', 'bad', '/c/work', { fetch: fakeApi({ [PROFILE]: 401, [COUNT]: 401 }), path: p });
  assert.equal(bad.loggedIn, false);
  assert.match(bad.detail, /refused.*not stored/);
  assert.deepEqual(loadTokens(p), { work: 'good' });
  const down = await loginAndVerify('work', 'maybe', '/c/work', { fetch: fakeApi({ [PROFILE]: new Error('offline') }), path: p });
  assert.equal(down.loggedIn, false);
  assert.match(down.detail, /could not verify.*kept the stored token/);
  assert.deepEqual(loadTokens(p), { work: 'good' });
});

test('accountLogin asks the API for a stored token, cached per token', async () => {
  forgetChecks();
  const calls: any[] = [];
  const f = fakeApi({ [PROFILE]: { status: 200, body: { account: { email_address: 'me@x.io' } } } }, calls);
  let t = 1_000_000;
  const now = () => t;
  assert.deepEqual(await accountLogin('/c', 'tok', { fetch: f, now }), { loggedIn: true, email: 'me@x.io' });
  assert.deepEqual(await accountLogin('/c', 'tok', { fetch: f, now }), { loggedIn: true, email: 'me@x.io' });
  assert.equal(calls.length, 1);
  // another token is its own check
  await accountLogin('/c', 'tok2', { fetch: f, now });
  assert.equal(calls.length, 2);
  // a few minutes on, asked again
  t += 6 * 60_000;
  await accountLogin('/c', 'tok', { fetch: f, now });
  assert.equal(calls.length, 3);
  // refused: out; out of reach: unknown (null), retried sooner
  assert.deepEqual(await accountLogin('/c', 'bad', { fetch: fakeApi({ [PROFILE]: 401, [COUNT]: 401 }), now }), { loggedIn: false, email: null });
  const dcalls: any[] = [];
  const down = fakeApi({ [PROFILE]: new Error('offline') }, dcalls);
  assert.equal(await accountLogin('/c', 'flaky', { fetch: down, now }), null);
  await new Promise(r => setImmediate(r));
  t += 30_000;
  await accountLogin('/c', 'flaky', { fetch: down, now });
  assert.equal(dcalls.length, 1);
  t += 31_000;
  await accountLogin('/c', 'flaky', { fetch: down, now });
  assert.equal(dcalls.length, 2);
});

test('a login seeds the cache, so the panel needs no second check', async () => {
  forgetChecks();
  const d = dir(), p = join(d, 'account-tokens.json');
  await loginAndVerify('work', 'fresh', '/c', { fetch: fakeApi({ [PROFILE]: { status: 200, body: { account: { email_address: 'a@x.io' } } } }), path: p });
  const calls: any[] = [];
  assert.deepEqual(await accountLogin('/c', 'fresh', { fetch: fakeApi({}, calls) }), { loggedIn: true, email: 'a@x.io' });
  assert.equal(calls.length, 0);
});

test('accountLogin with no stored token reads the dir\'s own login from the CLI', async () => {
  const calls: any[] = [];
  const run = fakeRun(JSON.stringify({ loggedIn: true, email: 'me@x.io' }), calls);
  assert.deepEqual(await accountLogin('/c/work', undefined, { run, binary: '/fake/claude' }), { loggedIn: true, email: 'me@x.io' });
  assert.deepEqual(calls[0].args, ['auth', 'status', '--json']);
  assert.equal(calls[0].opts.env.CLAUDE_CONFIG_DIR, '/c/work');
  // logged out: out, and no email even if one is printed
  assert.deepEqual(await accountLogin('/c', undefined, { run: fakeRun(JSON.stringify({ loggedIn: false, email: 'me@x.io' })), binary: '/b' }),
    { loggedIn: false, email: null });
  // garbage, a failing run, or no binary: unknown (null)
  assert.equal(await accountLogin('/c', undefined, { run: fakeRun('not json'), binary: '/b' }), null);
  assert.equal(await accountLogin('/c', undefined, { run: async () => { throw new Error('boom'); }, binary: '/b' }), null);
  assert.equal(await accountLogin('/c', undefined, { binary: null }), null);
});
