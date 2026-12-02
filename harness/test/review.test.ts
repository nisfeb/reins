import test from 'node:test';
import assert from 'node:assert/strict';
import { EventEmitter } from 'node:events';
import { execFileSync } from 'node:child_process';
import { mkdirSync, mkdtempSync, readFileSync, writeFileSync } from 'node:fs';
import { homedir, tmpdir } from 'node:os';
import { join } from 'node:path';
import { setTimeout as sleep } from 'node:timers/promises';
import {
  Reviews, authorPrompt, parseVerdict, readOnlyCommand, reviewCommand, reviewerVerdict, passComment,
  type ReviewDeps, type ReviewerKind,
} from '../src/review.js';
import { runFile, type Run } from '../src/reports.js';
import type { DriverSession } from '../src/driver.js';
import { Harness } from '../src/harness.js';
import { EchoDriver } from '../src/drivers/echo.js';
import { FakeShip } from './fake-ship.js';

test('the review command: arguments, stop, and errors', () => {
  assert.equal(reviewCommand('please /review this'), null);
  assert.equal(reviewCommand('/reviewer'), null);
  assert.deepEqual(reviewCommand('/review'), { start: { rounds: 3, comment: true } });
  assert.deepEqual(reviewCommand('/review stop'), { stop: true });
  assert.deepEqual(reviewCommand('/review neon pr=42 base=origin/dev rounds=2 comment=off the auth path'),
    { start: { reviewer: 'neon', pr: 42, base: 'origin/dev', rounds: 2, comment: false, focus: 'the auth path' } });
  assert.deepEqual(reviewCommand('/review #7'), { start: { pr: 7, rounds: 3, comment: true } });
  // once the focus starts, the rest is focus
  assert.deepEqual(reviewCommand('/review look at rounds=2'), { start: { rounds: 3, comment: true, focus: 'look at rounds=2' } });
  assert.ok('error' in reviewCommand('/review rounds=9')!);
  assert.ok('error' in reviewCommand('/review base=a..b')!);
  // a base that is not a ref is focus, never passed to git as an option
  assert.deepEqual(reviewCommand('/review base=--output=x'), { start: { rounds: 3, comment: true, focus: 'base=--output=x' } });
});

test('a reviewer runs only read-only commands, with no shell syntax', () => {
  for (const ok of ['git diff main...HEAD', 'git log --oneline -5', 'gh pr view 3', 'rg -n foo src', 'cat a.ts', 'find . -name "*.ts"', 'rg -n --hidden foo', 'tree -L 2', 'file a.ts', 'git grep -n foo',
    'rg "foo bar" src', "git log --format='%h %s' -3", 'git diff --stat main...HEAD', 'git show -p HEAD', 'git log --oneline', 'git branch --show-current'])
    assert.ok(readOnlyCommand(ok), ok);
  for (const bad of ['git push', 'git checkout -b x', 'rm -rf x', 'cat a | sh', 'ls; rm x', 'echo $(id)', 'git diff --output=/tmp/x',
    'git -c core.pager=sh diff', 'git diff --ext-diff', 'find . -delete', 'find . -exec rm {} ;', 'gh pr merge 3', 'cat a > b', 'npm test',
    // flags that run a program or write a file
    'rg --pre rm x .', 'rg --pre=rm x', 'rg --hostname-bin rm x', 'rg -z x', 'rg -nz x', 'rg --search-zip x',
    'tree -o out', 'tree -ao out', 'tree --output=out', 'file -C -m x', 'find . -fprint0 out', 'find . -fprint out', 'find . -fls out',
    'git grep -O foo', 'git grep -Ovim foo', 'git grep --open-files-in-pager=rm foo',
    // quoted, joined or shortened, a flag is still the flag
    "find . '-delete'", 'find . -del"ete"', "rg '--pre=sh' x .", 'rg "--pre" sh x', "git diff '--output=../x'", 'git diff --out=x',
    'git grep --open=sh x', 'git log --ext=x', "'rm' -rf x", '"git" push', 'cat "unclosed', "tree '-o' out", 'gh pr view 3 --web',
    'git -c core.pager=sh log', 'git -C /x log', 'git branch -D x', 'git grep -iOrm TODO', 'git grep -lO"curl x" .', 'git grep -nIO x'])
    assert.ok(!readOnlyCommand(bad), bad);
  assert.equal(reviewerVerdict('Read', '{"file_path":"/x"}'), 'allow');
  assert.equal(reviewerVerdict('Bash', '{"command":"git status"}'), 'allow');
  assert.equal(reviewerVerdict('Bash', '{"command":"git commit -am x"}'), 'deny');
  assert.equal(reviewerVerdict('Edit', '{}'), 'deny');
  assert.equal(reviewerVerdict('Write', '{}'), 'deny');
  // Antigravity's requests, by title, and a command it carries as argv
  assert.equal(reviewerVerdict('Read src/a.ts', '{}'), 'allow');
  assert.equal(reviewerVerdict('Search for "auth"', '{}'), 'allow');
  assert.equal(reviewerVerdict('Edit src/a.ts', '{}'), 'deny');
  assert.equal(reviewerVerdict('Run command', '{"command":["git","log"]}'), 'allow');
  assert.equal(reviewerVerdict('Run command', '{"command":["git","push"]}'), 'deny');
  assert.equal(reviewerVerdict('Fetch https://x', '{}'), 'deny');
  // Antigravity's own shape: CommandLine, under a title that is the command
  assert.equal(reviewerVerdict('git log -5', '{"CommandLine":"git log -5","toolSummary":"x"}'), 'allow');
  assert.equal(reviewerVerdict('git status && ls', '{"CommandLine":"git status && ls"}'), 'deny');
});

