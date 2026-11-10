// Session handoff: moving a Claude Code transcript between machines or
// accounts through reins alone. Three pseudo-agents ride the session
// routing (as update-harness does), so the ship needs nothing new:
//   handoff-export  reads <configDir>/projects/<slug>/<id>.jsonl and the
//                   <id>/ directory beside it (subagent transcripts),
//                   and emits them as base64 chunks with a checksum
//   handoff-import  takes those chunks as turns, checks them, and writes
//                   them under this machine's account and project path
//   handoff-copy    the same on one machine, between two accounts
import { EventEmitter } from 'node:events';
import { createHash } from 'node:crypto';
import { existsSync, lstatSync, mkdirSync, readdirSync, readFileSync, writeFileSync } from 'node:fs';
import { dirname, join, relative } from 'node:path';
import type { DriverSession } from './driver.js';
import type { Account } from './config.js';

export const HANDOFF_EXPORT = 'handoff-export';
export const HANDOFF_IMPORT = 'handoff-import';
export const HANDOFF_COPY = 'handoff-copy';
export const HANDOFF_AGENTS = new Set([HANDOFF_EXPORT, HANDOFF_IMPORT, HANDOFF_COPY]);
export const HANDOFF_MAX_BYTES = 20 * 1024 * 1024;
export const CHUNK_CHARS = 192 * 1024;   // base64 characters per turn
// the bundle of a capped transcript: its files base64'd in JSON, plus room for names
const BUNDLE_MAX = Math.ceil((HANDOFF_MAX_BYTES * 4) / 3) + 64 * 1024;
// the most chunks such a bundle can need
const MAX_CHUNKS = Math.ceil((BUNDLE_MAX * 4) / 3 / CHUNK_CHARS) + 1;

/** Claude Code's project directory name for a cwd: every non-alphanumeric a dash. */
export function projectSlug(cwd: string): string { return cwd.replace(/[^a-zA-Z0-9]/g, '-'); }

// data: the file's bytes, base64 (a .jsonl is translated after decoding)
export interface Bundle { files: { rel: string; data: string }[] }

export const ID = /^[\w-]+$/;

// every path is lstat'd: a symlink is never followed out of the account dir
export function isLink(p: string): boolean { try { return lstatSync(p).isSymbolicLink(); } catch { return false; } }

function walk(dir: string, base: string, out: { rel: string; abs: string }[]) {
  for (const name of readdirSync(dir)) {
    const p = join(dir, name);
    const st = lstatSync(p);
    if (st.isSymbolicLink()) continue;
    if (st.isDirectory()) walk(p, base, out);
    else if (st.isFile()) out.push({ rel: relative(base, p), abs: p });
  }
}

/** A session's transcript and the files of its sidecar directory in an account dir, with their size in all; nothing is read. */
export function bundleFiles(configDir: string, cwd: string, claudeSession: string): { files: { rel: string; abs: string; size: number }[]; bytes: number } {
  if (!ID.test(claudeSession)) throw new Error(`bad session id ${claudeSession}`);
  const proj = join(configDir, 'projects', projectSlug(cwd));
  const main = join(proj, `${claudeSession}.jsonl`);
  if (!existsSync(main) || isLink(main) || isLink(proj)) throw new Error(`no transcript ${main}`);
  const found = [{ rel: `${claudeSession}.jsonl`, abs: main }];
  const side = join(proj, claudeSession);
  if (existsSync(side) && !isLink(side) && lstatSync(side).isDirectory()) walk(side, proj, found);
  const files = found.map(f => ({ ...f, size: lstatSync(f.abs).size }));
  return { files, bytes: files.reduce((n, f) => n + f.size, 0) };
}

/** A session's transcript and its sidecar directory, from an account dir; sizes are checked before anything is read. */
export function readBundle(configDir: string, cwd: string, claudeSession: string): Bundle {
  const { files, bytes } = bundleFiles(configDir, cwd, claudeSession);
  if (bytes > HANDOFF_MAX_BYTES) throw new Error(`transcript too large to hand off (${bytes} bytes, cap ${HANDOFF_MAX_BYTES})`);
  return { files: files.map(f => ({ rel: f.rel, data: readFileSync(f.abs).toString('base64') })) };
}

/** Each JSON line's cwd moved from [from] to [to], where it was [from]. */
function translate(text: string, from: string, to: string): string {
  if (from === to) return text;
  return text.split('\n').map(line => {
    if (!line.trim()) return line;
    try {
      const o = JSON.parse(line);
      if (o && typeof o === 'object' && o.cwd === from) { o.cwd = to; return JSON.stringify(o); }
    } catch { /* not JSON: as it is */ }
    return line;
  }).join('\n');
}

/** The session id an existing transcript names in its lines, if any. */
function sessionOf(path: string): string | null {
  for (const line of readFileSync(path, 'utf8').split('\n')) {
    try { const o = JSON.parse(line); if (typeof o?.sessionId === 'string') return o.sessionId; } catch { /* next */ }
  }
  return null;
}

