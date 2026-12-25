// Remote harness update: the update-harness pseudo-agent. A session started
// with it pulls the harness's own checkout forward and, when the code
// changed, exits so systemd (Restart=always) brings the harness back on the
// new code. Programs run with no shell and a timeout; it never touches vere
// or the comet.
import { EventEmitter } from 'node:events';
import { setTimeout as sleep } from 'node:timers/promises';
import { join, relative } from 'node:path';
import { lstatSync } from 'node:fs';
import type { DriverSession } from './driver.js';
import { errLine, runFile, type Run } from './reports.js';
import { git as hardGit } from './git.js';
import { HARNESS_DIR } from './version.js';
import type { Running } from './subagents.js';

export const UPDATE_AGENT = 'update-harness';

export interface UpdateDeps {
  checkout: string;          // the git checkout holding the harness
  harnessDir: string;        // harness/ inside it: package-lock.json, npm ci
  busy: () => number;        // sessions with a turn in flight besides this one
  blockers?: () => string[]; // the same sessions, each described; busy() when absent
  run?: Run;
  say?: (line: string) => void;
  onWait?: (detail: string) => void;   // when idle: waiting, and for how many
  pollMs?: number;           // when idle: how often busy() is asked again
  giveUpMs?: number;         // when idle: how long to wait at most
  signal?: AbortSignal;      // when idle: cancels the wait
  running?: string;          // the sha this process started from, short or full
}
// plain refuses while sessions work; force ends them with the restart;
// idle gets the update ready, then restarts once none works
export type UpdateMode = 'plain' | 'force' | 'idle';
export interface UpdateResult { ok: boolean; restart: boolean; detail: string }

const short = (sha: string) => sha.slice(0, 7);
// node_modules as npm ci leaves it: a real directory, never a link or gone
const depsWhole = (harnessDir: string) => {
  try { return lstatSync(join(harnessDir, 'node_modules')).isDirectory(); } catch { return false; }
};
// git must never wait on a prompt: no credential prompt, ssh in batch mode
const GIT_ENV = { ...process.env, GIT_TERMINAL_PROMPT: '0', GIT_SSH_COMMAND: 'ssh -o BatchMode=yes' };
const plural = (n: number) => `${n} session${n === 1 ? '' : 's'} working`;
const holding = (n: number) => `${n} session${n === 1 ? '' : 's'} would be lost or interrupted`;
const sessions = (n: number) => `${n} working session${n === 1 ? '' : 's'}`;

// What holds an update: sessions, each described when the harness can.
// The count is said first, the descriptions after it in parentheses, so
// the app's prefixes ("update ready; waiting for") read as before.
interface Held { n: number; list: string[] }
const heldBy = (busy: () => number, blockers?: () => string[]): Held => {
  if (!blockers) return { n: busy(), list: [] };
  const list = blockers();
  return { n: list.length, list };
};
const BLOCKERS_SHOWN = 3;
// [extra] goes first inside the same parentheses (a stale restart's why)
export function naming(list: string[], extra?: string): string {
  const shown = list.slice(0, BLOCKERS_SHOWN).join('; ');
  const more = list.length > BLOCKERS_SHOWN ? ` and ${list.length - BLOCKERS_SHOWN} more` : '';
  const parts = [extra, shown ? shown + more : ''].filter(Boolean);
  return parts.length ? ` (${parts.join('; ')})` : '';
}
// the words without their elapsed minutes: a wait or a held restart is
// said again when who holds it changes, not each minute
export const sansElapsed = (s: string) => s.replace(/, (<1|\d+) min\b/g, '');

const DESC_MAX = 40;
const clipDesc = (s: string) => {
  const flat = s.replace(/\s+/g, ' ').trim();
  return flat.length > DESC_MAX ? `${flat.slice(0, DESC_MAX - 1)}…` : flat;
};
const elapsed = (since: number, now: number) => {
  const m = Math.floor((now - since) / 60_000);
  return m < 1 ? '<1 min' : `${m} min`;
};
// a background Bash (or other task) as such; anything else is a subagent
const taskish = (type: string) => /bash|shell|task|workflow/i.test(type);

