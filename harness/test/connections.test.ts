import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, readdirSync, readFileSync, statSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { setTimeout as sleep } from 'node:timers/promises';
import {
  allowedRecipient, loadConnections, parseGrants, parseSecret, putConnection, removeConnection, stripGrants,
} from '../src/connections.js';
import { checkConnection, redact } from '../src/mail/index.js';
import { MailError, type MailBackend } from '../src/mail/types.js';
import { GmailAuthError } from '../src/mail/gmail.js';
import { decodeMessage } from '../src/envelope.js';
import { frame, stringToCord } from '../src/jamcue.js';
import { AutoAllow } from '../src/auto-allow.js';
import { Harness } from '../src/harness.js';
import { EchoDriver } from '../src/drivers/echo.js';
import { loadConfig } from '../src/config.js';
import { FakeShip } from './fake-ship.js';

const dir = () => mkdtempSync(join(tmpdir(), 'reins-conn-'));
const FM = { address: 'me@fastmail.com', password: 'app-pass-1234', imapHost: 'imap.fastmail.com', smtpHost: 'smtp.fastmail.com' };
const ID = '0v1.abcde';

test('parseSecret takes an IMAP account with defaults and refuses what is missing, naming no value', () => {
  const s = parseSecret('imap', FM);
  assert.deepEqual(s, { kind: 'imap', address: 'me@fastmail.com', user: 'me@fastmail.com', password: 'app-pass-1234',
    imapHost: 'imap.fastmail.com', imapPort: 993, smtpHost: 'smtp.fastmail.com', smtpPort: 465 });
  const bad = parseSecret('imap', { ...FM, password: '' });
  assert.ok('error' in bad && /password/.test(bad.error));
  assert.ok('error' in parseSecret('imap', { ...FM, imapHost: 'x y' }));
  assert.ok('error' in parseSecret('imap', { ...FM, smtpPort: 70000 }));
  assert.ok('error' in parseSecret('gmail', { clientId: 'a' }));
  assert.ok('error' in parseSecret('pop3', FM));
  const g = parseSecret('gmail', { clientId: 'cid', clientSecret: 'cs', refreshToken: 'rt' });
  assert.deepEqual(g, { kind: 'gmail', clientId: 'cid', clientSecret: 'cs', refreshToken: 'rt' });
});

test('the store is mode 0600, keeps each id, drops a bad entry, and goes when emptied', () => {
  const d = dir(), p = join(d, 'connections.json');
  const s = parseSecret('imap', FM) as any;
  putConnection(ID, s, p);
  putConnection('0v2', { kind: 'gmail', clientId: 'c', clientSecret: 's', refreshToken: 'r' }, p);
  assert.equal(statSync(p).mode & 0o777, 0o600);
  assert.deepEqual(Object.keys(loadConnections(p)).sort(), ['0v1.abcde', '0v2']);
  assert.deepEqual(readdirSync(d), ['connections.json']);
  assert.throws(() => putConnection('../x', s, p));
  // a hand-broken entry is dropped, the rest kept
  const raw = JSON.parse(readFileSync(p, 'utf8'));
  raw['0v3'] = { kind: 'imap' };
  writeFileSync(p, JSON.stringify(raw));
  assert.deepEqual(Object.keys(loadConnections(p)).sort(), ['0v1.abcde', '0v2']);
  assert.equal(removeConnection(ID, p), true);
  assert.equal(removeConnection(ID, p), false);
  assert.equal(removeConnection('0v2', p), true);
  assert.deepEqual(readdirSync(d), []);
});

test('grants parse leniently, need a scope, and get unique names', () => {
  const g = parseGrants([
    { id: ID, name: 'Fastmail', scopes: ['read', 'send', 'fly'], confirm: ['send'], allow: [' Bob@X.com ', '@corp.com', 7] },
    { id: '0v2', name: 'Fastmail', scopes: ['read'] },
    { id: '0v3', scopes: [] },
    { id: 'nope', scopes: ['read'] },
  ]);
  assert.deepEqual(g, [
    { id: ID, name: 'Fastmail', scopes: ['read', 'send'], confirm: ['send'], allow: ['bob@x.com', '@corp.com'] },
    { id: '0v2', name: "Fastmail'", scopes: ['read'], confirm: [], allow: [] },
  ]);
  assert.deepEqual(parseGrants('x'), []);
});

test('only an owner start keeps its grants', () => {
  const raw = JSON.stringify({ account: 'work', connections: [{ id: ID, scopes: ['send'] }] });
  const a = JSON.parse(raw);
  assert.equal(stripGrants(a, raw, true), raw);
  const b = JSON.parse(raw);
  const out = stripGrants(b, raw, false);
  assert.deepEqual(JSON.parse(out), { account: 'work' });
  assert.equal('connections' in b, false);
  const plain = '{"account":"work"}';
  assert.equal(stripGrants(JSON.parse(plain), plain, false), plain);
});

test('the send allowlist: exact address, whole domain, or *', () => {
  assert.equal(allowedRecipient('Bob@X.com', ['bob@x.com']), true);
  assert.equal(allowedRecipient('eve@x.com', ['bob@x.com']), false);
  assert.equal(allowedRecipient('a@corp.com', ['@corp.com']), true);
  assert.equal(allowedRecipient('a@evil-corp.com', ['@corp.com']), false);
  assert.equal(allowedRecipient('a@sub.corp.com', ['@corp.com']), false);
  assert.equal(allowedRecipient('anyone@any.where', ['*']), true);
  assert.equal(allowedRecipient('a@b.c', []), false);
  assert.equal(allowedRecipient('not-an-address', ['*']), false);
});

