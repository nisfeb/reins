import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, mkdirSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { execFileSync } from 'node:child_process';
import { setTimeout as sleep } from 'node:timers/promises';
import { autoRestart, blocking, naming, updateHarness, UpdateSession, UPDATE_AGENT } from '../src/update.js';
import { runFile, type Run } from '../src/reports.js';
import { FakeShip } from './fake-ship.js';
import { Harness } from '../src/harness.js';
import { EchoDriver } from '../src/drivers/echo.js';

const env = { ...process.env, GIT_AUTHOR_NAME: 't', GIT_AUTHOR_EMAIL: 't@t', GIT_COMMITTER_NAME: 't', GIT_COMMITTER_EMAIL: 't@t' };
const git = (dir: string, ...args: string[]) =>
  execFileSync('git', ['-C', dir, ...args], { env, encoding: 'utf8' }).trim();

function commit(dir: string, file: string, text: string, msg: string) {
  mkdirSync(join(dir, file, '..'), { recursive: true });
  writeFileSync(join(dir, file), text);
  git(dir, 'add', '.');
  git(dir, 'commit', '-q', '-m', msg);
}

// An origin with master, a checkout of it (harness/ inside), and a second
// clone to push new commits from.
function repos() {
  const base = mkdtempSync(join(tmpdir(), 'reins-upd-'));
  const origin = join(base, 'origin.git');
  execFileSync('git', ['init', '-q', '--bare', '-b', 'master', origin]);
  const dev = join(base, 'dev');
  execFileSync('git', ['clone', '-q', origin, dev], { env });
  git(dev, 'checkout', '-q', '-b', 'master');
  commit(dev, 'harness/package-lock.json', '{"v":1}\n', 'one');
  commit(dev, 'harness/src.ts', 'a\n', 'two');
  git(dev, 'push', '-q', 'origin', 'master');
  const checkout = join(base, 'checkout');
  execFileSync('git', ['clone', '-q', '-b', 'master', origin, checkout], { env });
  mkdirSync(join(checkout, 'harness', 'node_modules'));   // installed, as on a host
  return { dev, checkout, harnessDir: join(checkout, 'harness') };
}

function deps(r: ReturnType<typeof repos>, over: Partial<Parameters<typeof updateHarness>[1]> = {}) {
  const lines: string[] = [];
  return { lines, d: { checkout: r.checkout, harnessDir: r.harnessDir, busy: () => 0, say: (l: string) => lines.push(l), ...over } };
}

test('a fast-forward updates and asks for a restart, reporting old→new', async () => {
  const r = repos();
  const old = git(r.checkout, 'rev-parse', '--short', 'HEAD');
  commit(r.dev, 'harness/src.ts', 'b\n', 'three');
  git(r.dev, 'push', '-q', 'origin', 'master');
  const want = git(r.dev, 'rev-parse', '--short', 'HEAD');
  const { lines, d } = deps(r);
  const res = await updateHarness('plain', d);
  assert.equal(res.ok, true, res.detail);
  assert.equal(res.restart, true);
  assert.equal(git(r.checkout, 'rev-parse', '--short', 'HEAD'), want);
  assert.match(res.detail, new RegExp(`${old} → ${want}`));
  assert.ok(lines.length > 0);
});

test('already up to date: nothing to do, no restart', async () => {
  const r = repos();
  const res = await updateHarness('plain', deps(r).d);
  assert.equal(res.ok, true);
  assert.equal(res.restart, false);
  assert.match(res.detail, /up to date/);
});

test('up to date but running older code: restarts onto the checkout', async () => {
  const r = repos();
  const head = git(r.checkout, 'rev-parse', '--short', 'HEAD');
  const res = await updateHarness('plain', deps(r, { running: 'abc1234' }).d);
  assert.equal(res.ok, true, res.detail);
  assert.equal(res.restart, true);
  assert.match(res.detail, new RegExp(`onto ${head}.*abc1234`));
  // running what the checkout holds, short or full: nothing to do
  for (const running of [head, git(r.checkout, 'rev-parse', 'HEAD')]) {
    const same = await updateHarness('plain', deps(r, { running }).d);
    assert.equal(same.restart, false);
    assert.match(same.detail, /up to date/);
  }
});

test('up to date but stale, when idle: waits for working sessions, then restarts', async () => {
  const r = repos();
  let n = 1;
  const waits: string[] = [];
  // the session finishes once the wait is reported
  const res = await updateHarness('idle', deps(r, { running: 'abc1234', busy: () => n, pollMs: 5,
    onWait: w => { waits.push(w); n = 0; } }).d);
  assert.equal(res.restart, true, res.detail);
  assert.match(waits[0] ?? '', /^update merged; waiting for 1 working session.*running abc1234/);
});

test('up to date but stale with node_modules gone: npm ci before the restart', async () => {
  const r = repos();
  rmSync(join(r.harnessDir, 'node_modules'), { recursive: true });
  const calls: string[] = [];
  const run: Run = (cmd, args, o) => { if (cmd === 'npm') { calls.push(args.join(' ')); return Promise.resolve({ stdout: '', stderr: '' }); } return runFile(cmd, args, o); };
  const { lines, d } = deps(r, { run, running: 'abc1234' });
  const res = await updateHarness('plain', d);
  assert.equal(res.restart, true, res.detail);
  assert.deepEqual(calls, ['ci']);
  assert.ok(lines.some(l => /node_modules missing/.test(l)));
  // npm failing or missing: no restart onto a harness that cannot load
  const failing: Run = (cmd, args, o) => cmd === 'npm' ? Promise.reject(new Error('ERESOLVE')) : runFile(cmd, args, o);
  const bad = await updateHarness('plain', deps(r, { run: failing, running: 'abc1234' }).d);
  assert.equal(bad.restart, false);
  assert.match(bad.detail, /npm ci failed.*not restarted/);
  const gone: Run = (cmd, args, o) => cmd === 'npm' ? Promise.reject(Object.assign(new Error('spawn npm'), { code: 'ENOENT' })) : runFile(cmd, args, o);
  const none = await updateHarness('plain', deps(r, { run: gone, running: 'abc1234' }).d);
  assert.equal(none.restart, false);
  assert.match(none.detail, /npm missing/);
});

