import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, mkdirSync, writeFileSync } from 'node:fs';
import { tmpdir, homedir } from 'node:os';
import { join } from 'node:path';
import {
  commandWords, guardLocal, hostDown, hostFor, hostNote, hostsFrom, refuseRemote, remoteDir, scanHostProjects,
  scrubEnv, shq, sshArgs, DEFAULT_GUARD, type ExecResult, type ProjectHost,
} from '../src/hosts.js';
import { hostHandlers, jobOver } from '../src/host-tools.js';
import { loadConfig } from '../src/config.js';
import { ClaudeCodeDriver } from '../src/drivers/claude-code.js';

const H: ProjectHost = { root: '/mnt/work', ssh: 'me@box', port: 4141, remoteRoot: '/home/me/src', mounted: true, list: true, guard: DEFAULT_GUARD };

test('projectHosts loads good entries and says why it drops bad ones', () => {
  const warns: string[] = [];
  const hosts = hostsFrom([
    { root: '~/mnt/work', ssh: 'me@box', port: 4141, remoteRoot: '~/src/' },
    { root: 'relative', ssh: 'me@box', remoteRoot: '/x' },
    { root: '/a', ssh: '-oProxyCommand=evil', remoteRoot: '/x' },
    { root: '/b', ssh: 'me@box', remoteRoot: '/x; rm -rf /' },
    { root: '/c', ssh: 'me@box', remoteRoot: '/x/../y' },
    { root: '/d', ssh: 'box', remoteRoot: '/x', guard: ['make', 'bad name'] },
    { root: '~/mnt/work/inner', ssh: 'box', remoteRoot: '/x' },
    { root: '/e', ssh: 'box', remoteRoot: '/x', mounted: false, list: false, guard: ['make'] },
  ], w => warns.push(w));
  assert.deepEqual(hosts, [
    { root: join(homedir(), 'mnt/work'), ssh: 'me@box', port: 4141, remoteRoot: '~/src', mounted: true, list: true, guard: DEFAULT_GUARD },
    { root: '/e', ssh: 'box', port: null, remoteRoot: '/x', mounted: false, list: false, guard: ['make'] },
  ]);
  assert.equal(warns.length, 6);
  assert.deepEqual(hostsFrom(undefined, () => {}), []);
  assert.deepEqual(hostsFrom('x', () => {}), []);
});

test('a project root under a host root is left to the host', () => {
  const p = join(mkdtempSync(join(tmpdir(), 'reins-hosts-')), 'harness.json');
  writeFileSync(p, JSON.stringify({ projectRoots: ['/mnt/work/sub', '/elsewhere'],
    projectHosts: [{ root: '/mnt/work', ssh: 'me@box', remoteRoot: '/home/me/src' }] }));
  const cfg = loadConfig(p);
  assert.deepEqual(cfg.projectRoots, ['/elsewhere']);
  assert.equal(cfg.projectHosts.length, 1);
});

test('a directory maps to the host only under its root', () => {
  assert.equal(hostFor([H], '/mnt/work/api/src'), H);
  assert.equal(hostFor([H], '/mnt/work'), H);
  assert.equal(hostFor([H], '/mnt/workshop'), null);
  assert.equal(hostFor([H], ''), null);
  assert.equal(remoteDir(H, '/mnt/work/api/src'), '/home/me/src/api/src');
  assert.equal(remoteDir(H, '/mnt/work'), '/home/me/src');
  assert.equal(remoteDir(H, '/tmp'), null);
  assert.equal(remoteDir({ ...H, remoteRoot: '~/src' }, '/mnt/work/a b'), '~/src/a b');
});

test('shell words are quoted whole, a leading ~/ left for the far shell', () => {
  assert.equal(shq("it's"), `'it'\\''s'`);
  assert.equal(shq('~/src/a b'), `~/'src/a b'`);
  assert.equal(shq('$(rm -rf /)'), `'$(rm -rf /)'`);
});

test('ssh never prompts, sends no environment, and runs a login shell in the directory', () => {
  const args = sshArgs(H, '/home/me/src/api', `echo "hi" && it's`);
  assert.deepEqual(args.slice(-3), ['me@box', '--', `cd '/home/me/src/api' && exec bash -lc 'echo "hi" && it'\\''s'`]);
  assert.ok(args.join(' ').includes('BatchMode=yes'));
  assert.ok(args.join(' ').includes('SendEnv=-*'));
  assert.deepEqual(args.slice(args.indexOf('-p'), args.indexOf('-p') + 2), ['-p', '4141']);
  assert.ok(!sshArgs({ ...H, port: null }, '/x', 'ls').includes('-p'));
  assert.deepEqual(scrubEnv({ PATH: '/bin', ANTHROPIC_API_KEY: 'k', CLAUDE_CODE_OAUTH_TOKEN: 't', CLAUDE_CONFIG_DIR: '/c', claude_x: '1', HOME: '/h' }),
    { PATH: '/bin', HOME: '/h' });
});

