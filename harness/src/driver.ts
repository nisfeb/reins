import type { EventEmitter } from 'node:events';
import type { AgentDescriptor, Image, Sid } from './envelope.js';
import type { Running } from './subagents.js';

// Session events (driver → harness):
//   'output'             (content: string)            raw JSON content block
//   'permission-request' ({ reqId, tool, input })     input is raw JSON text
//   'status'             ({ status, detail })         running|done|failed|killed
//   'usage'              ({ account, info })           a rate-limit event (RateLimitInfo)
//   'turn'               ({ working })                a turn starts or ends (optional:
//                                                     without it a send starts a turn
//                                                     and a "turn …" status ends it)
//   'no-turn'            ()                           a send opened no turn after all
//                                                     (a DeferredSession's queued send)
//   'checkpoint-dirs'    ({ dirs })                   where its checkpointed files are
//   'rewind-note'        ({ note })                   what its next message must tell
//                                                     the model of a rewind ('' once told)
//   'conversation'       ({ id })                     its id before it is logged; '' for none
//   exit semantics: after a terminal status (done/failed/killed) the session
//   emits nothing further and the harness drops it from the live map.
//   Drivers must not emit events before start() returns — defer initial
//   emissions with queueMicrotask.
export interface DriverSession {
  /** The session sends 'turn' events itself (else the harness infers turns). */
  readonly reportsTurns?: boolean;
  // inject: into the running turn, not after it (a driver may ignore it).
  // false: no turn opened (refused, empty, not an agent), so none will end
  send(text: string, images?: Image[], o?: { inject?: boolean }): boolean | void;
  answerPermission(reqId: string, verdict: 'allow' | 'deny'): void;
  kill(): void;
  // stop the current turn and its running subagents, keeping the session alive; absent when the agent can't
  interrupt?(): void;
  // stop one running background task or subagent by its id; the turn and the rest go on
  stopTask?(id: string): void;
  // switch the permission mode of a live session; absent when the agent has none
  setMode?(mode: string): void;
  // switch the model of a live session ('default' clears it); absent when the agent can't
  setModel?(model: string): void;
  // let this session go past its cost caps; absent when the agent has none
  overrideCap?(): void;
  // its subagents and background tasks still running; absent when the agent has none
  tasks?(): Running[];
  // a permission request it has put to the user and is waiting on
  asking?(): boolean;
  // restore the files its tools changed to their state before the user
  // message [id] (a checkpoint's id), or with confirm false only say what
  // that would change; absent when the agent keeps no checkpoints
  rewind?(id: string, confirm: boolean): void;
  // one question to a small model as this session's account, its answer's
  // text (goal mode's judge); absent when the agent has no such model
  ask?(system: string, prompt: string): Promise<string>;
  // the directories of the files its checkpoints cover: what a cleanup
  // must leave alone while the session lives; absent when it keeps none
  checkpointDirs?(): string[];
  readonly events: EventEmitter;
}

export interface Driver {
  readonly type: string;
  /** Its sessions send 'turn' events themselves (see DriverSession). */
  readonly reportsTurns?: boolean;
  discover(): Promise<AgentDescriptor[]>;
  start(sid: Sid, agentId: string, cwd: string, opts: string): DriverSession;
}

// output content for a mode request to an agent without permission modes
export const NO_MODES = JSON.stringify({ text: 'this agent has no permission modes' });

// Allow always rides the reqId, so the ship relays it unchanged: a
// request that can be always-allowed has a reqId ending ALWAYS_OFFER,
// and answering allow with reqId + ALWAYS_ANSWER allows it for good.
export const ALWAYS_OFFER = '+always';
export const ALWAYS_ANSWER = ':always';
export function splitAlways(reqId: string): { reqId: string; always: boolean } {
  return reqId.endsWith(ALWAYS_ANSWER)
    ? { reqId: reqId.slice(0, -ALWAYS_ANSWER.length), always: true }
    : { reqId, always: false };
}

// AskUserQuestion's answers ride the reqId the same way: such a request's
// reqId ends ANSWERS_OFFER, and the client answers allow with
// reqId + ANSWERS_ANSWER + base64url(JSON {question: answer}).
export const ANSWERS_OFFER = '+answers';
// a request a tool raises itself to ask the user (a mail send its grant
// confirms): its reqId carries CONFIRM_OFFER, and auto-allow never answers it
export const CONFIRM_OFFER = '+confirm';
export const ANSWERS_ANSWER = ':answers:';
export const ANSWERS_MAX_BYTES = 8192;
export function splitAnswers(answer: string): { reqId: string; answers: string | null } {
  const i = answer.indexOf(ANSWERS_ANSWER);
  return i < 0 ? { reqId: answer, answers: null }
    : { reqId: answer.slice(0, i), answers: answer.slice(i + ANSWERS_ANSWER.length) };
}

