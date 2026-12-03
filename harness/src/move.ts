// Moving a session to another machine with its work: two pseudo-agents
// that extend the handoff's (handoff.ts) and ride the session routing the
// same way. Their ids begin "handoff-", so the desk keeps none of the
// transcript they relay.
//   handoff-move-export  on the source. Looks at the session and its repo
//                        and says what a move would carry (movePreflight),
//                        then waits. "go": the work is pushed (move-work.ts)
//                        and the transcript sent as chunks, a few at a time
//                        ("more" asks for the next few). "done", once the
//                        target's session is up: the session here ends.
//                        "abort", an end or a long silence before that:
//                        the temporary branch is deleted and the session
//                        here stays exactly as it was.
//   handoff-move-import  on the target. Clones or fetches the project,
//                        checks out the branch (in a worktree when the main
//                        checkout is taken) and restores the uncommitted
//                        work (movePrepared), then takes the chunks as
//                        turns into a file, checks it, and writes the
//                        transcript under its account for that directory.
//
// The transcript is never held in memory: the source reads it from disk a
// block at a time (once for the checksum, once to send), and the target
// appends each chunk to a file beside where the transcript will be, then
// unpacks that through temporary files it renames into place.
import { createHash, randomBytes, type Hash } from 'node:crypto';
import { closeSync, constants, createReadStream, existsSync, mkdirSync, openSync, readdirSync, rmSync, writeSync } from 'node:fs';
import { open, rename, rm, stat } from 'node:fs/promises';
import { basename, dirname, join, relative, resolve, sep } from 'node:path';
import type { Account } from './config.js';
import type { Sid } from './envelope.js';
import { CHUNK_CHARS, ID, OneShot, bundleFiles, canon, isLink, parse, projectSlug } from './handoff.js';
import { hostFor, type ProjectHost } from './hosts.js';
import { MoveRefused, carry, checkWork, dropTemp, publicUrl, relRefusal, rootOk, workState, type Prepared, type Work, type WorkDeps } from './move-work.js';

export const MOVE_EXPORT = 'handoff-move-export';
export const MOVE_IMPORT = 'handoff-move-import';
export const MOVE_AGENTS = new Set([MOVE_EXPORT, MOVE_IMPORT]);
export const MOVE_MAX_BYTES = 200 * 1024 * 1024;
export const MOVE_BLOCK = (CHUNK_CHARS / 4) * 3;   // bytes a chunk carries: each decodes on its own
export const MOVE_WINDOW = 8;                      // chunks sent before the next are asked for
export const MOVE_IDLE_MS = 30 * 60_000;           // an export nobody drives gives up

const mb = (n: number) => `${Math.ceil(n / (1024 * 1024))} MB`;
const inside = (dir: string, root: string) => dir === root || dir.startsWith(root + sep);

// -- the transcript as a stream ---------------------------------------------
// Each file as a JSON line {"rel","size"} and then its bytes.

interface Entry { rel: string; abs: string; size: number }

async function* packed(files: Entry[]): AsyncGenerator<Buffer> {
  for (const f of files) {
    yield Buffer.from(`${JSON.stringify({ rel: f.rel, size: f.size })}\n`);
    if (!f.size) continue;
    // as much as it held when it was measured: a transcript only grows
    const fh = await open(f.abs, constants.O_RDONLY | constants.O_NOFOLLOW);
    try {
      for (let left = f.size; left > 0;) {
        const buf = Buffer.allocUnsafe(Math.min(1 << 20, left));
        const { bytesRead } = await fh.read(buf, 0, buf.length, null);
        if (!bytesRead) throw new Error(`${f.rel} shrank while it was read`);
        yield buf.subarray(0, bytesRead);
        left -= bytesRead;
      }
    } finally { await fh.close(); }
  }
}

async function* blocks(src: AsyncIterable<Buffer>, size: number): AsyncGenerator<Buffer> {
  let parts: Buffer[] = [], have = 0;
  for await (const b of src) {
    parts.push(b); have += b.length;
    while (have >= size) {
      const all = parts.length === 1 ? parts[0] : Buffer.concat(parts);
      yield all.subarray(0, size);
      parts = all.length > size ? [all.subarray(size)] : [];
      have = all.length - size;
    }
  }
  if (have) yield Buffer.concat(parts);
}

