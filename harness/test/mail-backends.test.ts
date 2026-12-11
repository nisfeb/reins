import test from 'node:test';
import assert from 'node:assert/strict';
import { ImapBackend, imapSearch, splitImapId } from '../src/mail/imap.js';
import { GmailAuthError, GmailBackend } from '../src/mail/gmail.js';
import { addresses, compose, htmlText, outgoingOf, parse } from '../src/mail/mime.js';
import type { ImapSecret } from '../src/connections.js';

const SECRET: ImapSecret = { kind: 'imap', address: 'me@example.com', user: 'me@example.com', password: 'pw',
  imapHost: 'imap.example.com', imapPort: 993, smtpHost: 'smtp.example.com', smtpPort: 465 };

test('compose and parse round-trip a reply, keeping its thread headers', async () => {
  const orig = await parse(await compose('alice@x.com', { to: ['me@example.com'], cc: [], bcc: [], subject: 'Plans', body: 'Dinner?' }), { id: '1@INBOX', flags: [] });
  assert.equal(orig.subject, 'Plans');
  assert.equal(orig.text, 'Dinner?');
  const raw = await compose('me@example.com', { to: ['alice@x.com'], cc: [], bcc: ['b@x.com'], subject: '', body: 'Yes', replyTo: orig }, { keepBcc: true });
  const s = raw.toString();
  assert.match(s, /Subject: Re: Plans/);
  assert.match(s, new RegExp(`In-Reply-To: ${orig.messageId.replace(/[.+]/g, '\\$&')}`));
  assert.match(s, /Bcc: b@x\.com/);
  const back = await outgoingOf(raw);
  assert.deepEqual([back.to, back.bcc, back.inReplyTo], [['alice@x.com'], ['b@x.com'], orig.messageId]);
  // without keepBcc the header is gone (SMTP's envelope carries them)
  assert.doesNotMatch((await compose('me@example.com', { to: ['a@x.com'], cc: [], bcc: ['b@x.com'], subject: 'x', body: 'y' })).toString(), /Bcc:/);
});

test('addresses and HTML text', () => {
  assert.deepEqual(addresses(['Bob <Bob@X.com>, c@d.e', '"Q, R" <q@r.s>']), ['bob@x.com', 'c@d.e', 'q@r.s']);
  assert.equal(htmlText('<style>x{}</style><p>Hi&nbsp;there</p><p>a &amp; b</p>'), 'Hi there\na & b');
});

test('the IMAP query language', () => {
  assert.deepEqual(imapSearch('from:alice is:unread subject:"big news" lunch'), { from: 'alice', seen: false, subject: 'big news', text: 'lunch' });
  assert.deepEqual(imapSearch(''), { all: true });
  assert.deepEqual(imapSearch('after:2026-01-02', undefined), { since: new Date('2026-01-02') });
  assert.throws(() => imapSearch('before:soon'), /not a date/);
  assert.deepEqual(splitImapId('12@Archive/2026'), { uid: 12, folder: 'Archive/2026' });
  assert.throws(() => splitImapId('x@INBOX'));
});

