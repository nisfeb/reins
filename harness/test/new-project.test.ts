// the new-project driver (v0.1.6 brief part B), against a stub new-project
import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, writeFileSync, chmodSync, readFileSync, statSync, mkdirSync, existsSync, readdirSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { setTimeout as sleep } from 'node:timers/promises';
import { NewProjectDriver } from '../src/drivers/new-project.js';
import { addFleetSet, loadConfig } from '../src/config.js';

const sid = { controller: '~zod', key: '0v1' };

function stubs() {
  const dir = mkdtempSync(join(tmpdir(), 'reins-np-'));
  const root = join(dir, 'personal');
  mkdirSync(root);
  const bin = join(dir, 'new-project');
  writeFileSync(bin, `#!/usr/bin/env bash
if [[ $1 == --cleanup ]]; then echo "cleanup args: $*"; exit 0; fi
name=$1
echo "TMUX=\${TMUX-unset} args: $*"
case $name in refuse-*) echo "new-project: set $name already exists" >&2; exit 2 ;; esac
# the trap goes in before the first progress line: the test kills on that
# line, and a TERM that lands before the trap ends bash without the note
case $name in slow-*) trap 'echo "stopped: run new-project --cleanup $name"; exit 143' TERM ;; esac
echo "new-project: [1/9] scaffold the repo (0m01s elapsed)"
echo "a warning" >&2
case $name in
  fail-*) echo "new-project: failed; to clean up: new-project --cleanup $name"; exit 3 ;;
  slow-*) sleep 30 & wait ;;
esac
mkdir -p "$3/$name" && git -C "$3/$name" init -q -b master
echo "new-project: [9/9] commit (0m02s elapsed)"
`);
  chmodSync(bin, 0o755);
  const log = join(dir, 'gh.log');
  const gh = (login: string) => {
    const p = join(dir, `gh-${login}`);
    writeFileSync(p, `#!/usr/bin/env bash\necho "gh $*" >> ${log}\nif [[ $1 == api ]]; then echo ${login}; fi\n`);
    chmodSync(p, 0o755);
    return p;
  };
  const git = join(dir, 'git');
  writeFileSync(git, `#!/usr/bin/env bash\necho "git $*" >> ${log}\n`);
  chmodSync(git, 0o755);
  return { dir, root, bin, log, gh, git };
}

function collect(s: any) {
  const ev: any[] = [];
  for (const k of ['output', 'status']) s.events.on(k, (e: any) => ev.push([k, e]));
  return ev;
}
// the text lines only; the cleanup-eligible block carries no text
const texts = (ev: any[]) => ev.filter(([k]) => k === 'output').map(([, e]) => JSON.parse(e.content).text)
  .filter((t): t is string => typeof t === 'string');
async function until(f: () => boolean, ms = 5000) {
  const t = Date.now();
  while (!f()) { if (Date.now() - t > ms) throw new Error('timed out'); await sleep(20); }
}
const eligible = (ev: any[]) => ev.filter(([k]) => k === 'output').map(([, e]) => JSON.parse(e.content).newProject)
  .find(Boolean) ?? null;
const terminal = (ev: any[]) => ev.find(([k, e]) => k === 'status' && e.status !== 'running')?.[1];

test('discovered only when the bin exists', async () => {
  const s = stubs();
  const on = await new NewProjectDriver({ bin: s.bin, root: s.root, roots: [s.root] }, { onCreated() {} }).discover();
  assert.deepEqual(on, [{ id: 'new-project', type: 'new-project', name: 'New project',
    meta: `{"kind":"scaffold","projectRoots":[${JSON.stringify(s.root)}]}` }]);
  const off = await new NewProjectDriver({ bin: join(s.dir, 'nope'), root: s.root }, { onCreated() {} }).discover();
  assert.deepEqual(off, []);
});

test('success streams every line, runs without TMUX, then registers the project', async () => {
  const s = stubs();
  const created: string[] = [];
  process.env.TMUX = '/tmp/tmux-1/default,1,0';
  const d = new NewProjectDriver({ bin: s.bin, root: s.root }, { onCreated: n => { created.push(n); } });
  const sess = d.start(sid, 'new-project', '', JSON.stringify({ name: 'demo-a', github: false }));
  const ev = collect(sess);
  await until(() => !!terminal(ev));
  delete process.env.TMUX;
  const out = texts(ev);
  assert.ok(out.includes(`TMUX=unset args: demo-a --root ${s.root}`), out.join('\n'));
  assert.ok(out.includes('new-project: [1/9] scaffold the repo (0m01s elapsed)'));
  assert.ok(out.includes('a warning'));
  assert.equal(terminal(ev).status, 'done');
  assert.deepEqual(created, ['demo-a']);
  assert.equal(existsSync(s.log), false, 'no github step when github is false');
});