test('the verdict is the last readable review block', () => {
  const v = parseVerdict('thinking...\n```review\n{"verdict":"changes","summary":"one bug","findings":[{"id":1,"severity":"blocker","file":"a.ts","line":3,"issue":"off by one","fix":"use <="},{"issue":""}]}\n```\n');
  assert.deepEqual(v, { verdict: 'changes', summary: 'one bug',
    findings: [{ id: 1, severity: 'blocker', file: 'a.ts', line: 3, issue: 'off by one', fix: 'use <=' }] });
  assert.equal(parseVerdict('no block here'), null);
  assert.equal(parseVerdict('```review\n{"verdict":"maybe"}\n```'), null);
  assert.equal(parseVerdict('```json\n{"verdict":"pass","findings":[]}\n```')?.verdict, 'pass');
});

test("the author's prompt lists only open findings; a pass comment lists what was settled", () => {
  const p = authorPrompt('Neon', 1, 3, { verdict: 'changes', summary: 's', findings: [
    { id: 1, severity: 'major', file: 'a.ts', line: 2, issue: 'bug', fix: 'fix it' },
    { id: 2, severity: 'minor', issue: 'gone', status: 'fixed' }] });
  assert.match(p, /1\. \*\*major\*\* `a\.ts:2`: bug\n {3}Fix: fix it/);
  assert.doesNotMatch(p, /gone/);
  const c = passComment({ name: 'Neon', model: 'Gemini', rounds: 2, summary: 'fine now',
    seen: [{ id: 1, severity: 'major', file: 'a.ts', issue: 'bug', status: 'fixed' }] });
  assert.match(c, /Peer review: pass\.\*\* Reviewed by Neon \(Gemini\) in 2 rounds/);
  assert.match(c, /- major `a\.ts`: bug \(fixed\)/);
});

// --- the loop, on a real repository with a fake reviewer -----------------

class FakeSession implements DriverSession {
  events = new EventEmitter();
  sent: string[] = [];
  answers: Array<[string, string]> = [];
  killed = false;
  send(text: string) { this.sent.push(text); }
  answerPermission(reqId: string, verdict: 'allow' | 'deny') { this.answers.push([reqId, verdict]); }
  kill() { this.killed = true; }
  /** One turn's answer, then its end (as Antigravity says it). */
  say(text: string) {
    this.events.emit('output', { content: JSON.stringify({ text }) });
    this.events.emit('status', { status: 'running', detail: 'turn done' });
  }
}

