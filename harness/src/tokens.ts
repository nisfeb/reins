// Per-account Claude setup-tokens (CLAUDE_CODE_OAUTH_TOKEN), stored beside
// harness.json in account-tokens.json (mode 0600, git-ignored). A token is a
// SECRET: it is never logged, never printed, and never leaves through a scry
// or an event body. Only the driver reads it, to set the env of the account's
// agent; the ship is told the login succeeded or failed, never the token.
import {
  chmodSync, closeSync, fsyncSync, lstatSync, mkdirSync, openSync, readFileSync, renameSync, rmSync, writeSync,
} from 'node:fs';
import { dirname, join } from 'node:path';
import { randomBytes } from 'node:crypto';
import { DEFAULT_PATH } from './config.js';

// account-tokens.json sits in the same directory as the harness.json in
// use: ~/.config/reins by default, or beside the file REINS_CONFIG names.
// Every reader and writer passes that config path, so a token stored
// through a custom config is the one its sessions read.
export function tokenPath(cfgPath: string = DEFAULT_PATH): string {
  return join(dirname(cfgPath), 'account-tokens.json');
}

// The whole store: account id -> token. Loaded fresh each read so a write by
// one process is seen by the next; kept in memory only as long as a call needs.
export type TokenStore = Record<string, string>;

// Read the store, or {} when the file is absent, empty, unreadable or not a
// JSON object of strings. Never throws, never logs a token.
export function loadTokens(path: string = tokenPath()): TokenStore {
  let text: string;
  try { text = readFileSync(path, 'utf8'); } catch { return {}; }
  let raw: unknown;
  try { raw = JSON.parse(text); } catch { return {}; }
  if (!raw || typeof raw !== 'object' || Array.isArray(raw)) return {};
  const out: TokenStore = {};
  for (const [k, v] of Object.entries(raw as Record<string, unknown>)) {
    if (typeof v === 'string' && v) out[k] = v;
  }
  return out;
}

// Look up one account's token; undefined when none is stored.
export function tokenFor(account: string, path: string = tokenPath()): string | undefined {
  return loadTokens(path)[account] || undefined;
}

// The lookup of a harness whose harness.json is [cfgPath] (REINS_CONFIG):
// the tokens beside it, where a login request stores them, so sessions and
// login checks read the same file the login wrote.
export function tokensBeside(cfgPath: string): (account: string) => string | undefined {
  const path = tokenPath(cfgPath);
  return account => tokenFor(account, path);
}

// Store [token] for [account], creating the file at mode 0600 if absent and
// keeping every other account's token. Written to a temp file beside it,
// synced and renamed over, so a crash leaves the old file or the new one.
// The directory is created at 0700. No token is ever logged.
export function storeToken(account: string, token: string, path: string = tokenPath()): void {
  let st: ReturnType<typeof lstatSync> | null = null;
  try { st = lstatSync(path); } catch (e: any) { if (e?.code !== 'ENOENT') throw e; }
  if (st?.isSymbolicLink()) throw new Error(`${path} is a symlink; refused`);
  const store = st ? loadTokens(path) : {};
  store[account] = token;
  writePrivateJson(path, store);
}

// Write [value] as JSON to [path] at mode 0600: to a temp file beside it,
// synced and renamed over, so a crash leaves the old file or the new one.
// The directory is created at 0700; a symlink at [path] is refused. Shared
// by every store of secrets (setup-tokens, connections).
export function writePrivateJson(path: string, value: unknown): void {
  const dir = dirname(path);
  let st: ReturnType<typeof lstatSync> | null = null;
  try { st = lstatSync(path); } catch (e: any) { if (e?.code !== 'ENOENT') throw e; }
  if (st?.isSymbolicLink()) throw new Error(`${path} is a symlink; refused`);
  if (!st) mkdirSync(dir, { recursive: true, mode: 0o700 });
  const base = path.slice(dir.length + 1);
  const tmp = join(dir, `.${base}.${process.pid}.${randomBytes(6).toString('hex')}.tmp`);
  const fd = openSync(tmp, 'wx', 0o600);
  try {
    try { writeSync(fd, JSON.stringify(value, null, 2) + '\n'); fsyncSync(fd); }
    finally { closeSync(fd); }
    chmodSync(tmp, 0o600);
    renameSync(tmp, path);
  } catch (e) {
    rmSync(tmp, { force: true });
    throw e;
  }
}
