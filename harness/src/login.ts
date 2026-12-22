// Account login: verify a Claude setup-token against the API, and store it
// once it works. A token is a SECRET: it only ever goes in an Authorization
// header, never on a command line, never logged, and is redacted from any
// error text we surface.
import { createHash } from 'node:crypto';
import http from 'node:http';
import { existsSync } from 'node:fs';
import { join } from 'node:path';
import { HARNESS_DIR } from './version.js';
import { runFile, type Run } from './reports.js';
import { storeToken, tokenFor, tokenPath } from './tokens.js';

// The bundled Claude CLI, preferring the glibc build and falling back to the
// musl one; the directory name holds the SDK version, so it is resolved
// relative to the harness rather than hard-coded.
const SDK_PKGS = [
  '@anthropic-ai/claude-agent-sdk-linux-x64/claude',
  '@anthropic-ai/claude-agent-sdk-linux-x64-musl/claude',
];
export function claudeBinary(dir: string = HARNESS_DIR): string | null {
  for (const rel of SDK_PKGS) {
    const p = join(dir, 'node_modules', rel);
    if (existsSync(p)) return p;
  }
  return null;
}

export interface LoginResult { account: string; loggedIn: boolean; detail: string; email?: string | null }

// Redact anything that looks like the token from a message, so an error that
// echoes a request can never leak it: the token as given, trimmed, and any
// run of 12 or more of its characters (an error may quote it cut short, or
// trimmed of what an HTTP header may not hold).
export function redact(msg: string, token: string): string {
  const hide = new Array<boolean>(msg.length).fill(false);
  const mark = (sub: string) => {
    if (!sub) return;
    for (let at = msg.indexOf(sub); at !== -1; at = msg.indexOf(sub, at + 1)) hide.fill(true, at, at + sub.length);
  };
  mark(token);
  mark(token.trim());
  for (let i = 0; i + REDACT_RUN <= token.length; i++) {
    for (let j = token.length; j - i >= REDACT_RUN; j--) mark(token.slice(i, j));
  }
  let out = '';
  for (let i = 0; i < msg.length; i++) {
    if (!hide[i]) out += msg[i];
    else if (i === 0 || !hide[i - 1]) out += '[redacted]';
  }
  return out;
}
const REDACT_RUN = 12;

// A setup-token is one unbroken run of printable characters. Trimmed of the
// whitespace a paste brings; one with whitespace or a control character
// inside is refused before it goes near a header, whose error would quote
// it. Says why (never quoting the token), or the clean token.
export function cleanToken(raw: string): { token: string } | { error: string } {
  const token = raw.trim();
  if (!token) return { error: 'empty token' };
  if (/[\s\p{Cc}]/u.test(token)) return { error: 'token contains whitespace or control characters' };
  return { token };
}

// What the API says of a token: it works (and whose it is, when the token
// may read the profile), it is refused, or the API could not be asked.
export type TokenCheck =
  | { status: 'valid'; email: string | null }
  | { status: 'invalid'; detail: string }
  | { status: 'unknown'; detail: string };
export type Fetch = (url: string, init: RequestInit) => Promise<Response>;

// `claude auth status` can't be asked: with CLAUDE_CODE_OAUTH_TOKEN set it
// says loggedIn without any request, so a bad token looks good. Instead ask
// the API as the CLI does. First its profile endpoint, which a full login
// token may read and which names the account; a setup-token is scoped to
// inference only and is refused there, so then a token count, which the CLI
// makes with the same credentials as a turn but costs no usage.
const API = 'https://api.anthropic.com';
const OAUTH_BETA = 'oauth-2025-04-20';
const CHECK_MODEL = 'claude-haiku-4-5';
const CHECK_TIMEOUT_MS = 15_000;

