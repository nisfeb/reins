// The work of a moved session (move.ts): its repo's uncommitted state and
// unpushed commits, carried through the repo's own remote.
//
// On the source nothing of the user's changes: the working tree is added
// to a temporary index (GIT_INDEX_FILE), written as a tree, and committed
// with commit-tree on top of HEAD. No ref is made here: the commit is
// pushed by its sha to refs/heads/reins/move/<key> on the remote. The
// branch, HEAD, index, stash and status are read before and after, and a
// difference stops the move before any push. The session's own branch is
// pushed plainly, never forced, and first: when the remote rejects it,
// nothing else is pushed.
//
// On the target nothing existing is overwritten: the main checkout is
// used only when no session works in it and it is clean, on the session's
// branch and not ahead of it; else the work goes in a new worktree beside
// it (<repo>-move-<tag>). The uncommitted state comes back as uncommitted
// changes, the tree it makes is compared with the source's, and only then
// is the temporary branch deleted from the remote.
//
// A remote is only ever one the repo already has (none is added), and is
// pushed to or cloned from only when allowed (remoteRefusal). All git is
// the hardened one (git.ts), each with a timeout.
import { createHash } from 'node:crypto';
import { existsSync } from 'node:fs';
import { mkdir, mkdtemp, readFile, realpath, rm, rmdir } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { basename, dirname, join, resolve, sep } from 'node:path';
import { errLine, runFile, type Run } from './reports.js';
import { git as hardGit } from './git.js';
import { listWorktrees } from './worktrees.js';
import { hostFor, type ProjectHost } from './hosts.js';

/** A move that cannot go, with a reason the app can act on. */
export class MoveRefused extends Error {
  constructor(readonly reason: string, message: string, readonly extra: Record<string, unknown> = {}) { super(message); }
}

export interface WorkDeps { run?: Run; env?: NodeJS.ProcessEnv }

const LONG = 5 * 60_000;    // hashing or checking out a large tree
const NET = 10 * 60_000;    // a clone, a fetch, a push
const ASK = 60_000;         // asking the remote for one ref
const SHA = /^[0-9a-f]{40}([0-9a-f]{24})?$/;
const inside = (dir: string, root: string) => dir === root || dir.startsWith(root + sep);
const ok = (p: Promise<unknown>) => p.then(() => true, () => false);

function g(d: WorkDeps, cwd: string, args: string[],
           o: { timeout?: number; env?: Record<string, string>; net?: boolean } = {}): Promise<string> {
  const base: NodeJS.ProcessEnv = { ...(d.env ?? process.env), ...o.env };
  // over the network: only the transports parseRemote knows, and an ssh
  // that fails instead of asking for a passphrase nobody will type
  const env = o.net ? { ...base, GIT_ALLOW_PROTOCOL: 'file:ssh:https:http:git',
    GIT_SSH_COMMAND: base.GIT_SSH_COMMAND ?? 'ssh -o BatchMode=yes' } : base;
  return hardGit(cwd, args, { timeout: o.timeout ?? (o.net ? NET : 30_000), env }, d.run ?? runFile);
}

// why a push failed: the line git marks a refused ref with, else its first
const pushWhy = (e: any): string =>
  String(e?.stderr ?? '').split('\n').map(l => l.trim()).find(l => l.startsWith('! [')) ?? errLine(e);

// -- remotes ---------------------------------------------------------------

export interface RemoteUrl { kind: 'local' | 'ssh' | 'net'; host: string; path: string }
const HOST = /^[A-Za-z0-9]([A-Za-z0-9.-]{0,252}[A-Za-z0-9])?$/;

