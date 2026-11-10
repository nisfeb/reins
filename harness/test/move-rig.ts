// Two machines and the git remote between them, for the session move tests.
import { chmodSync, mkdirSync, mkdtempSync, realpathSync, rmSync, symlinkSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { execFileSync } from 'node:child_process';
import { carry, workState, type PrepareDeps, type Work } from '../src/move-work.js';
import type { Run } from '../src/reports.js';

export const git = (dir: string, ...args: string[]) => execFileSync('git', ['-C', dir, ...args], { encoding: 'utf8', stdio: ['ignore', 'pipe', 'pipe'] }).trim();
export const KEY = '0v3.abcde.fghij', TEMP = 'reins/move/0v3abcdefghij', TAG = '3abcdefg';

// Two machines and the remote between them: A holds the project under its
// root "personal", B has two roots and no checkout yet. The harness's own
// checkout has no remote.
export function rig() {
  const base = realpathSync(mkdtempSync(join(tmpdir(), 'reins-move-')));
  const remote = join(base, 'remote.git');
  execFileSync('git', ['init', '-q', '--bare', '-b', 'master', remote]);
  const src = join(base, 'a', 'personal', 'proj');
  mkdirSync(join(base, 'a', 'personal'), { recursive: true });
  execFileSync('git', ['clone', '-q', remote, src], { stdio: 'ignore' });
  mkdirSync(join(src, 'sub'));
  writeFileSync(join(src, 'a.txt'), 'one\n');
  writeFileSync(join(src, 'sub', 'keep'), 'x\n');
  writeFileSync(join(src, 'run.sh'), '#!/bin/sh\n');
  writeFileSync(join(src, 'gone.txt'), 'soon gone\n');
  writeFileSync(join(src, 'with space.txt'), 'spaced\n');
  writeFileSync(join(src, '.gitignore'), 'ignored.log\nbuild/\n');
  git(src, 'add', '.'); git(src, 'commit', '-q', '-m', 'first'); git(src, 'push', '-q', '-u', 'origin', 'master');
  const harnessDir = join(base, 'harness');
  execFileSync('git', ['init', '-q', harnessDir]);
  const roots = [join(base, 'b', 'other'), join(base, 'b', 'personal')];
  for (const r of roots) mkdirSync(r, { recursive: true });
  const d: { allow: string[] | null; harnessDir: string; run?: Run } = { allow: null, harnessDir };
  const pd: PrepareDeps = { ...d, roots, hosts: [], busy: () => [] };
  return { base, remote, src, roots, harnessDir, d, pd, dst: join(roots[1], 'proj') };
}

// every kind of uncommitted change, a stash and an ignored file
export function dirty(src: string) {
  writeFileSync(join(src, 'a.txt'), 'stashed\n'); git(src, "stash", "-q");
  writeFileSync(join(src, 'a.txt'), 'one\ntwo\n');
  writeFileSync(join(src, 'staged.txt'), 'staged\n'); git(src, 'add', 'staged.txt');
  writeFileSync(join(src, 'new file.txt'), 'untracked, with a space\n');
  mkdirSync(join(src, 'sub', 'deep')); writeFileSync(join(src, 'sub', 'deep', 'u.txt'), 'deep\n');
  writeFileSync(join(src, 'with space.txt'), 'spaced out\n');
  rmSync(join(src, 'gone.txt'));
  chmodSync(join(src, 'run.sh'), 0o755);
  symlinkSync('a.txt', join(src, 'link'));
  writeFileSync(join(src, 'ignored.log'), 'never carried\n');
  mkdirSync(join(src, 'build')); writeFileSync(join(src, 'build', 'out'), 'never carried\n');
}

export async function carried(r: ReturnType<typeof rig>, key = KEY): Promise<Work> {
  const st = await workState(r.d, r.src, r.d);
  const c = await carry(r.d, st, key);
  return { url: st.url, branch: st.branch, head: st.head, tree: c.tree, root: 'personal', rel: 'proj', prefix: st.prefix, key, ...(c.temp ? { temp: c.temp } : {}) };
}
