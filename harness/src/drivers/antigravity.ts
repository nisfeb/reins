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
import { withReinsSid, type Driver, type DriverSession } from '../driver.js';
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
 * and asks about every MCP call. So reins auto runs agy in accept-edits,
 * where agy asks about everything it has no rule for, and decides here
 * as Claude's auto mode does: everything runs except a risky command
 * (see riskyCommand) and a write to a sensitive file (see sensitivePath).
 * Why agy escalated does not matter: its own reviewer flags sandbox
 * bypasses, edits to Makefiles and the like, and each new reason it
 * finds would otherwise come to the user. Every other mode asks as before.
 */
export function agyAutoAllows(call: any, _meta: any, mode: string | null, dir = process.cwd()): boolean {
  if (mode !== 'auto') return false;
  if (call?.name === 'call_mcp_tool') return true;
  if (call?.name === 'run_command') return !riskyCommand(String(call?.rawInput?.CommandLine ?? ''), String(call?.rawInput?.Cwd || dir));
  const input = call?.rawInput ?? {};
  const path = input.Path ?? input.AbsolutePath ?? input.TargetFile ?? input.Target;
  const named = typeof path === 'string' && path !== '';
  if (/write|edit|delete|move|create|replace/i.test(String(call?.name ?? ''))) return named && !sensitivePath(path, dir);
  return !(named && secretPath(path, dir)); // reads: everything but keys
}

// system directories, and the files in home that hold keys or run at login
const SENSITIVE_ROOTS = ['/etc', '/usr', '/boot', '/bin', '/sbin', '/lib', '/lib64', '/var', '/sys', '/proc', '/root', '/dev'];
const SENSITIVE_HOME = ['.ssh', '.gnupg', '.aws', '.netrc', '.git-credentials', '.config/systemd', '.config/autostart',
  '.bashrc', '.bash_profile', '.profile', '.zshrc', '.zprofile', '.zshenv', '.gitconfig', '.local/bin'];

// the files in home that hold keys
const SECRET_HOME = ['.ssh', '.gnupg', '.aws', '.netrc', '.git-credentials'];

/** A file agy should still ask before reading in auto: one that holds keys. */
export function secretPath(path: string, dir = process.cwd()): boolean {
  const p = resolve(dir, unquote(path));
  return SECRET_HOME.some(f => p === resolve(homedir(), f) || p.startsWith(resolve(homedir(), f) + '/'));
}

/** A file agy should still ask about in auto: a system directory, or a key or login file in home. */
export function sensitivePath(path: string, dir = process.cwd()): boolean {
  const p = resolve(dir, unquote(path));
  const under = (root: string) => p === root || p.startsWith(root + '/');
  if (SENSITIVE_ROOTS.some(under)) return true;
  return SENSITIVE_HOME.some(f => under(resolve(homedir(), f)));
}

// commands that end or take over the machine, whatever their arguments
const RISKY_ANYHOW = new Set(['dd', 'shutdown', 'reboot', 'poweroff', 'halt', 'mkfs', 'wipefs', 'fdisk', 'sfdisk', 'parted']);
// process names too broad to kill by name: the harness and the sessions run as some of them
const BROAD = new Set(['node', 'bash', 'sh', 'zsh', 'python', 'python3', 'ssh', 'sshd', 'systemd', 'urbit', 'vere',
  'agy', 'claude', 'java', 'Xorg', 'Xwayland', 'gnome-shell', 'plasmashell', 'kwin_wayland', 'sway', 'init', 'tmux']);
