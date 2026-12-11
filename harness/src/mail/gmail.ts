// A Gmail account through the Gmail API, with the refresh token the app's
// sign-in got (an OAuth client of the user's own, Desktop type). The access
// token lives in memory only. A refused refresh (invalid_grant: revoked, or
// expired because the consent screen is still in Testing) says so in a
// GmailAuthError, which the harness reports as needing a new sign-in.
import type { GmailSecret } from '../connections.js';
import { attachmentOf, compose, outgoingOf, parse } from './mime.js';
import { MailError, type MailBackend, type Message, type Outgoing, type SearchPage, type SearchQuery, type Summary } from './types.js';

const API = 'https://gmail.googleapis.com/gmail/v1/users/me';
const TOKEN = 'https://oauth2.googleapis.com/token';
const REVOKE = 'https://oauth2.googleapis.com/revoke';

export class GmailAuthError extends MailError {}

type Fetch = typeof fetch;
const b64url = (b: Buffer) => b.toString('base64url');

const SYSTEM: Record<string, string> = {
  inbox: 'INBOX', sent: 'SENT', drafts: 'DRAFT', draft: 'DRAFT', spam: 'SPAM', trash: 'TRASH',
  starred: 'STARRED', important: 'IMPORTANT', unread: 'UNREAD',
};
const flagNames = (labels: string[] = [], names: Map<string, string>): string[] => [
  ...(labels.includes('UNREAD') ? ['unread'] : []),
  ...(labels.includes('STARRED') ? ['flagged'] : []),
  ...(labels.includes('DRAFT') ? ['draft'] : []),
  ...labels.filter(l => !['UNREAD', 'STARRED', 'DRAFT'].includes(l)).map(l => names.get(l) ?? l),
];

export class GmailBackend implements MailBackend {
  readonly kind = 'gmail' as const;
  private access: { token: string; until: number } | null = null;
  private labelIds: Map<string, string> | null = null;      // name (lower) -> id
  private labelNames = new Map<string, string>();           // id -> name

  constructor(private s: GmailSecret, private fetchFn: Fetch = fetch, private now: () => number = Date.now) {}

  private async token(): Promise<string> {
    if (this.access && this.access.until > this.now() + 60_000) return this.access.token;
    const r = await this.fetchFn(TOKEN, { method: 'POST', headers: { 'content-type': 'application/x-www-form-urlencoded' },
      body: new URLSearchParams({ client_id: this.s.clientId, client_secret: this.s.clientSecret,
        refresh_token: this.s.refreshToken, grant_type: 'refresh_token' }) });
    const j: any = await r.json().catch(() => ({}));
    if (!r.ok || typeof j.access_token !== 'string') {
      const why = typeof j.error === 'string' ? j.error : `HTTP ${r.status}`;
      if (why === 'invalid_grant' || why === 'invalid_client' || why === 'unauthorized_client') {
        throw new GmailAuthError(`Google refused the sign-in (${why}): sign in again from the app`);
      }
      throw new MailError(`Google token refresh failed: ${why}`);
    }
    this.access = { token: j.access_token, until: this.now() + (Number(j.expires_in) || 3600) * 1000 };
    return j.access_token;
  }

  private async api(path: string, init: { method?: string; body?: unknown; query?: Record<string, string | string[]> } = {}): Promise<any> {
    const u = new URL(`${API}${path}`);
    for (const [k, v] of Object.entries(init.query ?? {})) for (const x of [v].flat()) u.searchParams.append(k, x);
    const r = await this.fetchFn(u, { method: init.method ?? 'GET',
      headers: { authorization: `Bearer ${await this.token()}`, ...(init.body ? { 'content-type': 'application/json' } : {}) },
      ...(init.body ? { body: JSON.stringify(init.body) } : {}) });
    if (r.status === 204) return {};
    const j: any = await r.json().catch(() => ({}));
    if (!r.ok) {
      if (r.status === 401) this.access = null;
      throw new MailError(`Gmail ${init.method ?? 'GET'} ${path.split('?')[0]}: ${j?.error?.message ?? `HTTP ${r.status}`}`);
    }
    return j;
  }

  private async labels(): Promise<Map<string, string>> {
    if (this.labelIds) return this.labelIds;
    const j = await this.api('/labels');
    const m = new Map<string, string>();
    for (const l of j.labels ?? []) { m.set(String(l.name).toLowerCase(), l.id); this.labelNames.set(l.id, l.name); }
    this.labelIds = m;
    return m;
  }