const verdict = (v: object) => '```review\n' + JSON.stringify(v) + '\n```';

function repo(): string {
  const d = mkdtempSync(join(tmpdir(), 'reins-review-repo-'));
  const g = (...a: string[]) => execFileSync('git', ['-C', d, ...a], { stdio: 'pipe' });
  g('init', '-q', '-b', 'main');
  g('config', 'user.email', 't@t'); g('config', 'user.name', 't');
  writeFileSync(join(d, 'a.ts'), 'export const a = 1;\n');
  writeFileSync(join(d, 'CLAUDE.md'), 'Always test.\n');
  g('add', '-A'); g('commit', '-qm', 'base');
  g('checkout', '-qb', 'work');
  writeFileSync(join(d, 'a.ts'), 'export const a = 2;\n');
  g('commit', '-qam', 'change a');
  return d;
}

function rig(o: { reviewer?: FakeSession | { error: string }; prHead?: string } = {}) {
  const fake = new FakeSession();
  const blocks: any[] = [];
  const notes: string[] = [];
  const authored: string[] = [];
  const gh: string[][] = [];
  let ghBody = '';
  const run: Run = async (cmd, args, opts) => {
    if (cmd !== 'gh') return runFile(cmd, args, opts);
    gh.push(args);
    if (args[1] === 'view' && args.includes('headRefOid'))
      return { stdout: JSON.stringify({ headRefOid: o.prHead ?? execFileSync('git', ['-C', opts!.cwd!, 'rev-parse', 'HEAD'], { encoding: 'utf8' }).trim() }) };
    if (args[1] === 'view') return { stdout: JSON.stringify({ title: 'Make a two', body: 'Why: tests', url: 'https://github.com/o/r/pull/5', baseRefName: 'main' }) };
    if (args[1] === 'comment') { ghBody = readFileSync(args[args.indexOf('--body-file') + 1], 'utf8'); return { stdout: 'https://github.com/o/r/pull/5#issuecomment-1\n' }; }
    throw new Error(`unexpected gh ${args.join(' ')}`);
  };
  const kinds: ReviewerKind[] = [];
  const deps: ReviewDeps = {
    startReviewer: async (_key, kind) => { kinds.push(kind); return o.reviewer && 'error' in o.reviewer ? o.reviewer : { session: o.reviewer ?? fake, model: 'Gemini' }; },
    emit: (_key, content) => {
      const c = JSON.parse(content);
      if (c.review) blocks.push(c.review); else notes.push(c.note);
    },
    sendAuthor: (_key, text) => { authored.push(text); return true; },
    run, newId: () => 'rv1',
  };
  return { fake, blocks, notes, authored, gh, ghBody: () => ghBody, kinds, reviews: new Reviews(deps) };
}

async function until(f: () => boolean, ms = 5000) {
  const end = Date.now() + ms;
  while (!f()) { if (Date.now() > end) throw new Error('timed out'); await sleep(10); }
}

