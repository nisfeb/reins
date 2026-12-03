// Before a machine is retired: the drain-scan pseudo-agent. A session
// started with it looks once at what would be lost if this machine went
// away now, says it in one output, and ends:
//   sessions     the live agent sessions here, and whether each is working
//   unpushed     under projectRoots, each repo's local branches with commits
//                not on their upstream, or on no remote at all, and a main
//                checkout's detached HEAD with commits no branch or remote
//                has (its branch reads "detached HEAD")
//   dirty        main checkouts and linked worktrees with uncommitted or
//                untracked files, a repo's stashes, and worktrees whose
//                commits are not on the repo's default branch. First in
//                it, every place the scan could not look at, its why
//                beginning "not scanned:"
//   skipped      how many places were not looked at: a repo whose git
//                failed or hung, and each "not scanned:" row of dirty
//   jobs         the remote jobs live sessions still watch on project hosts
//   checkpoints  how many live sessions have files a rewind could restore
// It only reads: nothing is fetched, written or removed, and git runs with
// optional locks off (git.ts), with no shell and a timeout. A repo whose
// git fails or hangs is passed over and counted, never fatal. Project host
// roots are remote mounts: nothing under one is read. Symlinks are never
// followed.
//
// Whatever the scan did not look at is counted in skipped, so the answer
// is never "nothing" by omission: a directory that could not be read, the
// rest of the roots once MAX_DIRS directories were walked, a checkout with
// a project host root inside it (its refs are read, its files are not), and
// a linked worktree whose repo cannot be found. Not looked for at all, and
// not counted: repos deeper than DEPTH, and ones in hidden directories,
// in node_modules or behind a symlink.
import { EventEmitter } from 'node:events';
import { lstat, readdir, realpath } from 'node:fs/promises';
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
  skipped: number;                               // places not looked at: repos whose git failed or hung, and dirty's "not scanned:" rows
}

export interface DrainDeps {
  roots: string[];                 // cfg.projectRoots
  hostRoots?: string[];            // cfg.projectHosts roots: never read
  run?: Run;
  sessions?: () => DrainLive[];    // the live agent sessions
  max?: number;                    // unpushed branches, and dirty checkouts, listed at most
  timeoutMs?: number;              // one git call's
  maxDirs?: number;                // directories one scan walks at most
}

const DEPTH = 3;                   // how far under a root repos are looked for (as reports.ts)
const MAX_DIRS = 20_000;           // directories one scan walks at most
const MAX_LISTED = 50;
const GIT_MS = 10_000;
const REFS = '%(refname)%00%(upstream)%00%(upstream:track)%00%(symref)';
const HEADS = 'refs/heads/', ORIGIN_HEAD = 'refs/remotes/origin/HEAD', STASH = 'refs/stash';
export const DETACHED = 'detached HEAD';       // an Unpushed's branch when it is no branch
export const NOT_SCANNED = 'not scanned: ';    // how a Dirty's why begins when the place was not looked at

const inside = (p: string, root: string) => p === root || p.startsWith(root + sep);
const lst = (p: string): Promise<Stats | null> => lstat(p).catch(() => null);
const gone = (e: any) => e?.code === 'ENOENT' || e?.code === 'ENOTDIR';
const errCode = (e: any) => (typeof e?.code === 'string' ? e.code : errLine(e));

interface Ctx {
  run: Run; timeout: number; hostRoots: string[];
  unpushed: Unpushed[]; dirty: Dirty[]; skipped: number;
  unread: Dirty[];                 // the places not looked at, each counted in skipped
}
// [path] was not looked at: said, and counted
function unread(c: Ctx, path: string, why: string) {
  c.skipped++;
  c.unread.push({ path, why: NOT_SCANNED + why });
}

// what [dir]/.git is: a directory (a main checkout), something else (a
// linked worktree's file), or nothing; undefined when that cannot be told
// (then [dir] is counted as not looked at)
async function dotGitOf(c: Ctx, dir: string): Promise<'repo' | 'linked' | null | undefined> {
  try { return (await lstat(join(dir, '.git'))).isDirectory() ? 'repo' : 'linked'; }
  catch (e) {
    if (gone(e)) return null;
    unread(c, dir, `it could not be read (${errCode(e)})`);
    return undefined;
  }
}

