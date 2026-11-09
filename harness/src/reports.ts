// Report builders: what this machine has free, and which git projects it holds.
import { cpus, loadavg, totalmem, freemem, homedir } from 'node:os';
import { lstatSync, readFileSync, readdirSync, statfsSync, existsSync } from 'node:fs';
import { basename, join, relative } from 'node:path';
import { execFile } from 'node:child_process';
import { realpath } from 'node:fs/promises';
import { promisify } from 'node:util';
import { git as hardGit } from './git.js';

const execFileP = promisify(execFile);

export interface MachineReport {
  cores: number; load1: number; memTotalMb: number; memFreeMb: number;
  diskFreeMb: number; liveSessions: number; accounts: string[];
}
// Health fields the machine report carries beside it (v0.2.0); an older
// desk ignores them.
export interface HealthExtras { pierMb: number; uptimeS: number; comet: string }

// Runs a program with no shell; rejects on a non-zero exit like execFile.
export type Run = (cmd: string, args: string[], opts?: { timeout?: number; cwd?: string; env?: NodeJS.ProcessEnv })
  => Promise<{ stdout: string; stderr?: string }>;
export const runFile: Run = (cmd, args, opts = {}) =>
  execFileP(cmd, args, { encoding: 'utf8', timeout: opts.timeout ?? 30_000, cwd: opts.cwd, env: opts.env });
// a failed run's first line of stderr, else of its message
export const errLine = (e: any): string => String(e?.stderr || e?.message || e).trim().split('\n')[0];

// The pier's size in MB from du; 0 without a pier or when du fails. A pier
// is often reached through a ~/piers symlink, which du would measure as
// itself (about nothing), so the real path is measured.
export async function pierMb(pier: string | undefined, run: Run = runFile): Promise<number> {
  if (!pier) return 0;
  try {
    const real = await realpath(pier).catch(() => pier);
    const { stdout } = await run('du', ['-sm', real], { timeout: 60_000 });
    return Number.parseInt(stdout, 10) || 0;
  } catch { return 0; }
}

// What `systemctl --user is-active reins-comet` prints ("active",
// "inactive", "failed", ...), which it also prints on a non-zero exit;
// '' when systemctl is missing or prints nothing.
export async function cometStatus(run: Run = runFile): Promise<string> {
  try {
    const { stdout } = await run('systemctl', ['--user', 'is-active', 'reins-comet'], { timeout: 5_000 });
    return stdout.trim();
  } catch (e: any) {
    return typeof e?.stdout === 'string' ? e.stdout.trim() : '';
  }
}
export interface ProjectInfo {
  name: string; path: string; branch: string; dirty: boolean; ahead: number; behind: number;
  lastCommit: number;   // unix seconds of the HEAD commit, 0 if none
}

function meminfoKb(text: string, key: string): number | null {
  const m = text.match(new RegExp(`^${key}:\\s+(\\d+) kB`, 'm'));
  return m ? Number(m[1]) : null;
}

export function machineReport(accounts: string[], live: number,
                              read: (p: string) => string = p => readFileSync(p, 'utf8')): MachineReport {
  let total = Math.floor(totalmem() / 1024), avail = Math.floor(freemem() / 1024);
  try {
    const mi = read('/proc/meminfo');
    total = meminfoKb(mi, 'MemTotal') ?? total;
    avail = meminfoKb(mi, 'MemAvailable') ?? avail;
  } catch { /* not linux: os values */ }
  let diskFreeMb = 0;
  try { const s = statfsSync(homedir()); diskFreeMb = Math.floor(s.bavail * s.bsize / 1048576); } catch { /* 0 */ }
  return {
    cores: cpus().length,
    load1: Math.round(loadavg()[0] * 100),
    memTotalMb: Math.floor(total / 1024),
    memFreeMb: Math.floor(avail / 1024),
    diskFreeMb,
    liveSessions: live,
    accounts,
  };
}

export function parseGitStatus(out: string) {
  let branch = '', ahead = 0, behind = 0, dirty = false;
  for (const line of out.split('\n')) {
    if (line.startsWith('# branch.head ')) branch = line.slice(14);
    else if (line.startsWith('# branch.ab ')) {
      const m = line.match(/\+(\d+) -(\d+)/);
      if (m) { ahead = Number(m[1]); behind = Number(m[2]); }
    } else if (line && !line.startsWith('#')) dirty = true;
  }
  return { branch, dirty, ahead, behind };
}