test('the commands of a shell line, past assignments and wrappers', () => {
  assert.deepEqual(commandWords('cd api && FOO=1 poetry install; sudo -n docker ps | grep x'),
    [['cd', 'api'], ['poetry', 'install'], ['docker', 'ps'], ['grep', 'x']]);
  assert.deepEqual(commandWords('timeout 60 /usr/bin/make test\necho $(go version)'), [['make', 'test'], ['echo', ''], ['go', 'version)']]);
});

test('the toolchain is refused locally under the root, followed through cd', () => {
  const no = (cwd: string, line: string) => guardLocal(H, cwd, line);
  assert.match(no('/mnt/work/api', 'poetry install') ?? '', /poetry must not run on this machine.*remote_exec/);
  assert.match(no('/mnt/work/api', 'git status && FOO=1 make test') ?? '', /^make /);
  assert.match(no('/tmp', 'cd /mnt/work/api && npm ci') ?? '', /^npm /);
  assert.match(no('/mnt/work', 'cd api; cd ..; docker compose up') ?? '', /^docker /);
  // a local copy elsewhere, and everything not guarded, is left alone
  assert.equal(no('/mnt/work/api', 'cd ~/src/api-copy && poetry install'), null);
  assert.equal(no('/mnt/work/api', 'cd /tmp/x && make'), null);
  assert.equal(no('/mnt/work/api', 'git log --oneline | head; rg poetry pyproject.toml; cat Makefile'), null);
  assert.equal(no('/home/me/elsewhere', 'make'), null);
});

test('the host\'s Claude is never run or read, through the tool or a hand-written ssh', () => {
  assert.match(refuseRemote('claude -p hi') ?? '', /claude CLI is never run/);
  assert.match(refuseRemote('cd x && nohup claude --resume') ?? '', /claude CLI/);
  assert.match(refuseRemote(`bash -c 'claude'`) ?? '', /claude CLI/);
  assert.match(refuseRemote('cat ~/.claude/.credentials.json') ?? '', /credentials/);
  assert.match(refuseRemote('echo $CLAUDE_CODE_OAUTH_TOKEN') ?? '', /credentials/);
  assert.equal(refuseRemote('ls ~/.claude/projects; cat CLAUDE.md; rg claude-code README.md; ls .claude/worktrees'), null);
  assert.equal(refuseRemote(`env | grep -ciE "^(anthropic|claude)"; grep -c claude README.md`) === null, false);   // a bare word reads as the CLI
  assert.equal(refuseRemote(`env | grep -ciE "^(anthropic|claude)"`), null);
  assert.match(guardLocal(H, '/tmp', `ssh -p 4141 me@box 'claude -p hi'`) ?? '', /claude CLI/);
  assert.equal(guardLocal(H, '/tmp', `ssh -p 4141 me@box 'ls'`), null);
  assert.equal(guardLocal(H, '/tmp', `ssh other 'claude -p hi'`), null);
  assert.equal(guardLocal(H, '/tmp', 'claude --version'), null);   // this machine's own
});

test('a host is down when its root is no mount point or does not answer', async () => {
  const ok = async () => ({ stdout: '' });
  assert.equal(await hostDown(H, ok), null);
  assert.equal(await hostDown({ ...H, mounted: false }, async () => { throw new Error('never asked'); }), null);
  assert.match(await hostDown(H, async () => { throw Object.assign(new Error('x'), { code: 32 }); }) ?? '', /not mounted \(me@box\)/);
  assert.match(await hostDown(H, async () => { throw Object.assign(new Error('x'), { killed: true }); }) ?? '', /not answering/);
  assert.match(await hostDown(H, async (cmd) => { if (cmd === 'ls') throw new Error('hung'); return { stdout: '' }; }) ?? '', /not answering/);
});

