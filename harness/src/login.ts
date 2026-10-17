// Account login: verify a Claude setup-token by running the bundled
// `claude auth status --json`, and store it once it works. A token is a SECRET: it is passed to
// the verify step through the env, never on the command line, never logged,
// and redacted from any error text we surface.
import { existsSync } from 'node:fs';
import { join } from 'node:path';
import { HARNESS_DIR } from './version.js';
import { runFile, type Run } from './reports.js';
import { storeToken, tokenPath } from './tokens.js';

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

export interface LoginResult { account: string; loggedIn: boolean; detail: string }

// Redact anything that looks like the token from a message, so an error that
// echoes the env or argv can never leak it.
function redact(msg: string, token: string): string {
  return token ? msg.split(token).join('[redacted]') : msg;
}

// Verify [token] with `claude auth status --json` under this account's
// CLAUDE_CONFIG_DIR and the token in the env, then store it for [account]
// only if that says loggedIn: a bad token never replaces a working one.
// With no bundled claude binary there is nothing to verify with, so the
// token is stored unverified (else such a harness could never log in) and
// the result says so. Never throws and never logs the token.
export async function loginAndVerify(
  account: string, token: string, configDir: string,
  opts: { run?: Run; binary?: string | null; path?: string } = {},
): Promise<LoginResult> {
  const store = (r: LoginResult): LoginResult => {
    try { storeToken(account, token, opts.path ?? tokenPath()); return r; }
    catch (e) { return { account, loggedIn: false, detail: `could not store token: ${redact(String(e), token)}` }; }
  };
  const bin = opts.binary !== undefined ? opts.binary : claudeBinary();
  if (!bin) return store({ account, loggedIn: false, detail: 'no bundled claude binary found; token stored, unverified' });

  const run = opts.run ?? runFile;
  let out: string;
  let err: unknown = null;
  try {
    ({ stdout: out } = await run(bin, ['auth', 'status', '--json'], {
      timeout: 30_000,
      env: { ...process.env, CLAUDE_CONFIG_DIR: configDir, CLAUDE_CODE_OAUTH_TOKEN: token },
    }));
  } catch (e: any) {
    // a non-zero exit carries stdout on e.stdout; try to parse it before failing
    out = typeof e?.stdout === 'string' ? e.stdout : '';
    err = e;
  }
  let parsed: { loggedIn?: unknown; authMethod?: unknown } | null = null;
  try { parsed = JSON.parse(out); } catch { /* not JSON */ }
  if (parsed?.loggedIn === true) {
    const method = typeof parsed.authMethod === 'string' && !err ? parsed.authMethod : '';
    return store({ account, loggedIn: true, detail: method || 'logged in' });
  }
  const kept = '; token not stored';
  if (err) return { account, loggedIn: false, detail: `verify failed: ${redact(String((err as any)?.message ?? err), token)}${kept}` };
  return { account, loggedIn: false, detail: `still logged out${kept}` };
}

// Whether an account is logged in, and as whom, from `claude auth status
// --json` under its CLAUDE_CONFIG_DIR (and its stored setup-token, which wins
// over the dir's own login, as it does for a session). Lets clients group by
// the real login rather than the account id, which two machines may map to
// different logins. A setup-token login is logged in with no email: a token
// can't say whose it is. null when the check can't run or fails.
export interface AccountLogin { loggedIn: boolean; email: string | null }
export async function accountLogin(
  configDir: string, token: string | undefined,
  opts: { run?: Run; binary?: string | null } = {},
): Promise<AccountLogin | null> {
  const bin = opts.binary !== undefined ? opts.binary : claudeBinary();
  if (!bin) return null;
  const run = opts.run ?? runFile;
  let stdout: string;
  try {
    ({ stdout } = await run(bin, ['auth', 'status', '--json'], {
      timeout: 30_000,
      env: { ...process.env, CLAUDE_CONFIG_DIR: configDir, ...(token ? { CLAUDE_CODE_OAUTH_TOKEN: token } : {}) },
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