// The answers, if they are an object of question -> string over questions
// that were asked, within ANSWERS_MAX_BYTES; else null.
export function decodeAnswers(b64: string, input: unknown): Record<string, string> | null {
  if (b64.length > Math.ceil(ANSWERS_MAX_BYTES / 3) * 4 + 4 || !/^[A-Za-z0-9_-]*={0,2}$/.test(b64)) return null;
  const raw = Buffer.from(b64, 'base64url');
  if (raw.length === 0 || raw.length > ANSWERS_MAX_BYTES) return null;
  let parsed: unknown;
  try { parsed = JSON.parse(raw.toString('utf8')); } catch { return null; }
  if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) return null;
  const qs = (input as any)?.questions;
  const asked = new Set(Array.isArray(qs) ? qs.map((q: any) => q?.question).filter((q: unknown) => typeof q === 'string') : []);
  const entries = Object.entries(parsed as Record<string, unknown>);
  if (!entries.length || entries.some(([k, v]) => !asked.has(k) || typeof v !== 'string')) return null;
  return parsed as Record<string, string>;
}

export const NO_MODELS = JSON.stringify({ text: 'this agent cannot switch models' });

export const NO_CAP = JSON.stringify({ text: 'this agent has no cost cap' });

// A turn of exactly "/model <arg>" (surrounding space ignored) switches
// the model instead of prompting: the ship relays it as an ordinary send,
// so no new command. Only the SDK aliases or a full claude-* id reach
// setModel; anything else gets a note. As the desk's +model-ok: an alias,
// or claude- (or gemini-, Antigravity's) then a lowercase letter or digit, then lowercase letters,
// digits, '.' and '-', with an optional [1m], at most MODEL_MAX in all.
const MODEL_OK = /^(default|opus|sonnet|haiku|(claude|gemini)-[a-z0-9][a-z0-9.\-]*(\[1m\])?)$/;
export const MODEL_MAX = 64;
export function isModel(x: unknown): x is string {
  return typeof x === 'string' && x.length <= MODEL_MAX && MODEL_OK.test(x);
}
// "/stop-task <id>": the app's per-task Stop, as a turn the harness takes
// itself (the ship needs no new command); null for any other text
export function stopTaskCommand(text: string): string | null {
  const m = /^\/stop-task\s+([\w-]{1,80})$/.exec(text.trim());
  return m ? m[1] : null;
}
// "/rewind <checkpoint id>" asks what rewinding the session's files to
// before that user message would change; with " confirm" after it, does
// it. Both are turns the harness takes itself and open no turn of the
// model's. A bare "/rewind" is not one (the CLI has a command of its own).
const REWIND = /^\/rewind\s+([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})(\s+confirm)?$/i;
export function rewindCommand(text: string): { id: string; confirm: boolean } | null {
  const m = REWIND.exec(text.trim());
  return m ? { id: m[1].toLowerCase(), confirm: m[2] !== undefined } : null;
}
export const NO_REWIND = JSON.stringify({ text: 'this agent keeps no file checkpoints' });

// What ties a checkpoint to the user turn it precedes: the ship logs the
// turn's text itself, and the checkpoint carries this of the same text
// (trimmed): FNV-1a, 32 bits, over its UTF-16 units, as eight hex digits.
// The app computes the same (Rewind.kt).
export function turnHash(text: string): string {
  const t = text.trim();
  let h = 0x811c9dc5;
  for (let i = 0; i < t.length; i++) h = Math.imul(h ^ t.charCodeAt(i), 0x01000193) >>> 0;
  return h.toString(16).padStart(8, '0');
}

export function modelCommand(text: string): { model: string } | { note: string } | null {
  const m = /^\/model\s+(\S+)$/.exec(text.trim());
  if (!m) return null;
  return isModel(m[1]) ? { model: m[1] }
    : { note: JSON.stringify({ text: `unknown model ${m[1]}: use default, opus, sonnet, haiku, a claude-* id or a gemini-* id` }) };
}

// opts.env is ship-controlled on the plain start path, so a driver takes
// from it only the keys the harness itself injects (FLEET_WHO, on the
// fleet and resume paths). An arbitrary env would let a controller
// redirect an account token (ANTHROPIC_BASE_URL) or run code as the
// harness user (NODE_OPTIONS, LD_PRELOAD).
const ENV_ALLOW = new Set(['FLEET_WHO']);
export function allowedEnv(raw: unknown): Record<string, string> {
  const env: Record<string, string> = {};
  if (!raw || typeof raw !== 'object') return env;
  for (const [k, v] of Object.entries(raw)) if (ENV_ALLOW.has(k) && typeof v === 'string') env[k] = v;
  return env;
}

// the session's own key, for the reins CLI's "self": set here, by the
// harness, over anything the ship's opts say
export function withReinsSid(opts: string, key: string): string {
  let o: any;
  try { o = JSON.parse(opts || '{}'); } catch { return opts; }
  if (!o || typeof o !== 'object' || Array.isArray(o)) return opts;
  return JSON.stringify({ ...o, reinsSid: key });
}

export function sidKey(sid: Sid): string { return `${sid.controller}/${sid.key}`; }