export interface Blocking {
  project: string;           // the session's cwd basename
  running?: Running[];       // its driver's subagents and tasks still running
  mark: string;              // its turn mark: 'working' or 'unknown'
  since?: number;            // when its turn began (epoch ms)
  now?: number;
}
// e.g. `talon: background task "poll TestFlight", 47 min`: a running
// subagent or task first (the turn may be over, it holds it), else a
// turn silent long enough to be marked unknown, else a turn in flight
export function blocking(b: Blocking): string {
  const now = b.now ?? Date.now();
  const sub = b.running?.[0];
  let why: string;
  if (sub) {
    const what = taskish(sub.type) ? 'background task' : `${sub.type} subagent`;
    const desc = clipDesc(sub.description);
    const more = b.running!.length > 1 ? ` (+${b.running!.length - 1} more)` : '';
    why = `${what}${desc ? ` "${desc}"` : ''}, ${elapsed(sub.startedAt, now)}${more}`;
  } else if (b.mark === 'unknown') {
    why = 'turn silent, marked unknown';
  } else {
    why = `turn in flight${b.since !== undefined ? `, ${elapsed(b.since, now)}` : ''}`;
  }
  return `${b.project}: ${why}`;
}
const POLL_MS = 5_000;
const GIVE_UP_MS = 2 * 60 * 60_000;

export async function updateHarness(mode: UpdateMode, d: UpdateDeps): Promise<UpdateResult> {
  const run = d.run ?? runFile;
  const say = d.say ?? (() => {});
  // the harness's own checkout, not an agent's, hardened all the same
  const git = (args: string[], timeout = 30_000) =>
    hardGit(d.checkout, args, { timeout, env: GIT_ENV }, run).then(r => r.trim());
  const fail = (detail: string): UpdateResult => ({ ok: false, restart: false, detail });

  const held = heldBy(d.busy, d.blockers);
  const busy = () => (d.blockers ? d.blockers().length : d.busy());
  if (held.n > 0 && mode === 'plain') return fail(`${plural(held.n)}${naming(held.list)}; update with force to stop them`);
  if (held.n > 0 && mode === 'force') say(`${plural(held.n)}${naming(held.list)}; forced, they end with the restart`);

  // the checkout as it must be to merge: checked first, and again after a wait
  const unfit = async (): Promise<string | null> => {
    let branch = '';
    try { branch = await git(['symbolic-ref', '--short', 'HEAD']); } catch { branch = '(detached)'; }
    if (branch !== 'master') return `${d.checkout} is on branch ${branch}, not master; refused`;
    if (await git(['status', '--porcelain', '--untracked-files=no'])) {
      return `${d.checkout} has uncommitted changes; the working tree must be clean`;
    }
    return null;
  };

  const lock = relative(d.checkout, `${d.harnessDir}/package-lock.json`);
  const lockDiffers = lockDiffersIn(git, lock);
  const runningIs = (sha: string) => !d.running || sha.startsWith(d.running) || d.running.startsWith(sha);

  try {
    const bad = await unfit();
    if (bad) return fail(bad);
    const old = await git(['rev-parse', 'HEAD']);
    say(`fetching origin master in ${d.checkout}`);
    await git(['fetch', 'origin', 'master'], 120_000);
    const target = await git(['rev-parse', 'origin/master']);
    if (target === old) {
      // the checkout can be current while this process still runs older
      // code: an earlier update merged and was never restarted, or the
      // checkout was moved by hand. Restart onto it then, else nothing to do.
      if (!d.running || runningIs(old)) {
        return { ok: true, restart: false, detail: `already up to date at ${short(old)}` };
      }
      const stale = `checkout at ${short(old)}, but running ${short(d.running)}`;
      say(`${stale}; restart pending`);
      const unready = await depsReady(d.running, old, stale, d.harnessDir, run, lockDiffers, say);
      if (unready) return fail(unready);
      if (mode !== 'force' && busy() > 0) {
        const waited = await waitIdle(d, mode === 'idle' ? (d.giveUpMs ?? GIVE_UP_MS) : null,
          // worded as a merged update's wait, which the app knows as pending
          h => `update merged; waiting for ${sessions(h.n)} to restart${naming(h.list, stale)}`);
        if (waited) return fail(`${stale}; not restarted (${waited.replace(/; nothing merged$/, '')})`);
      }
      if (d.signal?.aborted) return fail(`${stale}; cancelled, not restarted`);
      return { ok: true, restart: true, detail: `restarting onto ${short(old)} (was running ${short(d.running)})` };
    }
    try { await git(['merge-base', '--is-ancestor', 'HEAD', 'origin/master']); }
    catch { return fail(`origin/master (${short(target)}) is not a fast-forward of ${short(old)}; refused`); }

    // node_modules was installed for the running code, which may predate
    // the checkout (an update merged and never restarted)
    let lockChanged = await lockDiffers(old, target);
    if (lockChanged === null) throw new Error(`cannot compare ${lock} between ${short(old)} and ${short(target)}`);
    if (!lockChanged && d.running && !runningIs(old)) lockChanged = await lockDiffers(d.running, target) === true;

    // decide on npm before touching the checkout: no npm, no merge
    if (lockChanged) {
      try { await run('npm', ['--version'], { timeout: 30_000 }); }
      catch (e: any) {
        if (e?.code === 'ENOENT') return fail('dependencies changed; npm missing');
        throw e;
      }
    }

    // when idle: everything that can fail early has; HEAD and the tree
    // stay as they are until no session works, so giving up (or a kill)
    // leaves the checkout as a refusal does (only origin/master moved)
    if (mode === 'idle' && busy() > 0) {
      const waited = await waitIdle(d, d.giveUpMs ?? GIVE_UP_MS,
        h => `update ready; waiting for ${sessions(h.n)}${naming(h.list)}`);
      if (waited) return fail(waited);
      const moved = await unfit()
        ?? (await git(['rev-parse', 'HEAD']) !== old ? `${d.checkout} moved while waiting; refused` : null);
      if (moved) return fail(moved);
    }

    // a kill (during the fetch, or as the wait ended) never merges
    if (d.signal?.aborted) return fail('update cancelled; nothing merged');
    say(`fast-forwarding ${short(old)} → ${short(target)}`);
    await git(['merge', '--ff-only', target], 60_000);
    const merged = `merged ${short(old)} → ${short(target)}`;

    // a merge can take node_modules away too (v0.2.51 tracked a link there,
    // and git replaces ignored files): reinstall then, as for a new lockfile
    const depsGone = !lockChanged && !depsWhole(d.harnessDir);
    if (lockChanged || depsGone) {
      say(depsGone ? 'node_modules missing after the merge: npm ci' : 'dependencies changed: npm ci');
      try {
        await npmCi(run, d.harnessDir, target);
      } catch (e: any) {
        return fail(`npm ci failed after the merge (${errLine(e)}): ` +
          `${merged}, node_modules is likely wiped and the harness was not restarted; run npm ci in ${d.harnessDir}`);
      }
    }

    // a turn started during the fetch, merge or npm holds the restart; the
    // tree is merged, so there is no giving up, only a kill
    if (mode !== 'force' && busy() > 0) {
      const waited = await waitIdle(d, null, h => `update merged; waiting for ${sessions(h.n)} to restart${naming(h.list)}`);
      if (waited) return fail(`${merged}; cancelled while waiting, not restarted`);
    }
    if (d.signal?.aborted) return fail(`${merged}; cancelled, not restarted`);
    return { ok: true, restart: true, detail: `updated ${short(old)} → ${short(target)}; restarting` };
  } catch (e: any) {
    return fail(`update failed: ${errLine(e)}`);
  }
}