  private async labelId(name: string, create = false): Promise<string> {
    const sys = SYSTEM[name.toLowerCase()];
    if (sys) return sys;
    const m = await this.labels();
    const id = m.get(name.toLowerCase());
    if (id) return id;
    if (!create) throw new MailError(`no label ${name}`);
    const l = await this.api('/labels', { method: 'POST', body: { name, labelListVisibility: 'labelShow', messageListVisibility: 'show' } });
    m.set(name.toLowerCase(), l.id); this.labelNames.set(l.id, l.name);
    return l.id;
  }

  async check(): Promise<string> {
    const p = await this.api('/profile');
    if (typeof p.emailAddress !== 'string') throw new MailError('Gmail gave no address');
    this.s.address = p.emailAddress;
    return p.emailAddress;
  }

  async folders(): Promise<string[]> {
    this.labelIds = null;
    await this.labels();
    return [...this.labelNames.values()];
  }

  async inboxMark(): Promise<string> {
    const list = await this.api('/messages', { query: { maxResults: '1', labelIds: 'INBOX' } });
    const id = list.messages?.[0]?.id;
    if (!id) return '0';
    const m = await this.api(`/messages/${encodeURIComponent(id)}`, { query: { format: 'minimal' } });
    return String(Number(m.internalDate) || 0);
  }

  async searchPage(q: SearchQuery): Promise<SearchPage> {
    const parts = [q.query ?? ''];
    if (q.since) {
      const t = Date.parse(q.since);
      if (isNaN(t)) throw new MailError('since is not a date');
      parts.push(`after:${Math.floor(t / 1000)}`);
    }
    const offset = Math.max(0, Math.floor(q.offset ?? 0));
    const need = Math.min(500, offset + q.limit);
    const query: Record<string, string | string[]> = { maxResults: String(need), q: parts.filter(Boolean).join(' ') };
    if (q.folder) query.labelIds = await this.labelId(q.folder);
    const list = await this.api('/messages', { query });
    await this.labels();
    const out: Summary[] = [];
    for (const { id } of (list.messages ?? []).slice(offset, offset + q.limit)) {
      const m = await this.api(`/messages/${encodeURIComponent(id)}`, { query: { format: 'metadata', metadataHeaders: ['From', 'To', 'Subject', 'Date'] } });
      const h = (n: string) => (m.payload?.headers ?? []).find((x: any) => String(x.name).toLowerCase() === n)?.value ?? '';
      out.push({ id, from: h('from'), to: h('to'), subject: h('subject'),
        date: new Date(Number(m.internalDate) || 0).toISOString(), flags: flagNames(m.labelIds, this.labelNames),
        snippet: m.snippet ?? '' });
    }
    const total = typeof list.resultSizeEstimate === 'number' ? list.resultSizeEstimate : undefined;
    return { items: out, ...(total !== undefined ? { total } : {}) };
  }

  async search(q: SearchQuery): Promise<Summary[]> {
    return (await this.searchPage(q)).items;
  }

  private async raw(id: string): Promise<{ raw: Buffer; labels: string[]; threadId: string }> {
    const m = await this.api(`/messages/${encodeURIComponent(id)}`, { query: { format: 'raw' } });
    return { raw: Buffer.from(m.raw ?? '', 'base64url'), labels: m.labelIds ?? [], threadId: m.threadId };
  }

  async read(id: string): Promise<Message> {
    const r = await this.raw(id);
    await this.labels();
    return parse(r.raw, { id, flags: flagNames(r.labels, this.labelNames) });
  }

  async thread(id: string): Promise<Message[]> {
    const { threadId } = await this.raw(id);
    const t = await this.api(`/threads/${encodeURIComponent(threadId)}`, { query: { format: 'minimal' } });
    const out: Message[] = [];
    for (const m of (t.messages ?? []).slice(-20)) out.push(await this.read(m.id));
    return out;
  }

  async attachment(id: string, part: string) {
    return attachmentOf((await this.raw(id)).raw, part);
  }

  private modify(id: string, add: string[], remove: string[]) {
    return this.api(`/messages/${encodeURIComponent(id)}/modify`, { method: 'POST', body: { addLabelIds: add, removeLabelIds: remove } });
  }

  async mark(id: string, change: { read?: boolean; flagged?: boolean }): Promise<void> {
    const add: string[] = [], remove: string[] = [];
    if (change.read !== undefined) (change.read ? remove : add).push('UNREAD');
    if (change.flagged !== undefined) (change.flagged ? add : remove).push('STARRED');
    if (add.length || remove.length) await this.modify(id, add, remove);
  }