// [path]'s lines from [start] for [length] bytes; nl: the line ended in a newline
async function* lines(path: string, start = 0, length = Infinity): AsyncGenerator<{ line: Buffer; nl: boolean }> {
  if (length <= 0) return;
  const rs = createReadStream(path, { start, ...(Number.isFinite(length) ? { end: start + length - 1 } : {}), highWaterMark: 1 << 20 });
  let held: Buffer[] = [];
  for await (const chunk of rs as AsyncIterable<Buffer>) {
    let from = 0;
    for (let at = chunk.indexOf(10, from); at >= 0; at = chunk.indexOf(10, from)) {
      const piece = chunk.subarray(from, at);
      yield { line: held.length ? Buffer.concat([...held, piece]) : piece, nl: true };
      held = []; from = at + 1;
    }
    if (from < chunk.length) held.push(chunk.subarray(from));
  }
  if (held.length) yield { line: Buffer.concat(held), nl: false };
}

async function hashOf(path: string, length = Infinity): Promise<string> {
  const h = createHash('sha256');
  if (length > 0) {
    for await (const b of createReadStream(path, Number.isFinite(length) ? { end: length - 1 } : {}) as AsyncIterable<Buffer>) h.update(b);
  }
  return h.digest('hex');
}

// a transcript line with its cwd moved from [from] to [to], where it was [from]
function moved(line: Buffer, from: string, to: string): Buffer {
  if (from === to || !line.includes('"cwd"')) return line;
  try {
    const o = JSON.parse(line.toString('utf8'));
    if (o && typeof o === 'object' && o.cwd === from) { o.cwd = to; return Buffer.from(JSON.stringify(o)); }
  } catch { /* not JSON: as it is */ }
  return line;
}

async function* told(path: string): AsyncGenerator<string> {
  for await (const { line } of lines(path)) { const s = line.toString('utf8'); if (s.trim()) yield canon(s); }
}

// does [next] keep all of [had] (handoff.ts's rule, read as streams): a
// .jsonl's lines all there first, any other file's bytes all there first
async function keepsAll(had: string, next: string, jsonl: boolean): Promise<boolean> {
  if (!jsonl) {
    const size = (await stat(had)).size;
    return (await stat(next)).size >= size && await hashOf(had) === await hashOf(next, size);
  }
  const b = told(next);
  try {
    for await (const a of told(had)) {
      const n = await b.next();
      if (n.done || n.value !== a) return false;
    }
    return true;
  } finally { await b.return(undefined); }
}

/**
 * Unpack the stream in [spool] under an account dir for project [cwd];
 * files count. As handoff.ts's writeBundle: only the session's own
 * transcript and directory, through no symlink, and an existing file is
 * replaced only by one that holds all of it. Each file is written beside
 * the project dir's others as a temporary one (mode 600) and renamed into
 * place once every file has passed; on a failure none is left.
 */