/** A remote URL as a local path, an ssh one (ssh:// or scp-style) or an https, http or git one; null for anything else. */
export function parseRemote(url: string): RemoteUrl | null {
  if (typeof url !== 'string' || !url || url.startsWith('-') || /[\0-\x1f\x7f]/.test(url)) return null;
  if (url.startsWith('file://')) return { kind: 'local', host: '', path: url.slice(7) };
  if (url.startsWith('/') || url.startsWith('./') || url.startsWith('../')) return { kind: 'local', host: '', path: url };
  const m = /^(ssh|https?|git):\/\/(?:[^@/]*@)?([^/:@]+)(?::\d+)?(\/.*)?$/.exec(url);
  if (m) return HOST.test(m[2]) ? { kind: m[1] === 'ssh' ? 'ssh' : 'net', host: m[2].toLowerCase(), path: m[3] ?? '/' } : null;
  if (url.includes('://') || url.includes('::')) return null;   // ext:: and the like run programs
  const s = /^(?:[^@/:]+@)?([^/:@]+):(.+)$/.exec(url);
  return s && HOST.test(s[1]) ? { kind: 'ssh', host: s[1].toLowerCase(), path: s[2] } : null;
}

/** [url] without the credentials an http remote may carry: what leaves this machine. */
export function publicUrl(url: string): string { return url.replace(/^(https?:\/\/)[^@/]*@/, '$1'); }

// what two URLs of one repository share: the host and path, whatever the transport
export function repoKey(url: string): string | null {
  const r = parseRemote(url);
  if (!r) return null;
  const tail = (p: string) => p.replace(/\/+$/, '').replace(/\.git$/, '');
  return r.kind === 'local' ? `local:${tail(resolve(r.path))}` : `${r.host}/${tail(r.path.replace(/^\/+/, '').replace(/^~\//, ''))}`;
}

/**
 * Why [url] may not be pushed to or cloned from, or null when it may.
 * With [allow] (harness.json's moveRemotes) its host must be listed.
 * Without, only an ssh remote whose host is already a remote here ([own]:
 * the repo's remotes and the harness checkout's). A local path always may.
 */
export function remoteRefusal(url: string, allow: string[] | null, own: string[]): string | null {
  const r = parseRemote(url);
  if (!r) return `the remote ${publicUrl(String(url))} is not a local path, an ssh remote or an https one`;
  if (r.kind === 'local') return null;
  if (allow) return allow.some(h => h.toLowerCase() === r.host) ? null : `the remote's host ${r.host} is not in "moveRemotes" (harness.json)`;
  if (r.kind !== 'ssh') return `the remote ${publicUrl(url)} is not an ssh one; list its host in "moveRemotes" (harness.json) to use it`;
  const hosts = own.map(parseRemote).filter(o => o?.kind === 'ssh').map(o => o!.host);
  return hosts.includes(r.host) ? null
    : `the remote's host ${r.host} is no remote of this project or of the harness's own checkout; list it in "moveRemotes" (harness.json) to use it`;
}

interface Remote { name: string; url: string; push: string }
async function remotesOf(d: WorkDeps, dir: string): Promise<Remote[]> {
  const out = await g(d, dir, ['remote', '-v']).catch(() => '');
  const all = new Map<string, Remote>();
  for (const line of out.split('\n')) {
    const m = /^(\S+)\t(.+) \((fetch|push)\)$/.exec(line);
    if (!m) continue;
    const r = all.get(m[1]) ?? { name: m[1], url: '', push: '' };
    if (m[3] === 'fetch') r.url = m[2]; else r.push = m[2];
    all.set(m[1], r);
  }
  return [...all.values()].filter(r => r.url).map(r => ({ ...r, push: r.push || r.url }));
}
const urlsOf = (rs: Remote[]) => rs.flatMap(r => [r.url, r.push]);

// -- names -----------------------------------------------------------------

// a session key as it goes in a ref or a path: its letters and digits only
const cleanKey = (key: string) => String(key).replace(/[^A-Za-z0-9_-]/g, '').slice(0, 64);
const TEMP = /^reins\/move\/[A-Za-z0-9_][A-Za-z0-9_-]{0,63}$/;

/** The temporary branch of session [key]'s move: reins/move/<its letters and digits>. */
export function moveBranch(key: string): string {
  const b = `reins/move/${cleanKey(key)}`;
  if (!TEMP.test(b)) throw new Error(`no branch name in session key ${JSON.stringify(key)}`);
  return b;
}
const moveTag = (key: string) => cleanKey(key).replace(/^0v/, '').slice(0, 8);

