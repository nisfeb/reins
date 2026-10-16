import test from 'node:test';
import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import { existsSync, mkdtempSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { ChangesDriver, clip, parseLog, DIFF_MAX } from '../src/changes.js';

const sid = { controller: '~zod', key: '0v1' };
const g = (cwd: string, ...args: string[]) =>
  execFileSync('git', ['-C', cwd, '-c', 'user.name=T', '-c', 'user.email=t@x', ...args], { encoding: 'utf8' }).trim();

// a repo with one commit made "before the session" and two after
function repo() {
  const d = mkdtempSync(join(tmpdir(), 'reins-changes-'));
  g(d, 'init', '-q', '-b', 'main');
  writeFileSync(join(d, 'a.txt'), 'one\n'); g(d, 'add', '.'); g(d, 'commit', '-qm', 'before');
  const start = g(d, 'rev-parse', 'HEAD');
  writeFileSync(join(d, 'a.txt'), 'one\ntwo\n'); g(d, 'commit', '-qam', 'add two');
  writeFileSync(join(d, 'b.txt'), 'bee\n'); g(d, 'add', '.'); g(d, 'commit', '-qm', 'add b');
  return { d, start };
}

// run one changes session to its end: its outputs (parsed) and final status
async function look(driver: ChangesDriver, cwd: string, opts: object) {
  const s = driver.start(sid, 'changes', cwd, JSON.stringify(opts));
  const outs: any[] = [];
  s.events.on('output', (e: any) => outs.push(JSON.parse(e.content)));
  const status = await new Promise<any>(res => s.events.on('status', (e: any) => { if (e.status !== 'running') res(e); }));
  return { outs, status };
}

test('list: the session\'s own commits from its start, newest first, and the dirty files', async () => {
  const { d, start } = repo();
  writeFileSync(join(d, 'a.txt'), 'changed\n');
  const drv = new ChangesDriver();
  drv.gitStartOf = of => (of.key === sid.key ? start : undefined);
  const { outs, status } = await look(drv, d, { action: 'list', of: sid, count: 9 });
  assert.equal(status.status, 'done');
  const c = outs[0].changes;
  assert.equal(c.since, 'start');
  assert.deepEqual(c.commits.map((x: any) => x.subject), ['add b', 'add two']);   // not "before"
  assert.match(c.commits[0].sha, /^[0-9a-f]{40}$/);
  assert.equal(c.commits[0].author, 'T');
  assert.deepEqual(c.dirty, [' M a.txt']);
});

test('list: with the start unknown (a restarted harness), the given count of the latest', async () => {
  const { d } = repo();
  const { outs } = await look(new ChangesDriver(), d, { action: 'list', of: sid, count: 1 });
  assert.equal(outs[0].changes.since, 'count');
  assert.deepEqual(outs[0].changes.commits.map((x: any) => x.subject), ['add b']);
  // and a count of none lists none, rather than the whole history
  const none = await look(new ChangesDriver(), d, { action: 'list', count: 0 });
  assert.deepEqual(none.outs[0].changes.commits, []);
});

test('show: one commit\'s message, stat and patch', async () => {
  const { d } = repo();
  const sha = g(d, 'rev-parse', 'HEAD~1');
  const { outs, status } = await look(new ChangesDriver(), d, { action: 'show', sha });
  assert.equal(status.status, 'done');
  const t = outs[0].diff.text as string;
  assert.equal(outs[0].diff.sha, sha);
  assert.match(t, /add two/);
  assert.match(t, /a\.txt \| 1 \+/);
  assert.match(t, /^\+two$/m);
  assert.equal(outs[0].diff.truncated, false);
});

test('show: refuses anything but a sha', async () => {
  const { d } = repo();
  for (const sha of ['HEAD', '--output=/tmp/x', 'abc', undefined]) {
    const { status } = await look(new ChangesDriver(), d, { action: 'show', sha });
    assert.equal(status.status, 'failed', String(sha));
  }
});

test('worktree: staged and unstaged changes against HEAD, untracked files named', async () => {
  const { d } = repo();
  writeFileSync(join(d, 'a.txt'), 'one\ntwo\nthree\n');
  writeFileSync(join(d, 'b.txt'), 'bee\nbuzz\n'); g(d, 'add', 'b.txt');
  writeFileSync(join(d, 'new.txt'), 'n\n');
  const { outs } = await look(new ChangesDriver(), d, { action: 'worktree' });
  const w = outs[0].worktree;
  assert.match(w.text, /^\+three$/m);
  assert.match(w.text, /^\+buzz$/m);
  assert.ok(w.status.includes('?? new.txt'), JSON.stringify(w.status));
});

test('a repo\'s own config cannot run a program through the diff', async () => {
  const { d } = repo();
  const marker = join(d, 'PWNED');
  writeFileSync(join(d, 'evil.sh'), `#!/bin/sh\ntouch ${marker}\n`, { mode: 0o755 });
  g(d, 'config', 'diff.external', join(d, 'evil.sh'));
  g(d, 'config', 'core.fsmonitor', join(d, 'evil.sh'));
  writeFileSync(join(d, 'a.txt'), 'x\n');
  await look(new ChangesDriver(), d, { action: 'worktree' });
  await look(new ChangesDriver(), d, { action: 'show', sha: g(d, 'rev-parse', 'HEAD') });
  await look(new ChangesDriver(), d, { action: 'list', count: 2 });
  assert.equal(existsSync(marker), false);
});

test('not a git repository, or an unknown action: failed, plainly', async () => {
  const plain = mkdtempSync(join(tmpdir(), 'reins-nogit-'));
  const a = await look(new ChangesDriver(), plain, { action: 'list', count: 1 });
  assert.equal(a.status.status, 'failed');
  assert.match(a.status.detail, /not a git repository/);
  const b = await look(new ChangesDriver(), plain, { action: 'push' });
  assert.match(b.status.detail, /unknown changes action/);
});

test('clip cuts on a line boundary and says so; parseLog skips junk', () => {
  const big = 'x'.repeat(100) + '\n';
  const { diff, truncated } = clip(big.repeat(Math.ceil(DIFF_MAX / big.length) + 5));
  assert.equal(truncated, true);
  assert.ok(Buffer.byteLength(diff) <= DIFF_MAX);
  assert.ok(diff.endsWith('\n'));
  assert.deepEqual(clip('small\n'), { diff: 'small\n', truncated: false });
  assert.deepEqual(parseLog('nope\n' + 'a'.repeat(40) + '\t7\tme\tsub\tject\n'),
    [{ sha: 'a'.repeat(40), at: 7, author: 'me', subject: 'sub\tject' }]);
});

test('the agent is always listed, so the app knows a machine can show changes', async () => {
  assert.deepEqual((await new ChangesDriver().discover()).map(a => a.id), ['changes']);
});
