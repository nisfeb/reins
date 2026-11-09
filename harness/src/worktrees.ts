// Worktrees a session leaves behind. Agents make git worktrees (Claude
// Code's own under .claude/worktrees, or `git worktree add` anywhere) and
// never remove them; each holds a full build. When a session is ended on
// purpose, the worktrees of its repo made while it ran are removed if
// nothing would be lost: clean, their commits already on the main
// worktree's HEAD, and no process working in them. A worktree is only
// known to be the session's if no other live session of the repo could
// have made it: one that appeared after that session's start stays.
import { readdirSync, readlinkSync } from 'node:fs';
import { sep } from 'node:path';
import { errLine, runFile, type Run } from './reports.js';
import { git as hardGit } from './git.js';

export interface Worktree { path: string; head: string; branch?: string; locked?: boolean }

// hardened (git.ts): the repo is the agent's; [also] are other worktrees
// whose config a git started here reads (worktree remove's status)
const git = (run: Run, cwd: string, args: string[], also?: string[]) =>
  hardGit(cwd, args, { timeout: 30_000, also }, run);

// every worktree of [cwd]'s repo, the main one first; [] outside git
export async function listWorktrees(cwd: string, run: Run = runFile): Promise<Worktree[]> {
  let out: string;
  try { out = await git(run, cwd, ['worktree', 'list', '--porcelain']); } catch { return []; }
  const all: Worktree[] = [];
  for (const block of out.split('\n\n')) {
    const w: Partial<Worktree> = {};
    for (const line of block.split('\n')) {
      if (line.startsWith('worktree ')) w.path = line.slice(9);
      else if (line.startsWith('HEAD ')) w.head = line.slice(5);
      else if (line.startsWith('branch refs/heads/')) w.branch = line.slice(18);
      else if (line === 'locked' || line.startsWith('locked ')) w.locked = true;
    }
    if (w.path && w.head) all.push(w as Worktree);
  }
  return all;
}

const inside = (dir: string, root: string) => dir === root || dir.startsWith(root + sep);

// the working directories of every process we can see; null where /proc is
// not there to ask (then nothing counts as unused)
export function processCwds(): string[] | null {
  let pids: string[];
  try { pids = readdirSync('/proc').filter(p => /^\d+$/.test(p)); } catch { return null; }
  const cwds: string[] = [];
  for (const p of pids) {
    try { cwds.push(readlinkSync(`/proc/${p}/cwd`)); } catch { /* gone, or not ours */ }
  }
  return cwds;
}

// Why removing [w] would lose something git holds only there: null when it
// is clean and its commits are on [main]'s HEAD (merged, or cherry-picked).
// Shared by the end-of-session reap and the reclaim scan.
export async function unsafeToRemove(run: Run, w: Worktree, main: Worktree): Promise<string | null> {
  // git would refuse to remove one with submodules, after a status of
  // its own that looks inside them, where the submodules' filters are
  // not blanked: never get that far
  let staged: string;
  try { staged = await git(run, w.path, ['ls-files', '--stage']); } catch { return 'git ls-files failed'; }
  if (staged.split('\n').some(l => l.startsWith('160000 '))) return 'it has submodules';
  let status: string;
  try { status = await git(run, w.path, ['status', '--porcelain']); } catch { return 'git status failed'; }
  if (status.trim()) return 'uncommitted changes';
  if (w.head === main.head) return null;
  try { await git(run, main.path, ['merge-base', '--is-ancestor', w.head, main.head]); return null; }
  catch { /* not an ancestor: maybe cherry-picked */ }
  let cherry: string;
  try { cherry = await git(run, main.path, ['cherry', main.head, w.head]); } catch { return 'not merged'; }
  return cherry.split('\n').some(l => l.startsWith('+')) ? 'commits not on the main checkout' : null;
}

export interface ReapDeps {
  run?: Run;
  cwds?: () => string[] | null;   // where processes work now
  busy?: string[];                // other live sessions' cwds
  // other live sessions: their cwd, their repo's worktrees at their
  // start (undefined while not known), and the directories of the files
  // their checkpoints cover (a rewind restores into them)
  others?: Array<{ cwd: string; before?: Set<string>; edited?: string[] }>;
  // directories that must outlive any worktree: the Claude accounts'
  // config dirs, where the checkpoints' backups are kept
  protect?: string[];
  say?: (line: string) => void;
}

// Remove the worktrees of [cwd]'s repo not in [before] (the paths at the
// session's start) that lose nothing. Returns the paths removed.
export async function reapWorktrees(cwd: string, before: Set<string>, d: ReapDeps = {}): Promise<string[]> {
  const run = d.run ?? runFile;
  const say = d.say ?? (() => {});
  const all = await listWorktrees(cwd, run);
  if (all.length < 2) return [];
  const main = all[0];
  const fresh = all.slice(1).filter(w => !before.has(w.path));
  if (!fresh.length) return [];
  const cwds = (d.cwds ?? processCwds)();
  if (cwds === null) return [];
  // the other live sessions working in this repo
  const peers = (d.others ?? []).filter(o => o.before?.has(main.path) || all.some(w => inside(o.cwd, w.path)));
  const removed: string[] = [];
  for (const w of fresh) {
    const why = await keep(w);
    if (why) { say(`kept worktree ${w.path}: ${why}`); continue; }
    try {
      await git(run, main.path, ['worktree', 'remove', w.path], [w.path]);
    } catch (e: any) {
      say(`kept worktree ${w.path}: ${errLine(e)}`);
      continue;
    }
    removed.push(w.path);
    say(`removed worktree ${w.path}`);
    // its branch goes too when git agrees it is merged (-d, never -D)
    if (w.branch) { try { await git(run, main.path, ['branch', '-d', w.branch]); } catch { /* kept */ } }
  }
  return removed;

  async function keep(w: Worktree): Promise<string | null> {
    if (inside(cwd, w.path) || (d.busy ?? []).some(c => inside(c, w.path))) return 'a session works in it';
    if (cwds!.some(c => inside(c, w.path))) return 'a process works in it';
    if ((d.protect ?? []).some(p => inside(p, w.path))) return 'a Claude account\'s files are in it';
    if ((d.others ?? []).some(o => (o.edited ?? []).some(e => inside(e, w.path)))) return 'a live session can rewind files in it';
    if (peers.some(o => !o.before?.has(w.path))) return 'another session may have made it';
    return unsafeToRemove(run, w, main);
  }
}