export async function unpack(spool: string, o: { configDir: string; cwd: string; srcCwd: string; claudeSession: string }): Promise<number> {
  const proj = join(o.configDir, 'projects', projectSlug(o.cwd));
  const checkLinks = (p: string) => {
    let cur = o.configDir;
    for (const seg of relative(o.configDir, p).split('/')) {
      cur = join(cur, seg);
      if (isLink(cur)) throw new Error(`refused: ${cur} is a symlink`);
    }
  };
  const main = join(proj, `${o.claudeSession}.jsonl`);
  checkLinks(main);
  if (existsSync(main)) {
    for await (const { line } of lines(main)) {
      let had: unknown;
      try { had = JSON.parse(line.toString('utf8'))?.sessionId; } catch { continue; }
      if (typeof had !== 'string') continue;
      if (had !== o.claudeSession) throw new Error(`refused: ${main} holds another session (${had})`);
      break;
    }
  }
  const total = (await stat(spool)).size;
  const made: { tmp: string; dest: string; same: boolean }[] = [];
  const src = await open(spool, 'r');
  try {
    for (let at = 0; at < total;) {
      // the entry's header: one short line
      const head = Buffer.alloc(Math.min(8192, total - at));
      await src.read(head, 0, head.length, at);
      const nl = head.indexOf(10);
      let e: any;
      try { e = JSON.parse(head.subarray(0, nl < 0 ? 0 : nl).toString('utf8')); } catch { /* below */ }
      if (nl < 0 || typeof e?.rel !== 'string' || !Number.isSafeInteger(e.size) || e.size < 0 || at + nl + 1 + e.size > total) {
        throw new Error('malformed transcript stream; nothing written');
      }
      const from = at + nl + 1;
      at = from + e.size;
      const norm = relative(proj, join(proj, e.rel));
      if (norm !== `${o.claudeSession}.jsonl` && !norm.startsWith(`${o.claudeSession}/`)) throw new Error(`${e.rel} is not part of session ${o.claudeSession}`);
      const dest = join(proj, norm);
      checkLinks(dest);
      const jsonl = norm.endsWith('.jsonl');
      const tmp = join(proj, `.reins-move-${randomBytes(6).toString('hex')}.tmp`);
      const out = await open(tmp, 'wx', 0o600);
      made.push({ tmp, dest, same: false });
      try {
        if (jsonl) {
          let parts: Buffer[] = [], have = 0;
          const flush = async () => { if (have) await out.write(Buffer.concat(parts)); parts = []; have = 0; };
          for await (const { line, nl: ended } of lines(spool, from, e.size)) {
            const l = line.toString('utf8').trim() ? moved(line, o.srcCwd, o.cwd) : line;
            parts.push(l, ...(ended ? [Buffer.from('\n')] : [])); have += l.length + 1;
            if (have >= 1 << 20) await flush();
          }
          await flush();
        } else {
          for (let pos = from; pos < at;) {
            const buf = Buffer.allocUnsafe(Math.min(1 << 20, at - pos));
            const { bytesRead } = await src.read(buf, 0, buf.length, pos);
            if (!bytesRead) throw new Error('malformed transcript stream; nothing written');
            await out.write(buf.subarray(0, bytesRead));
            pos += bytesRead;
          }
        }
      } finally { await out.close(); }
      if (existsSync(dest)) {
        const same = (await stat(dest)).size === (await stat(tmp)).size && await hashOf(dest) === await hashOf(tmp);
        if (!same && !await keepsAll(dest, tmp, jsonl)) {
          throw new Error(`refused: ${dest} holds what the move does not (it went on here, or is another history); nothing written`);
        }
        made[made.length - 1].same = same;
      }
    }
    if (!made.length) throw new Error('empty transcript stream; nothing written');
    for (const m of made) {
      if (m.same) continue;
      mkdirSync(dirname(m.dest), { recursive: true });
      checkLinks(m.dest);
      await rename(m.tmp, m.dest);
    }
    return made.length;
  } finally {
    await src.close();
    for (const m of made) await rm(m.tmp, { force: true });   // those renamed are gone already
  }
}

// -- the source --------------------------------------------------------------

// A live session as its move sees it. tasks: its background tasks and
// subagents still running, each described.
export interface MovedSession { cwd: string; claudeSession: string; account?: string; idle: boolean; tasks: string[] }

export interface MoveExportDeps extends WorkDeps {
  accounts: Account[];
  hosts: ProjectHost[];
  roots: string[];
  allow: string[] | null;      // moveRemotes
  harnessDir: string;
  /** The live session [of]: null when it is not running here, a string when it cannot be moved. */
  find: (of: Sid) => MovedSession | string | null;
  /** Turns sent to [of] are refused while it moves. */
  hold: (of: Sid, on: boolean) => void;
  /** End [of] for good: the target has it. */
  end: (of: Sid) => void;
  /** [of]'s handoff summary (rollover.ts), for a fresh session elsewhere. */
  summary: (of: Sid) => Promise<string>;
  max?: number; block?: number; window?: number; idleMs?: number;
}

export function movedPreamble(summary: string): string {
  return '[reins] This session carries on from one on another machine, which was closed after its work was moved here: '
    + 'its commits and its uncommitted changes are in this directory. '
    + 'What follows is the handoff summary it wrote; the user\'s message comes after it.\n\n'
    + `<handoff>\n${summary}\n</handoff>`;
}

