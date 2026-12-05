// The backend for a stored connection: IMAP and SMTP, or the Gmail API.
import type { ConnSecret, MailSecret } from '../connections.js';
import { GmailAuthError, GmailBackend } from './gmail.js';
import { ImapBackend } from './imap.js';
import type { MailBackend } from './types.js';

export function backendOf(s: MailSecret): MailBackend {
  return s.kind === 'gmail' ? new GmailBackend(s) : new ImapBackend(s);
}

export const CONN_CHECK_MS = 30_000;

// a message cleaned of the secret's own values, in case an error quotes them
export function redact(msg: string, s: ConnSecret): string {
  const secrets = s.kind === 'gmail' ? [s.clientSecret, s.refreshToken] : s.kind === 'secret' ? [s.value] : [s.password];
  let out = msg;
  for (const x of secrets) if (x && x.length >= 4) out = out.split(x).join('[secret]');
  return out.slice(0, 400);
}

/**
 * Log in and look, within [ms]: ok with the address, reauth (Gmail wants a
 * new sign-in) or failing. A plain secret has nothing to log in to: it is
 * ok as stored, its address the variable it sets.
 */
export async function checkConnection(s: ConnSecret, ms = CONN_CHECK_MS,
    make: (s: MailSecret) => MailBackend = backendOf): Promise<{ status: 'ok' | 'failing' | 'reauth'; detail: string; address?: string }> {
  if (s.kind === 'secret') return { status: 'ok', detail: `stored; sessions granted it get $${s.env}`, address: s.env };
  const b = make(s);
  let timer: NodeJS.Timeout | undefined;
  try {
    const address = await Promise.race([
      b.check(),
      new Promise<never>((_, no) => { timer = setTimeout(() => no(new Error(`no answer in ${Math.round(ms / 1000)} s`)), ms); }),
    ]);
    return { status: 'ok', detail: `connected as ${address}`, address };
  } catch (e: any) {
    const why = redact(String(e?.responseText ?? e?.response ?? e?.message ?? e), s);
    if (e instanceof GmailAuthError) return { status: 'reauth', detail: why };
    if (e?.authenticationFailed || e?.code === 'EAUTH') return { status: 'failing', detail: `login refused: ${why}` };
    return { status: 'failing', detail: why };
  } finally {
    clearTimeout(timer);
    await b.close().catch(() => undefined);
  }
}
