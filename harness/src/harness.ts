// Core daemon: routes ship requests to driver sessions and driver events
// back to the ship. Driver-agnostic; protocol knowledge lives in envelope.ts.
import { SHELL_AGENT, SHELL_PROTOCOL, refusedShell } from './drivers/shell.js';
import { LickClient } from './lick-client.js';
import { sidKey, NO_MODES, NO_MODELS, modelCommand, type Driver, type DriverSession } from './driver.js';
import { Reporter, type RateLimitInfo } from './reporter.js';
import { addFleetSet, loadConfig, type Config } from './config.js';
import { basename } from 'node:path';
import { Fleet, holderTag } from './fleet.js';
import { DeferredSession } from './deferred.js';
import type { AgentDescriptor, ShipRequest, Sid } from './envelope.js';
import { harnessVersion, type HarnessVersion } from './version.js';
import { UpdateSession, UPDATE_AGENT, type UpdateSessionDeps } from './update.js';
import { KeptSessions } from './persist.js';
import { HANDOFF_AGENTS, handoffSession } from './handoff.js';
import type { Account } from './config.js';

// only Claude Code sessions can be resumed (the SDK's resume option)
const RESUMABLE = 'claude-code';
const RESUMED_NOTE = 'resumed after harness restart';
const INTERRUPTED_NOTE = '; the last turn was interrupted; send a message to continue';
// resumes that may begin without the session reporting in before it is dropped
const MAX_RESUMES = 3;

// working: whether an agent session has a turn in flight (undefined for a
// pseudo-agent: those always count as busy); reports: the driver says so
// itself with 'turn' events, else a send starts a turn and a "turn …"
// status or the end of the session ends it
interface Live { sid: Sid; session: DriverSession; working?: boolean; reports?: boolean }

export class Harness {
  private client: LickClient;
  private sessions = new Map<string, Live>();
  private agentIndex = new Map<string, Driver>();   // agentId → driver
  private descriptors: AgentDescriptor[] = [];
  readonly reporter: Reporter;
  private fleet: Fleet | null;

  private cfgPath?: string;
  private tag: string;
  private version: HarnessVersion | null = null;
  private update: Partial<UpdateSessionDeps>;
  private kept: KeptSessions;
  private accounts: Account[];
  // set by a graceful stop: kept sessions end quietly, to be resumed
  private stopping = false;
  private connected: Promise<void>;

  constructor(sockPath: string, private drivers: Driver[],
              opts: { reconnectMs?: number; cfg?: Config; cfgPath?: string; pier?: string;
                      update?: Partial<UpdateSessionDeps>; stateFile?: string; legacyStateFile?: string } = {}) {
    this.cfgPath = opts.cfgPath;
    this.update = opts.update ?? {};
    this.tag = holderTag(opts.pier ?? opts.cfg?.pier, sockPath);
    this.client = new LickClient(sockPath, opts);
    this.fleet = opts.cfg?.fleet ? new Fleet(opts.cfg.fleet.bin, opts.cfg.fleet.sets, undefined, this.tag) : null;
    this.reporter = new Reporter(
      (kind, body) => this.client.sendEvent({ type: 'report', kind: kind as any, body }),
      opts.cfg ?? loadConfig('/nonexistent'), () => this.sessions.size, { pier: opts.pier });
    this.kept = new KeptSessions(opts.stateFile, opts.legacyStateFile);
    this.accounts = opts.cfg?.accounts ?? loadConfig('/nonexistent').accounts;
    this.client.on('connect', () => this.sendHello());
    // after the hello: resumed sessions start once the ship can hear them
    this.connected = new Promise(res => this.client.once('connect', () => res()));
    this.client.on('request', (id: string, req: ShipRequest) => this.dispatch(id, req));
    this.client.on('protocol-error', (msg: string) => console.error(`[harness] protocol error: ${msg}`));
    this.client.on('connect-error', (msg: string) => console.error(`[harness] lick socket: ${msg} (retrying)`));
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
    this.version = await harnessVersion();
    this.reporter.start();
    const keep = new Set(this.kept.all().flatMap(k => (k.fleet ? [k.fleet.who] : [])));
    if (this.fleet) for (const s of await this.fleet.releaseStale(keep)) console.log(`[harness] released stale claim on ${s}`);
    this.resumeKept();   // registered now, so the first hello lists them as live
    await this.client.start();
  }