// an IMAP server in memory, as much of one as the backend uses
class FakeImap {
  usable = true;
  boxes = new Map<string, { uid: number; raw: Buffer; flags: Set<string>; threadId?: string }[]>();
  next = 100;
  cur = '';
  log: string[] = [];
  constructor() { for (const b of ['INBOX', 'Drafts', 'Sent', 'Archive', 'Receipts', 'Trash']) this.boxes.set(b, []); }
  async connect() { this.log.push('connect'); }
  on() {}
  async logout() { this.log.push('logout'); }
  close() {}
  async list(opts?: any) {
    const base = [
      { path: 'INBOX' }, { path: 'Drafts', specialUse: '\\Drafts' }, { path: 'Sent', specialUse: '\\Sent' },
      { path: 'Archive', specialUse: '\\Archive' }, { path: 'Receipts' }, { path: 'Trash', specialUse: '\\Trash' },
    ];
    if (!opts?.statusQuery) return base;
    return base.map(b => {
      const msgs = this.boxes.get(b.path) ?? [];
      return { ...b, status: { path: b.path, messages: msgs.length, unseen: msgs.filter(m => !m.flags.has('\\Seen')).length } };
    });
  }
  async getMailboxLock(f: string) {
    if (!this.boxes.has(f)) throw new Error(`no mailbox ${f}`);
    this.cur = f;
    return { release: () => {} };
  }
  private box() { return this.boxes.get(this.cur)!; }
  async search(q: any) {
    return this.box().filter(m => (q.seen === undefined || m.flags.has('\\Seen') === q.seen)
      && (!q.threadId || m.threadId === q.threadId) && (!q.text || m.raw.toString().includes(q.text))).map(m => m.uid);
  }
  async *fetch(range: string) {
    for (const uid of range.split(',').map(Number)) {
      const m = this.box().find(x => x.uid === uid)!;
      const p = await parse(m.raw, { id: '', flags: [] });
      yield { uid, flags: m.flags, internalDate: new Date(p.date),
        envelope: { from: [{ name: 'Alice', address: 'alice@x.com' }], to: [{ address: 'me@example.com' }], subject: p.subject, date: new Date(p.date) } };
    }
  }
  async fetchOne(uid: string) {
    const m = this.box().find(x => x.uid === Number(uid));
    return m ? { uid: m.uid, source: m.raw, flags: m.flags, threadId: m.threadId } : false;
  }
  async messageFlagsAdd(range: string, f: string[]) {
    for (const uid of range.split(',').map(Number)) for (const x of f) this.box().find(m => m.uid === uid)!.flags.add(x);
    return true;
  }
  async messageFlagsRemove(range: string, f: string[]) {
    for (const uid of range.split(',').map(Number)) for (const x of f) this.box().find(m => m.uid === uid)!.flags.delete(x);
    return true;
  }
  async messageMove(range: string, to: string) {
    const uids = range.split(',').map(Number);
    const box = this.box();
    const uidMap = new Map<number, number>();
    for (const uid of uids) {
      const i = box.findIndex(m => m.uid === uid);
      const [m] = box.splice(i, 1);
      const nu = this.next++;
      this.boxes.get(to)!.push({ ...m, uid: nu });
      uidMap.set(uid, nu);
    }
    this.log.push(`move ${this.cur}->${to} (${uids.length})`);
    return { uidMap };
  }
  async append(f: string, raw: Buffer, flags: string[]) {
    const uid = this.next++;
    this.boxes.get(f)!.push({ uid, raw, flags: new Set(flags) });
    this.log.push(`append ${f}`);
    return { uid };
  }
  async messageDelete(uid: string) {
    const box = this.box();
    box.splice(box.findIndex(m => m.uid === Number(uid)), 1);
    this.log.push(`delete ${this.cur} ${uid}`);
    return true;
  }
}

async function seeded() {
  const imap = new FakeImap();
  const sent: any[] = [];
  const inbox = imap.boxes.get('INBOX')!;
  inbox.push({ uid: 1, raw: await compose('alice@x.com', { to: ['me@example.com'], cc: [], bcc: [], subject: 'First', body: 'one lunch' }), flags: new Set(), threadId: 't1' });
  inbox.push({ uid: 2, raw: await compose('alice@x.com', { to: ['me@example.com'], cc: [], bcc: [], subject: 'Re: First', body: 'two' }), flags: new Set(['\\Seen']), threadId: 't1' });
  const b = new ImapBackend(SECRET, () => imap as any,
    () => ({ verify: async () => true, sendMail: async (m: any) => { sent.push(m); return { messageId: '<new@x>' }; } }) as any);
  return { imap, b, sent };
}