test('failure is a failed status and registers nothing', async () => {
  const s = stubs();
  const created: string[] = [];
  const sess = new NewProjectDriver({ bin: s.bin, root: s.root }, { onCreated: n => { created.push(n); } })
    .start(sid, 'new-project', '', JSON.stringify({ name: 'fail-b' }));
  const ev = collect(sess);
  await until(() => !!terminal(ev));
  assert.equal(terminal(ev).status, 'failed');
  assert.match(terminal(ev).detail, /exited 3/);
  assert.ok(texts(ev).some(t => t.includes('--cleanup fail-b')));
  assert.deepEqual(created, []);
});

test('bad names and existing dirs are refused without running', async () => {
  const s = stubs();
  mkdirSync(join(s.root, 'taken'));
  for (const name of ['Bad', '9lives', 'a_b', '', 'taken', '../x']) {
    const sess = new NewProjectDriver({ bin: s.bin, root: s.root }, { onCreated() {} })
      .start(sid, 'new-project', '', JSON.stringify({ name }));
    const ev = collect(sess);
    await until(() => !!terminal(ev));
    assert.equal(terminal(ev).status, 'failed', name);
    assert.match(terminal(ev).detail, /^refused:/, name);
    assert.ok(!texts(ev).some(t => t?.startsWith('TMUX=')), name);
    assert.equal(eligible(ev), null, name);
  }
});

test('kill sends SIGTERM to the process group; the run prints its cleanup', async () => {
  const s = stubs();
  const sess = new NewProjectDriver({ bin: s.bin, root: s.root }, { onCreated() {} })
    .start(sid, 'new-project', '', JSON.stringify({ name: 'slow-c' }));
  const ev = collect(sess);
  await until(() => texts(ev).some(t => t.includes('[1/9]')));
  sess.kill();
  await until(() => !!terminal(ev));
  assert.equal(terminal(ev).status, 'killed');
  assert.ok(texts(ev).some(t => t.includes('stopped: run new-project --cleanup slow-c')));
});

test('send is ignored with a note', async () => {
  const s = stubs();
  const sess = new NewProjectDriver({ bin: s.bin, root: s.root }, { onCreated() {} })
    .start(sid, 'new-project', '', JSON.stringify({ name: 'slow-d' }));
  const ev = collect(sess);
  sess.send('hello');
  await until(() => texts(ev).some(t => t.includes('takes no input')));
  sess.kill();
  await until(() => !!terminal(ev));
});

test('a genuine failed run is cleanup-eligible, persisted, and cleanup runs --cleanup', async () => {
  const s = stubs();
  const stateFile = join(s.dir, 'new-project-failed.json');
  const created: string[] = [];
  const run = (d: NewProjectDriver, opts: object) => {
    const sess = d.start(sid, 'new-project', '', JSON.stringify(opts));
    const ev = collect(sess);
    return until(() => !!terminal(ev)).then(() => ev);
  };
  const ev1 = await run(new NewProjectDriver({ bin: s.bin, root: s.root, stateFile }, { onCreated: n => { created.push(n); } }), { name: 'fail-b' });
  assert.equal(terminal(ev1).status, 'failed');
  assert.deepEqual(eligible(ev1), { cleanupEligible: true, name: 'fail-b' });
  assert.deepEqual(JSON.parse(readFileSync(stateFile, 'utf8')), ['fail-b']);
  // a fresh harness (restart) still knows it from the file
  const d2 = new NewProjectDriver({ bin: s.bin, root: s.root, stateFile }, { onCreated() {} });
  const ev2 = await run(d2, { name: 'fail-b', cleanup: true });
  assert.equal(terminal(ev2).status, 'done');
  assert.ok(texts(ev2).includes(`cleanup args: --cleanup fail-b --root ${s.root}`));
  assert.deepEqual(JSON.parse(readFileSync(stateFile, 'utf8')), []);
  assert.deepEqual(created, []);
});