// a line as compared: its JSON re-serialized (so key spacing does not
// count), else as it is
export function canon(line: string): string {
  try { return JSON.stringify(JSON.parse(line)); } catch { return line; }
}

/**
 * Whether [next] keeps all of [had]: a .jsonl's lines all there first, in
 * order (each compared as JSON), any other file's bytes all there first.
 * A transcript handed back after it went on elsewhere grows; one that went
 * on here, or another history, does not.
 */
function keepsAll(had: Buffer, next: Buffer, jsonl: boolean): boolean {
  if (!jsonl) return next.length >= had.length && next.subarray(0, had.length).equals(had);
  const lines = (b: Buffer) => b.toString('utf8').split('\n').filter(l => l.trim()).map(canon);
  const a = lines(had), b = lines(next);
  return a.length <= b.length && a.every((l, i) => l === b[i]);
}

/**
 * Write [b] under an account dir for project [cwd]; files count. Only the
 * session's own transcript and its directory are written, through no
 * symlink. An existing file is never lost: it is replaced only by one that
 * holds all of it and more (the same session handed back after it went
 * on), left as it is when the same, and else the whole import is refused
 * before anything is written.
 */
export function writeBundle(b: Bundle, configDir: string, cwd: string, srcCwd: string, claudeSession: string): number {
  if (!ID.test(claudeSession)) throw new Error(`bad session id ${claudeSession}`);
  // checked before anything is decoded: a crafted entry must not reach Buffer.from
  if (!Array.isArray(b?.files) || b.files.some(f => typeof f?.rel !== 'string' || typeof f?.data !== 'string')) {
    throw new Error('malformed bundle: every entry needs a string rel and data');
  }
  const proj = join(configDir, 'projects', projectSlug(cwd));
  for (const f of b.files) {
    const norm = relative(proj, join(proj, f.rel));
    if (norm !== `${claudeSession}.jsonl` && !norm.startsWith(`${claudeSession}/`)) throw new Error(`${f.rel} is not part of session ${claudeSession}`);
  }
  // no symlink anywhere from the account dir down to where a file lands
  const checkLinks = (p: string) => {
    let cur = configDir;
    for (const seg of relative(configDir, p).split('/')) {
      cur = join(cur, seg);
      if (isLink(cur)) throw new Error(`refused: ${cur} is a symlink`);
    }
  };
  const main = join(proj, `${claudeSession}.jsonl`);
  checkLinks(main);
  if (existsSync(main)) {
    const had = sessionOf(main);
    if (had && had !== claudeSession) throw new Error(`refused: ${main} holds another session (${had})`);
  }
  // every file as it will land, checked against what is there before any is written
  const out = b.files.map(f => {
    const p = join(proj, f.rel);
    checkLinks(p);
    const jsonl = f.rel.endsWith('.jsonl');
    const raw = Buffer.from(f.data, 'base64');
    const bytes = jsonl ? Buffer.from(translate(raw.toString('utf8'), srcCwd, cwd)) : raw;
    let same = false;
    if (existsSync(p)) {
      const had = readFileSync(p);
      if (!keepsAll(had, bytes, jsonl)) {
        throw new Error(`refused: ${p} holds what the handoff does not (it went on here, or is another history); nothing written`);
      }
      same = had.equals(bytes);
    }
    return { p, bytes, same };
  });
  for (const { p, bytes, same } of out) {
    if (same) continue;
    mkdirSync(dirname(p), { recursive: true });
    checkLinks(p);
    writeFileSync(p, bytes, { mode: 0o600 });
  }
  return b.files.length;
}

/** [data] as base64 pieces of at most [size] characters, and its sha256. */
export function chunk(data: Buffer, size = CHUNK_CHARS): { pieces: string[]; sha256: string } {
  const b64 = data.toString('base64');
  const pieces: string[] = [];
  for (let i = 0; i < b64.length; i += size) pieces.push(b64.slice(i, i + size));
  return { pieces, sha256: createHash('sha256').update(data).digest('hex') };
}

/** The data again, or null if a piece is missing or the checksum does not match. */
export function joinChunks(pieces: (string | undefined)[], sha256: string): Buffer | null {
  if (pieces.some(p => p === undefined)) return null;
  const data = Buffer.from(pieces.join(''), 'base64');
  return createHash('sha256').update(data).digest('hex') === sha256 ? data : null;
}

export function parse(opts: string): Record<string, any> {
  try { const o = JSON.parse(opts); return o && typeof o === 'object' ? o : {}; } catch { return {}; }
}