test('up to date but stale with a lockfile changed since the running code: npm ci before the restart', async () => {
  const r = repos();
  const running = git(r.checkout, 'rev-parse', '--short', 'HEAD');
  commit(r.dev, 'harness/package-lock.json', '{"v":2}\n', 'deps');
  git(r.dev, 'push', '-q', 'origin', 'master');
  git(r.checkout, 'pull', '-q', '--ff-only', 'origin', 'master');   // merged, never restarted
  const calls: string[] = [];
  const run: Run = (cmd, args, o) => { if (cmd === 'npm') { calls.push(args.join(' ')); return Promise.resolve({ stdout: '', stderr: '' }); } return runFile(cmd, args, o); };
  const { lines, d } = deps(r, { run, running });
  const res = await updateHarness('plain', d);
  assert.equal(res.restart, true, res.detail);
  assert.deepEqual(calls, ['ci']);
  assert.ok(lines.some(l => /dependencies changed/.test(l)));
  // the same lockfile as the running code: no npm
  commit(r.dev, 'harness/src.ts', 'b\n', 'three');
  git(r.dev, 'push', '-q', 'origin', 'master');
  const mid = git(r.checkout, 'rev-parse', 'HEAD');
  git(r.checkout, 'pull', '-q', '--ff-only', 'origin', 'master');
  calls.length = 0;
  const same = await updateHarness('plain', deps(r, { run, running: mid }).d);
  assert.equal(same.restart, true, same.detail);
  assert.deepEqual(calls, []);
});

test('a merge runs npm ci when the lockfile changed since the running code, though not since HEAD', async () => {
  const r = repos();
  const running = git(r.checkout, 'rev-parse', 'HEAD');
  commit(r.dev, 'harness/package-lock.json', '{"v":2}\n', 'deps');
  git(r.dev, 'push', '-q', 'origin', 'master');
  git(r.checkout, 'pull', '-q', '--ff-only', 'origin', 'master');   // merged, never restarted
  commit(r.dev, 'harness/src.ts', 'b\n', 'three');
  git(r.dev, 'push', '-q', 'origin', 'master');
  const calls: string[] = [];
  const run: Run = async (cmd, args, o) => { if (cmd === 'npm') { calls.push(args.join(' ')); return { stdout: '10.0.0\n' }; } return runFile(cmd, args, o); };
  const res = await updateHarness('plain', deps(r, { run, running }).d);
  assert.equal(res.restart, true, res.detail);
  assert.ok(calls.includes('ci'), calls.join(','));
});

test('a merge that takes node_modules away reinstalls it', async () => {
  const r = repos();
  commit(r.dev, 'harness/src.ts', 'b\n', 'three');
  git(r.dev, 'push', '-q', 'origin', 'master');
  rmSync(join(r.harnessDir, 'node_modules'), { recursive: true });
  const calls: string[] = [];
  const run: Run = (cmd, args, o) => { if (cmd === 'npm') { calls.push(args.join(' ')); return Promise.resolve({ stdout: '', stderr: '' }); } return runFile(cmd, args, o); };
  const { lines, d } = deps(r, { run });
  const res = await updateHarness('plain', d);
  assert.equal(res.restart, true, res.detail);
  assert.deepEqual(calls, ['ci']);
  assert.ok(lines.some(l => /node_modules missing/.test(l)));
});

test('a non-fast-forward is refused and the checkout left alone', async () => {
  const r = repos();
  commit(r.dev, 'harness/src.ts', 'b\n', 'theirs');
  git(r.dev, 'push', '-q', 'origin', 'master');
  commit(r.checkout, 'harness/other.ts', 'x\n', 'ours');
  const before = git(r.checkout, 'rev-parse', 'HEAD');
  const res = await updateHarness('plain', deps(r).d);
  assert.equal(res.ok, false);
  assert.equal(res.restart, false);
  assert.match(res.detail, /fast-forward/);
  assert.equal(git(r.checkout, 'rev-parse', 'HEAD'), before);
});

test('a dirty working tree is refused before fetching', async () => {
  const r = repos();
  writeFileSync(join(r.harnessDir, 'src.ts'), 'edited\n');
  const calls: string[] = [];
  const run: Run = async (cmd, args, o) => { calls.push(`${cmd} ${args.join(' ')}`); return runFile(cmd, args, o); };
  const res = await updateHarness('plain', deps(r, { run }).d);
  assert.equal(res.ok, false);
  assert.match(res.detail, /uncommitted|clean/);
  assert.ok(!calls.some(c => c.includes('fetch')), calls.join('\n'));
});

test('working sessions refuse unless forced', async () => {
  const r = repos();
  commit(r.dev, 'harness/src.ts', 'b\n', 'three');
  git(r.dev, 'push', '-q', 'origin', 'master');
  const refused = await updateHarness('plain', deps(r, { busy: () => 2 }).d);
  assert.equal(refused.ok, false);
  assert.match(refused.detail, /2 sessions working/);
  const forced = await updateHarness('force', deps(r, { busy: () => 2 }).d);
  assert.equal(forced.ok, true, forced.detail);
  assert.equal(forced.restart, true);
});

