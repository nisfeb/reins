// Antigravity driver: Google's agent harness, run unmodified as its own CLI
// in ACP mode (`agy acp`), signed in with its own cached login. Its terms
// allow exactly this ("wrapping it with a third-party UI (e.g., via agent
// client protocol)"); reins never reads or reuses its credentials. A rich
// ACP session (acp.ts): tool calls in full, modes, models, interrupt.
//
// Its quota, for the app's Accounts panel, is asked of the CLI itself:
// `agy -p /usage --output-format json`, its own built-in command, which
// answers from Google's quota service without a model turn. It rides the
// agent's inventory meta as {signedIn, usage: {at, windows}}, so no desk
// or wire change carries it.
import { execFile } from 'node:child_process';
import { tmpdir } from 'node:os';
import type { Driver, DriverSession } from '../driver.js';
import type { AgentDescriptor, Sid } from '../envelope.js';
import { RichAcpSession } from './acp.js';

export const ANTIGRAVITY_AGENT = 'antigravity';

/**
 * One quota window as the app shows it: [group] is agy's own name for the
 * models that share it ("Gemini Models"), [kind] its length ("5h",
 * "weekly"), [util] the percent used, [resets] unix seconds (0 when the
 * window has not started), [status] as the app colours Claude's.
 */
export interface AgyWindow { window: string; group: string; kind: string; util: number; resets: number; status: string }
export interface AgyUsage { at: number; windows: AgyWindow[] }

/** What a /usage run told: its windows, signed out, or an answer that was not the command's. */
export type AgyUsageResult =
  | { kind: 'usage'; usage: AgyUsage }
  | { kind: 'signed-out' }
  | { kind: 'not-a-command' }
  | { kind: 'failed'; why: string };

const status = (util: number) => util >= 100 ? 'rejected' : util >= 80 ? 'allowed-warning' : 'allowed';

/**
 * Reads `agy -p /usage --output-format json`'s output. An answer with no
 * `command` of name usage came from the model (a CLI that lost the
 * command would take "/usage" as a prompt): not-a-command, so the caller
 * stops asking rather than spend a turn every time.
 */
const SIGNED_OUT = /please sign in|not (signed|logged) in|unauthenticated|--login/i;

export function parseAgyUsage(stdout: string, stderr = '', now = Date.now()): AgyUsageResult {
  let o: any = null;
  try { o = JSON.parse(stdout); } catch { /* not JSON: an error printed as text */ }
  if (o?.command?.name !== 'usage') {
    // a real turn (the model answered "/usage") turns the checks off,
    // first: its reply may well mention signing in
    if (o && Number(o.num_turns) > 0) return { kind: 'not-a-command' };
    const said = `${stderr}\n${o ? `${o.response ?? ''} ${o.error ?? ''}` : stdout}`;
    if (SIGNED_OUT.test(said)) return { kind: 'signed-out' };
    return { kind: 'failed', why: said.trim().slice(0, 200) || 'no output' };
  }
  const windows: AgyWindow[] = [];
  for (const g of Array.isArray(o.command.data?.groups) ? o.command.data.groups : []) {
    for (const b of Array.isArray(g?.buckets) ? g.buckets : []) {
      if (typeof b?.id !== 'string' || typeof b.remaining_fraction !== 'number') continue;
      // floored: 100% (rejected) only when nothing at all is left
      const util = Math.max(0, Math.min(100, Math.floor((1 - b.remaining_fraction) * 100)));
      const t = Date.parse(b.reset_time ?? '');
      // an untouched window says 1970: it has no reset yet
      const resets = Number.isFinite(t) && t > 0 ? Math.floor(t / 1000) : 0;
      windows.push({ window: b.id, group: String(g.name ?? ''), kind: String(b.window ?? ''), util, resets, status: status(util) });
    }
  }
  return { kind: 'usage', usage: { at: Math.floor(now / 1000), windows } };
}

export type Run = (bin: string, args: string[], cwd: string) => Promise<{ stdout: string; stderr: string }>;
const run: Run = (bin, args, cwd) => new Promise(resolve => {
  execFile(bin, args, { cwd, timeout: 60_000, maxBuffer: 1 << 20 }, (err, stdout, stderr) =>
    resolve({ stdout: String(stdout ?? ''), stderr: String(stderr ?? '') + (err && !stdout ? String(err.message) : '') }));
});

