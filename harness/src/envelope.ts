// v1 envelope codec for the reins lick protocol. Field names are PINNED by
// the Hoon side (desk/lib/reins.hoon) — change nothing here without changing
// the ship first.
import { frame, deframe, stringToCord, cordToString, type Noun } from './jamcue.js';
import { isModel } from './driver.js';

export interface Sid { controller: string; key: string }
export interface Image { mime: string; data: string }
export interface AgentDescriptor { id: string; type: string; name: string; meta: string }

export type ShipRequest =
  // owner: the desk vouches the start comes from the machine's owner (its
  // own ship or its only allowed ship); sent only for harness-config
  | { action: 'start'; sid: Sid; agentId: string; cwd: string; opts: string; protocol?: number; owner?: true }
  // inject: into the running turn ("send now", v0.2.16)
  | { action: 'send'; sid: Sid; text: string; images: Image[]; inject?: true }
  | { action: 'permission'; sid: Sid; reqId: string; verdict: 'allow' | 'deny' }
  | { action: 'kill'; sid: Sid }
  | { action: 'interrupt'; sid: Sid }
  | { action: 'mode'; sid: Sid; mode: string }
  // switch a live session's model (protocol 13): the desk's %set-model, so
  // the switch logs no user turn the way a "/model x" turn did
  | { action: 'model'; sid: Sid; model: string }
  // store a Claude setup-token for an account and verify it (v0.2.34). No
  // sid: it targets no session. The token is a secret, never logged.
  | { action: 'login'; account: string; token: string }
  // service connections (protocol 20): store a connection's secret (fields
  // is the app's JSON of them), check one, or remove one. No sid. The
  // fields are secrets, never logged; the desk lets only the owner send them
  | { action: 'connection-put'; id: string; kind: string; fields: string }
  | { action: 'connection-check'; id: string }
  | { action: 'connection-remove'; id: string }
  // watch a connection's inbox for the schedules that run on new mail, or stop
  | { action: 'connection-watch'; id: string; on: boolean };

// the permission modes reins offers (never bypassPermissions or dontAsk)
export const MODES = ['default', 'auto', 'acceptEdits', 'plan'] as const;
export function isMode(x: unknown): x is string {
  return typeof x === 'string' && (MODES as readonly string[]).includes(x);
}

// the reasoning-effort levels the Agent SDK accepts; set at start only
export const EFFORTS = ['low', 'medium', 'high', 'xhigh', 'max'] as const;
export function isEffort(x: unknown): x is (typeof EFFORTS)[number] {
  return typeof x === 'string' && (EFFORTS as readonly string[]).includes(x);
}

export type HarnessEvent =
  | { type: 'hello'; version: 1; drivers: string[]; agents: AgentDescriptor[]; live: Sid[];
      harness?: { version: string; sha: string; protocol: number } }
  | { type: 'inventory'; agents: AgentDescriptor[] }
  | { type: 'output'; sid: Sid; content: string }
  | { type: 'permission-request'; sid: Sid; reqId: string; tool: string; input: string }
  // git: the cwd's git state at turn end (F2, read-only); an older desk
  // ignores it, so it is optional and the field may be absent.
  // attention (F3): the session raised its hand with [needs-attention: ...];
  // the reason to set, or '' to clear it on a turn start. Optional and
  // additive; an older desk ignores it.
  | { type: 'status'; sid: Sid; status: 'running' | 'done' | 'failed' | 'killed'; detail: string;
      git?: { branch: string; ahead: number; behind: number; dirty: number; commits: number };
      attention?: string }
  // sid (protocol-additive): the session the error concerns, when the
  // request named one (a refused start, an unknown session); an older desk
  // ignores it
  | { type: 'error'; reqId: string; msg: string; sid?: Sid }
  // login (v0.2.34): a login-verification result {account, loggedIn, detail};
  // secret-free (no token). An older desk ignores an unknown report kind.
  // connection (protocol 20): {id, status, detail, address?}, secret-free.
  // conn-audit: one entry of a connection's activity log {id, sid, tool,
  // outcome, note}. conn-mail: a watched inbox's new mark {id, mark}
  | { type: 'report'; kind: 'machine' | 'projects' | 'usage' | 'spend' | 'login' | 'connection' | 'conn-audit' | 'conn-mail' | 'watchdog'; body: unknown }
  // the reins CLI (protocol 19): ask this machine's controller to start a
  // session here, or to send, interrupt or end one it controls. An older
  // desk drops it as a bad event
  // parent (protocol 21): the session the CLI ran in; its controller gets
  // the start. An older desk ignores it
  | { type: 'do'; op: 'start'; agentId: string; cwd: string; opts: string; parent?: Sid }
  | { type: 'do'; op: 'send'; sid: Sid; text: string }
  | { type: 'do'; op: 'interrupt' | 'end'; sid: Sid };

export type Decoded =
  | { id: string; req: ShipRequest }
  | { id: string; event: Record<string, unknown> }   // echoes/tests only; ship never sends events
  // id and sid, when the message got that far: the request to answer with
  // an error event, and the session it named
  | { error: string; id?: string; sid?: Sid };