// the main checkouts (a .git directory inside) under [root], DEPTH levels
// down, stopping at the first one; hidden directories, node_modules,
// symlinks and project host roots (and what is under one) are not entered.
// A linked worktree (its .git a file) goes in [linked]: it is reached
// through its repo, wherever that is. A directory that cannot be read, and
// the first one the budget left out, are counted as not looked at.
interface Budget { left: number; max: number; out?: string }
async function walk(c: Ctx, root: string, repos: string[], linked: string[], budget: Budget): Promise<void> {
  const visit = async (dir: string, depth: number): Promise<void> => {
    if (budget.left <= 0) { budget.out ??= dir; return; }
    budget.left--;
    let ents;
    try { ents = await readdir(dir, { withFileTypes: true }); }
    catch (e) {
      if (!gone(e)) unread(c, dir, `it could not be read (${errCode(e)})`);
      return;
    }
    for (const e of ents) {
      if (!e.isDirectory() || e.name.startsWith('.') || e.name === 'node_modules') continue;   // a symlink is not one
      const p = join(dir, e.name);
      if (c.hostRoots.some(h => inside(p, h))) continue;
      const dotGit = await dotGitOf(c, p);
      if (dotGit === undefined) continue;
      if (dotGit) { (dotGit === 'repo' ? repos : linked).push(p); continue; }
      if (depth < DEPTH) await visit(p, depth + 1);
    }
  };
  await visit(root, 1);
}

