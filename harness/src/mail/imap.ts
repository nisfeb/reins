// An IMAP and SMTP account (Fastmail, or any other). One IMAP connection per
// backend, opened on first use and kept until close; a call that finds it
// dropped opens a fresh one. Ids are <uid>@<folder>.
import { ImapFlow, type ListResponse } from 'imapflow';
import nodemailer from 'nodemailer';
import type { ImapSecret } from '../connections.js';
import { attachmentOf, compose, outgoingOf, parse } from './mime.js';
import { MailError, type FolderInfo, type MailBackend, type Message, type Outgoing, type SearchPage, type SearchQuery, type Summary } from './types.js';

const IMAP_CHUNK = 500;
function groupByFolder(ids: string[]): Map<string, number[]> {
  const byFolder = new Map<string, Set<number>>();
  for (const id of ids) {
    const { uid, folder } = splitImapId(id);
    let set = byFolder.get(folder);
    if (!set) { set = new Set(); byFolder.set(folder, set); }
    set.add(uid);
  }
  return new Map([...byFolder].map(([f, s]) => [f, [...s]]));
}

export function imapId(uid: number, folder: string): string { return `${uid}@${folder}`; }
export function splitImapId(id: string): { uid: number; folder: string } {
  const at = id.indexOf('@');
  const uid = Number(id.slice(0, at));
  if (at < 1 || !Number.isInteger(uid) || uid < 1 || at === id.length - 1) throw new MailError(`not a message id: ${id}`);
  return { uid, folder: id.slice(at + 1) };
}

