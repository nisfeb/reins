// Runs the test suite with TMPDIR pointed at one directory made for this
// run, and removes it after, so the temp dirs tests make never outlive it.
// Arguments are test files; none means every test/*.test.ts.
//
// A hang fails the run instead of running forever: each test has
// REINS_TEST_TIMEOUT_MS (default 60 s), and the whole run
// REINS_TEST_RUN_MS (default 5 min), after which every process of the run
// (the test files and anything they started) is killed and the files
// still running are named. A file whose tests pass but that leaves a child
// or a handle behind never exits, so it is caught here too.
import { spawn } from 'node:child_process';
import { mkdtempSync, readdirSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';

const PER_TEST_MS = Number(process.env.REINS_TEST_TIMEOUT_MS) || 60_000;
const RUN_MS = Number(process.env.REINS_TEST_RUN_MS) || 5 * 60_000;

const files = process.argv.slice(2);
const tests = files.length ? files
  : readdirSync('test').filter(f => f.endsWith('.test.ts')).sort().map(f => join('test', f));
const root = mkdtempSync(join(tmpdir(), 'reins-test-'));

// git in the tests reads none of this machine's config: a global
// core.hooksPath (a commit-lint hook, say) would refuse the fixtures'
// one-word commit messages. An empty global config, no system one, and
// an identity for the fixture commits.
const gitConfig = join(root, 'gitconfig');
writeFileSync(gitConfig, '[user]\n\tname = reins test\n\temail = test@reins.invalid\n[init]\n\tdefaultBranch = master\n');
const GIT_ENV = { GIT_CONFIG_GLOBAL: gitConfig, GIT_CONFIG_NOSYSTEM: '1' };

// the test files the processes descended from [pid] are running
function running(pid) {
  const parent = new Map();
  let pids = [];
  try { pids = readdirSync('/proc').filter(p => /^\d+$/.test(p)); } catch { return []; }
  for (const p of pids) {
    try {
      const stat = readFileSync(`/proc/${p}/stat`, 'utf8');
      parent.set(Number(p), Number(stat.slice(stat.lastIndexOf(')') + 2).split(' ')[1]));
    } catch { /* gone */ }
  }
  const under = p => { for (let q = p; q > 1; q = parent.get(q) ?? 0) if (q === pid) return true; return false; };
  const out = new Set();
  for (const p of parent.keys()) {
    if (p === pid || !under(p)) continue;
    try {
      for (const a of readFileSync(`/proc/${p}/cmdline`, 'utf8').split('\0')) if (a.endsWith('.test.ts')) out.add(a);
    } catch { /* gone */ }
  }
  return [...out];
}

// its own process group, so a timeout kills everything it started
const child = spawn(process.execPath, ['--import', 'tsx', '--test', `--test-timeout=${PER_TEST_MS}`, ...tests],
  { stdio: 'inherit', env: { ...process.env, TMPDIR: root, ...GIT_ENV }, detached: true });
const killAll = sig => { try { process.kill(-child.pid, sig); } catch { /* gone */ } };
for (const sig of ['SIGINT', 'SIGTERM']) process.on(sig, () => killAll(sig));
let timedOut = false;
const watchdog = setTimeout(() => {
  timedOut = true;
  const hung = running(child.pid);
  console.error(`\ntest run timed out after ${RUN_MS / 1000} s; still running: ${hung.length ? hung.join(', ') : 'unknown'}`);
  killAll('SIGKILL');
}, RUN_MS);
child.on('exit', code => {
  clearTimeout(watchdog);
  killAll('SIGKILL');   // anything a test file left behind
  rmSync(root, { recursive: true, force: true });
  process.exit(timedOut ? 1 : (code ?? 1));
});