test('host repos are listed with no git state, and a down host lists none', async () => {
  const run = async (cmd: string) => ({ stdout: cmd === 'find' ? '/mnt/work/web/.git\n/mnt/work/api/.git\n' : '' });
  assert.deepEqual((await scanHostProjects([H], run)).map(p => [p.name, p.path, p.branch, p.lastCommit]),
    [['work/api', '/mnt/work/api', '', 0], ['work/web', '/mnt/work/web', '', 0]]);
  assert.deepEqual(await scanHostProjects([{ ...H, list: false }], run), []);
  assert.deepEqual(await scanHostProjects([H], async () => { throw new Error('down'); }), []);
});

test('the note names the mapping, the tools and the rules', () => {
  const n = hostNote(H, '/mnt/work/api');
  assert.match(n, /\/mnt\/work is a mount of me@box:\/home\/me\/src, and this directory is \/home\/me\/src\/api there/);
  assert.match(n, /mcp__reins__remote_exec/);
  assert.match(n, /Never run the claude CLI/);
});

// the handlers over a recorded ssh
function fake(results: Array<Partial<ExecResult>> = []) {
  const calls: Array<{ args: string[]; timeoutMs: number }> = [];
  const exec = async (args: string[], o: { timeoutMs: number }) => {
    calls.push({ args, timeoutMs: o.timeoutMs });
    return { code: 0, out: '', truncated: false, timedOut: false, ...(results.shift() ?? {}) };
  };
  return { calls, on: hostHandlers(H, '/mnt/work/api', { exec, newId: () => 'job-1' }) };
}
const said = (r: { content: Array<{ text: string }> }) => r.content[0].text;

test('remote_exec runs in the matching directory and reports the exit code', async () => {
  const f = fake([{ out: 'built\n' }, { code: 2, out: 'boom\n' }, { code: null, timedOut: true, out: 'half' }, { code: 255, out: 'no route' }]);
  const ok = await f.on.exec({ command: 'make build' });
  assert.equal(said(ok), 'exit 0\nbuilt\n');
  assert.equal(ok.isError, undefined);
  // the far side stops it at the limit; this side waits a little longer
  assert.match(f.calls[0].args.at(-1)!, /^cd '\/home\/me\/src\/api' && exec timeout -k 5 120 bash -lc 'make build'$/);
  assert.equal(f.calls[0].timeoutMs, 140_000);
  const bad = await f.on.exec({ command: 'make test', dir: 'sub', timeout_seconds: 99999 });
  assert.equal(bad.isError, true);
  assert.match(said(bad), /^exit 2\nboom/);
  assert.match(f.calls[1].args.at(-1)!, /^cd '\/home\/me\/src\/api\/sub'/);
  assert.equal(f.calls[1].timeoutMs, (30 * 60 + 20) * 1000);
  assert.match(said(await f.on.exec({ command: 'sleep 999', timeout_seconds: 5 })), /^timed out after 5 s.*remote_job_start/);
  assert.match(said(await f.on.exec({ command: 'ls' })), /^ssh to me@box failed/);
  const g = fake([{ code: 124, out: 'half' }]);
  assert.match(said(await g.on.exec({ command: 'sleep 999', timeout_seconds: 5 })), /^timed out after 5 s/);
});

test('remote_exec refuses the host\'s Claude and directories outside the root, running nothing', async () => {
  const f = fake();
  assert.equal((await f.on.exec({ command: 'claude -p hi' })).isError, true);
  assert.match(said(await f.on.exec({ command: 'ls', dir: '/etc' })), /not under \/mnt\/work/);
  assert.match(said(await f.on.exec({ command: 'ls', dir: '../../outside' })), /not under/);
  assert.equal((await f.on.jobStart({ command: 'cat ~/.claude/.credentials.json' })).isError, true);
  assert.equal(f.calls.length, 0);
});

test('a job starts detached, and its status waits, tails and validates the id', async () => {
  const f = fake([{ out: 'started\n' }, { out: 'finished: exit 0\n--- last 40 lines of the log\nok\n' }, { out: 'stop sent\n' }]);
  assert.match(said(await f.on.jobStart({ command: `poetry run pytest -k 'a b'` })), /started job job-1 on me@box in \/home\/me\/src\/api/);
  const script = f.calls[0].args.at(-1)!;
  assert.match(script, /reins-jobs\/job-1/);
  assert.match(script, /nohup setsid bash -c/);
  assert.match(script, /pytest -k/);
  assert.match(said(await f.on.jobStatus({ id: 'job-1', wait_seconds: 99999, tail_lines: 5 })), /^finished: exit 0/);
  assert.equal(f.calls[1].timeoutMs, (600 + 30) * 1000);
  assert.match(f.calls[1].args.at(-1)!, /-lt 600/);
  assert.match(f.calls[1].args.at(-1)!, /tail -n 5/);
  assert.equal(said(await f.on.jobStop({ id: 'job-1' })), 'stop sent\n');
  assert.match(f.calls[2].args.at(-1)!, /touch "\$d\/stopped"/);
  for (const id of ['../x', 'a; rm -rf /', '', 'A']) {
    assert.equal((await f.on.jobStatus({ id })).isError, true, id);
    assert.equal((await f.on.jobStop({ id })).isError, true, id);
  }
  assert.equal(f.calls.length, 3);
});

