// Session labels: a couple of words that say what a session is working on
// now, so a list of sessions reads as a list of work. A small model is
// asked after each message the user sends; its answer goes to the ship as
// a {sessionTitle} output block (protocol 16), which the desk keeps as the
// session's title unless the user named the session by hand. The project
// is not part of the label: the app shows it beside the label.
import { tmpdir } from 'node:os';
import { errLine } from './reports.js';

export const LABEL_MODEL = 'haiku';
export const LABEL_TIMEOUT_MS = 45_000;
const ASKS_KEPT = 4;        // the user's last messages the model sees
const ASK_CHARS = 600;      // of each, and of the agent's last reply
const LABEL_CHARS = 40;
const LABEL_WORDS = 4;

export const LABEL_SYSTEM = [
  'You label coding-agent sessions for a dashboard, so its owner can tell sessions apart at a glance.',
  'Reply with the label only: 2 or 3 words, lowercase, the shortest that tells it apart, naming the feature, bug or task being worked on right now. Examples: "dark mode toggle", "csv export bug", "invoice email template", "search index migration".',
  'Use only what the messages say: never invent a name, number or version that is not in them.',
  'Name the work, not the request: no verbs like "implement" or "help with", no project name, no punctuation, no quotes, no explanation.',
  'The newest user message decides. If it asks for something different from what the current label names, write a new label for it, even when the earlier messages and the agent\'s reply are about the old work.',
  'If it carries on the same work (a follow-up, an answer, "do it", "yes", "release it"), reply with the current label exactly.',
  'If you cannot tell what the work is, reply with a single dash.',
].join('\n');

// asks the model one question and gives its answer's text
export type LabelAsk = (prompt: string) => Promise<string>;

// what the harness itself sends a session is no word on its purpose, nor
// is a slash command
export function labelWorthy(text: string): boolean {
  const t = text.trim();
  return t.length > 0 && !t.startsWith('/') && !t.startsWith('[reins]') && !t.startsWith('Status check on reins task');
}

const cut = (s: string, n: number) => { const t = s.trim().replace(/\s+/g, ' '); return t.length > n ? `${t.slice(0, n)}…` : t; };

export function labelPrompt(asks: string[], current: string, reply: string): string {
  const earlier = asks.slice(0, -1);
  return [
    `Current label: ${current || '(none yet)'}`,
    ...(earlier.length ? ['Earlier user messages, oldest first:', ...earlier.map((a, i) => `${i + 1}. ${a}`)] : []),
    ...(reply ? [`The agent's latest reply, only as context for a short message: ${cut(reply, ASK_CHARS)}`] : []),
    `Newest user message: ${asks[asks.length - 1] ?? ''}`,
  ].join('\n');
}

// the model's answer as a label: its last line (a model that explains
// itself puts the label last), no quotes or end punctuation, a
// few words; null for a dash, nothing, or an answer that is no label
export function cleanLabel(raw: string): string | null {
  const line = raw.trim().split('\n').pop()?.trim() ?? '';
  const l = line.replace(/^(label|current label)\s*:\s*/i, '').replace(/^["'`“”]+|["'`“”.!,;:]+$/g, '').trim().toLowerCase();
  if (!l || /^[-–—]+$/.test(l)) return null;
  if (l.length > LABEL_CHARS || l.split(/\s+/).length > LABEL_WORDS) return null;
  return l;
}

// One session's labels. heard() takes each message the user sends and
// said() the agent's replies; a new label is given to [emit]. One question
// is out at a time: a message that comes meanwhile asks again after it.
export class Labeler {
  private asks: string[] = [];
  private reply = '';
  private current = '';
  private busy = false;
  private dirty = false;
  private stopped = false;
  constructor(private ask: LabelAsk, private emit: (label: string) => void, current = '') { this.current = current; }

  said(text: string): void { if (text.trim()) this.reply = text; }

  heard(text: string): void {
    if (this.stopped || !labelWorthy(text)) return;
    this.asks.push(cut(text, ASK_CHARS));
    if (this.asks.length > ASKS_KEPT) this.asks.shift();
    void this.run();
  }

  stop(): void { this.stopped = true; }

  private async run(): Promise<void> {
    if (this.busy) { this.dirty = true; return; }
    this.busy = true;
    try {
      do {
        this.dirty = false;
        try {
          const label = cleanLabel(await this.ask(labelPrompt(this.asks, this.current, this.reply)));
          if (this.stopped) return;
          if (label && label !== this.current) { this.current = label; this.emit(label); }
        } catch (e) {
          // not worth a word to the user: a message that came meanwhile, or
          // the next, asks again
          console.error(`[labels] no label: ${errLine(e)}`);
        }
      } while (this.dirty && !this.stopped);
    } finally {
      this.busy = false;
    }
  }
}

// The real ask: one turn of a small model through the SDK, logged in as
// the session's account ([env], known once the session starts), with no
// tools, no settings, no MCP servers and no transcript kept.
export function sdkLabelAsk(queryFn: (a: any) => AsyncIterable<any>, env: () => Promise<NodeJS.ProcessEnv>): LabelAsk {
  return prompt => sdkAsk(queryFn, env, LABEL_SYSTEM, prompt);
}

// One question to [model] under [system], as above: its answer's text.
export async function sdkAsk(queryFn: (a: any) => AsyncIterable<any>, env: () => Promise<NodeJS.ProcessEnv>,
                             system: string, prompt: string, model = LABEL_MODEL): Promise<string> {
  const abort = new AbortController();
  const timer = setTimeout(() => abort.abort(), LABEL_TIMEOUT_MS);
  timer.unref();
  try {
    let out = '';
    for await (const m of queryFn({ prompt, options: {
      model, systemPrompt: system, tools: [], settingSources: [], maxTurns: 1,
      // nor the account's own MCP servers, plugins or connectors
      mcpServers: {}, strictMcpConfig: true,
      persistSession: false, cwd: tmpdir(), env: await env(), abortController: abort,
    } })) {
      if (m?.type === 'result' && m.subtype === 'success' && typeof m.result === 'string') out = m.result;
    }
    return out;
  } finally {
    clearTimeout(timer);
  }
}
