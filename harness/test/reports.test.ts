import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, mkdirSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { execFileSync } from 'node:child_process';
import { machineReport, parseGitStatus, scanProjects } from '../src/reports.js';

test('machineReport reads MemAvailable and scales load', () => {
  const meminfo = 'MemTotal: 32000000 kB\nMemFree: 1000 kB\nMemAvailable: 16000000 kB\n';
  const r = machineReport(['work'], 2, () => meminfo);
  assert.equal(r.memTotalMb, 31250);
  assert.equal(r.memFreeMb, 15625);
  assert.ok(Number.isInteger(r.load1) && r.load1 >= 0);
  assert.equal(r.liveSessions, 2);
  assert.deepEqual(r.accounts, ['work']);
});

test('parseGitStatus: branch, ahead/behind, dirty', () => {
  const out = '# branch.oid abc\n# branch.head main\n# branch.upstream origin/main\n# branch.ab +3 -2\n1 .M N... 100644 100644 100644 a b file.ts\n';
  assert.deepEqual(parseGitStatus(out), { branch: 'main', dirty: true, ahead: 3, behind: 2 });
  assert.deepEqual(parseGitStatus('# branch.head dev\n'), { branch: 'dev', dirty: false, ahead: 0, behind: 0 });
});

function gitInit(dir: string) {
  mkdirSync(dir, { recursive: true });
  execFileSync('git', ['init', '-q', '-b', 'main', dir]);
}

test('names projects by root basename', async () => {
  const base = mkdtempSync(join(tmpdir(), 'reins-roots-'));
  gitInit(join(base, 'personal', 'x'));
  gitInit(join(base, 'groundwire', 'x'));
  gitInit(join(base, 'groundwire', 'nest', 'deep'));
  writeFileSync(join(base, 'personal', 'x', 'f'), 'dirty');
  const ps = await scanProjects([join(base, 'personal'), join(base, 'groundwire'), join(base, 'missing')]);
  const names = ps.map(p => p.name).sort();
  assert.deepEqual(names, ['groundwire/nest/deep', 'groundwire/x', 'personal/x']);
  assert.equal(ps.find(p => p.name === 'personal/x')!.dirty, true);
});

test('a root that is itself a git repo still yields the repos inside it', async () => {
  const base = mkdtempSync(join(tmpdir(), 'reins-roots-'));
  gitInit(join(base, 'personal'));
  gitInit(join(base, 'personal', 'a'));
  gitInit(join(base, 'personal', 'b'));
  const ps = await scanProjects([join(base, 'personal')]);
  assert.deepEqual(ps.map(p => p.name).sort(), ['personal/a', 'personal/b']);
});

test('projects report the HEAD commit time as lastCommit, 0 without commits', async () => {
  const base = mkdtempSync(join(tmpdir(), 'reins-roots-'));
  const repo = join(base, 'personal', 'c');
  gitInit(repo);
  gitInit(join(base, 'personal', 'empty'));
  writeFileSync(join(repo, 'f'), 'x');
  const env = { ...process.env, GIT_AUTHOR_DATE: '@1700000000 +0000', GIT_COMMITTER_DATE: '@1700000000 +0000',
    GIT_AUTHOR_NAME: 't', GIT_AUTHOR_EMAIL: 't@t', GIT_COMMITTER_NAME: 't', GIT_COMMITTER_EMAIL: 't@t' };
  execFileSync('git', ['-C', repo, 'add', 'f'], { env });
  execFileSync('git', ['-C', repo, 'commit', '-q', '-m', 'one'], { env });
  const ps = await scanProjects([join(base, 'personal')]);
  assert.equal(ps.find(p => p.name === 'personal/c')!.lastCommit, 1700000000);
  assert.equal(ps.find(p => p.name === 'personal/empty')!.lastCommit, 0);
});

test('a linked worktree is not listed as a project; a submodule-style .git file elsewhere still is', async () => {
  const { mkdtempSync, mkdirSync, writeFileSync } = await import('node:fs');
  const { tmpdir } = await import('node:os');
  const { join } = await import('node:path');
  const { execFileSync } = await import('node:child_process');
  const root = mkdtempSync(join(tmpdir(), 'reins-wtscan-'));
  const env = { ...process.env, GIT_AUTHOR_NAME: 't', GIT_AUTHOR_EMAIL: 't@t', GIT_COMMITTER_NAME: 't', GIT_COMMITTER_EMAIL: 't@t' };
  const main = join(root, 'lattice');
  execFileSync('git', ['init', '-q', '-b', 'master', main]);
  writeFileSync(join(main, 'a'), '1\n');
  execFileSync('git', ['-C', main, 'add', '.'], { env });
  execFileSync('git', ['-C', main, 'commit', '-q', '-m', 'one'], { env });
  execFileSync('git', ['-C', main, 'worktree', 'add', '-q', '-b', 'rel', join(root, 'lattice-rel74')], { env });
  // a .git file that points somewhere else (a submodule's) is still a repo
  mkdirSync(join(root, 'sub'));
  writeFileSync(join(root, 'sub', '.git'), 'gitdir: ../lattice/.git/modules/sub\n');
  const names = (await scanProjects([root])).map(p => p.name.split('/').pop()).sort();
  assert.deepEqual(names, ['lattice', 'sub']);
});
