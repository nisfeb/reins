// A worktree per task. A Claude session the task loop starts (its opts
// carry the task id) in a repo's main checkout works in a git worktree of
// its own instead, so two tasks of one project, or a task and its human,
// never share a working tree:
//   <repo parent>/<repo name>-task-<tag>   on branch task/<tag>
// from the repo's HEAD, [tag] the first 8 characters of the task id. A task
// prompted again after its session ended gets the same worktree back.
//
// It is made before its session starts, so the end-of-session reap
// (worktrees.ts), which only takes what appeared during a session, never
// sees it. The ones made here are kept in a small file beside the config
// and swept: one goes when no session or process works in it, it is clean
// and its commits are on the main checkout's HEAD (merged or cherry-picked),
// by the reap's own rule (unsafeToRemove), never forced, its branch with -d.
// Anything else stays for the human. All git is the hardened one (git.ts).
import { existsSync, readFileSync, renameSync, writeFileSync } from 'node:fs';
import { basename, dirname, join, resolve, sep } from 'node:path';
import { errLine, runFile, type Run } from './reports.js';
import { git as hardGit } from './git.js';
import { listWorktrees, processCwds, unsafeToRemove } from './worktrees.js';
import { hostFor, type ProjectHost } from './hosts.js';

// sid: the last session that worked in it, for a look at its changes
// after; cwd: where in it; claude / acpSession: that session's
// conversation, so a resume by its id starts back in this worktree
export interface TaskTree { task: string; main: string; path: string; branch: string; sid?: string; cwd?: string; claude?: string; acpSession?: string }

// where a task's session starts: [cwd] is the worktree (or the directory
// in it that matches the one asked for) when [tree] is set, else the cwd
// asked for. note goes in the session's log; tell is said to the agent.
export interface Placed { cwd: string; tree?: TaskTree; note?: string; tell?: string }

export interface PlaceOptions {
  /** Fail closed when an isolated worktree cannot be created (parallel tasks). */
  required?: boolean;
}

export interface TaskTreeDeps {
  file?: string;                   // where the made ones are kept
  create?: boolean;                // false: none are made, the kept ones still swept
  hosts?: ProjectHost[];           // project hosts: never under one
  run?: Run;
  cwds?: () => string[] | null;    // where processes work now
  say?: (line: string) => void;
}

const ADD_MS = 120_000;   // a checkout of a large repo takes a while
const inside = (dir: string, root: string) => dir === root || dir.startsWith(root + sep);

// The tag a task id gives: the first 8 characters of a @uv ("0v1a.bcdef…"),
// dots dropped. null for anything else, so nothing a start's opts hold
// reaches a path or a branch name unchecked.
export function taskTag(id: unknown): string | null {
  if (typeof id !== 'string' || !/^0v[0-9a-v]+(\.[0-9a-v]+)*$/.test(id)) return null;
  return id.slice(2).replace(/\./g, '').slice(0, 8);
}

export function treeTell(t: TaskTree): string {
  return [
    `You are working in a git worktree made for this task: ${t.path}, on branch ${t.branch}, a worktree of ${t.main}.`,
    `Do the task here and commit your work on ${t.branch}. Do not switch this worktree to another branch, and do not edit or commit in ${t.main}: a human reviews this branch and merges it.`,
  ].join('\n');
}

export class TaskTrees {
  private trees: TaskTree[] = [];
  private run: Run;
  private say: (line: string) => void;
  // makes and sweeps run one at a time: a sweep never removes a worktree
  // a start is about to use
  private queue: Promise<unknown> = Promise.resolve();

  constructor(private d: TaskTreeDeps = {}) {
    this.run = d.run ?? runFile;
    this.say = d.say ?? (() => {});
    if (d.file && existsSync(d.file)) {
      try {
        const got = JSON.parse(readFileSync(d.file, 'utf8'));
        for (const t of Array.isArray(got?.trees) ? got.trees : []) {
          if (typeof t?.main === 'string' && typeof t.path === 'string' && typeof t.branch === 'string') this.trees.push(t);
        }
      } catch { /* unreadable: none known; they stay on disk for the human */ }
    }
  }