// npm ci, one at a time in this process, and once per commit: npm ci
// empties node_modules before it fills it, so two at once, or a second
// one cut short by the restart the first one earned, leave a harness that
// cannot start (beast, 2026-11-09). A caller that finds the install for
// [sha] done, and node_modules whole, runs nothing.
let npmQueue: Promise<unknown> = Promise.resolve();
const installed = new Map<string, string>();   // harnessDir -> the commit installed for
function npmCi(run: Run, harnessDir: string, sha: string): Promise<void> {
  const mine = npmQueue.catch(() => {}).then(async () => {
    if (installed.get(harnessDir) === sha && depsWhole(harnessDir)) return;
    installed.delete(harnessDir);
    await run('npm', ['ci'], { cwd: harnessDir, timeout: 600_000 });
    installed.set(harnessDir, sha);
  });
  npmQueue = mine;
  return mine;
}

// resolves once no npm ci of this process is running or waiting: an exit
// waits for it, since one cut short leaves node_modules half made
export const npmIdle = (): Promise<void> => npmQueue.then(() => {}, () => {});

// whether [lock] differs between two commits; null when either can't be
// resolved (a running sha this checkout lacks)
const lockDiffersIn = (git: (args: string[]) => Promise<string>, lock: string) =>
  async (a: string, b: string): Promise<boolean | null> => {
    try { await git(['diff', '--quiet', a, b, '--', lock]); return false; }
    catch (e: any) { return e?.code === 1 ? true : null; }
  };