test('a changed package-lock with no npm is refused before merging', async () => {
  const r = repos();
  commit(r.dev, 'harness/package-lock.json', '{"v":2}\n', 'deps');
  git(r.dev, 'push', '-q', 'origin', 'master');
  const before = git(r.checkout, 'rev-parse', 'HEAD');
  const run: Run = async (cmd, args, o) => {
    if (cmd === 'npm') throw Object.assign(new Error('spawn npm ENOENT'), { code: 'ENOENT' });
    return runFile(cmd, args, o);
  };
  const res = await updateHarness('plain', deps(r, { run }).d);
  assert.equal(res.ok, false);
  assert.equal(res.restart, false);
  assert.equal(res.detail, 'dependencies changed; npm missing');
  assert.equal(git(r.checkout, 'rev-parse', 'HEAD'), before);
});

test('a checkout not on master is refused', async () => {
  const r = repos();
  git(r.checkout, 'checkout', '-q', '-b', 'side');
  const calls: string[] = [];
  const run: Run = async (cmd, args, o) => { calls.push(args.join(' ')); return runFile(cmd, args, o); };
  const res = await updateHarness('plain', deps(r, { run }).d);
  assert.equal(res.ok, false);
  assert.match(res.detail, /on branch side, not master/);
  assert.ok(!calls.some(c => c.includes('fetch')), calls.join('\n'));
});

test('git never prompts: no terminal prompt, ssh in batch mode', async () => {
  const r = repos();
  const envs: Array<NodeJS.ProcessEnv | undefined> = [];
  const run: Run = async (cmd, args, o) => { if (cmd === 'git') envs.push(o?.env); return runFile(cmd, args, o); };
  await updateHarness('plain', deps(r, { run }).d);
  assert.ok(envs.length > 0);
  for (const e of envs) {
    assert.equal(e?.GIT_TERMINAL_PROMPT, '0');
    assert.equal(e?.GIT_SSH_COMMAND, 'ssh -o BatchMode=yes');
  }
});

test('a changed package-lock runs npm ci in the harness directory when npm exists', async () => {
  const r = repos();
  commit(r.dev, 'harness/package-lock.json', '{"v":2}\n', 'deps');
  git(r.dev, 'push', '-q', 'origin', 'master');
  const calls: Array<[string, string, string | undefined]> = [];
  const run: Run = async (cmd, args, o) => {
    if (cmd === 'npm') { calls.push([cmd, args.join(' '), o?.cwd]); return { stdout: '10.0.0\n' }; }
    return runFile(cmd, args, o);
  };
  const res = await updateHarness('plain', deps(r, { run }).d);
  assert.equal(res.ok, true, res.detail);
  assert.equal(res.restart, true);
  assert.deepEqual(calls.find(c => c[1] === 'ci'), ['npm', 'ci', r.harnessDir]);
});

test('an unchanged package-lock never runs npm', async () => {
  const r = repos();
  commit(r.dev, 'harness/src.ts', 'b\n', 'three');
  git(r.dev, 'push', '-q', 'origin', 'master');
  const calls: string[] = [];
  const run: Run = async (cmd, args, o) => { calls.push(cmd); return runFile(cmd, args, o); };
  await updateHarness('plain', deps(r, { run }).d);
  assert.ok(!calls.includes('npm'));
  assert.ok(calls.every(c => c === 'git'), calls.join(','));
});

test('the session streams output, ends done, then exits for the restart', async () => {
  const r = repos();
  commit(r.dev, 'harness/src.ts', 'b\n', 'three');
  git(r.dev, 'push', '-q', 'origin', 'master');
  let exited = 0;
  const s = new UpdateSession('{"force":false}',
    { checkout: r.checkout, harnessDir: r.harnessDir, busy: () => 0, exit: () => { exited++; }, exitDelayMs: 10 });
  const outs: string[] = []; const sts: any[] = [];
  s.events.on('output', ({ content }) => outs.push(JSON.parse(content).text));
  s.events.on('status', st => sts.push(st));
  await sleep(1500);
  assert.equal(sts[0].status, 'running');
  assert.equal(sts.at(-1).status, 'done');
  assert.ok(outs.some(o => o.includes('→')), outs.join('\n'));
  assert.equal(exited, 1);
});

test('a refused update ends failed and never exits', async () => {
  const r = repos();
  let exited = 0;
  const s = new UpdateSession('{}', { checkout: r.checkout, harnessDir: r.harnessDir, busy: () => 1, exit: () => { exited++; }, exitDelayMs: 10 });
  const sts: any[] = [];
  s.events.on('status', st => sts.push(st));
  await sleep(500);
  assert.equal(sts.at(-1).status, 'failed');
  assert.match(sts.at(-1).detail, /1 session working/);
  assert.equal(exited, 0);
});