  // new-project made <root>/<name> and its fleet set: map them in the
  // config, reload the fleet map, and rescan so dispatch shows it at once
  async registerProject(root: string, name: string): Promise<void> {
    try {
      if (this.cfgPath) {
        addFleetSet(this.cfgPath, `${basename(root)}/${name}`, name);
        const fleet = loadConfig(this.cfgPath).fleet;
        this.fleet = fleet ? new Fleet(fleet.bin, fleet.sets, undefined, this.tag) : null;
      }
    } catch (e) {
      console.error(`[harness] mapping ${name} to its fleet set failed: ${e}`);
    } finally {
      await this.reporter.sendProjects();   // the project shows in dispatch either way
    }
  }

  fleetSets(): Record<string, string> { return this.fleet?.sets ?? {}; }

  // Discover the agents again and tell the ship: an agent's meta (Claude's
  // caps and today's spend) has moved. Coalesced to one every few seconds.
  private invTimer: NodeJS.Timeout | null = null;
  async refreshInventory(): Promise<void> {
    const agents: AgentDescriptor[] = [];
    for (const d of this.drivers) agents.push(...await d.discover());
    this.descriptors = agents;
    this.client.sendEvent({ type: 'inventory', agents });
  }
  inventoryChanged(): void {
    if (this.invTimer) return;
    this.invTimer = setTimeout(() => {
      this.invTimer = null;
      this.refreshInventory().catch(e => console.error(`[harness] inventory refresh: ${e}`));
    }, 5_000);
    this.invTimer.unref();
  }

  liveSids(): Sid[] { return [...this.sessions.values()].map(l => l.sid); }

  // Bring back the Claude sessions a restart interrupted: the same sid,
  // the SDK resuming its session, a note in the log, no prompt sent. A
  // fleet set keeps (or re-takes) its claim and is never reset.
  private resumeKept(): void {
    for (const k of this.kept.all()) {
      const key = sidKey(k.sid);
      const driver = this.agentIndex.get(k.agentId);
      // a session that crashes the harness on resume, or never comes up, is
      // not tried forever: the ship marks it lost as before a restart
      if (!driver || driver.type !== RESUMABLE || !k.claudeSession || this.sessions.has(key)
          || (k.attempts ?? 0) >= MAX_RESUMES) {
        this.kept.remove(key);
        continue;
      }
      const { preamble: _p, env: _e, ...opts } = k.opts;
      const note = RESUMED_NOTE + (k.inFlight ? INTERRUPTED_NOTE : '');
      this.kept.update(key, kk => { kk.inFlight = false; });
      const session = new DeferredSession(this.connected.then(async () => {
        let held: { set: string; who: string } | null = null;
        if (k.fleet && this.fleet && await this.fleet.reclaim(k.fleet.set, k.fleet.who)) held = k.fleet;
        else if (k.fleet) this.kept.update(key, kk => { delete kk.fleet; });
        return () => {
          // counted before the start, so a crash inside it still counts
          this.kept.update(key, kk => { kk.attempts = (kk.attempts ?? 0) + 1; });
          const s = driver.start(k.sid, k.agentId, k.cwd,
            JSON.stringify({ ...opts, resume: k.claudeSession, ...(held ? { env: { FLEET_WHO: held.who } } : {}) }));
          queueMicrotask(() => s.events.emit('output', { content: JSON.stringify({ note }) }));
          if (held) this.releaseOnEnd(s, held.set, held.who);
          return s;
        };
      }));
      this.sessions.set(key, { sid: k.sid, session, working: false });   // resumed with no prompt: idle
      this.attach(k.sid, key, session);
    }
  }

  // release a fleet claim when its session ends, but not on a graceful
  // stop: the session will be resumed holding it
  private releaseOnEnd(s: DriverSession, set: string, who: string): void {
    let released = false;
    s.events.on('status', ({ status }: { status: string }) => {
      if ((status === 'done' || status === 'failed' || status === 'killed') && !released && !this.stopping) {
        released = true;
        void this.fleet?.release(set, who);
      }
    });
  }