  all(): TaskTree[] { return [...this.trees]; }
  // the worktree session [sid] worked in last, while it is still there
  forSession(sid: string): TaskTree | undefined { return this.trees.find(t => t.sid === sid); }
  // session [sid]'s conversation is [id]: kept, for a resume by its id
  ran(sid: string, id: string, kind: 'claude' | 'acp' = 'claude'): void {
    const t = this.forSession(sid);
    if (!t) return;
    if (kind === 'acp') {
      if (t.acpSession === id) return;
      t.acpSession = id;
    } else {
      if (t.claude === id) return;
      t.claude = id;
    }
    this.save();
  }
  // A start that resumes conversation [id] with no task named (the
  // app's restart of a session) works where that conversation ran, while
  // its worktree is there: now session [sid]'s. null for any other.
  resumed(id: string, sid: string, kind?: 'claude' | 'acp'): TaskTree | null {
    const t = this.trees.find(o =>
      kind === 'claude' ? o.claude === id
        : kind === 'acp' ? o.acpSession === id
          : o.claude === id || o.acpSession === id);
    if (!t?.cwd || !existsSync(t.cwd)) return null;
    t.sid = sid;
    this.save();
    return t;
  }
  // is a worktree due for task [id] at all (before any look at the cwd)
  wanted(id: unknown, required = false): boolean { return (required || this.d.create !== false) && taskTag(id) !== null; }

  private git(cwd: string, args: string[], timeout = 30_000, also?: string[]): Promise<string> {
    return hardGit(cwd, args, { timeout, also }, this.run);
  }

  private locked<T>(f: () => Promise<T>): Promise<T> {
    const p = this.queue.then(f, f);
    this.queue = p.catch(() => {});
    return p;
  }

  private save(): void {
    if (!this.d.file) return;
    const tmp = `${this.d.file}.${process.pid}.tmp`;
    try {
      writeFileSync(tmp, JSON.stringify({ trees: this.trees }, null, 1), { mode: 0o600 });
      renameSync(tmp, this.d.file);
    } catch (e) { console.error(`[harness] keeping task worktrees in ${this.d.file}: ${e}`); }
  }

  private keep(t: TaskTree): void {
    this.trees = [...this.trees.filter(o => o.path !== t.path), t];
    this.save();
  }

  // Where the session [sid] of task [id], asked to start in [cwd], works.
  // Unless [opts.required] is true, never rejects: anything that stops the
  // worktree leaves the cwd as asked, with a note when it was a failure
  // (not when no worktree is due). When [opts.required] is true, fails
  // closed instead of falling back to the shared checkout.
  // [placed] runs before a sweep can, so the caller can mark it in use.
  place(cwd: string, id: unknown, sid: string, placed?: (p: Placed) => void, opts?: PlaceOptions): Promise<Placed> {
    const required = opts?.required === true;
    // from before git is asked until the session is in it, the worktree is
    // spoken for: freeing space runs outside this queue and sees no session
    // there yet, so it asks inHand() too
    const tag = taskTag(id);
    const want = tag && cwd ? this.pathsFor(cwd, tag) : [];
    for (const w of want) this.hand.set(w, (this.hand.get(w) ?? 0) + 1);
    const done = () => { for (const w of want) { const n = (this.hand.get(w) ?? 1) - 1; if (n > 0) this.hand.set(w, n); else this.hand.delete(w); } };
    return this.locked(async () => {
      let p: Placed;
      try { p = await this.make(cwd, id, sid, required); }
      catch (e) {
        if (required) throw new Error(`reins: failed to create isolated worktree for parallel task: ${errLine(e)}`);
        p = { cwd, note: `no worktree for this task (${errLine(e)}); working in ${cwd}` };
      }
      try { placed?.(p); } catch { /* the caller's own trouble */ }
      return p;
    }).finally(done);
  }
  private hand = new Map<string, number>();
  /** Task worktrees a start is being placed in right now. */
  inHand(): string[] { return [...this.hand.keys()]; }
  // where a task's worktree would be for a start in [cwd]: beside the
  // directory and beside each of its parents (the repo's top is not known
  // until git is asked, and the start may be in a subdirectory)
  private pathsFor(cwd: string, tag: string): string[] {
    const out: string[] = [];
    for (let d = resolve(cwd), i = 0; i < 6 && dirname(d) !== d; d = dirname(d), i++) out.push(join(dirname(d), `${basename(d)}-task-${tag}`));
    return out;
  }