// A restart onto [to] loads node_modules, which may be gone as after a
// merge, or installed for the lockfile of [from], the code running now:
// npm ci then. null when ready, else why not ([stale] says what is pending).
async function depsReady(from: string, to: string, stale: string, harnessDir: string, run: Run,
                         lockDiffers: (a: string, b: string) => Promise<boolean | null>,
                         say: (line: string) => void): Promise<string | null> {
  const gone = !depsWhole(harnessDir);
  if (!gone && !await lockDiffers(from, to)) return null;
  const why = gone ? 'node_modules missing' : 'dependencies changed since the running code';
  say(`${why}: npm ci`);
  try {
    await npmCi(run, harnessDir, to);
    return null;
  } catch (e: any) {
    if (e?.code === 'ENOENT') return `${stale}; ${why} and npm missing, not restarted`;
    return `npm ci failed (${errLine(e)}): ${stale}, not restarted; run npm ci in ${harnessDir}`;
  }
}

export interface AutoRestartDeps {
  checkout: string;
  harnessDir: string;
  running: string;           // the sha this process started from
  busy: () => number;        // sessions that hold the restart
  blockers?: () => string[]; // the same sessions, each described; busy() when absent
  run?: Run;
  say?: (line: string) => void;
}

// Restart onto a checkout that moved ahead of the running code without an
// update session: a merge by hand, or an update an older harness merged
// and never restarted after. Nothing is fetched or merged. The checkout
// must be on master, clean, and a descendant of the running commit, so a
// checkout moved back or aside for a look is left alone; a working session
// holds it until a later call. restart is true only when everything held.
export async function autoRestart(d: AutoRestartDeps): Promise<UpdateResult> {
  const run = d.run ?? runFile;
  const say = d.say ?? (() => {});
  const git = (args: string[]) =>
    hardGit(d.checkout, args, { timeout: 30_000, env: GIT_ENV }, run).then(r => r.trim());
  const no = (detail: string): UpdateResult => ({ ok: false, restart: false, detail });
  try {
    const head = await git(['rev-parse', 'HEAD']);
    if (head.startsWith(d.running) || d.running.startsWith(head)) return no(`running ${short(head)}, the checkout's HEAD`);
    const stale = `checkout at ${short(head)}, but running ${short(d.running)}`;
    let branch = '';
    try { branch = await git(['symbolic-ref', '--short', 'HEAD']); } catch { branch = '(detached)'; }
    if (branch !== 'master') return no(`${stale}; on branch ${branch}, not master`);
    if (await git(['status', '--porcelain', '--untracked-files=no'])) return no(`${stale}; uncommitted changes`);
    try { await git(['merge-base', '--is-ancestor', d.running, head]); }
    catch { return no(`${stale}; not ahead of the running code`); }
    const held = heldBy(d.busy, d.blockers);
    if (held.n > 0) return no(`${stale}; ${holding(held.n)}${naming(held.list)}`);
    const lock = relative(d.checkout, `${d.harnessDir}/package-lock.json`);
    const unready = await depsReady(d.running, head, stale, d.harnessDir, run, lockDiffersIn(git, lock), say);
    if (unready) return no(unready);
    // npm ci takes a while: a turn may have started meanwhile
    const late = heldBy(d.busy, d.blockers);
    if (late.n > 0) return no(`${stale}; ${holding(late.n)}${naming(late.list)}`);
    return { ok: true, restart: true, detail: `restarting onto ${short(head)} (was running ${short(d.running)})` };
  } catch (e: any) {
    return no(`restart check failed: ${errLine(e)}`);
  }
}