export class MoveExportSession extends OneShot {
  private o: Record<string, any>;
  private of: Sid | null;
  private phase: 'looking' | 'ready' | 'sending' | 'sent' | 'over' = 'looking';
  private queue: Promise<unknown> = Promise.resolve();
  private held = false;
  private live = false;
  private src: MovedSession | null = null;
  private pushed: { top: string; remote: string; branch: string } | null = null;
  private iter: AsyncGenerator<Buffer> | null = null;
  private i = 0;
  private n = 0;
  private timer: NodeJS.Timeout | null = null;

  constructor(opts: string, controller: string, private d: MoveExportDeps) {
    super();
    this.o = parse(opts);
    const of = this.o.of;
    this.of = of && typeof of.controller === 'string' && typeof of.key === 'string' ? { controller: of.controller, key: of.key } : null;
    queueMicrotask(() => this.step(async () => {
      if (!this.of) throw new Error('no session named to move');
      if (this.of.controller !== controller) throw new Error('that session is another controller\'s');
      await this.preflight();
    }));
  }

  // one thing at a time, in the order asked; a failure ends the move
  private step(f: () => Promise<void>): Promise<void> {
    const p = this.queue.then(async () => {
      if (this.over) return;
      try { await f(); } catch (e: any) { await this.fail(e); }
    });
    this.queue = p;
    return p;
  }

  private async fail(e: any): Promise<void> {
    if (e instanceof MoveRefused) this.out({ moveRefused: { reason: e.reason, ...e.extra } });
    const left = await this.cleanup(false);
    this.end('failed', `${e?.message ?? String(e)}${left}`);
  }

  // back to how it was: the session takes turns again, the temporary
  // branch goes (unless the target says it must stay); what could not be undone
  private async cleanup(keep: boolean): Promise<string> {
    this.phase = 'over';
    if (this.timer) { clearTimeout(this.timer); this.timer = null; }
    if (this.held && this.of) { this.d.hold(this.of, false); this.held = false; }
    await this.iter?.return(undefined).catch(() => {});
    this.iter = null;
    const p = this.pushed;
    this.pushed = null;
    if (!p) return '';
    if (keep) return `; the temporary branch ${p.branch} was left on ${publicUrl(p.remote)}`;
    const why = await dropTemp(this.d, p.top, p.remote, p.branch);
    return why ? `; the temporary branch ${p.branch} could not be deleted from ${publicUrl(p.remote)} (${why}): delete it by hand` : '';
  }

  private watch(): void {
    if (this.timer) clearTimeout(this.timer);
    const ms = this.d.idleMs ?? MOVE_IDLE_MS;
    this.timer = setTimeout(() => void this.step(() => this.fail(new Error(`the move was not carried on within ${Math.round(ms / 60_000)} minutes`))), ms);
    this.timer.unref();
  }

  // the session as it stands; refused while it works or runs anything
  private quiet(): MovedSession {
    const found = this.d.find(this.of!);
    if (typeof found === 'string') throw new MoveRefused('not-movable', found);
    this.live = found !== null;
    const s = found ?? { cwd: String(this.o.cwd ?? ''), claudeSession: String(this.o.claudeSession ?? ''),
      account: typeof this.o.account === 'string' ? this.o.account : undefined, idle: true, tasks: [] };
    if (!s.cwd || !ID.test(s.claudeSession)) throw new MoveRefused('no-conversation', 'the session has no Claude conversation to move');
    if (s.tasks.length) {
      throw new MoveRefused('background', `the session still runs ${s.tasks.length === 1 ? 'a background task' : `${s.tasks.length} background tasks`} (${s.tasks.slice(0, 3).join('; ')}): they would not move with it. Wait for them or stop them first`);
    }
    if (!s.idle) throw new MoveRefused('busy', 'the session is in the middle of a turn; move it once it is idle');
    const host = hostFor(this.d.hosts, s.cwd);
    if (host) {
      throw new MoveRefused('project-host', `the session works under the project host root ${host.root} (${host.ssh}): that mapping is this machine's, and its remote jobs would stay behind. Start a session for the project on the other machine instead`);
    }
    return s;
  }

