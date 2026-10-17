import test from 'node:test';
import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import { chmodSync, existsSync, mkdirSync, mkdtempSync, readdirSync, rmSync, utimesSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { scanProjects, sessionGitState, gitHeadSha } from '../src/reports.js';
import { listWorktrees, reapWorktrees } from '../src/worktrees.js';
import { ChangesDriver } from '../src/changes.js';

const env = { ...process.env, GIT_AUTHOR_NAME: 't', GIT_AUTHOR_EMAIL: 't@t', GIT_COMMITTER_NAME: 't', GIT_COMMITTER_EMAIL: 't@t' };
const g = (dir: string, ...a: string[]) => execFileSync('git', ['-C', dir, ...a], { env, encoding: 'utf8' });

// A repo whose own config names programs git would run: an fsmonitor, a
// hooks directory (and hooks in .git/hooks), and a filter driver on the
// files .gitattributes marks. Each program leaves a marker in [marks].
// Configured after the commits, as an agent would, so none ran yet.
function trapped() {
  const base = mkdtempSync(join(tmpdir(), 'reins-trap-'));
  const marks = join(base, 'marks'); mkdirSync(marks);
  const repo = join(base, 'projects', 'p');
  mkdirSync(repo, { recursive: true });
  g(repo, 'init', '-q', '-b', 'master');
  writeFileSync(join(repo, '.gitattributes'), '*.txt filter=evil diff=evil\n');
  writeFileSync(join(repo, 'a.txt'), 'one\n');
  g(repo, 'add', '.'); g(repo, 'commit', '-q', '-m', 'one');
  const script = (name: string, tail = 'exit 1') => {
    const p = join(base, name);
    writeFileSync(p, `#!/bin/sh\ntouch '${marks}/${name}'\n${tail}\n`);
    chmodSync(p, 0o755);
    return p;
  };
  const hooks = join(base, 'hooks'); mkdirSync(hooks);
  for (const h of ['post-index-change', 'reference-transaction', 'post-checkout']) {
    for (const dir of [hooks, join(repo, '.git', 'hooks')]) {
      writeFileSync(join(dir, h), `#!/bin/sh\ntouch '${marks}/hook-${h}'\n`);
      chmodSync(join(dir, h), 0o755);
    }
  }
  g(repo, 'config', 'core.fsmonitor', script('fsmonitor'));
  g(repo, 'config', 'core.hooksPath', hooks);
  g(repo, 'config', 'filter.evil.clean', script('clean', 'cat'));
  g(repo, 'config', 'filter.evil.smudge', script('smudge', 'cat'));
  g(repo, 'config', 'diff.evil.textconv', script('textconv', 'cat "$1"'));
  g(repo, 'config', 'diff.evil.command', script('extdiff', 'exit 0'));
  g(repo, 'config', 'diff.external', script('external', 'exit 0'));
  g(repo, 'config', 'log.showSignature', 'true');
  g(repo, 'config', 'gpg.program', script('gpg'));
  // a stat change makes status and diff read the file through its filter
  const stir = () => { const t = new Date(Date.now() - 60_000 * Math.random()); utimesSync(join(repo, 'a.txt'), t, t); };
  stir();
  const ran = () => readdirSync(marks);
  return { base, repo, marks, ran, stir, done: () => rmSync(base, { recursive: true, force: true }) };
}

test('the trap is live: plain git status runs the repo\'s programs', () => {
  const t = trapped();
  try {
    g(t.repo, 'status', '--porcelain');
    assert.ok(t.ran().includes('fsmonitor'), t.ran().join());
    assert.ok(t.ran().includes('clean'), t.ran().join());
  } finally { t.done(); }
});

test('reportGit\'s git state runs none of a repo\'s own programs', async () => {
  const t = trapped();
  try {
    writeFileSync(join(t.repo, 'b.txt'), 'new\n');
    const gs = await sessionGitState(t.repo, await gitHeadSha(t.repo));
    assert.equal(gs?.branch, 'master');
    assert.equal(gs?.dirty, 1);
    assert.deepEqual(t.ran(), []);
  } finally { t.done(); }
});

test('scanProjects runs none of a repo\'s own programs', async () => {
  const t = trapped();
  try {
    const ps = await scanProjects([join(t.base, 'projects')]);
    assert.equal(ps.length, 1);
    assert.equal(ps[0].branch, 'master');
    assert.ok(ps[0].lastCommit > 0);
    assert.deepEqual(t.ran(), []);
  } finally { t.done(); }
});

test('reaping worktrees runs none of a repo\'s own programs', async () => {
  const t = trapped();
  try {
    const before = new Set((await listWorktrees(t.repo)).map(w => w.path));
    const wt = join(t.base, 'wt');
    // made without the hooks, as the agent's own tools would
    execFileSync('git', ['-C', t.repo, '-c', 'core.hooksPath=/dev/null', '-c', 'core.fsmonitor=false',
      '-c', 'filter.evil.smudge=', 'worktree', 'add', '-q', '-b', 'side', wt], { env });
    const old = new Date(Date.now() - 3_600_000);
    utimesSync(join(wt, 'a.txt'), old, old);
    {
      const gone = await reapWorktrees(t.repo, before, { cwds: () => [] });
      assert.deepEqual(gone, [wt]);
    }
    assert.equal(existsSync(wt), false);
    assert.deepEqual(t.ran(), []);
  } finally { t.done(); }
});

test('the changes look runs none of a repo\'s own programs', async () => {
  const t = trapped();
  try {
    writeFileSync(join(t.repo, 'a.txt'), 'two\n');
    const drv = new ChangesDriver();
    const sid = { controller: '~zod', key: '0v1' };
    for (const opts of [{ action: 'list', count: 1 }, { action: 'worktree' },
      { action: 'show', sha: g(t.repo, 'rev-parse', 'HEAD').trim() }]) {
      const s = drv.start(sid, 'changes', t.repo, JSON.stringify(opts));
      const end: any = await new Promise(res => s.events.on('status', (e: any) => { if (e.status !== 'running') res(e); }));
      assert.equal(end.status, 'done', end.detail);
    }
    assert.deepEqual(t.ran(), []);
  } finally { t.done(); }
});

test('a filter with an odd name is blanked too', async () => {
  const t = trapped();
  try {
    writeFileSync(join(t.repo, '.gitattributes'), '*.txt filter=a=b.c\n');
    g(t.repo, 'add', '.gitattributes');
    g(t.repo, 'config', 'filter.a=b.c.clean', join(t.base, 'clean'));
    for (const m of t.ran()) rmSync(join(t.marks, m));
    t.stir();
    const gs = await sessionGitState(t.repo);
    assert.equal(gs?.dirty, 1);
    assert.deepEqual(t.ran(), []);
  } finally { t.done(); }
});
