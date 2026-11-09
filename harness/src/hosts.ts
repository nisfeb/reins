// Project hosts: projects that live on another machine. harness.json's
// projectHosts maps a local root (an sshfs mount, say) to an ssh target:
//   {"root": "~/mnt/brave", "ssh": "jegan@192.168.9.118", "port": 4141,
//    "remoteRoot": "/home/jegan/software/brave"}
// A Claude session under such a root still runs here, on this machine's
// Claude login: files are read and edited through the mount, and only
// shell commands cross, over ssh, through the tools in host-tools.ts. The
// other machine's own Claude is never run, and no Claude or Anthropic
// credential or setting of this one is sent there.
import { spawn } from 'node:child_process';
import { homedir } from 'node:os';
import { basename, isAbsolute, resolve, sep } from 'node:path';
import { runFile, type Run } from './reports.js';

export interface ProjectHost {
  root: string;          // the local root, absolute
  ssh: string;           // user@host, or a Host from ssh's own config
  port: number | null;
  remoteRoot: string;    // the same tree there: absolute, or ~/...
  mounted: boolean;      // root must be a live mount point (default true)
  list: boolean;         // its repos are offered as projects (default true)
  guard: string[];       // programs never run locally under root
}

// what a project's own environment runs: builds, tests, package managers.
// Run here they use this machine's toolchain on that machine's files (a
// local poetry once wiped the remote .venv).
export const DEFAULT_GUARD = [
  'poetry', 'pipenv', 'uv', 'pip', 'pip3', 'pytest', 'tox', 'npm', 'pnpm', 'yarn',
  'docker', 'docker-compose', 'podman', 'make', 'go', 'cargo',
];

const SSH_OK = /^[A-Za-z0-9_][A-Za-z0-9._-]*(@[A-Za-z0-9_][A-Za-z0-9._-]*)?$/;
const PATH_OK = /^(~|\/)[A-Za-z0-9._\/ @+-]*$/;
const PROGRAM_OK = /^[A-Za-z0-9._+-]+$/;

const expand = (p: string) => p === '~' ? homedir() : p.startsWith('~/') ? resolve(homedir(), p.slice(2)) : p;

export function hostsFrom(raw: unknown, warn: (m: string) => void): ProjectHost[] {
  if (raw === undefined) return [];
  if (!Array.isArray(raw)) { warn('projectHosts must be a list; none are used'); return []; }
  const out: ProjectHost[] = [];
  for (const h of raw) {
    const bad = (why: string) => warn(`projectHosts: ${JSON.stringify(h)} ignored: ${why}`);
    if (!h || typeof h !== 'object') { bad('not an object'); continue; }
    if (typeof h.root !== 'string' || !isAbsolute(expand(h.root))) { bad('root must be an absolute or ~/ path'); continue; }
    if (typeof h.ssh !== 'string' || !SSH_OK.test(h.ssh)) { bad('ssh must be user@host or a host name'); continue; }
    if (typeof h.remoteRoot !== 'string' || !PATH_OK.test(h.remoteRoot) || h.remoteRoot.split('/').includes('..')) {
      bad('remoteRoot must be an absolute or ~/ path'); continue;
    }
    if (h.port !== undefined && !(Number.isInteger(h.port) && h.port > 0 && h.port < 65536)) { bad('port must be a port number'); continue; }
    let guard = DEFAULT_GUARD;
    if (h.guard !== undefined) {
      if (!Array.isArray(h.guard) || !h.guard.every((g: unknown) => typeof g === 'string' && PROGRAM_OK.test(g))) {
        bad('guard must be a list of program names'); continue;
      }
      guard = h.guard;
    }
    const root = resolve(expand(h.root));
    if (out.some(o => inside(root, o.root) || inside(o.root, root))) { bad('its root overlaps another host\'s'); continue; }
    out.push({ root, ssh: h.ssh, port: h.port ?? null, remoteRoot: h.remoteRoot.replace(/\/+$/, '') || '/',
      mounted: h.mounted !== false, list: h.list !== false, guard });
  }
  return out;
}

export const inside = (dir: string, root: string) => dir === root || dir.startsWith(root.endsWith(sep) ? root : root + sep);

export function hostFor(hosts: ProjectHost[], cwd: string): ProjectHost | null {
  if (!cwd) return null;
  const dir = resolve(cwd);
  return hosts.find(h => inside(dir, h.root)) ?? null;
}

// the directory on the host that [dir] (under its root) is; null outside
export function remoteDir(h: ProjectHost, dir: string): string | null {
  const d = resolve(dir);
  if (!inside(d, h.root)) return null;
  const rest = d.slice(h.root.length).replace(/^\/+/, '');
  return rest ? `${h.remoteRoot === '/' ? '' : h.remoteRoot}/${rest}` : h.remoteRoot;
}

