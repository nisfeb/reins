// Line-mode shell: opt-in per machine ("shell": true in harness.json), and
// only for a controller on the machine's own allow-list (shellControllers).
// Each turn is one line for a persistent bash in a pseudo-terminal, made by
// util-linux script(1), so no native module is needed. Output goes out as
// {"shell": text} blocks, ANSI stripped; a command running past its timeout
// gets a notice, never a kill; kill() ends the shell and everything under it.
// The ship keeps only the tail of a shell session's log (see the desk).
import { EventEmitter } from 'node:events';
import { spawn, execFileSync, type ChildProcess } from 'node:child_process';
import { existsSync } from 'node:fs';
import { randomBytes } from 'node:crypto';
import type { Driver, DriverSession } from '../driver.js';
import type { AgentDescriptor, Image, Sid } from '../envelope.js';

export const SHELL_AGENT = 'shell';

/** Terminal escapes and carriage returns out, for line mode. */
export function stripAnsi(s: string): string {
  return s
    .replace(/\u001b\][^\u0007\u001b]*(\u0007|\u001b\\)/g, '')   // OSC (titles)
    .replace(/\u001b\[[0-?]*[ -/]*[@-~]/g, '')                   // CSI
    .replace(/\u001b[@-Z\\-_]/g, '')                              // other two-byte escapes
    .replace(/\r\n/g, '\n').replace(/\r/g, '');
}

class Refused implements DriverSession {
  readonly events = new EventEmitter();
  constructor(detail: string) {
    queueMicrotask(() => this.events.emit('status', { status: 'failed', detail }));
  }
  send(): void {}
  answerPermission(): void {}
  kill(): void {}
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

class ShellSession implements DriverSession {
  readonly events = new EventEmitter();
  private child: ChildProcess;
  private token = randomBytes(6).toString('hex');
  private ready = false;
  private buf = '';
  private pending = '';
  private flushTimer: NodeJS.Timeout | null = null;
  private seq = 0;
  private running = new Map<number, NodeJS.Timeout>();
  private killed = false;
  private over = false;
  private queued: string[] = [];

  constructor(cwd: string, private timeoutS: number) {
    this.child = spawn('script', ['-qfc', 'bash --noprofile --norc', '/dev/null'], {
      cwd, detached: true, stdio: ['pipe', 'pipe', 'pipe'],
      env: { ...process.env, TERM: 'dumb', PS1: '', PS2: '', HISTFILE: '/dev/null' },
    });
    this.child.stdout!.on('data', (d: Buffer) => this.take(d.toString('utf8')));
    this.child.stderr!.on('data', (d: Buffer) => this.take(d.toString('utf8')));
    this.child.on('exit', code => this.finish(this.killed ? 'killed' : 'done', this.killed ? '' : `shell exited ${code}`));
    this.child.on('error', e => this.finish('failed', String(e)));
    // no echo of what is typed, no prompts, then a marker: all before it is noise
    // (the marker is built by printf, so the echo of this very line does not hold it)
    this.child.stdin!.write(`stty -echo; PS1=''; PS2=''; printf '\\n__REINS_%s_%s__\\n' ${this.token} R\n`);
    queueMicrotask(() => this.events.emit('status', { status: 'running', detail: '' }));
  }

  private marker(n: number | 'R') { return `__REINS_${this.token}_${n}__`; }

  private take(chunk: string) {
    if (this.killed) return;   // script's own goodbye is not the shell's output
    this.buf += stripAnsi(chunk);
    if (!this.ready) {
      const m = this.buf.indexOf(this.marker('R'));
      if (m < 0) return;
      this.ready = true;
      this.buf = this.buf.slice(m + this.marker('R').length).replace(/^\n/, '');
      // lines sent before the shell was ready go now, with echo off
      for (const w of this.queued.splice(0)) this.child.stdin!.write(w);
    }
    // a finished command's marker: cut it out, close its timer
    const re = new RegExp(`\\n?__REINS_${this.token}_(\\d+)__\\n?`);
    let m: RegExpExecArray | null;
    while ((m = re.exec(this.buf))) {
      this.pending += this.buf.slice(0, m.index);
      this.buf = this.buf.slice(m.index + m[0].length);
      const n = Number(m[1]);
      clearTimeout(this.running.get(n));
      this.running.delete(n);
      this.flush();
      this.events.emit('status', { status: 'running', detail: 'turn done' });
    }
    // keep back what could be the start of a marker
    const hold = this.buf.lastIndexOf('__REINS_');
    const keep = hold >= 0 && hold > this.buf.length - 40 ? this.buf.slice(hold) : '';
    this.pending += this.buf.slice(0, this.buf.length - keep.length);
    this.buf = keep;
    if (!this.flushTimer) this.flushTimer = setTimeout(() => this.flush(), 100);
  }

  private flush() {
    if (this.flushTimer) { clearTimeout(this.flushTimer); this.flushTimer = null; }
    if (!this.pending || this.over) { this.pending = ''; return; }
    this.events.emit('output', { content: JSON.stringify({ shell: this.pending }) });
    this.pending = '';
  }

  send(text: string, _images: Image[] = []): void {
    if (this.over) return;
    for (const line of text.split('\n')) {
      if (!line.trim()) continue;
      const n = ++this.seq;
      this.running.set(n, setTimeout(() => {
        this.events.emit('output', { content: JSON.stringify({ note: `still running after ${this.timeoutS} s (not stopped): ${line.slice(0, 80)}` }) });
      }, this.timeoutS * 1000).unref());
      const w = `${line}\nprintf '\\n__REINS_%s_%s__\\n' ${this.token} ${n}\n`;
      if (this.ready) this.child.stdin!.write(w); else this.queued.push(w);
    }
  }

  answerPermission(): void {}

  kill(): void {
    if (this.over || this.killed) return;
    this.killed = true;
    const pid = this.child.pid;
    if (!pid) return this.finish('killed', '');
    const all = [...descendants(pid)];
    const hit = (sig: NodeJS.Signals) => {
      try { process.kill(-pid, sig); } catch { /* gone */ }
      for (const p of all) { try { process.kill(p, sig); } catch { /* gone */ } }
    };
    hit('SIGTERM');
    setTimeout(() => hit('SIGKILL'), 1000).unref();
  }

  private finish(status: 'done' | 'failed' | 'killed', detail: string) {
    if (this.over) return;
    this.flush();
    this.over = true;
    for (const t of this.running.values()) clearTimeout(t);
    this.events.emit('status', { status, detail });
  }
}

export class ShellDriver implements Driver {
  readonly type = SHELL_AGENT;
  constructor(private controllers: string[]) {}
  discover(): Promise<AgentDescriptor[]> {
    return Promise.resolve([{ id: SHELL_AGENT, type: SHELL_AGENT, name: 'Shell', meta: JSON.stringify({ shell: true }) }]);
  }
  start(sid: Sid, _agentId: string, cwd: string, opts: string): DriverSession {
    if (!this.controllers.length) return new Refused('shell refused: no shellControllers in harness.json');
    if (!this.controllers.includes(sid.controller)) {
      return new Refused(`shell refused: ${sid.controller} may not open a shell here (shellControllers)`);
    }
    if (!cwd || !existsSync(cwd)) return new Refused(`shell refused: no such directory ${cwd}`);
    let o: any = {};
    try { o = JSON.parse(opts); } catch { /* none */ }
    const t = Number(o?.timeoutS);
    return new ShellSession(cwd, Number.isFinite(t) && t > 0 ? t : 60);
  }
}
