// Sends report events: machine every 60 s, projects every 5 min, usage as
// sessions see rate-limit events, spend when the spend tracker says so.
import type { Config } from './config.js';
import { machineReport, scanProjects } from './reports.js';

export interface RateLimitInfo { status: string; resetsAt?: number; rateLimitType?: string; utilization?: number }
export interface UsageWindow { window: string; utilization: number; resetsAt: number; status: string }

const toPercent = (u: number) => Math.max(0, Math.min(100, Math.round(u * 100)));

export class Reporter {
  private usage = new Map<string, Map<string, UsageWindow>>();
  private at = new Map<string, number>();
  private spend: unknown | null = null;
  private timers: NodeJS.Timeout[] = [];

  constructor(private send: (kind: string, body: unknown) => void, private cfg: Config,
              private live: () => number,
              private opts: { machineMs?: number; projectsMs?: number } = {}) {}

  start(): void {
    this.timers.push(setInterval(() => this.sendMachine(), this.opts.machineMs ?? 60_000));
    this.timers.push(setInterval(() => this.sendProjects(), this.opts.projectsMs ?? 300_000));
    for (const t of this.timers) t.unref();
  }
  stop(): void { for (const t of this.timers) clearInterval(t); this.timers = []; }

  sendMachine(): void {
    this.send('machine', machineReport(this.cfg.accounts.map(a => a.id), this.live()));
  }
  sendProjects(): void { this.send('projects', scanProjects(this.cfg.projectRoots)); }

  sendAll(): void {
    this.sendMachine();
    this.sendProjects();
    for (const account of this.usage.keys()) this.sendUsage(account);
    if (this.spend) this.send('spend', this.spend);
  }

  recordUsage(account: string, info: RateLimitInfo): void {
    if (!info.rateLimitType || info.rateLimitType === 'overage') return;
    const ws = this.usage.get(account) ?? new Map<string, UsageWindow>();
    ws.set(info.rateLimitType, {
      window: info.rateLimitType,
      utilization: toPercent(info.utilization ?? 0),
      resetsAt: Math.floor(info.resetsAt ?? 0),
      status: info.status,
    });
    this.usage.set(account, ws);
    this.at.set(account, Math.floor(Date.now() / 1000));
    this.sendUsage(account);
  }

  setSpend(body: unknown | null): void { this.spend = body; if (body) this.send('spend', body); }

  private sendUsage(account: string): void {
    this.send('usage', { account, at: this.at.get(account) ?? 0,
                         windows: [...(this.usage.get(account)?.values() ?? [])] });
  }
}
