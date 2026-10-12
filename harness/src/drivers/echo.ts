// Deterministic test agent — behavior mirrors tools/fake-harness.mjs exactly.
import { EventEmitter } from 'node:events';
import type { Driver, DriverSession } from '../driver.js';
import { isMode, type AgentDescriptor, type Image, type Sid } from '../envelope.js';

class EchoSession implements DriverSession {
  readonly events = new EventEmitter();
  private permSeq = 1;
  private dead = false;   // set on kill (terminal): all further calls no-op

  constructor(opts: string) {
    queueMicrotask(() => {
      this.events.emit('status', { status: 'running', detail: '' });
      let mode = 'default';
      try { const o = JSON.parse(opts); if (isMode(o.permissionMode)) mode = o.permissionMode; } catch { /* echo */ }
      this.events.emit('output', { content: JSON.stringify({ mode }) });
      if (process.env.REINS_ECHO_USAGE === '1') {
        let account = 'echo';
        try { const o = JSON.parse(opts); if (typeof o.account === 'string') account = o.account; } catch { /* echo */ }
        this.events.emit('usage', { account,
          info: { status: 'allowed', rateLimitType: 'five_hour', utilization: 0.25,
                  resetsAt: Math.floor(Date.now() / 1000) + 3600 } });
      }
    });
  }
  send(text: string, images: Image[] = []): void {
    if (this.dead) return;
    const tag = images.length ? ` [images: ${images.length}]` : '';
    queueMicrotask(() => {
      if (text.includes('permit')) {
        this.events.emit('permission-request',
          { reqId: `perm-${this.permSeq++}`, tool: 'dangerous-tool', input: '{"arg":1}' });
      } else {
        this.events.emit('output', { content: JSON.stringify({ text: `echo: ${text}${tag}` }) });
        this.events.emit('status', { status: 'running', detail: 'turn done' });
      }
    });
  }
  answerPermission(_reqId: string, verdict: 'allow' | 'deny'): void {
    if (this.dead) return;
    queueMicrotask(() =>
      this.events.emit('output', { content: JSON.stringify({ text: `permission ${verdict} received` }) }));
  }
  setMode(mode: string): void {
    if (this.dead) return;
    queueMicrotask(() => this.events.emit('output', { content: JSON.stringify({ mode }) }));
  }
  kill(): void {
    if (this.dead) return;
    this.dead = true;
    queueMicrotask(() => this.events.emit('status', { status: 'killed', detail: '' }));
  }
}

export class EchoDriver implements Driver {
  readonly type = 'echo';
  discover(): Promise<AgentDescriptor[]> {
    return Promise.resolve([{ id: 'echo', type: 'echo', name: 'Echo Agent', meta: '{}' }]);
  }
  start(_sid: Sid, _agentId: string, _cwd: string, opts: string): DriverSession {
    return new EchoSession(opts);
  }
}
