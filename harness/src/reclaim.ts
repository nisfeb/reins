// Free up space: the reclaim pseudo-agent. A session started with it lists
// what this machine could delete and lose nothing ({"action":"scan"}), or
// deletes the listed things the client names ({"action":"clean","ids":[..]}).
// Four kinds, each kept when in doubt:
//   worktree     a linked git worktree of a repo under projectRoots: clean,
//                its commits on the main checkout, nobody working in it
//   rust-target  a cargo target directory (CACHEDIR.TAG inside, Cargo.toml
//                beside it) not built for days, its checkout not in use
//   tmp          an old plain file or directory of ours at the top of the
//                OS temp dir that no process has open
//   checkpoints  a Claude session's file backups (what a rewind restores
//                from), <configDir>/file-history/<session id>, when the
//                session is none of ours and it and its transcript have
//                not been written for 30 days
// Nothing goes that a live session could still rewind files in, nor
// anything that holds an account's config directory.
// A clean scans again first and removes only what that scan still lists.
// Programs run with no shell and a timeout. Project host roots are remote
// mounts: nothing under one is read. Symlinks are never followed.
import { EventEmitter } from 'node:events';
import { lstat, readdir } from 'node:fs/promises';
import { readdirSync, readlinkSync, type Stats } from 'node:fs';
import { tmpdir } from 'node:os';
import { basename, dirname, join, resolve, sep } from 'node:path';
import type { DriverSession } from './driver.js';
import { errLine, runFile, type Run } from './reports.js';
import { git as hardGit } from './git.js';
import { listWorktrees, unsafeToRemove, type Worktree } from './worktrees.js';

export const RECLAIM_AGENT = 'reclaim';
export const RECLAIM_DESCRIPTOR = { id: RECLAIM_AGENT, type: RECLAIM_AGENT, name: 'Free up space', meta: '{}' };

export type ReclaimKind = 'worktree' | 'rust-target' | 'tmp' | 'checkpoints';
export interface ReclaimItem { id: string; kind: ReclaimKind; path: string; bytes: number; why: string }
export interface Kept { path: string; why: string }
export interface ReclaimScan { items: ReclaimItem[]; totalBytes: number; kept: Kept[] }
export interface ReclaimClean { items: ReclaimItem[]; kept: Kept[]; bytes: number }

// what the processes we can see hold: their working directories and the
// files they have open
export interface ProcUse { cwds: string[]; files: string[] }

export interface ReclaimDeps {
  roots: string[];                 // cfg.projectRoots
  hostRoots?: string[];            // cfg.projectHosts roots: never read
  tmp?: string;                    // the temp dir (default os.tmpdir())
  run?: Run;
  procs?: () => ProcUse | null;    // null: cannot tell, so nothing is listed
  // live reins sessions: their cwd, their repo's worktrees at their start,
  // and the directories of the files their checkpoints cover
  sessions?: () => Array<{ cwd: string; before?: Set<string>; edited?: string[] }>;
  // the Claude accounts: their config dirs hold the checkpoints' backups
  accounts?: Array<{ id: string; configDir: string }>;
  // the Claude session ids of every live or kept session of this harness;
  // absent: cannot tell which are ours, so no checkpoints are listed
  claudeSessions?: () => string[];
  checkpointAgeMs?: number;        // how long unwritten before checkpoints count
  own?: string[];                  // where the harness itself runs from
  now?: () => number;
  uid?: number;
  minAgeMs?: number;               // how long untouched before it counts
  maxItems?: number;               // things a scan offers at most, largest first
}

const DAY = 86_400_000;
const MIN_AGE_MS = 3 * DAY;
// a session started outside reins (the CLI in a terminal) shares the
// config dirs and is never "ours": only its age says it is over
const CHECKPOINT_AGE_MS = 30 * DAY;
const SESSION_ID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
const DEPTH = 4;                   // how far under a root targets and repos are looked for
const MAX_DIRS = 20_000;           // directories one scan walks at most
const MAX_PEEK = 2_000;            // entries looked at inside one candidate
const DU_MS = 60_000;
const RM_MS = 10 * 60_000;
const MAX_IDS = 2_000;
const MAX_ITEMS = 200;             // things one scan offers at most

