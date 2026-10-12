// new-project driver: runs hoon-development's ./new-project to scaffold a
// project (repo, desk, fleet set, tests), streaming its progress lines. Not
// an agent: send() is ignored. On success the harness registers the new
// fleet set and rescans projects (hooks.onCreated); opts.github then makes
// a private nisfeb repo over https, never ssh (that key is another account).
import { EventEmitter } from 'node:events';
import { spawn, execFile, type ChildProcess } from 'node:child_process';
import { existsSync, readFileSync, renameSync, writeFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { createInterface } from 'node:readline';
import { promisify } from 'node:util';
import type { Driver, DriverSession } from '../driver.js';
import type { AgentDescriptor, Sid } from '../envelope.js';

const run = promisify(execFile);
export const NAME_RE = /^[a-z][a-z0-9-]*$/;
const GITHUB_USER = 'nisfeb';

// stateFile: where the cleanup-eligible names survive a restart
export interface NewProjectConfig { bin: string; root: string; gh?: string; git?: string; stateFile?: string }

// Names of runs this harness started that failed after making something.
// Only these may be cleaned up: --cleanup on a refused name could delete a
// good project of the same name made earlier.
class FailedRuns {
  private names: Set<string>;
  constructor(private file?: string) {
    let got: unknown = [];
    try { if (file) got = JSON.parse(readFileSync(file, 'utf8')); } catch { /* none yet */ }
    this.names = new Set(Array.isArray(got) ? got.filter((n): n is string => typeof n === 'string') : []);
  }
  has(name: string) { return this.names.has(name); }
  add(name: string) { this.names.add(name); this.save(); }
  delete(name: string) { if (this.names.delete(name)) this.save(); }
  private save() {
    if (!this.file) return;
    try {
      const tmp = join(dirname(this.file), `.new-project-failed.${process.pid}.tmp`);
      writeFileSync(tmp, JSON.stringify([...this.names]) + '\n', { mode: 0o600 });
      renameSync(tmp, this.file);
    } catch (e) { console.error(`[harness] saving ${this.file}: ${e}`); }
  }
}
// new-project prints [n/9] once it starts making things; a refusal exits before
const PROGRESS = /\[\d+\/9\]/;
export interface NewProjectHooks { onCreated(name: string): void | Promise<void> }

class NewProjectSession implements DriverSession {
  readonly events = new EventEmitter();
  private child: ChildProcess | null = null;
  private killed = false;
  private finished = false;
  private held: string | null = null;   // the name this run holds in busy

  constructor(private cfg: NewProjectConfig, private hooks: NewProjectHooks, private failed: FailedRuns,
              private busy: Set<string>, opts: string) {
    let o: Record<string, unknown> = {};
    try { const p = JSON.parse(opts); if (p && typeof p === 'object') o = p; } catch { /* refused below */ }
    queueMicrotask(() => void this.run(o));
  }

  private say(text: string) { this.events.emit('output', { content: JSON.stringify({ text }) }); }
  private finish(status: 'done' | 'failed' | 'killed', detail: string) {
    if (this.finished) return;
    this.finished = true;
    if (this.held) { this.busy.delete(this.held); this.held = null; }
    this.events.emit('status', { status, detail });
  }

  private async run(o: Record<string, unknown>): Promise<void> {
    if (this.killed) return this.finish('killed', '');
    const name = typeof o.name === 'string' ? o.name : '';
    const cleanup = o.cleanup === true;
    if (!NAME_RE.test(name)) return this.finish('failed', `refused: bad project name "${name}": use [a-z][a-z0-9-]*`);
    // one run per name: new-project only makes the dir in step 1, so two
    // same-name starts could both pass its check, and the loser would be
    // cleanup-eligible against the winner's project
    if (this.busy.has(name)) return this.finish('failed', `refused: ${name} is already being set up`);
    this.busy.add(name);
    this.held = name;
    if (cleanup && !this.failed.has(name)) {
      return this.finish('failed', `refused: ${name} is not a failed run this harness started; nothing to clean up`);
    }
    if (!cleanup && existsSync(join(this.cfg.root, name))) {
      return this.finish('failed', `refused: ${join(this.cfg.root, name)} already exists`);
    }
    this.events.emit('status', { status: 'running', detail: '' });
    const args = cleanup ? ['--cleanup', name, '--root', this.cfg.root] : [name, '--root', this.cfg.root];
    // its own process group, so kill() reaches the whole run; no TMUX, so
    // nothing it starts attaches to the harness's tmux
    const child = spawn('env', ['-u', 'TMUX', this.cfg.bin, ...args],
      { cwd: this.cfg.root, detached: true, stdio: ['ignore', 'pipe', 'pipe'] });
    this.child = child;
    let started = false;
    const lines = [child.stdout!, child.stderr!].map(s => {
      const rl = createInterface({ input: s });
      rl.on('line', l => { if (PROGRESS.test(l)) started = true; this.say(l); });
      return new Promise<void>(r => rl.on('close', () => r()));
    });
    const code = await new Promise<number | null>(res => {
      child.on('error', e => { this.say(`could not run new-project: ${e}`); res(-1); });
      child.on('exit', c => res(c));
    });
    await Promise.all(lines);
    this.child = null;
    // a kill or failure after it began leaves things to clean up
    if (!cleanup && code !== 0 && started) {
      this.failed.add(name);
      this.events.emit('output', { content: JSON.stringify({ newProject: { cleanupEligible: true, name } }) });
    }
    if (this.killed) return this.finish('killed', '');
    if (code !== 0) {
      if (!cleanup && !started) return this.finish('failed', `refused: new-project exited ${code} before making anything`);
      return this.finish('failed', `new-project exited ${code}`);
    }
    this.failed.delete(name);
    if (cleanup) return this.finish('done', `cleaned up ${name}`);
    try { await this.hooks.onCreated(name); }
    catch (e) { this.say(`registering ${name} failed: ${e}`); }
    if (o.github !== true) return this.finish('done', `created ${name}`);
    const gh = await this.github(name);
    this.finish('done', gh ? `created ${name}; GitHub: ${gh}` : `created ${name}; GitHub: nisfeb/${name}`);
  }

  // the GitHub step; returns why it stopped, or null when it all worked
  private async github(name: string): Promise<string | null> {
    const gh = this.cfg.gh ?? 'gh', git = this.cfg.git ?? 'git';
    const dir = join(this.cfg.root, name);
    try {
      const login = (await run(gh, ['api', 'user', '--jq', '.login'], { timeout: 5 * 60_000 })).stdout.trim();
      if (login !== GITHUB_USER) {
        const why = `refused: gh is logged in as "${login}", not ${GITHUB_USER}`;
        this.say(`github: ${why}`);
        return why;
      }
      const steps: Array<[string, string[]]> = [
        [gh, ['repo', 'create', `${GITHUB_USER}/${name}`, '--private']],
        [git, ['-C', dir, 'remote', 'add', 'github', `https://github.com/${GITHUB_USER}/${name}.git`]],
        // empty first resets any inherited helper, then gh supplies the token
        [git, ['-C', dir, 'config', '--local', 'credential.https://github.com.helper', '']],
        [git, ['-C', dir, 'config', '--local', '--add', 'credential.https://github.com.helper', '!gh auth git-credential']],
        [git, ['-C', dir, 'push', 'github', 'master']],
      ];
      for (const [bin, args] of steps) {
        this.say(`github: ${bin === gh ? 'gh' : 'git'} ${args.join(' ')}`);
        await run(bin, args, { timeout: 5 * 60_000 });
      }
      this.say(`github: pushed to https://github.com/${GITHUB_USER}/${name}`);
      return null;
    } catch (e: any) {
      const why = `failed: ${String(e.stderr || e.message || e).trim()}`;
      this.say(`github: ${why}`);
      return why;
    }
  }

  send(_text: string): void {
    this.say('new-project takes no input; this session only shows its progress');
  }
  answerPermission(): void { /* never asks */ }

  kill(): void {
    if (this.killed || this.finished) return;
    this.killed = true;
    const pid = this.child?.pid;
    if (pid) { try { process.kill(-pid, 'SIGTERM'); } catch { /* already gone */ } }
    // not started yet: run() sees killed and finishes
  }
}

export class NewProjectDriver implements Driver {
  readonly type = 'new-project';
  private failed: FailedRuns;
  private busy = new Set<string>();   // names with a run in flight here
  constructor(private cfg: NewProjectConfig, private hooks: NewProjectHooks) {
    this.failed = new FailedRuns(cfg.stateFile);
  }
  discover(): Promise<AgentDescriptor[]> {
    if (!existsSync(this.cfg.bin)) return Promise.resolve([]);
    return Promise.resolve([{ id: 'new-project', type: 'new-project', name: 'New project',
      meta: JSON.stringify({ kind: 'scaffold' }) }]);
  }
  start(_sid: Sid, _agentId: string, _cwd: string, opts: string): DriverSession {
    return new NewProjectSession(this.cfg, this.hooks, this.failed, this.busy, opts);
  }
}
