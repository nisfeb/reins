// Core daemon: routes ship requests to driver sessions and driver events
// back to the ship. Driver-agnostic; protocol knowledge lives in envelope.ts.
import { SHELL_AGENT, SHELL_PROTOCOL, refusedShell } from './drivers/shell.js';
import { LickClient } from './lick-client.js';
import { Reviews, reviewCommand, type ReviewerKind } from './review.js';
import { Goals, goalCommand, type GoalState } from './goal.js';
import { Control, type Block, type ControlApi, type SessionRow } from './control.js';
import { randomUUID } from 'node:crypto';
import { ANTIGRAVITY_AGENT } from './drivers/antigravity.js';
import { sidKey, NO_MODES, NO_MODELS, NO_CAP, NO_REWIND, modelCommand, rewindCommand, stopTaskCommand, type Driver, type DriverSession } from './driver.js';
import { Reporter, type RateLimitInfo } from './reporter.js';
import { sessionGitState, gitHeadSha, type Run } from './reports.js';
import { listWorktrees, reapWorktrees } from './worktrees.js';
import { TaskTrees, taskTag, type Placed, type TaskTreeDeps } from './task-worktrees.js';
import { addFleetSet, loadConfig, type Config } from './config.js';
import { basename, join, sep } from 'node:path';
import { existsSync, mkdirSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { AutoAllow, waitLabel } from './auto-allow.js';
import { Fleet, holderTag } from './fleet.js';
import { DeferredSession } from './deferred.js';
import type { AgentDescriptor, Image, ShipRequest, Sid } from './envelope.js';
import { checkoutSha, harnessVersion, stampCheckout, HARNESS_DIR, type HarnessVersion } from './version.js';
import { git as hardGit } from './git.js';
import { autoRestart, blocking, npmIdle, sansElapsed, UpdateSession, UPDATE_AGENT, type UpdateSessionDeps } from './update.js';
import { KeptSessions, type Kept } from './persist.js';
import { HANDOFF_AGENTS, handoffSession } from './handoff.js';
import { MOVE_AGENTS, MOVE_IMPORT, MoveExportSession, MoveImportSession, type MoveExportDeps } from './move.js';
import { MoveRefused, prepare } from './move-work.js';
import { askSummary, carriedPreamble, ROLLED_NOTE, ROLLOVER_MS } from './rollover.js';
import { RECLAIM_AGENT, RECLAIM_DESCRIPTOR, ReclaimSession, type ReclaimDeps } from './reclaim.js';
import { DRAIN_AGENT, DRAIN_DESCRIPTOR, DrainSession, type DrainDeps } from './drain-scan.js';
import { hostFor, type ProjectHost } from './hosts.js';
import { HARNESS_CONFIG_AGENT, HARNESS_CONFIG_DESCRIPTOR, HarnessConfigSession, type Section } from './harness-config.js';
import { cleanToken, loginAndVerify } from './login.js';
import { tokenFor, tokenPath } from './tokens.js';
import { sdkAsk } from './labels.js';
import { JUDGE_MODEL } from './goal.js';
import { query } from '@anthropic-ai/claude-agent-sdk';
import { DEFAULT_PATH } from './config.js';
import type { ConfigSections } from './config.js';
import type { CapTracker } from './caps.js';
import { BACKUPS_AGENT, type BackupsDriver } from './backups.js';
import { CHANGES_AGENT } from './changes.js';
import type { ShellDriver } from './drivers/shell.js';
import type { Account } from './config.js';
import { MailWatch, watchPath } from './watch.js';
import { NOTE_MAX, type AuditEntry } from './mail/tools.js';
import { connectionsPath, isConnId, isMailSecret, loadConnections, parseSecret, putConnection, removeConnection, stripGrants, type ConnSecret } from './connections.js';
import { backendOf, checkConnection, CONN_CHECK_MS } from './mail/index.js';

// drivers whose sessions are not agents: one-shot tools with no turns, no
// git snapshot, and an end that changes no project
const PSEUDO_DRIVERS = new Set([CHANGES_AGENT, BACKUPS_AGENT, 'new-project']);

// the scratch directory a general session runs in, inside a project root
export const GENERAL_DIR = '.reins-general';
// Claude Code's resume (the SDK's resume option), which rollovers, task
// worktrees and moves build on
const RESUMABLE = 'claude-code';
// the agents whose sessions are kept across a harness restart and resumed:
// Claude Code, and the ACP agents by their ACP session (drivers/acp.ts)
const KEPT_AGENTS = new Set([RESUMABLE, ANTIGRAVITY_AGENT, 'hermes']);
// the conversation a kept session resumes
const conversation = (k: Kept | undefined) => k?.claudeSession ?? k?.acpSession;
// desk/lib/reins.hoon +quiet-event matches this exact string so idle resumes
// do not bump active; keep both in sync if the wording changes.
const RESUMED_NOTE = 'resumed after harness restart';
const INTERRUPTED_NOTE = '; the last turn was interrupted; send a message to continue';
const HELD_NOTE = 'held: the harness is about to restart onto an update. This message goes to the session right after.';
// resumes that may begin without the session reporting in before it is dropped
const MAX_RESUMES = 3;

// An agent session's turn state, told to the ship as a {"turn": mark}
// output on each change. A driver that reports its turns ('turn' events,
// declared by reportsTurns) is taken at its word; for the others a send
// opens a turn and a "turn …" status closes one, idle when none is open.
// A turn silent for quietMs is marked unknown (still busy) until it moves
// again; the session's end marks it idle. Pseudo-agents (an update, a
// handoff, the changes look) have no turns and never count as busy.
type Mark = 'working' | 'idle' | 'unknown';
// since: when the turn in flight began, for an update's say of who holds it
interface Turns { reports: boolean; open: number; busy: boolean; mark: Mark; quiet: NodeJS.Timeout | null; since?: number }
// cwd and gitStart (the cwd HEAD sha at session start) let the harness report
// the cwd's git state at turn end (F2). gitStart is resolved lazily on the
// first turn end and cached; absent for a non-git cwd.
// worktreesAtStart: the cwd repo's worktrees when the session began; ending
// it on purpose (ending) removes the ones made since that lose nothing.
interface Live {
  sid: Sid; session: DriverSession; turns?: Turns; cwd?: string; gitStart?: string;
  worktreesAtStart?: Set<string>; ending?: boolean; up?: boolean;
  sent?: boolean;   // a message has been sent to it
  raised?: boolean;   // the harness raised its hand (raise)
  general?: boolean;   // not tied to a project: no git/fleet/worktrees
  agent?: string;   // its driver's type
  fleet?: { set: string; who: string };   // the ship set its project has, and the name it claims it by
  moving?: boolean; // a move to another machine has it: it takes no turn
}
const MOVING_NOTE = JSON.stringify({ text: 'this session is being moved to another machine; the message was not sent' });
const TURN_QUIET_MS = 10 * 60_000;

export class Harness {
  private client: LickClient;
  private sessions = new Map<string, Live>();
  // peer reviews the harness runs between an agent session and the other family's agent
  readonly reviews: Reviews;
  // goal mode: sessions that keep working until a judge says they are done
  readonly goals: Goals;
  // the reins CLI: its socket, what each session said lately, and who waits
  private ctl: Control | null = null;
  private ctlPath: string | null;
  private cliStartMs: number;
  private feeds = new Map<string, Feed>();
  private waits = new Map<string, Array<{ until: 'idle' | 'ended'; done: () => void }>>();
  private cliStarts = new Map<string, (sid: Sid) => void>();
  private agentIndex = new Map<string, Driver>();   // agentId → driver
  private descriptors: AgentDescriptor[] = [];
  readonly reporter: Reporter;
  private fleet: Fleet | null;

  private cfgPath?: string;
  private tag: string;
  private version: HarnessVersion | null = null;
  // the checkout's HEAD as last read: the running sha until an update
  // merges, then ahead of it until the restart (a restart pending)
  private checkout = '';
  private headOf: () => Promise<string>;
  private update: Partial<UpdateSessionDeps>;
  private kept: KeptSessions;
  private accounts: Account[];
  private judge: ((system: string, prompt: string) => Promise<string>) | null;
  // set by a graceful stop: kept sessions end quietly, to be resumed
  private stopping = false;
  private connected: Promise<void>;
  // the Claude cost caps the app's harness settings change in place
  private caps: CapTracker | null;
  // unanswered permission requests allowed after a wait (auto-allow.ts)
  private autoAllowSeconds: number | null = null;
  private autoAllow: AutoAllow;

  // the account-login verifier; injectable so tests need not run the real
  // bundled claude binary (slow, non-deterministic). Defaults to loginAndVerify.
  private loginFn: typeof loginAndVerify;
  // a connection's backend, for checks and removal (tests fake it)
  private connBackend: typeof backendOf;
  // the inboxes watched for new mail (watch.ts), made at start
  watch: MailWatch | null = null;
  private watchMs: number | undefined;
  // ending a session removes the worktrees it left (index.ts turns it on;
  // tests give a fake git and process list)
  private worktrees: { run?: Run; cwds?: () => string[] | null } | null;
  // restarting onto a checkout that moved ahead (index.ts turns it on;
  // tests give an exit that records instead)
  private restarts: { exit?: () => void } | null;
  private restarting = false;
  // free up space, the reclaim pseudo-agent (index.ts turns it on; tests
  // give a fake process list and temp dir); one clean at a time
  private reclaim: Partial<ReclaimDeps> | null;
  private reclaimLock = { cleaning: false };
  // what retiring this machine would lose, the drain-scan pseudo-agent
  // (index.ts turns it on; tests give a fake git)
  private drain: Partial<DrainDeps> | null;
  // a worktree per task session (index.ts turns it on; tests give a state
  // file, a fake git and process list)
  private taskTrees: TaskTrees | null;
  private roots: { roots: string[]; hostRoots: string[] };
  // an update session has decided on a restart and is about to exit
  private updateRestart = false;
  private heldFor = '';   // why the last check held the restart, said once
  // runs git for a session's state reports (tests give a slow or fake one)
  private gitRun?: Run;
  // a session move (move.ts): the remote hosts allowed, the project hosts,
  // and what tests set (a small block, a short wait, another checkout)
  private moveRemotes: string[] | null;
  private hosts: ProjectHost[];
  private moveOpts: Partial<MoveExportDeps>;
  private moveLock: Promise<unknown> = Promise.resolve();   // one project made ready at a time
  constructor(sockPath: string, private drivers: Driver[],
              opts: { reconnectMs?: number; cfg?: Config; cfgPath?: string; pier?: string;
                      update?: Partial<UpdateSessionDeps>; stateFile?: string; legacyStateFile?: string;
                      turnQuietMs?: number; rolloverMs?: number; autoAllowUnitMs?: number; caps?: CapTracker | null; projectsSoonMs?: number;
                       loginFn?: typeof loginAndVerify; connBackend?: typeof backendOf; watchMs?: number; gitRun?: Run;
                       // goal mode's judge for a session that cannot ask a model itself
                       judge?: ((system: string, prompt: string) => Promise<string>) | null;
                      headOf?: () => Promise<string>;
                      worktrees?: { run?: Run; cwds?: () => string[] | null } | null;
                      restarts?: { exit?: () => void } | null;
                      reclaim?: Partial<ReclaimDeps> | null;
                      drain?: Partial<DrainDeps> | null;
                      taskTrees?: TaskTreeDeps | null;
                      move?: Partial<MoveExportDeps>;
                      // the reins CLI's socket (control.ts); none when unset
                      control?: string | null; cliStartMs?: number } = {}) {
    this.ctlPath = opts.control ?? null;
    this.cliStartMs = opts.cliStartMs ?? CLI_START_MS;
    this.moveRemotes = opts.cfg?.moveRemotes ?? null;
    this.moveOpts = opts.move ?? {};
    this.reclaim = opts.reclaim ?? null;
    this.drain = opts.drain ?? null;
    this.hosts = opts.cfg?.projectHosts ?? [];
    this.taskTrees = opts.taskTrees
      ? new TaskTrees({ hosts: opts.cfg?.projectHosts, say: l => console.log(`[harness] ${l}`), ...opts.taskTrees }) : null;
    this.roots = { roots: opts.cfg?.projectRoots ?? [], hostRoots: (opts.cfg?.projectHosts ?? []).map(h => h.root) };
    this.worktrees = opts.worktrees ?? null;
    this.restarts = opts.restarts ?? null;
    this.headOf = opts.headOf ?? (() => checkoutSha());
    this.gitRun = opts.gitRun;
    this.loginFn = opts.loginFn ?? loginAndVerify;
    this.connBackend = opts.connBackend ?? backendOf;
    this.watchMs = opts.watchMs;
    this.caps = opts.caps ?? null;
    this.autoAllowSeconds = opts.cfg?.autoAllowSeconds ?? null;
    this.autoAllow = new AutoAllow(() => this.autoAllowSeconds, (key, answer, tool, waited) => {
      const live = this.sessions.get(key);
      if (!live) return;
      this.client.sendEvent({ type: 'output', sid: live.sid,
        content: JSON.stringify({ note: `auto-allowed ${tool}: no answer in ${waitLabel(waited)}` }) });
      live.session.answerPermission(answer, 'allow');
    }, opts.autoAllowUnitMs);
    this.reviews = new Reviews({
      startReviewer: (key, kind, cwd) => this.startReviewer(key, kind, cwd),
      emit: (key, content) => {
        const live = this.sessions.get(key);
        if (live) this.client.sendEvent({ type: 'output', sid: live.sid, content });
      },
      sendAuthor: (key, text) => this.sendTurn(key, text),
      run: opts.gitRun,
      say: l => console.log(`[harness] ${l}`),
    });
    this.goals = new Goals({
      ask: (key, system, prompt) => {
        const s = this.sessions.get(key)?.session;
        if (s?.ask && (!(s instanceof DeferredSession) || s.canAsk())) return s.ask(system, prompt);
        // an agy session has no Claude login of its own: the harness's first
        // Claude account judges for it
        return s && this.judge ? this.judge(system, prompt) : null;
      },
      send: (key, text) => this.sendTurn(key, text),
      note: (key, text) => {
        const live = this.sessions.get(key);
        if (live) this.client.sendEvent({ type: 'output', sid: live.sid, content: JSON.stringify({ note: text }) });
        this.feed(key, JSON.stringify({ note: text }));
        this.checkWaits(key);
      },
      keep: (key, g) => this.kept.update(key, k => { if (g) k.opts.goal = g; else delete k.opts.goal; }),
      raise: (key, why) => this.raise(key, why),
    });
    this.quietMs = opts.turnQuietMs ?? TURN_QUIET_MS;
    this.rolloverMs = opts.rolloverMs ?? ROLLOVER_MS;
    this.cfgPath = opts.cfgPath;
    this.update = opts.update ?? {};
    this.tag = holderTag(opts.pier ?? opts.cfg?.pier, sockPath);
    this.client = new LickClient(sockPath, opts);
    this.fleet = opts.cfg?.fleet ? new Fleet(opts.cfg.fleet.bin, opts.cfg.fleet.sets, undefined, this.tag) : null;
    this.reporter = new Reporter(
      (kind, body) => this.client.sendEvent({ type: 'report', kind: kind as any, body }),
      opts.cfg ?? loadConfig('/nonexistent'), () => this.sessions.size,
      { pier: opts.pier, projectsSoonMs: opts.projectsSoonMs,
        onTick: () => { this.sweepTaskTrees(); return this.checkHead(); } });
    this.kept = new KeptSessions(opts.stateFile, opts.legacyStateFile);
    this.accounts = opts.cfg?.accounts ?? loadConfig('/nonexistent').accounts;
    this.judge = opts.judge !== undefined ? opts.judge : accountJudge(() => this.accounts[0]);
    this.client.on('connect', () => this.sendHello());
    // after the hello: resumed sessions start once the ship can hear them
    this.connected = new Promise(res => this.client.once('connect', () => res()));
    this.client.on('request', (id: string, req: ShipRequest) => this.dispatch(id, req));
    // a request that did not parse is answered, so the ship is not left waiting
    this.client.on('protocol-error', (msg: string, id?: string, sid?: Sid) => {
      console.error(`[harness] protocol error: ${msg}${id ? ` (request ${id})` : ''}`);
      if (id) this.error(id, `refused: ${msg}`, sid);
    });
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
    if (this.cfgPath) this.descriptors.push(HARNESS_CONFIG_DESCRIPTOR);
    if (this.reclaim) this.descriptors.push(RECLAIM_DESCRIPTOR);
    if (this.drain) this.descriptors.push(DRAIN_DESCRIPTOR);
    this.version = await harnessVersion();
    this.checkout = (await this.headOf()) || this.version.sha;
    this.descriptors = this.stamped(this.descriptors);
    this.reporter.start();
    const keep = new Set(this.kept.all().flatMap(k => (k.fleet ? [k.fleet.who] : [])));
    if (this.fleet) for (const s of await this.fleet.releaseStale(keep)) console.log(`[harness] released stale claim on ${s}`);
    this.resumeKept();   // registered now, so the first hello lists them as live
    this.sweepTaskTrees();   // after it: a resumed session's worktree is in use
    await this.client.start();
    this.startWatch();
    if (this.ctlPath) {
      // its sessions find the CLI, and this harness, on their PATH
      process.env.REINS_CTL = this.ctlPath;
      const bin = join(HARNESS_DIR, 'bin');
      if (!(process.env.PATH ?? '').split(':').includes(bin)) process.env.PATH = `${bin}:${process.env.PATH ?? ''}`;
      const ctl = new Control(this.controlApi(), this.ctlPath);
      try { await ctl.listen(); this.ctl = ctl; }
      catch (e) { console.error(`[harness] the reins CLI socket ${this.ctlPath}: ${e}`); }
    }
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

  // a plain project (no desk, no fleet set) just needs a projects rescan so
  // dispatch shows it; scanProjects lists any git repo under the roots
  async rescanProjects(): Promise<void> { await this.reporter.sendProjects(); }

  fleetSets(): Record<string, string> { return this.fleet?.sets ?? {}; }

  // Discover the agents again and tell the ship: an agent's meta (Claude's
  // caps and today's spend) has moved. Coalesced to one every few seconds.
  private invTimer: NodeJS.Timeout | null = null;
  async refreshInventory(): Promise<void> {
    const agents: AgentDescriptor[] = [];
    for (const d of this.drivers) {
      for (const a of await d.discover()) {
        agents.push(a);
        // kept once known: a driver that stops listing an agent (backups or
        // the shell turned off) still answers a start with its own refusal
        this.agentIndex.set(a.id, d);
      }
    }
    if (this.cfgPath) agents.push(HARNESS_CONFIG_DESCRIPTOR);
    if (this.reclaim) agents.push(RECLAIM_DESCRIPTOR);
    if (this.drain) agents.push(DRAIN_DESCRIPTOR);
    this.descriptors = this.stamped(agents);
    this.client.sendEvent({ type: 'inventory', agents: this.descriptors });
  }
  private stamped(agents: AgentDescriptor[]): AgentDescriptor[] {
    return this.version ? stampCheckout(agents, this.version.sha, this.checkout) : agents;
  }

  // Read the checkout's HEAD again (with each machine report): when an
  // update moved it, the inventory says so, and the app shows the machine
  // as waiting for a restart. Cheap: one rev-parse, a send only on a move.
  // A head that stayed put a whole tick ahead of the running code is
  // restarted onto, when restarts are on.
  async checkHead(): Promise<void> {
    if (!this.version) return;
    const head = await this.headOf().catch(() => '');
    if (!head) return;
    if (head === this.checkout) return this.restartOnto(head);
    this.checkout = head;
    await this.refreshInventory().catch(e => console.error(`[harness] inventory refresh: ${e}`));
  }

  // Nothing restarts an older harness once its checkout moves on by any
  // way but its own update session: a merge by hand, or an update merged
  // by code that predates restarting onto it. Left alone, it runs the old
  // code until someone notices (foundation ran Oct 16's for weeks). An
  // update session in flight handles its own restart.
  private async restartOnto(head: string): Promise<void> {
    const running = this.version?.sha;
    if (!this.restarts || this.restarting || this.stopping || !running || head === running) return;
    if ([...this.sessions.values()].some(l => l.session instanceof UpdateSession)) return;
    this.restarting = true;
    let restart = false;
    try {
      const run = this.update.run;
      const harnessDir = this.update.harnessDir ?? HARNESS_DIR;
      const checkout = this.update.checkout
        ?? (await hardGit(harnessDir, ['rev-parse', '--show-toplevel'], {}, run)).trim();
      const res = await autoRestart({ checkout, harnessDir, running, busy: () => this.restartHolders(),
        blockers: () => this.restartBlockers(), run,
        say: l => console.log(`[harness] ${l}`) });
      restart = res.restart;
      if (!restart) {
        if (sansElapsed(res.detail) !== this.heldFor) console.log(`[harness] restart held: ${res.detail}`);
        this.heldFor = sansElapsed(res.detail);
        return;
      }
      console.log(`[harness] ${res.detail}`);
      (this.restarts.exit ?? (() => { void this.stop().then(npmIdle).then(() => process.exit(0)); }))();
    } catch (e) {
      console.error(`[harness] restart check: ${e}`);
    } finally {
      if (!restart) this.restarting = false;
    }
  }

  inventoryChanged(): void {
    if (this.invTimer) return;
    this.invTimer = setTimeout(() => {
      this.invTimer = null;
      this.refreshInventory().catch(e => console.error(`[harness] inventory refresh: ${e}`));
    }, 5_000);
    this.invTimer.unref();
  }

  // The app's harness settings, in force where they can be without a
  // restart: the caps in place, backups on or off, the shell off (or on
  // again while its driver is registered) and its controllers. A shell
  // never registered (off at boot) waits for a restart.
  private applyConfig(after: ConfigSections, touched: Section[]): { applied: Section[]; restart: Section[] } {
    const applied: Section[] = [], restart: Section[] = [];
    const backups = this.drivers.find(d => d.type === 'backups') as BackupsDriver | undefined;
    const shell = this.drivers.find(d => d.type === SHELL_AGENT) as ShellDriver | undefined;
    for (const k of touched) {
      if (k === 'claudeCaps') {
        if (this.caps) { this.caps.setCaps(after.claudeCaps ?? {}); applied.push(k); } else restart.push(k);
      } else if (k === 'backups') {
        if (backups) { backups.setConfig(after.backups); applied.push(k); } else restart.push(k);
      } else if (k === 'shell') {
        if (shell) { shell.setEnabled(after.shell); applied.push(k); } else if (after.shell) restart.push(k);
        else applied.push(k);
      } else if (k === 'shellControllers') {
        if (shell) { shell.setControllers(after.shellControllers); applied.push(k); } else restart.push(k);
      } else if (k === 'autoAllowSeconds') {
        // takes the requests asked from now; turned off, none still open is allowed
        this.autoAllowSeconds = after.autoAllowSeconds;
        if (!after.autoAllowSeconds) this.autoAllow.clear();
        applied.push(k);
      }
    }
    void this.refreshInventory().catch(e => console.error(`[harness] inventory refresh: ${e}`));
    return { applied, restart };
  }

  liveSids(): Sid[] { return [...this.sessions.values()].map(l => l.sid); }

  // Bring back the Claude sessions a restart interrupted: the same sid,
  // the SDK resuming its session, a note in the log, no prompt sent. A
  // fleet set keeps (or re-takes) its claim and is never reset.
  private resumeKept(): void {
    // whatever a kept session was doing, this harness has no turn of it
    // in flight: say so first, also for one not tried again
    const all = this.kept.all();
    void this.connected.then(() => {
      for (const k of all) this.client.sendEvent({ type: 'output', sid: k.sid, content: JSON.stringify({ turn: 'idle' }) });
    });
    for (const k of all) {
      const key = sidKey(k.sid);
      const driver = this.agentIndex.get(k.agentId);
      // a session that crashes the harness on resume, or never comes up, is
      // not tried forever: the ship marks it lost as before a restart
      // one with no conversation yet has nothing to resume, unless it still
      // holds a rollover's summary: that one starts afresh with it
      const carried = typeof k.opts.carried === 'string' && k.opts.carried ? k.opts.carried : null;
      if (!driver || !KEPT_AGENTS.has(driver.type) || (!conversation(k) && !carried) || this.sessions.has(key)
          || (k.attempts ?? 0) >= MAX_RESUMES) {
        this.kept.remove(key);
        continue;
      }
      const { preamble: _p, env: _e, carried: _c, goal: keptGoal, note: _n, ...opts } = k.opts;
      const note = RESUMED_NOTE + (k.inFlight ? INTERRUPTED_NOTE : '');
      this.kept.update(key, kk => { kk.inFlight = false; });
      const session = new DeferredSession(this.connected.then(async () => {
        let held: { set: string; who: string } | null = null;
        if (k.fleet && this.fleet && await this.fleet.reclaim(k.fleet.set, k.fleet.who)) held = k.fleet;
        else if (k.fleet) this.kept.update(key, kk => { delete kk.fleet; });
        // not held, it may still claim its project's set later
        const set = this.fleet && opts.general !== true && typeof opts.project === 'string' ? this.fleet.setFor(opts.project) : null;
        const mine = held ?? (set ? { set, who: this.fleet!.who(k.sid.key) } : null);
        const live = this.sessions.get(key);
        if (mine && live) live.fleet = mine;
        const abandon = () => { if (held && !this.stopping) void this.fleet?.release(held.set, held.who); };
        return Object.assign(() => {
          // counted before the start, so a crash inside it still counts
          this.kept.update(key, kk => { kk.attempts = (kk.attempts ?? 0) + 1; });
          let s: DriverSession;
          try {
            s = driver.start(k.sid, k.agentId, k.cwd,
              JSON.stringify({ ...opts, ...(conversation(k) ? { resume: conversation(k) } : {}),
                ...(carried ? { preamble: carried } : {}), ...(mine ? { env: { FLEET_WHO: mine.who } } : {}) }));
          } catch (e) { abandon(); throw e; }
          queueMicrotask(() => s.events.emit('output', { content: JSON.stringify({ note }) }));
          if (mine) this.releaseOnEnd(s, mine.set, mine.who);
          return s;
        }, { abandon });
      }), driver.reportsTurns === true);
      // resumed with no prompt: idle
      const general = k.opts.general === true;
      this.sessions.set(key, { sid: k.sid, session, turns: this.newTurns(session), cwd: k.cwd || undefined, general, agent: driver.type });
      if (typeof opts.title === 'string' && opts.title) {
        this.feeds.set(key, { sid: k.sid, agent: driver.type, cwd: k.cwd, blocks: [], title: opts.title, asked: 0 });
      }
      if (!general) this.recordGitStart(key);
      this.attach(k.sid, key, session);
      void this.connected.then(() => {
        if (keptGoal && typeof keptGoal === 'object') this.goals.restore(key, keptGoal as GoalState);
        this.sendHeld(key);
      });
    }
  }

  // release a fleet claim when its session ends, but not on a graceful
  // stop: the session will be resumed holding it
  private releaseOnEnd(s: DriverSession, set: string, who: string): void {
    let released = false;
    s.events.on('status', ({ status }: { status: string }) => {
      if ((status === 'done' || status === 'failed' || status === 'killed') && !released && !this.stopping) {
        released = true;
        void this.giveBack(set, who);
      }
    });
  }

  // claims under way, by holder: a second ask joins the first, and a
  // release waits for it, so no reset runs on a set already given back
  private claiming = new Map<string, Promise<{ note: string; ok: boolean }>>();

  private async giveBack(set: string, who: string): Promise<void> {
    await this.claiming.get(who)?.catch(() => {});
    await this.fleet?.release(set, who);
  }

  // `reins ships`: claim and reset the session's set, or say who has it.
  // One it already holds is left as it is: a reset would undo its work
  private async claimShips(key: string, live: Live): Promise<string> {
    const fleet = this.fleet;
    if (!live.fleet || !fleet) throw new Error("this session's project has no test ships on this machine");
    const { set, who } = live.fleet;
    let p = this.claiming.get(who);
    if (!p) {
      if (fleet.holds(set, who)) return fleet.ready(set);
      p = fleet.prepare(set, who).finally(() => this.claiming.delete(who));
      this.claiming.set(who, p);
    }
    const r = await p;
    if (!r.ok) throw new Error(r.note);
    if (this.sessions.get(key) !== live) throw new Error('the session ended meanwhile; its ships were given back');
    this.kept.update(key, k => { k.fleet = { set, who }; });
    return r.note;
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

  // [sid]: the session the error concerns, so the desk can tell which one
  // a refused start or an unknown session is
  private error(reqId: string, msg: string, sid?: Sid): void {
    this.client.sendEvent({ type: 'error', reqId, msg, ...(sid ? { sid } : {}) });
  }

  private dispatch(id: string, req: ShipRequest): void {
    // login carries no sid: verify the account's setup-token and store it,
    // off the sid-keyed path. Never logs the token (loginAndVerify redacts).
    if (req.action === 'login') { void this.handleLogin(req.account, req.token); return; }
    if (req.action === 'connection-watch') {
      if (isConnId(req.id)) this.watch?.set(req.id, req.on);
      return;
    }
    if (req.action === 'connection-put' || req.action === 'connection-check' || req.action === 'connection-remove') {
      void this.handleConnection(req); return;
    }
    const key = sidKey(req.sid);
    try {
      switch (req.action) {
        case 'start': {
          // a reins CLI start: its caller hears once this one is placed
          // (or refused: it then finds no session)
          const nonce = cliNonce(req.opts);
          if (nonce) setImmediate(() => this.cliStarts.get(nonce)?.(req.sid));
          if (this.sessions.has(key)) return this.error(id, `duplicate session ${key}`, req.sid);
          // the app's harness settings: before the agents, fleet and kept
          // sessions, never resumed, and only for the owner the desk names
          if (req.agentId === HARNESS_CONFIG_AGENT) {
            const cfgPath = this.cfgPath;
            const session = cfgPath
              ? new HarnessConfigSession(req.opts, req.owner === true,
                  { cfgPath, apply: (after, touched) => this.applyConfig(after, touched) })
              : refusedShell('harness settings refused: this harness has no config file');
            this.sessions.set(key, { sid: req.sid, session });
            this.attach(req.sid, key, session);
            return;
          }
          // free up space: like an update, for any controller the desk lets
          // start a session here; it removes only what its own scan lists
          if (req.agentId === RECLAIM_AGENT) {
            if (!this.reclaim) return this.error(id, `unknown agent ${req.agentId}`, req.sid);
            const session = new ReclaimSession(req.opts, {
              ...this.roots, own: [HARNESS_DIR], lock: this.reclaimLock,
              // every live session but this one: where it works, and its
              // repo's worktrees when it began
              sessions: () => [
                ...[...this.sessions.values()].filter(l => l.cwd)
                  .map(l => ({ cwd: l.cwd!, before: l.worktreesAtStart, edited: l.session.checkpointDirs?.() })),
                // a task worktree being handed to a session that is not in it yet
                ...(this.taskTrees?.inHand() ?? []).map(cwd => ({ cwd })),
              ],
              // checkpoints (reclaim.ts): the accounts whose backups may be
              // old enough to go, and the Claude sessions that are ours.
              // Every live Claude session is a kept one until it ends
              accounts: this.accounts,
              claudeSessions: () => this.kept.all().flatMap(k => (k.claudeSession ? [k.claudeSession] : [])),
              ...this.reclaim,
            });
            this.sessions.set(key, { sid: req.sid, session });
            this.attach(req.sid, key, session);
            return;
          }
          // what retiring this machine would lose: read only, its opts unread
          if (req.agentId === DRAIN_AGENT) {
            if (!this.drain) return this.error(id, `unknown agent ${req.agentId}`, req.sid);
            const session = new DrainSession({ ...this.roots, sessions: () => this.drainSessions(), ...this.drain });
            this.sessions.set(key, { sid: req.sid, session });
            this.attach(req.sid, key, session);
            return;
          }
          if (req.agentId === UPDATE_AGENT) {
            // an update that has earned its restart, or the harness on its
            // way down, takes no second one: its npm ci would be cut short
            // by the exit and leave node_modules empty
            if (this.updateRestart || this.stopping || this.restarting) {
              this.error(id, 'refused: the harness is restarting onto an update; ask again in a moment', req.sid);
              return;
            }
            const session = new UpdateSession(req.opts, {
              busy: () => this.workingSessions(key),
              blockers: () => this.workingBlockers(key),
              // stop sessions cleanly, then exit for systemd to restart us
              exit: () => { void this.stop().then(npmIdle).then(() => process.exit(0)); },
              running: this.version?.sha || undefined,
              ...this.update,
              restarting: on => { this.updateRestart = on; },
              hold: on => this.holdTurns(key, on),
            });
            this.sessions.set(key, { sid: req.sid, session });
            this.attach(req.sid, key, session);
            return;
          }
          // a move takes a session to another machine with its work (move.ts)
          if (MOVE_AGENTS.has(req.agentId)) {
            const session = this.moveSession(req.agentId, req.opts, req.sid);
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
          if (!driver) return this.error(id, `unknown agent ${req.agentId}`, req.sid);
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
          // mail grants ride only a start the desk vouches is the owner's
          const reqOpts = stripGrants(opts, req.opts, req.owner === true);
          // a general (no-project) session runs in a scratch directory
          // (generalDir) with no fleet set, no task worktree and no git tracking
          const general = opts.general === true;
          const set = !general && this.fleet && typeof opts.project === 'string' ? this.fleet.setFor(opts.project) : null;
          // the set is only offered: the session claims it with `reins ships`
          // when its work needs ships, so one that does not never holds it
          const ships = set && this.fleet ? { set, who: this.fleet.who(req.sid.key) } : null;
          const shipsNote = ships && !(typeof opts.resume === 'string' && opts.resume) ? this.fleet!.offer(ships.set) : '';
          let session: DriverSession;
          // a fresh session that carries on from another (rollover.ts): that
          // one writes a summary and ends, and this one starts with it. Said
          // once: the key never reaches the kept opts, so a resume is plain
          const from = typeof opts.rolloverFrom === 'string' && driver.type === RESUMABLE ? opts.rolloverFrom : null;
          delete opts.rolloverFrom;
          // the summary is kept with the session until its first message has
          // carried it: the old session is gone by then, so a restart before
          // that message must not lose it (see resumeKept)
          const carried: Promise<string> = from
            ? this.rollover(from, req.sid).then(s => { this.kept.update(key, k => { k.opts.carried = s; }); this.settleCarried(key); return s; })
            : Promise.resolve('');
          // a task session's conversation restarted by its id alone (the
          // app's restart) is found only where it ran: its worktree
          const codingDriver = KEPT_AGENTS.has(driver.type);
          const back = !general && codingDriver && opts.task === undefined && typeof opts.resume === 'string' && opts.resume
            ? this.taskTrees?.resumed(opts.resume, key, driver.type === RESUMABLE ? 'claude' : 'acp') ?? null : null;
          const cwd = back?.cwd ?? (req.cwd || (general ? this.generalDir() : ''));
          const resumeField = typeof opts.resume === 'string' && opts.resume
            ? { [driver.type === RESUMABLE ? 'claudeSession' : 'acpSession']: opts.resume } : {};
          // a task's session works in a worktree of its own (task-worktrees.ts),
          // found or made once any rollover is through; the session's cwd,
          // kept record and git snapshot follow where it really starts.
          // When opts.worktree === true (parallel workstream tasks), isolated
          // worktrees are mandatory for all coding drivers and fail closed if
          // the task id is missing/invalid or worktree creation fails.
          const requireWorktree = !general && codingDriver && opts.worktree === true;
          const trees = requireWorktree
            ? this.taskTrees
            : !general && driver.type === RESUMABLE && this.taskTrees?.wanted(opts.task) ? this.taskTrees : null;
          const placed: Promise<Placed> | null = requireWorktree && taskTag(opts.task) === null
            ? carried.then(() => Promise.reject(new Error('reins: failed to create isolated worktree for parallel task: invalid or missing task id')))
            : requireWorktree && !trees
              ? carried.then(() => Promise.reject(new Error('reins: failed to create isolated worktree for parallel task: task worktrees are not enabled on this machine')))
              : trees && carried.then(summary => trees.place(req.cwd, opts.task, key, p => {
                const live = this.sessions.get(key);
                if (!live || live.sid !== req.sid) return;   // ended while it was made
                live.cwd = p.cwd || undefined;
                if (codingDriver) {
                  this.kept.put({
                    sid: req.sid, agentId: req.agentId, cwd: p.cwd,
                    opts: summary ? { ...opts, carried: summary } : opts,
                    inFlight: live.turns?.mark === 'working',
                    ...resumeField,
                  });
                  if (summary) this.settleCarried(key);
                }
                this.recordGitStart(key);
              }, requireWorktree ? { required: true } : undefined));
          const here: Promise<Placed> = placed ?? Promise.resolve(back
            ? { cwd, note: `back in ${cwd} on branch ${back.branch}, the worktree this session's task was given` } : { cwd });
          // said once, to a conversation that does not know it yet
          const told = (p: Placed) => (typeof opts.resume === 'string' && opts.resume ? '' : p.tell ?? '');
          const noted = (s: DriverSession, p: Placed) => {
            if (p.note) queueMicrotask(() => s.events.emit('output', { content: JSON.stringify({ note: p.note }) }));
          };
          // a resume start already knows its conversation: keep it now, so a
          // restart before its first turn brings it back instead of losing it.
          // When worktree placement is pending, defer kept.put until placement
          // resolves so a restart never resumes in the main checkout.
          if (codingDriver && !placed) this.kept.put({ sid: req.sid, agentId: req.agentId, cwd, opts, inFlight: false, ...resumeField });
          if (from || placed || back || ships) {
            session = new DeferredSession(Promise.all([carried, here]).then(([summary, place]) => () => {
              const preamble = [told(place), summary].filter(Boolean).join('\n\n');
              const s = driver.start(req.sid, req.agentId, place.cwd, JSON.stringify({ ...opts, ...(preamble ? { preamble } : {}),
                ...(ships ? { env: { FLEET_WHO: ships.who } } : {}), ...(shipsNote ? { postamble: shipsNote } : {}) }));
              if (ships) this.releaseOnEnd(s, ships.set, ships.who);
              if (from) queueMicrotask(() => s.events.emit('output', { content: JSON.stringify({ note: ROLLED_NOTE }) }));
              noted(s, place);
              return s;
            }), driver.reportsTurns === true);
          } else {
            // a look at a task session's changes goes where it works(ed), not
            // where the controller thinks: its worktree
            session = driver.start(req.sid, req.agentId, this.changesCwd(driver, opts) ?? cwd, reqOpts);
          }
          // register before attach so a synchronously-emitting driver can't leave a ghost entry
          if (PSEUDO_DRIVERS.has(driver.type)) this.sessions.set(key, { sid: req.sid, session });
          else {
            this.sessions.set(key, { sid: req.sid, session, turns: this.newTurns(session), cwd: placed ? undefined : (cwd || undefined), general, agent: driver.type, ...(ships ? { fleet: ships } : {}) });
            // F2: snapshot HEAD so session commits count from now (a task's
            // session once it is placed)
            if (!placed && !general) this.recordGitStart(key);
          }
          this.attach(req.sid, key, session);
          return;
        }
        case 'send': {
          const live = this.sessions.get(key);
          if (!live) return this.error(id, `unknown session ${key}`, req.sid);
          // its work and transcript are on their way: a turn now would be left behind
          if (live.moving) return this.client.sendEvent({ type: 'output', sid: req.sid, content: MOVING_NOTE });
          const model = req.images.length ? null : modelCommand(req.text);
          // "/override-cap": this session may go past its cost caps
          if (!req.images.length && req.text.trim() === '/override-cap') {
            if (live.session.overrideCap) {
              this.kept.update(key, k => { k.opts.overrideCap = true; });   // a resume keeps it
              return live.session.overrideCap();
            }
            return this.client.sendEvent({ type: 'output', sid: req.sid, content: NO_CAP });
          }
          // "/stop-task <id>": one background task stopped, no turn opened
          const task = req.images.length ? null : stopTaskCommand(req.text);
          if (task) return live.session.stopTask?.(task);
          // "/rewind <checkpoint> [confirm]": its files back to before a
          // message of the user's (or what that would change), no turn opened
          const rewind = req.images.length ? null : rewindCommand(req.text);
          if (rewind) {
            if (live.session.rewind) return live.session.rewind(rewind.id, rewind.confirm);
            return this.client.sendEvent({ type: 'output', sid: req.sid, content: NO_REWIND });
          }
          // "/review [neon|claude] [pr=N] ...": a peer review of this session's
          // work. Only Claude and Antigravity are reviewed; another agent gets
          // the text, as it may have a /review of its own.
          const reviewable = live.agent === 'claude-code' || live.agent === ANTIGRAVITY_AGENT;
          const review = req.images.length || !reviewable ? null : reviewCommand(req.text);
          if (review) return this.reviewCommand(key, live, review);
          // "/goal ...": keep working until a judge says it is done
          const goal = req.images.length ? null : goalCommand(req.text);
          if (goal && live.raised) this.raise(key, '');
          if (goal) {
            if (!live.session.ask && !this.judge) return this.client.sendEvent({ type: 'output', sid: req.sid, content: JSON.stringify({ note: '/goal: no judge model: this session has none and the harness has no Claude account' }) });
            return this.goals.command(key, goal);
          }
          if (model && 'note' in model) return this.client.sendEvent({ type: 'output', sid: req.sid, content: model.note });
          if (model) {
            if (live.session.setModel) return live.session.setModel(model.model);
            return this.client.sendEvent({ type: 'output', sid: req.sid, content: NO_MODELS });
          }
          this.goals.sent(key);
          this.sendTurn(key, req.text, req.images, req.inject);
          return;
        }
        case 'permission': {
          const live = this.sessions.get(key);
          if (!live) return this.error(id, `unknown session ${key}`, req.sid);
          this.autoAllow.answered(key, req.reqId);
          return live.session.answerPermission(req.reqId, req.verdict);
        }
        case 'kill': {
          const live = this.sessions.get(key);
          if (!live) return this.error(id, `unknown session ${key}`, req.sid);
          this.kept.remove(key);   // ended on purpose: never resumed
          live.ending = true;
          return live.session.kill();
        }
        case 'interrupt': {
          const live = this.sessions.get(key);
          if (!live) return this.error(id, `unknown session ${key}`, req.sid);
          // stop the current turn (and its subagents); the session stays, kept
          this.goals.interrupted(key);
          return live.session.interrupt?.();
        }
        case 'mode': {
          const live = this.sessions.get(key);
          if (!live) return this.error(id, `unknown session ${key}`, req.sid);
          if (live.session.setMode) return live.session.setMode(req.mode);
          return this.client.sendEvent({ type: 'output', sid: req.sid, content: NO_MODES });
        }
        case 'model': {
          const live = this.sessions.get(key);
          if (!live) return this.error(id, `unknown session ${key}`, req.sid);
          if (live.session.setModel) return live.session.setModel(req.model);
          return this.client.sendEvent({ type: 'output', sid: req.sid, content: NO_MODELS });
        }
      }
    } catch (err) {
      // a throwing driver must not take down the daemon
      this.error(id, String(err), req.sid);
    }
  }

  // The two ends of a session move. The export sees the session it moves
  // through this harness's own records (never the start's word for where
  // it works), holds it while the move runs and ends it once the target
  // has it; the import makes projects ready one at a time.
  private moveSession(agentId: string, opts: string, sid: Sid): DriverSession {
    const base = { accounts: this.accounts, hosts: this.hosts, roots: this.roots.roots, allow: this.moveRemotes,
      harnessDir: HARNESS_DIR, ...this.moveOpts };
    if (agentId === MOVE_IMPORT) {
      return new MoveImportSession(opts, { ...base, prepare: w => {
        const p = this.moveLock.then(() => prepare({ ...base,
          busy: () => [...[...this.sessions.values()].flatMap(l => (l.cwd ? [l.cwd] : [])), ...(this.taskTrees?.inHand() ?? [])] }, w));
        this.moveLock = p.catch(() => {});
        // a clone or a worktree is a project the app has not seen
        return p.finally(() => this.reporter.projectsSoon());
      } });
    }
    const liveOf = (of: Sid) => { const l = this.sessions.get(sidKey(of)); return l && !l.ending ? l : null; };
    return new MoveExportSession(opts, sid.controller, { ...base,
      find: of => {
        const live = liveOf(of);
        if (!live) return null;
        // held by another move since its go (a look holds nothing)
        if (live.moving) return 'that session is already being moved';
        const kept = this.kept.get(sidKey(of));
        if (!kept?.claudeSession || !live.cwd) return 'that session is not a Claude conversation with something to move yet';
        return { cwd: live.cwd, claudeSession: kept.claudeSession,
          account: typeof kept.opts.account === 'string' && kept.opts.account ? kept.opts.account : undefined,
          idle: live.turns?.mark === 'idle',
          tasks: (live.session.tasks?.() ?? []).map(t => t.description || t.type) };
      },
      hold: (of, on) => {
        const live = liveOf(of);
        if (!live) return;
        if (on && live.moving) throw new MoveRefused('moving', 'that session is already being moved');
        live.moving = on;
      },
      end: of => {
        const live = liveOf(of);
        if (!live) return;
        this.client.sendEvent({ type: 'output', sid: live.sid, content: JSON.stringify({ note: 'moved to another machine; this session is closed' }) });
        this.kept.remove(sidKey(of));   // ended on purpose: never resumed
        live.ending = true;
        live.session.kill();
      },
      summary: of => {
        const live = liveOf(of);
        if (!live) throw new Error('the session is not running here');
        return askSummary(live.session, this.rolloverMs);
      },
    });
  }

  // Verify a Claude setup-token for [account], storing it if it works, then
  // report the result (kind 'login') so the client can show success or
  // failure. The token is a secret: it is never logged here, and
  // loginAndVerify redacts it from any error. An unknown account still
  // stores nothing and reports out.
  private async handleLogin(account: string, token: string): Promise<void> {
    const acct = this.accounts.find(a => a.id === account);
    if (!acct) {
      this.client.sendEvent({ type: 'report', kind: 'login',
        body: { account, loggedIn: false, detail: `unknown account ${account}` } });
      return;
    }
    // trimmed, and refused before any request when it cannot be a token
    const clean = cleanToken(token);
    if ('error' in clean) {
      this.client.sendEvent({ type: 'report', kind: 'login',
        body: { account, loggedIn: false, detail: `${clean.error}; token not stored` } });
      return;
    }
    const path = tokenPath(this.cfgPath ?? DEFAULT_PATH);
    const result = await this.loginFn(account, clean.token, acct.configDir, { path });
    this.client.sendEvent({ type: 'report', kind: 'login' as any,
      body: { account: result.account, loggedIn: result.loggedIn, detail: result.detail } });
    this.onLogin?.();   // the account's login may have changed hands
  }
  // called after any login attempt; index.ts re-checks the accounts' logins
  onLogin?: () => void;

  // Store, check or remove a service connection (connections.ts) and
  // report how it stands (kind 'connection'). The secret is never logged
  // and never in a report: a detail is cleaned of it before it goes.
  private async handleConnection(req: Extract<ShipRequest, { id: string; action: `connection-${string}` }>): Promise<void> {
    const path = connectionsPath(this.cfgPath ?? DEFAULT_PATH);
    const say = (status: 'ok' | 'failing' | 'reauth' | 'gone', detail: string, address?: string) =>
      this.client.sendEvent({ type: 'report', kind: 'connection',
        body: { id: req.id, status, detail, ...(address ? { address } : {}) } });
    if (!isConnId(req.id)) return say('failing', 'not a connection id');
    if (req.action === 'connection-remove') {
      const had = loadConnections(path)[req.id];
      if (had && isMailSecret(had)) await this.connBackend(had).revoke?.().catch(() => undefined);
      try { removeConnection(req.id, path); } catch (e: any) { return say('failing', `not removed: ${e?.message ?? e}`); }
      this.watch?.drop(req.id);
      return say('gone', had ? 'removed' : 'not held here');
    }
    let secret: ConnSecret | undefined;
    if (req.action === 'connection-put') {
      let fields: unknown;
      try { fields = JSON.parse(req.fields); } catch { return say('failing', 'the fields are not JSON; nothing stored'); }
      const p = parseSecret(req.kind, fields);
      if ('error' in p) return say('failing', `${p.error}; nothing stored`);
      secret = p;
      try { putConnection(req.id, p, path); } catch (e: any) { return say('failing', `not stored: ${e?.message ?? e}`); }
    } else secret = loadConnections(path)[req.id];
    if (!secret) return say('gone', 'not held here');
    const r = await checkConnection(secret, this.connCheck, this.connBackend);
    // a Gmail check learns the address: kept, so sends say who they are from
    if (r.status === 'ok' && secret.kind === 'gmail' && r.address && secret.address !== r.address) {
      try { putConnection(req.id, { ...secret, address: r.address }, path); } catch { /* next check */ }
    }
    say(r.status, r.detail, r.address);
  }
  // how long a connection check may take; tests shorten it
  connCheck = CONN_CHECK_MS;

  // the mail watch, on the connections file beside the config
  private startWatch(): void {
    if (this.watch || !this.cfgPath) return;
    const path = connectionsPath(this.cfgPath);
    this.watch = new MailWatch({ path: watchPath(path), ms: this.watchMs,
      lookup: id => loadConnections(path)[id],
      backend: s => this.connBackend(s),
      report: (id, mark) => this.client.sendEvent({ type: 'report', kind: 'conn-mail', body: { id, mark } }) });
    this.watch.start();
  }

  /** One entry of a connection's activity log, from session [sid]; it names no secret. */
  audit(sid: Sid, e: AuditEntry): void {
    if (!isConnId(e.id)) return;
    this.client.sendEvent({ type: 'report', kind: 'conn-audit',
      body: { id: e.id, sid: { controller: sid.controller, key: sid.key }, tool: e.tool, outcome: e.outcome, note: e.note.slice(0, NOTE_MAX) } });
  }

  /**
   * Agent sessions with a turn in flight (or of unknown state), besides
   * [except]. Pseudo-agents (an update, a handoff) have no turns and never
   * count, so two updates never wait on each other.
   */
  // what a restart nobody asked for must wait on: turns in flight, session
  // moves in flight (movingBlockers), and live sessions it would end for
  // good (a shell; Claude's are resumed)
  restartHolders(): number { return this.restartBlockers().length; }

  // the same, each described: the working ones, then the idle ones it would end
  restartBlockers(): string[] {
    const ending = [...this.sessions].filter(([k, l]) => l.turns !== undefined && l.turns.mark === 'idle' && !conversation(this.kept.get(k)));
    return [...this.workingBlockers(), ...ending.map(([k, l]) => `${this.project(k, l)}: idle, would end`)];
  }

  // The session [from] writes its handoff summary and ends; the summary,
  // worded as a first message's preamble, is what its successor [to]
  // starts with. Refused (the old session left as it was) when [from] is
  // not a live Claude conversation of the same controller, or when no
  // summary comes: a session too far gone to write one is restarted or
  // handed off instead.
  private async rollover(from: string, to: Sid): Promise<string> {
    const old = this.sessions.get(from);
    if (!old || old.ending) throw new Error(`no live session ${from} to carry on from`);
    if (old.sid.controller !== to.controller) throw new Error('that session is another controller\'s');
    if (!this.kept.get(from)?.claudeSession) throw new Error('that session has no conversation to carry on from');
    const say = (note: string) => this.client.sendEvent({ type: 'output', sid: old.sid, content: JSON.stringify({ note }) });
    say('writing a handoff summary for a fresh session');
    const summary = await askSummary(old.session, this.rolloverMs);
    say('continued in a fresh session; this one is closed');
    this.kept.remove(from);   // ended on purpose: never resumed
    old.ending = true;
    old.session.kill();
    return carriedPreamble(summary);
  }
  private rolloverMs: number;

  workingSessions(except?: string): number { return this.working(except).length + this.movingBlockers(except).length; }

  // the same, each described: its project, and why it counts as working;
  // then the session moves in flight
  workingBlockers(except?: string): string[] {
    return [...this.working(except).map(([k, l]) => blocking({ project: this.project(k, l),
      running: l.session.tasks?.(), mark: l.turns!.mark, since: l.turns!.since })), ...this.movingBlockers(except)];
  }

  // Session moves (move.ts) between their go and their end, each described.
  // A restart then would leave the work on the remote under the move's
  // temporary branch, and the session here released while the target has
  // it: it holds a restart as a turn in flight does.
  private movingBlockers(except?: string): string[] {
    const out: string[] = [];
    for (const [k, l] of this.sessions) {
      if (k === except) continue;
      const s = l.session;
      const at = s instanceof MoveExportSession || s instanceof MoveImportSession ? s.inFlight() : null;
      if (at === null) continue;
      const project = basename(at) || at || k;
      out.push(`${project}: ${s instanceof MoveExportSession ? 'session being moved to another machine' : 'session being moved here'}`);
    }
    return out;
  }

  private working(except?: string): [string, Live][] {
    return [...this.sessions].filter(([k, l]) => k !== except && l.turns !== undefined && l.turns.mark !== 'idle');
  }
  // the live agent sessions, for a drain scan: pseudo-agents (the scan
  // itself, an update, a handoff) have no turns and are not among them.
  // A session's watched jobs and checkpointed directories are the kept
  // ones until the session itself can say
  private drainSessions() {
    const strings = (v: unknown): string[] => (Array.isArray(v) ? v.filter((x): x is string => typeof x === 'string') : []);
    return [...this.sessions].filter(([, l]) => l.turns !== undefined).map(([k, l]) => {
      const opts = this.kept.get(k)?.opts ?? {};
      const host = l.cwd ? hostFor(this.hosts, l.cwd) : null;
      return {
        controller: l.sid.controller, key: l.sid.key, cwd: l.cwd ?? '', working: l.turns!.mark !== 'idle',
        jobs: strings(opts.hostJobs).map(id => ({ host: host?.ssh ?? '', id })),
        checkpoints: (l.session.checkpointDirs?.().length ?? 0) > 0 || strings(opts.checkpointDirs).length > 0,
      };
    });
  }
  // where a general session runs: a hidden scratch directory in the first
  // project root, so the CLI finds the CLAUDE.md files above that root as
  // a project session does (project scans skip hidden directories). With
  // no root, or one it can't write in, the OS temp directory.
  generalDir(): string {
    for (const root of this.roots.roots) {
      if (!existsSync(root)) continue;
      const dir = join(root, GENERAL_DIR);
      try { mkdirSync(dir, { recursive: true }); return dir; } catch { /* next */ }
    }
    return tmpdir();
  }

  private project(key: string, l: Live): string { return l.general ? 'general' : l.cwd ? basename(l.cwd) || l.cwd : key; }

  private quietMs: number;
  private newTurns(session: DriverSession): Turns {
    return { reports: session.reportsTurns === true, open: 0, busy: false, mark: 'idle', quiet: null };
  }

  private mark(key: string, m: Mark): void {
    const live = this.sessions.get(key);
    if (!live?.turns || live.turns.mark === m) return;
    live.turns.mark = m;
    this.client.sendEvent({ type: 'output', sid: live.sid, content: JSON.stringify({ turn: m }) });
    const f = this.feeds.get(key);
    if (f && m === 'working') f.asked = 0;
    this.checkWaits(key);
  }

  // a turn opens or every one has closed
  private turnBusy(key: string, busy: boolean): void {
    const t = this.sessions.get(key)?.turns;
    if (!t) return;
    if (busy && !t.busy) t.since = Date.now();
    const was = t.busy;
    t.busy = busy;
    if (!busy) {
      if (t.quiet) { clearTimeout(t.quiet); t.quiet = null; }
      this.mark(key, 'idle');
      // every turn of the author's is over: a review's reviewer looks again
      if (was) this.reviews.authorTurnEnded(key);
      if (was) this.goals.turnEnded(key);
      return;
    }
    this.mark(key, 'working');
    this.stir(key);
  }

  // an inferred turn ended (or never opened): idle once none is open
  private closeTurn(key: string): void {
    const t = this.sessions.get(key)?.turns;
    if (!t || t.reports) return;
    t.open = Math.max(0, t.open - 1);
    if (t.open === 0) this.turnBusy(key, false);
  }

  // the session moved: a busy turn is alive (again); restart its quiet clock
  private stir(key: string): void {
    const t = this.sessions.get(key)?.turns;
    if (!t?.busy) return;
    if (t.mark === 'unknown') this.mark(key, 'working');
    if (t.quiet) clearTimeout(t.quiet);
    t.quiet = setTimeout(() => {
      t.quiet = null;
      if (!t.busy) return;
      // a background task or subagent the session still runs is why it is
      // quiet, not a sign it hung: a long build or a wait on CI says
      // nothing for an hour. It stays working, and is asked again later
      if (this.sessions.get(key)?.session.tasks?.().length) return this.stir(key);
      // nor is a wait on the user's answer to a permission request: marked
      // unknown, the ship would send its queue into a turn that cannot move
      if (this.sessions.get(key)?.session.asking?.()) return this.stir(key);
      console.error(`[harness] ${key}: a turn silent for ${Math.round(this.quietMs / 1000)} s, marked unknown`);
      this.mark(key, 'unknown');
    }, this.quietMs);
    t.quiet.unref();
  }

  // a live session's HEAD at its start, for the changes agent's commit list
  gitStartOf(sid: Sid): string | undefined { return this.sessions.get(sidKey(sid))?.gitStart; }

  // F2: record the cwd HEAD sha at session start so commits made during the
  // session can be counted later. Fire-and-forget; a non-git cwd leaves it
  // unset and commits stay 0. A kept session keeps both snapshots, so a
  // resume counts from when it really began, not from the restart (a record
  // from an older harness has none: snapshot now, as for a new session).
  private recordGitStart(key: string): void {
    const live = this.sessions.get(key);
    if (!live?.cwd) return;
    const kept = this.kept.get(key);
    if (kept?.gitStart) live.gitStart = kept.gitStart;
    else void gitHeadSha(live.cwd, this.gitRun).then(sha => {
      // the same session still: not ended, nor a new one under its sid
      if (sha && this.sessions.get(key) === live) {
        live.gitStart = sha;
        this.kept.update(key, k => { k.gitStart = sha; });
      }
    });
    if (kept?.worktreesAtStart) live.worktreesAtStart = new Set(kept.worktreesAtStart);
    else if (this.worktrees) void listWorktrees(live.cwd, this.worktrees.run).then(ws => {
      if (ws.length && this.sessions.get(key) === live) {
        live.worktreesAtStart = new Set(ws.map(w => w.path));
        this.kept.update(key, k => { k.worktreesAtStart = ws.map(w => w.path); });
      }
    });
  }

  // the directory a changes look named for session [of] really works in,
  // when that is a task worktree (still there): else null, the cwd as sent
  private changesCwd(driver: Driver, opts: Record<string, unknown>): string | null {
    if (driver.type !== CHANGES_AGENT || !this.taskTrees) return null;
    const of = opts.of as Sid | undefined;
    if (!of || typeof of.controller !== 'string' || typeof of.key !== 'string') return null;
    const tree = this.taskTrees.forSession(sidKey(of));
    if (!tree) return null;
    const live = this.sessions.get(sidKey(of))?.cwd;
    return live && (live === tree.path || live.startsWith(tree.path + sep)) ? live : existsSync(tree.path) ? tree.path : null;
  }

  // task worktrees nobody needs any more go (fire-and-forget): asked when a
  // session ends, at start and with each machine report, since the merge
  // that frees one happens outside any session
  private sweepTaskTrees(): void {
    if (!this.taskTrees || this.stopping) return;
    // in use: where a live session works, and where one edited files it can
    // still rewind (its checkpoints restore into the worktree)
    void this.taskTrees.sweep(() => [...this.sessions.values()].flatMap(l =>
      [...(l.cwd ? [l.cwd] : []), ...(l.session.checkpointDirs?.() ?? [])]))
      .then(gone => { if (gone.length) this.reporter.projectsSoon(); })
      .catch(e => console.error(`[harness] task worktrees: ${e}`));
  }

  // a session ended on purpose: its leftover worktrees go (fire-and-forget)
  private reapAfter(live: Live): void {
    if (!this.worktrees || !live.ending || !live.cwd || !live.worktreesAtStart) return;
    const others = [...this.sessions.values()].filter(l => l !== live && l.cwd);
    const busy = others.map(l => l.cwd!);
    void reapWorktrees(live.cwd, live.worktreesAtStart, {
      run: this.worktrees.run, busy, cwds: this.worktrees.cwds, say: l => console.log(`[harness] ${l}`),
      others: others.map(l => ({ cwd: l.cwd!, before: l.worktreesAtStart, edited: l.session.checkpointDirs?.() })),
      protect: this.accounts.map(a => a.configDir),
    }).catch(() => {});
  }

  // F2: report the cwd's git state for a session as a status event with the
  // git field set (status running, detail "git"). Session commits count from
  // gitStart (the HEAD at session start). Any git failure is swallowed
  // (sessionGitState tolerates it). No-op for a non-git cwd or a session gone,
  // also one that ended (or was replaced under its sid) while git ran: a
  // running status after its terminal one would revive it on the ship.
  private async reportGit(key: string): Promise<void> {
    const live = this.sessions.get(key);
    if (!live?.cwd || live.general) return;
    const gs = await sessionGitState(live.cwd, live.gitStart, this.gitRun);
    if (!gs || this.sessions.get(key) !== live) return;
    this.client.sendEvent({ type: 'status', sid: live.sid, status: 'running', detail: 'git', git: gs });
  }

  // The session's needs-attention reason, which notifies its owner ('' clears it)
  private raise(key: string, why: string): void {
    const live = this.sessions.get(key);
    if (!live) return;
    live.raised = !!why;
    this.client.sendEvent({ type: 'status', sid: live.sid, status: 'running', detail: 'needs-attention', attention: why.slice(0, 200) });
  }

  // A turn to a session, as from the ship: counted, kept in flight, and
  // opened as a turn for a driver that does not report its own. False when
  // the session cannot take it.
  private sendTurn(key: string, text: string, images: Image[] = [], inject?: boolean): boolean {
    const live = this.sessions.get(key);
    if (!live) return false;
    // an update waits for quiet: an idle session it can resume starts nothing
    if (this.holds.size && live.turns?.mark === 'idle' && conversation(this.kept.get(key))) {
      this.kept.update(key, k => { (k.held ??= []).push({ text, images, ...(inject ? { inject } : {}) }); });
      this.client.sendEvent({ type: 'output', sid: live.sid, content: JSON.stringify({ note: HELD_NOTE }) });
      return true;
    }
    live.sent = true;
    if (live.raised) this.raise(key, '');
    this.kept.update(key, k => { k.inFlight = true; });
    this.settleCarried(key);
    const opened = inject ? live.session.send(text, images, { inject: true }) : live.session.send(text, images);
    if (opened !== false && live.turns && !live.turns.reports) { live.turns.open++; this.turnBusy(key, true); }
    return opened !== false;
  }

  // Updates that hold new turns until they restart the harness, each with
  // the timer that ends its hold: one long turn must not stop the others.
  private holds = new Map<string, NodeJS.Timeout>();
  // tests shorten it
  holdMs = 30 * 60_000;
  private holdTurns(update: string, on: boolean): void {
    if (on) {
      if (this.holds.has(update)) return;
      const t = setTimeout(() => { if (!this.updateRestart) this.freeTurns(update); }, this.holdMs);
      t.unref();
      this.holds.set(update, t);
    } else this.freeTurns(update);
  }

  private freeTurns(update: string): void {
    // on its way down, the held turns stay kept: the next harness sends them
    if (this.stopping || !this.holds.has(update)) return;
    clearTimeout(this.holds.get(update));
    this.holds.delete(update);
    if (!this.holds.size) for (const k of this.kept.all()) this.sendHeld(sidKey(k.sid));
  }

  private sendHeld(key: string): void {
    const held = this.kept.get(key)?.held;
    if (!held?.length || !this.sessions.has(key)) return;
    this.kept.update(key, k => { delete k.held; });
    for (const h of held) { this.goals.sent(key); this.sendTurn(key, h.text, h.images, h.inject); }
  }

  private reviewCommand(key: string, live: Live, cmd: NonNullable<ReturnType<typeof reviewCommand>>): void {
    const note = (text: string) => this.client.sendEvent({ type: 'output', sid: live.sid, content: JSON.stringify({ note: text }) });
    if ('error' in cmd) return note(cmd.error);
    const kind = live.agent === 'claude-code' ? 'claude' : live.agent === ANTIGRAVITY_AGENT ? 'antigravity' : null;
    if (!kind) return note('/review: only a Claude or Antigravity session can be reviewed');
    if (!live.cwd || live.general) return note('/review: this session has no project to review');
    this.reviews.command(key, { cwd: live.cwd, kind }, cmd);
  }

  // The reviewer: the other family's agent on this machine, in the
  // author's directory, never relayed to the ship. Neon runs in plan
  // mode, Claude with no tool that writes; review.ts answers the rest.
  private async startReviewer(key: string, kind: ReviewerKind, cwd: string)
    : Promise<{ session: DriverSession; model?: string } | { error: string }> {
    const live = this.sessions.get(key);
    if (!live) return { error: 'the session ended' };
    const type = kind === 'neon' ? ANTIGRAVITY_AGENT : 'claude-code';
    const driver = this.drivers.find(d => d.type === type);
    if (!driver) return { error: `${kind === 'neon' ? 'Antigravity' : 'Claude Code'} is not set up on this machine` };
    if (kind === 'neon') {
      const meta = (await driver.discover())[0]?.meta;
      let signedIn: unknown;
      try { signedIn = meta ? JSON.parse(meta).signedIn : undefined; } catch { /* no meta */ }
      if (signedIn === false) return { error: 'Antigravity is signed out on this machine' };
    }
    const opts = kind === 'neon' ? { permissionMode: 'plan' } : { review: true, permissionMode: 'default' };
    const session = driver.start({ controller: live.sid.controller, key: `${key}-review` }, type, cwd, JSON.stringify(opts));
    return { session, model: kind === 'neon' ? 'Gemini' : undefined };
  }

  private attach(sid: Sid, key: string, session: DriverSession): void {
    session.events.on('turn', ({ working }: { working: boolean }) => {
      if (!working) this.autoAllow.dropped(key);
      this.turnBusy(key, working);
    });
    session.events.on('no-turn', () => this.closeTurn(key));
    // remote jobs a session watches (hosts.ts), kept so a resume watches on
    session.events.on('host-jobs', ({ ids }: { ids: string[] }) => this.kept.update(key, k => { k.opts.hostJobs = ids; }));
    // where a session's checkpointed files are, and a rewind its model has
    // not been told of: kept, so a resumed session guards and tells on
    session.events.on('checkpoint-dirs', ({ dirs }: { dirs: string[] }) => this.kept.update(key, k => { k.opts.checkpointDirs = dirs; }));
    session.events.on('rewind-note', ({ note }: { note: string }) => this.kept.update(key, k => {
      if (note) k.opts.rewindNote = note; else delete k.opts.rewindNote;
    }));
    // a conversation the session may yet leave for another account
    session.events.on('conversation', ({ id }: { id: string }) => this.kept.update(key, k => {
      if (id) k.claudeSession = id; else delete k.claudeSession;
    }));
    for (const e of ['output', 'permission-request', 'usage'] as const) session.events.on(e, () => this.stir(key));
    session.events.on('output', ({ content }: { content: string }) => {
      this.client.sendEvent({ type: 'output', sid, content });
      this.feed(key, content);
      if (this.kept.get(key)) this.keepFrom(key, content);
      this.reviews.authorOutput(key, content);
      this.goals.output(key, content);
    });
    session.events.on('permission-request',
      ({ reqId, tool, input }: { reqId: string; tool: string; input: string }) => {
        this.client.sendEvent({ type: 'permission-request', sid, reqId, tool, input });
        this.autoAllow.asked(key, reqId, tool, input);
      });
    // one event may carry several windows (infos), sent as one report
    session.events.on('usage', ({ account, info, infos }: { account: string; info?: RateLimitInfo; infos?: RateLimitInfo[] }) =>
      this.reporter.recordUsages(account, infos ?? (info ? [info] : [])));
    session.events.on('status',
      ({ status, detail, attention }:
        { status: 'running' | 'done' | 'failed' | 'killed'; detail: string; attention?: string }) => {
        const terminal = status === 'done' || status === 'failed' || status === 'killed';
        if (terminal) this.reviews.authorEnded(key);
        if (terminal) this.goals.ended(key);
        // F3: a needs-attention status just carries the reason (or '' to clear);
        // forward it additively and do nothing else — it is not a turn boundary
        if (attention !== undefined) {
          this.client.sendEvent({ type: 'status', sid, status, detail, attention });
          return;
        }
        if (!terminal) this.stir(key);
        // a graceful stop ends kept sessions quietly: they come back on start
        // (idle: no turn of theirs is in flight any more)
        if (terminal && this.stopping && this.kept.get(key)) {
          this.turnBusy(key, false);
          this.sessions.delete(key);
          session.events.removeAllListeners();
          return;
        }
        const turnEnd = status === 'running' && detail.startsWith('turn ');
        if (terminal) this.turnBusy(key, false);
        this.client.sendEvent({ type: 'status', sid, status, detail });
        // F2: at each turn end report the cwd's git state (read-only). A
        // separate status event carries it so the one above stays untouched;
        // an older desk ignores the git field. Fire-and-forget: a git failure
        // must never stall the turn.
        if (turnEnd) void this.reportGit(key);
        if (turnEnd) this.closeTurn(key);
        if (turnEnd) this.kept.update(key, k => { k.inFlight = false; });
        if (terminal) {
          this.autoAllow.dropped(key);
          this.kept.remove(key);
          const live = this.sessions.get(key);
          if (live) this.reapAfter(live);
          this.sessions.delete(key);
          const f = this.feeds.get(key);
          if (f) {
            f.ended = Date.now();
            f.blocks.push({ at: f.ended, kind: 'status', text: `${status}${detail ? `: ${detail}` : ''}` });
            setTimeout(() => { if (this.feeds.get(key) === f) this.feeds.delete(key); }, ENDED_KEEP_MS).unref();
          }
          this.checkWaits(key);
          this.sweepTaskTrees();
          // an agent may have changed its project; coalesced, as many end at once
          if (live?.turns) this.reporter.projectsSoon();
          session.events.removeAllListeners();   // terminal: drop listeners so a misbehaving session can't emit further
        }
      });
  }

  // what a kept session's output changes: its SDK session id, mode, model
  // A rollover's summary stops being kept only once it is safe elsewhere:
  // a message has taken it to the model AND the conversation it went into
  // is on record to resume. Until both, a restart starts the session
  // afresh with the summary, since the old session is already gone.
  private settleCarried(key: string): void {
    const k = this.kept.get(key);
    if (k?.opts.carried === undefined || !k.claudeSession || !this.sessions.get(key)?.sent) return;
    this.kept.update(key, kk => { delete kk.opts.carried; });
  }

  private keepFrom(key: string, content: string): void {
    let o: any;
    try { o = JSON.parse(content); } catch { return; }
    if (!o || typeof o !== 'object') return;
    // the CLI's init (or a turn) shows the session came up: a driver says
    // running before the CLI answers, so a resume that hangs never is
    if (typeof o.claudeSession === 'string' || typeof o.acpSession === 'string' || typeof o.text === 'string' || o.tool) {
      const l = this.sessions.get(key);
      if (l) l.up = true;
    }
    if (typeof o.claudeSession === 'string') {
      this.taskTrees?.ran(key, o.claudeSession, 'claude');
      this.kept.update(key, k => { k.claudeSession = o.claudeSession; });
      this.settleCarried(key);
    } else if (typeof o.acpSession === 'string') {
      this.taskTrees?.ran(key, o.acpSession, 'acp');
      this.kept.update(key, k => { k.acpSession = o.acpSession; });
    }
    // only a turn's output proves it came up: the init report above comes
    // on every resume, even one that then crashes the harness
    else if ((typeof o.text === 'string' || o.tool) && this.kept.get(key)?.attempts) this.kept.update(key, k => { delete k.attempts; });
    else if (typeof o.mode === 'string') this.kept.update(key, k => { k.opts.permissionMode = o.mode; });
    // a run gone on with another account resumes on that one
    else if (typeof o.account === 'string') this.kept.update(key, k => { k.opts.account = o.account; });
    else if (typeof o.model === 'string') this.kept.update(key, k => { k.opts.model = o.model; });
    else if (typeof o.effort === 'string') this.kept.update(key, k => { k.opts.effort = o.effort; });
    // a resumed session counts its checkpoints on from here
    else if (Number.isInteger(o.checkpoint?.n)) this.kept.update(key, k => { k.opts.checkpoints = o.checkpoint.n; });
  }

  // A graceful stop (SIGTERM, a harness update): kept Claude sessions are
  // ended without a terminal status and stay in the state file; others
  // are killed as before. A kept session that came up and is still here
  // did not crash the harness on its resume, idle or not: its resumes
  // count from nothing again.
  async stop(): Promise<void> {
    this.stopping = true;
    for (const [key, l] of this.sessions) {
      if (l.up && this.kept.get(key)?.attempts) this.kept.update(key, k => { delete k.attempts; });
    }
    this.reporter.stop();
    this.watch?.stop();
    this.reviews.stopAll();
    this.goals.stopAll();
    for (const { session } of this.sessions.values()) session.kill();
    await this.ctl?.close();
    this.ctl = null;
    await this.client.stop();
  }

  // ---- the reins CLI (control.ts) ----

  // what a session said, for capture, and its title
  private feed(key: string, content: string): void {
    const live = this.sessions.get(key);
    if (!live?.turns) return;   // a pseudo-agent: not the CLI's
    // only text, notes and titles are kept: no parse of a tool's output
    if (!/^\{"(text|note|sessionTitle)"/.test(content)) return;
    let f = this.feeds.get(key);
    if (!f) this.feeds.set(key, f = { sid: live.sid, agent: live.agent ?? '', cwd: live.cwd ?? '', blocks: [], asked: 0 });
    let o: any;
    try { o = JSON.parse(content); } catch { return; }
    const at = Date.now();
    if (typeof o?.text === 'string' && o.text) f.blocks.push({ at, kind: 'text', text: o.text });
    else if (typeof o?.note === 'string' && o.note) f.blocks.push({ at, kind: 'note', text: o.note });
    else if (typeof o?.sessionTitle === 'string' && o.sessionTitle) {
      const title = f.title = o.sessionTitle as string;
      this.kept.update(key, k => { k.opts.title = title; });   // a resume keeps it
    }
    if (f.blocks.length > FEED_MAX) f.blocks.splice(0, f.blocks.length - FEED_MAX);
  }

  private row(key: string): SessionRow | null {
    const live = this.sessions.get(key);
    const f = this.feeds.get(key);
    if (!live?.turns && !f) return null;
    const sid = live?.sid ?? f!.sid;
    const goal = this.goals.state(key);
    let state: SessionRow['state'] = 'ended';
    if (live) {
      // a turn the CLI sent that has not begun counts as work, for a while
      const asked = !!f?.asked && Date.now() - f.asked < this.cliStartMs;
      state = live.turns?.busy || asked || (goal && !goal.paused) ? 'working' : 'idle';
    }
    return { key: sid.key, sid: `${sid.controller}/${sid.key}`, agent: live?.agent ?? f?.agent ?? '',
      cwd: live?.cwd ?? f?.cwd ?? '', state, ...(f?.title ? { title: f.title } : {}), ...(goal ? { goal } : {}) };
  }

  private checkWaits(key: string): void {
    const ws = this.waits.get(key);
    if (!ws?.length) return;
    const r = this.row(key);
    const left = ws.filter(w => {
      const hit = !r || r.state === 'ended' || (w.until === 'idle' && r.state === 'idle');
      if (hit) w.done();
      return !hit;
    });
    if (left.length) this.waits.set(key, left); else this.waits.delete(key);
  }

  // a CLI key (the sid's key) to the session's
  private cliKey(k: string): string {
    for (const [key, l] of this.sessions) if (l.turns && l.sid.key === k) return key;
    for (const [key, f] of this.feeds) if (f.sid.key === k) return key;
    throw new Error(`no session ${k} on this machine`);
  }
  private cliLive(k: string): Live {
    const live = this.sessions.get(this.cliKey(k));
    if (!live) throw new Error(`session ${k} has ended`);
    return live;
  }
  private cliDo(ev: Record<string, unknown>): void {
    if (!this.client.connected) throw new Error('the harness is not connected to its ship');
    this.client.sendEvent({ type: 'do', ...ev } as any);
  }

  private controlApi(): ControlApi {
    return {
      list: () => {
        const keys = new Set([...[...this.sessions].filter(([, l]) => l.turns).map(([k]) => k), ...this.feeds.keys()]);
        return [...keys].map(k => this.row(k)).filter((r): r is SessionRow => !!r);
      },
      capture: (k, last) => (this.feeds.get(this.cliKey(k))?.blocks ?? []).slice(-last),
      wait: (k, until, ms, signal) => {
        const key = this.cliKey(k);
        return new Promise<SessionRow>((res, rej) => {
          const drop = () => {
            clearTimeout(t);
            signal?.removeEventListener('abort', gone);
            const ws = this.waits.get(key)?.filter(w => w !== w0);
            if (ws?.length) this.waits.set(key, ws); else this.waits.delete(key);
          };
          const t = setTimeout(() => {
            drop();
            rej(new Error(`timed out after ${Math.round(ms / 1000)} s; the session is ${this.row(key)?.state ?? 'gone'}`));
          }, ms);
          t.unref();
          // the caller hung up: nobody waits
          const gone = () => { drop(); rej(new Error('the caller left')); };
          signal?.addEventListener('abort', gone, { once: true });
          const w0 = { until, done: () => {
            clearTimeout(t);
            signal?.removeEventListener('abort', gone);
            res(this.row(key) ?? { key: k, sid: '', agent: '', cwd: '', state: 'ended' });
          } };
          this.waits.set(key, [...(this.waits.get(key) ?? []), w0]);
          this.checkWaits(key);
        });
      },
      send: async (k, text) => {
        const live = this.cliLive(k);
        const key = sidKey(live.sid);
        this.cliDo({ op: 'send', sid: live.sid, text });
        let f = this.feeds.get(key);
        if (!f) this.feeds.set(key, f = { sid: live.sid, agent: live.agent ?? '', cwd: live.cwd ?? '', blocks: [], asked: 0 });
        f.blocks.push({ at: Date.now(), kind: 'user', text });
        const asked = f.asked = Date.now();
        // a send that never begins (the controller dropped it) stops
        // counting as work: waiters look again then
        setTimeout(() => { if (f!.asked === asked) { f!.asked = 0; this.checkWaits(key); } }, this.cliStartMs + 10).unref();
      },
      interrupt: async k => this.cliDo({ op: 'interrupt', sid: this.cliLive(k).sid }),
      stop: async k => this.cliDo({ op: 'end', sid: this.cliLive(k).sid }),
      ships: async (k, release) => {
        const live = this.cliLive(k);
        const key = this.cliKey(k);
        if (!release) return this.claimShips(key, live);
        if (!live.fleet) throw new Error("this session's project has no test ships on this machine");
        const { set, who } = live.fleet;
        if (!this.fleet?.holds(set, who)) return `fleet set ${set} is not claimed by this session`;
        await this.giveBack(set, who);
        if (this.fleet.holds(set, who)) throw new Error(`fleet set ${set} could not be released; see the harness log`);
        this.kept.update(key, kk => { delete kk.fleet; });
        return `fleet set ${set} released`;
      },
      start: async o => {
        // a real agent only: never a shell or a pseudo-agent (an update, a
        // cleanup), whatever a session that runs this asks for
        const d = this.agentIndex.get(o.agent);
        if (!d || d.type === SHELL_AGENT || PSEUDO_DRIVERS.has(d.type)) throw new Error(`new: no agent ${o.agent} here to start`);
        const nonce = randomUUID();
        const opts = JSON.stringify({ cliNonce: nonce, ...(o.title ? { title: o.title } : {}),
          ...(o.model ? { model: o.model } : {}) });
        const sid = await new Promise<Sid>((res, rej) => {
          const t = setTimeout(() => {
            this.cliStarts.delete(nonce);
            rej(new Error('the controller started nothing: is its desk at protocol 19, and this machine one of its devices?'));
          }, this.cliStartMs);
          this.cliStarts.set(nonce, s => { clearTimeout(t); this.cliStarts.delete(nonce); res(s); });
          // the session the CLI ran in, when this harness runs it
          let parent: Sid | undefined;
          if (o.parent) { try { parent = this.cliLive(o.parent).sid; } catch { /* an ended or unknown parent: no parent */ } }
          try { this.cliDo({ op: 'start', agentId: o.agent, cwd: o.cwd, opts, ...(parent ? { parent } : {}) }); }
          catch (e) { clearTimeout(t); this.cliStarts.delete(nonce); rej(e); }
        });
        const key = sidKey(sid);
        const live = this.sessions.get(key);
        if (!live) throw new Error(`the controller made session ${sid.key}, but this harness refused it: see its log in the app`);
        let f = this.feeds.get(key);
        if (!f) this.feeds.set(key, f = { sid, agent: live.agent ?? o.agent, cwd: live.cwd ?? o.cwd, blocks: [], asked: 0 });
        if (o.title && !f.title) f.title = o.title;
        await this.controlApi().send(sid.key, o.prompt);
        return this.row(key)!;
      },
    };
  }
}

// a session's feed for the CLI: its last blocks, and when the CLI last
// sent it a turn that has not begun (0 when none)
interface Feed { sid: Sid; agent: string; cwd: string; blocks: Block[]; title?: string; ended?: number; asked: number }
const FEED_MAX = 500;
const ENDED_KEEP_MS = 30 * 60_000;
// how long a CLI start or send waits on the controller
const CLI_START_MS = 60_000;

function cliNonce(opts: string): string | null {
  try { const o = JSON.parse(opts || '{}'); return typeof o?.cliNonce === 'string' ? o.cliNonce : null; } catch { return null; }
}

/** Goal mode's judge asked as a Claude account, for sessions of other agents. */
export function accountJudge(account: () => Account | undefined,
                             queryFn: (a: any) => AsyncIterable<any> = query as any,
                             token: (id: string) => string | undefined = tokenFor) {
  return (system: string, prompt: string): Promise<string> => {
    const a = account();
    if (!a) return Promise.reject(new Error('no Claude account to judge with'));
    const t = token(a.id);
    const env = { ...process.env, CLAUDE_CONFIG_DIR: a.configDir, ...(t ? { CLAUDE_CODE_OAUTH_TOKEN: t } : {}) };
    return sdkAsk(queryFn, async () => env, system, prompt, JUDGE_MODEL);
  };
}