/** A branch name the move will carry: plain, and nothing git reads as an option or a ref expression. */
export function branchOk(b: unknown): b is string {
  return typeof b === 'string' && /^[A-Za-z0-9_][A-Za-z0-9._/+@-]{0,199}$/.test(b)
    && !/\.\.|\/\/|@\{|\/\.|\.lock(\/|$)|[/.]$/.test(b);
}

// -- the state of a working tree -------------------------------------------

/**
 * The tree [top]'s working tree would commit as: tracked and untracked
 * files, not ignored ones. Built in an index of its own, so the real one
 * is not read or written.
 */
export async function stateTree(d: WorkDeps, top: string): Promise<string> {
  const tmp = await mkdtemp(join(tmpdir(), 'reins-move-'));
  try {
    const env = { GIT_INDEX_FILE: join(tmp, 'index') };
    await g(d, top, ['read-tree', 'HEAD'], { env });
    await g(d, top, ['add', '-A', '--', ':/'], { env, timeout: LONG });
    return (await g(d, top, ['write-tree'], { env })).trim();
  } finally { await rm(tmp, { recursive: true, force: true }); }
}

// everything of the user's a move must leave as it was, as one string
async function snapshot(d: WorkDeps, top: string): Promise<string> {
  const q = (args: string[]) => g(d, top, args).catch(() => '');
  const index = (await g(d, top, ['rev-parse', '--path-format=absolute', '--git-path', 'index'])).trim();
  return JSON.stringify({
    status: await g(d, top, ['status', '--porcelain=v1', '-z', '--untracked-files=all', '--ignore-submodules=dirty'], { timeout: LONG }),
    head: await g(d, top, ['rev-parse', 'HEAD']),
    ref: await q(['symbolic-ref', '-q', 'HEAD']),
    stash: await q(['rev-parse', '-q', '--verify', 'refs/stash']),
    index: await readFile(index).then(b => createHash('sha256').update(b).digest('hex'), () => ''),
  });
}

export interface WorkState {
  top: string;      // the working tree the session is in
  main: string;     // its repo's main checkout: the project
  prefix: string;   // the session's directory inside the tree ('' at its top)
  branch: string; head: string;
  remote: string; url: string;
  pushUrl: string;  // where the remote is pushed to: the temporary branch goes by it, so no tracking ref of it is made here
  dirty: boolean;
  untracked: { count: number; first: string[] };
  push: boolean;          // the branch has commits the remote lacks
  ahead: number | null;   // how many, when that can be counted
}

/**
 * What a move of the session in [cwd] would carry, and through which
 * remote. Refuses (MoveRefused) outside a repo, on a detached HEAD, with
 * no remote, and with one that is not allowed, before that remote is
 * asked anything.
 */
export async function workState(d: WorkDeps, cwd: string, o: { allow: string[] | null; harnessDir: string }): Promise<WorkState> {
  let top: string, prefix: string;
  try { [top, prefix] = (await g(d, cwd, ['rev-parse', '--show-toplevel', '--show-prefix'])).split('\n'); }
  catch { throw new MoveRefused('no-repo', `${cwd} is not in a git repository, so its work cannot be carried`); }
  if (!top) throw new MoveRefused('no-repo', `${cwd} is not in a working tree`);
  const head = (await g(d, top, ['rev-parse', '--verify', '--quiet', 'HEAD^{commit}']).catch(() => '')).trim();
  if (!head) throw new MoveRefused('no-commits', 'the repository has no commit yet');
  const branch = (await g(d, top, ['symbolic-ref', '--short', '-q', 'HEAD']).catch(() => '')).trim();
  if (!branch) throw new MoveRefused('detached', 'HEAD is detached; check out a branch before moving the session');
  if (!branchOk(branch)) throw new MoveRefused('branch-name', `the branch name ${JSON.stringify(branch)} is not one a move carries`);
  const remotes = await remotesOf(d, top);
  if (!remotes.length) throw new MoveRefused('no-remote', 'the project has no git remote to carry its work through');
  const up = (await g(d, top, ['config', '--get', `branch.${branch}.remote`]).catch(() => '')).trim();
  const r = remotes.find(x => x.name === up) ?? remotes.find(x => x.name === 'origin') ?? remotes[0];
  const own = [...urlsOf(remotes), ...urlsOf(await remotesOf(d, o.harnessDir))];
  const no = remoteRefusal(r.push, o.allow, own) ?? remoteRefusal(r.url, o.allow, own);
  if (no) throw new MoveRefused('remote-not-allowed', `${no}; nothing was pushed`);
  const status = await g(d, top, ['status', '--porcelain=v1', '-z', '--ignore-submodules=dirty'], { timeout: LONG });
  const others = (await g(d, top, ['ls-files', '--others', '--exclude-standard', '-z'], { timeout: LONG })).split('\0').filter(Boolean);
  let remoteHead: string;
  try { remoteHead = (await g(d, top, ['ls-remote', '--heads', r.name, `refs/heads/${branch}`], { net: true, timeout: ASK })).split('\t')[0].trim(); }
  catch (e) { throw new MoveRefused('remote-unreachable', `the remote ${r.name} did not answer (${errLine(e)})`); }
  // a head the remote's branch already holds needs no push, also when the remote has gone on
  const known = remoteHead && await ok(g(d, top, ['cat-file', '-e', `${remoteHead}^{commit}`]));
  const there = remoteHead === head || (known && await ok(g(d, top, ['merge-base', '--is-ancestor', head, remoteHead])));
  const ahead = there ? 0 : known ? Number((await g(d, top, ['rev-list', '--count', `${remoteHead}..${head}`]).catch(() => '')).trim()) || null : null;
  return {
    top, prefix: (prefix ?? '').replace(/\/+$/, ''), main: (await listWorktrees(top, d.run))[0]?.path ?? top,
    branch, head, remote: r.name, url: r.url, pushUrl: r.push, dirty: !!status,
    untracked: { count: others.length, first: others.slice(0, 20) }, push: !there, ahead,
  };
}

export interface Carried { tree: string; temp?: { branch: string; commit: string }; pushed: boolean }

/**
 * Put [st]'s work on the remote: its branch (a plain push, when it has
 * commits the remote lacks) and, when the working tree differs from HEAD,
 * a commit of it on the temporary branch of session [key]. Nothing of the
 * user's is changed, and that is checked before anything is pushed.
 */
export async function carry(d: WorkDeps, st: WorkState, key: string): Promise<Carried> {
  const branch = moveBranch(key);
  const before = await snapshot(d, st.top);
  const tree = await stateTree(d, st.top);
  const headTree = (await g(d, st.top, ['rev-parse', `${st.head}^{tree}`])).trim();
  let commit: string | undefined;
  if (tree !== headTree) {
    // HEAD's own date: the same work gives the same commit, so a move
    // tried again finds its temporary branch as it left it
    const when = `@${(await g(d, st.top, ['show', '-s', '--format=%ct', st.head])).trim()} +0000`;
    commit = (await g(d, st.top, ['commit-tree', tree, '-p', st.head, '-m', 'reins: the uncommitted work of a moved session'], { env: {
      GIT_AUTHOR_NAME: 'reins', GIT_AUTHOR_EMAIL: 'reins@localhost', GIT_AUTHOR_DATE: when,
      GIT_COMMITTER_NAME: 'reins', GIT_COMMITTER_EMAIL: 'reins@localhost', GIT_COMMITTER_DATE: when } })).trim();
    if (!SHA.test(commit)) throw new Error('git commit-tree gave no commit');
  }
  if (await snapshot(d, st.top) !== before) throw new MoveRefused('changed', 'the working tree changed while it was read; nothing was pushed');
  if (st.push) {
    try { await g(d, st.top, ['push', st.remote, `refs/heads/${st.branch}:refs/heads/${st.branch}`], { net: true }); }
    catch (e) {
      throw new MoveRefused('push-rejected', `pushing ${st.branch} to ${st.remote} failed (${pushWhy(e)}); nothing else was pushed. Bring the branch up to date with its remote, then move again`);
    }
  }
  if (commit) {
    try { await g(d, st.top, ['push', st.pushUrl, `${commit}:refs/heads/${branch}`], { net: true }); }
    catch (e) {
      throw new MoveRefused('push-failed', `pushing the uncommitted work to ${branch} on ${st.remote} failed (${pushWhy(e)}); a branch of that name left by an earlier move must be deleted there first`);
    }
    // git 2.56 and later make a tracking ref even for a push by URL when the
    // URL is a remote's; the source keeps no trace of the temporary branch
    await g(d, st.top, ['update-ref', '-d', `refs/remotes/${st.remote}/${branch}`]).catch(() => {});
  }
  return { tree, ...(commit ? { temp: { branch, commit } } : {}), pushed: st.push };
}

/**
 * Delete the temporary branch [branch] from [remote] (a name or a URL);
 * why it could not be, or null. A branch the remote no longer has is as
 * good as deleted: the other end of the move got to it first.
 */
export async function dropTemp(d: WorkDeps, dir: string, remote: string, branch: string): Promise<string | null> {
  if (!TEMP.test(branch)) return `${branch} is not a move's branch`;
  try { await g(d, dir, ['push', remote, '--delete', `refs/heads/${branch}`], { net: true, timeout: 2 * ASK, env: { LC_ALL: 'C' } }); return null; }
  catch (e: any) {
    const why = pushWhy(e);
    return /remote ref does not exist/.test(`${why}\n${String(e?.stderr ?? '')}`) ? null : why;
  }
}

// -- the target ------------------------------------------------------------

/** What the target needs of the source's work: all of it checked (checkWork) before any reaches git. */
export interface Work {
  url: string; branch: string; head: string; tree: string;
  temp?: { branch: string; commit: string };
  root: string;     // the name of the project root the repo is under on the source ('' when under none)
  rel: string;      // the repo's path under that root
  prefix: string;   // the session's directory inside the repo
  key: string;      // the moved session's key
}

// A project's place as a move carries it: its path under a project root,
// at most REL_DEPTH directories, each named plainly (the same on any
// machine, and nothing a path or an option could be made of).
const REL_DEPTH = 3;
const seg = (s: string) => /^[\w.-]+$/.test(s) && s !== '.' && s !== '..';
/** Is [root] a project root's name as a move sends it ('' for none)? */
export const rootOk = (root: unknown): root is string => typeof root === 'string' && (!root || seg(root));
/**
 * Why a project at [rel] under its root cannot be moved, or null when it
 * can. The source asks before it pushes anything; the target holds what
 * it is sent to the same rule (checkWork).
 */
export function relRefusal(rel: unknown): string | null {
  if (typeof rel !== 'string' || !rel) return 'the project has no path under a project root';
  const parts = rel.split('/');
  if (parts.length > REL_DEPTH) return `the project is ${parts.length} directories under its project root (${rel}); a move carries one at most ${REL_DEPTH} deep`;
  const bad = parts.find(p => !seg(p));
  return bad === undefined ? null
    : `the project's path (${rel}) has a directory name a move does not carry (${JSON.stringify(bad)}): only letters, digits, ".", "_" and "-", so no spaces`;
}

export function checkWork(x: any): Work {
  const bad = (what: string) => new Error(`malformed move: ${what}`);
  if (!x || typeof x !== 'object') throw bad('no work');
  if (!parseRemote(x.url)) throw bad('the remote');
  if (!branchOk(x.branch)) throw bad('the branch');
  if (!SHA.test(x.head) || !SHA.test(x.tree)) throw bad('the head or tree');
  if (typeof x.key !== 'string' || !cleanKey(x.key)) throw bad('the session key');
  if (x.temp !== undefined && (x.temp?.branch !== moveBranch(x.key) || !SHA.test(x.temp?.commit))) throw bad('the temporary branch');
  if (relRefusal(x.rel)) throw bad('the project path');
  if (!rootOk(x.root)) throw bad('the project root');
  if (typeof x.prefix !== 'string' || x.prefix.startsWith('/') || x.prefix.split('/').includes('..')) throw bad('the directory');
  return { url: x.url, branch: x.branch, head: x.head, tree: x.tree, root: x.root, rel: x.rel, prefix: x.prefix, key: x.key,
    ...(x.temp ? { temp: { branch: x.temp.branch, commit: x.temp.commit } } : {}) };
}

export interface PrepareDeps extends WorkDeps {
  roots: string[];             // this machine's project roots
  hosts: ProjectHost[];        // project hosts: never under one
  busy: () => string[];        // where live sessions work
  allow: string[] | null;      // moveRemotes
  harnessDir: string;
}

// how: cloned afresh, the main checkout, a new worktree, or a place a
// move tried before already left as it should be
export interface Prepared {
  cwd: string; top: string; how: 'clone' | 'checkout' | 'worktree' | 'there'; branch: string;
  restored: boolean;       // uncommitted changes were put back
  note: string;            // all of it in a line, for the session's log
  tempLeft?: string;       // why the temporary branch is still on the remote
}

// Make the directories between the project root [root] and [parent] (a
// project filed as group/name on a machine that has no group/ yet), and
// say which were made, the deepest first. Only inside the root: when the
// part of the way that exists leads out of it through a symlink, nothing
// is made.
async function makeParent(root: string, parent: string): Promise<string[]> {
  if (existsSync(parent)) return [];
  if (!existsSync(root)) throw new Error(`the project root ${root} does not exist; nothing was cloned`);
  const missing: string[] = [];
  let at = parent;
  for (; !existsSync(at) && inside(at, root) && at !== root; at = dirname(at)) missing.unshift(at);
  const [realAt, realRoot] = await Promise.all([realpath(at), realpath(root)]).catch(() => ['', '']);
  if (!realAt || !inside(realAt, realRoot)) {
    throw new MoveRefused('outside-root', `${parent} is missing and would not be made inside the project root ${root}; nothing was cloned`);
  }
  const made: string[] = [];
  try { for (const p of missing) { await mkdir(p); made.unshift(p); } }
  catch (e) {
    for (const p of made) await rmdir(p).catch(() => {});
    throw new Error(`making ${parent} failed (${errLine(e)}); nothing was cloned`);
  }
  return made;
}

/**
 * Make [w] ready on this machine: the project cloned when it is missing
 * (fetched otherwise), the session's branch checked out at its head in the
 * main checkout or, when that is in use, dirty, on another branch or
 * ahead, in a new worktree, and the uncommitted state restored and
 * verified. Nothing that exists is overwritten or removed.
 */
export async function prepare(d: PrepareDeps, w: Work): Promise<Prepared> {
  const tag = moveTag(w.key);
  // the project where it is under any root, the root of the same name first
  const roots = [...d.roots.filter(r => basename(r) === w.root), ...d.roots.filter(r => basename(r) !== w.root)];
  if (!roots.length) throw new MoveRefused('no-root', 'this machine has no project root (projectRoots) to put the project under');
  const under = roots.find(r => existsSync(join(r, w.rel))) ?? roots[0];
  const dir = join(under, w.rel);
  if (hostFor(d.hosts, dir)) throw new MoveRefused('project-host', `${dir} is under a project host root: it lives on another machine`);
  const harness = urlsOf(await remotesOf(d, d.harnessDir));
  let cloned = false;
  if (!existsSync(dir)) {
    const no = remoteRefusal(w.url, d.allow, harness);
    if (no) throw new MoveRefused('remote-not-allowed', `${no}; nothing was cloned`);
    const made = await makeParent(under, dirname(dir));
    try { await g(d, dirname(dir), ['clone', '--', w.url, dir], { net: true }); }
    catch (e) {
      await rm(dir, { recursive: true, force: true });   // ours: it was not there before
      for (const p of made) await rmdir(p).catch(() => {});   // and so were these, empty still
      throw new Error(`cloning ${publicUrl(w.url)} failed (${errLine(e)})`);
    }
    cloned = true;
  }
  let trees = await listWorktrees(dir, d.run);
  const top = trees[0]?.path;
  if (!top || (await g(d, dir, ['rev-parse', '--show-toplevel']).catch(() => '')).trim() !== top) {
    throw new Error(`${dir} is in the way: it is not a git checkout of its own`);
  }
  const remotes = await remotesOf(d, top);
  const r = remotes.find(x => repoKey(x.url) === repoKey(w.url));
  if (!r) throw new MoveRefused('other-repo', `${top} has no remote for ${publicUrl(w.url)}: it may be another project`);
  const own = [...urlsOf(remotes), ...harness];
  const no = remoteRefusal(r.url, d.allow, own) ?? remoteRefusal(r.push, d.allow, own);
  if (no) throw new MoveRefused('remote-not-allowed', `${no}; nothing was fetched`);

  // the session's commits, and its uncommitted work under a ref no branch has
  const local = `refs/reins/move/${cleanKey(w.key)}`;
  try {
    await g(d, top, ['fetch', '--no-tags', r.name, `refs/heads/${w.branch}`, ...(w.temp ? [`+refs/heads/${w.temp.branch}:${local}`] : [])], { net: true });
  } catch (e) { throw new Error(`fetching ${w.branch} from ${r.name} failed (${errLine(e)})`); }
  const rev = async (x: string) => (await g(d, top, ['rev-parse', '--verify', '--quiet', x]).catch(() => '')).trim();
  if (!await rev(`${w.head}^{commit}`)) throw new Error(`the remote does not hold ${w.head.slice(0, 12)} of ${w.branch}`);
  if (w.temp && await rev(local) !== w.temp.commit) throw new Error(`${w.temp.branch} on the remote is not what the source pushed`);
  if (await rev(`${w.temp?.commit ?? w.head}^{tree}`) !== w.tree) throw new Error('the work on the remote is not what the source described');

  const busy = (p: string) => d.busy().some(c => inside(resolve(c), p));
  const clean = async (p: string) => !(await g(d, p, ['status', '--porcelain', '--ignore-submodules=dirty'], { timeout: LONG })).trim();
  const behind = async (at: string) => at === w.head || await ok(g(d, top, ['merge-base', '--is-ancestor', at, w.head]));
  const name = `${basename(top)}-move-${tag}`;
  const beside = (p: string) => dirname(p) === dirname(top) && (basename(p) === name || basename(p).startsWith(`${name}-`));
  let place: { path: string; how: Prepared['how']; branch: string; why?: string } | null = null;
  let restored = false;

  if (cloned) {
    await g(d, top, ['checkout', '-q', '-B', w.branch, w.head], { timeout: LONG });
    place = { path: top, how: 'clone', branch: w.branch };
  }
  // a move tried before may have got this far: the place it left, as it is
  for (const t of place ? [] : trees) {
    if (t.head !== w.head || busy(t.path)) continue;
    if (t === trees[0] ? t.branch !== w.branch : !beside(t.path)) continue;
    if (await stateTree(d, t.path).catch(() => '') !== w.tree) continue;
    place = { path: t.path, how: 'there', branch: t.branch ?? w.branch };
    break;
  }
  const main = trees[0];
  if (!place) {
    const why = busy(main.path) ? 'a session works in the main checkout'
      : main.branch !== w.branch ? `the main checkout is on ${main.branch ?? 'no branch'}`
      : !await clean(main.path) ? 'the main checkout has uncommitted changes'
      : !await behind(main.head) ? 'the main checkout has commits the session does not'
      : null;
    if (!why) {
      if (main.head !== w.head) await g(d, main.path, ['merge', '-q', '--ff-only', w.head], { timeout: LONG });
      place = { path: main.path, how: 'checkout', branch: w.branch };
    } else {
      const path = [name, ...[2, 3, 4, 5, 6, 7, 8, 9].map(i => `${name}-${i}`)].map(n => join(dirname(top), n)).find(p => !existsSync(p));
      if (!path) throw new Error(`no free place for a worktree beside ${top}`);
      // the session's branch, unless it is checked out elsewhere or has
      // gone its own way here: then a branch of the move's own, from its head
      const fits = async (b: string): Promise<'new' | 'has' | null> => {
        const at = await rev(`refs/heads/${b}`);
        if (!at) return 'new';
        return !trees.some(t => t.branch === b) && await behind(at) ? 'has' : null;
      };
      let branch = w.branch, fit = await fits(branch);
      for (const alt of fit ? [] : [`move/${tag}`, `move/${tag}-2`, `move/${tag}-3`]) {
        if ((fit = await fits(alt))) { branch = alt; break; }
      }
      if (!fit) throw new Error(`no free branch for a worktree of ${w.branch}`);
      await g(d, top, ['worktree', 'add', '-q', ...(fit === 'new' ? ['-b', branch, path, w.head] : [path, branch])], { timeout: LONG });
      try { await g(d, path, ['merge', '-q', '--ff-only', w.head], { timeout: LONG }); }
      catch (e) {
        await g(d, top, ['worktree', 'remove', path]).catch(() => {});   // clean, just made
        throw e;
      }
      place = { path, how: 'worktree', branch, why };
    }
  }
  // a branch made here follows the remote's, as a checkout by hand would
  if (place.how !== 'there' && place.branch === w.branch && await rev(`refs/remotes/${r.name}/${w.branch}`)
      && !await ok(g(d, top, ['config', '--get', `branch.${w.branch}.remote`]))) {
    await g(d, top, ['branch', '-q', `--set-upstream-to=${r.name}/${w.branch}`, w.branch]).catch(() => {});
  }

  if (w.temp && place.how !== 'there') {
    // the place is at the head and clean: its files become the carried
    // commit's, then the index goes back to HEAD, leaving them uncommitted
    await g(d, place.path, ['read-tree', '-m', '-u', 'HEAD', w.temp.commit], { timeout: LONG });
    await g(d, place.path, ['reset', '-q', '--mixed', 'HEAD'], { timeout: LONG });
    restored = true;
  }
  const got = await stateTree(d, place.path);
  if (got !== w.tree) {
    throw new MoveRefused('restore-mismatch',
      `the work restored in ${place.path} is not what was sent (tree ${got.slice(0, 12)}, expected ${w.tree.slice(0, 12)})`
        + (w.temp ? `; the temporary branch ${w.temp.branch} was left on the remote` : ''),
      { cwd: place.path, ...(w.temp ? { tempLeft: w.temp.branch } : {}) });
  }
  let tempLeft: string | undefined;
  if (w.temp) {
    const why = await dropTemp(d, top, r.name, w.temp.branch);
    // gone already (a move tried again): as good as deleted
    if (why && !/remote ref does not exist/.test(why)) tempLeft = `the temporary branch ${w.temp.branch} could not be deleted from ${r.name} (${why}); delete it by hand`;
    await g(d, top, ['update-ref', '-d', local]).catch(() => {});
  }
  const sub = w.prefix ? join(place.path, w.prefix) : place.path;
  const cwd = existsSync(sub) ? sub : place.path;
  const where = place.how === 'clone' ? `cloned into ${top}, on ${place.branch}`
    : place.how === 'checkout' ? `in ${top}, on ${place.branch}`
    : place.how === 'there' ? `in ${place.path}, on ${place.branch}, as an earlier move left it`
    : `in a new worktree ${place.path}, on ${place.branch}${place.branch !== w.branch ? ` (made from ${w.branch}, which is in use here)` : ''}: ${place.why}`;
  const note = `${where}${restored ? '; its uncommitted changes are back, uncommitted' : ''}${tempLeft ? `; ${tempLeft}` : ''}`;
  return { cwd, top, how: place.how, branch: place.branch, restored, note, ...(tempLeft ? { tempLeft } : {}) };
}