const inside = (p: string, root: string) => p === root || p.startsWith(root + sep);
const idOf = (kind: ReclaimKind, path: string) => `${kind}:${path}`;
const KINDS: ReclaimKind[] = ['worktree', 'rust-target', 'tmp', 'checkpoints'];
// the path an id names, whatever its kind
const pathOf = (id: string) => { const i = id.indexOf(':'); return i < 0 ? id : id.slice(i + 1); };
const days = (ms: number) => { const d = Math.floor(ms / DAY); return `${d} day${d === 1 ? '' : 's'}`; };

// every process's cwd and open files; one we cannot read (another user's,
// or gone meanwhile) is passed over. null where there is no /proc.
export function procUse(): ProcUse | null {
  let pids: string[];
  try { pids = readdirSync('/proc').filter(p => /^\d+$/.test(p)); } catch { return null; }
  const cwds: string[] = [], files = new Set<string>();
  for (const p of pids) {
    try { cwds.push(readlinkSync(`/proc/${p}/cwd`)); } catch { /* gone, or not ours */ }
    let fds: string[];
    try { fds = readdirSync(`/proc/${p}/fd`); } catch { continue; }
    for (const fd of fds) {
      try { const t = readlinkSync(`/proc/${p}/fd/${fd}`); if (t.startsWith('/')) files.add(t); } catch { /* closed */ }
    }
  }
  return { cwds, files: [...files] };
}

// names in the temp dir that belong to something running, whatever their age
const TMP_KEEP = [/^\./, /^tmux-/, /^systemd-/, /^ssh-/, /^claude-/, /\.sock/, /\.pid$/, /\.lock$/,
  /^sddm/, /^kwallet/, /^kde/, /^plasma/, /^pulse/, /^xauth/, /^krb/, /^gpg/].map(r => new RegExp(r.source, 'i'));

interface Found extends ReclaimItem { main?: string; branch?: string; uid?: number; dir?: boolean; checkout?: string }

interface Ctx {
  d: ReclaimDeps; run: Run; use: ProcUse; now: number; minAge: number;
  hostRoots: string[]; sessions: Array<{ cwd: string; before?: Set<string>; edited?: string[] }>; own: string[];
  configDirs: string[];
  items: Found[]; kept: Kept[];
}

const lst = (p: string): Promise<Stats | null> => lstat(p).catch(() => null);

// why [dir] is in use, or null: the harness, a session or a process there
function inUse(c: Ctx, dir: string, what = 'it'): string | null {
  if (c.own.some(o => inside(o, dir))) return `the harness runs from ${what}`;
  if (c.sessions.some(s => inside(s.cwd, dir))) return `a session works in ${what}`;
  // a rewind restores files where they were, from backups in the config dir
  if (c.sessions.some(s => (s.edited ?? []).some(e => inside(e, dir)))) return `a live session can rewind files in ${what}`;
  if (c.configDirs.some(d => inside(d, dir))) return `a Claude account's files are in ${what}`;
  if (c.use.cwds.some(p => inside(p, dir))) return `a process works in ${what}`;
  if (c.use.files.some(p => inside(p, dir))) return `a process has files open in ${what}`;
  return null;
}

// the newest mtime of [dir], its entries and theirs: a build or a write two
// levels down still shows. Infinity when it cannot all be read (keep).
async function newest(dir: string, st: Stats): Promise<number> {
  let max = st.mtimeMs, seen = 0;
  const level = async (d: string, deeper: boolean): Promise<boolean> => {
    let names: string[];
    try { names = await readdir(d); } catch { return false; }
    for (const n of names) {
      if (++seen > MAX_PEEK) return true;   // enough looked at
      const s = await lst(join(d, n));
      if (!s) continue;
      if (s.mtimeMs > max) max = s.mtimeMs;
      if (deeper && s.isDirectory() && !(await level(join(d, n), false))) return false;
    }
    return true;
  };
  return (await level(dir, true)) ? max : Infinity;
}

