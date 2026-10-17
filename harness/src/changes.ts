// A session's changes, read only: the changes pseudo-agent. The app's
// Changes panel starts a short session of it in the session's cwd and reads
// one output: the commits the session made (or a count of the latest, when
// the harness no longer knows the session's start), one commit's diff, or
// the working tree's. Nothing here writes to the repo, pushes or reverts.
//
// The cwd is the controller's, as for any session it starts. git is run so
// that a repo's own config can't run code through it: no fsmonitor, no
// external diff driver, no textconv, no pager.
import { EventEmitter } from 'node:events';
import type { Driver, DriverSession } from './driver.js';
import type { AgentDescriptor, Sid } from './envelope.js';
import { runFile, type Run } from './reports.js';

export const CHANGES_AGENT = 'changes';

// a diff past this many bytes is cut, and the output says so
export const DIFF_MAX = 200_000;
// at most this many commits in a list
export const LIST_MAX = 100;

const SHA = /^[0-9a-f]{7,40}$/;
const SAFE = ['-c', 'core.fsmonitor=false', '-c', 'core.pager=cat', '-c', 'diff.external=', '--no-pager'];

export interface Commit { sha: string; subject: string; author: string; at: number }
export interface ChangesList { commits: Commit[]; since: 'start' | 'count'; dirty: string[] }

// `git log` lines (sha, unix time, author, subject; tab-separated) as commits
export function parseLog(stdout: string): Commit[] {
  const out: Commit[] = [];
  for (const line of stdout.split('\n')) {
    const [sha, at, author, ...rest] = line.split('\t');
    if (!sha || !SHA.test(sha) || rest.length === 0) continue;
    out.push({ sha, at: Number.parseInt(at, 10) || 0, author: author ?? '', subject: rest.join('\t') });
  }
  return out;
}

// `git status --porcelain` lines, as they are (the panel shows them verbatim)
export function parseStatus(stdout: string): string[] {
  return stdout.split('\n').filter(l => l.trim().length > 0);
}

// a diff cut to [max] bytes on a line boundary, and whether it was cut
export function clip(diff: string, max = DIFF_MAX): { diff: string; truncated: boolean } {
  if (Buffer.byteLength(diff) <= max) return { diff, truncated: false };
  let cut = Buffer.from(diff).subarray(0, max).toString('utf8');
  const nl = cut.lastIndexOf('\n');
  if (nl > 0) cut = cut.slice(0, nl + 1);
  return { diff: cut, truncated: true };
}

interface Opts { action: string; of?: Sid; count?: number; sha?: string }
function parseOpts(opts: string): Opts {
  try {
    const o = JSON.parse(opts);
    return o && typeof o === 'object' ? o : { action: '' };
  } catch { return { action: '' }; }
}

// Not an agent: one look, then done. send/permission are ignored.
export class ChangesSession implements DriverSession {
  readonly events = new EventEmitter();
  constructor(private cwd: string, opts: string, private gitStartOf: (of: Sid) => string | undefined,
              private run: Run = runFile) {
    queueMicrotask(() => void this.go(parseOpts(opts)));
  }
  private out(o: unknown) { this.events.emit('output', { content: JSON.stringify(o) }); }
  private end(status: 'done' | 'failed', detail: string) { this.events.emit('status', { status, detail }); }
  private async git(args: string[]): Promise<string> {
    return (await this.run('git', [...SAFE, '-C', this.cwd, ...args],
      { timeout: 30_000, env: { ...process.env, GIT_PAGER: 'cat', GIT_EXTERNAL_DIFF: '' } })).stdout;
  }
  private async go(o: Opts) {
    if (!this.cwd) return this.end('failed', 'no directory to look in');
    this.events.emit('status', { status: 'running', detail: `changes: ${o.action}` });
    try {
      if (o.action === 'list') {
        const start = o.of ? this.gitStartOf(o.of) : undefined;
        const fmt = '--format=%H%x09%at%x09%an%x09%s';
        // the session's own commits when its start is known; else its count of the latest
        const range = start && SHA.test(start) ? [`${start}..HEAD`] : [];
        const n = Math.max(0, Math.min(LIST_MAX, Math.floor(Number(o.count) || 0)));
        const commits = range.length || n > 0
          ? parseLog(await this.git(['log', fmt, `--max-count=${LIST_MAX}`, ...(range.length ? range : [`-n${n}`, 'HEAD'])]))
          : [];
        const dirty = parseStatus(await this.git(['status', '--porcelain']));
        const list: ChangesList = { commits, since: range.length ? 'start' : 'count', dirty };
        this.out({ changes: list });
        return this.end('done', `${commits.length} commits, ${dirty.length} changed files`);
      }
      if (o.action === 'show') {
        if (typeof o.sha !== 'string' || !SHA.test(o.sha)) return this.end('failed', 'not a commit sha');
        const raw = await this.git(['show', '--no-ext-diff', '--no-textconv', '--no-color', '--stat', '--patch',
          '--format=commit %H%nAuthor: %an <%ae>%nDate:   %ad%n%n%w(0,4,4)%B', o.sha]);
        const { diff, truncated } = clip(raw);
        this.out({ diff: { sha: o.sha, text: diff, truncated } });
        return this.end('done', truncated ? 'diff (cut)' : 'diff');
      }
      if (o.action === 'worktree') {
        // staged and unstaged against HEAD; untracked files are named in the status
        const status = parseStatus(await this.git(['status', '--porcelain']));
        let raw = '';
        try { raw = await this.git(['diff', '--no-ext-diff', '--no-textconv', '--no-color', '--stat', '--patch', 'HEAD']); }
        catch { raw = await this.git(['diff', '--no-ext-diff', '--no-textconv', '--no-color', '--stat', '--patch']); }   // no commits yet
        const { diff, truncated } = clip(raw);
        this.out({ worktree: { status, text: diff, truncated } });
        return this.end('done', truncated ? 'working tree (cut)' : 'working tree');
      }
      return this.end('failed', `unknown changes action ${JSON.stringify(o.action)}`);
    } catch (e: any) {
      const msg = String(e?.stderr || e?.message || e).trim().split('\n')[0];
      this.end('failed', /not a git repository/i.test(msg) ? 'not a git repository' : `changes ${o.action} failed: ${msg}`);
    }
  }
  send(): boolean { return false; }
  answerPermission(): void {}
  kill(): void {}
}

// Always registered and listed, so the app knows a machine can show changes.
// [gitStartOf] is the harness's record of a session's start HEAD; set once
// the harness exists (index.ts), unknown until then.
export class ChangesDriver implements Driver {
  readonly type = CHANGES_AGENT;
  gitStartOf: (of: Sid) => string | undefined = () => undefined;
  constructor(private run: Run = runFile) {}
  discover(): Promise<AgentDescriptor[]> {
    return Promise.resolve([{ id: CHANGES_AGENT, type: CHANGES_AGENT, name: 'Session changes', meta: '{}' }]);
  }
  start(_sid: Sid, _agentId: string, cwd: string, opts: string): DriverSession {
    return new ChangesSession(cwd, opts, of => this.gitStartOf(of), this.run);
  }
}
