import type { EventEmitter } from 'node:events';
import type { AgentDescriptor, Image, Sid } from './envelope.js';

// Session events (driver → harness):
//   'output'             (content: string)            raw JSON content block
//   'permission-request' ({ reqId, tool, input })     input is raw JSON text
//   'status'             ({ status, detail })         running|done|failed|killed
//   'usage'              ({ account, info })           a rate-limit event (RateLimitInfo)
//   exit semantics: after a terminal status (done/failed/killed) the session
//   emits nothing further and the harness drops it from the live map.
//   Drivers must not emit events before start() returns — defer initial
//   emissions with queueMicrotask.
export interface DriverSession {
  send(text: string, images?: Image[]): void;
  answerPermission(reqId: string, verdict: 'allow' | 'deny'): void;
  kill(): void;
  // switch the permission mode of a live session; absent when the agent has none
  setMode?(mode: string): void;
  // switch the model of a live session ('default' clears it); absent when the agent can't
  setModel?(model: string): void;
  readonly events: EventEmitter;
}

export interface Driver {
  readonly type: string;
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

export const NO_MODELS = JSON.stringify({ text: 'this agent cannot switch models' });

// A turn of exactly "/model <arg>" (surrounding space ignored) switches
// the model instead of prompting: the ship relays it as an ordinary send,
// so no new command. Only the SDK aliases or a full claude-* id reach
// setModel; anything else gets a note.
const MODEL_OK = /^(default|opus|sonnet|haiku|claude-[a-z0-9][a-z0-9.\-]*(\[1m\])?)$/;
export function modelCommand(text: string): { model: string } | { note: string } | null {
  const m = /^\/model\s+(\S+)$/.exec(text.trim());
  if (!m) return null;
  return MODEL_OK.test(m[1]) ? { model: m[1] }
    : { note: JSON.stringify({ text: `unknown model ${m[1]}: use default, opus, sonnet, haiku or a claude-* id` }) };
}

export function sidKey(sid: Sid): string { return `${sid.controller}/${sid.key}`; }
