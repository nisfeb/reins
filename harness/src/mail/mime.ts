// Raw messages both ways, shared by the backends: an Outgoing composed to
// RFC 822 bytes (nodemailer's composer), and raw bytes parsed into a
// Message (mailparser).
import MailComposer from 'nodemailer/lib/mail-composer/index.js';
import addressparser from 'nodemailer/lib/addressparser/index.js';
import { simpleParser, type AddressObject, type ParsedMail, type SimpleParserOptions } from 'mailparser';
import { TEXT_MAX, type Attachment, type Message, type Outgoing } from './types.js';

/** The bare addresses in a list of fields like "Name <a@b>, c@d". */
export function addresses(fields: string[]): string[] {
  const out: string[] = [];
  for (const f of fields) for (const a of addressparser(f, { flatten: true })) if (a.address) out.push(a.address.toLowerCase());
  return out;
}

const reSubject = (s: string) => (/^re:/i.test(s.trim()) ? s : `Re: ${s}`);

export function compose(from: string, m: Outgoing, opts: { keepBcc?: boolean } = {}): Promise<Buffer> {
  const r = m.replyTo;
  const c = new MailComposer({
    from,
    to: m.to.join(', ') || undefined,
    cc: m.cc.join(', ') || undefined,
    bcc: m.bcc.join(', ') || undefined,
    subject: r && !m.subject ? reSubject(r.subject) : m.subject,
    text: m.body,
    ...(r?.messageId ? { inReplyTo: r.messageId, references: [...r.references, r.messageId] }
      : m.inReplyTo ? { inReplyTo: m.inReplyTo, references: m.references ?? [] } : {}),
  } as any);
  const node = c.compile();
  // a stored draft keeps its Bcc, or sending it later would lose them;
  // so does what Gmail sends, which reads the Bcc from the header itself.
  // keepBcc is a property of the built node, not a composer option.
  if (opts.keepBcc) (node as any).keepBcc = true;
  return new Promise((resolve, reject) => node.build((e: Error | null, b: Buffer) => (e ? reject(e) : resolve(b))));
}

const addrText = (a: AddressObject | AddressObject[] | undefined): string =>
  !a ? '' : Array.isArray(a) ? a.map(x => x.text).join(', ') : a.text;

// the text of a message: its plain part, else its HTML as text
function bodyText(p: ParsedMail): string {
  const t = (p.text ?? '').trim() || (typeof p.html === 'string' ? htmlText(p.html) : '');
  return t.length > TEXT_MAX ? `${t.slice(0, TEXT_MAX)}\n[... cut: ${t.length - TEXT_MAX} more characters]` : t;
}

export function htmlText(html: string): string {
  return html
    .replace(/<(script|style)[\s\S]*?<\/\1>/gi, '')
    .replace(/<br\s*\/?>|<\/(p|div|li|tr|h\d)>/gi, '\n')
    .replace(/<[^>]+>/g, '')
    .replace(/&nbsp;/g, ' ').replace(/&lt;/g, '<').replace(/&gt;/g, '>').replace(/&quot;/g, '"').replace(/&#39;/g, "'").replace(/&amp;/g, '&')
    .replace(/[ \t]+\n/g, '\n').replace(/\n{3,}/g, '\n\n').trim();
}

export async function parse(raw: Buffer, base: { id: string; flags: string[]; folder?: string }): Promise<Message> {
  const p: ParsedMail = await simpleParser(raw, { skipImageLinks: true, skipTextToHtml: true } as SimpleParserOptions);
  const attachments: Attachment[] = p.attachments.map((a, i) => ({
    part: String(i + 1), name: a.filename ?? `attachment-${i + 1}`, type: a.contentType, size: a.size,
  }));
  const refs = p.references ? (Array.isArray(p.references) ? p.references : [p.references]) : [];
  return {
    ...base,
    from: addrText(p.from), to: addrText(p.to), cc: addrText(p.cc),
    subject: p.subject ?? '', date: (p.date ?? new Date(0)).toISOString(),
    messageId: p.messageId ?? '', references: refs, text: bodyText(p), attachments,
  };
}

/** The [part]th attachment (1-based, as parse numbers them). */
export async function attachmentOf(raw: Buffer, part: string): Promise<{ name: string; type: string; data: Buffer }> {
  const p = await simpleParser(raw);
  const a = p.attachments[Number(part) - 1];
  if (!a) throw new Error(`no attachment ${part}`);
  return { name: a.filename ?? `attachment-${part}`, type: a.contentType, data: a.content };
}

/** An Outgoing back from a stored draft's bytes. */
export async function outgoingOf(raw: Buffer): Promise<Outgoing> {
  const p = await simpleParser(raw);
  const list = (a: AddressObject | AddressObject[] | undefined) => addresses([addrText(a)].filter(Boolean));
  return { to: list(p.to), cc: list(p.cc), bcc: list(p.bcc), subject: p.subject ?? '', body: (p.text ?? '').trimEnd(),
    ...(p.inReplyTo ? { inReplyTo: p.inReplyTo } : {}),
    ...(p.references ? { references: Array.isArray(p.references) ? p.references : [p.references] } : {}) };
}
