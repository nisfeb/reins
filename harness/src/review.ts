// Peer review: an agent session (the author) asks the other family for a
// review, and the harness runs the loop between them. A Claude author gets
// an Antigravity reviewer (Neon), an Antigravity author a Claude one. The
// reviewer is no session of its own: the harness starts it on the author's
// machine, in the author's directory, read-only, and never relays it to the
// ship. Its permission requests are answered here by a read-only policy,
// so it never puts a card in front of anyone.
//
// The loop, started by the turn "/review [neon|claude] [pr=N] [base=REF]
// [rounds=N] [comment=off] [focus...]" and stopped by "/review stop":
//   1. the reviewer gets the diff from the merge base to the working tree,
//      the PR's title and body, and the project's rules;
//   2. its findings go into the author's log as a {"review":{...}} block
//      and straight to the author as its next turn;
//   3. when that turn ends, the reviewer gets the author's reply and what
//      changed since its last look, and answers again;
//   4. it ends on pass, at the round cap, on Stop, or when either side
//      fails or ends. A pass on a PR posts one comment there, unless
//      comment=off.
// Nothing of a review survives a harness restart: the reviewer goes with
// it, and the author's log says the review ended.
import { existsSync, mkdtempSync, readFileSync, realpathSync, rmSync, writeFileSync } from 'node:fs';
import { homedir, tmpdir } from 'node:os';
import { dirname, isAbsolute, join, relative, resolve } from 'node:path';
import type { DriverSession } from './driver.js';
import { git } from './git.js';
import { errLine, runFile, type Run } from './reports.js';

export type ReviewerKind = 'claude' | 'neon';
export const REVIEW_ROUNDS_DEFAULT = 3;
export const REVIEW_ROUNDS_MAX = 6;
// what goes into a prompt: a diff and the project's rules are cut here,
// and the reviewer reads the rest itself
const DIFF_MAX = 80_000;
const RULES_MAX = 16_000;
const REPLY_MAX = 12_000;
const FOCUS_MAX = 500;

export interface ReviewArgs {
  reviewer?: ReviewerKind; pr?: number; base?: string;
  rounds: number; comment: boolean; focus?: string;
}

/**
 * The turn's review command: start (with its arguments), stop, an error to
 * show, or null when the turn is no review command at all.
 */