test('IMAP: search, read, thread, mark and move', async () => {
  const { imap, b } = await seeded();
  assert.equal(await b.check(), 'me@example.com');
  const all = await b.search({ limit: 10 });
  assert.deepEqual(all.map(s => s.id).sort(), ['1@INBOX', '2@INBOX']);
  assert.deepEqual((await b.search({ query: 'is:unread', limit: 10 })).map(s => [s.id, s.flags]), [['1@INBOX', ['unread']]]);
  assert.equal((await b.search({ limit: 1 })).length, 1);
  const m = await b.read('1@INBOX');
  assert.equal(m.text, 'one lunch');
  assert.deepEqual((await b.thread('1@INBOX')).map(x => x.subject), ['First', 'Re: First']);
  await b.mark('1@INBOX', { read: true, flagged: true });
  assert.deepEqual([...imap.boxes.get('INBOX')![0].flags].sort(), ['\\Flagged', '\\Seen']);
  assert.equal(await b.move('1@INBOX', 'archive'), '100@Archive');
  assert.equal(imap.boxes.get('Archive')!.length, 1);
  await assert.rejects(b.label(), /folders, not labels/);
  await b.close();
  assert.equal(imap.log.at(-1), 'logout');
});

test('IMAP: drafts live in the drafts folder; only a draft there is ever deleted', async () => {
  const { imap, b, sent } = await seeded();
  const id = await b.draft({ to: ['bob@x.com'], cc: [], bcc: ['carol@x.com'], subject: 'Hi', body: 'draft body' });
  assert.equal(id, 'draft:100@Drafts');
  const d = await b.readDraft(id);
  assert.deepEqual([d.to, d.bcc, d.subject], [['bob@x.com'], ['carol@x.com'], 'Hi']);
  const id2 = await b.draft({ to: ['bob@x.com'], cc: [], bcc: [], subject: 'Hi', body: 'better' }, id);
  assert.equal(id2, 'draft:101@Drafts');
  assert.deepEqual(imap.boxes.get('Drafts')!.map(m => m.uid), [101]);
  // a message outside the drafts folder, or without \Draft, is refused
  await assert.rejects(b.deleteDraft('draft:1@INBOX'), /not in the drafts folder/);
  imap.boxes.get('Drafts')!.push({ uid: 50, raw: Buffer.from('x'), flags: new Set() });
  await assert.rejects(b.deleteDraft('draft:50@Drafts'), /not a draft/);
  // sending a draft sends it, files it in Sent (not Fastmail), and removes it
  await b.send(await b.readDraft(id2), id2);
  assert.deepEqual(sent[0].envelope, { from: 'me@example.com', to: ['bob@x.com'] });
  assert.ok(imap.log.includes('append Sent'));
  assert.deepEqual(imap.boxes.get('Drafts')!.map(m => m.uid), [50]);
});

test('IMAP: Bcc rides the SMTP envelope, not the header; Fastmail files its own Sent', async () => {
  const imap = new FakeImap();
  const sent: any[] = [];
  const b = new ImapBackend({ ...SECRET, smtpHost: 'smtp.fastmail.com' }, () => imap as any,
    () => ({ verify: async () => true, sendMail: async (m: any) => { sent.push(m); return {}; } }) as any);
  await b.send({ to: ['a@x.com'], cc: ['c@x.com'], bcc: ['b@x.com'], subject: 's', body: 'b' });
  assert.deepEqual(sent[0].envelope.to, ['a@x.com', 'c@x.com', 'b@x.com']);
  assert.doesNotMatch(sent[0].raw.toString(), /Bcc:/);
  assert.equal(imap.log.includes('append Sent'), false);
});

