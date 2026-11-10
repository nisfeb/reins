import test from 'node:test';
import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { chmodSync, existsSync, lstatSync, mkdirSync, mkdtempSync, readFileSync, readdirSync, readlinkSync, realpathSync, rmSync, statSync, symlinkSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { execFileSync } from 'node:child_process';
import {
  MoveRefused, branchOk, carry, checkWork, dropTemp, moveBranch, parseRemote, prepare, publicUrl, relRefusal, remoteRefusal, repoKey, rootOk, stateTree, workState,
  type PrepareDeps, type Work,
} from '../src/move-work.js';
import { loadConfig } from '../src/config.js';
import { runFile, type Run } from '../src/reports.js';
import { KEY, TAG, TEMP, carried, dirty, git, rig } from './move-rig.js';

// all a move must leave alone on the source
function untouched(src: string) {
  return {
    status: git(src, 'status', '--porcelain=v1', '--untracked-files=all'),
    head: git(src, 'rev-parse', 'HEAD'), branch: git(src, 'symbolic-ref', 'HEAD'),
    refs: git(src, 'for-each-ref'), stash: git(src, 'stash', 'list'),
    index: createHash('sha256').update(readFileSync(join(src, '.git', 'index'))).digest('hex'),
    staged: git(src, 'diff', '--cached', '--name-status'),
    files: ['a.txt', 'staged.txt', 'new file.txt', 'ignored.log'].map(f => readFileSync(join(src, f), 'utf8')),
  };
}

const refused = (reason: string) => (e: any) => e instanceof MoveRefused && e.reason === reason;

test('a remote is a local path, ssh or https, and nothing that runs a program', () => {
  assert.deepEqual(parseRemote('/srv/git/p.git'), { kind: 'local', host: '', path: '/srv/git/p.git' });
  assert.equal(parseRemote('file:///srv/p.git')?.kind, 'local');
  assert.deepEqual(parseRemote('git@github.com:me/p.git'), { kind: 'ssh', host: 'github.com', path: 'me/p.git' });
  assert.deepEqual(parseRemote('ssh://git@Host.example:2222/me/p.git'), { kind: 'ssh', host: 'host.example', path: '/me/p.git' });
  assert.deepEqual(parseRemote('https://user:tok@github.com/me/p.git'), { kind: 'net', host: 'github.com', path: '/me/p.git' });
  for (const bad of ['ext::sh -c id', '-oProxyCommand=id:x', 'ssh://-oProxyCommand=id/x', 'fd::7', 'x\ny:z', '']) assert.equal(parseRemote(bad), null, bad);
  assert.equal(publicUrl('https://user:tok@github.com/me/p.git'), 'https://github.com/me/p.git');
  assert.equal(repoKey('git@github.com:me/p.git'), repoKey('https://github.com/me/p'));
  assert.notEqual(repoKey('git@github.com:me/p.git'), repoKey('git@github.com:me/q.git'));
});

test('a remote host is refused unless listed, or by default an ssh host already a remote here', () => {
  const own = ['git@github.com:me/reins.git', '/srv/x.git'];
  assert.equal(remoteRefusal('/srv/git/p.git', null, []), null);
  assert.equal(remoteRefusal('git@github.com:me/p.git', null, own), null);
  assert.match(remoteRefusal('git@evil.example:me/p.git', null, own)!, /evil\.example is no remote of this project/);
  assert.match(remoteRefusal('https://github.com/me/p.git', null, own)!, /not an ssh one.*moveRemotes/);
  assert.match(remoteRefusal('https://u:secret@github.com/me/p.git', null, own)!, /^(?!.*secret)/);
  assert.equal(remoteRefusal('https://github.com/me/p.git', ['github.com'], []), null);
  assert.match(remoteRefusal('git@github.com:me/p.git', ['gitlab.com'], own)!, /github\.com is not in "moveRemotes"/);
  assert.match(remoteRefusal('git@github.com:me/p.git', [], own)!, /not in "moveRemotes"/);
  assert.match(remoteRefusal('ext::sh -c id', ['x'], own)!, /not a local path/);
});

test('moveRemotes loads as a list of host names, and a bad one allows nothing', () => {
  const load = (v: unknown, warn: (m: string) => void = () => {}) => {
    const f = join(mkdtempSync(join(tmpdir(), 'reins-cfg-')), 'h.json');
    writeFileSync(f, JSON.stringify(v === undefined ? {} : { moveRemotes: v }));
    return loadConfig(f, warn).moveRemotes;
  };
  assert.equal(load(undefined), null);
  assert.deepEqual(load(['github.com', 'git.example.org']), ['github.com', 'git.example.org']);
  const warned: string[] = [];
  assert.deepEqual(load('github.com', (m: string) => { warned.push(m); }), []);
  assert.deepEqual(load(['ok.example', '-bad', 7], (m: string) => { warned.push(m); }), ['ok.example']);
  assert.equal(warned.length, 2);
});

test('the temporary branch is named from the session key, cleaned', () => {
  assert.equal(moveBranch(KEY), TEMP);
  assert.equal(moveBranch('0v1/../..//x y;rm'), 'reins/move/0v1xyrm');
  assert.throws(() => moveBranch('../..'), /no branch name/);
  assert.throws(() => moveBranch('-x-'), /no branch name/);
  for (const b of ['master', 'feat/x-1', 'task/1abcdefg', 'v1.2']) assert.ok(branchOk(b), b);
  for (const b of ['-x', 'a..b', 'a b', 'x.lock', 'a//b', 'x/', 'a@{1}', '', 'a:b']) assert.ok(!branchOk(b), b);
});

test('carrying the work leaves the branch, HEAD, index, stash and working tree exactly as they were', async () => {
  const r = rig();
  dirty(r.src);
  const before = untouched(r.src);
  const st = await workState(r.d, r.src, r.d);
  assert.deepEqual([st.branch, st.remote, st.url, st.dirty, st.push, st.prefix], ['master', 'origin', r.remote, true, false, '']);
  // the untracked files that will leave the machine, not the ignored ones
  // (a new file already staged is the user's own add, and is carried as well)
  assert.equal(st.untracked.count, 3);
  assert.deepEqual([...st.untracked.first].sort(), ['link', 'new file.txt', 'sub/deep/u.txt']);
  assert.deepEqual(untouched(r.src), before);   // looking changed nothing either
  const c = await carry(r.d, st, KEY);
  assert.deepEqual(untouched(r.src), before);
  assert.equal(c.temp?.branch, TEMP);
  assert.equal(c.pushed, false);
  // on the remote: the temporary branch, one commit on HEAD, holding the working tree
  assert.equal(git(r.remote, 'rev-parse', `refs/heads/${TEMP}`), c.temp!.commit);
  assert.equal(git(r.remote, 'rev-parse', `${c.temp!.commit}^`), before.head);
  assert.equal(git(r.remote, 'rev-parse', 'refs/heads/master'), before.head);
  const names = git(r.remote, 'ls-tree', '-r', '--name-only', c.temp!.commit).split('\n');
  for (const f of ['a.txt', 'staged.txt', 'new file.txt', 'sub/deep/u.txt', 'link', 'with space.txt']) assert.ok(names.includes(f), f);
  for (const f of ['gone.txt', 'ignored.log', 'build/out']) assert.ok(!names.includes(f), f);
  assert.match(git(r.remote, 'ls-tree', c.temp!.commit, 'run.sh'), /^100755 /);
  // the same work again is the same commit: a second try finds its branch as it left it
  assert.equal((await carry(r.d, await workState(r.d, r.src, r.d), KEY)).temp!.commit, c.temp!.commit);
});

test('untracked files are counted in full and listed up to twenty', async () => {
  const r = rig();
  for (let i = 0; i < 25; i++) writeFileSync(join(r.src, `u${String(i).padStart(2, '0')}.txt`), 'u\n');
  const st = await workState(r.d, r.src, r.d);
  assert.equal(st.untracked.count, 25);
  assert.equal(st.untracked.first.length, 20);
});

test('a clean tree with nothing to push carries nothing and makes no temporary branch', async () => {
  const r = rig();
  const st = await workState(r.d, r.src, r.d);
  assert.deepEqual([st.dirty, st.push], [false, false]);
  const c = await carry(r.d, st, KEY);
  assert.equal(c.temp, undefined);
  assert.equal(git(r.remote, 'for-each-ref', '--format=%(refname)'), 'refs/heads/master');
});

test('commits the remote lacks are pushed plainly, on a new branch too', async () => {
  const r = rig();
  git(r.src, 'checkout', '-q', '-b', 'feat/x');
  writeFileSync(join(r.src, 'b.txt'), 'b\n'); git(r.src, 'add', '.'); git(r.src, 'commit', '-q', '-m', 'b');
  const st = await workState(r.d, r.src, r.d);
  assert.deepEqual([st.branch, st.push, st.dirty], ['feat/x', true, false]);
  const c = await carry(r.d, st, KEY);
  assert.equal(c.pushed, true);
  assert.equal(git(r.remote, 'rev-parse', 'refs/heads/feat/x'), git(r.src, 'rev-parse', 'HEAD'));
  assert.equal(c.temp, undefined);
});

test('a branch behind its remote needs no push', async () => {
  const r = rig();
  const other = join(r.base, 'other');
  execFileSync('git', ['clone', '-q', r.remote, other], { stdio: 'ignore' });
  writeFileSync(join(other, 'c.txt'), 'c\n'); git(other, 'add', '.'); git(other, 'commit', '-q', '-m', 'c'); git(other, 'push', '-q');
  git(r.src, 'fetch', '-q');
  const st = await workState(r.d, r.src, r.d);
  assert.equal(st.push, false);
});

test('a push the remote rejects stops the move, with nothing else pushed and nothing forced', async () => {
  const r = rig();
  // the remote went on, and so did the session: not a fast-forward
  const other = join(r.base, 'other');
  execFileSync('git', ['clone', '-q', r.remote, other], { stdio: 'ignore' });
  writeFileSync(join(other, 'c.txt'), 'c\n'); git(other, 'add', '.'); git(other, 'commit', '-q', '-m', 'theirs'); git(other, 'push', '-q');
  const theirs = git(r.remote, 'rev-parse', 'refs/heads/master');
  writeFileSync(join(r.src, 'b.txt'), 'b\n'); git(r.src, 'add', '.'); git(r.src, 'commit', '-q', '-m', 'ours');
  dirty(r.src);
  const before = untouched(r.src);
  const calls: string[][] = [];
  const run: Run = (cmd, args, o) => { calls.push(args); return runFile(cmd, args, o); };
  const st = await workState({ ...r.d, run }, r.src, r.d);
  assert.equal(st.push, true);
  await assert.rejects(carry({ ...r.d, run }, st, KEY), (e: any) => refused('push-rejected')(e) && /rejected/.test(e.message) && /nothing else was pushed/.test(e.message));
  assert.equal(git(r.remote, 'rev-parse', 'refs/heads/master'), theirs);
  assert.equal(git(r.remote, 'for-each-ref', '--format=%(refname)'), 'refs/heads/master');   // no temporary branch
  assert.deepEqual(untouched(r.src), before);
  // one push was tried, and no git was ever told to force
  const pushes = calls.filter(a => a.includes('push'));
  assert.equal(pushes.length, 1);
  assert.ok(!calls.some(a => a.some(x => /^(-f|--force.*|\+.*)$/.test(x) && a.includes('push'))));
});

test('no remote, a detached HEAD and a directory outside git are refused with their reason', async () => {
  const r = rig();
  git(r.src, 'remote', 'remove', 'origin');
  await assert.rejects(workState(r.d, r.src, r.d), refused('no-remote'));
  const bare = mkdtempSync(join(tmpdir(), 'reins-nogit-'));
  await assert.rejects(workState(r.d, bare, r.d), refused('no-repo'));
  const r2 = rig();
  git(r2.src, 'checkout', '-q', '--detach');
  await assert.rejects(workState(r2.d, r2.src, r2.d), refused('detached'));
});

test('a remote that is not allowed is refused before it is asked anything', async () => {
  const r = rig();
  const calls: string[][] = [];
  const run: Run = (cmd, args, o) => { calls.push(args); return runFile(cmd, args, o); };
  git(r.src, 'remote', 'set-url', 'origin', 'https://git.example.invalid/me/proj.git');
  await assert.rejects(workState({ ...r.d, run }, r.src, r.d), (e: any) => refused('remote-not-allowed')(e) && /not an ssh one/.test(e.message));
  // an ssh host that is nobody's remote but this repo's own passes the default; a list that lacks it does not
  git(r.src, 'remote', 'set-url', 'origin', 'git@git.example.invalid:me/proj.git');
  await assert.rejects(workState({ ...r.d, run }, r.src, { ...r.d, allow: ['github.com'] }), (e: any) => refused('remote-not-allowed')(e) && /not in "moveRemotes"/.test(e.message));
  // a push url elsewhere counts too
  git(r.src, 'remote', 'set-url', 'origin', r.remote);
  git(r.src, 'remote', 'set-url', '--push', 'origin', 'https://git.example.invalid/me/proj.git');
  await assert.rejects(workState({ ...r.d, run }, r.src, r.d), refused('remote-not-allowed'));
  assert.ok(!calls.some(a => a.includes('ls-remote') || a.includes('push') || a.includes('fetch')));
});

test('the target clones a missing project under the root of the same name and restores the work faithfully', async () => {
  const r = rig();
  dirty(r.src);
  const w = await carried(r);
  const p = await prepare(r.pd, w);
  assert.deepEqual([p.how, p.cwd, p.top, p.branch, p.restored], ['clone', r.dst, r.dst, 'master', true]);
  assert.match(p.note, /cloned into .*uncommitted changes are back/);
  assert.ok(!existsSync(join(r.roots[0], 'proj')));
  // the same commit, and the same uncommitted state, uncommitted
  assert.equal(git(r.dst, 'rev-parse', 'HEAD'), w.head);
  assert.equal(git(r.dst, 'symbolic-ref', '--short', 'HEAD'), 'master');
  assert.equal(git(r.dst, 'diff', '--cached', '--name-only'), '');
  assert.equal(await stateTree(r.d, r.dst), w.tree);
  assert.equal(readFileSync(join(r.dst, 'a.txt'), 'utf8'), 'one\ntwo\n');
  assert.equal(readFileSync(join(r.dst, 'new file.txt'), 'utf8'), 'untracked, with a space\n');
  assert.equal(readFileSync(join(r.dst, 'with space.txt'), 'utf8'), 'spaced out\n');
  assert.equal(readFileSync(join(r.dst, 'sub', 'deep', 'u.txt'), 'utf8'), 'deep\n');
  assert.ok(!existsSync(join(r.dst, 'gone.txt')));
  assert.ok(!existsSync(join(r.dst, 'ignored.log')));
  assert.equal(statSync(join(r.dst, 'run.sh')).mode & 0o111, 0o111);
  assert.equal(statSync(join(r.dst, 'a.txt')).mode & 0o111, 0);
  assert.ok(lstatSync(join(r.dst, 'link')).isSymbolicLink());
  assert.equal(readlinkSync(join(r.dst, 'link')), 'a.txt');
  // status reads as on the source, but for what was staged there
  const lines = (dir: string) => git(dir, 'status', '--porcelain=v1', '--untracked-files=all').split('\n').map(l => l.slice(3)).sort();
  assert.deepEqual(lines(r.dst), lines(r.src));
  const status = `\n${execFileSync('git', ['-C', r.dst, 'status', '--porcelain=v1'], { encoding: 'utf8' })}`;
  for (const l of [' M a.txt', ' D gone.txt', ' M run.sh', '?? "new file.txt"', '?? staged.txt']) assert.ok(status.includes(`\n${l}\n`), l);
  // verified, so the temporary branch is gone from the remote, and no ref of it is left here
  assert.equal(git(r.remote, 'for-each-ref', '--format=%(refname)'), 'refs/heads/master');
  assert.ok(!git(r.dst, 'for-each-ref', '--format=%(refname)').includes('reins/move'));
  assert.equal(git(r.dst, 'rev-parse', '--abbrev-ref', 'master@{upstream}'), 'origin/master');
});

test('a session in a subdirectory starts in the same one there, and a clean move just checks out', async () => {
  const r = rig();
  const st = await workState(r.d, join(r.src, 'sub'), r.d);
  assert.equal(st.prefix, 'sub');
  const c = await carry(r.d, st, KEY);
  const p = await prepare(r.pd, { url: st.url, branch: st.branch, head: st.head, tree: c.tree, root: 'nowhere', rel: 'proj', prefix: 'sub', key: KEY });
  // no root of that name: the first one
  assert.deepEqual([p.how, p.cwd, p.restored], ['clone', join(r.roots[0], 'proj', 'sub'), false]);
  // again: fetched, and used as it is
  const again = await prepare(r.pd, { url: st.url, branch: st.branch, head: st.head, tree: c.tree, root: 'nowhere', rel: 'proj', prefix: '', key: KEY });
  assert.deepEqual([again.how, again.cwd], ['there', join(r.roots[0], 'proj')]);
});

test('an existing clean checkout on the branch is used, fast-forwarded to the session head', async () => {
  const r = rig();
  execFileSync('git', ['clone', '-q', r.remote, r.dst], { stdio: 'ignore' });
  writeFileSync(join(r.src, 'b.txt'), 'b\n'); git(r.src, 'add', '.'); git(r.src, 'commit', '-q', '-m', 'b');
  writeFileSync(join(r.src, 'a.txt'), 'edited\n');
  const w = await carried(r);
  const p = await prepare(r.pd, w);
  assert.deepEqual([p.how, p.cwd, p.restored], ['checkout', r.dst, true]);
  assert.equal(git(r.dst, 'rev-parse', 'HEAD'), w.head);
  assert.equal(git(r.dst, 'status', '--porcelain'), 'M a.txt');   // " M", trimmed
});

test('a checkout that is busy, dirty, ahead or on another branch gets a new worktree and is left alone', async () => {
  for (const kind of ['busy', 'dirty', 'branch', 'ahead'] as const) {
    const r = rig();
    execFileSync('git', ['clone', '-q', r.remote, r.dst], { stdio: 'ignore' });
    if (kind === 'dirty') { writeFileSync(join(r.dst, 'a.txt'), 'their own edit\n'); writeFileSync(join(r.dst, 'theirs.txt'), 'keep\n'); }
    if (kind === 'branch') git(r.dst, 'checkout', '-q', '-b', 'elsewhere');
    if (kind === 'ahead') { writeFileSync(join(r.dst, 'local.txt'), 'l\n'); git(r.dst, 'add', '.'); git(r.dst, 'commit', '-q', '-m', 'local only'); }
    const was = { head: git(r.dst, 'rev-parse', 'HEAD'), status: git(r.dst, 'status', '--porcelain'), branch: git(r.dst, 'symbolic-ref', '--short', 'HEAD') };
    dirty(r.src);
    const w = await carried(r);
    const p = await prepare({ ...r.pd, busy: () => (kind === 'busy' ? [join(r.dst, 'sub')] : []) }, w);
    const tree = join(r.roots[1], `proj-move-${TAG}`);
    assert.deepEqual([p.how, p.cwd, p.top, p.restored], ['worktree', tree, r.dst, true], kind);
    // the session's branch where it is free, else one of the move's own from its head
    assert.equal(p.branch, kind === 'branch' ? 'master' : `move/${TAG}`, kind);
    assert.equal(git(tree, 'symbolic-ref', '--short', 'HEAD'), p.branch);
    assert.equal(git(tree, 'rev-parse', 'HEAD'), w.head);
    assert.equal(await stateTree(r.d, tree), w.tree);
    assert.match(p.note, { busy: /a session works in the main checkout/, dirty: /has uncommitted changes/, branch: /is on elsewhere/, ahead: /has commits the session does not/ }[kind]);
    // the checkout that was there: not a file, commit or branch of it changed
    assert.deepEqual({ head: git(r.dst, 'rev-parse', 'HEAD'), status: git(r.dst, 'status', '--porcelain'), branch: git(r.dst, 'symbolic-ref', '--short', 'HEAD') }, was, kind);
    if (kind === 'dirty') assert.equal(readFileSync(join(r.dst, 'a.txt'), 'utf8'), 'their own edit\n');
    assert.equal(git(r.remote, 'for-each-ref', '--format=%(refname)'), 'refs/heads/master');
    // a second move of the same session finds that worktree as it left it
    const again = await prepare({ ...r.pd, busy: () => (kind === 'busy' ? [join(r.dst, 'sub')] : []) }, await carried(r));
    assert.deepEqual([again.how, again.cwd], ['there', tree], kind);
  }
});

test('a restore that does not match is reported and leaves the temporary branch on the remote', async () => {
  const r = rig();
  dirty(r.src);
  const w = await carried(r);
  // something else writes into the place as it is restored
  const run: Run = async (cmd, args, o) => {
    const out = await runFile(cmd, args, o);
    if (args.includes('reset')) writeFileSync(join(args[1], 'stray.txt'), 'not sent\n');
    return out;
  };
  await assert.rejects(prepare({ ...r.pd, run }, w), (e: any) => refused('restore-mismatch')(e)
    && e.extra.tempLeft === TEMP && e.extra.cwd === r.dst && /was left on the remote/.test(e.message));
  assert.equal(git(r.remote, 'rev-parse', `refs/heads/${TEMP}`), w.temp!.commit);
});

test('the target refuses a remote it may not use, another project in the way, and work that is not as described', async () => {
  const r = rig();
  dirty(r.src);
  const w = await carried(r);
  await assert.rejects(prepare(r.pd, { ...w, url: 'https://git.example.invalid/me/proj.git' }), refused('remote-not-allowed'));
  await assert.rejects(prepare({ ...r.pd, allow: ['github.com'] }, { ...w, url: 'git@git.example.invalid:me/proj.git' }), refused('remote-not-allowed'));
  assert.ok(!existsSync(r.dst));
  await assert.rejects(prepare({ ...r.pd, roots: [] }, w), refused('no-root'));
  await assert.rejects(prepare({ ...r.pd, hosts: [{ root: r.roots[1], ssh: 'u@h' } as any] }, w), refused('project-host'));
  // a checkout of something else under that name
  const other = join(r.base, 'other.git');
  execFileSync('git', ['init', '-q', '--bare', '-b', 'master', other]);
  execFileSync('git', ['clone', '-q', other, r.dst], { stdio: 'ignore' });
  await assert.rejects(prepare(r.pd, w), refused('other-repo'));
  rmSync(r.dst, { recursive: true });
  await assert.rejects(prepare(r.pd, { ...w, tree: w.head }), /not what the source described/);
});

test('the target makes the directories a project is filed under, inside the project root only', async () => {
  const r = rig();
  dirty(r.src);
  const w = { ...await carried(r), rel: 'team/group/proj' };
  const dst = join(r.roots[1], 'team', 'group', 'proj');
  // a clone that fails leaves none of the directories made for it
  await assert.rejects(prepare(r.pd, { ...w, url: join(r.base, 'no-such.git') }), /cloning .* failed/);
  assert.ok(!existsSync(join(r.roots[1], 'team')));
  // one that was there already stays, and what is in it
  mkdirSync(join(r.roots[1], 'team')); writeFileSync(join(r.roots[1], 'team', 'note'), 'mine\n');
  await assert.rejects(prepare(r.pd, { ...w, url: join(r.base, 'no-such.git') }), /cloning .* failed/);
  assert.deepEqual([existsSync(join(r.roots[1], 'team', 'note')), existsSync(join(r.roots[1], 'team', 'group'))], [true, false]);
  rmSync(join(r.roots[1], 'team'), { recursive: true });
  // a way that leads out of the root through a symlink: nothing is made there
  const out = join(r.base, 'outside'); mkdirSync(out);
  symlinkSync(out, join(r.roots[1], 'team'));
  await assert.rejects(prepare(r.pd, w), (e: any) => refused('outside-root')(e) && /would not be made inside the project root/.test(e.message));
  assert.deepEqual(readdirSync(out), []);
  rmSync(join(r.roots[1], 'team'));
  // a root that is not there is not made
  await assert.rejects(prepare({ ...r.pd, roots: [join(r.base, 'b', 'nope')] }, w), /project root .*nope does not exist/);
  assert.ok(!existsSync(join(r.base, 'b', 'nope')));
  // and the move itself: the temporary branch is still there to restore from
  assert.equal(git(r.remote, 'rev-parse', `refs/heads/${TEMP}`), w.temp!.commit);
  const p = await prepare(r.pd, w);
  assert.deepEqual([p.how, p.cwd, p.restored], ['clone', dst, true]);
  assert.equal(await stateTree(r.d, dst), w.tree);
  assert.equal(git(r.remote, 'for-each-ref', '--format=%(refname)'), 'refs/heads/master');
  rmSync(r.base, { recursive: true, force: true });
});

test('a temporary branch the remote no longer has counts as deleted', async () => {
  const r = rig();
  dirty(r.src);
  const w = await carried(r);
  assert.equal(await dropTemp(r.d, r.src, r.remote, TEMP), null);
  assert.equal(git(r.remote, 'for-each-ref', '--format=%(refname)'), 'refs/heads/master');
  // again, by the remote's name and by its URL: gone already, nothing to do by hand
  assert.equal(await dropTemp(r.d, r.src, 'origin', TEMP), null);
  assert.equal(await dropTemp(r.d, r.src, r.remote, w.temp!.branch), null);
  // any other failure is still said, and only a move's branch is ever deleted
  assert.ok(await dropTemp(r.d, r.src, join(r.base, 'no-such.git'), TEMP));
  assert.match((await dropTemp(r.d, r.src, r.remote, 'master'))!, /not a move's branch/);
  assert.equal(git(r.remote, 'for-each-ref', '--format=%(refname)'), 'refs/heads/master');
  rmSync(r.base, { recursive: true, force: true });
});

test('a project path is one rule on both ends: three directories at most, plainly named', () => {
  for (const rel of ['proj', 'personal/reins', 'a/b/c', 'my.proj_1-x']) assert.equal(relRefusal(rel), null, rel);
  assert.match(relRefusal('a/b/c/d')!, /4 directories under its project root \(a\/b\/c\/d\); a move carries one at most 3 deep/);
  assert.match(relRefusal('my proj')!, /directory name a move does not carry \("my proj"\).*no spaces/);
  assert.match(relRefusal('team/caf\u00e9')!, /does not carry/);
  for (const rel of ['', '../x', '/abs', 'a//b', '.', 7, undefined]) assert.ok(relRefusal(rel), String(rel));
  assert.deepEqual(['', 'personal', 'my root', '..', 7].map(rootOk), [true, true, false, false, false]);
  // what the source lets through is what the target takes, and the other way round
  const ok = { url: '/srv/p.git', branch: 'master', head: 'a'.repeat(40), tree: 'b'.repeat(40), root: 'personal', rel: 'proj', prefix: '', key: KEY };
  for (const rel of ['proj', 'a/b/c', 'a/b/c/d', 'my proj', '../x', '']) {
    let took = true;
    try { checkWork({ ...ok, rel }); } catch { took = false; }
    assert.equal(took, relRefusal(rel) === null, rel);
  }
});

test('what the target is told is checked before any of it reaches git', () => {
  const ok = { url: '/srv/p.git', branch: 'master', head: 'a'.repeat(40), tree: 'b'.repeat(40), root: 'personal', rel: 'proj', prefix: '', key: KEY };
  assert.deepEqual(checkWork(ok), ok);
  for (const bad of [{ url: 'ext::sh -c id' }, { branch: '--upload-pack=id' }, { head: 'HEAD' }, { tree: '' }, { rel: '../x' }, { rel: '/abs' },
    { rel: 'a/b/c/d' }, { root: '..' }, { prefix: '../up' }, { prefix: '/abs' }, { key: '..' },
    { temp: { branch: 'master', commit: 'c'.repeat(40) } }, { temp: { branch: TEMP, commit: 'x' } }]) {
    assert.throws(() => checkWork({ ...ok, ...bad }), /malformed move/, JSON.stringify(bad));
  }
  assert.ok(checkWork({ ...ok, temp: { branch: TEMP, commit: 'c'.repeat(40) } }).temp);
});