test('the harness runs update-harness without listing it as an agent, counting other sessions', async () => {
  const r = repos();
  const ship = new FakeShip();
  await ship.listen();
  let exited = 0;
  const harness = new Harness(ship.sockPath, [new EchoDriver()],
    { reconnectMs: 50, update: { checkout: r.checkout, harnessDir: r.harnessDir, exit: () => { exited++; }, exitDelayMs: 10 } });
  await harness.start();
  await sleep(150);
  const evs = () => ship.received.filter((m: any) => 'event' in m).map((m: any) => m.event);
  const hello = evs().find((e: any) => e.type === 'hello');
  assert.ok(!hello.agents.some((a: any) => a.id === UPDATE_AGENT));
  ship.sendReq('r0', { action: 'start', sid: { controller: '~zod', key: '0v1' }, agentId: 'echo', cwd: '/tmp', opts: '{}' });
  // a turn in flight (the echo agent waits on a permission)
  ship.sendReq('r0b', { action: 'send', sid: { controller: '~zod', key: '0v1' }, text: 'permit', images: [] });
  await sleep(100);
  const usid = { controller: '~zod', key: '0v2' };
  ship.sendReq('r1', { action: 'start', sid: usid, agentId: UPDATE_AGENT, cwd: '', opts: '{}' });
  await sleep(800);
  const st = evs().filter((e: any) => e.type === 'status' && e.sid.key === '0v2').at(-1);
  assert.equal(st.status, 'failed');
  assert.match(st.detail, /1 session working/);
  assert.equal(exited, 0);
  await harness.stop(); await ship.close();
});

test('an update is not refused for idle sessions', async () => {
  const r = repos();
  const ship = new FakeShip();
  await ship.listen();
  const harness = new Harness(ship.sockPath, [new EchoDriver()],
    { reconnectMs: 50, update: { checkout: r.checkout, harnessDir: r.harnessDir, exit: () => {}, exitDelayMs: 10 } });
  await harness.start();
  await sleep(150);
  const evs = () => ship.received.filter((m: any) => 'event' in m).map((m: any) => m.event);
  ship.sendReq('r0', { action: 'start', sid: { controller: '~zod', key: '0v1' }, agentId: 'echo', cwd: '/tmp', opts: '{}' });
  ship.sendReq('r0b', { action: 'send', sid: { controller: '~zod', key: '0v1' }, text: 'hi', images: [] });
  await sleep(100);
  ship.sendReq('r1', { action: 'start', sid: { controller: '~zod', key: '0v2' }, agentId: UPDATE_AGENT, cwd: '', opts: '{}' });
  await sleep(800);
  const st = evs().filter((e: any) => e.type === 'status' && e.sid.key === '0v2').at(-1);
  assert.equal(st.status, 'done', st.detail);
  await harness.stop(); await ship.close();
});

// when idle: a fake busy count the test moves, polled fast
function pushed(r: ReturnType<typeof repos>) {
  commit(r.dev, 'harness/src.ts', 'b\n', 'three');
  git(r.dev, 'push', '-q', 'origin', 'master');
  return git(r.dev, 'rev-parse', 'HEAD');
}

test('when idle: checks and fetches first, waits without merging, updates once idle', async () => {
  const r = repos();
  const want = pushed(r);
  const before = git(r.checkout, 'rev-parse', 'HEAD');
  let working = 2;
  const waits: string[] = [];
  const { lines, d } = deps(r, { busy: () => working, pollMs: 10, onWait: (w: string) => waits.push(w) });
  const p = updateHarness('idle', d);
  await sleep(150);
  assert.deepEqual(waits, ['update ready; waiting for 2 working sessions']);
  assert.ok(lines.some(l => l.startsWith('fetching')), lines.join('\n'));
  assert.equal(git(r.checkout, 'rev-parse', 'HEAD'), before, 'nothing merged while waiting');
  working = 3;   // a turn started meanwhile: keep waiting
  await sleep(100);
  assert.equal(waits.at(-1), 'update ready; waiting for 3 working sessions');
  assert.equal(git(r.checkout, 'rev-parse', 'HEAD'), before);
  working = 0;
  const res = await p;
  assert.equal(res.ok, true, res.detail);
  assert.equal(res.restart, true);
  assert.equal(git(r.checkout, 'rev-parse', 'HEAD'), want);
});

test('when idle with nothing to update: done at once, no waiting', async () => {
  const r = repos();
  const waits: string[] = [];
  const res = await updateHarness('idle', deps(r, { busy: () => 4, pollMs: 10, onWait: (w: string) => waits.push(w) }).d);
  assert.equal(res.ok, true);
  assert.equal(res.restart, false);
  assert.match(res.detail, /up to date/);
  assert.deepEqual(waits, []);
});

test('when idle: a bad update fails before any waiting', async () => {
  const r = repos();
  pushed(r);
  commit(r.checkout, 'harness/other.ts', 'x\n', 'ours');
  const waits: string[] = [];
  const res = await updateHarness('idle', deps(r, { busy: () => 1, pollMs: 10, onWait: (w: string) => waits.push(w) }).d);
  assert.equal(res.ok, false);
  assert.match(res.detail, /fast-forward/);
  assert.deepEqual(waits, []);
});

test('when idle: gives up after the limit, the checkout as a refusal leaves it', async () => {
  const r = repos();
  pushed(r);
  const before = git(r.checkout, 'rev-parse', 'HEAD');
  const res = await updateHarness('idle', deps(r, { busy: () => 1, pollMs: 10, giveUpMs: 80 }).d);
  assert.equal(res.ok, false);
  assert.equal(res.restart, false);
  assert.match(res.detail, /gave up after .*1 session working/);
  assert.equal(git(r.checkout, 'rev-parse', 'HEAD'), before);
  assert.equal(git(r.checkout, 'status', '--porcelain'), '');
});

test('when idle: an abort cancels the wait and merges nothing', async () => {
  const r = repos();
  pushed(r);
  const before = git(r.checkout, 'rev-parse', 'HEAD');
  const ac = new AbortController();
  const p = updateHarness('idle', deps(r, { busy: () => 1, pollMs: 10, signal: ac.signal }).d);
  await sleep(150);
  ac.abort();
  const res = await p;
  assert.equal(res.ok, false);
  assert.equal(res.restart, false);
  assert.match(res.detail, /cancelled/);
  assert.equal(git(r.checkout, 'rev-parse', 'HEAD'), before);
});

