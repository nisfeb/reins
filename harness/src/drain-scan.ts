// Before a machine is retired: the drain-scan pseudo-agent. A session
// started with it looks once at what would be lost if this machine went
// away now, says it in one output, and ends:
//   sessions     the live agent sessions here, and whether each is working
//   unpushed     under projectRoots, each repo's local branches with commits
//                not on their upstream, or on no remote at all
//   dirty        main checkouts and linked worktrees with uncommitted or
//                untracked files, and worktrees whose commits are not on
//                the repo's default branch
//   jobs         the remote jobs live sessions still watch on project hosts
//   checkpoints  how many live sessions have files a rewind could restore
// It only reads: nothing is fetched, written or removed, and git runs with
// optional locks off (git.ts), with no shell and a timeout. A repo whose
// git fails or hangs is passed over and counted, never fatal. Project host
// roots are remote mounts: nothing under one is read. Symlinks are never
// followed.
import { EventEmitter } from 'node:events';
import { lstat, readdir } from 'node:fs/promises';
import type { Stats } from 'node:fs';
import { join, resolve, sep } from 'node:path';
import type { DriverSession } from './driver.js';
import { errLine, runFile, type Run } from './reports.js';
import { git as hardGit } from './git.js';
import { listWorktrees } from './worktrees.js';

export const DRAIN_AGENT = 'drain-scan';
export const DRAIN_DESCRIPTOR = { id: DRAIN_AGENT, type: DRAIN_AGENT, name: 'Drain check', meta: '{}' };

// a live agent session, as the harness knows it
export interface DrainLive {
  controller: string; key: string; cwd: string;
  working: boolean;                              // a turn is in flight
  jobs?: Array<{ host: string; id: string }>;    // remote jobs it watches
  checkpoints?: boolean;                         // it has files a rewind restores
}
export interface DrainSessionInfo { key: string; controller: string; cwd: string; working: boolean }
export interface Unpushed { repo: string; branch: string; ahead: number }
export interface Dirty { path: string; why: string }
export interface Drain {
  sessions: DrainSessionInfo[];
  unpushed: Unpushed[]; unpushedMore: number;    // More: how many the cap left out
  dirty: Dirty[]; dirtyMore: number;
  jobs: Array<{ host: string; id: string }>;
  checkpoints: number;
  skipped: number;                               // repos whose git failed or hung
}

export interface DrainDeps {
  roots: string[];                 // cfg.projectRoots
  hostRoots?: string[];            // cfg.projectHosts roots: never read
  run?: Run;
  sessions?: () => DrainLive[];    // the live agent sessions
  max?: number;                    // unpushed branches, and dirty checkouts, listed at most
  timeoutMs?: number;              // one git call's
}

const DEPTH = 3;                   // how far under a root repos are looked for (as reports.ts)
const MAX_DIRS = 20_000;           // directories one scan walks at most
const MAX_LISTED = 50;
const GIT_MS = 10_000;
const REFS = '%(refname)%00%(upstream)%00%(upstream:track)%00%(symref)';
const HEADS = 'refs/heads/', ORIGIN_HEAD = 'refs/remotes/origin/HEAD';

const inside = (p: string, root: string) => p === root || p.startsWith(root + sep);
const lst = (p: string): Promise<Stats | null> => lstat(p).catch(() => null);

interface Ctx {
  run: Run; timeout: number; hostRoots: string[];
  unpushed: Unpushed[]; dirty: Dirty[]; skipped: number;
}

// the main checkouts (a .git directory inside) under [root], DEPTH levels
// down, stopping at the first one; hidden directories, node_modules,
// symlinks and project host roots are not entered. A linked worktree (its
// .git a file) is reached through its repo. A root is never a repo itself
// (as reports.ts).
async function walk(c: Ctx, root: string, repos: string[], budget: { left: number }): Promise<void> {
  const visit = async (dir: string, depth: number): Promise<void> => {
    if (budget.left-- <= 0) return;
    let ents;
    try { ents = await readdir(dir, { withFileTypes: true }); } catch { return; }
    for (const e of ents) {
      if (!e.isDirectory() || e.name.startsWith('.') || e.name === 'node_modules') continue;   // a symlink is not one
      const p = join(dir, e.name);
      if (c.hostRoots.some(h => inside(p, h) || inside(h, p))) continue;
      const dotGit = await lst(join(p, '.git'));
      if (dotGit) { if (dotGit.isDirectory()) repos.push(p); continue; }
      if (depth < DEPTH) await visit(p, depth + 1);
    }
  };
  await visit(root, 1);
}