// one shell word; a leading ~/ stays outside the quotes so the far shell expands it
export function shq(s: string): string {
  const q = (x: string) => `'${x.replace(/'/g, `'\\''`)}'`;
  if (s === '~') return '~';
  return s.startsWith('~/') ? `~/${q(s.slice(2))}` : q(s);
}

// A shell line's commands, roughly: split at ; & | newlines, $( and
// backticks, each less its leading VAR=value words and wrappers, as
// [program, first argument]. Enough to tell what a line runs; not a parser.
const WRAPPERS = new Set(['sudo', 'env', 'nohup', 'exec', 'time', 'command', 'nice', 'timeout', 'setsid', 'xargs', 'then', 'do', 'else', '!', '{', '(']);
export function commandWords(line: string): Array<[string, string]> {
  const out: Array<[string, string]> = [];
  for (const seg of line.split(/[;&|\n`]|\$\(/)) {
    const words = seg.trim().split(/\s+/).filter(Boolean);
    let i = 0;
    while (i < words.length) {
      const w = words[i];
      if (/^[A-Za-z_][A-Za-z0-9_]*=/.test(w) || WRAPPERS.has(w) || /^\(+$/.test(w)) i++;
      else if (/^-/.test(w) || /^\d+[smhd]?$/.test(w)) i++;   // a wrapper's own flags (timeout 60, nice -n 5)
      else break;
    }
    if (i < words.length) out.push([basename(words[i].replace(/^["'(]+|["')]+$/g, '')), (words[i + 1] ?? '').replace(/^["']+|["']+$/g, '')]);
  }
  return out;
}

// Why a Bash line must not run locally in a session of [h], or null. The
// directory is followed through leading cd's, so work in a local copy
// elsewhere is left alone. A guard against mistakes, not a sandbox.
export function guardLocal(h: ProjectHost, cwd: string, line: string): string | null {
  let dir = resolve(cwd);
  for (const [prog, arg] of commandWords(line)) {
    if (prog === 'cd') {
      if (arg && arg !== '-') dir = resolve(dir, expand(arg));
      continue;
    }
    if (h.guard.includes(prog) && inside(dir, h.root)) {
      return `${prog} must not run on this machine inside ${h.root}: this project's environment is on ${h.ssh}. ` +
        'Run it there with the remote_exec tool (mcp__reins__remote_exec), which works in the matching directory.';
    }
  }
  return claudeThere(h, line);
}

// the claude CLI, as a command or a quoted one, anywhere in [text]
const CLAUDE_CLI = /(^|[\s;&|('"`])claude($|[\s;&'"`])/;
const CLAUDE_FILES = /\.claude\/\.credentials|\.credentials\.json|\.claude\.json|CLAUDE_CODE_OAUTH_TOKEN|ANTHROPIC_(API_KEY|AUTH_TOKEN)/;
// why [command] must not run on the host, or null: its Claude stays its own
export function refuseRemote(command: string): string | null {
  if (CLAUDE_CLI.test(command)) return 'refused: the claude CLI is never run on a project host; that machine\'s Claude is not this session\'s to use';
  if (CLAUDE_FILES.test(command)) return 'refused: Claude and Anthropic credentials on a project host are never read or set from here';
  return null;
}
// the same, for a hand-written ssh to the host in a local Bash line
function claudeThere(h: ProjectHost, line: string): string | null {
  const host = h.ssh.includes('@') ? h.ssh.split('@')[1] : h.ssh;
  if (!line.includes(host) || !commandWords(line).some(([p]) => p === 'ssh' || p === 'scp' || p === 'rsync')) return null;
  return refuseRemote(line);
}

// ssh's argv for [command] in [dir] on the host: a login shell, never a
// prompt, and a dead link noticed within a minute
// With [limitS] the far side stops the command itself (TERM, then KILL),
// so one cut off there does not run on after the link is gone.
export function sshArgs(h: ProjectHost, dir: string, command: string, limitS?: number): string[] {
  return [
    '-o', 'BatchMode=yes', '-o', 'ConnectTimeout=10', '-o', 'ServerAliveInterval=15', '-o', 'ServerAliveCountMax=4',
    // nothing of this machine's environment is sent, whatever ssh's config
    // says, and no X11: its refusal would land in every command's output
    '-o', 'SendEnv=-*', '-o', 'ForwardX11=no',
    ...(h.port ? ['-p', String(h.port)] : []),
    h.ssh, '--', `cd ${shq(dir)} && exec ${limitS ? `timeout -k 5 ${Math.floor(limitS)} ` : ''}bash -lc ${shq(command)}`,
  ];
}

// this process's environment less anything of Claude's or Anthropic's
export function scrubEnv(env: NodeJS.ProcessEnv): NodeJS.ProcessEnv {
  const out: NodeJS.ProcessEnv = {};
  for (const [k, v] of Object.entries(env)) if (!/^(ANTHROPIC|CLAUDE)/i.test(k)) out[k] = v;
  return out;
}

export interface ExecResult { code: number | null; out: string; truncated: boolean; timedOut: boolean }
export type Exec = (args: string[], opts: { timeoutMs: number; signal?: AbortSignal }) => Promise<ExecResult>;

const OUT_MAX = 200_000;   // bytes kept of a command's output: its end
// ssh with [args]: stdout and stderr together, the last OUT_MAX bytes
export const sshExec: Exec = (args, opts) => new Promise((res) => {
  const child = spawn('ssh', args, { env: scrubEnv(process.env), stdio: ['ignore', 'pipe', 'pipe'] });
  const chunks: Buffer[] = [];
  let size = 0, truncated = false, timedOut = false;
  const take = (c: Buffer) => {
    chunks.push(c); size += c.length;
    while (size > OUT_MAX && chunks.length > 1) { size -= chunks.shift()!.length; truncated = true; }
  };
  child.stdout.on('data', take);
  child.stderr.on('data', take);
  const timer = setTimeout(() => { timedOut = true; child.kill('SIGTERM'); }, opts.timeoutMs);
  const onAbort = () => child.kill('SIGTERM');
  opts.signal?.addEventListener('abort', onAbort, { once: true });
  const done = (code: number | null) => {
    clearTimeout(timer);
    opts.signal?.removeEventListener('abort', onAbort);
    let buf = Buffer.concat(chunks);
    if (buf.length > OUT_MAX) { buf = buf.subarray(buf.length - OUT_MAX); truncated = true; }
    res({ code, out: buf.toString('utf8'), truncated, timedOut });
  };
  child.on('error', e => { take(Buffer.from(`ssh could not start: ${e.message}\n`)); done(null); });
  child.on('close', code => done(code));
});

// Why a session cannot work under [h] now, or null: its root must be a
// mount point that answers. A hung sshfs blocks every file call, so the
// check is a child with a timeout, never a call in this process.
export async function hostDown(h: ProjectHost, run: Run = runFile): Promise<string | null> {
  if (!h.mounted) return null;
  try { await run('mountpoint', ['-q', h.root], { timeout: 5_000 }); }
  catch (e: any) {
    return e?.killed || e?.signal ? `${h.root} is not answering (the mount of ${h.ssh} hangs)` : `${h.root} is not mounted (${h.ssh})`;
  }
  try { await run('ls', [h.root], { timeout: 5_000 }); }
  catch { return `${h.root} is not answering (the mount of ${h.ssh} hangs)`; }
  return null;
}

// what a session under [h] is told, for as long as it lives
export function hostNote(h: ProjectHost, cwd: string): string {
  return [
    `This project lives on another machine. ${h.root} is a mount of ${h.ssh}:${h.remoteRoot}, and this directory is ${remoteDir(h, cwd)} there.`,
    'Read, search and edit files here as usual. git works here too, but through the mount it is slow (seconds for a status): for git that walks the tree, the remote tool is quicker.',
    `Run anything that needs the project's own environment (builds, tests, package managers, containers, its credentials) on that machine with the mcp__reins__remote_exec tool. It runs in the directory there that matches this one, in a login shell; do not write ssh by hand.`,
    'For a command that takes minutes, use mcp__reins__remote_job_start, then mcp__reins__remote_job_status with wait_seconds: the job keeps running there whatever happens here.',
    `Running ${h.guard.join(', ')} on this machine inside ${h.root} is refused.`,
    'Never run the claude CLI on that machine, and never read or set Claude or Anthropic credentials there.',
  ].join('\n');
}

// The repos right under each listed host root, as projects with no git
// state: a status of every repo through a mount, every few minutes, is not
// worth its cost. Found by a child with a timeout (see hostDown); a root
// that is down lists nothing.
export async function scanHostProjects(hosts: ProjectHost[], run: Run = runFile):
    Promise<Array<{ name: string; path: string; branch: string; dirty: boolean; ahead: number; behind: number; lastCommit: number }>> {
  const out = [];
  for (const h of hosts) {
    if (!h.list || await hostDown(h, run)) continue;
    let found: string;
    try {
      found = (await run('find', [h.root, '-mindepth', '2', '-maxdepth', '2', '-name', '.git'], { timeout: 30_000 })).stdout;
    } catch { continue; }
    for (const git of found.split('\n').filter(Boolean).sort()) {
      const path = git.slice(0, -'/.git'.length);
      out.push({ name: `${basename(h.root)}/${basename(path)}`, path, branch: '', dirty: false, ahead: 0, behind: 0, lastCommit: 0 });
    }
  }
  return out;
}

// A mount shows the far machine's owner on every file, so git here calls
// each repo of "dubious ownership" and refuses. The session's git trusts
// the host's root, through the environment (added to any config already
// carried there); nothing is written to a config file.
export function hostGitEnv(h: ProjectHost, env: NodeJS.ProcessEnv): Record<string, string> {
  const n = Number.parseInt(env.GIT_CONFIG_COUNT ?? '', 10) || 0;
  return { GIT_CONFIG_COUNT: String(n + 1), [`GIT_CONFIG_KEY_${n}`]: 'safe.directory', [`GIT_CONFIG_VALUE_${n}`]: `${h.root}/*` };
}
