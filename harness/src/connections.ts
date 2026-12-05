// Service connections (protocol 20): a mail account this machine holds the
// secret for, stored beside harness.json in connections.json (mode 0600,
// git-ignored), the way account-tokens.json keeps setup-tokens. A secret is
// never logged, never printed, never sent to the ship and never shown to a
// session: sessions reach an account only through the mail tools
// (mail/tools.ts), and only as far as the grants their start carries.
//
// The grants ride the start opts as "connections", put there by the
// session's controller from its own record (never by a client). The
// harness keeps them only on a start the desk marks as the machine
// owner's; any other start has them stripped (stripGrants).
import { readFileSync, rmSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { DEFAULT_PATH } from './config.js';
import { writePrivateJson } from './tokens.js';

export const SCOPES = ['read', 'organize', 'draft', 'send', 'use'] as const;
export type Scope = (typeof SCOPES)[number];
export const isScope = (x: unknown): x is Scope => typeof x === 'string' && (SCOPES as readonly string[]).includes(x);

export interface ImapSecret {
  kind: 'imap';
  address: string; user: string; password: string;
  imapHost: string; imapPort: number;
  smtpHost: string; smtpPort: number;
}
export interface GmailSecret {
  kind: 'gmail';
  clientId: string; clientSecret: string; refreshToken: string;
  address?: string;            // learned on the first check
}
// any other key or token: set as [env] in the environment of the
// sessions granted 'use'. Unlike a mail secret the session can read it
export interface ValueSecret {
  kind: 'secret';
  value: string; env: string;
}
export type MailSecret = ImapSecret | GmailSecret;
export type ConnSecret = MailSecret | ValueSecret;
export const isMailSecret = (s: ConnSecret): s is MailSecret => s.kind !== 'secret';

// an environment variable a secret may set: not one the session itself runs on
export const ENV_NAME = /^[A-Z][A-Z0-9_]{0,63}$/;
const ENV_KEPT = new Set(['PATH', 'HOME', 'USER', 'LOGNAME', 'SHELL', 'TERM', 'TMPDIR', 'LANG', 'PWD', 'HOSTNAME', 'DISPLAY', 'EDITOR', 'VISUAL', 'PAGER']);
const ENV_KEPT_PREFIX = ['LD_', 'DYLD_', 'NODE_', 'NPM_', 'CLAUDE_', 'ANTHROPIC_', 'REINS_', 'GIT_', 'SSH_', 'XDG_', 'LC_'];
export const envNameOk = (n: string): boolean =>
  ENV_NAME.test(n) && !ENV_KEPT.has(n) && !ENV_KEPT_PREFIX.some(p => n.startsWith(p));
export type ConnStore = Record<string, ConnSecret>;

// a connection id is the ship's @uv, as it prints
export const CONN_ID = /^0v[0-9a-v.]{1,80}$/;
export const isConnId = (x: unknown): x is string => typeof x === 'string' && CONN_ID.test(x);

export function connectionsPath(cfgPath: string = DEFAULT_PATH): string {
  return join(dirname(cfgPath), 'connections.json');
}

const str = (x: unknown, max = 2048): string | null =>
  typeof x === 'string' && x.trim() && x.length <= max ? x.trim() : null;
const port = (x: unknown): number | null => {
  const n = typeof x === 'string' ? Number(x) : x;
  return Number.isInteger(n) && (n as number) > 0 && (n as number) < 65536 ? n as number : null;
};
const HOSTNAME = /^[a-z0-9.-]{1,253}$/i;
const ADDRESS = /^[^\s@<>]+@[^\s@<>]+\.[^\s@<>]+$/;

/** A secret from the fields the app sent, or why not. Says nothing of the values. */
export function parseSecret(kind: string, fields: unknown): ConnSecret | { error: string } {
  if (!fields || typeof fields !== 'object' || Array.isArray(fields)) return { error: 'no fields' };
  const f = fields as Record<string, unknown>;
  if (kind === 'imap') {
    const address = str(f.address, 320), password = str(f.password);
    const imapHost = str(f.imapHost, 253), smtpHost = str(f.smtpHost, 253);
    const imapPort = port(f.imapPort ?? 993), smtpPort = port(f.smtpPort ?? 465);
    if (!address || !ADDRESS.test(address)) return { error: 'address is not an email address' };
    if (!password) return { error: 'password missing' };
    if (!imapHost || !HOSTNAME.test(imapHost)) return { error: 'IMAP host missing or malformed' };
    if (!smtpHost || !HOSTNAME.test(smtpHost)) return { error: 'SMTP host missing or malformed' };
    if (!imapPort || !smtpPort) return { error: 'a port is out of range' };
    return { kind, address, user: str(f.user, 320) ?? address, password, imapHost, imapPort, smtpHost, smtpPort };
  }
  if (kind === 'gmail') {
    const clientId = str(f.clientId), clientSecret = str(f.clientSecret), refreshToken = str(f.refreshToken, 4096);
    if (!clientId || !clientSecret || !refreshToken) return { error: 'client id, client secret and refresh token are all needed' };
    return { kind, clientId, clientSecret, refreshToken };
  }
  if (kind === 'secret') {
    const value = typeof f.value === 'string' && f.value.trim() && f.value.length <= 16384 ? f.value.trim() : null;
    const env = str(f.env, 64);
    if (!value) return { error: 'the value is missing' };
    if (!env || !envNameOk(env)) return { error: 'the variable name must be capitals, digits and _, and not one the session runs on (PATH, HOME, CLAUDE_..., GIT_... and the like)' };
    return { kind, value, env };
  }
  return { error: `unknown kind ${kind}` };
}

function valid(x: unknown): x is ConnSecret {
  if (!x || typeof x !== 'object') return false;
  const k = (x as ConnSecret).kind;
  if (k === 'imap') return !('error' in parseSecret('imap', x));
  if (k === 'gmail') return !('error' in parseSecret('gmail', x));
  if (k === 'secret') return !('error' in parseSecret('secret', x));
  return false;
}

/** The store, or {} when absent or unreadable. An entry that does not parse is dropped. Never throws. */
export function loadConnections(path: string = connectionsPath()): ConnStore {
  let raw: unknown;
  try { raw = JSON.parse(readFileSync(path, 'utf8')); } catch { return {}; }
  if (!raw || typeof raw !== 'object' || Array.isArray(raw)) return {};
  const out: ConnStore = {};
  for (const [id, v] of Object.entries(raw as Record<string, unknown>)) if (isConnId(id) && valid(v)) out[id] = v;
  return out;
}

export function putConnection(id: string, secret: ConnSecret, path: string = connectionsPath()): void {
  if (!isConnId(id)) throw new Error('not a connection id');
  const store = loadConnections(path);
  store[id] = secret;
  writePrivateJson(path, store);
}

/** Drop [id]; true when it was there. The file goes when it empties. */
export function removeConnection(id: string, path: string = connectionsPath()): boolean {
  const store = loadConnections(path);
  if (!(id in store)) return false;
  delete store[id];
  if (Object.keys(store).length) writePrivateJson(path, store);
  else rmSync(path, { force: true });
  return true;
}

// What a session may do with one connection, from its start opts.
export interface Grant {
  id: string;
  name: string;                // the connection's name, which the tools call it by
  scopes: Scope[];
  confirm: Scope[];            // scopes that ask the user first
  allow: string[];             // who send may reach: addresses, @domains, or *
}

const scopes = (x: unknown): Scope[] => Array.isArray(x) ? [...new Set(x.filter(isScope))] : [];

/** The grants in start opts ("connections"); malformed ones are dropped. */
export function parseGrants(x: unknown): Grant[] {
  if (!Array.isArray(x)) return [];
  const out: Grant[] = [];
  const names = new Set<string>();
  for (const g of x.slice(0, 32)) {
    if (!g || typeof g !== 'object' || !isConnId(g.id)) continue;
    const s = scopes(g.scopes);
    if (!s.length) continue;
    let name = (str(g.name, 80) ?? g.id).replace(/\s+/g, ' ');
    while (names.has(name)) name += "'";
    names.add(name);
    out.push({ id: g.id, name, scopes: s, confirm: scopes(g.confirm),
      allow: Array.isArray(g.allow) ? g.allow.filter((a: unknown): a is string => typeof a === 'string' && !!a.trim()).map((a: string) => a.trim().toLowerCase()).slice(0, 500) : [] });
  }
  return out;
}

/**
 * A start's opts with any grants removed unless [owner]: only a start the
 * desk vouches for as the machine owner's may carry them. Returns the
 * opts string to use (the same string when nothing changed).
 */
export function stripGrants(opts: Record<string, unknown>, raw: string, owner: boolean): string {
  if (owner || !('connections' in opts)) return raw;
  delete opts.connections;
  return JSON.stringify(opts);
}

/** May send reach [address] under [allow]? Exact address, @domain, or *. */
export function allowedRecipient(address: string, allow: string[]): boolean {
  const a = address.trim().toLowerCase();
  const at = a.lastIndexOf('@');
  if (at < 1) return false;
  const domain = a.slice(at);
  return allow.some(x => x === '*' || x === a || (x.startsWith('@') && x === domain));
}