// the repos (anything with a .git) and cargo target candidates under [root],
// DEPTH levels down; hidden directories, node_modules, symlinks and project
// host roots are not entered. A root is never a repo itself (as reports.ts).
async function walk(c: Ctx, root: string, repos: string[], targets: string[], budget: { left: number }): Promise<void> {
  const visit = async (dir: string, depth: number): Promise<void> => {
    if (budget.left-- <= 0) return;
    let ents;
    try { ents = await readdir(dir, { withFileTypes: true }); } catch { return; }
    for (const e of ents) {
      if (!e.isDirectory()) continue;            // a symlink is not one
      const p = join(dir, e.name);
      if (c.hostRoots.some(h => inside(p, h) || inside(h, p))) continue;
      if (e.name === 'target') { targets.push(p); continue; }
      if (e.name.startsWith('.') || e.name === 'node_modules') continue;
      if (await lst(join(p, '.git'))) repos.push(p);
      if (depth < DEPTH) await visit(p, depth + 1);
    }
  };
  await visit(root, 1);
}

async function scanWorktrees(c: Ctx, repos: string[]): Promise<void> {
  const seen = new Set<string>();
  for (const repo of repos) {
    const all = await listWorktrees(repo, c.run);
    if (all.length < 2 || seen.has(all[0].path)) continue;
    const main = all[0];
    seen.add(main.path);
    // the first one listed must be the real checkout: a bare repo lists
    // none, and then a linked worktree would stand in for it
    if (!(await lst(join(main.path, '.git')))?.isDirectory()) continue;
    if (c.hostRoots.some(h => inside(main.path, h))) continue;
    // live sessions working in this repo: what one made after it began stays
    const peers = c.sessions.filter(o => o.before?.has(main.path) || all.some(w => inside(o.cwd, w.path)));
    for (const w of all.slice(1)) {
      if (c.hostRoots.some(h => inside(w.path, h) || inside(h, w.path))) continue;
      const why = await keepWorktree(c, w, main, peers);
      if (why) { c.kept.push({ path: w.path, why }); continue; }
      c.items.push({ id: idOf('worktree', w.path), kind: 'worktree', path: w.path, bytes: 0, main: main.path, branch: w.branch,
        why: `clean worktree of ${basename(main.path)}${w.branch ? ` (${w.branch})` : ''}; its commits are on the main checkout` });
    }
  }
}

async function keepWorktree(c: Ctx, w: Worktree, main: Worktree,
                            peers: Array<{ cwd: string; before?: Set<string> }>): Promise<string | null> {
  if (!(await lst(w.path))?.isDirectory()) return 'not a directory here';
  if (w.locked) return 'it is locked';
  if (c.d.roots.some(r => inside(resolve(r), w.path))) return 'a project root is inside it';
  const used = inUse(c, w.path);
  if (used) return used;
  if (peers.some(o => !o.before?.has(w.path))) return 'a live session may have made it';
  return unsafeToRemove(c.run, w, main);
}

async function scanTargets(c: Ctx, targets: string[]): Promise<void> {
  for (const p of targets) {
    const dir = dirname(p);
    // cargo's own mark, and the manifest it was built from: without both
    // it is somebody's directory that happens to be called target
    if (!(await lst(join(p, 'CACHEDIR.TAG')))?.isFile() || !(await lst(join(dir, 'Cargo.toml')))?.isFile()) continue;
    const st = await lst(p);
    if (!st?.isDirectory()) continue;
    const keep = (why: string) => { c.kept.push({ path: p, why }); };
    const age = c.now - await newest(p, st);
    if (!(age >= c.minAge)) { keep(`built in the last ${days(c.minAge)}`); continue; }
    let checkout = dir;
    try { checkout = (await hardGit(dir, ['rev-parse', '--show-toplevel'], { timeout: 10_000 }, c.run)).trim() || dir; }
    catch { /* not in git: the crate's own directory */ }
    const used = inUse(c, checkout, 'its checkout');
    if (used) { keep(used); continue; }
    c.items.push({ id: idOf('rust-target', p), kind: 'rust-target', path: p, bytes: 0, checkout,
      why: `Rust build output, not built for ${days(age)}` });
  }
}