  private async make(cwd: string, id: unknown, sid: string, required = false): Promise<Placed> {
    const tag = taskTag(id);
    if (!tag) {
      if (required) throw new Error('missing or invalid task id');
      return { cwd };
    }
    if (!cwd) {
      if (required) throw new Error('no working directory specified');
      return { cwd };
    }
    if (this.d.create === false) {
      if (required) throw new Error('task worktrees are disabled on this machine');
      return { cwd };
    }
    // a project host's tree is a mount of another machine: left alone
    if (hostFor(this.d.hosts ?? [], cwd)) {
      if (required) throw new Error(`${cwd} is under a remote project host`);
      return { cwd };
    }
    let top: string, gitDir: string, common: string, prefix: string;
    try {
      [top, gitDir, common, prefix] = (await this.git(cwd,
        ['rev-parse', '--path-format=absolute', '--show-toplevel', '--git-dir', '--git-common-dir', '--show-prefix'], 10_000)).split('\n');
    } catch (e) {
      if (required) throw new Error(`${cwd} is not a git repository (${errLine(e)})`);
      return { cwd };   // not a repo (or a bare one): nothing to do
    }
    if (!top || !gitDir || gitDir !== common) {
      if (required) throw new Error(!top || !gitDir ? `${cwd} is not a git working tree` : `${cwd} is already a linked worktree`);
      return { cwd };   // a linked worktree already
    }
    if (hostFor(this.d.hosts ?? [], top)) {
      if (required) throw new Error(`${top} is under a remote project host`);
      return { cwd };
    }
    const path = join(dirname(top), `${basename(top)}-task-${tag}`);
    const branch = `task/${tag}`;
    const tree: TaskTree = { task: String(id), main: top, path, branch, sid };
    const all = await listWorktrees(top, this.run);
    if (!all.length) throw new Error('git worktree list failed');
    const there = all.find(w => w.path === path);
    if (there) {
      // made for an earlier session of this task: whatever branch it is on now
      if (there.branch) tree.branch = there.branch;
    } else {
      if (existsSync(path)) throw new Error(`${path} is in the way`);
      let has = true;
      try { await this.git(top, ['rev-parse', '--verify', '--quiet', `refs/heads/${branch}`], 10_000); } catch { has = false; }
      // its branch outlives a removed worktree when its commits were
      // cherry-picked: carry on from it
      await this.git(top, ['worktree', 'add', ...(has ? [path, branch] : ['-b', branch, path, 'HEAD'])], ADD_MS);
      this.say(`made task worktree ${path} (${branch})`);
    }
    // the directory in it that matches the one asked for
    const sub = prefix ? join(path, prefix) : path;
    const at = resolve(existsSync(sub) ? sub : path);
    tree.cwd = at;
    this.keep(tree);
    return {
      cwd: at, tree, tell: treeTell(tree),
      note: `${there ? 'back in' : 'working in'} ${at} on branch ${tree.branch}, a worktree of ${top} made for this task`,
    };
  }

  // Remove the kept worktrees that lose nothing and that nobody uses:
  // [busy] gives the live sessions' cwds, asked as the sweep goes (a start
  // placed meanwhile counts). Returns the paths removed.
  sweep(busy: () => string[]): Promise<string[]> {
    return this.locked(async () => {
      const removed: string[] = [];
      if (!this.trees.length) return removed;
      const inUse = (path: string) => busy().some(c => inside(c, path));
      const cwds = (this.d.cwds ?? processCwds)();
      if (cwds === null) return removed;   // cannot tell what is in use
      for (const t of [...this.trees]) {
        const forget = () => { this.trees = this.trees.filter(o => o !== t); this.save(); };
        const all = await listWorktrees(t.main, this.run);
        if (!all.length) { if (!existsSync(t.main)) forget(); continue; }
        const main = all[0];
        const w = all.slice(1).find(o => o.path === t.path);
        // gone already (by hand, or freed as space): no longer ours to watch
        if (!w) { if (main.path === t.main) forget(); continue; }
        if (main.path !== t.main) continue;
        if (w.locked) continue;
        if (inUse(w.path) || cwds.some(c => inside(c, w.path))) continue;
        if (await unsafeToRemove(this.run, w, main)) continue;
        if (inUse(w.path)) continue;   // a session came to it while git looked
        try { await this.git(main.path, ['worktree', 'remove', w.path], 60_000, [w.path]); }
        catch (e) { this.say(`kept task worktree ${w.path}: ${errLine(e)}`); continue; }
        removed.push(w.path);
        this.say(`removed task worktree ${w.path}`);
        forget();
        // its branches go too when git agrees they are merged (-d, never -D)
        for (const b of new Set([w.branch, t.branch])) {
          if (b) { try { await this.git(main.path, ['branch', '-d', b]); } catch { /* kept */ } }
        }
      }
      return removed;
    });
  }
}
