import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, writeFileSync, readFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { execFileSync } from 'node:child_process';
import { setTimeout as sleep } from 'node:timers/promises';
import { PROTOCOL, packageVersion, releaseVersion, checkoutSha, harnessVersion, stampCheckout, HARNESS_DIR } from '../src/version.js';
import { ChangesDriver } from '../src/changes.js';
import { mkdirSync } from 'node:fs';
import { FakeShip } from './fake-ship.js';
import { Harness } from '../src/harness.js';
import { EchoDriver } from '../src/drivers/echo.js';

const gitEnv = { ...process.env, GIT_AUTHOR_NAME: 't', GIT_AUTHOR_EMAIL: 't@t', GIT_COMMITTER_NAME: 't', GIT_COMMITTER_EMAIL: 't@t' };

test('packageVersion reads package.json; "" when unreadable', () => {
  const dir = mkdtempSync(join(tmpdir(), 'reins-ver-'));
  writeFileSync(join(dir, 'package.json'), JSON.stringify({ name: 'x', version: '1.2.3' }));
  assert.equal(packageVersion(dir), '1.2.3');
  assert.equal(packageVersion(join(dir, 'missing')), '');
});

test('checkoutSha is the short HEAD sha; "" outside a repo', async () => {
  const dir = mkdtempSync(join(tmpdir(), 'reins-ver-'));
  assert.equal(await checkoutSha(dir), '');
  execFileSync('git', ['init', '-q', dir]);
  writeFileSync(join(dir, 'f'), 'x');
  execFileSync('git', ['-C', dir, 'add', 'f'], { env: gitEnv });
  execFileSync('git', ['-C', dir, 'commit', '-q', '-m', 'one'], { env: gitEnv });
  const want = execFileSync('git', ['-C', dir, 'rev-parse', '--short', 'HEAD'], { encoding: 'utf8' }).trim();
  assert.equal(await checkoutSha(dir), want);
});

test('harnessVersion carries the protocol the desk must speak', async () => {
  const v = await harnessVersion();
  assert.equal(v.protocol, PROTOCOL);
  // the release, as the client's gradle.properties names it
  const props = readFileSync(join(HARNESS_DIR, '..', 'client', 'gradle.properties'), 'utf8');
  assert.equal(v.version, /^reins\.versionName=(.+)$/m.exec(props)![1]);
  assert.equal(typeof v.sha, 'string');
});

test('the desk and the harness agree on the protocol number', () => {
  const lib = readFileSync(join(HARNESS_DIR, '..', 'desk', 'lib', 'reins.hoon'), 'utf8');
  const m = lib.match(/\+\+  protocol  (\d+)/);
  assert.ok(m, 'desk/lib/reins.hoon has ++protocol');
  assert.equal(Number(m![1]), PROTOCOL);
});

test('hello reports the harness version', async () => {
  const ship = new FakeShip();
  await ship.listen();
  const harness = new Harness(ship.sockPath, [new EchoDriver()], { reconnectMs: 50 });
  await harness.start();
  await sleep(150);
  const hello: any = ship.received.filter((m: any) => 'event' in m).map((m: any) => m.event).find((e: any) => e.type === 'hello');
  assert.deepEqual(hello.harness, await harnessVersion());
  await harness.stop(); await ship.close();
});

test('the version is the release in client/gradle.properties, else package.json', async () => {
  const repo = mkdtempSync(join(tmpdir(), 'reins-ver-'));
  const dir = join(repo, 'harness');
  mkdirSync(dir); mkdirSync(join(repo, 'client'));
  writeFileSync(join(dir, 'package.json'), JSON.stringify({ name: 'x', version: '0.1.0' }));
  assert.equal(releaseVersion(dir), '');
  assert.equal((await harnessVersion(dir)).version, '0.1.0');
  writeFileSync(join(repo, 'client', 'gradle.properties'), 'reins.versionCode=65\nreins.versionName=0.2.53\nother=1\n');
  assert.equal(releaseVersion(dir), '0.2.53');
  assert.equal((await harnessVersion(dir)).version, '0.2.53');
});