async function scanTmp(c: Ctx, tmp: string): Promise<void> {
  if (c.hostRoots.some(h => inside(tmp, h) || inside(h, tmp))) return;
  let names: string[];
  try { names = await readdir(tmp); } catch { return; }
  const uid = c.d.uid ?? process.getuid?.();
  if (uid === undefined) return;   // no owner to compare: nothing is ours
  for (const name of names) {
    const p = join(tmp, name);
    const keep = (why: string) => { c.kept.push({ path: p, why }); };
    if (TMP_KEEP.some(r => r.test(name))) { keep('its name is one a running program uses'); continue; }
    const st = await lst(p);
    if (!st) continue;
    if (!st.isFile() && !st.isDirectory()) { keep('not a plain file or directory'); continue; }
    if (st.uid !== uid) { keep('not ours'); continue; }
    const dir = st.isDirectory();
    const age = c.now - (dir ? await newest(p, st) : st.mtimeMs);
    if (!(age >= c.minAge)) { keep(`touched in the last ${days(c.minAge)}`); continue; }
    if (c.d.roots.some(r => inside(resolve(r), p))) { keep('a project root is inside it'); continue; }
    if (dir && await holdsGit(p)) { keep('it holds a git checkout'); continue; }
    const used = inUse(c, p);
    if (used) { keep(used); continue; }
    c.items.push({ id: idOf('tmp', p), kind: 'tmp', path: p, bytes: dir ? 0 : st.blocks * 512, uid, dir,
      why: `in the temp directory, untouched for ${days(age)}` });
  }
}

// Checkpoint backups: one directory a Claude session, under each
// account's <configDir>/file-history. One goes when the session is not a
// live or kept one of this harness and neither the directory nor the
// session's transcript (<configDir>/projects/*/<id>.jsonl) was written
// for checkpointAgeMs. Only real directories of ours with a session id's
// name, under real directories: a symlink anywhere is left as it is.
async function scanCheckpoints(c: Ctx): Promise<void> {
  const ours = c.d.claudeSessions?.();
  const uid = c.d.uid ?? process.getuid?.();
  if (!ours || uid === undefined) return;
  const live = new Set(ours.map(s => s.toLowerCase()));
  const minAge = c.d.checkpointAgeMs ?? CHECKPOINT_AGE_MS;
  const seen = new Set<string>();
  for (const a of c.d.accounts ?? []) {
    const dir = join(resolve(a.configDir), 'file-history');
    if (seen.has(dir) || c.hostRoots.some(h => inside(dir, h) || inside(h, dir))) continue;
    seen.add(dir);
    if (!(await lst(dir))?.isDirectory()) continue;
    let names: string[];
    try { names = await readdir(dir); } catch { continue; }
    const ids = names.filter(n => SESSION_ID.test(n));
    const written = await transcriptTimes(join(resolve(a.configDir), 'projects'), new Set(ids));
    for (const id of ids) {
      const p = join(dir, id);
      const keep = (why: string) => { c.kept.push({ path: p, why }); };
      const st = await lst(p);
      if (!st) continue;
      if (!st.isDirectory()) { keep('not a plain directory'); continue; }
      if (st.uid !== uid) { keep('not ours'); continue; }
      if (live.has(id.toLowerCase())) { keep('its session is live or kept here'); continue; }
      if (written === null) { keep('its transcripts cannot be read'); continue; }
      const age = c.now - Math.max(await newest(p, st), written.get(id) ?? 0);
      if (!(age >= minAge)) { keep(`its session was written in the last ${days(minAge)}`); continue; }
      const used = inUse(c, p);
      if (used) { keep(used); continue; }
      c.items.push({ id: idOf('checkpoints', p), kind: 'checkpoints', path: p, bytes: 0, uid, dir: true,
        why: `file checkpoints of a Claude session (${a.id}) not written for ${days(age)}` });
    }
  }
}

