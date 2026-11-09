import test from 'node:test';
import assert from 'node:assert/strict';
import { existsSync, mkdtempSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { execFileSync } from 'node:child_process';
import { listWorktrees, reapWorktrees } from '../src/worktrees.js';

const env = { ...process.env, GIT_AUTHOR_NAME: 't', GIT_AUTHOR_EMAIL: 't@t', GIT_COMMITTER_NAME: 't', GIT_COMMITTER_EMAIL: 't@t' };
const git = (dir: string, ...args: string[]) => execFileSync('git', ['-C', dir, ...args], { env, encoding: 'utf8' }).trim();
function commit(dir: string, file: string, text: string) {
  writeFileSync(join(dir, file), text);
  git(dir, 'add', '.');
  git(dir, 'commit', '-q', '-m', file);
}

// a repo with one commit, and the worktree paths it has now
async function repo() {
  const base = mkdtempSync(join(tmpdir(), 'reins-wt-'));
  const main = join(base, 'main');
  execFileSync('git', ['init', '-q', '-b', 'master', main]);
  commit(main, 'a', '1\n');
  const before = new Set((await listWorktrees(main)).map(w => w.path));
  const add = (name: string) => { const p = join(base, name); git(main, 'worktree', 'add', '-q', '-b', name, p); return p; };
  return { base, main, before, add };
}
const nobody = () => [] as string[];

test('lists the main worktree first, then the others with their branches', async () => {
  const r = await repo();
  const p = r.add('one');
  const ws = await listWorktrees(r.main);
  assert.equal(ws.length, 2);
  assert.equal(ws[1].path, p);
  assert.equal(ws[1].branch, 'one');
  assert.deepEqual(await listWorktrees(mkdtempSync(join(tmpdir(), 'reins-wt-'))), []);
});

test('a merged clean worktree made during the session goes, with its branch', async () => {
  const r = await repo();
  const p = r.add('done');
  commit(p, 'b', '2\n');
  git(r.main, 'merge', '-q', '--ff-only', 'done');
  const gone = await reapWorktrees(r.main, r.before, { cwds: nobody });
  assert.deepEqual(gone, [p]);
  assert.equal(existsSync(p), false);
  assert.equal(git(r.main, 'branch', '--list', 'done'), '');
});

test('a cherry-picked worktree goes; its branch stays for git -d to refuse', async () => {
  const r = await repo();
  const p = r.add('picked');
  commit(p, 'b', '2\n');
  commit(r.main, 'c', '3\n');   // master moved on, so the pick is a new commit
  git(r.main, 'cherry-pick', git(p, 'rev-parse', 'HEAD'));
  assert.deepEqual(await reapWorktrees(r.main, r.before, { cwds: nobody }), [p]);
  assert.notEqual(git(r.main, 'branch', '--list', 'picked'), '');
});

test('anything that would lose work, or is in use, or was there before, stays', async () => {
  const r = await repo();
  const ahead = r.add('ahead'); commit(ahead, 'b', '2\n');                      // commits not on master
  const dirty = r.add('dirty'); writeFileSync(join(dirty, 'a'), 'changed\n');   // uncommitted
  const loose = r.add('loose'); writeFileSync(join(loose, 'new'), 'x\n');       // untracked
  const used = r.add('used');                                                   // a process works there
  const other = r.add('other');                                                 // another session's cwd
  const old = r.add('old');
  const before = new Set([...r.before, old]);
  const lines: string[] = [];
  const gone = await reapWorktrees(r.main, before, { cwds: () => [join(used, 'sub')], busy: [other], say: l => lines.push(l) });
  assert.deepEqual(gone, []);
  for (const p of [ahead, dirty, loose, used, other, old]) assert.ok(existsSync(p), p);
  assert.ok(lines.some(l => l.includes(ahead) && /not on the main/.test(l)));
  assert.ok(lines.some(l => l.includes(dirty) && /uncommitted/.test(l)));
  assert.ok(lines.some(l => l.includes(used) && /process/.test(l)));
  assert.ok(lines.some(l => l.includes(other) && /session/.test(l)));
});

test('a worktree another live session of the repo may have made stays', async () => {
  const r = await repo();
  const early = r.add('early');                       // before the other session began
  const late = r.add('late');                         // after: maybe the other's
  const peer = { cwd: r.main, before: new Set([...r.before, early]) };
  const lines: string[] = [];
  const gone = await reapWorktrees(r.main, r.before, { cwds: nobody, others: [peer], say: l => lines.push(l) });
  assert.deepEqual(gone, [early]);
  assert.ok(existsSync(late));
  assert.ok(lines.some(l => l.includes(late) && /another session/.test(l)));
  // a session elsewhere, or of another repo, takes nothing
  const elsewhere = { cwd: mkdtempSync(join(tmpdir(), 'reins-wt-')), before: new Set<string>() };
  assert.deepEqual(await reapWorktrees(r.main, r.before, { cwds: nobody, others: [elsewhere] }), [late]);
  // one of this repo whose start is not known yet keeps them all
  const fresh = r.add('fresh');
  assert.deepEqual(await reapWorktrees(r.main, r.before, { cwds: nobody, others: [{ cwd: r.main }] }), []);
  assert.ok(existsSync(fresh));
});

test('the session\'s own worktree stays, and with no process list nothing goes', async () => {
  const r = await repo();
  const own = r.add('own');
  assert.deepEqual(await reapWorktrees(own, r.before, { cwds: nobody }), []);
  assert.ok(existsSync(own));
  const p = r.add('fine');
  assert.deepEqual(await reapWorktrees(r.main, r.before, { cwds: () => null }), []);
  assert.ok(existsSync(p));
});

test('a worktree a live session can rewind files in stays, and one holding an account\'s files', async () => {
  const r = await repo();
  const edited = r.add('edited'), holds = r.add('holds'), plain = r.add('plain');
  // another session, working elsewhere, changed a file inside one: its
  // checkpoints restore into that directory
  const peer = { cwd: mkdtempSync(join(tmpdir(), 'reins-wt-')), before: new Set<string>(), edited: [join(edited, 'src')] };
  const lines: string[] = [];
  const gone = await reapWorktrees(r.main, r.before, { cwds: nobody, others: [peer], protect: [join(holds, '.claude')], say: l => lines.push(l) });
  assert.deepEqual(gone, [plain]);
  assert.ok(existsSync(edited) && existsSync(holds));
  assert.ok(lines.some(l => l.includes(edited) && /can rewind files in it/.test(l)));
  assert.ok(lines.some(l => l.includes(holds) && /Claude account/.test(l)));
  // that session over, its checkpoints are history: the worktree goes
  assert.deepEqual(await reapWorktrees(r.main, r.before, { cwds: nobody, others: [], protect: [join(holds, '.claude')] }), [edited]);
});
