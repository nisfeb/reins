// Core daemon: routes ship requests to driver sessions and driver events
// back to the ship. Driver-agnostic; protocol knowledge lives in envelope.ts.
import { LickClient } from './lick-client.js';
import { sidKey, type Driver, type DriverSession } from './driver.js';
import { Reporter, type RateLimitInfo } from './reporter.js';
import { loadConfig, type Config } from './config.js';
import type { AgentDescriptor, ShipRequest, Sid } from './envelope.js';

interface Live { sid: Sid; session: DriverSession }

export class Harness {
  private client: LickClient;
  private sessions = new Map<string, Live>();
  private agentIndex = new Map<string, Driver>();   // agentId → driver
  private descriptors: AgentDescriptor[] = [];
  readonly reporter: Reporter;

  constructor(sockPath: string, private drivers: Driver[], opts: { reconnectMs?: number; cfg?: Config } = {}) {
    this.client = new LickClient(sockPath, opts);
    this.reporter = new Reporter(
      (kind, body) => this.client.sendEvent({ type: 'report', kind: kind as any, body }),
      opts.cfg ?? loadConfig('/nonexistent'), () => this.sessions.size);
    this.client.on('connect', () => this.sendHello());
    this.client.on('request', (id: string, req: ShipRequest) => this.dispatch(id, req));
    this.client.on('protocol-error', (msg: string) => console.error(`[harness] protocol error: ${msg}`));
  }

  async start(): Promise<void> {
    this.descriptors = [];
    this.agentIndex.clear();
    for (const d of this.drivers) {
      for (const a of await d.discover()) {
        this.descriptors.push(a);
        this.agentIndex.set(a.id, d);
      }
    }
    this.reporter.start();
    await this.client.start();
  }

  liveSids(): Sid[] { return [...this.sessions.values()].map(l => l.sid); }

  private sendHello(): void {
    this.client.sendEvent({
      type: 'hello', version: 1,
      drivers: this.drivers.map(d => d.type),
      agents: this.descriptors,
      live: this.liveSids(),
    });
    this.reporter.sendAll();
  }

  private error(reqId: string, msg: string): void {
    this.client.sendEvent({ type: 'error', reqId, msg });
  }

  private dispatch(id: string, req: ShipRequest): void {
    const key = sidKey(req.sid);
    try {
      switch (req.action) {
        case 'start': {
          if (this.sessions.has(key)) return this.error(id, `duplicate session ${key}`);
          const driver = this.agentIndex.get(req.agentId);
          if (!driver) return this.error(id, `unknown agent ${req.agentId}`);
          const session = driver.start(req.sid, req.agentId, req.cwd, req.opts);
          // register before attach so a synchronously-emitting driver can't leave a ghost entry
          this.sessions.set(key, { sid: req.sid, session });
          this.attach(req.sid, key, session);
          return;
        }
        case 'send': {
          const live = this.sessions.get(key);
          if (!live) return this.error(id, `unknown session ${key}`);
          return live.session.send(req.text);
        }
        case 'permission': {
          const live = this.sessions.get(key);
          if (!live) return this.error(id, `unknown session ${key}`);
          return live.session.answerPermission(req.reqId, req.verdict);
        }
        case 'kill': {
          const live = this.sessions.get(key);
          if (!live) return this.error(id, `unknown session ${key}`);
          return live.session.kill();
        }
      }
    } catch (err) {
      // a throwing driver must not take down the daemon
      this.error(id, String(err));
    }
  }

  private attach(sid: Sid, key: string, session: DriverSession): void {
    session.events.on('output', ({ content }: { content: string }) =>
      this.client.sendEvent({ type: 'output', sid, content }));
    session.events.on('permission-request',
      ({ reqId, tool, input }: { reqId: string; tool: string; input: string }) =>
        this.client.sendEvent({ type: 'permission-request', sid, reqId, tool, input }));
    session.events.on('usage', ({ account, info }: { account: string; info: RateLimitInfo }) =>
      this.reporter.recordUsage(account, info));
    session.events.on('status',
      ({ status, detail }: { status: 'running' | 'done' | 'failed' | 'killed'; detail: string }) => {
        this.client.sendEvent({ type: 'status', sid, status, detail });
        if (status === 'done' || status === 'failed' || status === 'killed') {
          this.sessions.delete(key);
          void this.reporter.sendProjects();
          session.events.removeAllListeners();   // terminal: drop listeners so a misbehaving session can't emit further
        }
      });
  }

  async stop(): Promise<void> {
    this.reporter.stop();
    for (const { session } of this.sessions.values()) session.kill();
    await this.client.stop();
  }
}