// when each of [ids]' transcripts under [projects] was last written (the
// newest, for an id in several projects); an id with none is absent. null
// when a project directory cannot be read, so nothing is known to be old.
// A transcript that is not a plain file counts as written now.
async function transcriptTimes(projects: string, ids: Set<string>): Promise<Map<string, number> | null> {
  const out = new Map<string, number>();
  const top = await lst(projects);
  if (!top) return out;
  if (!top.isDirectory()) return null;
  let ents;
  try { ents = await readdir(projects, { withFileTypes: true }); } catch { return null; }
  for (const e of ents) {
    if (!e.isDirectory()) continue;
    let names: string[];
    try { names = await readdir(join(projects, e.name)); } catch { return null; }
    for (const n of names) {
      const id = n.endsWith('.jsonl') ? n.slice(0, -6) : '';
      if (!ids.has(id)) continue;
      const st = await lst(join(projects, e.name, n));
      if (!st) continue;
      out.set(id, Math.max(out.get(id) ?? 0, st.isFile() ? st.mtimeMs : Infinity));
    }
  }
  return out;
}

// a .git in [dir] or one level down: a checkout somebody parked in the
// temp dir may hold work that is nowhere else. true when it cannot be read.
async function holdsGit(dir: string): Promise<boolean> {
  if (await lst(join(dir, '.git'))) return true;
  let ents;
  try { ents = await readdir(dir, { withFileTypes: true }); } catch { return true; }
  for (const e of ents.slice(0, MAX_PEEK)) {
    if (e.isDirectory() && await lst(join(dir, e.name, '.git'))) return true;
  }
  return false;
}

// a directory's size from du, on its own filesystem; 0 when du fails
async function duBytes(run: Run, path: string): Promise<number> {
  try {
    const { stdout } = await run('du', ['-skx', '--', path], { timeout: DU_MS });
    return (Number.parseInt(stdout, 10) || 0) * 1024;
  } catch { return 0; }
}

async function find(d: ReclaimDeps): Promise<{ items: Found[]; kept: Kept[] }> {
  const use = (d.procs ?? procUse)();
  if (use === null) return { items: [], kept: [] };
  const c: Ctx = {
    d, run: d.run ?? runFile, use, now: (d.now ?? Date.now)(), minAge: d.minAgeMs ?? MIN_AGE_MS,
    hostRoots: (d.hostRoots ?? []).map(h => resolve(h)), sessions: d.sessions?.() ?? [], own: d.own ?? [],
    configDirs: (d.accounts ?? []).map(a => resolve(a.configDir)),
    items: [], kept: [],
  };
  const repos: string[] = [], targets: string[] = [];
  const budget = { left: MAX_DIRS };
  for (const r of d.roots) {
    const root = resolve(r);
    // a host root further down is stepped around by the walk
    if (c.hostRoots.some(h => inside(root, h))) continue;
    await walk(c, root, repos, targets, budget);
  }
  await scanWorktrees(c, repos);
  await scanTargets(c, targets);
  await scanTmp(c, resolve(d.tmp ?? tmpdir()));
  await scanCheckpoints(c);
  // a target inside a worktree that goes anyway is counted with it
  const trees = c.items.filter(i => i.kind === 'worktree').map(i => i.path);
  const items = c.items.filter(i => i.kind === 'worktree' || !trees.some(t => inside(i.path, t)));
  return { items, kept: c.kept };
}

const plain = ({ id, kind, path, bytes, why }: ReclaimItem): ReclaimItem => ({ id, kind, path, bytes, why });