const MARK = 'reins';

function isSid(x: unknown): x is Sid {
  return !!x && typeof x === 'object'
    && typeof (x as Sid).controller === 'string' && (x as Sid).controller.startsWith('~')
    && typeof (x as Sid).key === 'string' && (x as Sid).key.startsWith('0v');
}

// images are optional and lenient: a malformed entry is dropped
function parseImages(x: unknown): Image[] {
  if (!Array.isArray(x)) return [];
  return x.filter((i): i is Image => !!i && typeof i === 'object'
      && typeof (i as Image).mime === 'string' && typeof (i as Image).data === 'string')
    .map(i => ({ mime: i.mime, data: i.data }));
}

function parseReq(body: unknown): ShipRequest | null {
  if (!body || typeof body !== 'object') return null;
  const b = body as Record<string, unknown>;
  // login carries no sid: an account id and its setup-token, trimmed of the
  // whitespace a paste brings
  if (b.action === 'login') {
    if (typeof b.account !== 'string' || typeof b.token !== 'string') return null;
    return { action: 'login', account: b.account, token: b.token.trim() };
  }
  if (b.action === 'connection-put') {
    if (typeof b.id !== 'string' || typeof b.kind !== 'string' || typeof b.fields !== 'string') return null;
    return { action: 'connection-put', id: b.id, kind: b.kind, fields: b.fields };
  }
  if (b.action === 'connection-watch') {
    if (typeof b.id !== 'string' || typeof b.on !== 'boolean') return null;
    return { action: 'connection-watch', id: b.id, on: b.on };
  }
  if (b.action === 'connection-check' || b.action === 'connection-remove') {
    if (typeof b.id !== 'string') return null;
    return { action: b.action, id: b.id };
  }
  if (!isSid(b.sid)) return null;
  // rebuild the sid so extra fields from the wire don't leak into events we echo back
  const sid: Sid = { controller: b.sid.controller, key: b.sid.key };
  switch (b.action) {
    case 'start':
      if (typeof b.agentId !== 'string') return null;
      return { action: 'start', sid, agentId: b.agentId,
               cwd: typeof b.cwd === 'string' ? b.cwd : '',
               opts: typeof b.opts === 'string' ? b.opts : '{}',
               // the desk's protocol (0.2.11 on); an older desk sends none
               ...(typeof b.protocol === 'number' ? { protocol: b.protocol } : {}),
               ...(b.owner === true ? { owner: true as const } : {}) };
    case 'send':
      if (typeof b.text !== 'string') return null;
      return { action: 'send', sid, text: b.text, images: parseImages(b.images),
               ...(b.inject === true ? { inject: true as const } : {}) };
    case 'permission':
      if (typeof b.reqId !== 'string' || (b.verdict !== 'allow' && b.verdict !== 'deny')) return null;
      return { action: 'permission', sid, reqId: b.reqId, verdict: b.verdict };
    case 'kill':
      return { action: 'kill', sid };
    case 'interrupt':
      return { action: 'interrupt', sid };
    case 'mode':
      if (!isMode(b.mode)) return null;
      return { action: 'mode', sid, mode: b.mode };
    case 'model':
      if (!isModel(b.model)) return null;
      return { action: 'model', sid, model: b.model };
    default:
      return null;
  }
}

export function decodeMessage(buf: Uint8Array): Decoded | null {
  const got = deframe(buf);
  if (!got) return null;
  return decodeNoun(got.noun);
}

// Decode an already-cued noun (callers that deframe themselves avoid a double decode).
export function decodeNoun(noun: Noun): Decoded | null {
  if (typeof noun === 'bigint') return { error: 'atom message' };
  const [markNoun, envNoun] = noun;
  if (typeof markNoun !== 'bigint' || typeof envNoun !== 'bigint') return { error: 'bad cell shape' };
  if (cordToString(markNoun) !== MARK) return { error: 'bad mark' };
  let env: unknown;
  try { env = JSON.parse(cordToString(envNoun)); } catch { return { error: 'bad json' }; }
  if (!env || typeof env !== 'object') return { error: 'bad envelope' };
  const e = env as Record<string, unknown>;
  if (e.v !== 1) return { error: 'unsupported version' };
  if (typeof e.id !== 'string') return { error: 'missing id' };
  if (e.kind === 'event') return { id: e.id, event: (e.body ?? {}) as Record<string, unknown> };
  const named = e.body && typeof e.body === 'object' ? (e.body as Record<string, unknown>).sid : undefined;
  const about = isSid(named) ? { sid: { controller: named.controller, key: named.key } } : {};
  if (e.kind !== 'req') return { error: 'bad kind', id: e.id, ...about };
  const req = parseReq(e.body);
  if (!req) return { error: 'bad request body', id: e.id, ...about };
  return { id: e.id, req };
}

export function encodeEvent(id: string, event: HarnessEvent): Uint8Array {
  const env = JSON.stringify({ v: 1, id, kind: 'event', body: event });
  return frame([stringToCord(MARK), stringToCord(env)]);
}
