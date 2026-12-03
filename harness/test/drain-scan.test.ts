import test from 'node:test';
import assert from 'node:assert/strict';
import { chmodSync, mkdirSync, mkdtempSync, readFileSync, rmSync, statSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { execFileSync } from 'node:child_process';
import { EventEmitter } from 'node:events';
import { setTimeout as sleep } from 'node:timers/promises';
import { scanDrain, DrainSession, DRAIN_AGENT, DRAIN_DESCRIPTOR, DETACHED, NOT_SCANNED, type DrainDeps } from '../src/drain-scan.js';
import { runFile, type Run } from '../src/reports.js';
import { loadConfig } from '../src/config.js';
import { FakeShip } from './fake-ship.js';
import { Harness } from '../src/harness.js';
import { EchoDriver } from '../src/drivers/echo.js';

const env = { ...process.env, GIT_AUTHOR_NAME: 't', GIT_AUTHOR_EMAIL: 't@t', GIT_COMMITTER_NAME: 't', GIT_COMMITTER_EMAIL: 't@t' };
const git = (dir: string, ...args: string[]) => execFileSync('git', ['-C', dir, ...args], { env, encoding: 'utf8' }).trim();
function commit(dir: string, file: string, text: string) {
  writeFileSync(join(dir, file), text);
  git(dir, 'add', '.');
  git(dir, 'commit', '-q', '-m', file);
}

// a project root, and a place beside it for the remotes repos push to
function rig(over: Partial<DrainDeps> = {}) {
  const base = mkdtempSync(join(tmpdir(), 'reins-dr-'));
  const root = join(base, 'projects'), remotes = join(base, 'remotes');
  mkdirSync(root); mkdirSync(remotes);
  // a repo under the root with one commit on master; pushed to a remote
  // of its own (master tracking it) unless [remote] is false
  const repo = (name: string, remote = true) => {
    const p = join(root, name);
    mkdirSync(join(p, '..'), { recursive: true });
    execFileSync('git', ['init', '-q', '-b', 'master', p]);
    commit(p, 'a', '1\n');
    if (remote) {
      const bare = join(remotes, `${name.replaceAll('/', '-')}.git`);
      execFileSync('git', ['init', '-q', '--bare', '-b', 'master', bare]);
      git(p, 'remote', 'add', 'origin', bare);
      git(p, 'push', '-q', '-u', 'origin', 'master');
    }
    return p;
  };
  const deps: DrainDeps = { roots: [root], ...over };
  return { base, root, repo, deps };
}
const EMPTY = { sessions: [], unpushed: [], unpushedMore: 0, dirty: [], dirtyMore: 0, jobs: [], checkpoints: 0, skipped: 0 };

test('a clean pushed repo yields nothing, and the scan leaves it as it was', async () => {
  const r = rig();
  const p = r.repo('clean');
  const index = statSync(join(p, '.git', 'index')).mtimeMs, fetched = join(p, '.git', 'FETCH_HEAD');
  assert.deepEqual(await scanDrain(r.deps), EMPTY);
  assert.equal(statSync(join(p, '.git', 'index')).mtimeMs, index, 'the index was not rewritten');
  assert.throws(() => statSync(fetched), 'nothing was fetched');
  // no roots at all, and a root that is not there
  assert.deepEqual(await scanDrain({ roots: [] }), EMPTY);
  assert.deepEqual(await scanDrain({ roots: [join(r.base, 'nope')] }), EMPTY);
});

test('unpushed: a branch ahead of its upstream, and one with no upstream', async () => {
  const r = rig();
  const p = r.repo('work');
  commit(p, 'b', '2\n'); commit(p, 'c', '3\n');           // master: 2 ahead of origin/master
  git(p, 'branch', 'same');                               // no upstream, nothing of its own beyond master's
  git(p, 'checkout', '-q', '-b', 'topic'); commit(p, 'd', '4\n');   // no upstream: 3 on no remote
  git(p, 'checkout', '-q', '-b', 'pushed', 'origin/master');
  commit(p, 'e', '5\n'); git(p, 'push', '-q', '-u', 'origin', 'pushed');   // in step with its upstream
  git(p, 'checkout', '-q', 'master');
  const d = await scanDrain(r.deps);
  assert.deepEqual(d.unpushed, [
    { repo: p, branch: 'master', ahead: 2 },
    { repo: p, branch: 'same', ahead: 2 },
    { repo: p, branch: 'topic', ahead: 3 },
  ]);
  assert.equal(d.unpushedMore, 0);
  assert.deepEqual(d.dirty, []);
  // once master is pushed, the branch that only pointed at it has nothing left
  git(p, 'push', '-q', 'origin', 'master');
  assert.deepEqual((await scanDrain(r.deps)).unpushed, [{ repo: p, branch: 'topic', ahead: 1 }]);
});

test('unpushed: a repo with no remote, an upstream that is gone, and a nested repo', async () => {
  const r = rig();
  const local = r.repo('group/local', false);             // two levels down, never pushed
  commit(local, 'b', '2\n');
  const gone = r.repo('gone');
  git(gone, 'checkout', '-q', '-b', 'feat'); commit(gone, 'b', '2\n');
  git(gone, 'push', '-q', '-u', 'origin', 'feat');
  git(gone, 'update-ref', '-d', 'refs/remotes/origin/feat');   // as after a prune: the upstream is set but gone
  git(gone, 'checkout', '-q', 'master');
  const d = await scanDrain(r.deps);
  assert.deepEqual(d.unpushed.sort((a, b) => a.repo.localeCompare(b.repo)), [
    { repo: gone, branch: 'feat', ahead: 1 },
    { repo: local, branch: 'master', ahead: 2 },
  ]);
});

test('dirty: uncommitted and untracked files in a main checkout, counted apart', async () => {
  const r = rig();
  const both = r.repo('both'), loose = r.repo('loose'), staged = r.repo('staged');
  r.repo('clean');
  writeFileSync(join(both, 'a'), 'changed\n');
  writeFileSync(join(both, 'new1'), 'x\n'); writeFileSync(join(both, 'new2'), 'x\n');
  writeFileSync(join(loose, 'new'), 'x\n');
  writeFileSync(join(staged, 'a'), 'changed\n'); writeFileSync(join(staged, 's'), 'x\n'); git(staged, 'add', '.');
  const d = await scanDrain(r.deps);
  assert.deepEqual(d.dirty.sort((a, b) => a.path.localeCompare(b.path)), [
    { path: both, why: '1 uncommitted, 2 untracked' },
    { path: loose, why: '1 untracked' },
    { path: staged, why: '2 uncommitted' },
  ]);
  assert.equal(d.dirtyMore, 0);
  assert.deepEqual(d.unpushed, []);
});

test('dirty: a linked worktree with unmerged or uncommitted work; its branch is listed once', async () => {
  const r = rig();
  const p = r.repo('main');
  const add = (name: string) => { const w = join(r.base, name); git(p, 'worktree', 'add', '-q', '-b', name, w); return w; };
  const ahead = add('ahead'); commit(ahead, 'b', '2\n');                        // commits not on master
  const merged = add('merged'); commit(merged, 'c', '3\n');
  git(p, 'merge', '-q', '--ff-only', 'merged');                                 // on master now
  const picked = add('picked'); commit(picked, 'd', '4\n');
  commit(p, 'e', '5\n'); git(p, 'cherry-pick', git(picked, 'rev-parse', 'HEAD'));   // on master as another commit
  const wip = add('wip'); writeFileSync(join(wip, 'a'), 'changed\n');           // level with master, uncommitted
  const mess = add('mess'); commit(mess, 'f', '6\n'); writeFileSync(join(mess, 'new'), 'x\n');
  add('same');                                                                  // nothing of its own
  git(p, 'push', '-q', 'origin', 'master');
  const d = await scanDrain(r.deps);
  const why = (path: string) => d.dirty.find(x => x.path === path)?.why;
  assert.equal(why(ahead), 'unmerged');
  assert.equal(why(wip), '1 uncommitted');
  assert.equal(why(mess), '1 untracked, unmerged');
  assert.equal(d.dirty.length, 3, 'the main checkout, the merged, the cherry-picked and the untouched one are not listed');
  // branches belong to the repo: each once, under the main checkout
  assert.deepEqual(d.unpushed, [
    { repo: p, branch: 'ahead', ahead: 1 },
    { repo: p, branch: 'mess', ahead: 1 },
    { repo: p, branch: 'picked', ahead: 1 },
  ]);
  // the worktrees lie outside the root: found through their repo, not by the walk
  assert.equal(d.skipped, 0);
});

test('the default branch is the one origin\'s HEAD names, whatever the main checkout is on', async () => {
  const r = rig();
  const p = r.repo('main');
  git(p, 'branch', '-m', 'master', 'trunk'); git(p, 'push', '-q', '-u', 'origin', 'trunk');
  git(p, 'remote', 'set-head', 'origin', 'trunk');
  const w = join(r.base, 'w'); git(p, 'worktree', 'add', '-q', '-b', 'w', w); commit(w, 'b', '2\n');
  // the main checkout sits on the worktree's own commits: still not on trunk
  git(p, 'checkout', '-q', '--detach', git(w, 'rev-parse', 'HEAD'));
  assert.deepEqual((await scanDrain(r.deps)).dirty, [{ path: w, why: 'unmerged' }]);
  git(p, 'checkout', '-q', 'trunk'); git(p, 'merge', '-q', '--ff-only', 'w');
  assert.deepEqual((await scanDrain(r.deps)).dirty, []);
});

test('each list is capped, and says how many it left out', async () => {
  const r = rig();
  const p = r.repo('many', false);
  for (let i = 0; i < 5; i++) git(p, 'branch', `b${i}`);    // with master: 6 branches on no remote
  for (let i = 0; i < 4; i++) writeFileSync(join(r.repo(`d${i}`), 'new'), 'x\n');
  const d = await scanDrain({ ...r.deps, max: 3 });
  assert.equal(d.unpushed.length, 3);
  assert.equal(d.unpushedMore, 3);
  assert.equal(d.dirty.length, 3);
  assert.equal(d.dirtyMore, 1);
  const all = await scanDrain(r.deps);                      // the default cap is far above this
  assert.equal(all.unpushed.length, 6);
  assert.equal(all.dirty.length, 4);
  assert.deepEqual([all.unpushedMore, all.dirtyMore], [0, 0]);
});

test('a project host root is never read', async () => {
  const r = rig();
  const far = r.repo('mnt/far', false); writeFileSync(join(far, 'new'), 'x\n');
  const near = r.repo('near', false);
  const ran: string[] = [];
  const run: Run = (cmd, args, o) => { ran.push(args.join(' ')); return runFile(cmd, args, o); };
  // a host root inside the project root: only that part is skipped
  const d = await scanDrain({ ...r.deps, run, hostRoots: [join(r.root, 'mnt')] });
  assert.deepEqual(d.unpushed, [{ repo: near, branch: 'master', ahead: 1 }]);
  assert.deepEqual(d.dirty, []);
  assert.equal(d.skipped, 0, 'passed over, not failed');
  assert.deepEqual(ran.filter(a => a.includes(join(r.root, 'mnt'))), [], 'no git was pointed at the host root');
  // the project root itself under a host root: nothing at all
  ran.splice(0);
  assert.deepEqual(await scanDrain({ ...r.deps, run, hostRoots: [r.base] }), EMPTY);
  assert.equal(ran.length, 0);
  // a worktree of a local repo that lies under a host root is not read either
  const w = join(r.base, 'host', 'w'); mkdirSync(join(r.base, 'host'));
  git(near, 'worktree', 'add', '-q', '-b', 'w', w); writeFileSync(join(w, 'new'), 'x\n');
  ran.splice(0);
  assert.deepEqual((await scanDrain({ ...r.deps, run, hostRoots: [join(r.root, 'mnt'), join(r.base, 'host')] })).dirty, []);
  assert.deepEqual(ran.filter(a => a.startsWith(`-C ${w} `)), []);
});

test('only a project host root and what is under it is passed over: a repo beside one is scanned', async () => {
  const r = rig();
  // the host root three levels down; its ancestors hold local repos too
  const host = join(r.root, 'remote', 'gpu', 'proj');
  const far = r.repo('remote/gpu/proj/far', false); writeFileSync(join(far, 'new'), 'x\n');
  const beside = r.repo('remote/local-thing', false); writeFileSync(join(beside, 'new'), 'x\n');
  const deeper = r.repo('remote/gpu/sibling', false);
  const ran: string[] = [];
  const run: Run = (cmd, args, o) => { ran.push(args.join(' ')); return runFile(cmd, args, o); };
  const d = await scanDrain({ ...r.deps, run, hostRoots: [host] });
  assert.deepEqual(d.unpushed.sort((a, b) => a.repo.localeCompare(b.repo)), [
    { repo: deeper, branch: 'master', ahead: 1 },
    { repo: beside, branch: 'master', ahead: 1 },
  ]);
  assert.deepEqual(d.dirty, [{ path: beside, why: '1 untracked' }]);
  assert.equal(d.skipped, 0);
  assert.deepEqual(ran.filter(a => a.includes(host)), [], 'no git was pointed at the host root');
  rmSync(r.base, { recursive: true, force: true });
});

test('a checkout with a project host root inside it: its refs are read, its files are not, and it is said', async () => {
  const r = rig();
  const p = r.repo('holder', false);
  mkdirSync(join(p, 'mnt')); writeFileSync(join(p, 'mnt', 'remote-file'), 'x\n'); writeFileSync(join(p, 'new'), 'x\n');
  git(p, 'stash', '-q', '-u'); writeFileSync(join(p, 'new'), 'x\n');
  const ran: string[] = [];
  const run: Run = (cmd, args, o) => { ran.push(args.slice(2).join(' ')); return runFile(cmd, args, o); };
  const d = await scanDrain({ ...r.deps, run, hostRoots: [join(p, 'mnt')] });
  assert.deepEqual(d.unpushed, [{ repo: p, branch: 'master', ahead: 1 }]);
  assert.equal(d.skipped, 1);
  assert.equal(d.dirty.length, 2);
  assert.equal(d.dirty[0].path, p);
  assert.match(d.dirty[0].why, /^not scanned: the project host root .*mnt is inside it, so its files were not read$/);
  assert.deepEqual(d.dirty[1], { path: p, why: '1 stash' });
  assert.ok(!ran.some(a => a.startsWith('status')), 'no status walked into the host root');
  rmSync(r.base, { recursive: true, force: true });
});

test('stashes are found, counted on the repo\'s main checkout', async () => {
  const r = rig();
  const p = r.repo('stashy'), clean = r.repo('clean');
  writeFileSync(join(p, 'a'), 'one\n'); git(p, 'stash', '-q');
  writeFileSync(join(p, 'a'), 'two\n'); git(p, 'stash', '-q');
  // one made in a linked worktree is the repo's all the same
  const w = join(r.base, 'w'); git(p, 'worktree', 'add', '-q', '-b', 'w', w);
  writeFileSync(join(w, 'a'), 'three\n'); git(w, 'stash', '-q');
  git(p, 'push', '-q', 'origin', 'w');
  const d = await scanDrain(r.deps);
  assert.deepEqual(d.dirty, [{ path: p, why: '3 stashes' }]);
  assert.deepEqual(d.unpushed, []);
  assert.equal(d.skipped, 0);
  // beside uncommitted work, in one row; and a single one in the singular
  git(p, 'stash', 'drop', '-q'); git(p, 'stash', 'drop', '-q');
  writeFileSync(join(p, 'new'), 'x\n');
  assert.deepEqual((await scanDrain(r.deps)).dirty, [{ path: p, why: '1 stash, 1 untracked' }]);
  // a stash whose log is gone is still one
  rmSync(join(p, '.git', 'logs', 'refs', 'stash'));
  assert.deepEqual((await scanDrain(r.deps)).dirty, [{ path: p, why: '1 stash, 1 untracked' }]);
  assert.equal(git(clean, 'stash', 'list'), '');
  rmSync(r.base, { recursive: true, force: true });
});

test('a main checkout on a detached HEAD: the commits no branch or remote has are unpushed', async () => {
  const r = rig();
  const p = r.repo('detached');
  git(p, 'checkout', '-q', '--detach');
  // detached at a pushed commit: nothing of its own
  assert.deepEqual(await scanDrain(r.deps), EMPTY);
  commit(p, 'b', '2\n'); commit(p, 'c', '3\n');
  const d = await scanDrain(r.deps);
  assert.deepEqual(d.unpushed, [{ repo: p, branch: DETACHED, ahead: 2 }]);
  assert.equal(DETACHED, 'detached HEAD');
  assert.deepEqual(d.dirty, []);
  // a branch at the same commits is what is listed then, not the HEAD too
  git(p, 'branch', 'keep');
  assert.deepEqual((await scanDrain(r.deps)).unpushed, [{ repo: p, branch: 'keep', ahead: 2 }]);
  // and once that is pushed, nothing
  git(p, 'push', '-q', 'origin', 'keep');
  assert.deepEqual(await scanDrain(r.deps), EMPTY);
  rmSync(r.base, { recursive: true, force: true });
});

test('a project root that is itself a repo is scanned', async () => {
  const r = rig();
  execFileSync('git', ['init', '-q', '-b', 'master', r.root]);
  commit(r.root, 'a', '1\n'); writeFileSync(join(r.root, 'new'), 'x\n');
  const d = await scanDrain(r.deps);
  assert.deepEqual(d.unpushed, [{ repo: r.root, branch: 'master', ahead: 1 }]);
  assert.deepEqual(d.dirty, [{ path: r.root, why: '1 untracked' }]);
  assert.equal(d.skipped, 0);
  // named twice, scanned once
  assert.deepEqual((await scanDrain({ roots: [r.root, r.root] })).unpushed.length, 1);
  rmSync(r.base, { recursive: true, force: true });
});

test('a linked worktree under the roots is scanned with its repo, also when the repo is outside them', async () => {
  const r = rig();
  // the main repo beside the roots, a worktree of it under them
  const main = join(r.base, 'elsewhere');
  execFileSync('git', ['init', '-q', '-b', 'master', main]);
  commit(main, 'a', '1\n');
  const w = join(r.root, 'wt'); git(main, 'worktree', 'add', '-q', '-b', 'topic', w);
  commit(w, 'b', '2\n'); writeFileSync(join(w, 'new'), 'x\n');
  const d = await scanDrain(r.deps);
  assert.deepEqual(d.unpushed, [{ repo: main, branch: 'master', ahead: 1 }, { repo: main, branch: 'topic', ahead: 2 }]);
  assert.deepEqual(d.dirty, [{ path: w, why: '1 untracked, unmerged' }]);
  assert.equal(d.skipped, 0);
  // a root that is itself such a worktree
  const viaRoot = await scanDrain({ roots: [w] });
  assert.deepEqual([viaRoot.unpushed, viaRoot.dirty, viaRoot.skipped], [d.unpushed, d.dirty, 0]);
  // its repo under a project host root: on another machine, said and counted
  const far = await scanDrain({ ...r.deps, hostRoots: [main] });
  assert.equal(far.skipped, 1);
  assert.deepEqual(far.unpushed, []);
  assert.deepEqual(far.dirty.map(x => x.path), [w]);
  assert.match(far.dirty[0].why, /^not scanned: its repository .*elsewhere is under a project host root$/);
  // its repo gone: it cannot be said what it holds, so that is said
  rmSync(main, { recursive: true, force: true });
  const lost = await scanDrain(r.deps);
  assert.deepEqual(lost, { ...EMPTY, skipped: 1, dirty: [{ path: w, why: `${NOT_SCANNED}it is a linked worktree whose repository could not be found` }] });
  rmSync(r.base, { recursive: true, force: true });
});

test('a scan that runs out of directories says so, and never reads as nothing found', async () => {
  const r = rig();
  for (const n of ['a', 'b', 'c']) mkdirSync(join(r.root, 'plain', n), { recursive: true });
  const p = r.repo('zz', false);
  // enough for all of it: the root, plain and its three
  assert.equal((await scanDrain({ ...r.deps, maxDirs: 5 })).skipped, 0);
  const d = await scanDrain({ ...r.deps, maxDirs: 3 });
  assert.equal(d.skipped, 1);
  assert.equal(d.dirty.length, 1);
  assert.ok(d.dirty[0].path.startsWith(join(r.root, 'plain')), d.dirty[0].path);
  assert.match(d.dirty[0].why, /^not scanned: the scan stops after 3 directories: this one and the ones after it were not looked at$/);
  // what was reached before is still reported
  assert.deepEqual(d.unpushed, [{ repo: p, branch: 'master', ahead: 1 }]);
  // none at all: the root itself is what was left out
  const none = await scanDrain({ ...r.deps, maxDirs: 0 });
  assert.deepEqual([none.skipped, none.dirty.map(x => x.path)], [1, [r.root]]);
  // the session's last word says it too
  const evs = await ended(new DrainSession({ ...r.deps, maxDirs: 0 }));
  assert.equal(evs.at(-1)!.detail, '1 place not looked at');
  rmSync(r.base, { recursive: true, force: true });
});

test('a directory that cannot be read is said and counted', { skip: process.getuid?.() === 0 && 'root reads everything' }, async () => {
  const r = rig();
  const shut = join(r.root, 'group', 'shut'), deep = join(r.root, 'x', 'y', 'deep');
  mkdirSync(shut, { recursive: true }); mkdirSync(deep, { recursive: true });
  const p = r.repo('open', false);
  chmodSync(shut, 0o000); chmodSync(deep, 0o000);
  try {
    const d = await scanDrain(r.deps);
    assert.equal(d.skipped, 2);
    // one that would have been entered, and one at the depth where only its .git is looked for
    assert.deepEqual(d.dirty.sort((a, b) => a.path.localeCompare(b.path)), [
      { path: shut, why: `${NOT_SCANNED}it could not be read (EACCES)` },
      { path: deep, why: `${NOT_SCANNED}it could not be read (EACCES)` },
    ]);
    assert.deepEqual(d.unpushed, [{ repo: p, branch: 'master', ahead: 1 }]);
    const evs = await ended(new DrainSession(r.deps));
    assert.equal(evs.at(-1)!.detail, '1 unpushed branch, 2 places not looked at');
  } finally {
    chmodSync(shut, 0o700); chmodSync(deep, 0o700);
    rmSync(r.base, { recursive: true, force: true });
  }
});

test('a repo whose git fails or times out is skipped and counted, never fatal', async () => {
  const r = rig();
  const bad = r.repo('bad', false), good = r.repo('good', false), slow = r.repo('slow', false);
  writeFileSync(join(bad, 'new'), 'x\n'); writeFileSync(join(good, 'new'), 'x\n'); writeFileSync(join(slow, 'new'), 'x\n');
  const timeouts: Array<number | undefined> = [];
  const run: Run = (cmd, args, o) => {
    timeouts.push(o?.timeout);
    if (args[1] === bad) return Promise.reject(Object.assign(new Error('fatal: bad object HEAD'), { code: 128 }));
    // as execFile ends a run that outlasts its timeout; only the status hangs
    if (args[1] === slow && args[2] === 'status') return Promise.reject(Object.assign(new Error('Command failed: git status'), { killed: true, signal: 'SIGTERM', code: null }));
    return runFile(cmd, args, o);
  };
  const d = await scanDrain({ ...r.deps, run });
  assert.equal(d.skipped, 2);
  // nothing half-read of a skipped repo is reported
  assert.deepEqual(d.unpushed, [{ repo: good, branch: 'master', ahead: 1 }]);
  assert.deepEqual(d.dirty, [{ path: good, why: '1 untracked' }]);
  assert.ok(timeouts.every(t => typeof t === 'number' && t > 0 && t <= 30_000), 'every git ran with a timeout');
  // every repo failing is still an answer
  const none = await scanDrain({ ...r.deps, run: () => Promise.reject(new Error('spawn git ENOENT')) });
  assert.deepEqual(none, { ...EMPTY, skipped: 3 });
});

test('every git call is read-only and hardened', async () => {
  const r = rig();
  const p = r.repo('main');
  commit(p, 'b', '2\n'); git(p, 'branch', 'loose');
  const w = join(r.base, 'w'); git(p, 'worktree', 'add', '-q', '-b', 'w', w); commit(w, 'c', '3\n');
  const calls: Array<{ cmd: string; sub: string; env?: NodeJS.ProcessEnv }> = [];
  const run: Run = (cmd, args, o) => { calls.push({ cmd, sub: args[2], env: o?.env }); return runFile(cmd, args, o); };
  await scanDrain({ ...r.deps, run });
  assert.ok(calls.length > 0);
  for (const c of calls) {
    assert.equal(c.cmd, 'git');
    assert.ok(['config', 'for-each-ref', 'rev-list', 'worktree', 'status', 'merge-base', 'cherry'].includes(c.sub), c.sub);
    assert.equal(c.env?.GIT_OPTIONAL_LOCKS, '0');
    assert.equal(c.env?.GIT_CONFIG_KEY_1, 'core.hooksPath');
  }
});

test('sessions, their watched jobs and their checkpoints are told from the live sessions', async () => {
  const r = rig();
  const sessions = () => [
    { controller: '~zod', key: '0v1', cwd: '/w/a', working: true, jobs: [{ host: 'me@far', id: 'j1' }, { host: 'me@far', id: 'j2' }], checkpoints: true },
    { controller: '~nec', key: '0v2', cwd: '/w/b', working: false, jobs: [], checkpoints: false },
    { controller: '~zod', key: '0v3', cwd: '', working: false, jobs: [{ host: 'other', id: 'j3' }], checkpoints: true },
    { controller: '~zod', key: '0v4', cwd: '/w/c', working: false },
  ];
  const d = await scanDrain({ ...r.deps, sessions });
  assert.deepEqual(d.sessions, [
    { key: '0v1', controller: '~zod', cwd: '/w/a', working: true },
    { key: '0v2', controller: '~nec', cwd: '/w/b', working: false },
    { key: '0v3', controller: '~zod', cwd: '', working: false },
    { key: '0v4', controller: '~zod', cwd: '/w/c', working: false },
  ]);
  assert.deepEqual(d.jobs, [{ host: 'me@far', id: 'j1' }, { host: 'me@far', id: 'j2' }, { host: 'other', id: 'j3' }]);
  assert.equal(d.checkpoints, 2);
});

// a session's events until it ends
function ended(s: DrainSession): Promise<Array<{ type: string; [k: string]: any }>> {
  const evs: Array<{ type: string }> = [];
  return new Promise(res => {
    s.events.on('output', (e: any) => evs.push({ type: 'output', ...e }));
    s.events.on('status', (e: any) => { evs.push({ type: 'status', ...e }); if (e.status !== 'running') res(evs); });
  });
}

test('a session: one output, then done; a failure is one short line; a kill stops it', async () => {
  const r = rig();
  const p = r.repo('main', false); writeFileSync(join(p, 'new'), 'x\n');
  const evs = await ended(new DrainSession(r.deps));
  const outs = evs.filter(e => e.type === 'output');
  assert.equal(outs.length, 1);
  const body = JSON.parse(outs[0].content);
  assert.deepEqual(Object.keys(body), ['drain']);
  assert.deepEqual(Object.keys(body.drain), ['sessions', 'unpushed', 'unpushedMore', 'dirty', 'dirtyMore', 'jobs', 'checkpoints', 'skipped']);
  assert.deepEqual(body.drain.dirty, [{ path: p, why: '1 untracked' }]);
  assert.deepEqual(evs.at(-1), { type: 'status', status: 'done', detail: '1 unpushed branch, 1 checkout with work in it' });
  assert.equal(evs.indexOf(outs[0]), evs.length - 2, 'the output comes just before the end');
  // nothing found
  const quiet = await ended(new DrainSession({ roots: [] }));
  assert.equal(quiet.filter(e => e.type === 'output').length, 1);
  assert.deepEqual(quiet.at(-1), { type: 'status', status: 'done', detail: 'nothing to drain' });
  // the session list throwing: failed, with the first line and no stack
  const bad = await ended(new DrainSession({ ...r.deps, sessions: () => { throw new Error('boom\n    at somewhere (x.ts:1:1)'); } }));
  assert.equal(bad.filter(e => e.type === 'output').length, 0);
  assert.deepEqual(bad.at(-1), { type: 'status', status: 'failed', detail: 'drain check failed: boom' });
  // killed while it scans: no output
  r.repo('other', false);
  let s: DrainSession;
  const run: Run = (cmd, args, o) => { s.kill(); return runFile(cmd, args, o); };
  s = new DrainSession({ ...r.deps, run });
  const killed = await ended(s);
  assert.equal(killed.filter(e => e.type === 'output').length, 0);
  assert.equal(killed.at(-1)!.status, 'killed');
});

test('the harness lists drain-scan when it is on, and runs it for a controller', async () => {
  const r = rig();
  const p = r.repo('main', false); writeFileSync(join(p, 'new'), 'x\n');
  const mnt = join(r.base, 'mnt'); mkdirSync(join(mnt, 'proj'), { recursive: true });
  const cfgPath = join(r.base, 'harness.json');
  // an account of its own: with none, the default is this machine's real ~/.claude
  writeFileSync(cfgPath, JSON.stringify({ projectRoots: [r.root], accounts: [{ id: 't', configDir: join(r.base, 'claude') }],
    projectHosts: [{ root: mnt, ssh: 'me@far', remoteRoot: '/srv', mounted: false }] }), { mode: 0o600 });
  // a Claude-like driver: its session under the host root watches a job
  // and has edited a file, once it is sent a message
  const claude: any = { type: 'claude-code', reportsTurns: true,
    discover: async () => [{ id: 'claude-code', type: 'claude-code', name: 'Claude', meta: '{}' }],
    start: () => {
      const events = new EventEmitter();
      let dirs: string[] = [];
      queueMicrotask(() => events.emit('status', { status: 'running', detail: '' }));
      return { events, answerPermission() {}, kill() { events.emit('status', { status: 'killed', detail: '' }); },
        checkpointDirs: () => dirs,
        send() {
          dirs = [join(mnt, 'proj')];
          events.emit('turn', { working: true });
          events.emit('host-jobs', { ids: ['job-1'] });
        } };
    } };
  const start = async (drain: Partial<DrainDeps> | null) => {
    const ship = new FakeShip();
    await ship.listen();
    const stateFile = join(mkdtempSync(join(tmpdir(), 'reins-dr-')), 's.json');
    const harness = new Harness(ship.sockPath, [new EchoDriver(), claude], { reconnectMs: 50, cfg: loadConfig(cfgPath, () => {}), cfgPath, stateFile, drain });
    await harness.start();
    await sleep(150);
    const evs = () => ship.received.filter((m: any) => 'event' in m).map((m: any) => m.event);
    return { ship, harness, evs, stateFile, done: async () => { await harness.stop(); await ship.close(); } };
  };
  const off = await start(null);
  try {
    assert.ok(!off.evs().find((e: any) => e.type === 'hello').agents.some((a: any) => a.id === DRAIN_AGENT));
    off.ship.sendReq('r1', { action: 'start', sid: { controller: '~zod', key: '0v1' }, agentId: DRAIN_AGENT, cwd: '', opts: '{}' });
    await sleep(150);
    assert.ok(off.evs().some((e: any) => e.type === 'error' && /unknown agent/.test(e.msg)));
  } finally { await off.done(); }
  const on = await start({});
  try {
    const listed = on.evs().find((e: any) => e.type === 'hello').agents.find((a: any) => a.id === DRAIN_AGENT);
    assert.deepEqual({ id: listed.id, type: listed.type, name: listed.name }, { id: 'drain-scan', type: 'drain-scan', name: DRAIN_DESCRIPTOR.name });
    on.ship.sendReq('r1', { action: 'start', sid: { controller: '~zod', key: '0v1' }, agentId: 'echo', cwd: p, opts: '{}' });
    on.ship.sendReq('r2', { action: 'start', sid: { controller: '~nec', key: '0v2' }, agentId: 'claude-code', cwd: join(mnt, 'proj'), opts: '{}' });
    await sleep(150);
    on.ship.sendReq('r3', { action: 'send', sid: { controller: '~nec', key: '0v2' }, text: 'go', images: [] });
    await sleep(150);
    // opts are not read: anything at all starts the one scan
    on.ship.sendReq('r4', { action: 'start', sid: { controller: '~zod', key: '0v3' }, agentId: DRAIN_AGENT, cwd: '', opts: '{"action":"clean","ids":["x"]}' });
    const mine = () => on.evs().filter((e: any) => e.sid?.key === '0v3');
    for (let i = 0; i < 100 && !mine().some((e: any) => e.type === 'status' && e.status === 'done'); i++) await sleep(100);
    assert.equal(mine().filter((e: any) => e.type === 'status').at(-1).status, 'done');
    const outs = mine().filter((e: any) => e.type === 'output').map((e: any) => JSON.parse(e.content));
    assert.equal(outs.length, 1, 'exactly one output, and no turn mark of its own');
    // the two agent sessions, not the scan itself
    assert.deepEqual(outs[0].drain, {
      sessions: [
        { key: '0v1', controller: '~zod', cwd: p, working: false },
        { key: '0v2', controller: '~nec', cwd: join(mnt, 'proj'), working: true },
      ],
      unpushed: [{ repo: p, branch: 'master', ahead: 1 }], unpushedMore: 0,
      dirty: [{ path: p, why: '1 untracked' }], dirtyMore: 0,
      jobs: [{ host: 'me@far', id: 'job-1' }],
      checkpoints: 1,
      skipped: 0,
    });
    // it is gone once done, and was never a kept session
    assert.deepEqual(on.harness.liveSids().map(s => s.key).sort(), ['0v1', '0v2']);
    assert.ok(!readFileSync(on.stateFile, 'utf8').includes('0v3'));
  } finally { await on.done(); }
});
