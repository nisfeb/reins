// Line-mode shell: opt-in per machine ("shell": true in harness.json), and
// only for a controller on the machine's own allow-list (shellControllers).
// A start must carry {"shell": true} in its opts (the app sets it, the task
// loop never does) and no task marker; the harness also refuses one from a
// desk older than SHELL_PROTOCOL (see harness.ts), as an older desk keeps
// the whole log.
//
// The shell is one persistent bash in a pseudo-terminal made by util-linux
// script(1), so no native module is needed, with a minimal environment, in
// its own systemd user scope where there is one (else its own session).
// Each turn is written to a file in a private directory and sourced with
// stdin from /dev/null, then one marker line says it is over, so nothing a
// turn holds (heredocs, open quotes, reads) can swallow the marker. Output
// goes out as {"shell": text} blocks, ANSI stripped, each at most 64 KB. A
// turn past its timeout gets a notice, never a kill. kill() ends the scope,
// the process group and every process tagged with this shell's id.
import { EventEmitter } from 'node:events';
import { spawn, execFileSync, type ChildProcess } from 'node:child_process';
import { existsSync, mkdtempSync, writeFileSync, rmSync, readdirSync, readFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { randomBytes } from 'node:crypto';
import type { Driver, DriverSession } from '../driver.js';
import type { AgentDescriptor, Image, Sid } from '../envelope.js';

export const SHELL_AGENT = 'shell';
/** The desk protocol that trims a shell session's log; older desks get no shell. */
export const SHELL_PROTOCOL = 10;
const MAX_LINE = 4000;            // bytes
const MAX_BLOCK = 64 * 1024;      // bytes of output per block
const ENV_KEYS = ['HOME', 'PATH', 'USER', 'LANG'];

/** Terminal escapes and carriage returns out, for line mode. */
export function stripAnsi(s: string): string {
  return s
    .replace(/\u001b\][^\u0007\u001b]*(\u0007|\u001b\\)/g, '')   // OSC (titles)
    .replace(/\u001b\[[0-?]*[ -/]*[@-~]/g, '')                   // CSI
    .replace(/\u001b[@-Z\\-_]/g, '')                              // other two-byte escapes
    .replace(/\r\n/g, '\n').replace(/\r/g, '');
}

/** Why a turn may not run, or null: control characters (tab and newline aside), overlong lines. */
export function turnProblem(text: string): string | null {
  if (/[\u0000-\u0008\u000b-\u001f\u007f]/.test(text)) return 'it holds control characters';
  if (text.split('\n').some(l => Buffer.byteLength(l) > MAX_LINE)) return `a line is over ${MAX_LINE} bytes`;
  return null;
}

/** A session that only says it was refused. */
export function refusedShell(detail: string): DriverSession {
  const events = new EventEmitter();
  queueMicrotask(() => events.emit('status', { status: 'failed', detail }));
  return { events, send() {}, answerPermission() {}, kill() {} };
}

// each process whose environment holds `${key}=` and passes [want]
function tagged(key: string, want: (v: string) => boolean): number[] {
  const out: number[] = [];
  let ids: string[] = [];
  try { ids = readdirSync('/proc').filter(d => /^\d+$/.test(d)); } catch { return out; }
  for (const id of ids) {
    let env: string;
    try { env = readFileSync(`/proc/${id}/environ`, 'latin1'); } catch { continue; }
    const kv = env.split('\0').find(e => e.startsWith(`${key}=`));
    if (kv !== undefined && want(kv.slice(key.length + 1))) out.push(Number(id));
  }
  return out;
}

// a pid that is surely gone: a well-formed one no process has (not a junk value)
const dead = (v: string) => {
  if (!/^[1-9]\d{0,9}$/.test(v) || Number(v) === process.pid) return false;
  try { process.kill(Number(v), 0); return false; } catch (e: any) { return e?.code === 'ESRCH'; }
};
const ID = /^[0-9a-f]{16}$/;

/** Kill the shells (and all under them) a harness that is gone left behind, and drop their turn files. */
export function reapOrphans(): void {
  const shells = new Set(tagged('REINS_SHELL', v => ID.test(v)));
  for (const p of tagged('REINS_SHELL_OWNER', dead)) {
    if (!shells.has(p)) continue;
    try { process.kill(p, 'SIGKILL'); } catch { /* gone */ }
  }
  let names: string[] = [];
  try { names = readdirSync(tmpdir()); } catch { /* none */ }
  for (const n of names) {
    const m = /^reins-shell-(\d+)-/.exec(n);
    if (m && dead(m[1])) { try { rmSync(join(tmpdir(), n), { recursive: true, force: true }); } catch { /* not ours */ } }
  }
}

// every process under [pid], from ps
function descendants(pid: number): number[] {
  let rows: string;
  try { rows = execFileSync('ps', ['-eo', 'pid=,ppid='], { encoding: 'utf8' }); } catch { return []; }
  const kids = new Map<number, number[]>();
  for (const line of rows.trim().split('\n')) {
    const [p, pp] = line.trim().split(/\s+/).map(Number);
    if (!kids.has(pp)) kids.set(pp, []);
    kids.get(pp)!.push(p);
  }
  const out: number[] = [];
  const walk = (p: number) => { for (const k of kids.get(p) ?? []) { out.push(k); walk(k); } };
  walk(pid);
  return out;
}

let scopes: boolean | null = null;
function haveScopes(): boolean {
  if (scopes === null) {
    try {
      execFileSync('systemd-run', ['--user', '--scope', '--quiet', '--collect', 'true'], { stdio: 'ignore', timeout: 5000 });
      scopes = true;
    } catch { scopes = false; }
  }
  return scopes;
}

class ShellSession implements DriverSession {
  readonly events = new EventEmitter();
  private child: ChildProcess;
  private token = randomBytes(8).toString('hex');   // the end-of-turn marker's; never in the shell's env
  private id = randomBytes(8).toString('hex');      // tags every process of this shell
  private unit: string | null;
  private dir = mkdtempSync(join(tmpdir(), `reins-shell-${process.pid}-`));   // mode 700; named for its harness, for the reaper
  private ready = false;
  private buf = '';
  private pending = '';
  private dropped = 0;
  private flushTimer: NodeJS.Timeout | null = null;
  private seq = 0;
  private running = new Map<number, NodeJS.Timeout>();
  private killed = false;
  private over = false;
  private queued: string[] = [];

  constructor(cwd: string, private timeoutS: number) {
    const env = [...ENV_KEYS.filter(k => process.env[k] !== undefined).map(k => `${k}=${process.env[k]}`),
      'TERM=dumb', 'SHELL=/bin/bash', 'HISTFILE=/dev/null',
      `REINS_SHELL=${this.id}`, `REINS_SHELL_OWNER=${process.pid}`];
    const cmd = ['env', '-i', ...env, 'script', '-qfc', 'bash --noprofile --norc', '/dev/null'];
    this.unit = haveScopes() ? `reins-shell-${this.id}` : null;
    const argv = this.unit ? ['systemd-run', '--user', '--scope', '--quiet', '--collect', `--unit=${this.unit}`, '--', ...cmd] : cmd;
    this.child = spawn(argv[0], argv.slice(1), { cwd, detached: true, stdio: ['pipe', 'pipe', 'pipe'] });
    this.child.stdout!.on('data', (d: Buffer) => this.take(d.toString('utf8')));
    this.child.stderr!.on('data', (d: Buffer) => this.take(d.toString('utf8')));
    this.child.stdin!.on('error', () => { /* the shell went first */ });
    this.child.on('exit', code => this.finish(this.killed ? 'killed' : 'done', this.killed ? '' : `shell exited ${code}`));
    this.child.on('error', e => this.finish('failed', String(e)));
    // no echo of what is typed, no prompts, then a marker: all before it is noise
    // (the marker is built by printf, so the echo of this very line does not hold it)
    this.child.stdin!.write(`stty -echo; PS1=''; PS2=''; printf '\\n__REINS_%s_%s__\\n' ${this.token} R\n`);
    queueMicrotask(() => this.events.emit('status', { status: 'running', detail: '' }));
  }

  private marker(n: number | 'R') { return `__REINS_${this.token}_${n}__`; }

  private note(note: string) { this.events.emit('output', { content: JSON.stringify({ note }) }); }

  private take(chunk: string) {
    if (this.killed) return;   // script's own goodbye is not the shell's output
    this.buf += stripAnsi(chunk);
    if (!this.ready) {
      const m = this.buf.indexOf(this.marker('R'));
      if (m < 0) return;
      this.ready = true;
      this.buf = this.buf.slice(m + this.marker('R').length).replace(/^\n/, '');
      // turns sent before the shell was ready go now, with echo off
      for (const w of this.queued.splice(0)) this.child.stdin!.write(w);
    }
    // a finished turn's marker: cut it out, close its timer
    const re = new RegExp(`\\n?__REINS_${this.token}_(\\d+)__\\n?`);
    let m: RegExpExecArray | null;
    while ((m = re.exec(this.buf))) {
      this.add(this.buf.slice(0, m.index));
      this.buf = this.buf.slice(m.index + m[0].length);
      const n = Number(m[1]);
      clearTimeout(this.running.get(n));
      this.running.delete(n);
      this.flush();
      this.events.emit('status', { status: 'running', detail: 'turn done' });
    }
    // keep back what could be the start of a marker
    const hold = this.buf.lastIndexOf('__REINS_');
    const keep = hold >= 0 && hold > this.buf.length - 60 ? this.buf.slice(hold) : '';
    this.add(this.buf.slice(0, this.buf.length - keep.length));
    this.buf = keep;
    if (!this.flushTimer) this.flushTimer = setTimeout(() => this.flush(), 100);
  }

  // into the block being gathered, up to its cap; the rest is counted, not kept
  private add(s: string) {
    if (!s) return;
    const room = MAX_BLOCK - Buffer.byteLength(this.pending);
    const b = Buffer.from(s);
    if (b.length <= room) { this.pending += s; return; }
    // cut on a character boundary
    let cut = Math.max(0, room);
    while (cut > 0 && (b[cut] & 0xc0) === 0x80) cut--;
    this.pending += b.subarray(0, cut).toString('utf8');
    this.dropped += b.length - cut;
  }

  private flush() {
    if (this.flushTimer) { clearTimeout(this.flushTimer); this.flushTimer = null; }
    if (this.over) { this.pending = ''; this.dropped = 0; return; }
    if (this.pending) this.events.emit('output', { content: JSON.stringify({ shell: this.pending }) });
    if (this.dropped) this.note(`output truncated: ${this.dropped} bytes not shown`);
    this.pending = ''; this.dropped = 0;
  }

  send(text: string, _images: Image[] = []): boolean {
    if (this.over || !text.trim()) return false;
    const why = turnProblem(text);
    if (why) { this.note(`turn refused: ${why}`); return false; }
    const n = ++this.seq;
    const file = join(this.dir, `turn-${n}.sh`);
    writeFileSync(file, `${text}\n`, { mode: 0o600 });
    this.running.set(n, setTimeout(() => {
      this.note(`turn not finished after ${this.timeoutS} s (not stopped): ${text.split('\n')[0].slice(0, 80)}`);
    }, this.timeoutS * 1000).unref());
    const w = `source '${file}' </dev/null; command rm -f '${file}'; builtin printf '\\n__REINS_%s_%s__\\n' ${this.token} ${n}\n`;
    if (this.ready) this.child.stdin!.write(w); else this.queued.push(w);
    return true;
  }

  answerPermission(): void {}

  kill(): void {
    if (this.over || this.killed) return;
    this.killed = true;
    const pid = this.child.pid;
    // the scope, the group, and every process carrying this shell's id;
    // walked again before SIGKILL, for what was started in between
    const hit = (sig: NodeJS.Signals) => {
      if (this.unit) {
        try { execFileSync('systemctl', ['--user', 'kill', `--signal=${sig}`, `${this.unit}.scope`], { stdio: 'ignore', timeout: 5000 }); } catch { /* gone */ }
      }
      if (pid) { try { process.kill(-pid, sig); } catch { /* gone */ } }
      const all = [...(pid ? descendants(pid) : []), ...tagged('REINS_SHELL', v => v === this.id)];
      for (const p of all) { try { process.kill(p, sig); } catch { /* gone */ } }
    };
    hit('SIGTERM');
    setTimeout(() => hit('SIGKILL'), 1000).unref();
    if (!pid) this.finish('killed', '');
  }

  private finish(status: 'done' | 'failed' | 'killed', detail: string) {
    if (this.over) return;
    this.flush();
    this.over = true;
    for (const t of this.running.values()) clearTimeout(t);
    try { rmSync(this.dir, { recursive: true, force: true }); } catch { /* best effort */ }
    this.events.emit('status', { status, detail });
  }
}

export class ShellDriver implements Driver {
  readonly type = SHELL_AGENT;
  private enabled = true;
  constructor(private controllers: string[]) {}
  /** The app's harness settings: off refuses new shells (running ones go on); on again needs no restart. */
  setEnabled(on: boolean): void { this.enabled = on; }
  setControllers(controllers: string[]): void { this.controllers = [...controllers]; }
  discover(): Promise<AgentDescriptor[]> {
    if (!this.enabled) return Promise.resolve([]);
    return Promise.resolve([{ id: SHELL_AGENT, type: SHELL_AGENT, name: 'Shell', meta: JSON.stringify({ shell: true }) }]);
  }
  start(sid: Sid, _agentId: string, cwd: string, opts: string): DriverSession {
    if (!this.enabled) return refusedShell('shell refused: the shell is turned off on this machine');
    if (!this.controllers.length) return refusedShell('shell refused: no shellControllers in harness.json');
    if (!this.controllers.includes(sid.controller)) {
      return refusedShell(`shell refused: ${sid.controller} may not open a shell here (shellControllers)`);
    }
    let o: any = {};
    try { o = JSON.parse(opts); } catch { /* none */ }
    if (!o || typeof o !== 'object' || o.shell !== true) return refusedShell('shell refused: not asked for as a shell');
    if ('task' in o) return refusedShell('shell refused: a task may not open a shell');
    if (!cwd || !existsSync(cwd)) return refusedShell(`shell refused: no such directory ${cwd}`);
    const t = Number(o.timeoutS);
    // at most a day: past 2^31 ms a timer fires at once
    return new ShellSession(cwd, Number.isFinite(t) && t > 0 ? Math.min(t, 86_400) : 60);
  }
}