// the Gmail API, as much as the backend uses
function fakeGoogle(opts: { refuse?: string } = {}) {
  const calls: string[] = [];
  const sentBodies: any[] = [];
  const raw = Buffer.from('From: alice@x.com\r\nTo: me@gmail.com\r\nSubject: Hey\r\nMessage-ID: <g1@x>\r\n\r\nhello there\r\n');
  const f = async (url: any, init: any = {}) => {
    const u = new URL(String(url));
    const method = init.method ?? 'GET';
    calls.push(`${method} ${u.pathname}${u.search}`);
    const json = (status: number, body: unknown) => new Response(JSON.stringify(body), { status });
    if (u.host === 'oauth2.googleapis.com' && u.pathname === '/token') {
      return opts.refuse ? json(400, { error: opts.refuse }) : json(200, { access_token: 'AT', expires_in: 3600 });
    }
    if (u.pathname === '/revoke') return json(200, {});
    if (init.headers?.authorization !== 'Bearer AT') return json(401, { error: { message: 'no auth' } });
    const p = u.pathname.replace('/gmail/v1/users/me', '');
    if (p === '/profile') return json(200, { emailAddress: 'me@gmail.com' });
    if (p === '/labels' && method === 'GET') return json(200, { labels: [{ id: 'INBOX', name: 'INBOX' }, { id: 'Label_1', name: 'Receipts' }] });
    if (p === '/labels' && method === 'POST') return json(200, { id: 'Label_2', name: JSON.parse(init.body).name });
    if (p === '/messages' && method === 'GET') return json(200, { messages: [{ id: 'm1' }] });
    if (p === '/messages/m1' && u.searchParams.get('format') === 'metadata') {
      return json(200, { id: 'm1', snippet: 'hello', internalDate: '1764547200000', labelIds: ['INBOX', 'UNREAD', 'Label_1'],
        payload: { headers: [{ name: 'From', value: 'alice@x.com' }, { name: 'Subject', value: 'Hey' }] } });
    }
    if (p === '/messages/m1') return json(200, { id: 'm1', threadId: 't1', labelIds: ['INBOX'], raw: raw.toString('base64url') });
    if (p === '/threads/t1') return json(200, { messages: [{ id: 'm1' }] });
    if (p === '/messages/m1/modify') return json(200, {});
    if (p === '/messages/batchModify' && method === 'POST') { sentBodies.push(JSON.parse(init.body)); return new Response(null, { status: 204 }); }
    if (p === '/messages/send') { sentBodies.push(JSON.parse(init.body)); return json(200, { id: `sent${sentBodies.length}` }); }
    if (p === '/drafts/r9' && method === 'GET') return json(200, { id: 'r9', message: { id: 'm9', threadId: 't9' } });
    if (p === '/drafts/r9' && method === 'DELETE') return new Response(null, { status: 204 });
    if (p === '/drafts' && method === 'POST') return json(200, { id: 'r9' });
    if (p === '/drafts/send') return json(200, { id: 'sent2' });
    return json(404, { error: { message: `no route ${method} ${p}` } });
  };
  return { f: f as typeof fetch, calls, sentBodies };
}
const G = { kind: 'gmail' as const, clientId: 'cid', clientSecret: 'cs', refreshToken: 'rt' };

test('Gmail: check, search, read, labels and sends', async () => {
  const { f, calls, sentBodies } = fakeGoogle();
  const b = new GmailBackend({ ...G }, f);
  assert.equal(await b.check(), 'me@gmail.com');
  const s = await b.search({ query: 'from:alice', since: '2026-12-01T00:00:00Z', folder: 'Receipts', limit: 5 });
  assert.deepEqual(s.map(x => [x.id, x.flags, x.snippet]), [['m1', ['unread', 'INBOX', 'Receipts'], 'hello']]);
  assert.ok(calls.some(c => c.includes('labelIds=Label_1') && c.includes(`after%3A${Date.parse('2026-12-01T00:00:00Z') / 1000}`)));
  assert.equal((await b.read('m1')).text, 'hello there');
  assert.equal((await b.thread('m1')).length, 1);
  await b.mark('m1', { read: true, flagged: true });
  await b.move('m1', 'New stuff');
  assert.ok(calls.includes('POST /gmail/v1/users/me/labels'));
  assert.equal(await b.draft({ to: ['bob@x.com'], cc: [], bcc: [], subject: 's', body: 'b' }), 'draft:r9');
  assert.equal(await b.send({ to: ['bob@x.com'], cc: [], bcc: [], subject: 's', body: 'b' }), 'sent1');
  // a draft goes out as the message checked, in its thread, never by its id
  assert.equal(await b.send({ to: ['carol@x.com'], cc: [], bcc: [], subject: 'checked', body: 'as shown' }, 'draft:r9'), 'sent2');
  assert.ok(!calls.some(c => c.includes('/drafts/send')));
  assert.equal(sentBodies[1].threadId, 't9');
  const out = Buffer.from(sentBodies[1].raw, 'base64url').toString();
  assert.match(out, /To: carol@x\.com/);
  assert.match(out, /as shown/);
  assert.ok(calls.includes('DELETE /gmail/v1/users/me/drafts/r9'));
  // one token for all of it
  assert.equal(calls.filter(c => c.startsWith('POST /token')).length, 1);
});