  private files(s: MovedSession): { files: Entry[]; bytes: number } {
    const got = bundleFiles(this.dir(this.d.accounts, s.account), s.cwd, s.claudeSession);
    const max = this.d.max ?? MOVE_MAX_BYTES;
    if (got.bytes > max) {
      throw new MoveRefused('too-large', `the transcript is too large to move (${mb(got.bytes)}, at most ${mb(max)}); continue in a fresh session there instead`, { bytes: got.bytes });
    }
    return got;
  }

  // where the project is filed: the root it is under, by name, and its
  // path there. Refused here, before anything is pushed, when the target
  // would not take the path (move-work.ts's checkWork holds it to the same
  // rule). The root's name only says which root to prefer there: one the
  // target would not take is not sent.
  private filed(main: string): { root: string; rel: string } {
    const root = this.d.roots.map(r => resolve(r)).find(r => inside(main, r) && main !== r);
    const f = root ? { root: basename(root), rel: relative(root, main).split(sep).join('/') } : { root: '', rel: basename(main) };
    const no = relRefusal(f.rel);
    if (no) throw new MoveRefused('project-path', `${no}; nothing was pushed. Move or rename the project, or start a session for it on the other machine instead`);
    return rootOk(f.root) ? f : { ...f, root: '' };
  }

  private async preflight(): Promise<void> {
    this.events.emit('status', { status: 'running', detail: 'looking at the session and its project' });
    const s = this.quiet();
    const fresh = this.o.fresh === true;
    if (fresh && !this.live) throw new MoveRefused('not-live', 'only a running session can write the summary a fresh one starts from; restart it here first');
    const st = await workState(this.d, s.cwd, this.d);
    const t = fresh ? null : this.files(s);
    const project = this.filed(st.main);
    if (this.over) return;
    this.src = s;
    // the look holds nothing: the session takes turns until the move is
    // confirmed (go), which reads all of this again
    this.out({ movePreflight: {
      cwd: s.cwd, claudeSession: s.claudeSession, account: s.account ?? '', live: this.live, fresh,
      project, remote: publicUrl(st.url), branch: st.branch, head: st.head,
      dirty: st.dirty, push: st.push, ahead: st.ahead, untracked: st.untracked,
      transcript: t ? { bytes: t.bytes, files: t.files.length } : null,
    } });
    this.phase = 'ready';
    this.events.emit('status', { status: 'running', detail: 'ready to move' });
    this.watch();
  }

  private async go(): Promise<void> {
    if (this.phase !== 'ready') return;
    this.phase = 'sending';
    this.events.emit('status', { status: 'running', detail: 'carrying the work' });
    const s = this.quiet();
    // idle as of now, and held from now, with nothing awaited between: no
    // turn slips in. It stays held until the move is done or has failed
    this.d.hold(this.of!, true);
    this.held = true;
    this.src = s;
    const fresh = this.o.fresh === true;
    // the summary first: what it may still touch is carried with the rest
    const summary = fresh ? await this.d.summary(this.of!) : '';
    const st = await workState(this.d, s.cwd, this.d);
    const c = await carry(this.d, st, this.of!.key);
    if (c.temp) this.pushed = { top: st.top, remote: st.pushUrl, branch: c.temp.branch };
    const work: Work = { url: publicUrl(st.url), branch: st.branch, head: st.head, tree: c.tree, ...this.filed(st.main),
      prefix: st.prefix, key: this.of!.key, ...(c.temp ? { temp: c.temp } : {}) };
    this.out({ moveCarried: { work, pushed: c.pushed } });
    if (fresh) {
      this.out({ moveSummary: { preamble: movedPreamble(summary) } });
      this.out({ moveTranscript: { n: 0, sha256: '', bytes: 0, window: 0, claudeSession: '', srcCwd: s.cwd } });
      return this.sent();
    }
    this.events.emit('status', { status: 'running', detail: 'reading the transcript' });
    const { files } = this.files(s);
    const size = this.d.block ?? MOVE_BLOCK;
    const hash = createHash('sha256');
    let bytes = 0, n = 0;
    for await (const b of blocks(packed(files), size)) { hash.update(b); bytes += b.length; n++; }
    if (this.over) return;
    this.n = n;
    this.iter = blocks(packed(files), size);
    this.out({ moveTranscript: { n, sha256: hash.digest('hex'), bytes, window: this.d.window ?? MOVE_WINDOW, claudeSession: s.claudeSession, srcCwd: s.cwd } });
    await this.more();
  }

