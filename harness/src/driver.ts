import type { EventEmitter } from 'node:events';
import type { AgentDescriptor, Sid } from './envelope.js';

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
  send(text: string): void;
  answerPermission(reqId: string, verdict: 'allow' | 'deny'): void;
  kill(): void;
  readonly events: EventEmitter;
}

export interface Driver {
  readonly type: string;
  discover(): Promise<AgentDescriptor[]>;
  start(sid: Sid, agentId: string, cwd: string, opts: string): DriverSession;
}

export function sidKey(sid: Sid): string { return `${sid.controller}/${sid.key}`; }