export function reviewCommand(text: string): { start: ReviewArgs } | { stop: true } | { error: string } | null {
  const t = text.trim();
  if (!/^\/review(\s|$)/.test(t)) return null;
  const words = t.slice('/review'.length).trim().split(/\s+/).filter(Boolean);
  if (words.length === 1 && words[0] === 'stop') return { stop: true };
  const args: ReviewArgs = { rounds: REVIEW_ROUNDS_DEFAULT, comment: true };
  const focus: string[] = [];
  for (const w of words) {
    let m: RegExpExecArray | null;
    if (!focus.length && (w === 'neon' || w === 'claude')) args.reviewer = w;
    else if (!focus.length && (m = /^(?:pr=|#)(\d{1,7})$/.exec(w))) args.pr = Number(m[1]);
    else if (!focus.length && (m = /^base=([A-Za-z0-9][A-Za-z0-9._\/-]{0,120})$/.exec(w))) {
      if (m[1].includes('..')) return { error: `/review: base ${m[1]} is not a branch or commit` };
      args.base = m[1];
    }
    else if (!focus.length && (m = /^rounds=(\d{1,2})$/.exec(w))) {
      const n = Number(m[1]);
      if (n < 1 || n > REVIEW_ROUNDS_MAX) return { error: `/review: rounds is 1 to ${REVIEW_ROUNDS_MAX}` };
      args.rounds = n;
    }
    else if (!focus.length && (w === 'comment=off' || w === 'comment=on')) args.comment = w === 'comment=on';
    else focus.push(w);
  }
  if (focus.length) args.focus = focus.join(' ').slice(0, FOCUS_MAX);
  return { start: args };
}

// --- the reviewer's read-only policy ------------------------------------

// A command a reviewer may run: one program, no shell syntax, and a
// read-only use of it. It is split into words the way a shell would
// (quotes joined and removed), and every check is on those words, so a
// quoted flag ('-delete') is the flag it means.
const SHELL_SYNTAX = /[;&|<>`$\\\n\r]|\(\s*\)/;
const PROGRAMS = new Set(['ls', 'cat', 'head', 'tail', 'wc', 'grep', 'rg', 'tree', 'file', 'stat', 'pwd', 'find']);
const GIT_READS = new Set(['diff', 'log', 'show', 'blame', 'status', 'rev-parse', 'merge-base', 'ls-files', 'grep', 'cat-file']);
const GH_PR_READS = new Set(['view', 'diff', 'checks']);
// flags that make a program run another program or write a file:
// rg --pre, --hostname-bin and -z run programs; tree -o, file -C and
// find's -fprint* and -fls write files; find -exec and -ok run them
const RUNS_OR_WRITES: Record<string, RegExp> = {
  rg: /^(--pre(-glob)?|--hostname-bin|--search-zip)(=|$)|^-[A-Za-z]*z/,
  tree: /^--?o|^-[A-Za-z]*o/,
  file: /^--?c|^-[A-Za-z]*C/i,
  find: /^-(exec|execdir|ok|okdir|delete|fprint|fprint0|fprintf|fls)$/,
};
// git's long options that write a file, run a program or set config; git
// takes any unambiguous start of a long option, so --out is --output
const GIT_LONG = ['--output', '--ext-diff', '--exec-path', '--upload-pack', '--open-files-in-pager', '--config-env', '--paginate'];

/** [command] split into words as a shell would, or null when its quotes do not close. */
export function shellWords(command: string): string[] | null {
  const words: string[] = [];
  let w = '', inWord = false, quote = '';
  for (const ch of command) {
    if (quote) { if (ch === quote) quote = ''; else w += ch; continue; }
    if (ch === '"' || ch === "'") { quote = ch; inWord = true; continue; }
    if (/\s/.test(ch)) { if (inWord) words.push(w); w = ''; inWord = false; continue; }
    w += ch; inWord = true;
  }
  if (quote) return null;
  if (inWord) words.push(w);
  return words;
}

// a word after git's verb: -O opens files in a pager (git grep), alone or
// bundled with other short flags, and a
// long option is refused when it starts any of GIT_LONG. The verb comes
// first, so git's own -c and -p never reach here.
function gitFlagOk(a: string): boolean {
  if (/^-[^-]*O/.test(a)) return false;   // -O, and -O bundled: -iOrm
  if (!a.startsWith('--') || a === '--') return true;
  const name = a.split('=')[0];
  return !GIT_LONG.some(l => l.startsWith(name));
}

// --- where a reviewer may read: inside the repository only ---------------

/**
 * Whether [word] may name a file outside [root]: an absolute path, one
 * from ~, or one that climbs out with .., resolved from [cwd]. A plain
 * path counts when it exists outside [root] (one that names no file, a
 * pattern say, reads nothing). One with a wildcard counts when its
 * deepest existing directory is outside [root], since a shell or a glob
 * would expand it there; with .. as well, or a brace list a shell would
 * expand ({/etc/passwd,x}), it always counts.
 */
export function outsideRoot(word: string, root: string, cwd = root): boolean {
  if (/\{[^}]*(,|\.\.)[^}]*\}/.test(word)) return true;
  const v = word.replace(/^--?[A-Za-z][\w-]*=/, '');   // --path=/x: the value
  if (!(v.startsWith('/') || v.startsWith('~') || /(^|\/)\.\.(\/|$)/.test(v))) return false;
  const wild = /[*?[]/.test(v);
  if (wild && /\.\./.test(v)) return true;
  const fixed = wild ? v.slice(0, v.search(/[*?[]/)).replace(/[^/]*$/, '') || '/' : v;
  let p = resolve(cwd, fixed.startsWith('~') ? homedir() + fixed.slice(1) : fixed);
  if (wild) while (!existsSync(p) && p !== dirname(p)) p = dirname(p);
  else if (!existsSync(p)) return false;
  const real = (x: string) => { try { return realpathSync(x); } catch { return x; } };
  const rel = relative(real(root), real(p));
  return rel.startsWith('..') || isAbsolute(rel);
}

// every string in a tool's input, however deep
function strings(o: unknown, out: string[] = []): string[] {
  if (typeof o === 'string') out.push(o);
  else if (Array.isArray(o)) o.forEach(x => strings(x, out));
  else if (o && typeof o === 'object') Object.values(o).forEach(x => strings(x, out));
  return out;
}

/**
 * Whether a reviewer may run [command]: read-only, nothing a shell would
 * interpret, and, given the repository's [root], no file outside it.
 */
export function readOnlyCommand(command: string, root?: string, cwd?: string): boolean {
  const c = command.trim();
  if (!c || SHELL_SYNTAX.test(c)) return false;
  const words = shellWords(c);
  if (!words?.length) return false;
  if (root && words.some(w => outsideRoot(w, root, cwd))) return false;
  const [prog, ...args] = words;
  if (prog === 'git') {
    if (!GIT_READS.has(args[0]) && !(args[0] === 'branch' && args.length === 2 && args[1] === '--show-current')) return false;
    return args.slice(1).every(gitFlagOk);
  }
  if (prog === 'gh') return args[0] === 'pr' && GH_PR_READS.has(args[1]) && !args.some(a => /^--?w(eb)?$/.test(a));
  if (!PROGRAMS.has(prog)) return false;
  const bad = RUNS_OR_WRITES[prog];
  return !bad || !args.some(a => bad.test(a));
}

// Claude's read-only tools, and Antigravity's tools by their titles
const READ_TOOLS = new Set(['Read', 'Grep', 'Glob', 'LS', 'NotebookRead', 'TodoWrite']);
const READ_TITLE = /^(read|view|list|search|grep|find|glob|open|show|look)\b/i;

/**
 * The answer to a reviewer's permission request: allow what only reads,
 * and given the repository's [root], only inside it; deny the rest.
 */
export function reviewerVerdict(tool: string, input: string, root?: string, cwd?: string): 'allow' | 'deny' {
  let o: any = null;
  try { o = JSON.parse(input); } catch { /* not JSON */ }
  // Claude's Bash and ACP agents say command; Antigravity says CommandLine
  const raw = o?.command ?? o?.CommandLine;
  const command = typeof raw === 'string' ? raw
    : Array.isArray(raw) && raw.every((x: unknown) => typeof x === 'string') ? raw.join(' ') : null;
  if (tool === 'Bash' || command !== null) return command !== null && readOnlyCommand(command, root, cwd) ? 'allow' : 'deny';
  if (root && strings(o).some(w => outsideRoot(w, root, cwd))) return 'deny';
  if (READ_TOOLS.has(tool)) return 'allow';
  if (/^(Write|Edit|MultiEdit|NotebookEdit)$/.test(tool)) return 'deny';
  return READ_TITLE.test(tool) && !/\b(write|edit|delete|remove|create|run|exec)/i.test(tool) ? 'allow' : 'deny';
}

// --- prompts and the reviewer's answer ------------------------------------

export interface Finding {
  id: number; severity: string; file?: string; line?: number; issue: string; fix?: string;
  status?: string;   // a later round's word on it: fixed, open, withdrawn
}
export interface Verdict { verdict: 'pass' | 'changes'; findings: Finding[]; summary: string }

export const REVIEW_SYSTEM_PROMPT =
  'You are a peer code reviewer. Another coding agent wrote the change you are shown, and you review it read-only: ' +
  'you can read files and run read-only git and gh commands, and nothing else. Report only real problems: ' +
  'correctness bugs, security holes, broken project rules, and risky changes with no tests. Skip style and taste ' +
  'unless the project rules ask for them. Be specific: file, line, what breaks and how to fix it.';

const BLOCK_RULES =
  'End your answer with exactly one fenced block tagged review, holding JSON:\n' +
  '```review\n{"verdict":"pass"|"changes","summary":"one or two sentences","findings":[{"id":1,"severity":"blocker"|"major"|"minor","file":"path","line":12,"issue":"what breaks","fix":"how to fix it","status":"open"|"fixed"|"withdrawn"}]}\n```\n' +
  'Give "pass" only when no blocker or major finding is still open. Keep a finding\'s id across rounds.';

export function firstPrompt(o: {
  range: string; stat: string; diff: string; cut: boolean; uncommitted: boolean;
  pr?: { number: number; title: string; body: string; url: string }; rules: string; focus?: string; rounds: number;
}): string {
  return [
    // Antigravity takes no system prompt: the role rides the first turn
    REVIEW_SYSTEM_PROMPT,
    o.pr ? `Review pull request #${o.pr.number}: ${o.pr.title}\n${o.pr.url}\n\n${o.pr.body.trim() || '(no description)'}` : 'Review this change.',
    `The change is ${o.range}${o.uncommitted ? ', including the uncommitted work in the tree' : ''}. You have up to ${o.rounds} round${o.rounds === 1 ? '' : 's'}: the author answers your findings and you check again.`,
    o.focus ? `Look especially at: ${o.focus}` : '',
    o.rules ? `The project's rules:\n<rules>\n${o.rules}\n</rules>` : '',
    `Files changed:\n${o.stat.trim() || '(none)'}`,
    `The diff${o.cut ? ` (cut at ${DIFF_MAX} characters: read the rest with git diff yourself)` : ''}:\n\`\`\`diff\n${o.diff}\n\`\`\``,
    BLOCK_RULES,
  ].filter(Boolean).join('\n\n');
}

export function nextPrompt(o: { round: number; rounds: number; reply: string; diff: string; cut: boolean }): string {
  return [
    `Round ${o.round} of ${o.rounds}. The author worked through your findings.`,
    `What the author said:\n<reply>\n${o.reply.trim() || '(nothing)'}\n</reply>`,
    o.diff.trim()
      ? `What changed since your last look${o.cut ? ` (cut at ${DIFF_MAX} characters)` : ''}:\n\`\`\`diff\n${o.diff}\n\`\`\``
      : 'Nothing in the tree changed since your last look.',
    'Check each open finding: mark it fixed, still open, or withdrawn if the author showed it was wrong. Raise a new one only if this change brought it in.',
    BLOCK_RULES,
  ].join('\n\n');
}

// a denied request can end the reviewer's turn (Antigravity's does): it is
// told why and goes on, without spending its one retry
export const DENIED_PROMPT =
  'A command you asked for was denied. As a reviewer you may run one read-only git, gh or file command at a time, ' +
  'with no &&, pipes, redirection or $(...). Go on with the review, and end with the ```review block.';
const DENIED_NUDGES = 4;
export const UNREADABLE_PROMPT = 'Your answer had no ```review block I could read. Answer again with only that block.';

/** The reviewer's verdict from its answer: the last ```review (or ```json) block's JSON. */
export function parseVerdict(answer: string): Verdict | null {
  const blocks = [...answer.matchAll(/```(?:review|json)\s*\n([\s\S]*?)```/g)];
  for (const b of blocks.reverse()) {
    let o: any;
    try { o = JSON.parse(b[1]); } catch { continue; }
    if (o?.verdict !== 'pass' && o?.verdict !== 'changes') continue;
    const findings: Finding[] = (Array.isArray(o.findings) ? o.findings : []).flatMap((f: any, i: number) => {
      if (!f || typeof f.issue !== 'string' || !f.issue.trim()) return [];
      return [{
        id: Number.isInteger(f.id) ? f.id : i + 1,
        severity: ['blocker', 'major', 'minor'].includes(f.severity) ? f.severity : 'major',
        ...(typeof f.file === 'string' && f.file ? { file: f.file } : {}),
        ...(Number.isInteger(f.line) && f.line > 0 ? { line: f.line } : {}),
        issue: f.issue.trim(),
        ...(typeof f.fix === 'string' && f.fix.trim() ? { fix: f.fix.trim() } : {}),
        ...(['open', 'fixed', 'withdrawn'].includes(f.status) ? { status: f.status } : {}),
      }];
    });
    return { verdict: o.verdict, findings, summary: typeof o.summary === 'string' ? o.summary.trim() : '' };
  }
  return null;
}

const open = (f: Finding) => f.status !== 'fixed' && f.status !== 'withdrawn';
const where = (f: Finding) => (f.file ? ` \`${f.file}${f.line ? `:${f.line}` : ''}\`` : '');

/** The author's turn: the findings still open, to fix or answer. */
export function authorPrompt(name: string, round: number, rounds: number, v: Verdict): string {
  const list = v.findings.filter(open).map(f =>
    `${f.id}. **${f.severity}**${where(f)}: ${f.issue}${f.fix ? `\n   Fix: ${f.fix}` : ''}`).join('\n');
  return [
    `Peer review from ${name}, round ${round} of ${rounds}.${v.summary ? ` ${v.summary}` : ''}`,
    list,
    'Work through each finding: fix it, or say briefly why it is wrong. Commit as this project usually does. ' +
    `When your turn ends, ${name} checks again${round + 1 >= rounds ? ' for the last time' : ''}. Answer each finding by its number.`,
  ].join('\n\n');
}

/** The PR comment a passing review leaves. */
export function passComment(o: { name: string; model?: string; rounds: number; seen: Finding[]; summary: string }): string {
  const settled = o.seen.map(f => `- ${f.severity}${where(f)}: ${f.issue} (${f.status === 'withdrawn' ? 'withdrawn' : 'fixed'})`);
  return [
    `**Peer review: pass.** Reviewed by ${o.name}${o.model ? ` (${o.model})` : ''} in ${o.rounds} round${o.rounds === 1 ? '' : 's'}, run by reins.`,
    o.summary,
    settled.length ? `Raised and settled:\n${settled.join('\n')}` : 'Nothing was raised.',
  ].filter(Boolean).join('\n\n');
}

// --- the loop -----------------------------------------------------------

export interface ReviewBlock {
  id: string; reviewer: ReviewerKind; model?: string; round: number; rounds: number;
  status: 'reviewing' | 'author' | 'pass' | 'cap' | 'stopped' | 'failed';
  verdict?: 'pass' | 'changes'; summary?: string; findings?: Finding[];
  pr?: number; comment?: string; detail?: string;
}

export interface Author { cwd: string; kind: 'claude' | 'antigravity' }

export interface ReviewDeps {
  /** Starts a reviewer of [kind] in [cwd], or says why it cannot. */
  startReviewer(key: string, kind: ReviewerKind, cwd: string): Promise<{ session: DriverSession; model?: string } | { error: string }>;
  /** A content block into the author's log. */
  emit(key: string, content: string): void;
  /** A turn to the author; false when it cannot take one. */
  sendAuthor(key: string, text: string): boolean;
  run?: Run;
  newId?: () => string;
  say?: (line: string) => void;
}

interface Review {
  id: string; key: string; cwd: string; top: string; args: ReviewArgs; reviewer: ReviewerKind; name: string; model?: string;
  session: DriverSession; round: number; base: string; last: string;
  pr?: { number: number; title: string; body: string; url: string };
  phase: 'starting' | 'reviewing' | 'author' | 'over';
  answer: string; reply: string; retried: boolean; seen: Map<number, Finding>;
  heard: boolean;   // the reviewer did something since its last prompt: a turn end counts
  denied: boolean;   // it was denied something since its last prompt
  nudges: number;    // DENIED_PROMPTs sent
}

const NAMES: Record<ReviewerKind, string> = { neon: 'Neon', claude: 'Claude' };

export class Reviews {
  private byKey = new Map<string, Review>();
  // being set up, each start by its own token: a stop now cancels it, and
  // a start cancelled and asked for again never mistakes the new one for its own
  private starting = new Map<string, object>();
  private run: Run;

  constructor(private d: ReviewDeps) { this.run = d.run ?? runFile; }

  /** Whether [key]'s author has a review going. */
  has(key: string): boolean { return this.byKey.has(key) || this.starting.has(key); }

  /** "/review ..." on the author [key]: start a review, or stop one. */
  command(key: string, author: Author, cmd: { start: ReviewArgs } | { stop: true }): void {
    if ('stop' in cmd) {
      const r = this.byKey.get(key);
      if (!r && this.starting.delete(key)) return this.note(key, 'review cancelled');
      if (!r) return this.note(key, 'no review is running');
      return this.end(r, 'stopped', 'stopped by you');
    }
    if (this.has(key)) return this.note(key, 'a review is already running: /review stop ends it');
    const token = {};
    this.starting.set(key, token);
    this.note(key, 'starting a review');
    void this.start(key, author, cmd.start, token)
      .catch(e => this.note(key, `review not started: ${errLine(e)}`))
      .finally(() => { if (this.starting.get(key) === token) this.starting.delete(key); });
  }

  private async start(key: string, author: Author, args: ReviewArgs, token: object): Promise<void> {
    const reviewer: ReviewerKind = args.reviewer ?? (author.kind === 'claude' ? 'neon' : 'claude');
    const g = (a: string[]) => git(author.cwd, a, {}, this.run).then(s => s.trim());
    const top = await g(['rev-parse', '--show-toplevel']).catch(() => '');
    if (!top) return this.note(key, `review not started: ${author.cwd} is not a git repository`);
    const pr = args.pr ? await this.prOf(author.cwd, args.pr) : undefined;
    if (args.pr && !pr) return this.note(key, `review not started: gh could not read PR #${args.pr} here`);
    const baseRef = args.base ?? pr?.base ?? await this.defaultBase(author.cwd);
    const base = await g(['merge-base', baseRef, 'HEAD']).catch(() => '');
    if (!base) return this.note(key, `review not started: no merge base with ${baseRef}`);
    const now = await this.snapshot(author.cwd);
    const stat = await g(['diff', '--no-ext-diff', '--no-textconv', '--stat', base, now]).catch(() => '');
    if (!stat.trim()) return this.note(key, `review not started: nothing changed since ${baseRef}`);
    const full = await g(['diff', '--no-ext-diff', '--no-textconv', base, now]).catch(() => '');
    const head = await g(['rev-parse', 'HEAD']);
    if (this.starting.get(key) !== token) return;   // cancelled while it was set up
    const started = await this.d.startReviewer(key, reviewer, author.cwd);
    if ('error' in started) return this.note(key, `review not started: ${started.error}`);
    if (this.starting.get(key) !== token) { started.session.kill(); return; }
    const r: Review = {
      id: this.d.newId?.() ?? `rv${Date.now().toString(36)}`, key, cwd: author.cwd, top, args, reviewer, name: NAMES[reviewer],
      model: started.model, session: started.session, round: 1, base, last: now,
      ...(pr ? { pr: { number: args.pr!, title: pr.title, body: pr.body, url: pr.url } } : {}),
      phase: 'reviewing', answer: '', reply: '', retried: false, seen: new Map(), heard: false, denied: false, nudges: 0,
    };
    this.byKey.set(key, r);
    this.listen(r);
    this.block(r, { status: 'reviewing', detail: `reviewing ${baseRef}...${head.slice(0, 8)}${now !== head ? ' and uncommitted work' : ''}` });
    const cut = full.length > DIFF_MAX;
    r.session.send(firstPrompt({
      range: `${base.slice(0, 12)}..${now === head ? head.slice(0, 12) : 'the working tree'}`, stat, diff: cut ? full.slice(0, DIFF_MAX) : full, cut,
      uncommitted: now !== head, pr: r.pr, rules: this.rules(top), focus: args.focus, rounds: args.rounds,
    }));
  }

  // the reviewer's events: its text makes the answer, its turn end reads it
  private listen(r: Review): void {
    const s = r.session.events;
    s.on('output', ({ content }: { content: string }) => {
      r.heard = true;
      let o: any;
      try { o = JSON.parse(content); } catch { return; }
      if (typeof o?.text === 'string' && r.phase === 'reviewing') r.answer += `${o.text}\n`;
    });
    s.on('permission-request', ({ reqId, tool, input }: { reqId: string; tool: string; input: string }) => {
      const v = reviewerVerdict(tool, input, r.top, r.cwd);
      if (v === 'deny') { r.denied = true; this.d.say?.(`review ${r.id}: denied ${tool} ${input.slice(0, 120)}`); }
      r.session.answerPermission(reqId, v);
    });
    s.on('turn', ({ working }: { working: boolean }) => { if (working) r.heard = true; else this.reviewerDone(r); });
    s.on('status', ({ status, detail }: { status: string; detail: string }) => {
      if (status === 'running' && /^turn /.test(detail)) {
        if (/^turn failed/.test(detail)) return this.end(r, 'failed', `${r.name} failed: ${detail.slice(12)}`);
        return this.reviewerDone(r);
      }
      if (status === 'failed' || status === 'killed' || status === 'done') {
        if (r.phase !== 'over') this.end(r, 'failed', `${r.name} ended${detail ? `: ${detail}` : ''}`);
      }
    });
  }

  // the reviewer's turn is over: read its verdict, and pass or hand it on
  private reviewerDone(r: Review): void {
    // an idle report from before it took the prompt is no answer
    if (r.phase !== 'reviewing' || !r.heard) return;
    r.heard = false;
    const v = parseVerdict(r.answer);
    const denied = r.denied;
    r.denied = false;
    if (!v && denied && r.nudges < DENIED_NUDGES) {
      r.nudges++;
      r.session.send(DENIED_PROMPT);
      return;
    }
    if (!v) {
      if (r.retried) return this.end(r, 'failed', `${r.name}'s answer had no verdict to read`, r.answer.trim().slice(-2000));
      r.retried = true;
      r.answer = '';
      r.session.send(UNREADABLE_PROMPT);
      return;
    }
    r.answer = '';
    r.retried = false;
    for (const f of v.findings) r.seen.set(f.id, { ...r.seen.get(f.id), ...f });
    const left = v.findings.filter(open);
    const blocking = left.filter(f => f.severity !== 'minor');
    if (v.verdict === 'pass' || !blocking.length) return void this.pass(r, v);
    if (r.round >= r.args.rounds) return this.end(r, 'cap', `${blocking.length} still open after ${r.round} round${r.round === 1 ? '' : 's'}: over to you`, undefined, v);
    r.phase = 'author';
    r.reply = '';
    this.block(r, { status: 'author', verdict: v.verdict, summary: v.summary, findings: v.findings });
    if (!this.d.sendAuthor(r.key, authorPrompt(r.name, r.round, r.args.rounds, { ...v, findings: left }))) {
      this.end(r, 'failed', 'the author could not take the findings');
    }
  }

  /** The author's output, while it answers findings: its reply to the reviewer. */
  authorOutput(key: string, content: string): void {
    const r = this.byKey.get(key);
    if (r?.phase !== 'author') return;
    let o: any;
    try { o = JSON.parse(content); } catch { return; }
    if (typeof o?.text === 'string' && r.reply.length < REPLY_MAX) r.reply = `${r.reply}${o.text}\n`.slice(0, REPLY_MAX);
  }

  /** The author's turn ended: the reviewer checks again. */
  authorTurnEnded(key: string): void {
    const r = this.byKey.get(key);
    if (r?.phase !== 'author') return;
    r.phase = 'reviewing';
    r.round++;
    void (async () => {
      const now = await this.snapshot(r.cwd);
      const delta = await git(r.cwd, ['diff', '--no-ext-diff', '--no-textconv', r.last, now], {}, this.run).catch(() => '');
      r.last = now;
      if (r.phase !== 'reviewing') return;
      this.block(r, { status: 'reviewing', detail: `round ${r.round}` });
      const cut = delta.length > DIFF_MAX;
      r.heard = false;
      r.session.send(nextPrompt({ round: r.round, rounds: r.args.rounds, reply: r.reply, diff: cut ? delta.slice(0, DIFF_MAX) : delta, cut }));
    })().catch(e => this.end(r, 'failed', `round ${r.round} not sent: ${errLine(e)}`));
  }

  /** The author session ended: its review goes with it. */
  authorEnded(key: string): void {
    this.starting.delete(key);
    const r = this.byKey.get(key);
    if (r) this.end(r, 'stopped', 'the session ended');
  }

  /** Every review ends (the harness is stopping). */
  stopAll(): void {
    this.starting.clear();
    for (const r of [...this.byKey.values()]) this.end(r, 'stopped', 'the harness stopped');
  }

  private async pass(r: Review, v: Verdict): Promise<void> {
    r.phase = 'over';
    this.byKey.delete(r.key);
    r.session.kill();
    let comment: string | undefined;
    let detail = `passed in ${r.round} round${r.round === 1 ? '' : 's'}`;
    const unpushed = r.pr && r.args.comment ? await this.notOnPr(r) : null;
    if (unpushed) detail += `; no PR comment: ${unpushed}`;
    else if (r.pr && r.args.comment) {
      const body = passComment({ name: r.name, model: r.model, rounds: r.round, seen: [...r.seen.values()], summary: v.summary });
      const dir = mkdtempSync(join(tmpdir(), 'reins-review-'));
      try {
        const file = join(dir, 'comment.md');
        writeFileSync(file, body, { mode: 0o600 });
        const out = await this.run('gh', ['pr', 'comment', String(r.pr.number), '--body-file', file], { cwd: r.cwd, timeout: 60_000 });
        comment = out.stdout.trim().split('\n').find(l => l.startsWith('https://')) ?? r.pr.url;
        detail += `; commented on #${r.pr.number}`;
      } catch (e) { detail += `; the PR comment failed: ${errLine(e)}`; }
      finally { rmSync(dir, { recursive: true, force: true }); }
    }
    this.block(r, { status: 'pass', verdict: 'pass', summary: v.summary, findings: v.findings, ...(comment ? { comment } : {}), detail });
  }

  private end(r: Review, status: 'cap' | 'stopped' | 'failed', detail: string, answer?: string, v?: Verdict): void {
    if (r.phase === 'over') return;
    r.phase = 'over';
    this.byKey.delete(r.key);
    r.session.kill();
    this.block(r, {
      status, detail, ...(v ? { verdict: v.verdict, summary: v.summary, findings: v.findings } : {}),
      ...(answer ? { summary: answer } : {}),
    });
  }

  private block(r: Review, b: Partial<ReviewBlock> & { status: ReviewBlock['status'] }): void {
    const out: ReviewBlock = { id: r.id, reviewer: r.reviewer, ...(r.model ? { model: r.model } : {}), round: r.round, rounds: r.args.rounds,
      ...(r.pr ? { pr: r.pr.number } : {}), ...b };
    this.d.emit(r.key, JSON.stringify({ review: out }));
  }

  private note(key: string, text: string): void { this.d.emit(key, JSON.stringify({ note: text })); }

  // The working tree as a tree object, so later rounds diff against it:
  // tracked changes and new files .gitignore lets in, written through a
  // throwaway index so the author's own index is untouched. HEAD when the
  // tree has nothing HEAD lacks.
  private async snapshot(cwd: string): Promise<string> {
    const head = (await git(cwd, ['rev-parse', 'HEAD'], {}, this.run)).trim();
    const dir = mkdtempSync(join(tmpdir(), 'reins-review-'));
    try {
      const env = { ...process.env, GIT_INDEX_FILE: join(dir, 'index') };
      await git(cwd, ['read-tree', 'HEAD'], { env }, this.run);
      await git(cwd, ['add', '-A'], { env, timeout: 60_000 }, this.run);
      const tree = (await git(cwd, ['write-tree'], { env }, this.run)).trim();
      const headTree = (await git(cwd, ['rev-parse', 'HEAD^{tree}'], {}, this.run)).trim();
      return tree && tree !== headTree ? tree : head;
    } catch { return head; }
    finally { rmSync(dir, { recursive: true, force: true }); }
  }

  private async defaultBase(cwd: string): Promise<string> {
    const head = (await git(cwd, ['symbolic-ref', '--short', 'refs/remotes/origin/HEAD'], {}, this.run).catch(() => '')).trim();
    if (head) return head;
    for (const b of ['origin/main', 'origin/master', 'main', 'master']) {
      if ((await git(cwd, ['rev-parse', '--verify', '--quiet', b], {}, this.run).catch(() => '')).trim()) return b;
    }
    return 'HEAD~1';
  }

  // why the PR does not hold what was reviewed, or null when it does: its
  // head is this tree's HEAD and nothing is left uncommitted
  private async notOnPr(r: Review): Promise<string | null> {
    const pr = r.pr!.number;
    try {
      const out = await this.run('gh', ['pr', 'view', String(pr), '--json', 'headRefOid'], { cwd: r.cwd, timeout: 30_000 });
      const head = String(JSON.parse(out.stdout)?.headRefOid ?? '');
      const here = (await git(r.cwd, ['rev-parse', 'HEAD'], {}, this.run)).trim();
      if (head !== here) return `#${pr}'s head is ${head.slice(0, 8) || 'unknown'}, and this tree is at ${here.slice(0, 8)} (push the fixes, then comment)`;
      const dirty = (await git(r.cwd, ['status', '--porcelain'], {}, this.run)).trim();
      if (dirty) return 'the fixes are not committed and pushed';
      return null;
    } catch (e) { return `could not check #${pr}: ${errLine(e)}`; }
  }

  private async prOf(cwd: string, n: number): Promise<{ title: string; body: string; url: string; base: string } | undefined> {
    try {
      const out = await this.run('gh', ['pr', 'view', String(n), '--json', 'title,body,url,baseRefName'], { cwd, timeout: 30_000 });
      const o = JSON.parse(out.stdout);
      if (typeof o?.url !== 'string') return undefined;
      const base = typeof o.baseRefName === 'string' && o.baseRefName ? o.baseRefName : 'main';
      // the PR's base as this clone knows it: the remote's copy when there is one
      const remote = (await git(cwd, ['rev-parse', '--verify', '--quiet', `origin/${base}`], {}, this.run).catch(() => '')).trim();
      return { title: String(o.title ?? ''), body: String(o.body ?? ''), url: o.url, base: remote ? `origin/${base}` : base };
    } catch { return undefined; }
  }

  // the project's rules: its CLAUDE.md and AGENTS.md, cut short
  private rules(top: string): string {
    const parts: string[] = [];
    for (const f of ['CLAUDE.md', 'AGENTS.md']) {
      try { parts.push(`# ${f}\n${readFileSync(join(top, f), 'utf8')}`); } catch { /* none */ }
    }
    return parts.join('\n\n').slice(0, RULES_MAX);
  }
}