test('stampCheckout puts running and checkout in the changes meta, keeping its keys', () => {
  const agents = [
    { id: 'echo', type: 'echo', name: 'Echo', meta: '{}' },
    { id: 'changes', type: 'changes', name: 'Session changes', meta: '{"other":1}' },
  ];
  const out = stampCheckout(agents, '3678efb', 'd78c7f3');
  assert.deepEqual(out[0], agents[0]);
  assert.deepEqual(JSON.parse(out[1].meta), { other: 1, harness: { running: '3678efb', checkout: 'd78c7f3' } });
  // a meta that is not an object is replaced
  const bad = stampCheckout([{ ...agents[1], meta: 'nope' }], 'a', 'b');
  assert.deepEqual(JSON.parse(bad[0].meta), { harness: { running: 'a', checkout: 'b' } });
});

test('a checkout that moves under the running harness goes out in the inventory, once', async () => {
  const ship = new FakeShip();
  await ship.listen();
  let head = '';
  const harness = new Harness(ship.sockPath, [new EchoDriver(), new ChangesDriver()],
    { reconnectMs: 50, headOf: async () => head });
  await harness.start();
  try {
  await sleep(150);
  const evs = () => ship.received.filter((m: any) => 'event' in m).map((m: any) => m.event);
  const carried = (agents: any[]) => JSON.parse(agents.find((a: any) => a.id === 'changes').meta).harness;
  const running = (await harnessVersion()).sha;
  const hello: any = evs().find((e: any) => e.type === 'hello');
  // no head read: the checkout is taken to be the running commit
  assert.deepEqual(carried(hello.agents), { running, checkout: running });
  head = 'feed123';
  await harness.checkHead();
  await sleep(50);
  const invs = () => evs().filter((e: any) => e.type === 'inventory');
  assert.equal(invs().length, 1);
  assert.deepEqual(carried(invs()[0].agents), { running, checkout: 'feed123' });
  await harness.checkHead();   // unmoved: nothing sent
  head = '';                    // unreadable: nothing sent
  await harness.checkHead();
  await sleep(50);
  assert.equal(invs().length, 1);
  } finally { await harness.stop(); await ship.close(); }
});

test('a checkout that stays a tick ahead of the running code restarts the harness once nothing would be lost', async () => {
  const ship = new FakeShip();
  await ship.listen();
  let head = '';
  const harnessDir = mkdtempSync(join(tmpdir(), 'reins-ver-'));
  mkdirSync(join(harnessDir, 'node_modules'));
  // git as a clean master checkout at feed123, ahead of whatever runs
  const calls: string[][] = [];
  const run = async (cmd: string, args: string[]) => {
    calls.push(args);
    if (args.includes('config')) throw Object.assign(new Error('none'), { code: 1 });
    if (args.includes('symbolic-ref')) return { stdout: 'master\n', stderr: '' };
    if (args.includes('rev-parse')) return { stdout: 'feed1230000000000000000000000000000000000\n', stderr: '' };
    return { stdout: '', stderr: '' };
  };
  let exits = 0;
  const harness = new Harness(ship.sockPath, [new EchoDriver(), new ChangesDriver()],
    { reconnectMs: 50, headOf: async () => head, update: { checkout: '/co', harnessDir, run },
      restarts: { exit: () => { exits++; } } });
  await harness.start();
  try {
  await sleep(150);
  await harness.checkHead();   // unreadable: nothing
  head = 'feed123';
  await harness.checkHead();   // moved this tick: reported, not yet restarted
  assert.equal(exits, 0);
  assert.equal(calls.length, 0);
  // an open echo session would be ended for good: held
  ship.sendReq('r0', { action: 'start', sid: { controller: '~zod', key: '0v1' }, agentId: 'echo', cwd: '/tmp', opts: '{}' });
  await sleep(100);
  await harness.checkHead();
  assert.equal(exits, 0);
  assert.ok(calls.some(a => a.includes('merge-base')));
  assert.ok(!calls.some(a => a.includes('fetch') || a.includes('merge')));
  ship.sendReq('r1', { action: 'kill', sid: { controller: '~zod', key: '0v1' } });
  await sleep(100);
  await harness.checkHead();
  assert.equal(exits, 1);
  await harness.checkHead();   // once only
  assert.equal(exits, 1);
  } finally { await harness.stop(); await ship.close(); }
});

test('restarts stay off unless turned on', async () => {
  const ship = new FakeShip();
  await ship.listen();
  let ran = 0;
  const harness = new Harness(ship.sockPath, [new EchoDriver()],
    { reconnectMs: 50, headOf: async () => 'feed123', update: { run: async () => { ran++; throw new Error('git ran'); } } });
  await harness.start();
  try {
    await sleep(100);
    await harness.checkHead();
    await harness.checkHead();
    assert.equal(ran, 0);
  } finally { await harness.stop(); await ship.close(); }
});