/**
 * In auto mode, what reins allows for agy without asking. agy's own auto
 * mode approves edits and commands itself, even `rm -rf` and a force push,
 * but asks about every MCP call: its reviewer has no rule for them and
 * falls back to asking (autoReview trigger "default_fallback"). That is
 * no judgment of risk, and a session asked for each lattice call its
 * system prompt requires is a session that never runs unattended. So in
 * auto, an MCP call, or anything agy escalated only for want of a rule,
 * is allowed. What agy escalates for a reason of its own still comes to
 * the user, and every other mode asks as before.
 */
export function agyAutoAllows(call: any, meta: any, mode: string | null): boolean {
  if (mode !== 'auto') return false;
  if (call?.name === 'call_mcp_tool') return true;
  const review = meta?.antigravity?.autoReview;
  return review?.decision === 'escalated' && review?.trigger?.type === 'default_fallback';
}

export class AntigravityDriver implements Driver {
  readonly type = ANTIGRAVITY_AGENT;
  /** Called when what the meta says changed, so the inventory goes out again. */
  onChange: () => void = () => {};
  /** How long after a turn its quota is asked for. */
  refreshDelayMs = 20_000;
  private signedIn: boolean | null = null;
  private usage: AgyUsage | null = null;
  private stopped = false;
  private checking: Promise<boolean> | null = null;
  private soon: NodeJS.Timeout | null = null;

  constructor(private bin: string, private args: string[] = ['acp'], private runner: Run = run) {}

  discover(): Promise<AgentDescriptor[]> {
    const meta: Record<string, unknown> = {};
    if (this.signedIn !== null) meta.signedIn = this.signedIn;
    if (this.usage) meta.usage = this.usage;
    return Promise.resolve([{ id: ANTIGRAVITY_AGENT, type: ANTIGRAVITY_AGENT, name: 'Antigravity (Gemini)', meta: JSON.stringify(meta) }]);
  }

  /**
   * Asks the CLI for its quota; true when the meta changed. One at a time.
   * After an answer that was not the command's, never again in this run.
   */
  refreshUsage(): Promise<boolean> {
    if (this.stopped) return Promise.resolve(false);
    this.checking ??= this.check().finally(() => { this.checking = null; });
    return this.checking;
  }

  private async check(): Promise<boolean> {
    const before = JSON.stringify([this.signedIn, this.usage?.windows]);
    const { stdout, stderr } = await this.runner(this.bin, ['-p', '/usage', '--output-format', 'json'], tmpdir());
    const r = parseAgyUsage(stdout, stderr);
    if (r.kind === 'usage') { this.signedIn = true; this.usage = r.usage; }
    else if (r.kind === 'signed-out') { this.signedIn = false; this.usage = null; }
    else if (r.kind === 'not-a-command') {
      this.stopped = true;
      console.error('antigravity: agy no longer answers /usage as a command; quota checks are off until the harness restarts');
    } else console.error(`antigravity: /usage failed: ${r.why}`);
    // a fresh `at` alone is a change: the app marks old figures as stale
    return r.kind === 'usage' || JSON.stringify([this.signedIn, this.usage?.windows]) !== before;
  }

  /** A refresh shortly after a turn, once however many end together. */
  private refreshSoon(): void {
    if (this.soon) return;
    this.soon = setTimeout(() => {
      this.soon = null;
      void this.refreshUsage().then(changed => { if (changed) this.onChange(); }, () => {});
    }, this.refreshDelayMs);
    this.soon.unref?.();
  }

  start(_sid: Sid, _agentId: string, cwd: string, opts: string): DriverSession {
    const s = new RichAcpSession({
      name: 'agy', bin: this.bin, args: this.args, rich: true,
      signIn: 'Antigravity is not signed in on this machine: run `agy acp --login` there once',
      autoAllow: agyAutoAllows,
    }, cwd, opts);
    s.events.on('status', (e: { detail?: string }) => { if (/^turn /.test(e?.detail ?? '')) this.refreshSoon(); });
    return s;
  }
}