  async markMany(ids: string[], change: { read?: boolean; flagged?: boolean }): Promise<number> {
    const uniq = [...new Set(ids)];
    const add: string[] = [], remove: string[] = [];
    if (change.read !== undefined) (change.read ? remove : add).push('UNREAD');
    if (change.flagged !== undefined) (change.flagged ? add : remove).push('STARRED');
    if (!uniq.length || (!add.length && !remove.length)) return 0;
    for (let i = 0; i < uniq.length; i += 500) {
      await this.api('/messages/batchModify', { method: 'POST', body: { ids: uniq.slice(i, i + 500), addLabelIds: add, removeLabelIds: remove } });
    }
    return uniq.length;
  }

  // Gmail has labels: a move takes it out of the inbox and, unless that
  // is all ("Archive"), puts the label on
  async move(id: string, folder: string): Promise<string> {
    const f = folder.toLowerCase();
    if (f === 'archive') await this.modify(id, [], ['INBOX']);
    else if (f === 'trash') await this.api(`/messages/${encodeURIComponent(id)}/trash`, { method: 'POST' });
    else if (f === 'inbox') await this.modify(id, ['INBOX'], []);
    else await this.modify(id, [await this.labelId(folder, true)], ['INBOX']);
    return id;
  }

  async moveMany(ids: string[], folder: string): Promise<number> {
    const uniq = [...new Set(ids)];
    if (!uniq.length) return 0;
    const f = folder.toLowerCase();
    const add: string[] = [], remove: string[] = [];
    if (f === 'archive') remove.push('INBOX');
    else if (f === 'trash') { add.push('TRASH'); remove.push('INBOX'); }
    else if (f === 'inbox') add.push('INBOX');
    else { add.push(await this.labelId(folder, true)); remove.push('INBOX'); }
    for (let i = 0; i < uniq.length; i += 500) {
      await this.api('/messages/batchModify', { method: 'POST', body: { ids: uniq.slice(i, i + 500), addLabelIds: add, removeLabelIds: remove } });
    }
    return uniq.length;
  }

  async label(id: string, add: string[], remove: string[]): Promise<void> {
    const a = await Promise.all(add.map(n => this.labelId(n, true)));
    const r = await Promise.all(remove.map(n => this.labelId(n)));
    await this.modify(id, a, r);
  }

  private async from(): Promise<string> { return this.s.address ?? await this.check(); }

  async draft(m: Outgoing, draftId?: string): Promise<string> {
    const raw = b64url(await compose(await this.from(), m, { keepBcc: true }));
    const message = { raw, ...(m.replyTo ? { threadId: (await this.raw(m.replyTo.id)).threadId } : {}) };
    const d = draftId
      ? await this.api(`/drafts/${encodeURIComponent(draftId.replace(/^draft:/, ''))}`, { method: 'PUT', body: { message } })
      : await this.api('/drafts', { method: 'POST', body: { message } });
    return `draft:${d.id}`;
  }

  async readDraft(draftId: string): Promise<Outgoing> {
    const d = await this.api(`/drafts/${encodeURIComponent(draftId.replace(/^draft:/, ''))}`, { query: { format: 'raw' } });
    return outgoingOf(Buffer.from(d.message?.raw ?? '', 'base64url'));
  }

  async deleteDraft(draftId: string): Promise<void> {
    await this.api(`/drafts/${encodeURIComponent(draftId.replace(/^draft:/, ''))}`, { method: 'DELETE' });
  }

  async send(m: Outgoing, draftId?: string): Promise<string> {
    // a draft is sent as the message that was checked and confirmed, never
    // by its id: the stored draft may have changed since it was read
    const id = draftId?.replace(/^draft:/, '');
    const threadId = id
      ? (await this.api(`/drafts/${encodeURIComponent(id)}`, { query: { format: 'minimal' } })).message?.threadId
      : m.replyTo ? (await this.raw(m.replyTo.id)).threadId : undefined;
    const raw = b64url(await compose(await this.from(), m, { keepBcc: true }));
    const r = await this.api('/messages/send', { method: 'POST', body: { raw, ...(threadId ? { threadId } : {}) } });
    if (draftId) await this.deleteDraft(draftId).catch(() => undefined);
    return r.id ?? 'sent';
  }

  async revoke(): Promise<void> {
    await this.fetchFn(REVOKE, { method: 'POST', headers: { 'content-type': 'application/x-www-form-urlencoded' },
      body: new URLSearchParams({ token: this.s.refreshToken }) }).catch(() => undefined);
  }

  async close(): Promise<void> { this.access = null; }
}