test('when idle: the checkout moved while waiting is refused, not merged', async () => {
  const r = repos();
  pushed(r);
  let working = 1;
  const p = updateHarness('idle', deps(r, { busy: () => working, pollMs: 10 }).d);
  await sleep(150);
  writeFileSync(join(r.harnessDir, 'src.ts'), 'edited\n');
  working = 0;
  const res = await p;
  assert.equal(res.ok, false);
  assert.match(res.detail, /uncommitted|clean/);
  assert.equal(res.restart, false);
});

test('a when-idle session reports pending, and a kill ends it without exiting', async () => {
  const r = repos();
  pushed(r);
  let exited = 0;
  const s = new UpdateSession('{"whenIdle":true}',
    { checkout: r.checkout, harnessDir: r.harnessDir, busy: () => 1, exit: () => { exited++; }, exitDelayMs: 10, pollMs: 10 });
  const sts: any[] = [];
  s.events.on('status', st => sts.push(st));
  await sleep(500);
  assert.deepEqual(sts.at(-1), { status: 'running', detail: 'update ready; waiting for 1 working session' });
  s.kill();
  await sleep(100);
  assert.equal(sts.at(-1).status, 'killed');
  assert.match(sts.at(-1).detail, /cancelled/);
  assert.equal(exited, 0);
});

test('a when-idle session updates and exits once the host is idle', async () => {
  const r = repos();
  pushed(r);
  let exited = 0; let working = 1;
  const s = new UpdateSession('{"whenIdle":true}',
    { checkout: r.checkout, harnessDir: r.harnessDir, busy: () => working, exit: () => { exited++; }, exitDelayMs: 10, pollMs: 10 });
  const sts: any[] = [];
  s.events.on('status', st => sts.push(st));
  await sleep(500);
  assert.equal(exited, 0);
  working = 0;
  await sleep(200);
  assert.equal(sts.at(-1).status, 'done', JSON.stringify(sts));
  assert.equal(exited, 1);
});

test('the harness keeps a when-idle update pending while a turn runs, and kills it on request', async () => {
  const r = repos();
  pushed(r);
  const ship = new FakeShip();
  await ship.listen();
  let exited = 0;
  const harness = new Harness(ship.sockPath, [new EchoDriver()],
    { reconnectMs: 50, update: { checkout: r.checkout, harnessDir: r.harnessDir, exit: () => { exited++; }, exitDelayMs: 10, pollMs: 10 } });
  await harness.start();
  await sleep(150);
  const evs = () => ship.received.filter((m: any) => 'event' in m).map((m: any) => m.event);
  ship.sendReq('r0', { action: 'start', sid: { controller: '~zod', key: '0v1' }, agentId: 'echo', cwd: '/tmp', opts: '{}' });
  ship.sendReq('r0b', { action: 'send', sid: { controller: '~zod', key: '0v1' }, text: 'permit', images: [] });
  await sleep(100);
  const usid = { controller: '~zod', key: '0v2' };
  ship.sendReq('r1', { action: 'start', sid: usid, agentId: UPDATE_AGENT, cwd: '', opts: '{"whenIdle":true}' });
  await sleep(800);
  const last = () => evs().filter((e: any) => e.type === 'status' && e.sid.key === '0v2').at(-1);
  assert.equal(last().status, 'running');
  assert.equal(last().detail, 'update ready; waiting for 1 working session (tmp: turn in flight, <1 min)');
  ship.sendReq('r2', { action: 'kill', sid: usid });
  await sleep(200);
  assert.equal(last().status, 'killed');
  assert.equal(exited, 0);
  await harness.stop(); await ship.close();
});

test('two when-idle updates wait only for agent turns, not for each other', async () => {
  const r = repos();
  pushed(r);
  const ship = new FakeShip();
  await ship.listen();
  let exited = 0;
  const harness = new Harness(ship.sockPath, [new EchoDriver()],
    { reconnectMs: 50, update: { checkout: r.checkout, harnessDir: r.harnessDir, exit: () => { exited++; }, exitDelayMs: 10, pollMs: 10 } });
  await harness.start();
  await sleep(150);
  const evs = () => ship.received.filter((m: any) => 'event' in m).map((m: any) => m.event);
  const last = (k: string) => evs().filter((e: any) => e.type === 'status' && e.sid.key === k).at(-1);
  ship.sendReq('r0', { action: 'start', sid: { controller: '~zod', key: '0v1' }, agentId: 'echo', cwd: '/tmp', opts: '{}' });
  ship.sendReq('r0b', { action: 'send', sid: { controller: '~zod', key: '0v1' }, text: 'permit', images: [] });
  await sleep(100);
  ship.sendReq('r1', { action: 'start', sid: { controller: '~zod', key: '0v2' }, agentId: UPDATE_AGENT, cwd: '', opts: '{"whenIdle":true}' });
  await sleep(600);   // its fetch done: two fetches at once race on the ref lock
  ship.sendReq('r2', { action: 'start', sid: { controller: '~zod', key: '0v3' }, agentId: UPDATE_AGENT, cwd: '', opts: '{"whenIdle":true}' });
  await sleep(800);
  assert.equal(harness.workingSessions(), 1);
  assert.equal(last('0v2').detail, 'update ready; waiting for 1 working session (tmp: turn in flight, <1 min)');
  assert.equal(last('0v3').detail, 'update ready; waiting for 1 working session (tmp: turn in flight, <1 min)');
  ship.sendReq('r3', { action: 'kill', sid: { controller: '~zod', key: '0v2' } });
  ship.sendReq('r4', { action: 'kill', sid: { controller: '~zod', key: '0v1' } });
  await sleep(800);
  assert.equal(last('0v2').status, 'killed');
  assert.equal(last('0v3').status, 'done', last('0v3').detail);
  assert.equal(exited, 1);
  await harness.stop(); await ship.close();
});