test('a review round trip: findings to the author, its fix checked, a pass comment on the PR', async () => {
  const dir = repo();
  const r = rig();
  r.reviews.command('s1', { cwd: dir, kind: 'claude' }, reviewCommand('/review pr=5')! as any);
  await until(() => r.fake.sent.length === 1);
  assert.deepEqual(r.kinds, ['neon']);   // a Claude author gets Neon
  const first = r.fake.sent[0];
  assert.match(first, /Review pull request #5: Make a two/);
  assert.match(first, /Always test\./);   // the project's rules
  assert.match(first, /-export const a = 1;\n\+export const a = 2;/);
  assert.equal(r.blocks.at(-1).status, 'reviewing');

  // its permission requests are answered here, read-only
  r.fake.events.emit('permission-request', { reqId: 'p1', tool: 'Bash', input: '{"command":"git log"}' });
  r.fake.events.emit('permission-request', { reqId: 'p2', tool: 'Bash', input: '{"command":"git push"}' });
  assert.deepEqual(r.fake.answers, [['p1', 'allow'], ['p2', 'deny']]);

  // an idle report before it took the prompt is no answer
  r.fake.events.emit('turn', { working: false });
  assert.equal(r.fake.sent.length, 1);
  r.fake.say('Found one.\n' + verdict({ verdict: 'changes', summary: 'a is wrong',
    findings: [{ id: 1, severity: 'major', file: 'a.ts', line: 1, issue: 'a must be 3', fix: 'set it to 3' }] }));
  assert.equal(r.authored.length, 1);
  assert.match(r.authored[0], /Peer review from Neon, round 1 of 3\. a is wrong/);
  assert.match(r.authored[0], /a must be 3/);
  assert.equal(r.blocks.at(-1).status, 'author');

  // the author fixes it, uncommitted, and adds a file
  r.reviews.authorOutput('s1', JSON.stringify({ text: 'Fixed 1: a is 3 now.' }));
  writeFileSync(join(dir, 'a.ts'), 'export const a = 3;\n');
  writeFileSync(join(dir, 'b.ts'), 'export const b = 1;\n');
  r.reviews.authorTurnEnded('s1');
  await until(() => r.fake.sent.length === 2);
  const second = r.fake.sent[1];
  assert.match(second, /Round 2 of 3/);
  assert.match(second, /Fixed 1: a is 3 now\./);
  assert.match(second, /-export const a = 2;\n\+export const a = 3;/);
  assert.match(second, /\+export const b = 1;/);   // an untracked file is part of it

  // committed and pushed: the PR's head is this tree's
  execFileSync('git', ['-C', dir, 'add', '-A']); execFileSync('git', ['-C', dir, 'commit', '-qm', 'fix a']);
  r.fake.say(verdict({ verdict: 'pass', summary: 'all good', findings: [{ id: 1, severity: 'major', issue: 'a must be 3', status: 'fixed' }] }));
  await until(() => r.blocks.at(-1).status === 'pass');
  const done = r.blocks.at(-1);
  assert.equal(done.round, 2);
  assert.equal(done.comment, 'https://github.com/o/r/pull/5#issuecomment-1');
  assert.ok(r.fake.killed);
  assert.match(r.ghBody(), /Peer review: pass/);
  assert.match(r.ghBody(), /a must be 3 \(fixed\)/);
  assert.equal(r.reviews.has('s1'), false);
});

test('comment=off posts nothing; minor findings alone pass', async () => {
  const r = rig();
  r.reviews.command('s1', { cwd: repo(), kind: 'antigravity' }, reviewCommand('/review pr=5 comment=off')! as any);
  await until(() => r.fake.sent.length === 1);
  assert.deepEqual(r.kinds, ['claude']);
  r.fake.say(verdict({ verdict: 'changes', findings: [{ id: 1, severity: 'minor', issue: 'a nit' }] }));
  await until(() => r.blocks.at(-1).status === 'pass');
  assert.equal(r.authored.length, 0);
  assert.ok(!r.gh.some(a => a[1] === 'comment'));
});

test('the round cap hands it back to you; an unreadable answer is asked again, then fails', async () => {
  const r = rig();
  r.reviews.command('s1', { cwd: repo(), kind: 'claude' }, reviewCommand('/review rounds=1')! as any);
  await until(() => r.fake.sent.length === 1);
  r.fake.say(verdict({ verdict: 'changes', findings: [{ id: 1, severity: 'blocker', issue: 'broken' }] }));
  assert.equal(r.blocks.at(-1).status, 'cap');
  assert.equal(r.authored.length, 0);

  const u = rig();
  u.reviews.command('s1', { cwd: repo(), kind: 'claude' }, reviewCommand('/review')! as any);
  await until(() => u.fake.sent.length === 1);
  // a denial that ends its turn is explained, and costs no retry
  u.fake.events.emit('permission-request', { reqId: 'p1', tool: 'git status && ls', input: '{"CommandLine":"git status && ls"}' });
  u.fake.say('');
  assert.match(u.fake.sent[1], /was denied/);
  u.fake.sent.splice(1, 1);
  u.fake.say('looks fine to me');
  assert.match(u.fake.sent[1], /no ```review block/);
  u.fake.say('still no block');
  assert.equal(u.blocks.at(-1).status, 'failed');
  assert.ok(u.fake.killed);
});

test('stop, a second start, the author ending, and a reviewer that cannot start', async () => {
  const dir = repo();
  const r = rig();
  r.reviews.command('s1', { cwd: dir, kind: 'claude' }, { stop: true });
  assert.equal(r.notes.at(-1), 'no review is running');
  r.reviews.command('s1', { cwd: dir, kind: 'claude' }, reviewCommand('/review')! as any);
  r.reviews.command('s1', { cwd: dir, kind: 'claude' }, reviewCommand('/review')! as any);
  assert.match(r.notes.at(-1)!, /already running/);
  await until(() => r.fake.sent.length === 1);
  r.reviews.command('s1', { cwd: dir, kind: 'claude' }, { stop: true });
  assert.equal(r.blocks.at(-1).status, 'stopped');
  assert.ok(r.fake.killed);

  const e = rig();
  e.reviews.command('s1', { cwd: dir, kind: 'claude' }, reviewCommand('/review')! as any);
  await until(() => e.fake.sent.length === 1);
  e.reviews.authorEnded('s1');
  assert.equal(e.blocks.at(-1).status, 'stopped');

  const n = rig({ reviewer: { error: 'Antigravity is signed out on this machine' } });
  n.reviews.command('s1', { cwd: dir, kind: 'claude' }, reviewCommand('/review')! as any);
  await until(() => n.notes.some(t => /signed out/.test(t)));
  assert.equal(n.reviews.has('s1'), false);

  // nothing to review: the branch is the base
  const q = rig();
  q.reviews.command('s1', { cwd: dir, kind: 'claude' }, reviewCommand('/review base=work')! as any);
  await until(() => q.notes.some(t => /nothing changed/.test(t)));
});

test('the harness answers /review itself, and refuses it on an agent it cannot review', async () => {
  const ship = new FakeShip();
  await ship.listen();
  const harness = new Harness(ship.sockPath, [new EchoDriver()], { reconnectMs: 50, stateFile: join(mkdtempSync(join(tmpdir(), 'reins-rv-')), 's.json') });
  await harness.start();
  try {
    await sleep(150);
    const sid = { controller: '~zod', key: '0v1' };
    ship.sendReq('a', { action: 'start', sid, agentId: 'echo', cwd: '/tmp', opts: '{}' });
    await sleep(80);
    ship.sendReq('b', { action: 'send', sid, text: '/review neon' });
    await sleep(80);
    const outs = ship.received.filter((m: any) => m.event?.type === 'output' && m.event.sid?.key === '0v1').map((m: any) => m.event.content as string);
    assert.ok(outs.some(c => c.includes('only a Claude or Antigravity session can be reviewed')), outs.join('\n'));
    // never sent to the agent as a turn
    assert.ok(!outs.some(c => c.includes('echo: /review')), outs.join('\n'));
  } finally { await harness.stop(); await ship.close(); }
});

test('a review stopped while it starts, then asked for again, runs only the new one', async () => {
  const dir = repo();
  const sessions: FakeSession[] = [];
  const gates: Array<() => void> = [];
  const notes: string[] = [];
  const reviews = new Reviews({
    startReviewer: async () => {
      const s = new FakeSession(); sessions.push(s);
      await new Promise<void>(res => gates.push(res));
      return { session: s, model: 'Gemini' };
    },
    emit: (_key, content) => { const c = JSON.parse(content); if (c.note) notes.push(c.note); },
    sendAuthor: () => true, newId: () => 'rv1',
  });
  const start = () => reviews.command('s1', { cwd: dir, kind: 'claude' }, reviewCommand('/review')! as any);
  start();
  // let the first get as far as starting its reviewer, then stop it and ask again
  await until(() => gates.length === 1);
  reviews.command('s1', { cwd: dir, kind: 'claude' }, { stop: true });
  assert.equal(notes.at(-1), 'review cancelled');
  start();
  await until(() => gates.length === 2);
  gates[0]();
  await until(() => sessions[0].killed);
  assert.ok(reviews.has('s1'), 'the new start is still under way');
  gates[1]();
  await until(() => sessions[1].sent.length === 1);
  assert.equal(sessions[1].killed, false);
  assert.ok(reviews.has('s1'));
  reviews.stopAll();
});

test('a pass comments on a PR only when the PR holds what was reviewed', async () => {
  const pass = verdict({ verdict: 'pass', summary: 'fine', findings: [] });
  // the PR's head is another commit
  const a = rig({ prHead: 'f'.repeat(40) });
  a.reviews.command('s1', { cwd: repo(), kind: 'claude' }, reviewCommand('/review pr=5')! as any);
  await until(() => a.fake.sent.length === 1);
  a.fake.say(pass);
  await until(() => a.blocks.at(-1).status === 'pass');
  assert.match(a.blocks.at(-1).detail, /no PR comment: #5's head is ffffffff, and this tree is at /);
  assert.ok(!a.gh.some(x => x[1] === 'comment'));
  // the head matches, but the tree has uncommitted work
  const dir = repo();
  const b = rig();
  b.reviews.command('s1', { cwd: dir, kind: 'claude' }, reviewCommand('/review pr=5')! as any);
  await until(() => b.fake.sent.length === 1);
  writeFileSync(join(dir, 'a.ts'), 'export const a = 9;\n');
  b.fake.say(pass);
  await until(() => b.blocks.at(-1).status === 'pass');
  assert.match(b.blocks.at(-1).detail, /no PR comment: the fixes are not committed and pushed/);
  assert.ok(!b.gh.some(x => x[1] === 'comment'));
});

test('a reviewer reads inside the repository only', () => {
  const dir = repo();
  const sub = join(dir, 'src'); mkdirSync(sub);
  for (const ok of ['cat a.ts', 'cat src/*.ts', `cat ${dir}/*.ts`, 'rg -n "x{2}" .', `cat ${dir}/a.ts`, 'rg -n foo .', "rg '/api/v1' src", 'cat ../a.ts', 'git diff --stat'])
    assert.ok(readOnlyCommand(ok, dir, sub), ok);
  for (const bad of ['cat /etc/passwd', 'cat ~/.bashrc', 'ls ../../', 'find / -name id_rsa', `rg foo ${tmpdir()}`, 'git diff --no-index /etc/hosts a.ts',
    'rg --file=/etc/hosts x', 'cat ../../../../../../etc/passwd',
    // wildcards a shell would expand outside, and brace lists
    'cat ~/.ssh/id_*', 'cat /etc/pass*', 'cat /nope/*/x', 'cat */../../x', 'cat {/etc/passwd,a.ts}', 'cat a{..}b', 'ls ~/.*'])
    assert.ok(!readOnlyCommand(bad, dir, sub), bad);
  assert.equal(reviewerVerdict('Read', JSON.stringify({ file_path: join(dir, 'a.ts') }), dir), 'allow');
  assert.equal(reviewerVerdict('Read', JSON.stringify({ file_path: '/etc/passwd' }), dir), 'deny');
  assert.equal(reviewerVerdict('Grep', JSON.stringify({ pattern: 'x', path: homedir() }), dir), 'deny');
  assert.equal(reviewerVerdict('Glob', JSON.stringify({ pattern: '/etc/**/*' }), dir), 'deny');
  assert.equal(reviewerVerdict('Glob', JSON.stringify({ pattern: '/etc/pass*' }), dir), 'deny');
  assert.equal(reviewerVerdict('Glob', JSON.stringify({ pattern: join(dir, 'src/*.ts') }), dir), 'allow');
  assert.equal(reviewerVerdict('View file', JSON.stringify({ AbsolutePath: '/etc/hosts' }), dir), 'deny');
  assert.equal(reviewerVerdict('View file', JSON.stringify({ AbsolutePath: join(dir, 'a.ts') }), dir), 'allow');
});