test('a refusal is never cleanup-eligible, and a forged cleanup is refused', async () => {
  const s = stubs();
  const stateFile = join(s.dir, 'new-project-failed.json');
  mkdirSync(join(s.root, 'good'));
  const d = new NewProjectDriver({ bin: s.bin, root: s.root, stateFile }, { onCreated() {} });
  for (const name of ['good', 'refuse-x']) {
    const ev = collect(d.start(sid, 'new-project', '', JSON.stringify({ name })));
    await until(() => !!terminal(ev));
    assert.equal(terminal(ev).status, 'failed', name);
    assert.match(terminal(ev).detail, /^refused:/, name);
    assert.equal(eligible(ev), null, name);
    const forged = collect(d.start(sid, 'new-project', '', JSON.stringify({ name, cleanup: true })));
    await until(() => !!terminal(forged));
    assert.equal(terminal(forged).status, 'failed', name);
    assert.match(terminal(forged).detail, /^refused:.*nothing to clean up/, name);
    assert.ok(!texts(forged).some(t => t?.startsWith('cleanup args')), name);
  }
  assert.ok(existsSync(join(s.root, 'good')));
});

test('github refuses unless gh is logged in as nisfeb', async () => {
  const s = stubs();
  const sess = new NewProjectDriver({ bin: s.bin, root: s.root, gh: s.gh('someone'), git: s.git }, { onCreated() {} })
    .start(sid, 'new-project', '', JSON.stringify({ name: 'demo-e', github: true }));
  const ev = collect(sess);
  await until(() => !!terminal(ev));
  // the project exists, so the run is still done (never offered a cleanup)
  assert.equal(terminal(ev).status, 'done');
  assert.match(terminal(ev).detail, /GitHub/);
  assert.ok(texts(ev).some(t => /refus/i.test(t) && t.includes('someone')));
  assert.deepEqual(readFileSync(s.log, 'utf8').trim().split('\n'), ['gh api user --jq .login']);
});

test('github as nisfeb: private repo, https remote, gh credential helper, push master', async () => {
  const s = stubs();
  const sess = new NewProjectDriver({ bin: s.bin, root: s.root, gh: s.gh('nisfeb'), git: s.git }, { onCreated() {} })
    .start(sid, 'new-project', '', JSON.stringify({ name: 'demo-f', github: true }));
  const ev = collect(sess);
  await until(() => !!terminal(ev));
  assert.equal(terminal(ev).status, 'done');
  const p = join(s.root, 'demo-f');
  assert.deepEqual(readFileSync(s.log, 'utf8').trim().split('\n'), [
    'gh api user --jq .login',
    'gh repo create nisfeb/demo-f --private',
    `git -C ${p} remote add github https://github.com/nisfeb/demo-f.git`,
    `git -C ${p} config --local credential.https://github.com.helper `,
    `git -C ${p} config --local --add credential.https://github.com.helper !gh auth git-credential`,
    `git -C ${p} push github master`,
  ]);
  assert.ok(!readFileSync(s.log, 'utf8').includes('git@github.com'));
});

test('plain: makes a git repo with a README and one commit, no bin, then rescans', async () => {
  const s = stubs();
  const created: string[] = [];
  const rescans = { n: 0 };
  const d = new NewProjectDriver({ bin: s.bin, root: s.root, roots: [s.root] },
    { onCreated: n => { created.push(n); }, onCreatedPlain: () => { rescans.n++; } });
  const sess = d.start(sid, 'new-project', '', JSON.stringify({ name: 'plain-a', plain: true }));
  const ev = collect(sess);
  await until(() => !!terminal(ev));
  assert.equal(terminal(ev).status, 'done');
  assert.match(terminal(ev).detail, /created plain-a/);
  const dir = join(s.root, 'plain-a');
  assert.ok(existsSync(join(dir, '.git')), 'a git repo');
  assert.ok(existsSync(join(dir, 'README.md')), 'a README');
  assert.equal(readFileSync(join(dir, 'README.md'), 'utf8'), '# plain-a\n');
  // one commit on master, by the repo-local identity
  const { execFileSync } = await import('node:child_process');
  const branch = execFileSync('git', ['-C', dir, 'rev-parse', '--abbrev-ref', 'HEAD'], { encoding: 'utf8' }).trim();
  assert.equal(branch, 'master');
  const count = execFileSync('git', ['-C', dir, 'rev-list', '--count', 'HEAD'], { encoding: 'utf8' }).trim();
  assert.equal(count, '1');
  const who = execFileSync('git', ['-C', dir, 'log', '-1', '--format=%an <%ae>'], { encoding: 'utf8' }).trim();
  assert.equal(who, 'nisfeb <business@nisfeb.com>');
  assert.deepEqual(created, [], 'no fleet set for a plain project');
  assert.equal(rescans.n, 1, 'one rescan');
  assert.equal(existsSync(s.log), false, 'no github step when github is unset');
});