// A session's git state (F2): branch, ahead/behind the upstream (0 when there
// is none), the count of dirty working-tree entries, and commits made since
// the session's start sha. READ-ONLY; no push. Keep the shape additive: an
// older desk omits it, so the ship must tolerate its absence.
export interface GitState { branch: string; ahead: number; behind: number; dirty: number; commits: number }

// The cwd HEAD sha, or undefined when there is none (no git, no commits).
export async function gitHeadSha(cwd: string, run: Run = runFile): Promise<string | undefined> {
  try { return (await hardGit(cwd, ['rev-parse', 'HEAD'], { timeout: 10_000 }, run)).trim() || undefined; }
  catch { return undefined; }
}

// Compute the git state of [cwd]; null when it is not a git work tree (or git
// is missing). [startSha] is the cwd HEAD at session start; commits counts
// HEAD since it (0 when unknown or none). Each git call is bounded and its
// failure tolerated, so a half-set-up repo still reports what it can.
export async function sessionGitState(cwd: string, startSha?: string, run: Run = runFile): Promise<GitState | null> {
  const git = async (args: string[]): Promise<string | null> => {
    try { return await hardGit(cwd, args, { timeout: 10_000 }, run); }
    catch { return null; }
  };
  const branchOut = await git(['rev-parse', '--abbrev-ref', 'HEAD']);
  if (branchOut === null) return null;   // not a git work tree
  const branch = branchOut.trim();
  let ahead = 0, behind = 0;
  // @{upstream} throws when there is no upstream: tolerate it (counts stay 0)
  const ab = await git(['rev-list', '--count', '--left-right', '@{upstream}...HEAD']);
  if (ab) {
    const m = ab.trim().match(/^(\d+)\s+(\d+)$/);
    if (m) { behind = Number(m[1]); ahead = Number(m[2]); }
  }
  const status = await git(['status', '--porcelain', '--ignore-submodules=dirty']);
  const dirty = status ? status.split('\n').filter(l => l.length > 0).length : 0;
  let commits = 0;
  if (startSha) {
    const made = await git(['rev-list', '--count', `${startSha}..HEAD`]);
    if (made) commits = Number.parseInt(made.trim(), 10) || 0;
  }
  return { branch, ahead, behind, dirty, commits };
}

// ponytail: walks at most 3 levels and stops at the first .git; nested repos
// inside a repo are not reported. A root is never a project itself, even
// when it is a git repo (beast's ~/software/personal is one).
function linkedWorktree(dotGit: string): boolean {
  try {
    if (!lstatSync(dotGit).isFile()) return false;
    return /^gitdir: .*\/worktrees\/[^/]+\s*$/m.test(readFileSync(dotGit, 'utf8').slice(0, 4096));
  } catch { return false; }
}

// A linked worktree (its .git is a file pointing into another repo's
// worktrees) is that repo's work in progress, not a project of its own:
// listed, a repo with a hundred worktrees buries itself in the picker.
function findRepos(dir: string, depth: number, out: string[], isRoot = false): void {
  if (!isRoot && existsSync(join(dir, '.git'))) {
    if (!linkedWorktree(join(dir, '.git'))) out.push(dir);
    return;
  }
  if (depth === 0) return;
  let ents;
  try { ents = readdirSync(dir, { withFileTypes: true }); } catch { return; }
  for (const e of ents) {
    if (e.isDirectory() && !e.name.startsWith('.') && e.name !== 'node_modules')
      findRepos(join(dir, e.name), depth - 1, out);
  }
}

export async function scanProjects(roots: string[], run: Run = runFile): Promise<ProjectInfo[]> {
  const out: ProjectInfo[] = [];
  for (const root of roots) {
    if (!existsSync(root)) continue;
    const repos: string[] = [];
    findRepos(root, 3, repos, true);
    for (const path of repos) {
      let st = { branch: '', dirty: false, ahead: 0, behind: 0 };
      try {
        st = parseGitStatus(await hardGit(path, ['status', '--porcelain=v2', '--branch', '--ignore-submodules=dirty'],
          { timeout: 10_000 }, run));
      } catch { /* report the repo with blank status */ }
      let lastCommit = 0;
      try {
        const stdout = await hardGit(path, ['log', '-1', '--format=%ct'], { timeout: 10_000 }, run);
        lastCommit = Number.parseInt(stdout.trim(), 10) || 0;
      } catch { /* no commits yet */ }
      out.push({ name: `${basename(root)}/${relative(root, path)}`, path, ...st, lastCommit });
    }
  }
  return out;
}
