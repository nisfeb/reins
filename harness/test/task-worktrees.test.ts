import test from 'node:test';
import assert from 'node:assert/strict';
import { EventEmitter } from 'node:events';
import { existsSync, mkdirSync, mkdtempSync, readFileSync, realpathSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { execFileSync } from 'node:child_process';
import { setTimeout as sleep } from 'node:timers/promises';
import { TaskTrees, taskTag } from '../src/task-worktrees.js';
import { scanReclaim } from '../src/reclaim.js';
import { ChangesDriver } from '../src/changes.js';
import { loadConfig } from '../src/config.js';
import { runFile, type Run } from '../src/reports.js';
import { FakeShip } from './fake-ship.js';
import { Harness } from '../src/harness.js';
import type { Driver } from '../src/driver.js';

const env = { ...process.env, GIT_AUTHOR_NAME: 't', GIT_AUTHOR_EMAIL: 't@t', GIT_COMMITTER_NAME: 't', GIT_COMMITTER_EMAIL: 't@t' };
const git = (dir: string, ...args: string[]) => execFileSync('git', ['-C', dir, ...args], { env, encoding: 'utf8' }).trim();
function commit(dir: string, file: string, text: string) {
  writeFileSync(join(dir, file), text);
  git(dir, 'add', '.');
  git(dir, 'commit', '-q', '-m', file);
}

const TASK = '0v1a.bcdef.ghijk.lmnop', TAG = '1abcdefg';
const SID = '~zod/0va';
const nobody = () => [] as string[];

// a project root holding one repo (root/proj) with a subdirectory, and
// where its task worktree goes
function rig() {
  const base = realpathSync(mkdtempSync(join(tmpdir(), 'reins-tt-')));
  const root = join(base, 'projects'), main = join(root, 'proj');
  mkdirSync(root);
  execFileSync('git', ['init', '-q', '-b', 'master', main]);
  mkdirSync(join(main, 'sub'));
  writeFileSync(join(main, 'sub', 'keep'), 'x\n');
  commit(main, 'a', '1\n');
  return { base, root, main, tree: join(root, `proj-task-${TAG}`), file: join(base, 'task-worktrees.json') };
}

test('a task id gives its first 8 characters, and nothing else gives a tag', () => {
  assert.equal(taskTag(TASK), TAG);
  assert.equal(taskTag('0v5'), '5');
  for (const bad of [undefined, 7, '', '0v', 'abc', '0v1a/../x', '0v1a b', '0vXYZ', '0v1..2', '--force']) assert.equal(taskTag(bad), null, String(bad));
});

test('a task start in a main checkout gets a worktree beside it, on its own branch from HEAD', async () => {
  const r = rig();
  const trees = new TaskTrees({ file: r.file, cwds: nobody });
  const p = await trees.place(r.main, TASK, SID);
  assert.equal(p.cwd, r.tree);
  assert.equal(p.tree?.branch, `task/${TAG}`);
  assert.equal(git(r.tree, 'rev-parse', '--abbrev-ref', 'HEAD'), `task/${TAG}`);
  assert.equal(git(r.tree, 'rev-parse', 'HEAD'), git(r.main, 'rev-parse', 'HEAD'));
  assert.match(p.note!, new RegExp(`working in ${r.tree} on branch task/${TAG}`));
  assert.match(p.tell!, new RegExp(`${r.tree}, on branch task/${TAG}`));
  // kept beside the config, private, for the sweep after a restart
  assert.deepEqual(JSON.parse(readFileSync(r.file, 'utf8')).trees, [{ task: TASK, main: r.main, path: r.tree, branch: `task/${TAG}`, sid: SID, cwd: r.tree }]);
  assert.deepEqual(new TaskTrees({ file: r.file }).all().map(t => t.path), [r.tree]);
});

test('a start in a subdirectory works in the same one of the worktree', async () => {
  const r = rig();
  const p = await new TaskTrees({ cwds: nobody }).place(join(r.main, 'sub'), TASK, SID);
  assert.equal(p.cwd, join(r.tree, 'sub'));
  assert.equal(p.tree?.path, r.tree);
});

test('a task prompted again gets its worktree back, with what it holds', async () => {
  const r = rig();
  const trees = new TaskTrees({ file: r.file, cwds: nobody });
  await trees.place(r.main, TASK, SID);
  commit(r.tree, 'b', '2\n');
  writeFileSync(join(r.tree, 'wip'), 'half\n');
  const again = await trees.place(r.main, TASK, '~zod/0vb');
  assert.equal(again.cwd, r.tree);
  assert.match(again.note!, /^back in /);
  assert.equal(readFileSync(join(r.tree, 'wip'), 'utf8'), 'half\n');
  assert.equal(git(r.main, 'worktree', 'list').split('\n').length, 2);
  assert.equal(trees.all().length, 1);
  assert.equal(trees.forSession('~zod/0vb')?.path, r.tree);
  assert.equal(trees.forSession(SID), undefined);
});

test('a branch that outlived its worktree is carried on from', async () => {
  const r = rig();
  const trees = new TaskTrees({ cwds: nobody });
  await trees.place(r.main, TASK, SID);
  commit(r.tree, 'b', '2\n');
  const head = git(r.tree, 'rev-parse', 'HEAD');
  git(r.main, 'worktree', 'remove', r.tree);
  const p = await trees.place(r.main, TASK, SID);
  assert.equal(p.cwd, r.tree);
  assert.equal(git(r.tree, 'rev-parse', 'HEAD'), head);
});

test('no worktree outside a repo, in a linked worktree, under a host root, without a task, or when turned off', async () => {
  const r = rig();
  const plain = mkdtempSync(join(tmpdir(), 'reins-tt-plain-'));
  const linked = join(r.root, 'linked');
  git(r.main, 'worktree', 'add', '-q', '-b', 'linked', linked);
  const count = () => git(r.main, 'worktree', 'list').split('\n').length;
  const trees = new TaskTrees({ cwds: nobody });
  assert.deepEqual(await trees.place(plain, TASK, SID), { cwd: plain });          // not a repo
  assert.deepEqual(await trees.place(linked, TASK, SID), { cwd: linked });        // a worktree already
  assert.deepEqual(await trees.place(r.main, undefined, SID), { cwd: r.main });   // not a task's start
  assert.deepEqual(await trees.place(r.main, '../x', SID), { cwd: r.main });
  assert.equal(trees.wanted(undefined), false);
  assert.equal(trees.wanted(TASK), true);
  const host = { root: r.root, ssh: 'u@h', port: null, remoteRoot: '/r', mounted: false, list: true, guard: [] };
  const calls: string[][] = [];
  const spy: Run = (c, a, o) => { calls.push(a); return runFile(c, a, o); };
  assert.deepEqual(await new TaskTrees({ hosts: [host], run: spy }).place(r.main, TASK, SID), { cwd: r.main });
  assert.deepEqual(calls, []);   // a host's tree is not even asked about
  const off = new TaskTrees({ create: false });
  assert.equal(off.wanted(TASK), false);
  assert.deepEqual(await off.place(r.main, TASK, SID), { cwd: r.main });
  assert.equal(count(), 2);
  assert.equal(existsSync(r.tree), false);
});

test('taskWorktrees in harness.json: on unless false', () => {
  const dir = mkdtempSync(join(tmpdir(), 'reins-tt-cfg-'));
  const load = (raw: object, warn: string[] = []) => {
    writeFileSync(join(dir, 'h.json'), JSON.stringify(raw));
    return loadConfig(join(dir, 'h.json'), m => warn.push(m)).taskWorktrees;
  };
  assert.equal(load({}), true);
  assert.equal(load({ taskWorktrees: true }), true);
  assert.equal(load({ taskWorktrees: false }), false);
  const warn: string[] = [];
  assert.equal(load({ taskWorktrees: 'no' }, warn), true);
  assert.match(warn[0], /taskWorktrees must be true or false/);
});

test('a worktree that cannot be made falls back to the cwd, and says why', async () => {
  const r = rig();
  // something else already sits where it would go
  mkdirSync(r.tree);
  writeFileSync(join(r.tree, 'mine'), 'x\n');
  const trees = new TaskTrees({ file: r.file, cwds: nobody });
  const p = await trees.place(r.main, TASK, SID);
  assert.equal(p.cwd, r.main);
  assert.equal(p.tree, undefined);
  assert.equal(p.tell, undefined);
  assert.match(p.note!, /no worktree for this task \(.*in the way\); working in /);
  assert.equal(trees.all().length, 0);
  // git itself failing (here: every worktree add) is the same fallback
  const r2 = rig();
  const failing: Run = (c, a, o) => a.includes('add') ? Promise.reject(Object.assign(new Error('x'), { stderr: 'fatal: disk full\n' })) : runFile(c, a, o);
  const p2 = await new TaskTrees({ run: failing }).place(r2.main, TASK, SID);
  assert.equal(p2.cwd, r2.main);
  assert.match(p2.note!, /no worktree for this task \(fatal: disk full\)/);
  // and a git that hangs is cut off, never waited on: the timeout is passed
  const seen: Array<number | undefined> = [];
  const timed: Run = (c, a, o) => { seen.push(o?.timeout); return runFile(c, a, o); };
  await new TaskTrees({ run: timed, cwds: nobody }).place(r2.main, TASK, SID);
  assert.ok(seen.length > 0 && seen.every(t => typeof t === 'number' && t > 0));
});

test('git for the worktree runs none of the repo\'s own programs', async () => {
  const r = rig();
  const mark = join(r.base, 'ran');
  const hook = join(r.main, '.git', 'hooks', 'post-checkout');
  writeFileSync(hook, `#!/bin/sh\ntouch '${mark}'\n`, { mode: 0o755 });
  await new TaskTrees({ cwds: nobody }).place(r.main, TASK, SID);
  assert.ok(existsSync(r.tree));
  assert.equal(existsSync(mark), false);
});

test('the sweep removes a clean merged worktree nobody uses, with its branch', async () => {
  const r = rig();
  const trees = new TaskTrees({ file: r.file, cwds: nobody });
  await trees.place(r.main, TASK, SID);
  commit(r.tree, 'b', '2\n');
  // its session still lives: it stays, merged or not
  git(r.main, 'merge', '-q', '--ff-only', `task/${TAG}`);
  assert.deepEqual(await trees.sweep(() => [join(r.tree, 'sub')]), []);
  assert.ok(existsSync(r.tree));
  // ended: it goes
  assert.deepEqual(await trees.sweep(nobody), [r.tree]);
  assert.equal(existsSync(r.tree), false);
  assert.equal(git(r.main, 'branch', '--list', `task/${TAG}`), '');
  assert.deepEqual(JSON.parse(readFileSync(r.file, 'utf8')).trees, []);
  assert.ok(existsSync(join(r.main, 'b')));
});

test('the sweep removes a cherry-picked one; its branch stays for git -d to refuse', async () => {
  const r = rig();
  const trees = new TaskTrees({ cwds: nobody });
  await trees.place(r.main, TASK, SID);
  commit(r.tree, 'b', '2\n');
  commit(r.main, 'c', '3\n');
  git(r.main, 'cherry-pick', git(r.tree, 'rev-parse', 'HEAD'));
  assert.deepEqual(await trees.sweep(nobody), [r.tree]);
  assert.notEqual(git(r.main, 'branch', '--list', `task/${TAG}`), '');
});

test('the sweep keeps whatever would lose work or is in use', async () => {
  const kept = async (spoil: (r: ReturnType<typeof rig>) => void, deps: { cwds?: (r: ReturnType<typeof rig>) => string[] | null } = {}) => {
    const r = rig();
    const trees = new TaskTrees({ file: r.file, cwds: () => (deps.cwds ? deps.cwds(r) : []) });
    await trees.place(r.main, TASK, SID);
    spoil(r);
    assert.deepEqual(await trees.sweep(nobody), []);
    assert.ok(existsSync(r.tree));
    assert.equal(trees.all().length, 1);   // still watched
  };
  await kept(r => commit(r.tree, 'b', '2\n'));                        // commits not on the main checkout
  await kept(r => writeFileSync(join(r.tree, 'a'), 'changed\n'));     // uncommitted
  await kept(r => writeFileSync(join(r.tree, 'new'), 'x\n'));         // untracked
  await kept(r => git(r.main, 'worktree', 'lock', r.tree));           // locked
  await kept(() => {}, { cwds: r => [join(r.tree, 'sub')] });         // a process works there
  await kept(() => {}, { cwds: () => null });                         // cannot tell
});

test('a worktree removed by other means is forgotten, not made again', async () => {
  const r = rig();
  const trees = new TaskTrees({ file: r.file, cwds: nobody });
  await trees.place(r.main, TASK, SID);
  git(r.main, 'worktree', 'remove', r.tree);
  assert.deepEqual(await trees.sweep(nobody), []);
  assert.deepEqual(trees.all(), []);
  assert.equal(existsSync(r.tree), false);
});

test('a sweep asked for while a start is placed waits, and sees it in use', async () => {
  const r = rig();
  const trees = new TaskTrees({ cwds: nobody });
  await trees.place(r.main, TASK, SID);
  const busy: string[] = [];
  // the worktree is clean and at HEAD: free to go but for the start
  const placing = trees.place(r.main, TASK, SID, p => { busy.push(p.cwd); });
  const swept = trees.sweep(() => busy);
  assert.equal((await placing).cwd, r.tree);
  assert.deepEqual(await swept, []);
  assert.ok(existsSync(r.tree));
});

test('free up space offers a finished merged task worktree, and never an unmerged one', async () => {
  const r = rig();
  const trees = new TaskTrees({ cwds: nobody });
  await trees.place(r.main, TASK, SID);
  await trees.place(r.main, '0v2u.uuuuu.uuuuu', '~zod/0vb');
  const other = join(r.root, 'proj-task-2uuuuuuu');
  commit(r.tree, 'b', '2\n');
  commit(other, 'c', '3\n');
  git(r.main, 'merge', '-q', '--ff-only', `task/${TAG}`);
  const idle = { cwds: [], files: [] };
  // while the merged one's session lives it is not offered either
  const live = await scanReclaim({ roots: [r.root], tmp: join(r.base, 'none'), procs: () => idle, sessions: () => [{ cwd: r.tree }] });
  assert.deepEqual(live.items, []);
  const scan = await scanReclaim({ roots: [r.root], tmp: join(r.base, 'none'), procs: () => idle });
  assert.deepEqual(scan.items.map(i => i.path), [r.tree]);
  assert.match(scan.kept.find(k => k.path === other)?.why ?? '', /commits not on the main checkout/);
});

// ---- through the harness

function events(ship: FakeShip): any[] {
  return ship.received.filter((m: any) => 'event' in m).map((m: any) => m.event);
}
function claudeLike() {
  const started: { sid: any; cwd: string; opts: any; ev: EventEmitter; killed: boolean }[] = [];
  const d: Driver = {
    type: 'claude-code',
    discover: async () => [{ id: 'claude-code', type: 'claude-code', name: 'Claude', meta: '{}' }],
    start: (s, _a, cwd, opts) => {
      const ev = new EventEmitter();
      const rec = { sid: s, cwd, opts: JSON.parse(opts), ev, killed: false };
      started.push(rec);
      queueMicrotask(() => {
        ev.emit('status', { status: 'running', detail: '' });
        ev.emit('output', { content: JSON.stringify({ claudeSession: rec.opts.resume ?? `cs-${started.length}` }) });
      });
      return { events: ev, send() {}, answerPermission() {},
        kill() { rec.killed = true; ev.emit('status', { status: 'killed', detail: '' }); } };
    },
  };
  return { d, started };
}
// every harness a test brought up goes down, also when the test fails
const rigs: Array<() => Promise<void>> = [];
test.afterEach(async () => { for (const down of rigs.splice(0)) await down(); });
async function up(drivers: Driver[], r: ReturnType<typeof rig>, extra: Record<string, unknown> = {}) {
  const ship = new FakeShip();
  await ship.listen();
  const stateFile = join(r.base, 'sessions.json');
  const harness = new Harness(ship.sockPath, drivers, { reconnectMs: 50, stateFile,
    taskTrees: { file: r.file, cwds: nobody }, ...extra } as any);
  await harness.start();
  await sleep(150);
  let isDown = false;
  const down = async () => { if (!isDown) { isDown = true; await harness.stop(); await ship.close(); } };
  rigs.push(down);
  return { ship, harness, stateFile, down };
}
const sid = { controller: '~zod', key: '0va' };
const until = async (ok: () => boolean, ms = 5000) => { for (let i = 0; i < ms / 20 && !ok(); i++) await sleep(20); assert.ok(ok(), 'timed out'); };
const notes = (ship: FakeShip) => events(ship).filter(e => e.type === 'output').map(e => { try { return JSON.parse(e.content).note; } catch { return undefined; } }).filter(Boolean);

test('a task session starts in its worktree, is told so, and is kept and resumed there', async () => {
  const r = rig();
  const { d, started } = claudeLike();
  let h = await up([d], r);
  h.ship.sendReq('r1', { action: 'start', sid, agentId: 'claude-code', cwd: r.main, opts: JSON.stringify({ model: 'm', task: TASK }) });
  await until(() => started.length === 1);
  assert.equal(started[0].cwd, r.tree);
  assert.match(started[0].opts.preamble, new RegExp(`git worktree made for this task: ${r.tree}, on branch task/${TAG}`));
  assert.equal(started[0].opts.task, TASK);
  await until(() => notes(h.ship).length === 1);
  assert.match(notes(h.ship)[0], new RegExp(`^working in ${r.tree} on branch task/${TAG}`));
  // the kept record names the worktree, and its git snapshot is of it
  await until(() => !!JSON.parse(readFileSync(h.stateFile, 'utf8')).sessions[0]?.gitStart);
  const kept = JSON.parse(readFileSync(h.stateFile, 'utf8')).sessions[0];
  assert.equal(kept.cwd, r.tree);
  assert.equal(kept.opts.preamble, undefined);
  assert.equal(kept.gitStart, git(r.main, 'rev-parse', 'HEAD'));
  // a commit in the worktree is the session's; the turn's git report is of it
  commit(r.tree, 'b', '2\n');
  started[0].ev.emit('status', { status: 'running', detail: 'turn done' });
  await until(() => events(h.ship).some(e => e.type === 'status' && e.git));
  const gs = events(h.ship).find(e => e.type === 'status' && e.git).git;
  assert.equal(gs.branch, `task/${TAG}`);
  assert.equal(gs.commits, 1);
  // a restart resumes it there, saying nothing of the worktree again
  await h.down();
  h = await up([d], r);
  await until(() => started.length === 2);
  assert.equal(started[1].cwd, r.tree);
  assert.equal(started[1].opts.resume, 'cs-1');
  assert.equal(started[1].opts.preamble, undefined);
  assert.ok(existsSync(r.tree));   // the start-up sweep left it: in use, and unmerged
  await h.down();
});

test('a start that is no task, or with worktrees off, stays in its cwd', async () => {
  const r = rig();
  const { d, started } = claudeLike();
  const h = await up([d], r);
  h.ship.sendReq('r1', { action: 'start', sid, agentId: 'claude-code', cwd: r.main, opts: JSON.stringify({ model: 'm' }) });
  await until(() => started.length === 1);
  assert.equal(started[0].cwd, r.main);
  assert.equal(started[0].opts.preamble, undefined);
  await h.down();
  const off = await up([d], r, { stateFile: join(r.base, 'off.json'), taskTrees: { file: r.file, create: false, cwds: nobody } });
  off.ship.sendReq('r1', { action: 'start', sid, agentId: 'claude-code', cwd: r.main, opts: JSON.stringify({ model: 'm', task: TASK }) });
  await until(() => started.length === 2);
  assert.equal(started[1].cwd, r.main);
  assert.deepEqual(notes(off.ship), []);
  assert.equal(existsSync(r.tree), false);
  await off.down();
});

test('a task whose worktree fails still starts, in the plain cwd, with a note', async () => {
  const r = rig();
  mkdirSync(r.tree);
  const { d, started } = claudeLike();
  const h = await up([d], r);
  h.ship.sendReq('r1', { action: 'start', sid, agentId: 'claude-code', cwd: r.main, opts: JSON.stringify({ task: TASK }) });
  await until(() => started.length === 1);
  assert.equal(started[0].cwd, r.main);
  assert.equal(started[0].opts.preamble, undefined);
  await until(() => notes(h.ship).length === 1);
  assert.match(notes(h.ship)[0], /no worktree for this task .*in the way/);
  assert.equal(events(h.ship).some(e => e.type === 'status' && e.status === 'failed'), false);
  assert.equal(JSON.parse(readFileSync(h.stateFile, 'utf8')).sessions[0].cwd, r.main);
  await h.down();
});

test('when the task session ends its worktree goes once merged, and stays until then', async () => {
  const r = rig();
  const { d, started } = claudeLike();
  const h = await up([d], r);
  const start = (key: string) => h.ship.sendReq(`s${key}`, { action: 'start', sid: { controller: '~zod', key }, agentId: 'claude-code', cwd: r.main, opts: JSON.stringify({ task: TASK }) });
  start('0va');
  await until(() => started.length === 1);
  commit(r.tree, 'b', '2\n');
  h.ship.sendReq('k1', { action: 'kill', sid });
  await until(() => events(h.ship).some(e => e.type === 'status' && e.status === 'killed'));
  await sleep(300);
  assert.ok(existsSync(r.tree), 'unmerged: kept for the human');
  // prompted again: the same worktree, the commit still there
  start('0vb');
  await until(() => started.length === 2);
  assert.equal(started[1].cwd, r.tree);
  // the note can land after the start: wait for it, not the newest one
  await until(() => notes(h.ship).length === 2);
  assert.match(notes(h.ship).at(-1), /^back in /);
  // the human merges it while the session lives, then the session ends
  git(r.main, 'merge', '-q', '--ff-only', `task/${TAG}`);
  h.ship.sendReq('k2', { action: 'kill', sid: { controller: '~zod', key: '0vb' } });
  await until(() => !existsSync(r.tree));
  await until(() => git(r.main, 'branch', '--list', `task/${TAG}`) === '');
  assert.ok(existsSync(join(r.main, 'b')));
  await h.down();
});

test('a merge after the session ended frees the worktree at the next report tick or start', async () => {
  const r = rig();
  const { d, started } = claudeLike();
  let h = await up([d], r);
  h.ship.sendReq('r1', { action: 'start', sid, agentId: 'claude-code', cwd: r.main, opts: JSON.stringify({ task: TASK }) });
  await until(() => started.length === 1);
  commit(r.tree, 'b', '2\n');
  h.ship.sendReq('k1', { action: 'kill', sid });
  await until(() => events(h.ship).some(e => e.type === 'status' && e.status === 'killed'));
  await sleep(200);
  assert.ok(existsSync(r.tree));
  git(r.main, 'merge', '-q', '--ff-only', `task/${TAG}`);
  await h.down();
  h = await up([d], r);
  await until(() => !existsSync(r.tree));
  await h.down();
});

test('a look at a task session\'s changes goes to its worktree, live or ended', async () => {
  const r = rig();
  const { d, started } = claudeLike();
  const h = await up([d, new ChangesDriver()], r);
  h.ship.sendReq('r1', { action: 'start', sid, agentId: 'claude-code', cwd: r.main, opts: JSON.stringify({ task: TASK }) });
  await until(() => started.length === 1);
  writeFileSync(join(r.tree, 'wip'), 'x\n');
  const look = async (key: string) => {
    const of = { controller: '~zod', key };
    h.ship.sendReq(`c${key}`, { action: 'start', sid: of, agentId: 'changes', cwd: r.main, opts: JSON.stringify({ action: 'list', of: sid }) });
    await until(() => events(h.ship).some(e => e.type === 'output' && e.sid.key === key));
    return JSON.parse(events(h.ship).find(e => e.type === 'output' && e.sid.key === key).content).changes;
  };
  assert.deepEqual((await look('0vc1')).dirty, ['?? wip']);
  h.ship.sendReq('k1', { action: 'kill', sid });
  await until(() => events(h.ship).some(e => e.type === 'status' && e.status === 'killed'));
  assert.deepEqual((await look('0vc2')).dirty, ['?? wip']);
  await h.down();
});

test('a rollover of a task session carries its summary into the same worktree', async () => {
  const r = rig();
  const started: any[] = [];
  const d: Driver = {
    type: 'claude-code', reportsTurns: true,
    discover: async () => [{ id: 'claude-code', type: 'claude-code', name: 'Claude', meta: '{}' }],
    start: (s: any, _a: any, cwd: string, opts: string) => {
      const ev = new EventEmitter();
      const rec: any = { sid: s, cwd, opts: JSON.parse(opts), events: ev, answerPermission() {},
        send() {
          queueMicrotask(() => {
            ev.emit('turn', { working: true });
            ev.emit('output', { content: JSON.stringify({ text: '<handoff>THE SUMMARY</handoff>' }) });
            ev.emit('turn', { working: false });
          });
        },
        kill() { ev.emit('status', { status: 'killed', detail: '' }); } };
      started.push(rec);
      queueMicrotask(() => {
        ev.emit('status', { status: 'running', detail: '' });
        ev.emit('output', { content: JSON.stringify({ claudeSession: `cs-${started.length}` }) });
      });
      return rec;
    },
  } as any;
  const h = await up([d], r);
  h.ship.sendReq('r1', { action: 'start', sid, agentId: 'claude-code', cwd: r.main, opts: JSON.stringify({ task: TASK }) });
  await until(() => started.length === 1);
  writeFileSync(join(r.tree, 'wip'), 'x\n');
  h.ship.sendReq('r2', { action: 'start', sid: { controller: '~zod', key: '0vb' }, agentId: 'claude-code', cwd: r.main,
    opts: JSON.stringify({ task: TASK, rolloverFrom: '~zod/0va' }) });
  await until(() => started.length === 2);
  assert.equal(started[1].cwd, r.tree);
  assert.match(started[1].opts.preamble, /git worktree made for this task[\s\S]*<handoff>\nTHE SUMMARY\n<\/handoff>$/);
  assert.equal(started[1].opts.rolloverFrom, undefined);
  await until(() => notes(h.ship).some(n => /^back in /.test(n)));
  assert.ok(existsSync(join(r.tree, 'wip')));
  await h.down();
});

test('a restart of a task session by its conversation alone resumes in the worktree', async () => {
  const r = rig();
  const { d, started } = claudeLike();
  const h = await up([d], r);
  h.ship.sendReq('r1', { action: 'start', sid, agentId: 'claude-code', cwd: r.main, opts: JSON.stringify({ task: TASK }) });
  await until(() => started.length === 1);
  commit(r.tree, 'b', '2\n');
  h.ship.sendReq('k1', { action: 'kill', sid });
  await until(() => events(h.ship).some(e => e.type === 'status' && e.status === 'killed'));
  // as the app restarts one: the ship's cwd, the conversation's id, no task
  const again = { controller: '~zod', key: '0vb' };
  h.ship.sendReq('r2', { action: 'start', sid: again, agentId: 'claude-code', cwd: r.main, opts: JSON.stringify({ model: 'm', resume: 'cs-1' }) });
  await until(() => started.length === 2);
  assert.equal(started[1].cwd, r.tree);
  assert.equal(started[1].opts.resume, 'cs-1');
  assert.equal(started[1].opts.preamble, undefined);
  await until(() => notes(h.ship).some(n => /^back in .* the worktree this session's task was given/.test(n)));
  assert.equal(JSON.parse(readFileSync(h.stateFile, 'utf8')).sessions[0].cwd, r.tree);
  // another conversation's resume stays where it was asked to start
  h.ship.sendReq('r3', { action: 'start', sid: { controller: '~zod', key: '0vc' }, agentId: 'claude-code', cwd: r.main, opts: JSON.stringify({ resume: 'cs-other' }) });
  await until(() => started.length === 3);
  assert.equal(started[2].cwd, r.main);
  await h.down();
});

test('a worktree being handed to a start counts as in hand until the start is placed', async () => {
  const { TaskTrees } = await import('../src/task-worktrees.js');
  const { mkdtempSync } = await import('node:fs');
  const { tmpdir } = await import('node:os');
  const { join } = await import('node:path');
  const dir = mkdtempSync(join(tmpdir(), 'reins-hand-'));
  let release: () => void = () => {};
  const gate = new Promise<void>(r => { release = r; });
  // git answers only when let go, so the placement stays in flight
  const run = async () => { await gate; throw new Error('not a repo'); };
  const trees = new TaskTrees({ file: join(dir, 't.json'), run } as any);
  const p = trees.place(join(dir, 'repo', 'sub'), '0v1.abcde.fghij', '~zod/0v1');
  const hand = trees.inHand();
  assert.ok(hand.some((h: string) => h === join(dir, 'repo-task-1abcdefg')), JSON.stringify(hand));
  assert.ok(hand.some((h: string) => h === join(dir, 'repo', 'sub-task-1abcdefg')));
  release();
  await p;
  assert.deepEqual(trees.inHand(), []);
});

test('required worktree placement fails closed on every failure mode and clears inHand', async () => {
  const r = rig();
  // path in the way
  mkdirSync(r.tree);
  let placedCalls = 0;
  const trees = new TaskTrees({ file: r.file, cwds: nobody });
  await assert.rejects(
    () => trees.place(r.main, TASK, SID, () => { placedCalls++; }, { required: true }),
    /reins: failed to create isolated worktree for parallel task: .*in the way/,
  );
  assert.equal(placedCalls, 0);
  assert.deepEqual(trees.all(), []);
  assert.deepEqual(trees.inHand(), []);

  // non-git directory
  const plain = mkdtempSync(join(tmpdir(), 'reins-tt-req-plain-'));
  await assert.rejects(
    () => trees.place(plain, TASK, SID, undefined, { required: true }),
    /reins: failed to create isolated worktree for parallel task: .*not a git repository/,
  );

  // already a linked worktree
  const linked = join(r.root, 'linked');
  git(r.main, 'worktree', 'add', '-q', '-b', 'linked', linked);
  await assert.rejects(
    () => trees.place(linked, TASK, SID, undefined, { required: true }),
    /reins: failed to create isolated worktree for parallel task: .*already a linked worktree/,
  );

  // git error / index lock during worktree add
  const r2 = rig();
  const lockErr: Run = (c, a, o) => a.includes('add')
    ? Promise.reject(Object.assign(new Error('lock'), { stderr: "fatal: Unable to create '.git/index.lock': File exists.\n" }))
    : runFile(c, a, o);
  await assert.rejects(
    () => new TaskTrees({ run: lockErr, cwds: nobody }).place(r2.main, TASK, SID, undefined, { required: true }),
    /reins: failed to create isolated worktree for parallel task: .*index\.lock/,
  );

  // remote project host mount
  const host = { root: r2.root, ssh: 'u@h', port: null, remoteRoot: '/r', mounted: false, list: true, guard: [] };
  await assert.rejects(
    () => new TaskTrees({ hosts: [host], cwds: nobody }).place(r2.main, TASK, SID, undefined, { required: true }),
    /reins: failed to create isolated worktree for parallel task: .*remote project host/,
  );

  // taskWorktrees disabled in config
  await assert.rejects(
    () => new TaskTrees({ create: false, cwds: nobody }).place(r2.main, TASK, SID, undefined, { required: true }),
    /reins: failed to create isolated worktree for parallel task: .*disabled/,
  );

  // missing cwd or invalid task id
  await assert.rejects(
    () => new TaskTrees({ cwds: nobody }).place('', TASK, SID, undefined, { required: true }),
    /reins: failed to create isolated worktree for parallel task: .*no working directory/,
  );
  await assert.rejects(
    () => new TaskTrees({ cwds: nobody }).place(r2.main, 'not-a-task', SID, undefined, { required: true }),
    /reins: failed to create isolated worktree for parallel task: .*missing or invalid task id/,
  );
});

test('TaskTrees persists acpSession alongside claude and resumes ACP sessions in their worktree', async () => {
  const r = rig();
  const trees = new TaskTrees({ file: r.file, cwds: nobody });
  const p = await trees.place(r.main, TASK, SID, undefined, { required: true });
  assert.equal(p.cwd, r.tree);
  trees.ran(SID, 'acp-sess-1', 'acp');

  // persisted to disk and reloaded across restarts
  const saved = JSON.parse(readFileSync(r.file, 'utf8')).trees;
  assert.equal(saved.length, 1);
  assert.equal(saved[0].acpSession, 'acp-sess-1');
  assert.equal(saved[0].claude, undefined);

  const reloaded = new TaskTrees({ file: r.file, cwds: nobody });
  // claude lookup does not match an ACP session id
  assert.equal(reloaded.resumed('acp-sess-1', '~zod/0vc', 'claude'), null);
  // ACP lookup finds the worktree and rebinds sid
  const found = reloaded.resumed('acp-sess-1', '~zod/0vb', 'acp');
  assert.equal(found?.path, r.tree);
  assert.equal(found?.cwd, r.tree);
  assert.equal(found?.sid, '~zod/0vb');
  assert.equal(reloaded.forSession('~zod/0vb')?.acpSession, 'acp-sess-1');
  // untyped lookup also finds acpSession
  assert.equal(reloaded.resumed('acp-sess-1', '~zod/0vd')?.path, r.tree);
  assert.equal(reloaded.resumed('acp-missing', '~zod/0ve', 'acp'), null);
});

function acpLike(type: 'antigravity' | 'hermes') {
  const started: { sid: any; cwd: string; opts: any; ev: EventEmitter; killed: boolean }[] = [];
  const d: Driver = {
    type,
    discover: async () => [{ id: type, type, name: type, meta: '{}' }],
    start: (s, _a, cwd, opts) => {
      const ev = new EventEmitter();
      const rec = { sid: s, cwd, opts: JSON.parse(opts), ev, killed: false };
      started.push(rec);
      queueMicrotask(() => {
        ev.emit('status', { status: 'running', detail: '' });
        ev.emit('output', { content: JSON.stringify({ acpSession: rec.opts.resume ?? `as-${started.length}` }) });
      });
      return { events: ev, send() {}, answerPermission() {},
        kill() { rec.killed = true; ev.emit('status', { status: 'killed', detail: '' }); } };
    },
  };
  return { d, started };
}

test('opts.worktree === true activates isolated worktrees for claude-code, antigravity, and hermes', async () => {
  for (const agent of ['claude-code', 'antigravity', 'hermes'] as const) {
    const r = rig();
    const { d, started } = agent === 'claude-code' ? claudeLike() : acpLike(agent);
    const h = await up([d, new ChangesDriver()], r);
    h.ship.sendReq('r1', { action: 'start', sid, agentId: agent, cwd: r.main,
      opts: JSON.stringify({ model: 'm', task: TASK, worktree: true }) });
    await until(() => started.length === 1);
    assert.equal(started[0].cwd, r.tree, `${agent} starts in worktree`);
    assert.match(started[0].opts.preamble, new RegExp(`git worktree made for this task: ${r.tree}, on branch task/${TAG}`));
    await until(() => notes(h.ship).length === 1);
    assert.match(notes(h.ship)[0], new RegExp(`^working in ${r.tree} on branch task/${TAG}`));
    // kept session and task-worktrees.json both track the session and worktree
    await until(() => {
      const saved = JSON.parse(readFileSync(r.file, 'utf8')).trees;
      return saved.length === 1 && (agent === 'claude-code' ? saved[0].claude === 'cs-1' : saved[0].acpSession === 'as-1');
    });
    await until(() => JSON.parse(readFileSync(h.stateFile, 'utf8')).sessions[0]?.cwd === r.tree);
    // changes look follows the worktree for ACP drivers as well as Claude
    writeFileSync(join(r.tree, 'wip'), 'x\n');
    h.ship.sendReq('c1', { action: 'start', sid: { controller: '~zod', key: '0vc1' }, agentId: 'changes', cwd: r.main,
      opts: JSON.stringify({ action: 'list', of: sid }) });
    await until(() => events(h.ship).some(e => e.type === 'output' && e.sid.key === '0vc1'));
    const ch = JSON.parse(events(h.ship).find(e => e.type === 'output' && e.sid.key === '0vc1').content).changes;
    assert.deepEqual(ch.dirty, ['?? wip']);
    await h.down();
  }
});

test('opts.worktree === true fails closed on worktree failure for claude-code and ACP drivers', async () => {
  // 1. Path collision (in the way) for claude-code, antigravity, hermes
  for (const agent of ['claude-code', 'antigravity', 'hermes'] as const) {
    const r = rig();
    mkdirSync(r.tree);
    const { d, started } = agent === 'claude-code' ? claudeLike() : acpLike(agent);
    const h = await up([d], r);
    h.ship.sendReq('r1', { action: 'start', sid, agentId: agent, cwd: r.main,
      opts: JSON.stringify({ task: TASK, worktree: true }) });
    await until(() => events(h.ship).some(e => e.type === 'status' && e.status === 'failed'));
    const fail = events(h.ship).find(e => e.type === 'status' && e.status === 'failed');
    assert.match(fail.detail, /reins: failed to create isolated worktree for parallel task: .*in the way/);
    assert.equal(started.length, 0, `${agent} must never start in shared checkout on failure`);
    assert.equal(existsSync(h.stateFile), false, `${agent} must not persist a kept session when placement fails`);
    await h.down();
  }

  // 2. Non-git directory fails closed
  {
    const r = rig();
    const plain = mkdtempSync(join(tmpdir(), 'reins-tt-nongit-'));
    const { d, started } = acpLike('antigravity');
    const h = await up([d], r);
    h.ship.sendReq('r1', { action: 'start', sid, agentId: 'antigravity', cwd: plain,
      opts: JSON.stringify({ task: TASK, worktree: true }) });
    await until(() => events(h.ship).some(e => e.type === 'status' && e.status === 'failed'));
    const fail = events(h.ship).find(e => e.type === 'status' && e.status === 'failed');
    assert.match(fail.detail, /reins: failed to create isolated worktree for parallel task: .*not a git repository/);
    assert.equal(started.length, 0);
    await h.down();
  }

  // 3. Git lock / worktree add error fails closed
  {
    const r = rig();
    const lockRun: Run = (c, a, o) => a.includes('add')
      ? Promise.reject(Object.assign(new Error('lock'), { stderr: "fatal: Unable to create '.git/index.lock': File exists.\n" }))
      : runFile(c, a, o);
    const { d, started } = acpLike('hermes');
    const h = await up([d], r, { taskTrees: { file: r.file, cwds: nobody, run: lockRun } });
    h.ship.sendReq('r1', { action: 'start', sid, agentId: 'hermes', cwd: r.main,
      opts: JSON.stringify({ task: TASK, worktree: true }) });
    await until(() => events(h.ship).some(e => e.type === 'status' && e.status === 'failed'));
    const fail = events(h.ship).find(e => e.type === 'status' && e.status === 'failed');
    assert.match(fail.detail, /reins: failed to create isolated worktree for parallel task: .*index\.lock/);
    assert.equal(started.length, 0);
    await h.down();
  }

  // 4. taskWorktrees disabled (create: false) or unconfigured (taskTrees: null) fails closed
  for (const extra of [{ taskTrees: { file: rig().file, create: false, cwds: nobody } }, { taskTrees: null }]) {
    const r = rig();
    const { d, started } = claudeLike();
    const h = await up([d], r, extra);
    h.ship.sendReq('r1', { action: 'start', sid, agentId: 'claude-code', cwd: r.main,
      opts: JSON.stringify({ task: TASK, worktree: true }) });
    await until(() => events(h.ship).some(e => e.type === 'status' && e.status === 'failed'));
    const fail = events(h.ship).find(e => e.type === 'status' && e.status === 'failed');
    assert.match(fail.detail, /reins: failed to create isolated worktree for parallel task:/);
    assert.equal(started.length, 0);
    await h.down();
  }
});

test('opts.worktree omitted or false preserves soft-fallback for claude-code and no worktree for ACP drivers', async () => {
  // claude-code with worktree: false falls back softly when worktree fails
  const r1 = rig();
  mkdirSync(r1.tree);
  const c = claudeLike();
  const h1 = await up([c.d], r1);
  h1.ship.sendReq('r1', { action: 'start', sid, agentId: 'claude-code', cwd: r1.main,
    opts: JSON.stringify({ task: TASK, worktree: false }) });
  await until(() => c.started.length === 1);
  assert.equal(c.started[0].cwd, r1.main);
  await until(() => notes(h1.ship).length === 1);
  assert.match(notes(h1.ship)[0], /no worktree for this task .*in the way/);
  assert.equal(events(h1.ship).some(e => e.type === 'status' && e.status === 'failed'), false);
  await h1.down();

  // antigravity and hermes without worktree: true stay in the main checkout
  for (const agent of ['antigravity', 'hermes'] as const) {
    const r = rig();
    const a = acpLike(agent);
    const h = await up([a.d], r);
    h.ship.sendReq('r1', { action: 'start', sid, agentId: agent, cwd: r.main,
      opts: JSON.stringify({ task: TASK }) });
    h.ship.sendReq('r2', { action: 'start', sid: { controller: '~zod', key: '0vb' }, agentId: agent, cwd: r.main,
      opts: JSON.stringify({ task: TASK, worktree: false }) });
    await until(() => a.started.length === 2);
    assert.deepEqual(a.started.map(s => s.cwd), [r.main, r.main]);
    assert.equal(existsSync(r.tree), false);
    await h.down();
  }
});

test('opts.worktree === true fails closed when opts.task is missing or invalid', async () => {
  for (const agent of ['claude-code', 'antigravity', 'hermes'] as const) {
    for (const badTask of [undefined, '', 'not-a-task', '../escape']) {
      const r = rig();
      const { d, started } = agent === 'claude-code' ? claudeLike() : acpLike(agent);
      const h = await up([d], r);
      const opts = badTask === undefined ? { worktree: true } : { task: badTask, worktree: true };
      h.ship.sendReq('r1', { action: 'start', sid, agentId: agent, cwd: r.main, opts: JSON.stringify(opts) });
      await until(() => events(h.ship).some(e => e.type === 'status' && e.status === 'failed'));
      const fail = events(h.ship).find(e => e.type === 'status' && e.status === 'failed');
      assert.match(fail.detail, /reins: failed to create isolated worktree for parallel task: invalid or missing task id/);
      assert.equal(started.length, 0, `${agent} (${String(badTask)}) must not start in main checkout`);
      assert.equal(existsSync(h.stateFile), false, 'no kept session written before placement');
      await h.down();
    }
  }
});

test('kept session does not record main-checkout cwd while async worktree placement is pending', async () => {
  const r = rig();
  let release: () => void = () => {};
  const gate = new Promise<void>(res => { release = res; });
  let blocked = false;
  const gatedRun: Run = async (c, a, o) => {
    if (!blocked && a.includes('rev-parse')) {
      blocked = true;
      await gate;
    }
    return runFile(c, a, o);
  };
  const { d, started } = claudeLike();
  const h = await up([d], r, { taskTrees: { file: r.file, cwds: nobody, run: gatedRun } });
  h.ship.sendReq('r1', { action: 'start', sid, agentId: 'claude-code', cwd: r.main,
    opts: JSON.stringify({ task: TASK, worktree: true, resume: 'cs-prev' }) });
  await until(() => blocked);
  // While placement is still in flight, main checkout must not be recorded in kept sessions
  assert.equal(existsSync(h.stateFile), false);
  release();
  await until(() => started.length === 1);
  assert.equal(started[0].cwd, r.tree);
  await until(() => existsSync(h.stateFile) && JSON.parse(readFileSync(h.stateFile, 'utf8')).sessions[0]?.cwd === r.tree);
  const kept = JSON.parse(readFileSync(h.stateFile, 'utf8')).sessions[0];
  assert.equal(kept.cwd, r.tree);
  assert.equal(kept.claudeSession, 'cs-prev');
  await h.down();
});

test('resumed ACP sessions return to their task worktree across restart and conversation resume', async () => {
  for (const agent of ['antigravity', 'hermes'] as const) {
    const r = rig();
    const { d, started } = acpLike(agent);
    let h = await up([d], r);
    h.ship.sendReq('r1', { action: 'start', sid, agentId: agent, cwd: r.main,
      opts: JSON.stringify({ model: 'm', task: TASK, worktree: true }) });
    await until(() => started.length === 1);
    assert.equal(started[0].cwd, r.tree);
    await until(() => JSON.parse(readFileSync(r.file, 'utf8')).trees[0]?.acpSession === 'as-1');
    commit(r.tree, 'b', '2\n');

    // 1. Harness restart resumes the kept ACP session in its worktree
    await h.down();
    h = await up([d], r);
    await until(() => started.length === 2);
    assert.equal(started[1].cwd, r.tree);
    assert.equal(started[1].opts.resume, 'as-1');
    assert.equal(started[1].opts.preamble, undefined);

    // 2. Kill session, then app restarts it by acpSession id alone (no task opt)
    h.ship.sendReq('k1', { action: 'kill', sid });
    await until(() => events(h.ship).some(e => e.type === 'status' && e.status === 'killed'));
    const again = { controller: '~zod', key: '0vb' };
    h.ship.sendReq('r2', { action: 'start', sid: again, agentId: agent, cwd: r.main,
      opts: JSON.stringify({ model: 'm', resume: 'as-1' }) });
    await until(() => started.length === 3);
    assert.equal(started[2].cwd, r.tree);
    assert.equal(started[2].opts.resume, 'as-1');
    assert.equal(started[2].opts.preamble, undefined);
    await until(() => notes(h.ship).some(n => /^back in .* the worktree this session's task was given/.test(n)));
    await until(() => JSON.parse(readFileSync(h.stateFile, 'utf8')).sessions[0]?.cwd === r.tree);

    // Unknown ACP resume id stays in the asked cwd
    h.ship.sendReq('r3', { action: 'start', sid: { controller: '~zod', key: '0vc' }, agentId: agent, cwd: r.main,
      opts: JSON.stringify({ resume: 'as-unknown' }) });
    await until(() => started.length === 4);
    assert.equal(started[3].cwd, r.main);
    await h.down();
  }
});