test('a turn started during the merge holds the restart until idle, with no give-up', async () => {
  const r = repos();
  commit(r.dev, 'harness/package-lock.json', '{"v":2}\n', 'deps');
  git(r.dev, 'push', '-q', 'origin', 'master');
  let working = 0;
  const run: Run = async (cmd, args, o) => {
    if (cmd === 'npm') { if (args[0] === 'ci') working = 1; return { stdout: '10.0.0\n' }; }
    return runFile(cmd, args, o);
  };
  const waits: string[] = [];
  let done = false;
  const p = updateHarness('plain', deps(r, { run, busy: () => working, pollMs: 10, giveUpMs: 20, onWait: (w: string) => waits.push(w) }).d)
    .then(x => { done = true; return x; });
  await sleep(400);
  assert.equal(done, false);
  assert.deepEqual(waits, ['update merged; waiting for 1 working session to restart']);
  working = 0;
  const res = await p;
  assert.equal(res.ok, true, res.detail);
  assert.equal(res.restart, true);
});

test('a kill during the fetch never merges or restarts', async () => {
  const r = repos();
  pushed(r);
  const before = git(r.checkout, 'rev-parse', 'HEAD');
  let exited = 0; let s: UpdateSession;
  const run: Run = async (cmd, args, o) => {
    if (args.includes('fetch')) s.kill();
    return runFile(cmd, args, o);
  };
  s = new UpdateSession('{}', { checkout: r.checkout, harnessDir: r.harnessDir, busy: () => 0, exit: () => { exited++; }, exitDelayMs: 10, run });
  const sts: any[] = [];
  s.events.on('status', st => sts.push(st));
  await sleep(800);
  assert.equal(sts.at(-1).status, 'killed', JSON.stringify(sts));
  assert.equal(git(r.checkout, 'rev-parse', 'HEAD'), before);
  assert.equal(exited, 0);
});

test('a kill during npm ci leaves the merge but never restarts', async () => {
  const r = repos();
  commit(r.dev, 'harness/package-lock.json', '{"v":2}\n', 'deps');
  git(r.dev, 'push', '-q', 'origin', 'master');
  let exited = 0; let s: UpdateSession;
  const run: Run = async (cmd, args, o) => {
    if (cmd === 'npm') { if (args[0] === 'ci') s.kill(); return { stdout: '10.0.0\n' }; }
    return runFile(cmd, args, o);
  };
  s = new UpdateSession('{}', { checkout: r.checkout, harnessDir: r.harnessDir, busy: () => 0, exit: () => { exited++; }, exitDelayMs: 10, run });
  const sts: any[] = [];
  s.events.on('status', st => sts.push(st));
  await sleep(800);
  assert.equal(sts.at(-1).status, 'killed', JSON.stringify(sts));
  assert.match(sts.at(-1).detail, /not restarted/);
  await sleep(50);
  assert.equal(exited, 0);
});

test('npm ci failing after the merge says node_modules is gone and nothing restarted', async () => {
  const r = repos();
  commit(r.dev, 'harness/package-lock.json', '{"v":2}\n', 'deps');
  git(r.dev, 'push', '-q', 'origin', 'master');
  const run: Run = async (cmd, args, o) => {
    if (cmd === 'npm') { if (args[0] === 'ci') throw new Error('ERESOLVE'); return { stdout: '10.0.0\n' }; }
    return runFile(cmd, args, o);
  };
  const res = await updateHarness('plain', deps(r, { run }).d);
  assert.equal(res.ok, false);
  assert.equal(res.restart, false);
  assert.match(res.detail, /npm ci failed after the merge.*node_modules.*not restarted/);
});

// a checkout moved ahead by hand, as when master is fast-forwarded there
function movedAhead() {
  const r = repos();
  const running = git(r.checkout, 'rev-parse', '--short', 'HEAD');
  commit(r.checkout, 'harness/src.ts', 'b\n', 'three');
  return { r, running, head: git(r.checkout, 'rev-parse', '--short', 'HEAD') };
}

test('auto: a checkout moved ahead of the running code restarts, fetching and merging nothing', async () => {
  const { r, running, head } = movedAhead();
  const calls: string[] = [];
  const run: Run = (cmd, args, o) => { calls.push(`${cmd} ${args.join(' ')}`); return runFile(cmd, args, o); };
  const res = await autoRestart({ checkout: r.checkout, harnessDir: r.harnessDir, running, busy: () => 0, run });
  assert.equal(res.restart, true, res.detail);
  assert.match(res.detail, new RegExp(`onto ${head}.*${running}`));
  assert.ok(!calls.some(c => / (fetch|merge|pull) /.test(c)), calls.join('\n'));
  assert.ok(!calls.some(c => c.startsWith('npm')));
  // running the checkout's HEAD, short or full: nothing to do
  for (const same of [head, git(r.checkout, 'rev-parse', 'HEAD')]) {
    const none = await autoRestart({ checkout: r.checkout, harnessDir: r.harnessDir, running: same, busy: () => 0 });
    assert.equal(none.restart, false);
  }
});