test('the envelope reads the connection requests', () => {
  const one = (body: unknown) => decodeMessage(frame([stringToCord('reins'), stringToCord(JSON.stringify({ v: 1, id: 'r1', kind: 'req', body }))]));
  assert.deepEqual((one({ action: 'connection-put', id: ID, kind: 'imap', fields: '{}' }) as any).req,
    { action: 'connection-put', id: ID, kind: 'imap', fields: '{}' });
  assert.deepEqual((one({ action: 'connection-check', id: ID }) as any).req, { action: 'connection-check', id: ID });
  assert.deepEqual((one({ action: 'connection-remove', id: ID }) as any).req, { action: 'connection-remove', id: ID });
  assert.ok('error' in (one({ action: 'connection-put', id: ID, kind: 'imap' }) as any));
});

const fakeBackend = (check: () => Promise<string>, revoked: string[] = []): MailBackend => ({
  kind: 'imap', check, close: async () => {}, revoke: async () => { revoked.push('yes'); },
} as any);

test('a check says ok, refused or failing, and never quotes the secret', async () => {
  const s = parseSecret('imap', FM) as any;
  assert.deepEqual(await checkConnection(s, 1000, () => fakeBackend(async () => 'me@fastmail.com')),
    { status: 'ok', detail: 'connected as me@fastmail.com', address: 'me@fastmail.com' });
  const refused = await checkConnection(s, 1000, () => fakeBackend(async () => {
    throw Object.assign(new Error('Invalid login for app-pass-1234'), { code: 'EAUTH' });
  }));
  assert.equal(refused.status, 'failing');
  assert.match(refused.detail, /^login refused/);
  assert.equal(refused.detail.includes('app-pass-1234'), false);
  const reauth = await checkConnection({ kind: 'gmail', clientId: 'c', clientSecret: 'sss', refreshToken: 'rrrr' }, 1000,
    () => fakeBackend(async () => { throw new GmailAuthError('invalid_grant'); }));
  assert.equal(reauth.status, 'reauth');
  const slow = await checkConnection(s, 30, () => fakeBackend(() => new Promise(() => {})));
  assert.deepEqual(slow, { status: 'failing', detail: 'no answer in 0 s' });
  assert.equal(redact('x app-pass-1234 y', s), 'x [secret] y');
  assert.ok(new GmailAuthError('x') instanceof MailError);
});

test('auto-allow never answers a confirm card', () => {
  const allowed: string[] = [];
  const a = new AutoAllow(() => 1, (_k, answer) => allowed.push(answer), 1);
  a.asked('k', 'perm-1+confirm', 'mail_send', '{}');
  a.asked('k', 'perm-2', 'Bash', '{}');
  assert.equal(a.open('k'), 1);
});

test('the harness stores, checks and removes a connection, reporting no secret', async () => {
  const cfgDir = dir();
  const cfgPath = join(cfgDir, 'harness.json');
  const cfg = { ...loadConfig('/nonexistent'), accounts: [{ id: 'work', configDir: cfgDir }] };
  const ship = new FakeShip();
  await ship.listen();
  const revoked: string[] = [];
  let ok = true;
  const harness = new Harness(ship.sockPath, [new EchoDriver()], { reconnectMs: 50, cfg, cfgPath,
    connBackend: () => fakeBackend(async () => { if (!ok) throw Object.assign(new Error('bad app-pass-1234'), { code: 'EAUTH' }); return 'me@fastmail.com'; }, revoked) });
  await harness.start();
  for (let i = 0; i < 500 && !ship.received.some((m: any) => m.event?.type === 'hello'); i++) await sleep(10);
  const reports = () => ship.received.map((m: any) => m.event).filter((e: any) => e?.type === 'report' && e.kind === 'connection');
  const next = async (n: number) => { for (let i = 0; i < 200 && reports().length < n; i++) await sleep(10); return reports()[n - 1]; };

  ship.sendReq('r1', { action: 'connection-put', id: ID, kind: 'imap', fields: JSON.stringify(FM) } as any);
  assert.deepEqual((await next(1)).body, { id: ID, status: 'ok', detail: 'connected as me@fastmail.com', address: 'me@fastmail.com' });
  assert.equal(loadConnections(join(cfgDir, 'connections.json'))[ID]?.kind, 'imap');

  ok = false;
  ship.sendReq('r2', { action: 'connection-check', id: ID } as any);
  const bad = (await next(2)).body;
  assert.equal(bad.status, 'failing');
  assert.equal(JSON.stringify(bad).includes('app-pass-1234'), false);

  ship.sendReq('r3', { action: 'connection-put', id: '0v9', kind: 'imap', fields: JSON.stringify({ ...FM, password: '' }) } as any);
  assert.match((await next(3)).body.detail, /password missing; nothing stored/);
  assert.equal(loadConnections(join(cfgDir, 'connections.json'))['0v9'], undefined);

  ship.sendReq('r4', { action: 'connection-remove', id: ID } as any);
  assert.deepEqual((await next(4)).body, { id: ID, status: 'gone', detail: 'removed' });
  assert.deepEqual(revoked, ['yes']);
  ship.sendReq('r5', { action: 'connection-check', id: ID } as any);
  assert.deepEqual((await next(5)).body, { id: ID, status: 'gone', detail: 'not held here' });
  // nothing the ship heard carries the password
  assert.equal(JSON.stringify(ship.received.map((m: any) => m.event)).includes('app-pass-1234'), false);
  await harness.stop(); await ship.close();
});
