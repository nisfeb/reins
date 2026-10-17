// Runs the test suite with TMPDIR pointed at one directory made for this
// run, and removes it after, so the temp dirs tests make never outlive it.
// Arguments are test files; none means every test/*.test.ts.
import { spawnSync } from 'node:child_process';
import { mkdtempSync, readdirSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';

const files = process.argv.slice(2);
const tests = files.length ? files
  : readdirSync('test').filter(f => f.endsWith('.test.ts')).sort().map(f => join('test', f));
const root = mkdtempSync(join(tmpdir(), 'reins-test-'));
let code = 1;
try {
  const r = spawnSync(process.execPath, ['--import', 'tsx', '--test', ...tests],
    { stdio: 'inherit', env: { ...process.env, TMPDIR: root } });
  code = r.status ?? 1;
} finally {
  rmSync(root, { recursive: true, force: true });
}
process.exit(code);
