// OpenRouter spend for today, from GET /api/v1/key. Money leaves the harness
// as integer cents. A start is refused over the cap, with no key, or when
// the last good read is older than maxAgeMs.
import { readFileSync, writeFileSync, mkdirSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { homedir } from 'node:os';

const cents = (usd: number) => Math.max(0, Math.round(usd * 100));

export class SpendTracker {
  private today: number | null = null;
  private remaining: number | null = null;
  private readAt = 0;
  private lastFailed = false;
  private baseUrl: string; private stateFile: string; private maxAgeMs: number; private now: () => Date;

  constructor(private key: string, private capUsd: number,
              opts: { baseUrl?: string; stateFile?: string; maxAgeMs?: number; now?: () => Date } = {}) {
    this.baseUrl = opts.baseUrl ?? 'https://openrouter.ai';
    this.stateFile = opts.stateFile ?? join(homedir(), '.config', 'reins', 'spend.json');
    this.maxAgeMs = opts.maxAgeMs ?? 15 * 60_000;
    this.now = opts.now ?? (() => new Date());
  }

  private day(): string {
    const d = this.now();
    return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;
  }

  async refresh(): Promise<void> {
    if (!this.key) return;
    try {
      const res = await fetch(`${this.baseUrl}/api/v1/key`, { headers: { authorization: `Bearer ${this.key}` } });
      if (!res.ok) throw new Error(`HTTP ${res.status}`);
      const data = (await res.json() as any).data;
      const usage = Number(data.usage);
      if (!Number.isFinite(usage)) throw new Error('no usage field');
      let st: { day?: string; base?: number } = {};
      try { st = JSON.parse(readFileSync(this.stateFile, 'utf8')); } catch { /* first read */ }
      if (st.day !== this.day() || typeof st.base !== 'number') {
        st = { day: this.day(), base: usage };
        mkdirSync(dirname(this.stateFile), { recursive: true });
        writeFileSync(this.stateFile, JSON.stringify(st), { mode: 0o600 });
      }
      this.today = usage - st.base!;
      this.remaining = typeof data.limit_remaining === 'number' ? data.limit_remaining : null;
      this.readAt = this.now().getTime();
      this.lastFailed = false;
    } catch (e) {
      this.lastFailed = true;
      console.error(`[harness] openrouter spend read failed: ${e}`);
    }
  }

  body() {
    if (this.today === null) return null;
    return { todayUsd: cents(this.today), capUsd: cents(this.capUsd),
             limitRemainingUsd: this.remaining === null ? null : cents(this.remaining) };
  }

  check(): string | null {
    if (!this.key) return 'set hermes.openrouterKey in ~/.config/reins/harness.json';
    if (this.today === null || this.lastFailed || this.now().getTime() - this.readAt > this.maxAgeMs)
      return 'OpenRouter spend is stale (last read failed); not starting';
    if (this.today >= this.capUsd) return `over daily cap ($${this.capUsd.toFixed(2)})`;
    return null;
  }
}
