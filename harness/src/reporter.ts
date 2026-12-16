// Sends report events: machine every 60 s, projects every 5 min, usage as
// sessions see rate-limit events, spend when the spend tracker says so.
import { existsSync } from 'node:fs';
import { homedir } from 'node:os';
import { join, resolve } from 'node:path';
import type { Config } from './config.js';
import { machineReport, scanProjects, pierMb, cometStatus, runFile, type Run } from './reports.js';
import { scanHostProjects } from './hosts.js';
import { HARNESS_DIR } from './version.js';

export interface RateLimitInfo { status: string; resetsAt?: number; rateLimitType?: string; utilization?: number }
export interface UsageWindow { window: string; utilization: number; resetsAt: number; status: string }

const toPercent = (u: number) => Number.isFinite(u) ? Math.max(0, Math.min(100, Math.round(u * 100))) : 0;
const toSecs = (t: number) => Number.isFinite(t) ? Math.max(0, Math.floor(t)) : 0;

export class Reporter {
  private usage = new Map<string, Map<string, UsageWindow>>();
  private at = new Map<string, number>();
  private spend: unknown | null = null;
  private timers: NodeJS.Timeout[] = [];
  private started: number;
  private pier = 0;
  private pierAt: number | null = null;
  private comet = '';
  private projectsTimer: NodeJS.Timeout | null = null;

  constructor(private send: (kind: string, body: unknown) => void, private cfg: Config,
              private live: () => number,
              private opts: { machineMs?: number; projectsMs?: number; pier?: string; run?: Run;
                              now?: () => number; projectsSoonMs?: number;
                              checksConfig?: string; probeScript?: string;
                              // run with each machine report after the first
                              onTick?: () => Promise<void> } = {}) {
    this.started = this.now();
  }

  private now(): number { return this.opts.now ? this.opts.now() : Date.now(); }

  // Re-read the comet's status, and the pier's size when it is five
  // minutes old (du walks the whole pier).
  async refreshHealth(): Promise<void> {
    const run = this.opts.run ?? runFile;
    if (this.pierAt === null || this.now() - this.pierAt >= 300_000) {
      this.pierAt = this.now();
      this.pier = await pierMb(this.opts.pier ?? this.cfg.pier, run);
    }
    this.comet = await cometStatus(run);
  }

  // Run the shared local probe engine (--once) when checks.json exists on this host.
  async sendWatchdog(): Promise<void> {
    const cfgPath = this.opts.checksConfig ?? join(homedir(), '.config', 'reins', 'checks.json');
    if (!existsSync(cfgPath)) return;
    const script = this.opts.probeScript ?? resolve(HARNESS_DIR, '..', 'probe', 'reins_probe.py');
    if (!existsSync(script)) return;
    const run = this.opts.run ?? runFile;
    try {
      const { stdout } = await run('python3', [script, '--once', '--config', cfgPath], { timeout: 30_000 });
      const parsed = JSON.parse(stdout);
      if (parsed && typeof parsed === 'object' && Array.isArray(parsed.checks)) {
        this.send('watchdog', { ...parsed, role: 'host' });
      }
    } catch (err) {
      console.error(`[harness] watchdog probe failed: ${err}`);
    }
  }

  start(): void {
    void this.refreshHealth().then(() => { this.sendMachine(); void this.sendWatchdog(); });
    this.timers.push(setInterval(() => {
      void this.refreshHealth().then(() => { this.sendMachine(); void this.sendWatchdog(); });
      void this.opts.onTick?.().catch(e => console.error(`[harness] report tick: ${e}`));
    }, this.opts.machineMs ?? 60_000));
    this.timers.push(setInterval(() => this.sendProjects(), this.opts.projectsMs ?? 300_000));
    for (const t of this.timers) t.unref();
  }
  stop(): void {
    for (const t of this.timers) clearInterval(t);
    this.timers = [];
    if (this.projectsTimer) { clearTimeout(this.projectsTimer); this.projectsTimer = null; }
  }

  sendMachine(): void {
    this.send('machine', {
      ...machineReport(this.cfg.accounts.map(a => a.id), this.live()),
      pierMb: this.pier,
      uptimeS: Math.max(0, Math.floor((this.now() - this.started) / 1000)),
      comet: this.comet,
    });
  }
  async sendProjects(): Promise<void> {
    try { this.send('projects', [...await scanProjects(this.cfg.projectRoots), ...await scanHostProjects(this.cfg.projectHosts ?? [])]); }
    catch (err) { console.error(`[harness] project scan failed: ${err}`); }
  }

  // a projects report a few seconds from now: every call until then
  // shares it, so a burst of session ends scans the roots once
  projectsSoon(): void {
    if (this.projectsTimer) return;
    this.projectsTimer = setTimeout(() => {
      this.projectsTimer = null;
      void this.sendProjects();
    }, this.opts.projectsSoonMs ?? 3_000);
    this.projectsTimer.unref();
  }

  sendAll(): void {
    this.sendMachine();
    void this.sendProjects();
    for (const account of this.usage.keys()) this.sendUsage(account);
    if (this.spend) this.send('spend', this.spend);
  }

  // Every window type the SDK names is passed on as it is, to the desk,
  // which knows them (seven_day_overage_included too); only the 'overage'
  // pseudo-window (pay-as-you-go state, not a plan window) is not one.
  recordUsage(account: string, info: RateLimitInfo): void { this.recordUsages(account, [info]); }

  // Several windows from one event (a rate_limit_event's unifiedWindows, or
  // the usage call's plan windows) go to the desk as one report, not one
  // per window.
  recordUsages(account: string, infos: RateLimitInfo[]): void {
    let any = false;
    for (const info of infos) any = this.storeUsage(account, info) || any;
    if (!any) return;
    this.at.set(account, Math.floor(Date.now() / 1000));
    this.sendUsage(account);
  }

  // windows whose reset is the now + 5h guess, not one the server gave
  private guessed = new Set<string>();

  private storeUsage(account: string, info: RateLimitInfo): boolean {
    if (!info.rateLimitType || info.rateLimitType === 'overage') return false;
    const ws = this.usage.get(account) ?? new Map<string, UsageWindow>();
    const prev = ws.get(info.rateLimitType);
    const key = `${account}/${info.rateLimitType}`;
    // a reset that moved is a new window: the old one's use is not its own
    // (the usage call's resets jitter by a second; a window moves by hours).
    // A guessed reset never moved: the first real one just replaces it.
    const same = prev !== undefined && (info.resetsAt === undefined || this.guessed.has(key)
      || Math.abs(toSecs(info.resetsAt) - prev.resetsAt) < 60);
    const guess = info.resetsAt === undefined && prev === undefined;
    ws.set(info.rateLimitType, {
      window: info.rateLimitType,
      utilization: info.utilization === undefined ? (same ? prev.utilization : 0) : toPercent(info.utilization),
      // ponytail: a new window with no resetsAt gets now + 5h, the shortest window, so it is not read as expired
      resetsAt: info.resetsAt === undefined ? (prev?.resetsAt ?? Math.floor(Date.now() / 1000) + 5 * 3600) : toSecs(info.resetsAt),
      status: info.status,
    });
    if (guess) this.guessed.add(key);
    else if (info.resetsAt !== undefined) this.guessed.delete(key);
    this.usage.set(account, ws);
    return true;
  }


  setSpend(body: unknown | null): void { this.spend = body; if (body) this.send('spend', body); }

  private sendUsage(account: string): void {
    this.send('usage', { account, at: this.at.get(account) ?? 0,
                         windows: [...(this.usage.get(account)?.values() ?? [])] });
  }
}
