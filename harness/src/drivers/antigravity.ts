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
import { homedir, tmpdir } from 'node:os';
import { basename, resolve } from 'node:path';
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
 * mode approves every command itself, even `rm -rf ~` and a force push,
 * and asks about every MCP call, which its reviewer has no rule for. So
 * reins auto runs agy in accept-edits (edits approved, every command
 * asked) and decides here, as Claude's auto mode does: an MCP call, a
 * command, or anything agy escalated only for want of a rule is allowed,
 * except a risky command (see riskyCommand), a sensitive file (see
 * sensitivePath), and what agy escalated for a reason of its own. A
 * read or edit outside the workspace counts as for want of a rule.
 * The rest come to the user, and every other mode asks as before.
 */
export function agyAutoAllows(call: any, meta: any, mode: string | null, dir = process.cwd()): boolean {
  if (mode !== 'auto') return false;
  if (call?.name === 'call_mcp_tool') return true;
  const review = meta?.antigravity?.autoReview;
  // a read or an edit outside the workspace: agy grants none by default
  // (trigger default_grant), so a session in /tmp asked about every file
  // in the project it worked on. Allowed, except a sensitive path.
  const path = call?.rawInput?.Path ?? call?.rawInput?.AbsolutePath ?? call?.rawInput?.TargetFile;
  const named = typeof path === 'string' && path !== '';
  if (review?.decision === 'escalated' && review?.trigger?.type === 'default_grant') return named && !sensitivePath(path, dir);
  if (review?.decision === 'escalated' && review?.trigger?.type !== 'default_fallback') return false;
  if (call?.name === 'run_command') return !riskyCommand(String(call?.rawInput?.CommandLine ?? ''), dir);
  if (named && sensitivePath(path, dir)) return false;
  return review?.decision === 'escalated';
}

// system directories, and the files in home that hold keys or run at login
const SENSITIVE_ROOTS = ['/etc', '/usr', '/boot', '/bin', '/sbin', '/lib', '/lib64', '/var', '/sys', '/proc', '/root', '/dev'];
const SENSITIVE_HOME = ['.ssh', '.gnupg', '.aws', '.netrc', '.git-credentials', '.config/systemd', '.config/autostart',
  '.bashrc', '.bash_profile', '.profile', '.zshrc', '.zprofile', '.zshenv', '.gitconfig', '.local/bin'];

/** A file agy should still ask about in auto: a system directory, or a key or login file in home. */
export function sensitivePath(path: string, dir = process.cwd()): boolean {
  const p = resolve(dir, unquote(path));
  const under = (root: string) => p === root || p.startsWith(root + '/');
  if (SENSITIVE_ROOTS.some(under)) return true;
  return SENSITIVE_HOME.some(f => under(resolve(homedir(), f)));
}

// commands that end or take over the machine, whatever their arguments
const RISKY_ANYHOW = new Set(['dd', 'shutdown', 'reboot', 'poweroff', 'halt',
  'pkill', 'killall', 'mkfs']);
// words that run the next word as the command
const PREFIXES = new Set(['env', 'exec', 'nohup', 'time', 'command', 'builtin', 'nice', 'stdbuf', 'timeout']);
const SHELLS = new Set(['sh', 'bash', 'zsh', 'dash', 'ksh', 'fish']);
// words that run the rest as another user, and their flags that take a value
const ELEVATE: Record<string, Set<string>> = {
  sudo: new Set(['-u', '-g', '-C', '-D', '-h', '-p', '-r', '-t', '-U', '-T', '-R']),
  doas: new Set(['-u', '-C']),
  pkexec: new Set(['--user']),
};

// a command line's words past sudo, doas or pkexec and their flags
function pastElevate(w: string[]): string[] {
  while (w.length && ELEVATE[basename(w[0])]) {
    const takes = ELEVATE[basename(w[0])];
    let i = 1;
    while (i < w.length && w[i].startsWith('-')) {
      if (w[i] === '--') { i++; break; }
      i += takes.has(w[i]) ? 2 : 1;
    }
    w = w.slice(i);
  }
  return w;
}