// pkill's and killall's flags that take a value
const PKILL_VALUE = new Set(['-u', '-U', '-g', '-G', '-s', '-t', '-P', '-F', '--signal', '--user', '--group', '--older-than', '--younger-than', '-o', '-y']);
// systemctl verbs that change what is running, and units whose loss locks the user out or ends reins
const SYSTEMCTL_WHOLE = /^(poweroff|reboot|halt|kexec|isolate|rescue|emergency|suspend|hibernate)$/;
const SYSTEMCTL_CHANGE = /^(stop|disable|mask|kill|restart|try-restart|reload-or-restart)$/;
const SYSTEMCTL_VITAL = /^(ssh|sshd|openssh|network|networking|NetworkManager|systemd-networkd|systemd-resolved|wpa_supplicant|tailscaled|wg-quick@.*|firewalld|ufw)(\.service|\.socket)?$|^reins/;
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

// a word with its quotes and escapes gone, as the shell passes it on
function bare(w: string): string {
  let out = '';
  for (let i = 0; i < w.length; i++) {
    const c = w[i];
    if (c === "'") { const e = w.indexOf("'", i + 1); out += w.slice(i + 1, e < 0 ? w.length : e); i = e < 0 ? w.length : e; continue; }
    if (c === '"') {
      for (i++; i < w.length && w[i] !== '"'; i++) out += w[i] === '\\' && /["\\$`]/.test(w[i + 1] ?? '') ? w[++i] : w[i];
      continue;
    }
    if (c === '\\') { out += w[++i] ?? ''; continue; }
    out += c;
  }
  return out;
}

// a word with its quotes gone and ~ or $HOME at its start made the home directory
function unquote(w: string): string {
  return bare(w).replace(/^(~|\$HOME|\$\{HOME\})(?=\/|$)/, homedir());
}

const REDIRECT = /^\d*(>>?|<<?<?-?|>&|<&|&>>?)$/;
const REDIRECT_JOINED = /^\d*(>>?|<<?<?-?|>&|<&|&>>?)./;

// the words of a command line, quotes and substitutions kept together, redirections left out
function words(line: string): string[] {
  const all: string[] = [];
  let cur = '';
  for (let i = 0; i < line.length; i++) {
    const c = line[i];
    if (/\s/.test(c)) { if (cur) all.push(cur); cur = ''; continue; }
    if (c === '\\') { cur += c + (line[i + 1] ?? ''); i++; continue; }
    if (c === "'") { const e = line.indexOf("'", i + 1); const j = e < 0 ? line.length : e + 1; cur += line.slice(i, j); i = j - 1; continue; }
    if (c === '"') {
      let j = i + 1;
      while (j < line.length && line[j] !== '"') j += line[j] === '\\' ? 2 : 1;
      cur += line.slice(i, j + 1); i = j; continue;
    }
    if ((c === '$' && line[i + 1] === '(') || c === '`') { const [, next] = substitution(line, i); cur += line.slice(i, next); i = next - 1; continue; }
    cur += c;
  }
  if (cur) all.push(cur);
  const out: string[] = [];
  for (let i = 0; i < all.length; i++) {
    if (REDIRECT.test(all[i])) { i++; continue; } // `> file`: the file goes too
    if (REDIRECT_JOINED.test(all[i])) continue; // `2>/dev/null`
    out.push(all[i]);
  }
  return out;
}

// where a substitution that opens at [i] ($( or `) ends, and what it runs
function substitution(line: string, i: number): [string, number] {
  if (line[i] === '`') {
    const e = line.indexOf('`', i + 1);
    return e < 0 ? [line.slice(i + 1), line.length] : [line.slice(i + 1, e), e + 1];
  }
  let depth = 0;
  for (let j = i + 1; j < line.length; j++) {
    if (line[j] === '(') depth++;
    else if (line[j] === ')' && --depth === 0) return [line.slice(i + 2, j), j + 1];
  }
  return [line.slice(i + 2), line.length];
}

// one simple command, and the here-document fed to it
interface Seg { text: string; doc?: string }

/**
 * A command line cut into simple commands at ; | & && || newlines and
 * parentheses, outside quotes, with comments dropped and here-documents
 * kept with the command they feed. What runs inside double quotes,
 * $(...) or `...`, comes back in [runs] to be checked on its own, and
 * [plain] is the line without its quoted words and here-documents.
 */
function commands(line: string): { segs: Seg[]; runs: string[]; plain: string } {
  let plain = '';
  const segs: Seg[] = [];
  const runs: string[] = [];
  const docs: { tag: string; dash: boolean; seg: number }[] = [];
  let cur = '';
  let q = '';
  const end = () => { segs.push({ text: cur }); cur = ''; };
  for (let i = 0; i < line.length; i++) {
    const c = line[i];
    if (q === "'") { cur += c; if (c === "'") q = ''; continue; }
    if (q === '"') {
      if (c === '\\') { cur += c + (line[i + 1] ?? ''); i++; continue; }
      if (c === '`' || (c === '$' && line[i + 1] === '(')) {
        const [inner, next] = substitution(line, i);
        runs.push(inner);
        cur += line.slice(i, next);
        i = next - 1;
        continue;
      }
      cur += c;
      if (c === '"') q = '';
      continue;
    }
    if (c === '\\') { cur += line[i + 1] === '\n' ? ' ' : c + (line[i + 1] ?? ''); i++; continue; }
    if (c === "'" || c === '"') { q = c; cur += c; plain += ' Q '; continue; }
    if (c === '#' && /(^|\s)$/.test(cur)) { while (i + 1 < line.length && line[i + 1] !== '\n') i++; continue; }
    if (c === '<' && line[i + 1] === '<' && line[i + 2] !== '<') {
      const m = /^<<(-?)\s*(['"]?)([\w.-]+)\2/.exec(line.slice(i));
      if (m) { docs.push({ tag: m[3], dash: m[1] === '-', seg: segs.length }); cur += ' ' + m[0] + ' '; i += m[0].length - 1; continue; }
    }
    if (c === '\n' && docs.length) {
      end();
      let j = i + 1;
      for (const d of docs.splice(0)) { // the bodies follow the line, one after another
        const body: string[] = [];
        while (j < line.length) {
          const e = line.indexOf('\n', j);
          const l = line.slice(j, e < 0 ? line.length : e);
          j = e < 0 ? line.length : e + 1;
          if ((d.dash ? l.replace(/^\t+/, '') : l) === d.tag) break;
          body.push(l);
        }
        if (segs[d.seg]) segs[d.seg].doc = body.join('\n');
      }
      i = j - 1;
      continue;
    }
    if ((c === '$' && line[i + 1] === '(' && line[i + 2] !== '(') || c === '`') {
      const [inner, next] = substitution(line, i);
      runs.push(inner);
      cur += line.slice(i, next);
      plain += ' S ';
      i = next - 1;
      continue;
    }
    plain += c;
    if (/[;|&\n()]/.test(c)) { end(); continue; }
    cur += c;
  }
  end();
  return { segs: segs.filter(s => s.text.trim()), runs, plain };
}

// short flags given together (-rf) or long ones, as a test for any of them
function hasFlag(args: string[], short: string, long: string[] = []): boolean {
  return args.some(a => (/^-[a-zA-Z]+$/.test(a) && [...short].some(c => a.includes(c))) || long.includes(a.split('=')[0]));
}

// where a command runs, and what the line set before it
interface Scene {
  root: string; // the project, or '' on another machine over ssh
  here: string;
  vars: Map<string, string[]>;
}

// a word with the variables the line set filled in, once for each value they may take
function expand(w: string, vars: Map<string, string[]>): string[] {
  let outs = [''];
  let rest = w;
  for (let m; (m = /\$\{(\w+)\}|\$(\w+)/.exec(rest));) {
    const pre = rest.slice(0, m.index);
    const vals = vars.get(m[1] ?? m[2]) ?? [m[0]];
    outs = outs.flatMap(o => vals.map(v => o + pre + v)).slice(0, 200);
    rest = rest.slice(m.index + m[0].length);
  }
  return outs.map(o => o + rest);
}

// what an assignment's value may be: mktemp makes a temporary path; other substitutions stay unknown
function valueOf(v: string, vars: Map<string, string[]>): string[] | null {
  if (/^"?\$\(\s*mktemp\b[^)]*\)"?$/.test(v)) return /\s-p\s|--tmpdir=(?!\/tmp)/.test(v) ? null : ['/tmp/mktemp.X'];
  if (!v) return null;
  return expand(bare(v.replace(/\$\((?:[^()]|\([^()]*\))*\)|`[^`]*`/g, '$SUB')), vars); // a substitution stays unknown
}

const TEMP = ['/tmp', '/var/tmp', '/dev/shm'];
const MOUNTS = ['/mnt', '/media', '/run/media'];

/**
 * A path a recursive rm, chmod or chown should not reach unasked: the
 * root, a top level directory, a system directory other than the
 * temporary ones, a mount point, a home or anything up to two levels
 * into one (unless inside the project), a key or login file, or the
 * project itself or a directory holding it. A variable reins cannot read counts when it could leave
 * the path empty or the root (`"$X"`, `$X/`, `$X/*`); with more after it
 * (`$S/build`) it does not. The same rules hold on another machine over
 * ssh, with its own home standing in for this one.
 */
function dangerous(path: string, s: Scene): boolean {
  path = path.replace(/\$\((?:[^()]|\([^()]*\))*\)|`[^`]*`/g, '$SUB'); // a substitution reads as an unknown variable
  let p = path.replace(/\/\*$|\/\.\*$/, '/') || '/';
  if (p === '*' || p === '.*') p = '.';
  if (/\$/.test(p)) {
    if (/^\$\{?\w+\}?\/*$/.test(p)) return true; // "$X" alone
    if (!/^[^$]*\/\$\{?\w+\}?\/*$/.test(p)) return false; // $S/build: something follows
    const before = resolve(s.here, p.replace(/\$\{?\w+\}?\/*$/, '') || '/'); // /tmp/$x: as if $x were empty
    return !TEMP.includes(before) && dangerous(before, s);
  }
  p = resolve(s.here, p);
  if (p === '/' || p.split('/').length <= 2) return true;
  if (TEMP.some(t => p.startsWith(t + '/'))) return false;
  if (/^\/(home\/[^/]+|root)\/\.cache\/./.test(p) || p.startsWith(homedir() + '/.cache/')) return false;
  const project = !!s.root && s.root.split('/').length > 3 && !TEMP.includes(s.root);
  if (project && p.startsWith(s.root + '/') && !sensitivePath(p, '/')) return false; // inside the project
  if (MOUNTS.some(m => p.split('/').length <= m.split('/').length + 2 && p.startsWith(m + '/'))) return true;
  if (sensitivePath(p, '/')) return true;
  const home = /^\/(home\/[^/]+|root)/.exec(p)?.[0] ?? (p.startsWith(homedir() + '/') || p === homedir() ? homedir() : '');
  if (home && p.slice(home.length).split('/').length <= 3) return true; // ~, ~/a, ~/a/b
  if (project && (s.root === p || s.root.startsWith(p + '/'))) return true;
  return false;
}

// ssh's flags that take a value
const SSH_VALUE = new Set([...'bcDEeFIiJLlmOopQRSWwBP']);

// the command an ssh line runs on the other machine, or '' for a login shell
function sshCommand(args: string[]): string {
  let i = 0;
  for (; i < args.length; i++) {
    const a = args[i];
    if (a === '--') { i++; break; }
    if (!a.startsWith('-') || a === '-') break;
    if (a.length === 2 && SSH_VALUE.has(a[1])) i++;
  }
  return args.slice(i + 1).map(bare).join(' ');
}

// whether a command reads its script from standard input: a shell with no -c, or one with -s
function readsScript(line: string): boolean {
  const w = pastElevate(words(line).filter(x => !/^\w+=/.test(x)));
  return !!w.length && SHELLS.has(basename(w[0])) && (!w.includes('-c') || w.includes('-s'));
}

/**
 * Whether a shell command line is one auto still brings to the user,
 * as Claude's auto mode would: a force push or deleting a remote branch,
 * git reset --hard or clean -f; a recursive rm, chmod or chown reaching
 * something that matters to the whole machine (see dangerous); dd, mkfs,
 * shutdown, reboot; a download piped to a shell; killing every process,
 * or by a name as broad as node or bash; systemctl powering off, or
 * stopping ssh, networking or reins. sudo, su, doas and pkexec are not
 * risky themselves: the command they run is checked. So is what a shell
 * runs with -c or from a here-document, and what ssh runs on the other
 * machine. [dir] is where the command runs, followed through any cd.
 */
export function riskyCommand(line: string, dir: string, here = dir): boolean {
  try {
    return risky(line, { root: resolve(dir), here: resolve(here), vars: new Map() });
  } catch {
    return true; // a line reins cannot read goes to the user
  }
}

const remote = (): Scene => ({ root: '', here: homedir(), vars: new Map() });

function risky(line: string, s: Scene): boolean {
  const { segs, runs, plain } = commands(line);
  if (/\b(curl|wget|fetch)\b[^;&\n]*\|\s*(sudo\s+)?(\S*\/)?(ba|z|da|k)?sh\b/.test(plain)) return true;
  if (runs.some(r => risky(r, { ...s, vars: new Map(s.vars) }))) return true;
  for (const { text, doc } of segs) {
    let w = words(text);
    while (/^(do|then|else|elif|if|while|until|!|\{|\}|done|fi)$/.test(w[0] ?? '')) w = w.slice(1); // shell keywords
    if (/^(export|local|declare|readonly|typeset)$/.test(w[0] ?? '')) w = w.slice(1);
    for (const x of w) { // NAME=value, for the words after it
      const m = /^(\w+)=([\s\S]*)$/.exec(x);
      if (!m) break;
      const v = valueOf(m[2], s.vars);
      if (v) s.vars.set(m[1], v); else s.vars.delete(m[1]);
    }
    if (w[0] === 'for' && w[2] === 'in') { // for d in a b c: $d is each of them
      s.vars.set(w[1], w.slice(3).flatMap(x => expand(x, s.vars).map(unquote)));
      continue;
    }
    w = w.filter(x => !/^\w+=/.test(x));
    for (let n = -1; n !== w.length;) {
      n = w.length;
      while (w.length && PREFIXES.has(w[0])) w = w.slice(1).filter((x, i) => i > 0 || !/^-/.test(x));
      w = pastElevate(w).filter((x, i) => i > 0 || !/^\w+=/.test(x));
    }
    if (!w.length) continue;
    const cmd = basename(unquote(w[0]));
    const args = w.slice(1).flatMap(x => expand(x, s.vars).map(unquote));
    if (RISKY_ANYHOW.has(cmd) || cmd.startsWith('mkfs.')) return true;
    if (cmd === 'ssh') {
      const run = sshCommand(w.slice(1));
      if (run && risky(run, remote())) return true;
      if (doc !== undefined && (!run || readsScript(run)) && risky(doc, remote())) return true;
      continue;
    }
    if (cmd === 'su' || SHELLS.has(cmd)) { // su runs a shell, or the line after -c
      const c = args.indexOf('-c');
      if (c >= 0 && w[c + 2] !== undefined && risky(bare(w[c + 2]), { ...s, vars: new Map(s.vars) })) return true;
      if (doc !== undefined && c < 0 && risky(doc, { ...s, vars: new Map(s.vars) })) return true;
      continue;
    }
    if (cmd === 'cd' || cmd === 'pushd') { if (args[0]) s.here = resolve(s.here, args[0]); continue; }
    const paths = args.filter(a => !a.startsWith('-'));
    switch (cmd) {
      case 'rm':
        if (hasFlag(args, 'rR', ['--recursive']) && paths.some(p => dangerous(p, s))) return true;
        break;
      case 'chmod': case 'chown': case 'chgrp': // the first word is the mode or owner
        if (hasFlag(args, 'R', ['--recursive']) && paths.slice(1).some(p => dangerous(p, s))) return true;
        break;
      case 'kill': // -1 as a target, not as the signal: every process the user may signal
        if (args.some((a, i) => a === '-1' && i > 0 && !['-s', '-n'].includes(args[i - 1]))) return true;
        break;
      case 'pkill': case 'killall': {
        const targets: string[] = [];
        for (let i = 0; i < args.length; i++) {
          if (PKILL_VALUE.has(args[i])) { i++; continue; }
          if (!args[i].startsWith('-')) targets.push(args[i]);
        }
        const picks = args.some(a => ['-P', '-g', '-G', '-s', '-t', '-F'].includes(a)); // by parent, group, session...
        if (!targets.length && !picks) return true; // everything a user runs, or every process
        if (targets.some(t => BROAD.has(t) || BROAD.has(basename(t)))) return true;
        break;
      }
      case 'systemctl': {
        const verb = paths.find(a => SYSTEMCTL_WHOLE.test(a) || SYSTEMCTL_CHANGE.test(a)) ?? '';
        if (SYSTEMCTL_WHOLE.test(verb)) return true;
        if (verb && paths.slice(paths.indexOf(verb) + 1).some(u => SYSTEMCTL_VITAL.test(u))) return true;
        break;
      }
      case 'git': {
        const sub = args.find((a, i) => !a.startsWith('-') && !['-C', '-c', '--git-dir', '--work-tree'].includes(args[i - 1] ?? ''));
        const rest = sub ? args.slice(args.indexOf(sub) + 1) : [];
        if (sub === 'push' && (hasFlag(rest, 'fd', ['--force', '--force-with-lease', '--force-if-includes', '--delete', '--mirror', '--prune'])
          || rest.some(a => /^\+|^:/.test(a)))) return true;
        if (sub === 'reset' && rest.includes('--hard')) return true;
        if (sub === 'clean' && hasFlag(rest, 'f', ['--force'])) return true;
        break;
      }
    }
  }
  return false;
}

/**
 * agy's schedule tool, a timer it sets while a background command runs: the
 * call stays open until it fires, and the session says nothing meanwhile.
 * The note says how long, and until when on this machine's clock.
 */
export function agyWaitNote(u: any, now: number): string | null {
  const secs = Number(u?.rawInput?.DurationSeconds);
  if (!/schedule/i.test(String(u?.title ?? '')) || !Number.isFinite(secs) || secs <= 0) return null;
  const long = secs < 90 ? `${Math.round(secs)} s` : `${Math.round(secs / 60)} min`;
  const at = new Date(now + secs * 1000);
  const hm = `${at.getHours()}:${String(at.getMinutes()).padStart(2, '0')}`;
  return `waiting on a ${long} timer, until ${hm}`;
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

  start(sid: Sid, _agentId: string, cwd: string, opts: string): DriverSession {
    const s = new RichAcpSession({
      name: 'agy', bin: this.bin, args: this.args, rich: true,
      signIn: 'Antigravity is not signed in on this machine: run `agy acp --login` there once',
      autoAllow: agyAutoAllows,
      modeAs: { auto: 'accept-edits' },
      waitNote: agyWaitNote,
      // agy ends a running prompt when a new one comes (captured, 1.5.25)
      overlaps: true,
    }, cwd, withReinsSid(opts, sid.key));
    s.events.on('status', (e: { detail?: string }) => { if (/^turn /.test(e?.detail ?? '')) this.refreshSoon(); });
    return s;
  }
}
