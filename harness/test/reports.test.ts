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