// a session under a host: what it hands the SDK
function session(opts: object, down: (h: ProjectHost) => Promise<string | null>, hosts = [H], cwd = '/mnt/work/api') {
  const seen: any[] = [];
  const queryFn = ((q: any) => { seen.push(q.options); return (async function* () {})(); }) as any;
  const s = new ClaudeCodeDriver([{ id: 'a', configDir: mkdtempSync(join(tmpdir(), 'reins-hosts-')) }],
    queryFn, null, () => undefined, undefined, undefined, hosts, down)
    .start({ controller: '~zod', key: '0v1' }, 'claude-code', cwd, JSON.stringify(opts));
  const statuses: any[] = [];
  s.events.on('status', (e: any) => statuses.push(e));
  return { s, seen, statuses };
}
const tick = (ms = 30) => new Promise(r => setTimeout(r, ms));

test('a session under a host gets the note, the tools and the guard; one elsewhere gets none', async () => {
  const a = session({}, async () => null);
  await tick();
  const o = a.seen[0];
  assert.match(o.systemPrompt.append, /mount of me@box/);
  assert.ok(o.mcpServers.reins);
  // git here trusts the mount's repos, whoever owns them there
  assert.equal(o.env[`GIT_CONFIG_VALUE_${Number(o.env.GIT_CONFIG_COUNT) - 1}`], '/mnt/work/*');
  assert.equal(o.env[`GIT_CONFIG_KEY_${Number(o.env.GIT_CONFIG_COUNT) - 1}`], 'safe.directory');
  const hook = o.hooks.PreToolUse[0];
  assert.equal(hook.matcher, 'Bash');
  const deny = await hook.hooks[0]({ tool_input: { command: 'poetry install' }, cwd: '/mnt/work/api' });
  assert.equal(deny.hookSpecificOutput.permissionDecision, 'deny');
  assert.match(deny.hookSpecificOutput.permissionDecisionReason, /remote_exec/);
  assert.deepEqual(await hook.hooks[0]({ tool_input: { command: 'git status' }, cwd: '/mnt/work/api' }), {});
  assert.deepEqual(await hook.hooks[0]({ tool_input: { command: 'poetry install' }, cwd: '/tmp/copy' }), {});
  a.s.kill();
  const b = session({}, async () => 'never asked', [H], mkdtempSync(join(tmpdir(), 'reins-hosts-')));
  await tick();
  assert.doesNotMatch(b.seen[0].systemPrompt.append, /mount of/);
  assert.equal(b.seen[0].mcpServers, undefined);
  assert.ok(!Object.values(b.seen[0].env).includes('safe.directory'));
  assert.equal(b.seen[0].hooks, undefined);
  b.s.kill();
});

test('a new session fails at once when its host is down; nothing starts', async () => {
  const a = session({}, async () => '/mnt/work is not mounted (me@box)');
  await tick();
  assert.equal(a.seen.length, 0);
  assert.deepEqual(a.statuses.at(-1), { status: 'failed', detail: '/mnt/work is not mounted (me@box)' });
});

test('a job\'s start and its end, as the session saw it, are reported', async () => {
  const seen: string[] = [];
  const results = [{ out: 'started\n' }, { out: 'running\n--- last' }, { out: 'finished: exit 0\n--- last' }];
  const exec = async () => ({ code: 0, out: '', truncated: false, timedOut: false, ...results.shift() });
  const on = hostHandlers(H, '/mnt/work/api', { exec, newId: () => 'job-1', onStarted: id => seen.push(`start ${id}`), onEnded: id => seen.push(`end ${id}`) });
  await on.jobStart({ command: 'make' });
  await on.jobStatus({ id: 'job-1' });
  assert.deepEqual(seen, ['start job-1']);
  await on.jobStatus({ id: 'job-1' });
  assert.deepEqual(seen, ['start job-1', 'end job-1']);
  for (const s of ['finished: exit 1', 'stopped', 'gone: no exit code', 'no such job']) assert.ok(jobOver(s), s);
  for (const s of ['running', 'exit 255', '']) assert.ok(!jobOver(s), s);
});

