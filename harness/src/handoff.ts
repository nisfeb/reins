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
import { existsSync, mkdirSync, readdirSync, readFileSync, statSync, writeFileSync } from 'node:fs';
import { dirname, join, relative } from 'node:path';
import type { DriverSession } from './driver.js';
import type { Account } from './config.js';

export const HANDOFF_EXPORT = 'handoff-export';
export const HANDOFF_IMPORT = 'handoff-import';
export const HANDOFF_COPY = 'handoff-copy';
export const HANDOFF_AGENTS = new Set([HANDOFF_EXPORT, HANDOFF_IMPORT, HANDOFF_COPY]);
export const HANDOFF_MAX_BYTES = 20 * 1024 * 1024;
const CHUNK_CHARS = 192 * 1024;   // base64 characters per turn

/** Claude Code's project directory name for a cwd: every non-alphanumeric a dash. */
export function projectSlug(cwd: string): string { return cwd.replace(/[^a-zA-Z0-9]/g, '-'); }

export interface Bundle { files: { rel: string; data: string }[] }   // data: utf8 text

function walk(dir: string, base: string, out: { rel: string; data: string }[]) {
  for (const name of readdirSync(dir)) {
    const p = join(dir, name);
    if (statSync(p).isDirectory()) walk(p, base, out);
    else out.push({ rel: relative(base, p), data: readFileSync(p, 'utf8') });
  }
}

/** A session's transcript and its sidecar directory, from an account dir. */
export function readBundle(configDir: string, cwd: string, claudeSession: string): Bundle {
  if (!/^[\w-]+$/.test(claudeSession)) throw new Error(`bad session id ${claudeSession}`);
  const proj = join(configDir, 'projects', projectSlug(cwd));
  const main = join(proj, `${claudeSession}.jsonl`);
  if (!existsSync(main)) throw new Error(`no transcript ${main}`);
  const files = [{ rel: `${claudeSession}.jsonl`, data: readFileSync(main, 'utf8') }];
  const side = join(proj, claudeSession);
  if (existsSync(side) && statSync(side).isDirectory()) walk(side, proj, files);
  return { files };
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

/** Write [b] under an account dir for project [cwd]; files count. Paths never leave the project dir. */
export function writeBundle(b: Bundle, configDir: string, cwd: string, srcCwd: string): number {
  const proj = join(configDir, 'projects', projectSlug(cwd));
  for (const f of b.files) {
    const p = join(proj, f.rel);
    if (relative(proj, p).startsWith('..')) throw new Error(`bad path ${f.rel}`);
    mkdirSync(dirname(p), { recursive: true });
    writeFileSync(p, f.rel.endsWith('.jsonl') ? translate(f.data, srcCwd, cwd) : f.data, { mode: 0o600 });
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

function parse(opts: string): Record<string, any> {
  try { const o = JSON.parse(opts); return o && typeof o === 'object' ? o : {}; } catch { return {}; }
}

abstract class OneShot implements DriverSession {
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
    const a = accounts.find(x => x.id === id);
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
        if (data.length > HANDOFF_MAX_BYTES) throw new Error(`transcript too large to hand off (${data.length} bytes, cap ${HANDOFF_MAX_BYTES})`);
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
    this.pieces = new Array(Math.max(0, Number(this.o.n) || 0)).fill(undefined);
    const cwd = String(this.o.cwd ?? '');
    this.refusal = !cwd || !existsSync(cwd) ? `project missing on this machine: ${cwd}`
      : !this.pieces.length ? 'no chunks expected' : null;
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
    this.pieces[this.next++] = text.trim();
    if (this.next < this.pieces.length) return;
    const data = joinChunks(this.pieces, String(this.o.sha256 ?? ''));
    if (!data) return this.end('failed', 'the transcript failed its checksum; nothing written');
    try {
      const files = writeBundle(JSON.parse(data.toString('utf8')), this.dir(this.accounts, this.o.account),
        String(this.o.cwd), String(this.o.srcCwd ?? this.o.cwd));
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
        const files = writeBundle(b, this.dir(accounts, o.toAccount), cwd, cwd);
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