  private async more(): Promise<void> {
    if (this.phase !== 'sending' || !this.iter) return;
    for (let k = 0; k < (this.d.window ?? MOVE_WINDOW) && this.i < this.n; k++) {
      const b = await this.iter.next();
      if (b.done) throw new Error('the transcript ended early');
      if (this.over) return;
      this.out({ handoffChunk: { i: this.i++, n: this.n, data: b.value.toString('base64') } });
    }
    if (this.i >= this.n) this.sent();
  }

  private sent(): void {
    this.phase = 'sent';
    this.events.emit('status', { status: 'running', detail: 'sent; the session here ends once the target has it' });
  }

  private async done(): Promise<void> {
    if (this.phase !== 'sent') return;
    this.pushed = null;   // the target's to delete, once it has checked the restore
    await this.cleanup(true);
    if (this.live) this.d.end(this.of!);
    this.out({ moveEnded: { ended: this.live } });
    this.end('done', this.live ? 'moved; the session here is closed' : 'moved');
  }

  /**
   * The directory of the session this move is carrying away, from its go
   * until it is done or has failed; null before and after. A restart in
   * between would leave the work on the remote and the session here.
   */
  inFlight(): string | null {
    return !this.over && (this.phase === 'sending' || this.phase === 'sent') ? this.src?.cwd ?? '' : null;
  }

  send(text: string): void {
    const t = text.trim();
    if (this.over || this.phase === 'looking') return;
    this.watch();
    if (t === 'go') void this.step(() => this.go());
    else if (t === 'more') void this.step(() => this.more());
    else if (t === 'done') void this.step(() => this.done());
    else if (t === 'abort' || t === 'abort keep') {
      void this.step(async () => {
        const left = await this.cleanup(t === 'abort keep');
        this.end('failed', `the move was stopped; the session here is as it was${left}`);
      });
    }
  }

  // ended from outside: stopped as an abort is, the temporary branch deleted
  kill(): void {
    if (this.over) return;
    void this.step(async () => {
      const left = await this.cleanup(false);
      this.end('failed', `ended${left}`);
    });
  }
}

// -- the target --------------------------------------------------------------

export interface MoveImportDeps {
  accounts: Account[];
  /** Make the work ready here (move-work.ts's prepare, one at a time). */
  prepare: (w: Work) => Promise<Prepared>;
  max?: number; block?: number;
}

export class MoveImportSession extends OneShot {
  private o: Record<string, any>;
  private n = 0;
  private bytes = 0;
  private next = 0;
  private got = 0;
  private hash: Hash = createHash('sha256');
  private fd: number | null = null;
  private spool = '';
  private cwd = '';
  private writing = false;

  constructor(opts: string, private d: MoveImportDeps) {
    super();
    this.o = parse(opts);
    queueMicrotask(() => void this.begin());
  }