/** What could go, sized, largest first within each kind (the largest overall when there are too many); [kept] says why the rest stays. */
export async function scanReclaim(d: ReclaimDeps): Promise<ReclaimScan> {
  const { items, kept } = await find(d);
  const run = d.run ?? runFile;
  // a few du at a time: each is bounded, none holds the others up for long
  let next = 0;
  await Promise.all(Array.from({ length: 4 }, async () => {
    for (let i = next++; i < items.length; i = next++) {
      if (items[i].kind !== 'tmp' || items[i].dir) items[i].bytes = await duBytes(run, items[i].path);
    }
  }));
  // a temp dir can hold thousands of small files: the list rides one
  // session output, so only the largest are offered
  const top = [...items].sort((a, b) => b.bytes - a.bytes || a.path.localeCompare(b.path)).slice(0, d.maxItems ?? MAX_ITEMS);
  top.sort((a, b) => KINDS.indexOf(a.kind) - KINDS.indexOf(b.kind) || b.bytes - a.bytes || a.path.localeCompare(b.path));
  return { items: top.map(plain), totalBytes: top.reduce((n, i) => n + i.bytes, 0), kept };
}

/**
 * Remove the things in [ids] that a scan made now still lists; everything
 * else named is kept, with why. [stop] ends it between two removals.
 */
export async function cleanReclaim(ids: string[], d: ReclaimDeps, stop: () => boolean = () => false): Promise<ReclaimClean> {
  const run = d.run ?? runFile;
  const fresh = await find(d);
  const removed: ReclaimItem[] = [], kept: Kept[] = [];
  for (const id of [...new Set(ids)]) {
    const it = fresh.items.find(i => i.id === id);
    if (!it) {
      const path = pathOf(id);
      kept.push({ path, why: fresh.kept.find(k => k.path === path)?.why ?? 'not something a scan lists now' });
      continue;
    }
    if (stop()) { kept.push({ path: it.path, why: 'stopped before it' }); continue; }
    // sized before it goes, so what was freed can be said
    if (it.kind !== 'tmp' || it.dir) it.bytes = await duBytes(run, it.path);
    const why = await remove(it, d, run);
    if (why) kept.push({ path: it.path, why }); else removed.push(plain(it));
  }
  return { items: removed, kept, bytes: removed.reduce((n, i) => n + i.bytes, 0) };
}

// remove one listed thing; why it stayed, or null when it is gone
async function remove(it: Found, d: ReclaimDeps, run: Run): Promise<string | null> {
  // the removals before this one took time: ask the processes once more
  const use = (d.procs ?? procUse)();
  if (use === null) return 'cannot tell what is in use';
  const dir = it.checkout ?? it.path;
  if (use.cwds.some(p => inside(p, dir)) || use.files.some(p => inside(p, dir))) return 'a process began using it';
  const sessions = d.sessions?.() ?? [];
  if (sessions.some(s => inside(s.cwd, dir))) return 'a session began working in it';
  if (sessions.some(s => (s.edited ?? []).some(e => inside(e, dir)))) return 'a live session can rewind files in it';
  const st = await lst(it.path);
  if (!st) return 'already gone';
  if (it.kind === 'worktree') {
    // git's own checks stand: no --force here, and -d (never -D) below
    try { await hardGit(it.main!, ['worktree', 'remove', it.path], { timeout: RM_MS, also: [it.path] }, run); }
    catch (e) { return errLine(e); }
    if (it.branch) { try { await hardGit(it.main!, ['branch', '-d', it.branch], { timeout: 30_000 }, run); } catch { /* kept */ } }
    return null;
  }
  if (it.kind === 'checkpoints') {
    // exactly a session's directory under a real file-history, still not
    // ours: a session resumed since the scan began is live again
    if (!st.isDirectory() || st.uid !== it.uid || !SESSION_ID.test(basename(it.path))
        || basename(dirname(it.path)) !== 'file-history' || !(await lst(dirname(it.path)))?.isDirectory()) return 'it changed since the scan';
    const ours = d.claudeSessions?.();
    if (!ours || ours.some(s => s.toLowerCase() === basename(it.path).toLowerCase())) return 'its session is live or kept here';
  } else if (it.kind === 'rust-target') {
    if (!st.isDirectory() || !(await lst(join(it.path, 'CACHEDIR.TAG')))?.isFile()) return 'no longer a cargo target directory';
  } else if ((it.dir ? !st.isDirectory() : !st.isFile()) || st.uid !== it.uid) {
    return 'it changed since the scan';
  }
  try { await run('rm', ['-rf', '--', it.path], { timeout: RM_MS }); } catch (e) { return errLine(e); }
  return (await lst(it.path)) ? 'rm left it there' : null;
}