export async function checkToken(
  token: string, opts: { fetch?: Fetch; timeoutMs?: number; base?: string } = {},
): Promise<TokenCheck> {
  const f = opts.fetch ?? ((url, init) => fetch(url, init));
  const base = opts.base ?? API;
  const timeout = opts.timeoutMs ?? CHECK_TIMEOUT_MS;
  const ask = async (path: string, init: RequestInit): Promise<Response | string> => {
    const ac = new AbortController();
    const timer = setTimeout(() => ac.abort(new Error('timeout')), timeout);
    try { return await f(base + path, { ...init, signal: ac.signal }); }
    catch (e: any) { return redact(String(e?.message ?? e), token); }
    finally { clearTimeout(timer); }
  };
  const auth = { Authorization: `Bearer ${token}`, 'anthropic-beta': OAUTH_BETA };

  const profile = await ask('/api/oauth/profile', { method: 'GET', headers: { ...auth, 'Cache-Control': 'no-cache' } });
  if (typeof profile === 'string') return { status: 'unknown', detail: `could not reach the API: ${profile}` };
  if (profile.ok) {
    let email: string | null = null;
    try {
      const body = await profile.json() as { account?: { email_address?: unknown } };
      if (typeof body?.account?.email_address === 'string' && body.account.email_address) email = body.account.email_address;
    } catch { /* logged in, just nameless */ }
    return { status: 'valid', email };
  }

  // anything but a yes may only mean the token can't read profiles
  const count = await ask('/v1/messages/count_tokens?beta=true', {
    method: 'POST',
    headers: { ...auth, 'anthropic-version': '2023-06-01', 'content-type': 'application/json' },
    body: JSON.stringify({ model: CHECK_MODEL, messages: [{ role: 'user', content: 'hi' }] }),
  });
  if (typeof count === 'string') return { status: 'unknown', detail: `could not reach the API: ${count}` };
  if (count.ok) return { status: 'valid', email: null };
  if (count.status === 401 || count.status === 403) return { status: 'invalid', detail: `token refused (${count.status})` };
  if (AUTH_PASSED.has(count.status)) return { status: 'valid', email: null };
  return { status: 'unknown', detail: `the API answered ${count.status}` };
}

// Answers to the token count that still mean the token was taken: the API
// authenticates a request before it reads the body or counts it against a
// rate limit, so a bad request (400, 413, 422), a model it no longer knows
// (404, once CHECK_MODEL is retired) or a rate limit (429) all come after
// the token passed. Only 401 and 403 refuse it; a 5xx says nothing either way.
const AUTH_PASSED = new Set([400, 404, 413, 422, 429]);

// Node's fetch ignores HTTPS_PROXY unless told to heed it, so on a machine
// that reaches the API only through a proxy every check would fail to
// connect. Turn on Node's own proxy support (no added dependency) when a
// proxy is set and NODE_USE_ENV_PROXY has not already done so; a Node too
// old to have it is left as it is. Returns whether it was turned on.
export function useEnvProxy(
  env: NodeJS.ProcessEnv = process.env,
  set: ((env: NodeJS.ProcessEnv) => unknown) | null = (http as { setGlobalProxyFromEnv?: (env: NodeJS.ProcessEnv) => unknown }).setGlobalProxyFromEnv ?? null,
): boolean {
  if (!(env.HTTPS_PROXY || env.https_proxy) || env.NODE_USE_ENV_PROXY === '1' || typeof set !== 'function') return false;
  set(env);
  return true;
}

// Checks per token (keyed by its hash, never the token), so the Accounts
// panel's refresh does not ask the API each time. An unverifiable answer is
// kept for less long, to try again soon without hammering an API that is down.
const VERDICT_MS = 5 * 60_000;
const UNKNOWN_MS = 60_000;
const checks = new Map<string, { at: number; check: Promise<TokenCheck> }>();
const hash = (token: string) => createHash('sha256').update(token).digest('hex');

