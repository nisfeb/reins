// Report builders: what this machine has free, and which git projects it holds.
import { cpus, loadavg, totalmem, freemem, homedir } from 'node:os';
import { readFileSync, readdirSync, statfsSync, existsSync } from 'node:fs';
import { basename, join, relative } from 'node:path';
import { execFile } from 'node:child_process';
import { realpath } from 'node:fs/promises';
import { promisify } from 'node:util';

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

// ponytail: walks at most 3 levels and stops at the first .git; nested repos
// inside a repo are not reported. A root is never a project itself, even
// when it is a git repo (beast's ~/software/personal is one).
function findRepos(dir: string, depth: number, out: string[], isRoot = false): void {
  if (!isRoot && existsSync(join(dir, '.git'))) { out.push(dir); return; }
  if (depth === 0) return;
  let ents;
  try { ents = readdirSync(dir, { withFileTypes: true }); } catch { return; }
  for (const e of ents) {
    if (e.isDirectory() && !e.name.startsWith('.') && e.name !== 'node_modules')
      findRepos(join(dir, e.name), depth - 1, out);
  }
}

export async function scanProjects(roots: string[]): Promise<ProjectInfo[]> {
  const out: ProjectInfo[] = [];
  for (const root of roots) {
    if (!existsSync(root)) continue;
    const repos: string[] = [];
    findRepos(root, 3, repos, true);
    for (const path of repos) {
      let st = { branch: '', dirty: false, ahead: 0, behind: 0 };
      try {
        const { stdout } = await execFileP('git', ['-C', path, 'status', '--porcelain=v2', '--branch'],
          { encoding: 'utf8', timeout: 10_000 });
        st = parseGitStatus(stdout);
      } catch { /* report the repo with blank status */ }
      let lastCommit = 0;
      try {
        const { stdout } = await execFileP('git', ['-C', path, 'log', '-1', '--format=%ct'],
          { encoding: 'utf8', timeout: 10_000 });
        lastCommit = Number.parseInt(stdout.trim(), 10) || 0;
      } catch { /* no commits yet */ }
      out.push({ name: `${basename(root)}/${relative(root, path)}`, path, ...st, lastCommit });
    }
  }
  return out;
}