export type ReclaimRequest = { action: 'scan' } | { action: 'clean'; ids: string[] } | { error: string };

export function parseReclaimRequest(opts: string): ReclaimRequest {
  let o: any;
  try { o = JSON.parse(opts); } catch { /* below */ }
  if (!o || typeof o !== 'object' || Array.isArray(o)) return { error: 'the request must be a JSON object' };
  const extra = Object.keys(o).find(k => k !== 'action' && k !== 'ids');
  if (extra !== undefined) return { error: `unknown key "${extra}"` };
  if (o.action === 'scan') return 'ids' in o ? { error: 'a scan takes no ids' } : { action: 'scan' };
  if (o.action !== 'clean') return { error: `unknown action ${JSON.stringify(o.action)}` };
  if (!Array.isArray(o.ids) || !o.ids.length || o.ids.some((i: unknown) => typeof i !== 'string')) return { error: 'clean needs ids, a list of the scan\'s ids' };
  if (o.ids.length > MAX_IDS) return { error: `clean takes at most ${MAX_IDS} ids` };
  return { action: 'clean', ids: o.ids };
}

export interface ReclaimSessionDeps extends ReclaimDeps {
  // one clean at a time on a machine: shared by its reclaim sessions
  lock?: { cleaning: boolean };
}

const gb = (n: number) => n >= 1e9 ? `${(n / 1e9).toFixed(1)} GB` : `${Math.round(n / 1e6)} MB`;
const things = (n: number) => `${n} thing${n === 1 ? '' : 's'}`;

// Not an agent: one scan or one clean, then done. kill stops a clean
// between two removals; send and permission are ignored.
export class ReclaimSession implements DriverSession {
  readonly events = new EventEmitter();
  private killed = false;

  constructor(opts: string, private d: ReclaimSessionDeps) {
    queueMicrotask(() => void this.go(opts));
  }

  private end(status: 'done' | 'failed' | 'killed', detail: string) { this.events.emit('status', { status, detail }); }

  private async go(opts: string) {
    const req = parseReclaimRequest(opts);
    if ('error' in req) return this.end('failed', `free up space refused: ${req.error}`);
    const lock = this.d.lock;
    if (req.action === 'clean' && lock?.cleaning) return this.end('failed', 'free up space refused: a clean is already running here');
    try {
      if (req.action === 'scan') {
        this.events.emit('status', { status: 'running', detail: 'looking for space to free' });
        const { items, totalBytes } = await scanReclaim(this.d);
        this.events.emit('output', { content: JSON.stringify({ reclaim: { items, totalBytes } }) });
        return this.end('done', items.length ? `${gb(totalBytes)} in ${things(items.length)} could be freed` : 'nothing to free');
      }
      if (lock) lock.cleaning = true;
      this.events.emit('status', { status: 'running', detail: 'freeing space' });
      const res = await cleanReclaim(req.ids, this.d, () => this.killed);
      this.events.emit('output', { content: JSON.stringify({ reclaimed: res }) });
      this.end(this.killed ? 'killed' : 'done',
        `freed ${gb(res.bytes)}: removed ${things(res.items.length)}, kept ${res.kept.length}`);
    } catch (e) {
      this.end('failed', `free up space failed: ${errLine(e)}`);
    } finally {
      if (req.action === 'clean' && lock) lock.cleaning = false;
    }
  }

  send(): void {}
  answerPermission(): void {}
  kill(): void { this.killed = true; }
}
