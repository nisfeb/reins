import test from 'node:test';
import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import { mkdtempSync, writeFileSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { sessionGitState } from '../src/reports.js';

// a throwaway git repo under the test tmp dir; returns its path and HEAD sha
function makeRepo(): { dir: string; head: () => string } {
  const dir = mkdtempSync(join(tmpdir(), 'reins-git-'));
  const g = (...args: string[]) => execFileSync('git', ['-C', dir, ...args], { encoding: 'utf8' }).trim();
  g('init', '-q', '-b', 'main');
  g('config', 'user.email', 'test@example.com');
  g('config', 'user.name', 'test');
  writeFileSync(join(dir, 'a.txt'), 'one\n');
  g('add', '.');
  g('commit', '-q', '-m', 'first');
  return { dir, head: () => g('rev-parse', 'HEAD') };
}

test('sessionGitState reports branch, a clean tree, and no session commits', async () => {
  const { dir } = makeRepo();
  try {
    const gs = await sessionGitState(dir);
    assert.ok(gs);
    assert.equal(gs.branch, 'main');
    assert.equal(gs.dirty, 0);
    assert.equal(gs.ahead, 0);
    assert.equal(gs.behind, 0);
    assert.equal(gs.commits, 0);
  } finally { rmSync(dir, { recursive: true, force: true }); }
});

test('sessionGitState counts dirty files and commits made since the start sha', async () => {
  const { dir, head } = makeRepo();
  try {
    const start = head();
    const g = (...a: string[]) => execFileSync('git', ['-C', dir, ...a], { encoding: 'utf8' });
    // one new untracked file and one modification: two dirty entries
    writeFileSync(join(dir, 'a.txt'), 'changed\n');
    writeFileSync(join(dir, 'b.txt'), 'new\n');
    // two commits on top of the start sha
    g('add', '.'); g('commit', '-q', '-m', 'second');
    writeFileSync(join(dir, 'c.txt'), 'another\n');
    g('add', '.'); g('commit', '-q', '-m', 'third');
    // and leave the tree dirty again
    writeFileSync(join(dir, 'd.txt'), 'dirty\n');
    const gs = await sessionGitState(dir, start);
    assert.ok(gs);
    assert.equal(gs.branch, 'main');
    assert.equal(gs.commits, 2, 'two commits since the start sha');
    assert.equal(gs.dirty, 1, 'one untracked file dirties the tree');
  } finally { rmSync(dir, { recursive: true, force: true }); }
});

test('sessionGitState tolerates no upstream (ahead/behind zero)', async () => {
  const { dir } = makeRepo();
  try {
    const gs = await sessionGitState(dir);
    assert.ok(gs);
    assert.equal(gs.ahead, 0);
    assert.equal(gs.behind, 0);
  } finally { rmSync(dir, { recursive: true, force: true }); }
});

test('sessionGitState reports ahead/behind against an upstream', async () => {
  const remote = mkdtempSync(join(tmpdir(), 'reins-git-remote-'));
  const { dir } = makeRepo();
  try {
    const g = (...a: string[]) => execFileSync('git', ['-C', dir, ...a], { encoding: 'utf8' }).trim();
    execFileSync('git', ['-C', remote, 'init', '-q', '--bare']);
    g('remote', 'add', 'origin', remote);
    g('push', '-q', '-u', 'origin', 'main');
    // one local commit ahead of the pushed upstream
    writeFileSync(join(dir, 'ahead.txt'), 'x\n');
    g('add', '.'); g('commit', '-q', '-m', 'ahead');
    const gs = await sessionGitState(dir);
    assert.ok(gs);
    assert.equal(gs.ahead, 1);
    assert.equal(gs.behind, 0);
  } finally {
    rmSync(dir, { recursive: true, force: true });
    rmSync(remote, { recursive: true, force: true });
  }
});

test('sessionGitState returns null for a non-git cwd', async () => {
  const dir = mkdtempSync(join(tmpdir(), 'reins-nogit-'));
  try {
    assert.equal(await sessionGitState(dir), null);
  } finally { rmSync(dir, { recursive: true, force: true }); }
});
