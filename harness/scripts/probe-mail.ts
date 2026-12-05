// A live probe of the mail backends against real accounts, with no ship.
//
//   node --import tsx scripts/probe-mail.ts [file] [--send] [--organize]
//
// [file] (default probe/connections.json, git-ignored, mode 600) holds
// one entry per account, as the harness keeps them:
//   { "fastmail": { "kind": "imap", "address": "", "password": "" },
//     "gmail": { "kind": "gmail", "clientId": "", "clientSecret": "", "refreshToken": "" } }
// An entry whose secret is empty is skipped. A Gmail entry with a client
// but no refresh token signs in first: it prints Google's consent URL,
// listens on 127.0.0.1 for the redirect, and writes the token it gets into
// the file without printing it.
//
// Each account: check, folders, a search of the inbox, a read and a thread
// of its newest message (sizes only, never the mail itself), and a draft
// to itself, read back and deleted. --organize flags and unflags that
// message. --send mails the account itself one line.
import { createHash, randomBytes } from 'node:crypto';
import { chmodSync, readFileSync, writeFileSync } from 'node:fs';
import { createServer } from 'node:http';
import { parseSecret, type ConnSecret } from '../src/connections.js';
import { backendOf, checkConnection, redact } from '../src/mail/index.js';

const args = process.argv.slice(2);
const file = args.find(a => !a.startsWith('--')) ?? 'probe/connections.json';
const SEND = args.includes('--send'), ORGANIZE = args.includes('--organize');

const raw: Record<string, Record<string, unknown>> = JSON.parse(readFileSync(file, 'utf8'));
chmodSync(file, 0o600);

const b64url = (b: Buffer) => b.toString('base64url');

async function gmailSignIn(name: string, e: Record<string, unknown>): Promise<void> {
  const clientId = String(e.clientId).trim(), clientSecret = String(e.clientSecret).trim();
  const verifier = b64url(randomBytes(32));
  const challenge = b64url(createHash('sha256').update(verifier).digest());
  const state = b64url(randomBytes(16));
  const scopes = ['gmail.readonly', 'gmail.modify', 'gmail.compose', 'gmail.send'].map(s => `https://www.googleapis.com/auth/${s}`);
  const code = await new Promise<{ code: string; redirect: string }>((resolve, reject) => {
    const srv = createServer((req, res) => {
      const u = new URL(req.url ?? '/', 'http://127.0.0.1');
      if (!u.searchParams.has('state')) { res.end(); return; }
      res.end(u.searchParams.get('code') ? 'Signed in. Close this tab.' : 'Not signed in.');
      srv.close();
      if (u.searchParams.get('state') !== state) reject(new Error('the answer was not for this sign-in'));
      else if (!u.searchParams.get('code')) reject(new Error(`Google said ${u.searchParams.get('error')}`));
      else resolve({ code: u.searchParams.get('code')!, redirect });
    });
    let redirect = '';
    srv.listen(0, '127.0.0.1', () => {
      redirect = `http://127.0.0.1:${(srv.address() as any).port}`;
      const q = new URLSearchParams({ client_id: clientId, redirect_uri: redirect, response_type: 'code', scope: scopes.join(' '),
        code_challenge: challenge, code_challenge_method: 'S256', state, access_type: 'offline', prompt: 'consent' });
      console.log(`${name}: open this in a browser to sign in:\n  https://accounts.google.com/o/oauth2/v2/auth?${q}`);
    });
  });
  const r = await fetch('https://oauth2.googleapis.com/token', { method: 'POST', body: new URLSearchParams({
    client_id: clientId, client_secret: clientSecret, code: code.code, code_verifier: verifier,
    redirect_uri: code.redirect, grant_type: 'authorization_code' }) });
  const j: any = await r.json().catch(() => ({}));
  if (typeof j.refresh_token !== 'string') throw new Error(`no refresh token: ${j.error_description ?? j.error ?? r.status}`);
  e.refreshToken = j.refresh_token;
  writeFileSync(file, JSON.stringify(raw, null, 2) + '\n', { mode: 0o600 });
  console.log(`${name}: signed in; the refresh token is in ${file}`);
}

function step(name: string, what: string, ok: boolean, more = '') {
  console.log(`  ${ok ? 'ok  ' : 'FAIL'} ${what}${more ? `: ${more}` : ''}`);
  if (!ok) failures.push(`${name}: ${what}`);
}
const failures: string[] = [];
let probed = 0;

async function probe(name: string, s: ConnSecret) {
  console.log(`${name} (${s.kind})`);
  const c = await checkConnection(s);
  step(name, 'check', c.status === 'ok', c.detail);
  if (c.status !== 'ok') return;
  const me = c.address!;
  const b = backendOf(s);
  const run = async (what: string, f: () => Promise<string>) => {
    try { step(name, what, true, await f()); return true; } catch (e: any) { step(name, what, false, redact(String(e?.message ?? e), s)); return false; }
  };
  try {
    await run('folders', async () => `${(await b.folders()).length} folders`);
    let newest = '';
    await run('search inbox', async () => {
      const hits = await b.search({ folder: 'INBOX', limit: 3 });
      newest = hits[0]?.id ?? '';
      return `${hits.length} found`;
    });
    if (newest) {
      await run('read newest', async () => { const m = await b.read(newest); return `${m.text.length} chars, ${m.attachments.length} attachments`; });
      await run('thread of newest', async () => `${(await b.thread(newest)).length} messages`);
      if (ORGANIZE) {
        await run('flag and unflag newest', async () => {
          await b.mark(newest, { flagged: true }); await b.mark(newest, { flagged: false }); return 'done';
        });
      }
    }
    const body = { to: [me], cc: [], bcc: [], subject: 'reins probe draft', body: 'A draft the reins mail probe made; it deletes it.' };
    let draft = '';
    await run('save a draft', async () => (draft = await b.draft(body)));
    if (draft) {
      await run('read the draft back', async () => {
        const d = await b.readDraft(draft);
        if (d.to.join() !== me.toLowerCase()) throw new Error(`its recipient came back as ${d.to.join()}`);
        return 'recipient kept';
      });
      await run('delete the draft', async () => { await b.deleteDraft(draft); return 'gone'; });
    }
    if (SEND) await run(`send to ${me}`, async () => b.send({ ...body, subject: 'reins probe', body: 'The reins mail probe sent this to its own account.' }));
  } finally {
    await b.close().catch(() => undefined);
  }
}

for (const [name, e] of Object.entries(raw)) {
  const kind = String(e.kind ?? '');
  if (kind === 'gmail' && !e.refreshToken && e.clientId && e.clientSecret) await gmailSignIn(name, e);
  const filled = kind === 'gmail' ? e.refreshToken : e.password;
  if (!filled) { console.log(`${name}: no secret filled in; skipped`); continue; }
  const s = parseSecret(kind, e);
  if ('error' in s) { console.log(`${name}: ${s.error}`); failures.push(name); continue; }
  probed++;
  await probe(name, s);
}
if (!probed) { console.log(`\nnothing to probe: fill in a secret in ${file}`); process.exit(2); }
console.log(failures.length ? `\n${failures.length} failed:\n  ${failures.join('\n  ')}` : '\nall passed');
process.exit(failures.length ? 1 : 0);
