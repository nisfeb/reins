// A session whose real driver session arrives later (after fleet setup).
// Calls made before then are replayed in order.
import { EventEmitter } from 'node:events';
import { NO_MODES, NO_MODELS, NO_CAP, NO_REWIND, type DriverSession } from './driver.js';
import type { Image } from './envelope.js';
import type { Running } from './subagents.js';

// makes the real session; abandon undoes what getting ready took (a fleet
// claim) when the session is killed first and never made
export type Maker = (() => DriverSession) & { abandon?: () => void };

const EVENTS = ['output', 'permission-request', 'status', 'usage', 'turn', 'no-turn', 'host-jobs', 'checkpoint-dirs', 'rewind-note', 'conversation'] as const;

export class DeferredSession implements DriverSession {
  readonly events = new EventEmitter();
  private real: DriverSession | null = null;
  private queue: Array<(s: DriverSession) => void> = [];
  private killed = false;

  constructor(ready: Promise<Maker>, readonly reportsTurns = false) {
    ready.then(make => {
      // killed while waiting: never start it, and give back what it held
      if (this.killed) { make.abandon?.(); return; }
      const s = make();
      this.real = s;
      for (const e of EVENTS) s.events.on(e, (x: unknown) => this.events.emit(e, x));
      for (const f of this.queue.splice(0)) f(s);
    }).catch(err => {
      this.events.emit('status', { status: 'failed', detail: `start failed: ${String(err)}` });
    });
  }
  private call(f: (s: DriverSession) => void) { if (this.real) f(this.real); else this.queue.push(f); }
  // queued, it counts as a turn until the real session says otherwise
  send(text: string, images?: Image[], o?: { inject?: boolean }): boolean | void {
    const go = (s: DriverSession) => o ? s.send(text, images, o) : s.send(text, images);
    if (this.real) return go(this.real);
    this.queue.push(s => { if (go(s) === false) this.events.emit('no-turn'); });
  }
  answerPermission(reqId: string, verdict: 'allow' | 'deny'): void { this.call(s => s.answerPermission(reqId, verdict)); }
  setMode(mode: string): void {
    this.call(s => s.setMode ? s.setMode(mode) : this.events.emit('output', { content: NO_MODES }));
  }
  stopTask(id: string): void { this.call(s => s.stopTask?.(id)); }
  setModel(model: string): void {
    this.call(s => s.setModel ? s.setModel(model) : this.events.emit('output', { content: NO_MODELS }));
  }
  // interrupt/overrideCap are optional on DriverSession, but the harness probes
  // them by presence (interrupt?.() / if (overrideCap)). Always expose them so a
  // deferred fleet/resumed session isn't treated as lacking the control; proxy
  // to the real session when it supports it, else match the "unsupported" reply.
  interrupt(): void { this.call(s => s.interrupt?.()); }
  overrideCap(): void {
    this.call(s => s.overrideCap ? s.overrideCap() : this.events.emit('output', { content: NO_CAP }));
  }
  rewind(id: string, confirm: boolean): void {
    this.call(s => s.rewind ? s.rewind(id, confirm) : this.events.emit('output', { content: NO_REWIND }));
  }
  /** Whether the real session can ask a model itself (ask always exists here). */
  canAsk(): boolean { return !!this.real?.ask; }
  ask(system: string, prompt: string): Promise<string> {
    return this.real?.ask ? this.real.ask(system, prompt) : Promise.reject(new Error(this.real ? 'this agent cannot reach the judge model' : 'the session has not started'));
  }
  tasks(): Running[] { return this.real?.tasks?.() ?? []; }
  asking(): boolean { return this.real?.asking?.() ?? false; }
  checkpointDirs(): string[] { return this.real?.checkpointDirs?.() ?? []; }
  kill(): void {
    if (this.real) this.real.kill();
    else { this.killed = true; this.queue = []; this.events.emit('status', { status: 'killed', detail: '' }); }
  }
}