test('auto: sessions that would be lost hold the restart, also when they start during npm ci', async () => {
  const { r, running } = movedAhead();
  const held = await autoRestart({ checkout: r.checkout, harnessDir: r.harnessDir, running, busy: () => 2 });
  assert.equal(held.restart, false);
  assert.match(held.detail, /2 sessions would be lost/);
  rmSync(join(r.harnessDir, 'node_modules'), { recursive: true });
  let n = 0;
  const run: Run = (cmd, args, o) => { if (cmd === 'npm') { n = 1; return Promise.resolve({ stdout: '', stderr: '' }); } return runFile(cmd, args, o); };
  const late = await autoRestart({ checkout: r.checkout, harnessDir: r.harnessDir, running, busy: () => n, run });
  assert.equal(late.restart, false);
  assert.match(late.detail, /1 session would be lost/);
});

test('auto: a lockfile changed since the running code runs npm ci first; failing, no restart', async () => {
  const { r, running } = movedAhead();
  commit(r.checkout, 'harness/package-lock.json', '{"v":2}\n', 'deps');
  const calls: string[] = [];
  const ok: Run = (cmd, args, o) => { if (cmd === 'npm') { calls.push(args.join(' ')); return Promise.resolve({ stdout: '', stderr: '' }); } return runFile(cmd, args, o); };
  // a failed install is tried again; one made is not repeated for the commit
  const failing: Run = (cmd, args, o) => cmd === 'npm' ? Promise.reject(new Error('ERESOLVE')) : runFile(cmd, args, o);
  const bad = await autoRestart({ checkout: r.checkout, harnessDir: r.harnessDir, running, busy: () => 0, run: failing });
  assert.equal(bad.restart, false);
  assert.match(bad.detail, /npm ci failed.*not restarted/);
  const res = await autoRestart({ checkout: r.checkout, harnessDir: r.harnessDir, running, busy: () => 0, run: ok });
  assert.equal(res.restart, true, res.detail);
  assert.deepEqual(calls, ['ci']);
  const again = await autoRestart({ checkout: r.checkout, harnessDir: r.harnessDir, running, busy: () => 0, run: ok });
  assert.equal(again.restart, true, again.detail);
  assert.deepEqual(calls, ['ci']);
});