export abstract class OneShot implements DriverSession {
  readonly events = new EventEmitter();
  protected over = false;
  protected out(o: object) { if (!this.over) this.events.emit('output', { content: JSON.stringify(o) }); }
  protected end(status: 'done' | 'failed', detail: string) {
    if (this.over) return;
    this.out({ text: detail });
    this.over = true;
    this.events.emit('status', { status, detail });
  }
  protected dir(accounts: Account[], id: unknown): string {
    // no account named means the first configured one, as a Claude session does
    const a = (typeof id === 'string' && id) ? accounts.find(x => x.id === id) : accounts[0];
    if (!a) throw new Error(`unknown account ${String(id)}`);
    return a.configDir;
  }
  send(_text: string): void {}
  answerPermission(): void {}
  kill(): void { this.end('failed', 'ended'); }
}

/** Reads a transcript and sends it as chunks, then a checksum. */
export class ExportSession extends OneShot {
  constructor(opts: string, accounts: Account[], size = CHUNK_CHARS) {
    super();
    const o = parse(opts);
    queueMicrotask(() => {
      this.events.emit('status', { status: 'running', detail: 'reading the transcript' });
      try {
        const data = Buffer.from(JSON.stringify(readBundle(this.dir(accounts, o.account), String(o.cwd ?? ''), String(o.claudeSession ?? ''))));
        if (data.length > BUNDLE_MAX) throw new Error(`transcript too large to hand off (${data.length} bytes bundled)`);
        const { pieces, sha256 } = chunk(data, size);
        pieces.forEach((data, i) => this.out({ handoffChunk: { i, n: pieces.length, data } }));
        this.out({ handoffReady: { n: pieces.length, sha256, bytes: data.length } });
        this.end('done', `sent ${data.length} bytes in ${pieces.length} chunks`);
      } catch (e: any) { this.end('failed', e?.message ?? String(e)); }
    });
  }
}

/** Takes chunks as turns; once all are in and check out, writes the transcript here. */
export class ImportSession extends OneShot {
  private pieces: (string | undefined)[];
  constructor(opts: string, private accounts: Account[]) {
    super();
    this.o = parse(opts);
    // checked before anything is allocated for it
    const n = Number(this.o.n);
    const cwd = String(this.o.cwd ?? '');
    this.refusal = !cwd || !existsSync(cwd) ? `project missing on this machine: ${cwd}`
      : !Number.isInteger(n) || n < 1 ? 'no chunks expected'
      : n > MAX_CHUNKS ? `too many chunks (${n}, at most ${MAX_CHUNKS})`
      : !ID.test(String(this.o.claudeSession ?? '')) ? 'bad session id' : null;
    this.pieces = this.refusal ? [] : new Array(n).fill(undefined);
    queueMicrotask(() => {
      if (this.refusal) return this.end('failed', this.refusal);
      if (!this.over) this.events.emit('status', { status: 'running', detail: `waiting for ${this.pieces.length} chunks` });
    });
  }
  private o: Record<string, any>;
  private refusal: string | null;
  private next = 0;
  send(text: string): void {
    if (this.over || this.refusal || this.next >= this.pieces.length) return;
    const piece = text.trim();
    if (piece.length > CHUNK_CHARS) return this.end('failed', `chunk too long (${piece.length} characters); nothing written`);
    this.pieces[this.next++] = piece;
    if (this.next < this.pieces.length) return;
    const data = joinChunks(this.pieces, String(this.o.sha256 ?? ''));
    if (!data) return this.end('failed', 'the transcript failed its checksum; nothing written');
    if (data.length > BUNDLE_MAX) return this.end('failed', 'transcript too large; nothing written');
    try {
      const files = writeBundle(JSON.parse(data.toString('utf8')), this.dir(this.accounts, this.o.account),
        String(this.o.cwd), String(this.o.srcCwd ?? this.o.cwd), String(this.o.claudeSession));
      this.out({ handoffImported: { files } });
      this.end('done', `wrote ${files} files`);
    } catch (e: any) { this.end('failed', e?.message ?? String(e)); }
  }
}

/** On one machine: from one account's dir to another's. */
export class CopySession extends OneShot {
  constructor(opts: string, accounts: Account[]) {
    super();
    const o = parse(opts);
    queueMicrotask(() => {
      try {
        const cwd = String(o.cwd ?? '');
        const b = readBundle(this.dir(accounts, o.fromAccount), cwd, String(o.claudeSession ?? ''));
        const files = writeBundle(b, this.dir(accounts, o.toAccount), cwd, cwd, String(o.claudeSession ?? ''));
        this.out({ handoffImported: { files } });
        this.end('done', `copied ${files} files`);
      } catch (e: any) { this.end('failed', e?.message ?? String(e)); }
    });
  }
}

export function handoffSession(agentId: string, opts: string, accounts: Account[]): DriverSession {
  if (agentId === HANDOFF_EXPORT) return new ExportSession(opts, accounts);
  if (agentId === HANDOFF_IMPORT) return new ImportSession(opts, accounts);
  return new CopySession(opts, accounts);
}