// One repo's unpushed branches and dirty checkouts. Throws when git fails
// in a way that is not an answer (a timeout, a broken repo): the caller
// passes the repo over.
async function scanRepo(c: Ctx, repo: string): Promise<{ unpushed: Unpushed[]; dirty: Dirty[]; unread: Dirty[] }> {
  const git = (cwd: string, args: string[]) => hardGit(cwd, args, { timeout: c.timeout }, c.run);
  const count = async (args: string[]) => Number.parseInt(await git(repo, ['rev-list', '--count', ...args]), 10) || 0;
  const unpushed: Unpushed[] = [], dirty: Dirty[] = [], unread: Dirty[] = [];
  // every local branch with its upstream and how far ahead it is, where
  // origin's HEAD points, and whether anything is stashed: one read of the refs
  const out = await git(repo, ['for-each-ref', `--format=${REFS}`, 'refs/heads', ORIGIN_HEAD, STASH]);
  const heads = new Set<string>();
  let originHead = '', stashed = false;
  for (const line of out.split('\n')) {
    const [ref, upstream, track, symref] = line.split('\0');
    if (ref === ORIGIN_HEAD) { originHead = symref ?? ''; continue; }
    if (ref === STASH) { stashed = true; continue; }
    if (!ref?.startsWith(HEADS)) continue;
    heads.add(ref);
    const branch = ref.slice(HEADS.length);
    let ahead: number;
    // an upstream that is gone is no upstream
    if (upstream && !/\bgone\b/.test(track ?? '')) ahead = Number(/ahead (\d+)/.exec(track ?? '')?.[1] ?? 0);
    else ahead = await count([ref, '--not', '--remotes']);
    if (ahead > 0) unpushed.push({ repo, branch, ahead });
  }
  const all = await listWorktrees(repo, c.run);
  if (!all.length) throw new Error('git worktree list failed');
  // a main checkout on no branch: the commits only its HEAD holds
  if (!all[0].branch && !/^0+$/.test(all[0].head)) {
    const ahead = await count([all[0].head, '--not', '--branches', '--remotes']);
    if (ahead > 0) unpushed.push({ repo, branch: DETACHED, ahead });
  }
  // stashes are the repo's, whichever worktree made them, and are never
  // pushed: one for each entry of the stash's log (one when it has no log)
  const stashes = stashed ? Math.max(1, await count(['--walk-reflogs', STASH]).catch(() => 1)) : 0;
  // the default branch: the local one origin's HEAD names, else main or
  // master, else whatever the main checkout is on
  const named = originHead.startsWith('refs/remotes/origin/') ? HEADS + originHead.slice(20) : '';
  const base = heads.has(named) ? named : originHead
    || [`${HEADS}main`, `${HEADS}master`].find(h => heads.has(h)) || all[0].head;
  for (const [i, w] of all.entries()) {
    const path = i === 0 ? repo : w.path;
    const why: string[] = [];
    if (i === 0 && stashes) why.push(`${stashes} ${stashes === 1 ? 'stash' : 'stashes'}`);
    if (c.hostRoots.some(h => inside(path, h))) continue;
    if (!(await lst(path))?.isDirectory()) {            // a worktree whose directory is gone
      if (why.length) dirty.push({ path, why: why.join(', ') });
      continue;
    }
    // a status would read into the host root: the refs above are all that is read
    const holds = c.hostRoots.find(h => inside(h, path));
    if (holds) unread.push({ path, why: `${NOT_SCANNED}the project host root ${holds} is inside it, so its files were not read` });
    else {
      const lines = (await git(path, ['status', '--porcelain', '--ignore-submodules=dirty'])).split('\n').filter(Boolean);
      const untracked = lines.filter(l => l.startsWith('??')).length;
      if (lines.length > untracked) why.push(`${lines.length - untracked} uncommitted`);
      if (untracked) why.push(`${untracked} untracked`);
    }
    if (i > 0 && !/^0+$/.test(w.head) && !/^0+$/.test(base) && await unmerged(git, repo, w.head, base)) why.push('unmerged');
    if (why.length) dirty.push({ path, why: why.join(', ') });
  }
  return { unpushed, dirty, unread };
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
    unpushed: [], dirty: [], skipped: 0, unread: [],
  };
  const repos: string[] = [], linked: string[] = [];
  const max = Math.max(0, d.maxDirs ?? MAX_DIRS);
  const budget: Budget = { left: max, max };
  for (const r of d.roots) {
    const root = resolve(r);
    // a host root further down is stepped around by the walk
    if (c.hostRoots.some(h => inside(root, h))) continue;
    // a root may be a checkout itself: then it is the repo, and nothing under it is walked
    const dotGit = await dotGitOf(c, root);
    if (dotGit === undefined) continue;
    if (dotGit) (dotGit === 'repo' ? repos : linked).push(root);
    else await walk(c, root, repos, linked, budget);
  }
  if (budget.out !== undefined) {
    unread(c, budget.out, `the scan stops after ${budget.max} directories: this one and the ones after it were not looked at`);
  }
  // a linked worktree is scanned with its repo, also when that lies outside the roots
  for (const w of linked) {
    if (stop()) break;
    const main = (await listWorktrees(w, c.run))[0]?.path;
    if (!main) unread(c, w, 'it is a linked worktree whose repository could not be found');
    else if (c.hostRoots.some(h => inside(resolve(main), h))) unread(c, w, `its repository ${main} is under a project host root`);
    else repos.push(main);
  }
  const seen = new Set<string>();
  for (const repo of repos) {
    if (stop()) break;
    const real = await realpath(repo).catch(() => repo);
    if (seen.has(real)) continue;
    seen.add(real);
    try {
      const got = await scanRepo(c, repo);
      c.unpushed.push(...got.unpushed);
      c.dirty.push(...got.dirty);
      c.unread.push(...got.unread);
      c.skipped += got.unread.length;
    } catch { c.skipped++; }
  }
  const live = d.sessions?.() ?? [];
  const cap = d.max ?? MAX_LISTED;
  // what was not looked at first: the cap never hides it
  const dirty = [...c.unread, ...c.dirty];
  return {
    sessions: live.map(({ key, controller, cwd, working }) => ({ key, controller, cwd, working })),
    unpushed: c.unpushed.slice(0, cap), unpushedMore: Math.max(0, c.unpushed.length - cap),
    dirty: dirty.slice(0, cap), dirtyMore: Math.max(0, dirty.length - cap),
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
      // dirty's "not scanned:" rows are the skipped ones, said as such
      const work = drain.dirty.length + drain.dirtyMore - drain.dirty.filter(x => x.why.startsWith(NOT_SCANNED)).length;
      const found = [
        drain.sessions.length ? count(drain.sessions.length, 'live session') : '',
        drain.unpushed.length ? count(drain.unpushed.length + drain.unpushedMore, 'unpushed branch', 'unpushed branches') : '',
        work ? count(work, 'checkout') + ' with work in it' : '',
        drain.jobs.length ? count(drain.jobs.length, 'remote job') : '',
        drain.checkpoints ? count(drain.checkpoints, 'session') + ' with checkpoints' : '',
        drain.skipped ? count(drain.skipped, 'place') + ' not looked at' : '',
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
