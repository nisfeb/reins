import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, writeFileSync, readFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { execFileSync } from 'node:child_process';
import { setTimeout as sleep } from 'node:timers/promises';
import { PROTOCOL, packageVersion, releaseVersion, checkoutSha, harnessVersion, HARNESS_DIR } from '../src/version.js';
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