  private async begin(): Promise<void> {
    const o = this.o;
    let work: Work, configDir: string;
    try {
      work = checkWork(o.work);
      configDir = this.dir(this.d.accounts, o.account);
      this.n = Number(o.n); this.bytes = Number(o.bytes);
      const size = this.d.block ?? MOVE_BLOCK, max = this.d.max ?? MOVE_MAX_BYTES;
      if (!Number.isInteger(this.n) || this.n < 0) throw new Error('malformed move: the chunk count');
      if (this.n > 0) {
        if (!ID.test(String(o.claudeSession ?? ''))) throw new Error('bad session id');
        if (!/^[0-9a-f]{64}$/.test(String(o.sha256 ?? ''))) throw new Error('malformed move: the checksum');
        // the stream is the files and a short line for each
        if (!Number.isSafeInteger(this.bytes) || this.bytes < 1 || this.bytes > max + (1 << 20)) throw new Error(`transcript too large (${mb(this.bytes)}, at most ${mb(max)})`);
        if (this.n !== Math.ceil(this.bytes / size)) throw new Error('malformed move: the chunk count does not fit the size');
      }
    } catch (e: any) { return this.end('failed', e?.message ?? String(e)); }
    this.events.emit('status', { status: 'running', detail: 'getting the project ready' });
    let p: Prepared;
    try { p = await this.d.prepare(work); }
    catch (e: any) {
      if (e instanceof MoveRefused) this.out({ moveFailed: { reason: e.reason, ...e.extra } });
      return this.end('failed', e?.message ?? String(e));
    }
    if (this.over) return;
    this.cwd = p.cwd;
    this.out({ movePrepared: { cwd: p.cwd, top: p.top, how: p.how, branch: p.branch, restored: p.restored, note: p.note,
      ...(p.tempLeft ? { tempLeft: p.tempLeft } : {}) } });
    if (this.n === 0) {
      this.out({ handoffImported: { files: 0 } });
      return this.end('done', `ready in ${p.cwd}`);
    }
    try {
      const proj = join(configDir, 'projects', projectSlug(p.cwd));
      if (isLink(join(configDir, 'projects')) || isLink(proj)) throw new Error(`refused: ${proj} is a symlink`);
      mkdirSync(proj, { recursive: true, mode: 0o700 });
      // what an earlier try at this session left
      for (const f of readdirSync(proj)) if (f.startsWith(`.reins-move-${o.claudeSession}.`)) rmSync(join(proj, f), { force: true });
      this.spool = join(proj, `.reins-move-${o.claudeSession}.${randomBytes(6).toString('hex')}.part`);
      this.fd = openSync(this.spool, 'wx', 0o600);
    } catch (e: any) { return this.end('failed', this.said(e)); }
    this.events.emit('status', { status: 'running', detail: `waiting for ${this.n} chunks` });
  }

  /**
   * Where this move is bringing a session to, for as long as it runs; null
   * once it is over. Before the project is ready, its path under a root.
   */
  inFlight(): string | null {
    if (this.over) return null;
    return this.cwd || (typeof this.o.work?.rel === 'string' ? this.o.work.rel : '');
  }

  // a failure once the project is ready says where it is
  private said(e: any): string {
    return `${e?.message ?? String(e)}${this.cwd ? ` (the project is ready in ${this.cwd}; no transcript was written)` : ''}`;
  }

  // however it ends, the partial file goes
  protected end(status: 'done' | 'failed', detail: string): void {
    if (this.fd !== null) { try { closeSync(this.fd); } catch { /* closed */ } this.fd = null; }
    if (this.spool) { rmSync(this.spool, { force: true }); this.spool = ''; }
    super.end(status, detail);
  }

  send(text: string): void {
    if (this.over || this.writing) return;
    if (this.fd === null) return this.end('failed', 'a chunk came before the project was ready; nothing written');
    const piece = text.trim();
    if (piece.length > CHUNK_CHARS) return this.end('failed', this.said(new Error(`chunk too long (${piece.length} characters)`)));
    const buf = Buffer.from(piece, 'base64');
    // base64 decoding drops what it does not know: the length must be what the text says
    if (!buf.length || buf.length !== Math.floor((piece.replace(/=+$/, '').length * 3) / 4) || this.got + buf.length > this.bytes) {
      return this.end('failed', this.said(new Error(`chunk ${this.next + 1} of ${this.n} is not what was sent`)));
    }
    try { writeSync(this.fd, buf); } catch (e) { return this.end('failed', this.said(e)); }
    this.hash.update(buf);
    this.got += buf.length;
    if (++this.next < this.n) return;
    if (this.got !== this.bytes || this.hash.digest('hex') !== this.o.sha256) {
      return this.end('failed', this.said(new Error('the transcript failed its checksum')));
    }
    closeSync(this.fd);
    this.fd = null;
    this.writing = true;
    const spool = this.spool;
    unpack(spool, { configDir: this.dir(this.d.accounts, this.o.account), cwd: this.cwd,
      srcCwd: String(this.o.srcCwd ?? this.cwd), claudeSession: String(this.o.claudeSession) })
      .then(files => {
        this.out({ handoffImported: { files } });
        this.end('done', `wrote ${files} files; ready in ${this.cwd}`);
      }, e => this.end('failed', this.said(e)))
      // ended meanwhile: end() could not know the file was still being read
      .finally(() => rmSync(spool, { force: true }));
  }
}