  private sendHello(): void {
    this.client.sendEvent({
      type: 'hello', version: 1,
      drivers: this.drivers.map(d => d.type),
      agents: this.descriptors,
      live: this.liveSids(),
      ...(this.version ? { harness: this.version } : {}),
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
          if (req.agentId === UPDATE_AGENT) {
            const session = new UpdateSession(req.opts, {
              busy: () => this.workingSessions(key),
              // stop sessions cleanly, then exit for systemd to restart us
              exit: () => { void this.stop().then(() => process.exit(0)); },
              ...this.update,
            });
            this.sessions.set(key, { sid: req.sid, session });
            this.attach(req.sid, key, session);
            return;
          }
          // a handoff moves a Claude transcript; it rides the session routing
          if (HANDOFF_AGENTS.has(req.agentId)) {
            const session = handoffSession(req.agentId, req.opts, this.accounts);
            this.sessions.set(key, { sid: req.sid, session });
            this.attach(req.sid, key, session);
            return;
          }
          const driver = this.agentIndex.get(req.agentId);
          if (!driver) return this.error(id, `unknown agent ${req.agentId}`);
          // an older desk keeps a shell's whole log: no shell for it
          if (driver.type === SHELL_AGENT && (req.protocol ?? 0) < SHELL_PROTOCOL) {
            const session = refusedShell(`shell refused: the desk here is older than protocol ${SHELL_PROTOCOL}; update it`);
            this.sessions.set(key, { sid: req.sid, session });
            this.attach(req.sid, key, session);
            return;
          }
          let opts: Record<string, unknown> = {};
          try {
            const o = JSON.parse(req.opts);
            if (o && typeof o === 'object' && !Array.isArray(o)) opts = o;
          } catch { /* opaque */ }
          const set = this.fleet && typeof opts.project === 'string' ? this.fleet.setFor(opts.project) : null;
          let session: DriverSession;
          if (driver.type === RESUMABLE) this.kept.put({ sid: req.sid, agentId: req.agentId, cwd: req.cwd, opts, inFlight: false });
          if (set && this.fleet) {
            const fleet = this.fleet;
            const who = fleet.who(req.sid.key);
            session = new DeferredSession(fleet.prepare(set, who).then(({ note, ok }) => () => {
              const env = ok ? { FLEET_WHO: who } : {};
              if (ok) this.kept.update(key, k => { k.fleet = { set, who }; });
              let released = false;
              const release = () => { if (ok && !released && !this.stopping) { released = true; void fleet.release(set, who); } };
              let s: DriverSession;
              try {
                s = driver.start(req.sid, req.agentId, req.cwd,
                  JSON.stringify({ ...opts, preamble: note, env }));
              } catch (e) { release(); throw e; }
              queueMicrotask(() => s.events.emit('output', { content: JSON.stringify({ text: note }) }));
              s.events.on('status', ({ status }: { status: string }) => {
                if (status === 'done' || status === 'failed' || status === 'killed') release();
              });
              return s;
            }));
          } else {
            session = driver.start(req.sid, req.agentId, req.cwd, req.opts);
          }
          // register before attach so a synchronously-emitting driver can't leave a ghost entry
          this.sessions.set(key, { sid: req.sid, session, working: false });
          this.attach(req.sid, key, session);
          return;
        }
        case 'send': {
          const live = this.sessions.get(key);
          if (!live) return this.error(id, `unknown session ${key}`);
          const model = req.images.length ? null : modelCommand(req.text);
          // "/override-cap": this session may go past its cost caps
          if (!req.images.length && req.text.trim() === '/override-cap') {
            if (live.session.overrideCap) {
              this.kept.update(key, k => { k.opts.overrideCap = true; });   // a resume keeps it
              return live.session.overrideCap();
            }
            return this.client.sendEvent({ type: 'output', sid: req.sid, content: JSON.stringify({ text: 'this agent has no cost cap' }) });
          }
          if (model && 'note' in model) return this.client.sendEvent({ type: 'output', sid: req.sid, content: model.note });
          if (model) {
            if (live.session.setModel) return live.session.setModel(model.model);
            return this.client.sendEvent({ type: 'output', sid: req.sid, content: NO_MODELS });
          }
          this.kept.update(key, k => { k.inFlight = true; });
          live.session.send(req.text, req.images);
          if (!live.reports) this.setWorking(key, true);
          return;
        }
        case 'permission': {
          const live = this.sessions.get(key);
          if (!live) return this.error(id, `unknown session ${key}`);
          return live.session.answerPermission(req.reqId, req.verdict);
        }
        case 'kill': {
          const live = this.sessions.get(key);
          if (!live) return this.error(id, `unknown session ${key}`);
          this.kept.remove(key);   // ended on purpose: never resumed
          return live.session.kill();
        }
        case 'mode': {
          const live = this.sessions.get(key);
          if (!live) return this.error(id, `unknown session ${key}`);
          if (live.session.setMode) return live.session.setMode(req.mode);
          return this.client.sendEvent({ type: 'output', sid: req.sid, content: NO_MODES });
        }
      }
    } catch (err) {
      // a throwing driver must not take down the daemon
      this.error(id, String(err));
    }
  }

  /** Sessions with a turn in flight (or of unknown state), besides [except]. */
  workingSessions(except?: string): number {
    return [...this.sessions].filter(([k, l]) => k !== except && l.working !== false).length;
  }

  // a turn starts or ends: told to the ship as a logged {"turn": ...} output
  private setWorking(key: string, working: boolean): void {
    const live = this.sessions.get(key);
    if (!live || live.working === undefined || live.working === working) return;
    live.working = working;
    this.client.sendEvent({ type: 'output', sid: live.sid, content: JSON.stringify({ turn: working ? 'working' : 'idle' }) });
  }

  private attach(sid: Sid, key: string, session: DriverSession): void {
    session.events.on('turn', ({ working }: { working: boolean }) => {
      const live = this.sessions.get(key);
      if (live) live.reports = true;
      this.setWorking(key, working);
    });
    session.events.on('output', ({ content }: { content: string }) => {
      this.client.sendEvent({ type: 'output', sid, content });
      if (this.kept.get(key)) this.keepFrom(key, content);
    });
    session.events.on('permission-request',
      ({ reqId, tool, input }: { reqId: string; tool: string; input: string }) =>
        this.client.sendEvent({ type: 'permission-request', sid, reqId, tool, input }));
    session.events.on('usage', ({ account, info }: { account: string; info: RateLimitInfo }) =>
      this.reporter.recordUsage(account, info));
    session.events.on('status',
      ({ status, detail }: { status: 'running' | 'done' | 'failed' | 'killed'; detail: string }) => {
        const terminal = status === 'done' || status === 'failed' || status === 'killed';
        // a graceful stop ends kept sessions quietly: they come back on start
        if (terminal && this.stopping && this.kept.get(key)) {
          this.sessions.delete(key);
          session.events.removeAllListeners();
          return;
        }
        const turnEnd = status === 'running' && detail.startsWith('turn ');
        if (terminal) this.setWorking(key, false);
        this.client.sendEvent({ type: 'status', sid, status, detail });
        if (turnEnd && !this.sessions.get(key)?.reports) this.setWorking(key, false);
        if (turnEnd) this.kept.update(key, k => { k.inFlight = false; });
        if (terminal) {
          this.kept.remove(key);
          this.sessions.delete(key);
          void this.reporter.sendProjects();
          session.events.removeAllListeners();   // terminal: drop listeners so a misbehaving session can't emit further
        }
      });
  }

  // what a kept session's output changes: its SDK session id, mode, model
  private keepFrom(key: string, content: string): void {
    let o: any;
    try { o = JSON.parse(content); } catch { return; }
    if (!o || typeof o !== 'object') return;
    if (typeof o.claudeSession === 'string') this.kept.update(key, k => { k.claudeSession = o.claudeSession; });
    // only a turn's output proves it came up: the init report above comes
    // on every resume, even one that then crashes the harness
    else if ((typeof o.text === 'string' || o.tool) && this.kept.get(key)?.attempts) this.kept.update(key, k => { delete k.attempts; });
    else if (typeof o.mode === 'string') this.kept.update(key, k => { k.opts.permissionMode = o.mode; });
    else if (typeof o.model === 'string') this.kept.update(key, k => { k.opts.model = o.model; });
  }

  // A graceful stop (SIGTERM, a harness update): kept Claude sessions are
  // ended without a terminal status and stay in the state file; others
  // are killed as before.
  async stop(): Promise<void> {
    this.stopping = true;
    this.reporter.stop();
    for (const { session } of this.sessions.values()) session.kill();
    await this.client.stop();
  }
}