test('plain: an existing dir, a bad name, and a root not configured are refused', async () => {
  const s = stubs();
  mkdirSync(join(s.root, 'taken-b'));
  const d = () => new NewProjectDriver({ bin: s.bin, root: s.root, roots: [s.root] }, { onCreated() {}, onCreatedPlain() {} });
  const cases: Array<[object, RegExp]> = [
    [{ name: 'taken-b', plain: true }, /already exists/],
    [{ name: 'Bad', plain: true }, /bad project name/],
    [{ name: 'ok-c', plain: true, root: '/not/a/root' }, /not a configured project root/],
  ];
  for (const [opts, re] of cases) {
    const ev = collect(d().start(sid, 'new-project', '', JSON.stringify(opts)));
    await until(() => !!terminal(ev));
    assert.equal(terminal(ev).status, 'failed', JSON.stringify(opts));
    assert.match(terminal(ev).detail, /^refused:/, JSON.stringify(opts));
    assert.match(terminal(ev).detail, re, JSON.stringify(opts));
  }
});

test('plain with github: creates the private repo and pushes master', async () => {
  const s = stubs();
  // the stub git only logs, so run the git steps with the real binary for the
  // repo and the stub for the github calls would clash; instead use the stub
  // git throughout and assert on the whole log
  const sess = new NewProjectDriver({ bin: s.bin, root: s.root, roots: [s.root], gh: s.gh('nisfeb'), git: s.git },
    { onCreated() {}, onCreatedPlain() {} })
    .start(sid, 'new-project', '', JSON.stringify({ name: 'plain-d', plain: true, github: true }));
  const ev = collect(sess);
  await until(() => !!terminal(ev));
  assert.equal(terminal(ev).status, 'done');
  const dir = join(s.root, 'plain-d');
  const lines = readFileSync(s.log, 'utf8').trim().split('\n');
  // the plain repo setup, then the github step, all through the stub git
  assert.deepEqual(lines, [
    `git -C ${dir} init -b master`,
    `git -C ${dir} config user.name nisfeb`,
    `git -C ${dir} config user.email business@nisfeb.com`,
    `git -C ${dir} add -A`,
    `git -C ${dir} commit -m init plain-d`,
    'gh api user --jq .login',
    'gh repo create nisfeb/plain-d --private',
    `git -C ${dir} remote add github https://github.com/nisfeb/plain-d.git`,
    `git -C ${dir} config --local credential.https://github.com.helper `,
    `git -C ${dir} config --local --add credential.https://github.com.helper !gh auth git-credential`,
    `git -C ${dir} push github master`,
  ]);
  assert.ok(!readFileSync(s.log, 'utf8').includes('git@github.com'));
});

test('plain: a root given that is configured is used', async () => {
  const s = stubs();
  const other = join(s.dir, 'work');
  mkdirSync(other);
  const d = new NewProjectDriver({ bin: s.bin, root: s.root, roots: [s.root, other] }, { onCreated() {}, onCreatedPlain() {} });
  const ev = collect(d.start(sid, 'new-project', '', JSON.stringify({ name: 'plain-e', plain: true, root: other })));
  await until(() => !!terminal(ev));
  assert.equal(terminal(ev).status, 'done');
  assert.ok(existsSync(join(other, 'plain-e', '.git')), 'made under the chosen root');
  assert.equal(existsSync(join(s.root, 'plain-e')), false, 'not under the default root');
});

test('addFleetSet writes atomically, keeps every other key and mode 600', () => {
  const dir = mkdtempSync(join(tmpdir(), 'reins-cfg-'));
  const p = join(dir, 'harness.json');
  const before = {
    pier: '~/gw/comet', accounts: [{ id: 'work', configDir: '~/.claude-work' }],
    fleet: { bin: '~/f/fleet', sets: { 'personal/reins': 'reins' } },
    newProject: { bin: '~/hd/new-project', root: '~/software/personal' },
    extra: { keep: [1, 2] },
  };
  writeFileSync(p, JSON.stringify(before, null, 2), { mode: 0o600 });
  addFleetSet(p, 'personal/demo-g', 'demo-g');
  const after = JSON.parse(readFileSync(p, 'utf8'));
  assert.deepEqual(after, { ...before, fleet: { ...before.fleet, sets: { 'personal/reins': 'reins', 'personal/demo-g': 'demo-g' } } });
  assert.equal(statSync(p).mode & 0o777, 0o600);
  assert.deepEqual(readdirSync(dir), ['harness.json'], 'no temp file left behind');
  // a config without a fleet section gains one
  const q = join(dir, 'bare.json');
  writeFileSync(q, '{"accounts":[]}', { mode: 0o600 });
  addFleetSet(q, 'personal/x', 'x');
  assert.deepEqual(JSON.parse(readFileSync(q, 'utf8')), { accounts: [], fleet: { sets: { 'personal/x': 'x' } } });
});

