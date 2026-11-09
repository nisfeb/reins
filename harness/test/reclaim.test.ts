import test from 'node:test';
import assert from 'node:assert/strict';
import { existsSync, mkdirSync, mkdtempSync, symlinkSync, utimesSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { execFileSync } from 'node:child_process';
import { createServer } from 'node:net';
import { EventEmitter } from 'node:events';
import { setTimeout as sleep } from 'node:timers/promises';
import { cleanReclaim, parseReclaimRequest, procUse, scanReclaim, ReclaimSession, RECLAIM_AGENT,
  type ProcUse, type ReclaimDeps } from '../src/reclaim.js';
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

const DAY = 86_400_000;
const idle: ProcUse = { cwds: [], files: [] };
// make [p] look last touched [d] days ago
const age = (p: string, d: number) => { const t = (Date.now() - d * DAY) / 1000; utimesSync(p, t, t); };

// a project root holding one repo (root/main), an empty temp dir, and deps
// that see no process at all
function rig(over: Partial<ReclaimDeps> = {}) {
  const base = mkdtempSync(join(tmpdir(), 'reins-rc-'));
  const root = join(base, 'projects'), tmp = join(base, 'tmp'), main = join(root, 'main');
  mkdirSync(root); mkdirSync(tmp);
  execFileSync('git', ['init', '-q', '-b', 'master', main]);
  commit(main, 'a', '1\n');
  const add = (name: string) => { const p = join(root, name); git(main, 'worktree', 'add', '-q', '-b', name, p); return p; };
  const deps: ReclaimDeps = { roots: [root], tmp, procs: () => idle, ...over };
  return { base, root, tmp, main, add, deps };
}
const paths = (xs: Array<{ path: string }>) => xs.map(x => x.path).sort();
const whyOf = (kept: Array<{ path: string; why: string }>, p: string) => kept.find(k => k.path === p)?.why ?? '';

// a crate at [dir] with a cargo target directory last built [days] ago
function crate(dir: string, days: number, o: { tag?: boolean; manifest?: boolean } = {}) {
  mkdirSync(join(dir, 'target', 'debug', 'deps'), { recursive: true });
  if (o.manifest !== false) writeFileSync(join(dir, 'Cargo.toml'), '[package]\nname = "x"\n');
  if (o.tag !== false) writeFileSync(join(dir, 'target', 'CACHEDIR.TAG'), 'Signature: 8a477f597d28d172789f06886806bc55\n');
  writeFileSync(join(dir, 'target', 'debug', 'deps', 'x.rlib'), 'x'.repeat(8192));
  const t = join(dir, 'target');
  for (const p of [join(t, 'debug', 'deps', 'x.rlib'), join(t, 'debug', 'deps'), join(t, 'debug'), ...(o.tag !== false ? [join(t, 'CACHEDIR.TAG')] : []), t]) age(p, days);
  return t;
}

test('requests: scan alone, or clean with a list of ids, and nothing else', () => {
  assert.deepEqual(parseReclaimRequest('{"action":"scan"}'), { action: 'scan' });
  assert.deepEqual(parseReclaimRequest('{"action":"clean","ids":["tmp:/x"]}'), { action: 'clean', ids: ['tmp:/x'] });
  const err = (o: unknown) => (parseReclaimRequest(JSON.stringify(o)) as any).error ?? '';
  assert.match((parseReclaimRequest('nope') as any).error, /JSON object/);
  assert.match(err([1]), /JSON object/);
  assert.match(err({ action: 'wipe' }), /unknown action/);
  assert.match(err({ action: 'scan', ids: ['x'] }), /no ids/);
  assert.match(err({ action: 'scan', path: '/' }), /unknown key "path"/);
  assert.match(err({ action: 'clean' }), /needs ids/);
  assert.match(err({ action: 'clean', ids: [] }), /needs ids/);
  assert.match(err({ action: 'clean', ids: [1] }), /needs ids/);
  assert.match(err({ action: 'clean', ids: Array.from({ length: 2001 }, (_, i) => `tmp:/${i}`) }), /at most/);
});

test('a merged clean worktree and a cherry-picked one are listed; the main checkout never is', async () => {
  const r = rig();
  const merged = r.add('merged'); commit(merged, 'b', '2\n');
  git(r.main, 'merge', '-q', '--ff-only', 'merged');
  const same = r.add('same');                               // HEAD is the main HEAD
  const picked = r.add('picked'); commit(picked, 'c', '3\n');
  commit(r.main, 'd', '4\n');                               // master moved on: the pick is a new commit
  git(r.main, 'cherry-pick', git(picked, 'rev-parse', 'HEAD'));
  const s = await scanReclaim(r.deps);
  assert.deepEqual(paths(s.items), [merged, picked, same].sort());
  for (const i of s.items) {
    assert.equal(i.kind, 'worktree');
    assert.equal(i.id, `worktree:${i.path}`);
    assert.ok(i.bytes > 0, 'sized by du');
    assert.match(i.why, /main checkout/);
  }
  assert.equal(s.totalBytes, s.items.reduce((n, i) => n + i.bytes, 0));
  assert.ok(!s.items.some(i => i.path === r.main));
});

test('a worktree stays for each reason it might be wanted', async () => {
  const r = rig();
  const ahead = r.add('ahead'); commit(ahead, 'b', '2\n');                     // commits not on master
  const dirty = r.add('dirty'); writeFileSync(join(dirty, 'a'), 'changed\n');  // uncommitted
  const loose = r.add('loose'); writeFileSync(join(loose, 'new'), 'x\n');      // untracked
  const used = r.add('used');                                                  // a process works there
  const open = r.add('open');                                                  // a process has a file open there
  const sess = r.add('sess');                                                  // a live session's cwd
  const own = r.add('own');                                                    // the harness runs from it
  const locked = r.add('locked'); git(r.main, 'worktree', 'lock', locked);
  const s = await scanReclaim({ ...r.deps,
    procs: () => ({ cwds: [join(used, 'sub')], files: [join(open, 'a')] }),
    sessions: () => [{ cwd: sess, before: new Set([r.main, ahead, dirty, loose, used, open, sess, own, locked]) }],
    own: [join(own, 'harness')] });
  assert.deepEqual(s.items, []);
  assert.match(whyOf(s.kept, ahead), /not on the main/);
  assert.match(whyOf(s.kept, dirty), /uncommitted/);
  assert.match(whyOf(s.kept, loose), /uncommitted/);
  assert.match(whyOf(s.kept, used), /process works/);
  assert.match(whyOf(s.kept, open), /files open/);
  assert.match(whyOf(s.kept, sess), /session works/);
  assert.match(whyOf(s.kept, own), /harness runs/);
  assert.match(whyOf(s.kept, locked), /locked/);
});

test('a worktree a live session of the repo may have made stays', async () => {
  const r = rig();
  const early = r.add('early'), late = r.add('late');
  // a session in the main checkout that began when only early was there
  const s = await scanReclaim({ ...r.deps, sessions: () => [{ cwd: r.main, before: new Set([r.main, early]) }] });
  assert.deepEqual(paths(s.items), [early]);
  assert.match(whyOf(s.kept, late), /session may have made/);
  // one whose start is not known keeps them all; one elsewhere keeps none
  assert.deepEqual((await scanReclaim({ ...r.deps, sessions: () => [{ cwd: r.main }] })).items, []);
  assert.deepEqual(paths((await scanReclaim({ ...r.deps, sessions: () => [{ cwd: r.base }] })).items), [early, late]);
});

test('with no process list nothing is listed, and a project host root is never read', async () => {
  const r = rig();
  r.add('fine');
  crate(join(r.root, 'crate'), 10);
  writeFileSync(join(r.tmp, 'old'), 'x'); age(join(r.tmp, 'old'), 10);
  assert.equal((await scanReclaim(r.deps)).items.length, 3);
  assert.deepEqual((await scanReclaim({ ...r.deps, procs: () => null })).items, []);
  // the root is a host's mount: only the temp dir is looked at
  const ran: string[] = [];
  const run: Run = (cmd, args, o) => { ran.push(args.join(' ')); return runFile(cmd, args, o); };
  assert.deepEqual((await scanReclaim({ ...r.deps, run, hostRoots: [r.root] })).items.map(i => i.kind), ['tmp']);
  assert.deepEqual(ran.filter(a => a.includes(r.root)), [], 'no program was pointed at the host root');
  // the root and the temp dir both sit under one: nothing at all
  assert.deepEqual((await scanReclaim({ ...r.deps, hostRoots: [r.base] })).items, []);
  // a host root inside the project root: only that part is skipped
  const s = await scanReclaim({ ...r.deps, hostRoots: [join(r.root, 'crate')] });
  assert.deepEqual(s.items.map(i => i.kind).sort(), ['tmp', 'worktree']);
});

test('rust build output: only cargo\'s own target directory, old, in an idle checkout', async () => {
  const r = rig();
  const old = crate(join(r.root, 'old'), 10);
  const fresh = crate(join(r.root, 'fresh'), 1);
  crate(join(r.root, 'untagged'), 10, { tag: false });        // no CACHEDIR.TAG: somebody's own target/
  crate(join(r.root, 'bare'), 10, { manifest: false });       // no Cargo.toml beside it
  const deep = crate(join(r.root, 'a', 'b', 'c'), 10);        // target at depth 4: found
  crate(join(r.root, 'a', 'b', 'c', 'd'), 10);                // depth 5: not looked for
  crate(join(r.root, '.hidden'), 10);
  symlinkSync(old, join(r.root, 'linked'));                   // a symlink is never entered
  mkdirSync(join(r.root, 'sym')); writeFileSync(join(r.root, 'sym', 'Cargo.toml'), '');
  symlinkSync(old, join(r.root, 'sym', 'target'));            // nor taken for a target
  // old at the top but written two levels down a day ago
  const touched = crate(join(r.root, 'touched'), 10); age(join(touched, 'debug', 'deps'), 1);
  const s = await scanReclaim(r.deps);
  assert.deepEqual(paths(s.items), [deep, old].sort());
  const it = s.items.find(i => i.path === old)!;
  assert.equal(it.kind, 'rust-target');
  assert.equal(it.id, `rust-target:${old}`);
  assert.ok(it.bytes >= 8192);
  assert.match(it.why, /not built for 10 days/);
  assert.match(whyOf(s.kept, fresh), /built in the last 3 days/);
  assert.match(whyOf(s.kept, touched), /built in the last 3 days/);
});

test('rust build output stays while anything uses its checkout', async () => {
  const r = rig();
  // a crate inside the repo: the enclosing worktree is the whole repo
  const inRepo = crate(join(r.main, 'crates', 'x'), 10);
  const alone = crate(join(r.root, 'alone'), 10);
  const scan = (o: Partial<ReclaimDeps>) => scanReclaim({ ...r.deps, ...o });
  assert.deepEqual(paths((await scan({})).items), [alone, inRepo].sort());
  let s = await scan({ procs: () => ({ cwds: [join(r.main, 'docs')], files: [] }) });
  assert.deepEqual(paths(s.items), [alone]);
  assert.match(whyOf(s.kept, inRepo), /process works in its checkout/);
  s = await scan({ procs: () => ({ cwds: [], files: [join(r.main, 'a')] }) });
  assert.match(whyOf(s.kept, inRepo), /files open in its checkout/);
  s = await scan({ sessions: () => [{ cwd: r.main, before: new Set([r.main]) }] });
  assert.match(whyOf(s.kept, inRepo), /session works in its checkout/);
  s = await scan({ procs: () => ({ cwds: [join(r.root, 'alone', 'src')], files: [] }) });
  assert.deepEqual(paths(s.items), [inRepo]);
});

test('a target inside a worktree that is listed is counted with the worktree', async () => {
  const r = rig();
  writeFileSync(join(r.main, '.gitignore'), 'target\n'); commit(r.main, 'Cargo.toml', '');
  const w = r.add('built');
  crate(w, 10, { manifest: false });
  const s = await scanReclaim(r.deps);
  assert.deepEqual(s.items.map(i => i.id), [`worktree:${w}`]);
});

test('temp scratch: old plain files and directories of ours, nothing else', async () => {
  const r = rig();
  const mk = (name: string, days: number, dir = false) => {
    const p = join(r.tmp, name);
    if (dir) { mkdirSync(p); writeFileSync(join(p, 'f'), 'x'.repeat(4096)); age(join(p, 'f'), days); } else writeFileSync(p, 'data');
    age(p, days);
    return p;
  };
  const file = mk('old-file', 10), dir = mk('old-dir', 10, true);
  const fresh = mk('fresh', 1), freshDir = mk('fresh-dir', 1, true);
  const inner = mk('inner', 10, true); age(join(inner, 'f'), 1); age(inner, 10);   // old on top, touched inside
  const names = ['.hidden', 'tmux-1000', 'systemd-private-x', 'ssh-XXXX', 'claude-1000', 'app.sock', 'x.sock.1', 'app.pid',
    'app.lock', 'sddm-auth', 'kwallet5', 'kdecache', 'plasma-x', 'pulse-x', 'xauth_x', 'krb5cc_1000', 'gpg-x'].map(n => mk(n, 10));
  const link = join(r.tmp, 'link'); symlinkSync(dir, link);
  const sock = join(r.tmp, 'socket');
  const srv = createServer(); await new Promise<void>(res => srv.listen(sock, res));
  age(sock, 10);
  const repo = mk('repo', 10, true); mkdirSync(join(repo, 'co', '.git'), { recursive: true }); age(join(repo, 'co', '.git'), 10); age(join(repo, 'co'), 10); age(repo, 10);
  const cwd = mk('cwd', 10, true), fd = mk('fd', 10, true), sess = mk('sess', 10, true);
  try {
    const s = await scanReclaim({ ...r.deps, procs: () => ({ cwds: [cwd], files: [join(fd, 'f')] }), sessions: () => [{ cwd: join(sess, 'x') }] });
    assert.deepEqual(paths(s.items), [dir, file].sort());
    for (const i of s.items) { assert.equal(i.kind, 'tmp'); assert.match(i.why, /untouched for 10 days/); assert.ok(i.bytes > 0); }
    assert.match(whyOf(s.kept, fresh), /touched in the last 3 days/);
    assert.match(whyOf(s.kept, freshDir), /touched in the last 3 days/);
    assert.match(whyOf(s.kept, inner), /touched in the last 3 days/);
    for (const n of names) assert.match(whyOf(s.kept, n), /name/, n);
    assert.match(whyOf(s.kept, link), /not a plain file/);
    assert.match(whyOf(s.kept, sock), /not a plain file/);
    assert.match(whyOf(s.kept, repo), /git checkout/);
    assert.match(whyOf(s.kept, cwd), /process works/);
    assert.match(whyOf(s.kept, fd), /files open/);
    assert.match(whyOf(s.kept, sess), /session works/);
    // somebody else's: nothing here is ours
    const other = await scanReclaim({ ...r.deps, uid: (process.getuid?.() ?? 0) + 1 });
    assert.deepEqual(other.items, []);
    assert.match(whyOf(other.kept, file), /not ours/);
  } finally { srv.close(); }
});

test('the temp dir holding a project root is not scratch', async () => {
  const r = rig();
  const holder = join(r.tmp, 'holder'), root2 = join(holder, 'projects');
  mkdirSync(root2, { recursive: true });
  age(root2, 10); age(holder, 10);
  const s = await scanReclaim({ ...r.deps, roots: [r.root, root2] });
  assert.match(whyOf(s.kept, holder), /project root/);
});

test('clean removes what is named and still listed, and nothing else', async () => {
  const r = rig();
  const gone = r.add('gone'), notNamed = r.add('not-named'), turned = r.add('turned');
  const target = crate(join(r.root, 'crate'), 10);
  const scratch = join(r.tmp, 'scratch'); mkdirSync(scratch); writeFileSync(join(scratch, 'f'), 'x'.repeat(4096));
  age(join(scratch, 'f'), 10); age(scratch, 10);
  const file = join(r.tmp, 'file'); writeFileSync(file, 'x'); age(file, 10);
  const ran: string[][] = [];
  const run: Run = (cmd, args, o) => { ran.push([cmd, ...args]); return runFile(cmd, args, o); };
  const deps = { ...r.deps, run };
  const scan = await scanReclaim(deps);
  assert.equal(scan.items.length, 6);
  // after the scan: one gets work in it, and the client names things no scan lists
  writeFileSync(join(turned, 'wip'), 'x\n');
  const outside = join(r.base, 'precious'); writeFileSync(outside, 'x');
  const ids = [`worktree:${gone}`, `worktree:${turned}`, `rust-target:${target}`, `tmp:${scratch}`, `tmp:${file}`,
    `tmp:${outside}`, `rust-target:${r.main}`, `worktree:${r.main}`, 'nonsense', `tmp:${scratch}`];
  const res = await cleanReclaim(ids, deps);
  assert.deepEqual(paths(res.items), [gone, target, scratch, file].sort());
  for (const p of [gone, target, scratch, file]) assert.equal(existsSync(p), false, p);
  for (const p of [turned, notNamed, outside, r.main, join(r.root, 'crate', 'Cargo.toml')]) assert.ok(existsSync(p), p);
  assert.match(whyOf(res.kept, turned), /uncommitted/);
  assert.match(whyOf(res.kept, outside), /not something a scan lists/);
  assert.match(whyOf(res.kept, r.main), /not something a scan lists/);
  assert.match(whyOf(res.kept, 'nonsense'), /not something a scan lists/);
  assert.equal(res.kept.length, 5);
  assert.equal(res.bytes, res.items.reduce((n, i) => n + i.bytes, 0));
  assert.ok(res.bytes > 0);
  // the branch went with its worktree; the others' stayed
  assert.equal(git(r.main, 'branch', '--list', 'gone'), '');
  assert.notEqual(git(r.main, 'branch', '--list', 'not-named'), '');
  // never forced: git's and rm's own words
  const flat = ran.map(a => a.join(' '));
  assert.ok(!flat.some(a => /--force|(^| )-f( |$)| -D /.test(a) && a.startsWith('git')), 'git was never forced');
  const rms = ran.filter(a => a[0] === 'rm');
  assert.deepEqual(rms.map(a => a.slice(1)).sort(), [['-rf', '--', target], ['-rf', '--', scratch], ['-rf', '--', file]].sort());
});

test('clean keeps a worktree whose branch has work elsewhere, and what a process took up meanwhile', async () => {
  const r = rig();
  const picked = r.add('picked'); commit(picked, 'c', '3\n');
  commit(r.main, 'd', '4\n');
  git(r.main, 'cherry-pick', git(picked, 'rev-parse', 'HEAD'));
  const a = join(r.tmp, 'a'), b = join(r.tmp, 'b');
  for (const p of [a, b]) { mkdirSync(p); age(p, 10); }
  // the process list changes after the clean's own scan: b is taken up
  let asks = 0;
  const res = await cleanReclaim([`worktree:${picked}`, `tmp:${a}`, `tmp:${b}`],
    { ...r.deps, procs: () => (++asks > 3 ? { cwds: [b], files: [] } : idle) });
  assert.deepEqual(paths(res.items), [picked, a].sort());
  assert.match(whyOf(res.kept, b), /began using it/);
  assert.ok(existsSync(b));
  // -d refused the unmerged branch: it stays for the owner to judge
  assert.notEqual(git(r.main, 'branch', '--list', 'picked'), '');
  // stopped: nothing after the stop goes
  const c = join(r.tmp, 'c'); mkdirSync(c); age(c, 10);
  const stopped = await cleanReclaim([`tmp:${c}`], r.deps, () => true);
  assert.deepEqual(stopped.items, []);
  assert.ok(existsSync(c));
});

// a session's outputs and last status
async function session(opts: object, deps: ReclaimDeps & { lock?: { cleaning: boolean } }) {
  const s = new ReclaimSession(JSON.stringify(opts), deps);
  const outs: any[] = [];
  s.events.on('output', (o: any) => outs.push(JSON.parse(o.content)));
  const last = await new Promise<any>(res => s.events.on('status', (st: any) => { if (st.status !== 'running') res(st); }));
  return { outs, last };
}

test('a session scans, then cleans what the client chose, one output each', async () => {
  const r = rig();
  const w = r.add('w');
  const f = join(r.tmp, 'f'); writeFileSync(f, 'x'); age(f, 10);
  const scan = await session({ action: 'scan' }, r.deps);
  assert.equal(scan.last.status, 'done');
  assert.equal(scan.outs.length, 1);
  const { items, totalBytes } = scan.outs[0].reclaim;
  assert.deepEqual(Object.keys(scan.outs[0].reclaim).sort(), ['items', 'totalBytes']);
  assert.deepEqual(items.map((i: any) => i.id), [`worktree:${w}`, `tmp:${f}`]);
  assert.deepEqual(Object.keys(items[0]).sort(), ['bytes', 'id', 'kind', 'path', 'why']);
  assert.equal(totalBytes, items[0].bytes + items[1].bytes);
  assert.ok(existsSync(w) && existsSync(f), 'a scan removes nothing');

  const clean = await session({ action: 'clean', ids: [`tmp:${f}`, 'tmp:/etc'] }, r.deps);
  assert.equal(clean.last.status, 'done');
  assert.equal(clean.outs.length, 1);
  const got = clean.outs[0].reclaimed;
  assert.deepEqual(got.items.map((i: any) => i.path), [f]);
  assert.deepEqual(got.kept, [{ path: '/etc', why: 'not something a scan lists now' }]);
  assert.equal(got.bytes, got.items[0].bytes);
  assert.ok(existsSync(w) && !existsSync(f));

  // too many to send: the largest are offered
  for (const [n, size] of [['big', 60_000], ['mid', 30_000], ['small', 10]] as const) {
    writeFileSync(join(r.tmp, n), 'x'.repeat(size)); age(join(r.tmp, n), 10);
  }
  const top = await scanReclaim({ ...r.deps, roots: [], maxItems: 2 });
  assert.deepEqual(top.items.map(i => i.path), [join(r.tmp, 'big'), join(r.tmp, 'mid')]);
  assert.equal(top.totalBytes, top.items[0].bytes + top.items[1].bytes);
  for (const n of ['big', 'mid', 'small']) execFileSync('rm', [join(r.tmp, n)]);

  const empty = await session({ action: 'scan' }, { ...r.deps, roots: [] });
  assert.equal(empty.last.detail, 'nothing to free');
  assert.deepEqual(empty.outs[0].reclaim, { items: [], totalBytes: 0 });
});

test('a session refuses a bad request, and a second clean while one runs', async () => {
  const r = rig();
  const bad = await session({ action: 'clean', ids: 'all' }, r.deps);
  assert.equal(bad.last.status, 'failed');
  assert.match(bad.last.detail, /refused/);
  assert.deepEqual(bad.outs, []);
  const lock = { cleaning: true };
  const second = await session({ action: 'clean', ids: ['tmp:/x'] }, { ...r.deps, lock });
  assert.equal(second.last.status, 'failed');
  assert.match(second.last.detail, /already running/);
  assert.equal(lock.cleaning, true, 'the running clean still holds it');
  lock.cleaning = false;
  await session({ action: 'clean', ids: ['tmp:/x'] }, { ...r.deps, lock });
  assert.equal(lock.cleaning, false, 'released when done');
  // a scan may run beside a clean
  lock.cleaning = true;
  assert.equal((await session({ action: 'scan' }, { ...r.deps, lock })).last.status, 'done');
});

test('procUse reads this process\'s cwd and an open file', { skip: !existsSync('/proc/self/fd') }, async () => {
  const dir = mkdtempSync(join(tmpdir(), 'reins-rc-'));
  const f = join(dir, 'held');
  const { openSync, closeSync } = await import('node:fs');
  const fd = openSync(f, 'w');
  try {
    const use = procUse()!;
    assert.ok(use.cwds.includes(process.cwd()));
    assert.ok(use.files.includes(f));
  } finally { closeSync(fd); }
});

test('the harness lists reclaim when it is on, and runs it for a controller', async () => {
  const r = rig();
  const f = join(r.tmp, 'f'); writeFileSync(f, 'x'); age(f, 10);
  const live = r.add('live');   // an echo session works here
  const cfgPath = join(r.base, 'harness.json');
  // an account of its own: with none, the default is this machine's real ~/.claude
  writeFileSync(cfgPath, JSON.stringify({ projectRoots: [r.root], accounts: [{ id: 't', configDir: join(r.base, 'claude') }] }), { mode: 0o600 });
  const start = async (reclaim: Partial<ReclaimDeps> | null) => {
    const ship = new FakeShip();
    await ship.listen();
    const harness = new Harness(ship.sockPath, [new EchoDriver()], { reconnectMs: 50, cfg: loadConfig(cfgPath, () => {}), cfgPath,
      stateFile: join(mkdtempSync(join(tmpdir(), 'reins-rc-')), 's.json'), reclaim });
    await harness.start();
    await sleep(150);
    const evs = () => ship.received.filter((m: any) => 'event' in m).map((m: any) => m.event);
    return { ship, harness, evs, done: async () => { await harness.stop(); await ship.close(); } };
  };
  const off = await start(null);
  try {
    assert.ok(!off.evs().find((e: any) => e.type === 'hello').agents.some((a: any) => a.id === RECLAIM_AGENT));
    off.ship.sendReq('r1', { action: 'start', sid: { controller: '~zod', key: '0v1' }, agentId: RECLAIM_AGENT, cwd: '', opts: '{"action":"scan"}' });
    await sleep(150);
    assert.ok(off.evs().some((e: any) => e.type === 'error' && /unknown agent/.test(e.msg)));
  } finally { await off.done(); }
  const on = await start({ tmp: r.tmp, procs: () => idle });
  try {
    assert.ok(on.evs().find((e: any) => e.type === 'hello').agents.some((a: any) => a.id === RECLAIM_AGENT && a.type === RECLAIM_AGENT));
    on.ship.sendReq('r1', { action: 'start', sid: { controller: '~zod', key: '0v1' }, agentId: 'echo', cwd: live, opts: '{}' });
    await sleep(150);
    on.ship.sendReq('r2', { action: 'start', sid: { controller: '~zod', key: '0v2' }, agentId: RECLAIM_AGENT, cwd: '', opts: '{"action":"scan"}' });
    const mine = () => on.evs().filter((e: any) => e.sid?.key === '0v2');
    for (let i = 0; i < 100 && !mine().some((e: any) => e.type === 'status' && e.status === 'done'); i++) await sleep(100);
    assert.equal(mine().filter((e: any) => e.type === 'status').at(-1).status, 'done');
    const out = mine().filter((e: any) => e.type === 'output').map((e: any) => JSON.parse(e.content))[0];
    // the session's worktree is not offered; the temp file is
    assert.deepEqual(out.reclaim.items.map((i: any) => i.id), [`tmp:${f}`]);
  } finally { await on.done(); }
});

// Checkpoints: an account's config dir outside the roots and the temp dir,
// with sessions' backup directories and transcripts of chosen ages.
const UUID = (n: number) => `00000000-0000-4000-8000-${String(n).padStart(12, '0')}`;
function account(r: ReturnType<typeof rig>, name = 'acct') {
  const configDir = join(r.base, name);
  mkdirSync(join(configDir, 'file-history'), { recursive: true });
  mkdirSync(join(configDir, 'projects', '-w-p'), { recursive: true });
  // a session's backups last written [days] ago; its transcript, [said] ago
  const session = (n: number, days: number, said: number | null = days) => {
    const p = join(configDir, 'file-history', UUID(n));
    mkdirSync(p);
    writeFileSync(join(p, 'abc@v1'), 'x'.repeat(4096));
    age(join(p, 'abc@v1'), days); age(p, days);
    if (said !== null) { const t = join(configDir, 'projects', '-w-p', `${UUID(n)}.jsonl`); writeFileSync(t, '{}\n'); age(t, said); }
    return p;
  };
  return { configDir, session, acct: { id: name, configDir } };
}

test('checkpoints: an old session\'s backups go when it is none of ours, and nothing else', async () => {
  const r = rig();
  const a = account(r);
  const old = a.session(1, 40), noTranscript = a.session(2, 31, null);
  const ours = a.session(3, 40), fresh = a.session(4, 5), talking = a.session(5, 40, 2), edge = a.session(6, 29);
  const h = join(a.configDir, 'file-history');
  const stray = join(h, 'notes'); mkdirSync(stray); age(stray, 40);                       // no session's name
  const elsewhere = join(r.base, 'elsewhere'); mkdirSync(elsewhere); writeFileSync(join(elsewhere, 'keep'), 'x');
  const link = join(h, UUID(7)); symlinkSync(elsewhere, link);                            // a link is never followed
  const file = join(h, UUID(8)); writeFileSync(file, 'x'); age(file, 40);
  const deps = { ...r.deps, accounts: [a.acct, { id: 'twin', configDir: a.configDir }], claudeSessions: () => [UUID(3).toUpperCase()] };
  const s = await scanReclaim(deps);
  assert.deepEqual(paths(s.items), [old, noTranscript].sort());
  for (const i of s.items) { assert.equal(i.kind, 'checkpoints'); assert.equal(i.id, `checkpoints:${i.path}`); assert.ok(i.bytes > 0); }
  assert.match(s.items.find(i => i.path === old)!.why, /file checkpoints of a Claude session \(acct\) not written for 40 days/);
  assert.match(whyOf(s.kept, ours), /live or kept here/);
  assert.match(whyOf(s.kept, fresh), /written in the last 30 days/);
  assert.match(whyOf(s.kept, talking), /written in the last 30 days/);   // its transcript was
  assert.match(whyOf(s.kept, edge), /written in the last 30 days/);
  assert.match(whyOf(s.kept, link), /not a plain directory/);
  assert.match(whyOf(s.kept, file), /not a plain directory/);
  assert.equal(whyOf(s.kept, stray), '');
  // somebody else's, or sessions we cannot name: nothing
  const other = await scanReclaim({ ...deps, uid: (process.getuid?.() ?? 0) + 1 });
  assert.deepEqual(other.items, []);
  assert.match(whyOf(other.kept, old), /not ours/);
  assert.deepEqual((await scanReclaim({ ...deps, claudeSessions: undefined })).items, []);
  assert.deepEqual((await scanReclaim({ ...r.deps, claudeSessions: () => [] })).items, []);   // no accounts
  // a shorter age is the caller's to give
  assert.deepEqual(paths((await scanReclaim({ ...deps, checkpointAgeMs: 4 * DAY })).items), [edge, fresh, old, noTranscript].sort());

  const ran: string[][] = [];
  const run: Run = (cmd, args, o) => { ran.push([cmd, ...args]); return runFile(cmd, args, o); };
  const res = await cleanReclaim([`checkpoints:${old}`, `checkpoints:${ours}`, `checkpoints:${link}`, `checkpoints:${fresh}`, `checkpoints:${h}`,
    `checkpoints:${a.configDir}`], { ...deps, run });
  assert.deepEqual(paths(res.items), [old]);
  assert.equal(existsSync(old), false);
  for (const p of [noTranscript, ours, fresh, talking, link, join(elsewhere, 'keep'), stray, join(a.configDir, 'projects', '-w-p', `${UUID(1)}.jsonl`)]) assert.ok(existsSync(p), p);
  assert.match(whyOf(res.kept, ours), /live or kept here/);
  assert.match(whyOf(res.kept, h), /not something a scan lists/);
  assert.match(whyOf(res.kept, a.configDir), /not something a scan lists/);
  assert.deepEqual(ran.filter(c => c[0] === 'rm').map(c => c.slice(1)), [['-rf', '--', old]]);   // exactly that directory
});

test('checkpoints: a file-history that is a link, or transcripts that cannot be read, list nothing', async () => {
  const r = rig();
  const a = account(r);
  const old = a.session(1, 40);
  // the same backups reached through a linked file-history: not entered
  const b = join(r.base, 'linked'); mkdirSync(b);
  symlinkSync(join(a.configDir, 'file-history'), join(b, 'file-history'));
  const viaLink = await scanReclaim({ ...r.deps, accounts: [{ id: 'b', configDir: b }], claudeSessions: () => [] });
  assert.deepEqual(viaLink.items, []);
  // projects is not a directory: when its sessions last spoke is unknown
  const c = account(r, 'c');
  const cOld = c.session(1, 40, null);
  execFileSync('rm', ['-rf', join(c.configDir, 'projects')]);
  writeFileSync(join(c.configDir, 'projects'), 'x');
  const s = await scanReclaim({ ...r.deps, accounts: [a.acct, c.acct], claudeSessions: () => [] });
  assert.deepEqual(paths(s.items), [old]);
  assert.match(whyOf(s.kept, cOld), /transcripts cannot be read/);
  // a transcript that is a link counts as written now
  const d = account(r, 'd');
  const dOld = d.session(1, 40, null);
  symlinkSync(join(r.base, 'nowhere'), join(d.configDir, 'projects', '-w-p', `${UUID(1)}.jsonl`));
  const sd = await scanReclaim({ ...r.deps, accounts: [d.acct], claudeSessions: () => [] });
  assert.deepEqual(sd.items, []);
  assert.match(whyOf(sd.kept, dOld), /written in the last 30 days/);
  // under a project host root: never read
  assert.deepEqual((await scanReclaim({ ...r.deps, accounts: [a.acct], claudeSessions: () => [], hostRoots: [a.configDir] })).items, []);
});

test('checkpoints: a session that came back between the scan and the removal keeps its backups', async () => {
  const r = rig();
  const a = account(r);
  const old = a.session(1, 40), other = a.session(2, 40);
  // the clean's own scan sees neither as ours; by the removal the first is
  let asked = 0;
  const deps = { ...r.deps, accounts: [a.acct], claudeSessions: () => (asked++ === 0 ? [] : [UUID(1)]) };
  const res = await cleanReclaim([`checkpoints:${old}`, `checkpoints:${other}`], deps);
  assert.deepEqual(paths(res.items), [other]);
  assert.ok(existsSync(join(old, 'abc@v1')));
  assert.match(whyOf(res.kept, old), /live or kept here/);
  // written since the scan listed it (the client's list is older): the new scan keeps it
  const again = a.session(3, 40);
  age(join(again, 'abc@v1'), 0);
  const res2 = await cleanReclaim([`checkpoints:${again}`], { ...r.deps, accounts: [a.acct], claudeSessions: () => [] });
  assert.deepEqual(res2.items, []);
  assert.match(whyOf(res2.kept, again), /written in the last 30 days/);
});

test('nothing goes that a live session can rewind files in, or that holds an account\'s files', async () => {
  const r = rig();
  // a worktree, a crate and a temp directory, each old and idle
  const tree = r.add('tree'), spare = r.add('spare');
  const target = crate(join(r.root, 'crate'), 10), spareTarget = crate(join(r.root, 'crate2'), 10);
  const mk = (name: string) => { const p = join(r.tmp, name); mkdirSync(join(p, 'sub'), { recursive: true }); writeFileSync(join(p, 'sub', 'f'), 'x'); for (const q of [join(p, 'sub', 'f'), join(p, 'sub'), p]) age(q, 10); return p; };
  const scratch = mk('scratch'), spareScratch = mk('spare-scratch'), home = mk('home');
  // a live session working elsewhere changed files in the first of each: a
  // rewind restores them there, from backups under its account's config dir
  const session = { cwd: r.base, before: new Set([r.main, tree, spare]),
    edited: [join(tree, 'src'), join(r.root, 'crate', 'src'), join(scratch, 'sub')] };
  const deps = { ...r.deps, sessions: () => [session], accounts: [{ id: 'a', configDir: join(home, '.claude') }], claudeSessions: () => [] };
  const s = await scanReclaim(deps);
  assert.deepEqual(paths(s.items), [spare, spareTarget, spareScratch].sort());
  assert.match(whyOf(s.kept, tree), /live session can rewind files in it/);
  assert.match(whyOf(s.kept, target), /live session can rewind files in its checkout/);
  assert.match(whyOf(s.kept, scratch), /live session can rewind files in it/);
  assert.match(whyOf(s.kept, home), /Claude account's files are in it/);
  // it edits in another after the scan: the removal asks again
  const late = { ...session, edited: [...session.edited, join(spareScratch, 'sub')] };
  let n = 0;
  const res = await cleanReclaim([`tmp:${spareScratch}`, `tmp:${scratch}`], { ...deps, sessions: () => [n++ === 0 ? session : late] });
  assert.deepEqual(res.items, []);
  assert.match(whyOf(res.kept, spareScratch), /live session can rewind files in it/);
  assert.ok(existsSync(join(spareScratch, 'sub', 'f')) && existsSync(join(scratch, 'sub', 'f')));
  // the session over (ended, killed or rolled over), they are scratch again
  assert.deepEqual(paths((await scanReclaim({ ...deps, sessions: () => [] })).items), [spare, spareTarget, spareScratch, tree, target, scratch].sort());
});

test('the harness offers a session\'s checkpoints only once it is over and old', async () => {
  const r = rig();
  const a = account(r);
  const mine = a.session(1, 40), recent = a.session(2, 3);
  const cfgPath = join(r.base, 'harness.json');
  writeFileSync(cfgPath, JSON.stringify({ projectRoots: [r.root], accounts: [a.acct] }), { mode: 0o600 });
  // a Claude-like driver whose one session is the SDK session UUID(1)
  const d: any = { type: 'claude-code', reportsTurns: true,
    discover: async () => [{ id: 'claude-code', type: 'claude-code', name: 'Claude', meta: '{}' }],
    start: () => {
      const events = new EventEmitter();
      queueMicrotask(() => { events.emit('status', { status: 'running', detail: '' }); events.emit('output', { content: JSON.stringify({ claudeSession: UUID(1) }) }); });
      return { events, send() {}, answerPermission() {}, kill() { events.emit('status', { status: 'killed', detail: '' }); } };
    } };
  const ship = new FakeShip();
  await ship.listen();
  const harness = new Harness(ship.sockPath, [d], { reconnectMs: 50, cfg: loadConfig(cfgPath, () => {}), cfgPath,
    stateFile: join(mkdtempSync(join(tmpdir(), 'reins-rc-')), 's.json'), reclaim: { tmp: r.tmp, procs: () => idle } });
  await harness.start();
  await sleep(150);
  const evs = () => ship.received.filter((m: any) => 'event' in m).map((m: any) => m.event);
  const scan = async (key: string) => {
    ship.sendReq(`r-${key}`, { action: 'start', sid: { controller: '~zod', key }, agentId: RECLAIM_AGENT, cwd: '', opts: '{"action":"scan"}' });
    const of = () => evs().filter((e: any) => e.sid?.key === key);
    for (let i = 0; i < 100 && !of().some((e: any) => e.type === 'status' && e.status === 'done'); i++) await sleep(100);
    return of().filter((e: any) => e.type === 'output').map((e: any) => JSON.parse(e.content))[0].reclaim.items.map((i: any) => i.id);
  };
  try {
    ship.sendReq('r1', { action: 'start', sid: { controller: '~zod', key: '0v1' }, agentId: 'claude-code', cwd: r.base, opts: '{}' });
    await sleep(150);
    // live: its backups stay however old, and can still be rewound to
    assert.deepEqual(await scan('0v2'), []);
    ship.sendReq('r3', { action: 'kill', sid: { controller: '~zod', key: '0v1' } });
    await sleep(150);
    // ended: history, and old enough to go; the recent one waits its 30 days
    assert.deepEqual(await scan('0v3'), [`checkpoints:${mine}`]);
    assert.ok(existsSync(mine) && existsSync(recent));   // a scan removes nothing
  } finally { await harness.stop(); await ship.close(); }
});
