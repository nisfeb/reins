import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, readdirSync, readFileSync, statSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { setTimeout as sleep } from 'node:timers/promises';
import {
  allowedRecipient, envNameOk, loadConnections, parseGrants, parseSecret, putConnection, removeConnection, stripGrants,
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

test('a plain secret needs a value and a variable the session does not run on', () => {
  assert.deepEqual(parseSecret('secret', { value: ' tok ', env: 'GH_TOKEN' }), { kind: 'secret', value: 'tok', env: 'GH_TOKEN' });
  assert.match((parseSecret('secret', { value: '', env: 'GH_TOKEN' }) as any).error, /value is missing/);
  for (const env of ['PATH', 'gh_token', 'LD_PRELOAD', 'CLAUDE_CODE_OAUTH_TOKEN', 'NODE_OPTIONS', 'GIT_SSH_COMMAND', '1X', 'A-B', 'X'.repeat(65)])
    assert.ok('error' in parseSecret('secret', { value: 'v', env }), env);
  assert.ok(envNameOk('BRAVE_SEARCH_KEY'));
});

test('the harness stores a plain secret as ok at once, its address the variable, and never says its value', async () => {
  const cfgDir = dir();
  const ship = new FakeShip();
  await ship.listen();
  const harness = new Harness(ship.sockPath, [new EchoDriver()], { reconnectMs: 50, cfg: loadConfig('/nonexistent'), cfgPath: join(cfgDir, 'harness.json') });
  await harness.start();
  for (let i = 0; i < 500 && !ship.received.some((m: any) => m.event?.type === 'hello'); i++) await sleep(10);
  ship.sendReq('r1', { action: 'connection-put', id: ID, kind: 'secret', fields: JSON.stringify({ value: 'tok-12345', env: 'GH_TOKEN' }) } as any);
  const rep = async () => { for (let i = 0; i < 200; i++) { const r = ship.received.find((m: any) => m.event?.kind === 'connection') as any; if (r) return r.event; await sleep(10); } };
  assert.deepEqual((await rep()).body, { id: ID, status: 'ok', detail: 'stored; sessions granted it get $GH_TOKEN', address: 'GH_TOKEN' });
  harness.audit({ controller: '~zod', key: '0v5' }, { id: ID, tool: 'env', outcome: 'ok', note: 'set as $GH_TOKEN' });
  harness.audit({ controller: '~zod', key: '0v5' }, { id: 'nope', tool: 'env', outcome: 'ok', note: '' });
  for (let i = 0; i < 200 && !ship.received.some((m: any) => m.event?.kind === 'conn-audit'); i++) await sleep(10);
  await sleep(30);
  assert.deepEqual(ship.received.filter((m: any) => m.event?.kind === 'conn-audit').map((m: any) => m.event.body),
    [{ id: ID, sid: { controller: '~zod', key: '0v5' }, tool: 'env', outcome: 'ok', note: 'set as $GH_TOKEN' }]);
  assert.equal(JSON.stringify(ship.received).includes('tok-12345'), false);
  await harness.stop(); await ship.close();
});

test('the harness watches an inbox it is told to, reporting each new mark once, across a restart', async () => {
  const cfgDir = dir();
  const cfgPath = join(cfgDir, 'harness.json');
  putConnection(ID, parseSecret('imap', FM) as any, join(cfgDir, 'connections.json'));
  let mark = '100';
  const backend = () => ({ kind: 'imap', inboxMark: async () => mark, close: async () => {} }) as any;
  const run = async (f: (ship: FakeShip, marks: () => string[]) => Promise<void>) => {
    const ship = new FakeShip();
    await ship.listen();
    const harness = new Harness(ship.sockPath, [new EchoDriver()], { reconnectMs: 50, cfg: loadConfig('/nonexistent'), cfgPath, connBackend: backend, watchMs: 40 });
    await harness.start();
    for (let i = 0; i < 500 && !ship.received.some((m: any) => m.event?.type === 'hello'); i++) await sleep(10);
    await f(ship, () => ship.received.filter((m: any) => m.event?.kind === 'conn-mail').map((m: any) => `${m.event.body.id} ${m.event.body.mark}`));
    await harness.stop(); await ship.close();
  };
  await run(async (ship, marks) => {
    await sleep(100);
    assert.deepEqual(marks(), [], 'nothing watched yet');
    ship.sendReq('w1', { action: 'connection-watch', id: ID, on: true } as any);
    for (let i = 0; i < 100 && !marks().length; i++) await sleep(10);
    await sleep(100);
    assert.deepEqual(marks(), [`${ID} 100`]);
    mark = '99';                    // the newest archived: not new mail
    await sleep(100);
    mark = '105';
    for (let i = 0; i < 100 && marks().length < 2; i++) await sleep(10);
    assert.deepEqual(marks(), [`${ID} 100`, `${ID} 105`]);
  });
  // a restart remembers both the watch and the mark
  await run(async (ship, marks) => {
    await sleep(150);
    assert.deepEqual(marks(), []);
    mark = '106';
    for (let i = 0; i < 100 && !marks().length; i++) await sleep(10);
    assert.deepEqual(marks(), [`${ID} 106`]);
    ship.sendReq('w2', { action: 'connection-watch', id: ID, on: false } as any);
    await sleep(30);
    mark = '200';
    await sleep(150);
    assert.deepEqual(marks(), [`${ID} 106`]);
  });
  assert.equal(statSync(join(cfgDir, 'connections.json')).mode & 0o777, 0o600);
});

test('a mark moves on only forward', async () => {
  const { moved } = await import('../src/watch.js');
  assert.ok(moved('', '0'));
  assert.ok(moved('100', '101'));
  assert.ok(!moved('100', '100'));
  assert.ok(!moved('100', '99'));
  assert.ok(!moved('100', 'x'));
  assert.ok(moved('99', '18446744073709551717'));
});
