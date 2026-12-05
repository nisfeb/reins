// The mail watch (protocol 20): the inboxes this machine looks at for new
// mail, for the schedules that run when it arrives. The controller says
// which connections to watch (connection-watch); each is polled every
// WATCH_MS and its mark (MailBackend.inboxMark) reported when it moves
// forward. The set and the last mark reported are kept in
// connection-watch.json beside connections.json, so a restart neither
// forgets a watch nor reports old mail as new. No secret is kept here.
import { readFileSync, rmSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { isConnId, isMailSecret, type ConnSecret, type MailSecret } from './connections.js';
import type { MailBackend } from './mail/types.js';
import { writePrivateJson } from './tokens.js';

export const WATCH_MS = 2 * 60_000;

// connection id -> the last mark reported ('' before the first)
export type WatchStore = Record<string, string>;

export function watchPath(connPath: string): string {
  return join(dirname(connPath), 'connection-watch.json');
}

const MARK = /^\d{1,40}$/;

export function loadWatch(path: string): WatchStore {
  let raw: unknown;
  try { raw = JSON.parse(readFileSync(path, 'utf8')); } catch { return {}; }
  if (!raw || typeof raw !== 'object' || Array.isArray(raw)) return {};
  const out: WatchStore = {};
  for (const [id, m] of Object.entries(raw as Record<string, unknown>))
    if (isConnId(id) && typeof m === 'string' && (m === '' || MARK.test(m))) out[id] = m;
  return out;
}

/** Is [next] further on than [last]? Any mark is, after none. */
export function moved(last: string, next: string): boolean {
  if (!MARK.test(next)) return false;
  if (!last) return true;
  return BigInt(next) > BigInt(last);
}

export interface WatchDeps {
  path: string;
  lookup(id: string): ConnSecret | undefined;
  backend(s: MailSecret): MailBackend;
  report(id: string, mark: string): void;
  ms?: number;
}

export class MailWatch {
  private store: WatchStore;
  private timer: NodeJS.Timeout | null = null;
  private polling = false;

  constructor(private d: WatchDeps) {
    this.store = loadWatch(d.path);
  }

  watched(): string[] { return Object.keys(this.store).sort(); }

  /** Watch [id] or stop; a new watch is polled at once. */
  set(id: string, on: boolean): void {
    if (!isConnId(id)) return;
    if (on === id in this.store) return;
    if (on) this.store[id] = '';
    else delete this.store[id];
    this.save();
    if (on) void this.poll([id]);
  }

  /** A removed connection is watched no more. */
  drop(id: string): void { this.set(id, false); }

  start(): void {
    if (this.timer) return;
    this.timer = setInterval(() => void this.poll(), this.d.ms ?? WATCH_MS);
    this.timer.unref();
    void this.poll();
  }

  stop(): void {
    if (this.timer) clearInterval(this.timer);
    this.timer = null;
  }

  /** Look at each watched inbox (or [only]) once; a mark that moved is reported and kept. */
  async poll(only?: string[]): Promise<void> {
    if (this.polling && !only) return;
    if (!only) this.polling = true;
    try {
      for (const id of only ?? this.watched()) {
        const s = this.d.lookup(id);
        if (!s || !isMailSecret(s)) continue;
        const b = this.d.backend(s);
        let mark: string;
        try { mark = await b.inboxMark(); } catch { continue; }   // the next poll tries again
        finally { await b.close().catch(() => undefined); }
        if (!(id in this.store) || !moved(this.store[id], mark)) continue;
        this.store[id] = mark;
        this.save();
        this.d.report(id, mark);
      }
    } finally {
      if (!only) this.polling = false;
    }
  }

  private save(): void {
    try {
      if (Object.keys(this.store).length) writePrivateJson(this.d.path, this.store);
      else rmSync(this.d.path, { force: true });
    } catch { /* kept in memory; the next change writes it */ }
  }
}
