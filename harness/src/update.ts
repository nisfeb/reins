// Remote harness update: the update-harness pseudo-agent. A session started
// with it pulls the harness's own checkout forward and, when the code
// changed, exits so systemd (Restart=always) brings the harness back on the
// new code. Programs run with no shell and a timeout; it never touches vere
// or the comet.
import { EventEmitter } from 'node:events';
import { relative } from 'node:path';
import type { DriverSession } from './driver.js';
import { runFile, type Run } from './reports.js';
import { HARNESS_DIR } from './version.js';

export const UPDATE_AGENT = 'update-harness';

export interface UpdateDeps {
  checkout: string;          // the git checkout holding the harness
  harnessDir: string;        // harness/ inside it: package-lock.json, npm ci
  busy: () => number;        // sessions with a turn in flight besides this one
  run?: Run;
  say?: (line: string) => void;
}
export interface UpdateResult { ok: boolean; restart: boolean; detail: string }

const short = (sha: string) => sha.slice(0, 7);
// git must never wait on a prompt: no credential prompt, ssh in batch mode
const GIT_ENV = { ...process.env, GIT_TERMINAL_PROMPT: '0', GIT_SSH_COMMAND: 'ssh -o BatchMode=yes' };
const plural = (n: number) => `${n} session${n === 1 ? '' : 's'} working`;

export async function updateHarness(force: boolean, d: UpdateDeps): Promise<UpdateResult> {
  const run = d.run ?? runFile;
  const say = d.say ?? (() => {});
  const git = (args: string[], timeout = 30_000) =>
    run('git', ['-C', d.checkout, ...args], { timeout, env: GIT_ENV }).then(r => r.stdout.trim());
  const fail = (detail: string): UpdateResult => ({ ok: false, restart: false, detail });

  const busy = d.busy();
  if (busy > 0 && !force) return fail(`${plural(busy)}; update with force to stop them`);
  if (busy > 0) say(`${plural(busy)}; forced, they end with the restart`);

  try {
    let branch = '';
    try { branch = await git(['symbolic-ref', '--short', 'HEAD']); } catch { branch = '(detached)'; }
    if (branch !== 'master') return fail(`${d.checkout} is on branch ${branch}, not master; refused`);
    if (await git(['status', '--porcelain', '--untracked-files=no'])) {
      return fail(`${d.checkout} has uncommitted changes; the working tree must be clean`);
    }
    const old = await git(['rev-parse', 'HEAD']);
    say(`fetching origin master in ${d.checkout}`);
    await git(['fetch', 'origin', 'master'], 120_000);
    const target = await git(['rev-parse', 'origin/master']);
    if (target === old) return { ok: true, restart: false, detail: `already up to date at ${short(old)}` };
    try { await git(['merge-base', '--is-ancestor', 'HEAD', 'origin/master']); }
    catch { return fail(`origin/master (${short(target)}) is not a fast-forward of ${short(old)}; refused`); }

    const lock = relative(d.checkout, `${d.harnessDir}/package-lock.json`);
    let lockChanged = false;
    try { await git(['diff', '--quiet', old, target, '--', lock]); }
    catch (e: any) { if (e?.code === 1) lockChanged = true; else throw e; }

    // decide on npm before touching the checkout: no npm, no merge
    if (lockChanged) {
      try { await run('npm', ['--version'], { timeout: 30_000 }); }
      catch (e: any) {
        if (e?.code === 'ENOENT') return fail('dependencies changed; npm missing');
        throw e;
      }
    }

    say(`fast-forwarding ${short(old)} → ${short(target)}`);
    await git(['merge', '--ff-only', 'origin/master'], 60_000);

    if (lockChanged) {
      say('dependencies changed: npm ci');
      await run('npm', ['ci'], { cwd: d.harnessDir, timeout: 600_000 });
    }
    return { ok: true, restart: true, detail: `updated ${short(old)} → ${short(target)}; restarting` };
  } catch (e: any) {
    return fail(`update failed: ${String(e?.stderr || e?.message || e).trim().split('\n')[0]}`);
  }
}

export interface UpdateSessionDeps {
  checkout?: string;
  harnessDir?: string;
  busy: () => number;
  exit: () => void;          // after a successful update: hand over to systemd
  exitDelayMs?: number;      // lets the final status reach the ship first
  run?: Run;
}

// Not an agent: send/permission are ignored, kill only stops a pending exit.
export class UpdateSession implements DriverSession {
  readonly events = new EventEmitter();
  private exitTimer: NodeJS.Timeout | null = null;

  constructor(opts: string, private d: UpdateSessionDeps) {
    let force = false;
    try { force = JSON.parse(opts)?.force === true; } catch { /* not forced */ }
    queueMicrotask(() => void this.go(force));
  }

  private out(text: string) { this.events.emit('output', { content: JSON.stringify({ text }) }); }

  private async go(force: boolean) {
    this.events.emit('status', { status: 'running', detail: 'updating harness' });
    const run = this.d.run ?? runFile;
    const harnessDir = this.d.harnessDir ?? HARNESS_DIR;
    let checkout = this.d.checkout;
    if (!checkout) {
      try { checkout = (await run('git', ['-C', harnessDir, 'rev-parse', '--show-toplevel'])).stdout.trim(); }
      catch { checkout = undefined; }
    }
    if (!checkout) {
      this.out(`${harnessDir} is not in a git checkout`);
      this.events.emit('status', { status: 'failed', detail: 'not a git checkout' });
      return;
    }
    const res = await updateHarness(force, {
      checkout, harnessDir, busy: this.d.busy, run: this.d.run, say: l => this.out(l),
    });
    this.out(res.detail);
    this.events.emit('status', { status: res.ok ? 'done' : 'failed', detail: res.detail });
    if (res.restart) this.exitTimer = setTimeout(() => this.d.exit(), this.d.exitDelayMs ?? 1_000);
  }

  send(): void {}
  answerPermission(): void {}
  kill(): void {
    if (this.exitTimer) { clearTimeout(this.exitTimer); this.exitTimer = null; }
  }
}