test('auto: a checkout moved back, aside, off master or dirty is left alone', async () => {
  const { r, running, head } = movedAhead();
  const at = (running: string) => autoRestart({ checkout: r.checkout, harnessDir: r.harnessDir, running, busy: () => 0 });
  assert.match((await at(head)).detail, /checkout's HEAD/);
  // running code the checkout is behind: moved back for a look
  git(r.checkout, 'reset', '-q', '--hard', running);
  const back = await at(head);
  assert.equal(back.restart, false);
  assert.match(back.detail, /not ahead/);
  // a sibling commit: aside
  commit(r.checkout, 'harness/src.ts', 'c\n', 'aside');
  assert.match((await at(head)).detail, /not ahead/);
  git(r.checkout, 'reset', '-q', '--hard', head);
  writeFileSync(join(r.checkout, 'harness', 'src.ts'), 'dirty\n');
  assert.match((await at(running)).detail, /uncommitted/);
  git(r.checkout, 'checkout', '-q', '--', '.');
  git(r.checkout, 'checkout', '-q', '-b', 'side');
  assert.match((await at(running)).detail, /branch side/);
  // a running sha this checkout lacks: never restarted onto blindly
  git(r.checkout, 'checkout', '-q', 'master');
  assert.equal((await at('abc1234')).restart, false);
});

test('a blocker says its project and why: a task or subagent, a silent turn, a turn in flight', () => {
  const now = 100 * 60_000;
  const min = (m: number) => now - m * 60_000;
  assert.equal(blocking({ project: 'talon', mark: 'working', since: min(50), now,
    running: [{ type: 'local_bash', description: 'poll TestFlight', startedAt: min(47) }] }),
    'talon: background task "poll TestFlight", 47 min');
  assert.equal(blocking({ project: 'talon', mark: 'unknown', now, running: [
    { type: 'Explore', description: 'Find every caller of the old update path in src', startedAt: min(3) },
    { type: 'local_bash', description: 'x', startedAt: min(1) }] }),
    'talon: Explore subagent "Find every caller of the old update pat…", 3 min (+1 more)');
  assert.equal(blocking({ project: 'reins', mark: 'unknown', since: min(12), now, running: [] }), 'reins: turn silent, marked unknown');
  assert.equal(blocking({ project: 'lattice', mark: 'working', since: min(3), now }), 'lattice: turn in flight, 3 min');
  assert.equal(blocking({ project: 'lattice', mark: 'working', since: now - 5_000, now }), 'lattice: turn in flight, <1 min');
  assert.equal(naming([]), '');
  assert.equal(naming(['a: x', 'b: y']), ' (a: x; b: y)');
  assert.equal(naming(['a', 'b', 'c', 'd', 'e']), ' (a; b; c and 2 more)');
  assert.equal(naming([], 'stale'), ' (stale)');
  assert.equal(naming(['a'], 'stale'), ' (stale; a)');
});

test('refusing, forcing and giving up name the sessions that hold the update', async () => {
  const r = repos();
  pushed(r);
  const blockers = () => ['talon: background task "poll TestFlight", 47 min'];
  const refused = await updateHarness('plain', deps(r, { blockers }).d);
  assert.equal(refused.detail, '1 session working (talon: background task "poll TestFlight", 47 min); update with force to stop them');
  const forced = deps(r, { blockers, run: async (c, a, o) => c === 'npm' ? { stdout: '' } : runFile(c, a, o) });
  const res = await updateHarness('force', forced.d);
  assert.equal(res.ok, true, res.detail);
  assert.ok(forced.lines.includes('1 session working (talon: background task "poll TestFlight", 47 min); forced, they end with the restart'),
    forced.lines.join('\n'));
  const r2 = repos();
  pushed(r2);
  const gave = await updateHarness('idle', deps(r2, { blockers: () => ['reins: turn silent, marked unknown'], pollMs: 10, giveUpMs: 50 }).d);
  assert.match(gave.detail, /^gave up after .*: 1 session working \(reins: turn silent, marked unknown\); nothing merged$/);
});

test('when idle: the wait names its holders, said again when they change, not each minute', async () => {
  const r = repos();
  pushed(r);
  let list = ['lattice: turn in flight, 3 min'];
  const waits: string[] = [];
  const p = updateHarness('idle', deps(r, { blockers: () => list, pollMs: 10, onWait: (w: string) => waits.push(w) }).d);
  await sleep(300);
  list = ['lattice: turn in flight, 4 min'];
  await sleep(50);
  assert.deepEqual(waits, ['update ready; waiting for 1 working session (lattice: turn in flight, 3 min)']);
  list = ['lattice: turn in flight, 4 min', 'talon: turn in flight, <1 min'];
  await sleep(50);
  assert.equal(waits.at(-1), 'update ready; waiting for 2 working sessions (lattice: turn in flight, 4 min; talon: turn in flight, <1 min)');
  list = [];
  const res = await p;
  assert.equal(res.ok, true, res.detail);
});

test('auto: a held restart names what holds it', async () => {
  const { r, running } = movedAhead();
  const held = await autoRestart({ checkout: r.checkout, harnessDir: r.harnessDir, running, busy: () => 2,
    blockers: () => ['talon: turn in flight, 2 min', 'shell: idle, would end'] });
  assert.equal(held.restart, false);
  assert.match(held.detail, /; 2 sessions would be lost or interrupted \(talon: turn in flight, 2 min; shell: idle, would end\)$/);
});

test('two updates at once install once: the second finds it done', async () => {
  const r = repos();
  const running = git(r.checkout, 'rev-parse', '--short', 'HEAD');
  commit(r.dev, 'harness/package-lock.json', '{"v":2}\n', 'deps');
  git(r.dev, 'push', '-q', 'origin', 'master');
  let ci = 0, during = 0, most = 0;
  const run: Run = async (cmd, args, o) => {
    if (cmd !== 'npm') return runFile(cmd, args, o);
    if (args[0] === 'ci') { ci++; most = Math.max(most, ++during); await sleep(80); during--; }
    return { stdout: '', stderr: '' };
  };
  // the first merges and installs; the second, a moment behind, finds the
  // checkout current, itself stale, and the install already made
  const first = updateHarness('plain', deps(r, { run, running }).d);
  await sleep(40);
  const second = updateHarness('plain', deps(r, { run, running }).d);
  const [a, b] = await Promise.all([first, second]);
  assert.equal(a.restart, true, a.detail);
  assert.equal(b.restart, true, b.detail);
  assert.equal(ci, 1);
  assert.equal(most, 1);
});

test('the harness takes no second update once one has earned its restart', async () => {
  const r = repos();
  commit(r.dev, 'harness/src.ts', 'b\n', 'three');
  git(r.dev, 'push', '-q', 'origin', 'master');
  const ship = new FakeShip();
  await ship.listen();
  let exited = 0;
  const harness = new Harness(ship.sockPath, [new EchoDriver()],
    { reconnectMs: 50, update: { checkout: r.checkout, harnessDir: r.harnessDir, exit: () => { exited++; }, exitDelayMs: 400 } });
  await harness.start();
  try {
    await sleep(150);
    ship.sendReq('r1', { action: 'start', sid: { controller: '~zod', key: '0v1' }, agentId: UPDATE_AGENT, cwd: '', opts: '{}' });
    await sleep(900);   // merged, done, and waiting out its exit delay... which has passed: exit called
    const evs = () => ship.received.filter((m: any) => 'event' in m).map((m: any) => m.event);
    assert.equal(evs().filter((e: any) => e.type === 'status' && e.sid.key === '0v1').at(-1).status, 'done');
    ship.sendReq('r2', { action: 'start', sid: { controller: '~zod', key: '0v2' }, agentId: UPDATE_AGENT, cwd: '', opts: '{}' });
    await sleep(300);
    const said = JSON.stringify(ship.received.filter((m: any) => JSON.stringify(m).includes('0v2')));
    assert.match(said, /restarting onto an update/);
    assert.equal(evs().some((e: any) => e.type === 'status' && e.sid.key === '0v2' && e.status === 'done'), false);
    assert.equal(exited, 1);
  } finally { await harness.stop(); await ship.close(); }
});

test('a pausing update holds new turns once, from its wait to its restart or its end', async () => {
  for (const [opts, kill, want] of [['{"whenIdle":true,"pause":true}', false, [true]],
    ['{"whenIdle":true,"pause":true}', true, [true, false]], ['{"whenIdle":true}', false, []]] as const) {
    const r = repos();
    pushed(r);
    let working = 2;
    const held: boolean[] = [];
    const s = new UpdateSession(opts, { checkout: r.checkout, harnessDir: r.harnessDir, busy: () => working,
      hold: on => held.push(on), exit: () => {}, exitDelayMs: 10, pollMs: 10 });
    await sleep(500);
    working = 1;   // the wait is worded anew
    await sleep(50);
    if (kill) s.kill(); else working = 0;
    await sleep(200);
    assert.deepEqual(held, want);
  }
});