test('a session is told when a job it started is over, once, and the ids are kept for a resume', async () => {
  // resumed with one job still watched
  const a = session({ resume: 'abc', hostJobs: ['job-9', '../bad'] }, async () => null);
  const ids: string[][] = [], sent: string[] = [], notes: string[] = [];
  a.s.events.on('host-jobs', (e: any) => ids.push(e.ids));
  a.s.events.on('output', (o: any) => { const c = JSON.parse(o.content); if (c.note) notes.push(c.note); });
  const answers = ['exit 255\nssh down', 'running\n--- last', 'finished: exit 3\n--- last 15 lines of the log\nboom'];
  const asked: any[] = [];
  (a.s as any).jobAsk = async (q: any) => { asked.push(q); return { content: [{ text: answers.shift() ?? 'running' }] }; };
  (a.s as any).jobRetryMs = 20;
  (a.s as any).send = (t: string) => sent.push(t);
  await tick(300);
  assert.deepEqual(ids, [['job-9'], []]);
  assert.equal(asked[0].id, 'job-9');
  assert.equal(asked[0].wait_seconds, 600);
  assert.deepEqual(notes.filter(n => /job/.test(n)), ['remote job job-9 ended']);
  assert.equal(sent.length, 1);
  assert.match(sent[0], /remote job job-9 on me@box is over[\s\S]*finished: exit 3[\s\S]*boom/);
  a.s.kill();
});

test('a job the session asked after itself is not announced again, and a kill ends the watch quietly', async () => {
  const a = session({ hostJobs: ['job-7', 'job-8'] }, async () => null);
  const ids: string[][] = [], sent: string[] = [];
  a.s.events.on('host-jobs', (e: any) => ids.push(e.ids));
  let release: (v: any) => void = () => {};
  (a.s as any).jobAsk = (_q: any, signal: AbortSignal) => new Promise(res => { release = res; signal.addEventListener('abort', () => res({ content: [{ text: '' }] })); });
  (a.s as any).send = (t: string) => sent.push(t);
  await tick();
  (a.s as any).unwatchJob('job-7');   // what the status tool does on seeing its end
  await tick();
  assert.deepEqual(ids.at(-1), ['job-8']);
  a.s.kill();
  release({ content: [{ text: 'finished: exit 0' }] });
  await tick();
  assert.deepEqual(ids.at(-1), ['job-8']);   // kept for the resume
  assert.deepEqual(sent, []);
});

test('a resumed session waits for its host to come back; the inventory says how each host is', async () => {
  let n = 0;
  const a = session({ resume: 'abc' }, async () => (++n < 2 ? '/mnt/work is not mounted (me@box)' : null));
  const said: string[] = [];
  a.s.events.on('output', (o: any) => { const c = JSON.parse(o.content); if (c.text) said.push(c.text); });
  await tick(100);
  assert.equal(a.seen.length, 0);
  assert.match(said[0] ?? '', /not mounted.*waiting for it to come back/);
  await tick(5_200);
  assert.equal(a.seen.length, 1);
  assert.equal(a.statuses.some(s => s.status === 'failed'), false);
  a.s.kill();
  let why: string | null = '/mnt/work is not mounted (me@box)';
  const d = new ClaudeCodeDriver([{ id: 'a', configDir: '/c' }], undefined, null, undefined, undefined, undefined, [H], async () => why);
  const hosts = async () => JSON.parse((await d.discover())[0].meta).hosts;
  assert.deepEqual(await hosts(), [{ root: '/mnt/work', ssh: 'me@box' }]);   // not yet asked
  assert.equal(await d.refreshHosts(), true);
  assert.deepEqual(await hosts(), [{ root: '/mnt/work', ssh: 'me@box', up: false, why: '/mnt/work is not mounted (me@box)' }]);
  assert.equal(await d.refreshHosts(), false);
  why = null;
  assert.equal(await d.refreshHosts(), true);
  assert.deepEqual(await hosts(), [{ root: '/mnt/work', ssh: 'me@box', up: true }]);
  const none = new ClaudeCodeDriver([{ id: 'a', configDir: '/c' }]);
  assert.equal(JSON.parse((await none.discover())[0].meta).hosts, undefined);
});