test('Gmail: a refused refresh asks for a new sign-in', async () => {
  const b = new GmailBackend({ ...G }, fakeGoogle({ refuse: 'invalid_grant' }).f);
  await assert.rejects(b.check(), (e: any) => e instanceof GmailAuthError && /sign in again/.test(e.message));
  const other = new GmailBackend({ ...G }, fakeGoogle({ refuse: 'server_error' }).f);
  await assert.rejects(other.check(), (e: any) => !(e instanceof GmailAuthError));
});

test('IMAP: folderInfo counts, searchPage pagination, markMany and moveMany', async () => {
  const { imap, b } = await seeded();
  const receipts = imap.boxes.get('Receipts')!;
  receipts.push({ uid: 10, raw: await compose('shop@x.com', { to: ['me@example.com'], cc: [], bcc: [], subject: 'Promo', body: 'buy' }), flags: new Set() });
  const info = await b.folderInfo();
  const inboxInfo = info.find(f => f.name === 'INBOX')!;
  assert.deepEqual(inboxInfo, { name: 'INBOX', total: 2, unread: 1 });
  const p1 = await b.searchPage({ folder: 'INBOX', limit: 1, offset: 0 });
  const p2 = await b.searchPage({ folder: 'INBOX', limit: 1, offset: 1 });
  assert.equal(p1.total, 2);
  assert.equal(p1.items.length, 1);
  assert.equal(p2.total, 2);
  assert.equal(p2.items.length, 1);
  assert.notEqual(p1.items[0].id, p2.items[0].id);
  // batch mark across two folders
  assert.equal(await b.markMany(['1@INBOX', '10@Receipts', '1@INBOX'], { read: true }), 2);
  assert.ok(imap.boxes.get('INBOX')!.find(m => m.uid === 1)!.flags.has('\\Seen'));
  assert.ok(imap.boxes.get('Receipts')!.find(m => m.uid === 10)!.flags.has('\\Seen'));
  // batch move across two folders + no-op for message already in Trash
  imap.boxes.get('Trash')!.push({ uid: 99, raw: Buffer.from('x'), flags: new Set() });
  assert.equal(await b.moveMany(['1@INBOX', '2@INBOX', '10@Receipts', '99@Trash'], 'Trash'), 3);
  assert.equal(imap.boxes.get('INBOX')!.length, 0);
  assert.equal(imap.boxes.get('Receipts')!.length, 0);
  assert.equal(imap.boxes.get('Trash')!.length, 4);
  assert.ok(imap.log.includes('move INBOX->Trash (2)'));
  assert.ok(imap.log.includes('move Receipts->Trash (1)'));
});

test('Gmail: markMany and moveMany use batchModify', async () => {
  const { f, calls, sentBodies } = fakeGoogle();
  const b = new GmailBackend({ ...G }, f);
  assert.equal(await b.markMany(['m1', 'm2', 'm1'], { read: true, flagged: false }), 2);
  assert.equal(await b.moveMany(['m1', 'm2'], 'Trash'), 2);
  assert.equal(calls.filter(c => c.includes('/messages/batchModify')).length, 2);
  assert.deepEqual(sentBodies[0], { ids: ['m1', 'm2'], addLabelIds: [], removeLabelIds: ['UNREAD', 'STARRED'] });
  assert.deepEqual(sentBodies[1], { ids: ['m1', 'm2'], addLabelIds: ['TRASH'], removeLabelIds: ['INBOX'] });
});