test('newProject config: expanded, and absent or null disables it', () => {
  const dir = mkdtempSync(join(tmpdir(), 'reins-cfg-'));
  const p = join(dir, 'harness.json');
  writeFileSync(p, JSON.stringify({ newProject: { bin: '/x/new-project', root: '/x/personal' } }));
  assert.deepEqual(loadConfig(p).newProject, { bin: '/x/new-project', root: '/x/personal' });
  writeFileSync(p, JSON.stringify({ newProject: null }));
  assert.equal(loadConfig(p).newProject, null);
  writeFileSync(p, '{}');
  assert.equal(loadConfig(p).newProject, null);
});

test('a created project gets its fleet set mapped and an immediate projects rescan', async () => {
  const { FakeShip } = await import('./fake-ship.js');
  const { Harness } = await import('../src/harness.js');
  const { EchoDriver } = await import('../src/drivers/echo.js');
  const dir = mkdtempSync(join(tmpdir(), 'reins-reg-'));
  const root = join(dir, 'personal');
  mkdirSync(root);
  const fleetDir = join(dir, 'fleet');
  mkdirSync(fleetDir);
  const cfgPath = join(dir, 'harness.json');
  writeFileSync(cfgPath, JSON.stringify({ projectRoots: [root], fleet: { bin: join(fleetDir, 'fleet'), sets: {} } }), { mode: 0o600 });
  const ship = new FakeShip();
  await ship.listen();
  const harness = new Harness(ship.sockPath, [new EchoDriver()], { reconnectMs: 50, cfg: loadConfig(cfgPath), cfgPath });
  try {
    await harness.start();
    await sleep(200);
    const reports = () => ship.received.filter((m: any) => m.event?.type === 'report' && m.event.kind === 'projects').length;
    const before = reports();
    await harness.registerProject(root, 'demo-h');
    assert.deepEqual(loadConfig(cfgPath).fleet?.sets, { 'personal/demo-h': 'demo-h' });
    assert.equal(harness.fleetSets()['personal/demo-h'], 'demo-h');
    await until(() => reports() > before);
  } finally { await harness.stop(); await ship.close(); }
});

test('a config that cannot be written still gets the projects rescan', async () => {
  const { FakeShip } = await import('./fake-ship.js');
  const { Harness } = await import('../src/harness.js');
  const { EchoDriver } = await import('../src/drivers/echo.js');
  const dir = mkdtempSync(join(tmpdir(), 'reins-reg-'));
  const ship = new FakeShip();
  await ship.listen();
  const harness = new Harness(ship.sockPath, [new EchoDriver()],
    { reconnectMs: 50, cfg: loadConfig(join(dir, 'none.json')), cfgPath: join(dir, 'missing', 'harness.json') });
  try {
    await harness.start();
    await sleep(200);
    const reports = () => ship.received.filter((m: any) => m.event?.type === 'report' && m.event.kind === 'projects').length;
    const before = reports();
    await harness.registerProject(dir, 'demo-i');
    await until(() => reports() > before);
  } finally { await harness.stop(); await ship.close(); }
});

test('a second start for a name already running is refused; the name frees on exit', async () => {
  const s = stubs();
  const stateFile = join(s.dir, 'new-project-failed.json');
  const d = new NewProjectDriver({ bin: s.bin, root: s.root, stateFile }, { onCreated() {} });
  const firstSess = d.start(sid, 'new-project', '', JSON.stringify({ name: 'slow-j' }));
  const first = collect(firstSess);
  await until(() => texts(first).some(t => t?.includes('[1/9]')));
  for (const opts of [{ name: 'slow-j' }, { name: 'slow-j', cleanup: true }]) {
    const ev = collect(d.start(sid, 'new-project', '', JSON.stringify(opts)));
    await until(() => !!terminal(ev));
    assert.equal(terminal(ev).status, 'failed');
    assert.equal(terminal(ev).detail, 'refused: slow-j is already being set up');
    assert.equal(eligible(ev), null);
    assert.ok(!texts(ev).some(t => t?.startsWith('TMUX=')));
  }
  // end the first (killed after [1/9]: eligible), then the name is free again
  firstSess.kill();
  await until(() => !!terminal(first), 10000);
  const again = collect(d.start(sid, 'new-project', '', JSON.stringify({ name: 'slow-j', cleanup: true })));
  await until(() => !!terminal(again));
  assert.equal(terminal(again).status, 'done');
  assert.ok(texts(again).some(t => t?.startsWith('cleanup args')));
});