// the small query language the tools document, as an IMAP SEARCH
export function imapSearch(query: string | undefined, since?: string): Record<string, unknown> {
  const q: Record<string, unknown> = {};
  const free: string[] = [];
  const re = /(\w+):("([^"]*)"|\S+)|"([^"]*)"|(\S+)/g;
  for (const m of (query ?? '').matchAll(re)) {
    if (m[1]) {
      const key = m[1].toLowerCase(), val = m[3] ?? m[2];
      if (key === 'from' || key === 'to' || key === 'cc' || key === 'subject') q[key] = val;
      else if (key === 'is' && val === 'unread') q.seen = false;
      else if (key === 'is' && val === 'read') q.seen = true;
      else if (key === 'is' && (val === 'flagged' || val === 'starred')) q.flagged = true;
      else if (key === 'after' || key === 'since') q.since = new Date(val);
      else if (key === 'before') q.before = new Date(val);
      else free.push(m[0]);
    } else free.push(m[4] ?? m[5]);
  }
  if (free.length) q.text = free.join(' ');
  if (since && !q.since) q.since = new Date(since);
  for (const k of ['since', 'before'] as const) if (q[k] instanceof Date && isNaN((q[k] as Date).getTime())) throw new MailError(`${k} is not a date`);
  if (!Object.keys(q).length) q.all = true;
  return q;
}

const flagNames = (flags: Set<string> | undefined): string[] => {
  const f = flags ?? new Set<string>();
  return [...(f.has('\\Seen') ? [] : ['unread']), ...(f.has('\\Flagged') ? ['flagged'] : []), ...(f.has('\\Draft') ? ['draft'] : [])];
};

export class ImapBackend implements MailBackend {
  readonly kind = 'imap' as const;
  private client: ImapFlow | null = null;
  private boxes: ListResponse[] | null = null;

  constructor(private s: ImapSecret,
              private connect: (s: ImapSecret) => ImapFlow = s => new ImapFlow({
                host: s.imapHost, port: s.imapPort, secure: s.imapPort === 993,
                auth: { user: s.user, pass: s.password }, logger: false,
                // a dropped link is found and reopened, never hung on
                socketTimeout: 120_000,
              }),
              private transport = (s: ImapSecret) => nodemailer.createTransport({
                host: s.smtpHost, port: s.smtpPort, secure: s.smtpPort === 465,
                auth: { user: s.user, pass: s.password },
              })) {}

  private async imap(): Promise<ImapFlow> {
    if (this.client?.usable) return this.client;
    this.client?.close();
    const c = this.connect(this.s);
    c.on('error', () => { /* the next call reopens */ });
    await c.connect();
    this.client = c;
    return c;
  }

  private async inBox<T>(folder: string, fn: (c: ImapFlow) => Promise<T>): Promise<T> {
    const c = await this.imap();
    const lock = await c.getMailboxLock(folder);
    try { return await fn(c); } finally { lock.release(); }
  }

  private async special(use: string, fallback: string): Promise<string> {
    if (!this.boxes) this.boxes = await (await this.imap()).list();
    return this.boxes.find(b => b.specialUse === use)?.path ?? fallback;
  }

  async check(): Promise<string> {
    await this.imap();
    // SMTP too: a send must not be the first to find the password wrong
    await this.transport(this.s).verify();
    return this.s.address;
  }

  async inboxMark(): Promise<string> {
    const st = await (await this.imap()).status('INBOX', { uidNext: true, uidValidity: true });
    if (!st) throw new MailError('the inbox could not be looked at');
    return (BigInt(st.uidValidity ?? 0) * 2n ** 32n + BigInt(st.uidNext ?? 0)).toString();
  }

  async folders(): Promise<string[]> {
    this.boxes = await (await this.imap()).list();
    return this.boxes.map(b => b.path);
  }

  async folderInfo(): Promise<FolderInfo[]> {
    this.boxes = await (await this.imap()).list({ statusQuery: { messages: true, unseen: true } });
    return this.boxes.map(b => ({
      name: b.path,
      ...(b.status?.messages !== undefined ? { total: b.status.messages } : {}),
      ...(b.status?.unseen !== undefined ? { unread: b.status.unseen } : {}),
    }));
  }

  async searchPage(q: SearchQuery): Promise<SearchPage> {
    const folder = q.folder || 'INBOX';
    const offset = Math.max(0, Math.floor(q.offset ?? 0));
    return this.inBox(folder, async c => {
      const uids = (await c.search(imapSearch(q.query, q.since) as any, { uid: true })) || [];
      const total = uids.length;
      const want = uids.sort((a, b) => b - a).slice(offset, offset + q.limit);
      if (!want.length) return { items: [], total };
      const out: Summary[] = [];
      for await (const m of c.fetch(want.join(','), { uid: true, envelope: true, flags: true, internalDate: true }, { uid: true })) {
        const e = m.envelope;
        const who = (l?: { name?: string; address?: string }[]) => (l ?? []).map(a => (a.name ? `${a.name} <${a.address}>` : a.address ?? '')).join(', ');
        out.push({ id: imapId(m.uid, folder), from: who(e?.from), to: who(e?.to), subject: e?.subject ?? '',
          date: new Date((e?.date ?? m.internalDate ?? 0) as any).toISOString(), flags: flagNames(m.flags), folder });
      }
      return { items: out.sort((a, b) => b.date.localeCompare(a.date)), total };
    });
  }

  async search(q: SearchQuery): Promise<Summary[]> {
    return (await this.searchPage(q)).items;
  }

  private async raw(id: string): Promise<{ raw: Buffer; flags: string[]; folder: string; threadId?: string }> {
    const { uid, folder } = splitImapId(id);
    return this.inBox(folder, async c => {
      const m = await c.fetchOne(String(uid), { uid: true, source: true, flags: true, threadId: true }, { uid: true });
      if (!m || !m.source) throw new MailError(`no message ${id}`);
      return { raw: m.source, flags: flagNames(m.flags), folder, ...(m.threadId ? { threadId: m.threadId } : {}) };
    });
  }

  async read(id: string): Promise<Message> {
    const r = await this.raw(id);
    return parse(r.raw, { id, flags: r.flags, folder: r.folder });
  }

  // the server's thread (OBJECTID, as Fastmail has) in the message's own
  // folder; without it, the message alone
  async thread(id: string): Promise<Message[]> {
    const r = await this.raw(id);
    if (!r.threadId) return [await parse(r.raw, { id, flags: r.flags, folder: r.folder })];
    const uids = await this.inBox(r.folder, async c => (await c.search({ threadId: r.threadId } as any, { uid: true })) || []);
    const out: Message[] = [];
    for (const uid of uids.sort((a, b) => a - b).slice(-20)) out.push(await this.read(imapId(uid, r.folder)));
    return out;
  }

  async attachment(id: string, part: string) {
    return attachmentOf((await this.raw(id)).raw, part);
  }

  async mark(id: string, change: { read?: boolean; flagged?: boolean }): Promise<void> {
    const { uid, folder } = splitImapId(id);
    await this.inBox(folder, async c => {
      const set = async (on: boolean | undefined, flag: string) => {
        if (on === undefined) return;
        if (on) await c.messageFlagsAdd(String(uid), [flag], { uid: true });
        else await c.messageFlagsRemove(String(uid), [flag], { uid: true });
      };
      await set(change.read, '\\Seen');
      await set(change.flagged, '\\Flagged');
    });
  }

  async markMany(ids: string[], change: { read?: boolean; flagged?: boolean }): Promise<number> {
    const groups = groupByFolder(ids);
    let count = 0;
    for (const [folder, uids] of groups) {
      await this.inBox(folder, async c => {
        for (let i = 0; i < uids.length; i += IMAP_CHUNK) {
          const seq = uids.slice(i, i + IMAP_CHUNK).join(',');
          const set = async (on: boolean | undefined, flag: string) => {
            if (on === undefined) return;
            if (on) await c.messageFlagsAdd(seq, [flag], { uid: true });
            else await c.messageFlagsRemove(seq, [flag], { uid: true });
          };
          await set(change.read, '\\Seen');
          await set(change.flagged, '\\Flagged');
        }
      });
      count += uids.length;
    }
    return count;
  }

  async move(id: string, folder: string): Promise<string> {
    const { uid, folder: from } = splitImapId(id);
    const to = folder.toLowerCase() === 'archive' ? await this.special('\\Archive', 'Archive')
      : folder.toLowerCase() === 'trash' ? await this.special('\\Trash', 'Trash') : folder;
    const moved = await this.inBox(from, c => c.messageMove(String(uid), to, { uid: true }));
    if (!moved) throw new MailError(`could not move ${id} to ${to}`);
    const now = moved.uidMap?.get(uid);
    return now ? imapId(now, to) : `moved to ${to}`;
  }

  async moveMany(ids: string[], folder: string): Promise<number> {
    const groups = groupByFolder(ids);
    const to = folder.toLowerCase() === 'archive' ? await this.special('\\Archive', 'Archive')
      : folder.toLowerCase() === 'trash' ? await this.special('\\Trash', 'Trash') : folder;
    let movedCount = 0;
    for (const [from, uids] of groups) {
      if (from === to) continue;
      await this.inBox(from, async c => {
        for (let i = 0; i < uids.length; i += IMAP_CHUNK) {
          const chunk = uids.slice(i, i + IMAP_CHUNK);
          const moved = await c.messageMove(chunk.join(','), to, { uid: true });
          if (!moved) throw new MailError(`could not move ${chunk.length} messages from ${from} to ${to}`);
          movedCount += chunk.length;
        }
      });
    }
    return movedCount;
  }

  async label(): Promise<void> {
    throw new MailError('this account has folders, not labels: use mail_move');
  }

  private async drafts(): Promise<string> { return this.special('\\Drafts', 'Drafts'); }

  async draft(m: Outgoing, draftId?: string): Promise<string> {
    const box = await this.drafts();
    const raw = await compose(this.s.address, m, { keepBcc: true });
    const r = await (await this.imap()).append(box, raw, ['\\Draft', '\\Seen']);
    if (draftId) await this.deleteDraft(draftId);
    if (!r || !r.uid) return 'draft saved (the server gave no id)';
    return `draft:${imapId(r.uid, box)}`;
  }

  // a draft is a message in the drafts folder with \Draft on it, and only
  // such a message is ever deleted here
  private async draftRaw(draftId: string): Promise<{ uid: number; folder: string; raw: Buffer }> {
    const id = draftId.replace(/^draft:/, '');
    const { uid, folder } = splitImapId(id);
    if (folder !== await this.drafts()) throw new MailError(`${draftId} is not in the drafts folder`);
    const r = await this.raw(id);
    if (!r.flags.includes('draft')) throw new MailError(`${draftId} is not a draft`);
    return { uid, folder, raw: r.raw };
  }

  async readDraft(draftId: string): Promise<Outgoing> {
    return outgoingOf((await this.draftRaw(draftId)).raw);
  }

  async deleteDraft(draftId: string): Promise<void> {
    const d = await this.draftRaw(draftId);
    await this.inBox(d.folder, c => c.messageDelete(String(d.uid), { uid: true }));
  }

  async send(m: Outgoing, draftId?: string): Promise<string> {
    const raw = await compose(this.s.address, m);
    const to = [...m.to, ...m.cc, ...m.bcc];
    const info = await this.transport(this.s).sendMail({ envelope: { from: this.s.address, to }, raw } as any);
    // Fastmail files what its SMTP sends in Sent itself; another server
    // gets the copy appended here
    if (!/(^|\.)fastmail\.com$/i.test(this.s.smtpHost)) {
      const box = await this.special('\\Sent', 'Sent');
      await (await this.imap()).append(box, raw, ['\\Seen']).catch(() => undefined);
    }
    if (draftId) await this.deleteDraft(draftId).catch(() => undefined);
    return (info as any).messageId ?? 'sent';
  }

  async close(): Promise<void> {
    const c = this.client;
    this.client = null;
    if (c) await c.logout().catch(() => c.close());
  }
}