// Poll busy() until it is 0: null then, else why the wait ended (given up
// after giveUpMs unless null, or cancelled through the signal). Each new
// count or set of holders is reported, so a turn started meanwhile shows
// and is waited for too.
async function waitIdle(d: UpdateDeps, giveUpMs: number | null, saying: (h: Held) => string): Promise<string | null> {
  const pollMs = d.pollMs ?? POLL_MS;
  const start = Date.now();
  let last = '';
  for (;;) {
    if (d.signal?.aborted) return 'update cancelled while waiting; nothing merged';
    const h = heldBy(d.busy, d.blockers);
    if (h.n === 0) return null;
    if (giveUpMs !== null && Date.now() - start >= giveUpMs) {
      const mins = Math.round(giveUpMs / 60_000);
      return `gave up after ${mins >= 60 ? `${mins / 60} h` : `${mins} min`}: ${plural(h.n)}${naming(h.list)}; nothing merged`;
    }
    const text = saying(h);
    if (sansElapsed(text) !== last) {
      last = sansElapsed(text);
      d.onWait?.(text);
    }
    try { await sleep(pollMs, undefined, { signal: d.signal }); } catch { /* aborted: checked above */ }
  }
}

export interface UpdateSessionDeps {
  checkout?: string;
  harnessDir?: string;
  busy: () => number;
  blockers?: () => string[];
  exit: () => void;          // after a successful update: hand over to systemd
  // the restart is decided (true), or was called off by a kill (false)
  restarting?: (on: boolean) => void;
  // {"pause":true}: idle sessions take no new turn from the first wait
  // (true) until the restart, or until there will be none (false)
  hold?: (on: boolean) => void;
  exitDelayMs?: number;      // lets the final status reach the ship first
  running?: string;          // the sha this process started from
  run?: Run;
  pollMs?: number;
  giveUpMs?: number;
}

// Not an agent: send/permission are ignored. Kill cancels a when-idle
// wait (ending the session killed) or stops a pending exit. Opts
// {"force":true} or {"whenIdle":true}, the latter with {"pause":true} to
// hold new turns while it waits; an older harness ignores whenIdle
// and refuses while sessions work, as plain does.
export class UpdateSession implements DriverSession {
  readonly events = new EventEmitter();
  private exitTimer: NodeJS.Timeout | null = null;
  private abort = new AbortController();

  constructor(opts: string, private d: UpdateSessionDeps) {
    let mode: UpdateMode = 'plain';
    let pause = false;
    try {
      const o = JSON.parse(opts);
      pause = o?.pause === true;
      mode = o?.force === true ? 'force' : o?.whenIdle === true ? 'idle' : 'plain';
    } catch { /* plain */ }
    queueMicrotask(() => void this.go(mode, pause));
  }

  private out(text: string) { this.events.emit('output', { content: JSON.stringify({ text }) }); }

  private async go(mode: UpdateMode, pause: boolean) {
    this.events.emit('status', { status: 'running', detail: 'updating harness' });
    const run = this.d.run ?? runFile;
    const harnessDir = this.d.harnessDir ?? HARNESS_DIR;
    let checkout = this.d.checkout;
    if (!checkout) {
      try { checkout = (await hardGit(harnessDir, ['rev-parse', '--show-toplevel'], {}, run)).trim(); }
      catch { checkout = undefined; }
    }
    if (!checkout) {
      this.out(`${harnessDir} is not in a git checkout`);
      this.events.emit('status', { status: 'failed', detail: 'not a git checkout' });
      return;
    }
    const res = await updateHarness(mode, {
      checkout, harnessDir, busy: this.d.busy, blockers: this.d.blockers, run: this.d.run, say: l => this.out(l),
      onWait: w => {
        // once: a hold that ran out is not taken again
        if (pause) { pause = false; this.d.hold?.(true); }
        this.out(w); this.events.emit('status', { status: 'running', detail: w }); },
      pollMs: this.d.pollMs, giveUpMs: this.d.giveUpMs, signal: this.abort.signal, running: this.d.running,
    });
    this.out(res.detail);
    const killed = this.abort.signal.aborted;
    const status = killed ? 'killed' : res.ok ? 'done' : 'failed';
    this.events.emit('status', { status, detail: res.detail });
    if (res.restart && !killed) {
      this.d.restarting?.(true);
      this.exitTimer = setTimeout(() => this.d.exit(), this.d.exitDelayMs ?? 1_000);
    } else this.d.hold?.(false);
  }

  send(): void {}
  answerPermission(): void {}
  kill(): void {
    this.abort.abort();
    if (this.exitTimer) { clearTimeout(this.exitTimer); this.exitTimer = null; this.d.restarting?.(false); this.d.hold?.(false); }
  }
}