// One repo's unpushed branches and dirty checkouts. Throws when git fails
// in a way that is not an answer (a timeout, a broken repo): the caller
// passes the repo over.
async function scanRepo(c: Ctx, repo: string): Promise<{ unpushed: Unpushed[]; dirty: Dirty[] }> {
  const git = (cwd: string, args: string[]) => hardGit(cwd, args, { timeout: c.timeout }, c.run);
  const unpushed: Unpushed[] = [], dirty: Dirty[] = [];
  // every local branch with its upstream and how far ahead it is, and
  // where origin's HEAD points: one read of the refs
  const out = await git(repo, ['for-each-ref', `--format=${REFS}`, 'refs/heads', ORIGIN_HEAD]);
  const heads = new Set<string>();
  let originHead = '';
  for (const line of out.split('\n')) {
    const [ref, upstream, track, symref] = line.split('\0');
    if (ref === ORIGIN_HEAD) { originHead = symref ?? ''; continue; }
    if (!ref?.startsWith(HEADS)) continue;
    heads.add(ref);
    const branch = ref.slice(HEADS.length);
    let ahead: number;
    // an upstream that is gone is no upstream
    if (upstream && !/\bgone\b/.test(track ?? '')) ahead = Number(/ahead (\d+)/.exec(track ?? '')?.[1] ?? 0);
    else ahead = Number.parseInt(await git(repo, ['rev-list', '--count', ref, '--not', '--remotes']), 10) || 0;
    if (ahead > 0) unpushed.push({ repo, branch, ahead });
  }
  const all = await listWorktrees(repo, c.run);
  if (!all.length) throw new Error('git worktree list failed');
  // the default branch: the local one origin's HEAD names, else main or
  // master, else whatever the main checkout is on
  const named = originHead.startsWith('refs/remotes/origin/') ? HEADS + originHead.slice(20) : '';
  const base = heads.has(named) ? named : originHead
    || [`${HEADS}main`, `${HEADS}master`].find(h => heads.has(h)) || all[0].head;
  for (const [i, w] of all.entries()) {
    const path = i === 0 ? repo : w.path;
    if (c.hostRoots.some(h => inside(path, h) || inside(h, path))) continue;
    if (!(await lst(path))?.isDirectory()) continue;   // a worktree whose directory is gone
    const lines = (await git(path, ['status', '--porcelain', '--ignore-submodules=dirty'])).split('\n').filter(Boolean);
    const untracked = lines.filter(l => l.startsWith('??')).length;
    const why: string[] = [];
    if (lines.length > untracked) why.push(`${lines.length - untracked} uncommitted`);
    if (untracked) why.push(`${untracked} untracked`);
    if (i > 0 && !/^0+$/.test(w.head) && !/^0+$/.test(base) && await unmerged(git, repo, w.head, base)) why.push('unmerged');
    if (why.length) dirty.push({ path, why: why.join(', ') });
  }
  return { unpushed, dirty };
}

// does [head] hold commits that are not on [base], merged or cherry-picked
// (as worktrees.ts counts them)?
async function unmerged(git: (cwd: string, args: string[]) => Promise<string>, repo: string, head: string, base: string): Promise<boolean> {
  try { await git(repo, ['merge-base', '--is-ancestor', head, base]); return false; }
  catch (e: any) { if (e?.code !== 1) throw e; }   // 1: not an ancestor; anything else is a failure
  return (await git(repo, ['cherry', base, head])).split('\n').some(l => l.startsWith('+'));
}

/** What retiring this machine now would lose. [stop] ends it between two repos. */
export async function scanDrain(d: DrainDeps, stop: () => boolean = () => false): Promise<Drain> {
  const c: Ctx = {
    run: d.run ?? runFile, timeout: d.timeoutMs ?? GIT_MS,
    hostRoots: (d.hostRoots ?? []).map(h => resolve(h)),
    unpushed: [], dirty: [], skipped: 0,
  };
  const repos: string[] = [];
  const budget = { left: MAX_DIRS };
  for (const r of d.roots) {
    const root = resolve(r);
    // a host root further down is stepped around by the walk
    if (c.hostRoots.some(h => inside(root, h))) continue;
    await walk(c, root, repos, budget);
  }
  for (const repo of [...new Set(repos)]) {
    if (stop()) break;
    try {
      const got = await scanRepo(c, repo);
      c.unpushed.push(...got.unpushed);
      c.dirty.push(...got.dirty);
    } catch { c.skipped++; }
  }
  const live = d.sessions?.() ?? [];
  const max = d.max ?? MAX_LISTED;
  return {
    sessions: live.map(({ key, controller, cwd, working }) => ({ key, controller, cwd, working })),
    unpushed: c.unpushed.slice(0, max), unpushedMore: Math.max(0, c.unpushed.length - max),
    dirty: c.dirty.slice(0, max), dirtyMore: Math.max(0, c.dirty.length - max),
    jobs: live.flatMap(s => (s.jobs ?? []).map(({ host, id }) => ({ host, id }))),
    checkpoints: live.filter(s => s.checkpoints).length,
    skipped: c.skipped,
  };
}

const count = (n: number, one: string, many = `${one}s`) => `${n} ${n === 1 ? one : many}`;

// Not an agent: one scan, one output, then done. Its opts are not read;
// kill stops it between two repos; send and permission are ignored.
export class DrainSession implements DriverSession {
  readonly events = new EventEmitter();
  private killed = false;

  constructor(private d: DrainDeps) {
    queueMicrotask(() => void this.go());
  }

  private end(status: 'done' | 'failed' | 'killed', detail: string) { this.events.emit('status', { status, detail }); }

  private async go() {
    try {
      this.events.emit('status', { status: 'running', detail: 'looking for work that would be lost' });
      const drain = await scanDrain(this.d, () => this.killed);
      if (this.killed) return this.end('killed', 'drain check stopped');
      this.events.emit('output', { content: JSON.stringify({ drain }) });
      const found = [
        drain.sessions.length ? count(drain.sessions.length, 'live session') : '',
        drain.unpushed.length ? count(drain.unpushed.length + drain.unpushedMore, 'unpushed branch', 'unpushed branches') : '',
        drain.dirty.length ? count(drain.dirty.length + drain.dirtyMore, 'checkout') + ' with work in it' : '',
        drain.jobs.length ? count(drain.jobs.length, 'remote job') : '',
        drain.checkpoints ? count(drain.checkpoints, 'session') + ' with checkpoints' : '',
        drain.skipped ? count(drain.skipped, 'repo') + ' not read' : '',
      ].filter(Boolean);
      this.end('done', found.length ? found.join(', ') : 'nothing to drain');
    } catch (e) {
      this.end('failed', `drain check failed: ${errLine(e)}`);
    }
  }

  send(): void {}
  answerPermission(): void {}
  kill(): void { this.killed = true; }
}