export function cachedCheck(
  token: string, opts: { fetch?: Fetch; now?: () => number } = {},
): Promise<TokenCheck> {
  const now = (opts.now ?? Date.now)();
  const key = hash(token);
  const hit = checks.get(key);
  if (hit && now - hit.at < VERDICT_MS) return hit.check;
  const check = checkToken(token, { fetch: opts.fetch });
  checks.set(key, { at: now, check });
  void check.then(c => {
    // an unknown answer ages out sooner: as if asked earlier
    if (c.status === 'unknown' && checks.get(key)?.check === check) checks.set(key, { at: now - (VERDICT_MS - UNKNOWN_MS), check });
  });
  return check;
}
export function rememberCheck(token: string, check: TokenCheck, now: number = Date.now()): void {
  checks.set(hash(token), { at: now, check: Promise.resolve(check) });
}
export function forgetChecks(): void { checks.clear(); }

// Verify [token] with the API and store it for [account] only if the API
// takes it: a refused token never replaces a working one. One the API could
// not be asked about (offline, or a proxy in the way) is stored only when
// the account has no token yet, which it cannot make worse; else the old
// one is kept and the result says to try again. Never throws and never
// logs the token.
export async function loginAndVerify(
  account: string, token: string, _configDir: string,
  opts: { fetch?: Fetch; path?: string } = {},
): Promise<LoginResult> {
  const path = opts.path ?? tokenPath();
  const clean = cleanToken(token);
  if ('error' in clean) return { account, loggedIn: false, detail: `${clean.error}; token not stored` };
  token = clean.token;
  const c = await checkToken(token, { fetch: opts.fetch });
  if (c.status === 'invalid') return { account, loggedIn: false, detail: `${c.detail}; token not stored` };
  if (c.status === 'unknown' && tokenFor(account, path) !== undefined) {
    return { account, loggedIn: false, detail: `could not verify: ${c.detail}; kept the stored token, try again` };
  }
  try { storeToken(account, token, path); }
  catch (e) { return { account, loggedIn: false, detail: `could not store token: ${redact(String(e), token)}` }; }
  // unverified, it is not remembered as good: the next look asks again
  if (c.status === 'unknown') return { account, loggedIn: false, detail: `stored, could not verify: ${c.detail}` };
  rememberCheck(token, c);
  return { account, loggedIn: true, email: c.email, detail: c.email ? `logged in as ${c.email}` : 'logged in' };
}

// Whether an account is logged in, and as whom. With a stored setup-token
// (which wins over the dir's own login, as it does for a session) the API is
// asked, through the cache; else `claude auth status --json` under its
// CLAUDE_CONFIG_DIR. Lets clients group by the real login rather than the
// account id, which two machines may map to different logins. A token that
// may not read its profile is logged in with no email. null when the check
// can't run or the API can't be asked: unknown, not logged out.
export interface AccountLogin { loggedIn: boolean; email: string | null }
export async function accountLogin(
  configDir: string, token: string | undefined,
  opts: { run?: Run; binary?: string | null; fetch?: Fetch; now?: () => number } = {},
): Promise<AccountLogin | null> {
  if (token) {
    const c = await cachedCheck(token, { fetch: opts.fetch, now: opts.now });
    if (c.status === 'unknown') return null;
    return c.status === 'valid' ? { loggedIn: true, email: c.email } : { loggedIn: false, email: null };
  }
  const bin = opts.binary !== undefined ? opts.binary : claudeBinary();
  if (!bin) return null;
  const run = opts.run ?? runFile;
  let stdout: string;
  try {
    ({ stdout } = await run(bin, ['auth', 'status', '--json'], {
      timeout: 30_000, env: { ...process.env, CLAUDE_CONFIG_DIR: configDir },
    }));
  } catch (e: any) {
    stdout = typeof e?.stdout === 'string' ? e.stdout : '';
  }
  try {
    const parsed = JSON.parse(stdout) as { loggedIn?: unknown; email?: unknown };
    if (typeof parsed !== 'object' || parsed === null) return null;
    const loggedIn = parsed.loggedIn === true;
    return { loggedIn, email: loggedIn && typeof parsed.email === 'string' && parsed.email ? parsed.email : null };
  } catch { return null; }
}
