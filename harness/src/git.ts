// git in a repository an agent can write. A repo's own config (.git/config,
// a worktree's config.worktree, any file they include) and its attributes
// (.gitattributes, .git/info/attributes) can name programs git runs: an
// fsmonitor, hooks (status may run post-index-change, branch -d
// reference-transaction), a pager, an external diff, a gpg program for
// log.showSignature, and filter drivers, run by status and diff on any
// file whose stat changed. Every git the harness runs in a repo goes
// through here, so a repo cannot run code as the harness user through it.
//
// The overrides are config at the command line's level (GIT_CONFIG_COUNT,
// as -c but with no parsing of odd names), which beats every config file
// and reaches the gits git itself starts (worktree remove's status):
//   core.fsmonitor=false, core.hooksPath=/dev/null, core.pager=cat,
//   diff.external=, core.sshCommand=, core.attributesFile=/dev/null,
//   log.showSignature=false
// and, for each filter driver the repo's config defines (read just before
// the run, in the repo and in any other worktree named in [also]), its
// clean, smudge and process emptied, which git takes as no filter, and
// required false. Optional locks are off, so status never rewrites the
// index. diff and show callers also pass --no-ext-diff --no-textconv.
//
// What this cannot stop: a filter defined between the read of the filter
// names and the run (a race with a process the agent left behind) runs;
// a submodule's own filters are not read (status callers pass
// --ignore-submodules=dirty, so git does not look inside one); and
// anything git adds later that runs a program from config. System config
// and attributes are not overridden: an agent cannot write them.
import { runFile, type Run } from './reports.js';

const SAFE: Array<[string, string]> = [
  ['core.fsmonitor', 'false'],
  ['core.hooksPath', '/dev/null'],
  ['core.pager', 'cat'],
  ['diff.external', ''],
  ['core.sshCommand', ''],
  ['core.attributesFile', '/dev/null'],
  ['log.showSignature', 'false'],
];

export interface GitOpts {
  timeout?: number;
  env?: NodeJS.ProcessEnv;   // the base env (default process.env)
  also?: string[];           // other worktrees whose filters are blanked too
}

// the environment that carries [pairs] as command-line config
function envWith(base: NodeJS.ProcessEnv, pairs: Array<[string, string]>): NodeJS.ProcessEnv {
  const env: NodeJS.ProcessEnv = { ...base, GIT_PAGER: 'cat', GIT_OPTIONAL_LOCKS: '0', GIT_TERMINAL_PROMPT: base.GIT_TERMINAL_PROMPT ?? '0' };
  delete env.GIT_EXTERNAL_DIFF;
  delete env.GIT_CONFIG_PARAMETERS;
  for (const k of Object.keys(env)) if (/^GIT_CONFIG_(KEY|VALUE)_\d+$/.test(k)) delete env[k];
  env.GIT_CONFIG_COUNT = String(pairs.length);
  pairs.forEach(([k, v], i) => { env[`GIT_CONFIG_KEY_${i}`] = k; env[`GIT_CONFIG_VALUE_${i}`] = v; });
  return env;
}

// the filter drivers [dir]'s config defines; none when there are none or
// it is not a repo (the real command then fails on its own)
export async function filterNames(dir: string, run: Run = runFile, base: NodeJS.ProcessEnv = process.env): Promise<string[]> {
  let out: string;
  try {
    out = (await run('git', ['-C', dir, 'config', '-z', '--name-only', '--get-regexp', '^filter\\.'],
      { timeout: 10_000, env: envWith(base, SAFE) })).stdout;
  } catch { return []; }
  const names = new Set<string>();
  for (const key of out.split('\0')) {
    if (!key.startsWith('filter.')) continue;
    const last = key.lastIndexOf('.');
    if (last > 7) names.add(key.slice(7, last));
  }
  return [...names];
}

// the overrides for a run in [dirs]
export async function safeConfig(dirs: string[], run: Run = runFile, base: NodeJS.ProcessEnv = process.env)
    : Promise<Array<[string, string]>> {
  const names = new Set<string>();
  for (const d of dirs) for (const n of await filterNames(d, run, base)) names.add(n);
  const pairs = [...SAFE];
  for (const n of names) {
    for (const k of ['clean', 'smudge', 'process']) pairs.push([`filter.${n}.${k}`, '']);
    pairs.push([`filter.${n}.required`, 'false']);
  }
  return pairs;
}

// Run `git -C [cwd] [args]` hardened as above; its stdout. Rejects as
// execFile does (e.code the exit status).
export async function git(cwd: string, args: string[], o: GitOpts = {}, run: Run = runFile): Promise<string> {
  const base = o.env ?? process.env;
  const pairs = await safeConfig([cwd, ...(o.also ?? [])], run, base);
  return (await run('git', ['-C', cwd, ...args], { timeout: o.timeout ?? 30_000, env: envWith(base, pairs) })).stdout;
}
