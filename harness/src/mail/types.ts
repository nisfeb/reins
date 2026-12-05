// What the mail tools need of an account, whatever serves it (IMAP and
// SMTP, or the Gmail API). Ids are the backend's own strings: an IMAP one
// is <uid>@<folder>, a Gmail one the API's message id. A draft's id is
// prefixed "draft:".
export interface Summary {
  id: string;
  from: string;
  to: string;
  subject: string;
  date: string;                 // ISO
  flags: string[];              // unread, flagged, draft, and Gmail labels
  snippet?: string;
  folder?: string;
}

export interface Attachment { part: string; name: string; type: string; size: number }

export interface Message extends Summary {
  cc: string;
  messageId: string;            // the Message-ID header
  references: string[];
  text: string;
  attachments: Attachment[];
}

export interface Outgoing {
  to: string[]; cc: string[]; bcc: string[];
  subject: string;
  body: string;
  // a reply: the message answered, whose Message-ID and References it carries
  replyTo?: Message;
  // a stored draft's own threading headers, kept when it is sent
  inReplyTo?: string;
  references?: string[];
}

export interface SearchQuery {
  query?: string;
  folder?: string;
  since?: string;               // ISO date
  limit: number;
}

export interface MailBackend {
  readonly kind: 'imap' | 'gmail';
  /** Log in and look: the account's address, or a throw saying why not. */
  check(): Promise<string>;
  folders(): Promise<string[]>;
  search(q: SearchQuery): Promise<Summary[]>;
  read(id: string): Promise<Message>;
  thread(id: string): Promise<Message[]>;
  attachment(id: string, part: string): Promise<{ name: string; type: string; data: Buffer }>;
  mark(id: string, change: { read?: boolean; flagged?: boolean }): Promise<void>;
  /** Move to a folder (Gmail: a label, out of the inbox). "Archive" is the account's archive. Returns the message's id after. */
  move(id: string, folder: string): Promise<string>;
  /** Gmail only: add and remove labels. */
  label(id: string, add: string[], remove: string[]): Promise<void>;
  /** Save a draft, replacing [draftId] when given. Returns its id. */
  draft(m: Outgoing, draftId?: string): Promise<string>;
  /** The recipients and content of a draft, to check and send it. */
  readDraft(draftId: string): Promise<Outgoing>;
  deleteDraft(draftId: string): Promise<void>;
  /** Send; a sent draft is removed. Returns the sent message's id, when known. */
  send(m: Outgoing, draftId?: string): Promise<string>;
  close(): Promise<void>;
  /**
   * Where the inbox stands, as a decimal number that grows when mail
   * arrives (the mail watch: watch.ts). IMAP: UIDVALIDITY and UIDNEXT;
   * Gmail: the newest inbox message's date. '0' for an empty inbox.
   */
  inboxMark(): Promise<string>;
  /** Gmail: revoke the token at the provider, on removal. */
  revoke?(): Promise<void>;
}

export class MailError extends Error {}

// at most this much of a message's text reaches a session at once
export const TEXT_MAX = 60_000;