// a word with its quotes gone and ~ or $HOME at its start made the home directory
function unquote(w: string): string {
  const s = w.replace(/^(['"])(.*)\1$/, '$2');
  return s.replace(/^(~|\$HOME|\$\{HOME\})(?=\/|$)/, homedir());
}

// the words of a command line, quotes kept together
function words(line: string): string[] {
  return line.match(/'[^']*'|"(?:[^"\\]|\\.)*"|[^\s'"]+(?:'[^']*'|"(?:[^"\\]|\\.)*"|[^\s'"]*)*/g) ?? [];
}

// short flags given together (-rf) or long ones, as a test for any of them
function hasFlag(args: string[], short: string, long: string[] = []): boolean {
  return args.some(a => (/^-[a-zA-Z]+$/.test(a) && [...short].some(c => a.includes(c))) || long.includes(a.split('=')[0]));
}

// a path, from where the command runs, that is not inside the project,
// or is the project, home or the root itself
function outside(path: string, here: string, dir: string): boolean {
  if (/\$|`/.test(path)) return true; // a variable reins cannot read
  const p = resolve(here, path);
  if (p === '/' || p === homedir() || p === dir) return true;
  return !p.startsWith(dir.endsWith('/') ? dir : dir + '/');
}

/**
 * Whether a shell command line is one auto still brings to the user: a
 * force push or a git command that throws work away; a recursive rm, chmod or chown reaching outside the project (or at it,
 * home or /); dd, mkfs, shutdown, reboot; a download piped to a shell;
 * stopping a system service; killing by name or with -9. sudo, su, doas
 * and pkexec are not risky themselves: the command they run is checked.
 * [dir] is where the command runs, followed through any cd in the line.
 */
export function riskyCommand(line: string, dir: string, here = dir): boolean {
  const root = resolve(dir);
  if (/\b(curl|wget|fetch)\b[^;&]*\|\s*(sudo\s+)?(\S*\/)?(ba|z|da|k)?sh\b/.test(line)) return true;
  here = resolve(here);
  for (const seg of line.split(/\|\||&&|[;|&\n]|\$\(|`|\(|\)/)) {
    let w = words(seg).filter(x => !/^\w+=/.test(x));
    for (let n = -1; n !== w.length;) {
      n = w.length;
      while (w.length && PREFIXES.has(w[0])) w = w.slice(1).filter((x, i) => i > 0 || !/^-/.test(x));
      w = pastElevate(w).filter((x, i) => i > 0 || !/^\w+=/.test(x));
    }
    if (!w.length) continue;
    const cmd = basename(unquote(w[0]));
    const args = w.slice(1).map(unquote);
    if (RISKY_ANYHOW.has(cmd) || cmd.startsWith('mkfs.')) return true;
    if (cmd === 'su') { // su runs a shell, or the line after -c
      const c = args.indexOf('-c');
      if (c >= 0 && args[c + 1] !== undefined && riskyCommand(args[c + 1], root, here)) return true;
      continue;
    }
    if (SHELLS.has(cmd)) {
      const c = args.indexOf('-c');
      if (c >= 0 && args[c + 1] !== undefined && riskyCommand(args[c + 1], root, here)) return true;
      continue;
    }
    if (cmd === 'cd' || cmd === 'pushd') { if (args[0]) here = resolve(here, args[0]); continue; }
    const paths = args.filter(a => !a.startsWith('-'));
    switch (cmd) {
      case 'rm':
        if (hasFlag(args, 'rR', ['--recursive']) && paths.some(p => outside(p, here, root))) return true;
        break;
      case 'chmod': case 'chown': case 'chgrp': // the first word is the mode or owner
        if (hasFlag(args, 'R', ['--recursive']) && paths.slice(1).some(p => outside(p, here, root))) return true;
        break;
      case 'kill':
        if (args.some(a => /^-(9|KILL|SIGKILL)$/.test(a)) || /-s\s+(9|KILL|SIGKILL)\b/.test(args.join(' '))) return true;
        break;
      case 'systemctl':
        if (args.some(a => /^(stop|restart|disable|mask|kill|poweroff|reboot|halt|isolate)$/.test(a))) return true;
        break;
      case 'git': {
        const sub = args.find((a, i) => !a.startsWith('-') && !['-C', '-c', '--git-dir', '--work-tree'].includes(args[i - 1] ?? ''));
        const rest = sub ? args.slice(args.indexOf(sub) + 1) : [];
        if (sub === 'push' && (hasFlag(rest, 'fd', ['--force', '--force-with-lease', '--force-if-includes', '--delete', '--mirror', '--prune'])
          || rest.some(a => /^\+|^:/.test(a)))) return true;
        if (sub === 'reset' && rest.includes('--hard')) return true;
        if (sub === 'clean' && hasFlag(rest, 'f', ['--force'])) return true;
        if (sub === 'branch' && (rest.includes('-D') || (hasFlag(rest, 'd', ['--delete']) && hasFlag(rest, 'f', ['--force'])))) return true;
        break;
      }
    }
  }
  return false;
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
      modeAs: { auto: 'accept-edits' },
    }, cwd, opts);
    s.events.on('status', (e: { detail?: string }) => { if (/^turn /.test(e?.detail ?? '')) this.refreshSoon(); });
    return s;
  }
}
