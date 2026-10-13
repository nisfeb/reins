// Cost guardrails for Claude sessions: optional per-session and per-day
// caps in USD and tokens (harness.json claudeCaps). Spend for the day
// (local midnight to midnight) is kept in a small state file beside the
// config, mode 600, written through a temp file and rename. Mirrors how
// Hermes enforces dailyCapUsd: a turn over a cap is refused, never killed.
import { readFileSync, renameSync, writeFileSync } from 'node:fs';

// warnPct: the early note's percent of each cap (80 unless set)
export interface Caps { perSessionUsd?: number; perDayUsd?: number; perSessionTokens?: number; perDayTokens?: number; warnPct?: number }

/** A session's own running totals, which caps it has been warned of, and whether the user overrode the caps. */
export interface SessionSpend { usd: number; tokens: number; warned: Set<string>; overridden: boolean }

interface Day { day: string; usd: number; tokens: number; warned: string[] }

const money = (n: number) => `$${n.toFixed(2)}`;
const toks = (n: number) => `${(n / 1000).toFixed(1)}k`;

export class CapTracker {
  private d: Day;
  /** Called after each turn's spend is counted (the harness re-reports its inventory). */
  onChange: () => void = () => {};

  constructor(private current: Caps, private file?: string, private now: () => Date = () => new Date()) {
    this.d = this.load();
  }

  get caps(): Caps { return this.current; }

  /** New caps from the app's harness settings: in place, the day's spend (and its file) kept. */
  setCaps(caps: Caps): void { this.current = { ...caps }; }

  get enabled(): boolean {
    const c = this.current;
    return [c.perSessionUsd, c.perDayUsd, c.perSessionTokens, c.perDayTokens].some(v => typeof v === 'number' && v > 0);
  }

  private dayKey(): string {
    const t = this.now();
    return `${t.getFullYear()}-${String(t.getMonth() + 1).padStart(2, '0')}-${String(t.getDate()).padStart(2, '0')}`;
  }

  private load(): Day {
    const fresh = { day: this.dayKey(), usd: 0, tokens: 0, warned: [] };
    if (!this.file) return fresh;
    try {
      const o = JSON.parse(readFileSync(this.file, 'utf8'));
      if (o?.day === fresh.day && typeof o.usd === 'number' && typeof o.tokens === 'number') {
        return { day: o.day, usd: o.usd, tokens: o.tokens, warned: Array.isArray(o.warned) ? o.warned : [] };
      }
    } catch { /* none yet */ }
    return fresh;
  }

  // a new day starts afresh
  private roll(): void { if (this.d.day !== this.dayKey()) this.d = { day: this.dayKey(), usd: 0, tokens: 0, warned: [] }; }

  private save(): void {
    if (!this.file) return;
    const tmp = `${this.file}.${process.pid}.tmp`;
    try {
      writeFileSync(tmp, JSON.stringify(this.d), { mode: 0o600 });
      renameSync(tmp, this.file);
    } catch (e) { console.error(`[harness] keeping Claude spend in ${this.file}: ${e}`); }
  }

  today(): { usd: number; tokens: number } { this.roll(); return { usd: this.d.usd, tokens: this.d.tokens }; }

  session(): SessionSpend { return { usd: 0, tokens: 0, warned: new Set(), overridden: false }; }

  // [scope, label, spent, cap, format] for each cap that is set
  private limits(s: SessionSpend): [string, string, number, number, (n: number) => string][] {
    const c = this.caps, out: [string, string, number, number, (n: number) => string][] = [];
    if (c.perDayUsd) out.push(['day-usd', 'the daily cap', this.d.usd, c.perDayUsd, money]);
    if (c.perSessionUsd) out.push(['session-usd', 'the session cap', s.usd, c.perSessionUsd, money]);
    if (c.perDayTokens) out.push(['day-tokens', 'the daily token cap', this.d.tokens, c.perDayTokens, toks]);
    if (c.perSessionTokens) out.push(['session-tokens', 'the session token cap', s.tokens, c.perSessionTokens, toks]);
    return out;
  }

  /** Count a turn's spend; the notes to log: each cap's warnPct (80%) and 100%, once each (daily ones once a day). */
  afterTurn(s: SessionSpend, usd: number, tokens: number): string[] {
    this.roll();
    this.d.usd += usd; this.d.tokens += tokens;
    s.usd += usd; s.tokens += tokens;
    const notes: string[] = [];
    for (const [scope, label, spent, cap, fmt] of this.limits(s)) {
      const warn = this.current.warnPct ?? 80;
      for (const pct of [warn, 100]) {
        if (spent < cap * pct / 100) continue;
        const key = `${scope}-${pct}`;
        const daily = scope.startsWith('day');
        if (daily ? this.d.warned.includes(key) : s.warned.has(key)) continue;
        if (pct === warn && spent >= cap) {   // straight past the warning: only the 100% note
          if (daily) this.d.warned.push(key); else s.warned.add(key);
          continue;
        }
        if (daily) this.d.warned.push(key); else s.warned.add(key);
        notes.push(`${pct}% of ${label} (${fmt(spent)} of ${fmt(cap)})`);
      }
    }
    // with no cap set the tally stays in memory: no write, no inventory
    // fact per turn; a cap set later still counts the day so far
    if (this.enabled) {
      this.save();
      this.onChange();
    }
    return notes;
  }

  /** Why a new turn may not start, or null: a cap reached that this session has not overridden. */
  refusal(s: SessionSpend): string | null {
    if (s.overridden) return null;
    this.roll();
    const over = this.limits(s).find(([, , spent, cap]) => spent >= cap);
    if (!over) return null;
    const [, label, spent, cap, fmt] = over;
    return `over ${label} (${fmt(spent)} of ${fmt(cap)}); send /override-cap to go on in this session`;
  }

  /** The caps and today's spend, for the machine's inventory meta. */
  snapshot(): Record<string, number | string> {
    this.roll();
    const out: Record<string, number | string> = {};
    for (const [k, v] of Object.entries(this.caps)) if (typeof v === 'number') out[k] = v;
    return { ...out, todayUsd: Math.round(this.d.usd * 1e6) / 1e6, todayTokens: this.d.tokens, day: this.d.day };
  }
}
