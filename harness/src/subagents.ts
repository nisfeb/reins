// Subagents (Task/Agent tool runs) as compact {"subagent":{...}} blocks:
// one on start, throttled ones as they work, one on finish. Their own
// message streams (parent_tool_use_id set) only move their activity, so
// a long subagent does not flood the session log.
type Status = 'running' | 'done' | 'failed' | 'stopped';

interface Sub {
  id: string; type: string; description: string; status: Status; activity: string;
  tokens?: number; durationMs?: number; summary?: string;
  // when its task started here (epoch ms): a client's timer counts from it,
  // so reopening the session never restarts the count
  startedAt: number;
  toolUseId?: string; lastEmit: number; timer: NodeJS.Timeout | null; summarized: boolean; lastSent: string;
}

export interface Running { type: string; description: string; startedAt: number }

const THROTTLE_MS = 5000;
const ACTIVITY_MAX = 120;
const ARG_KEYS = ['file_path', 'notebook_path', 'path', 'command', 'pattern', 'url', 'query', 'description'];

function clip(s: string): string {
  const flat = s.replace(/\s+/g, ' ').trim();
  return flat.length > ACTIVITY_MAX ? `${flat.slice(0, ACTIVITY_MAX - 1)}…` : flat;
}

function toolActivity(name: string, input: any): string {
  const arg = ARG_KEYS.map(k => input?.[k]).find(v => typeof v === 'string' && v.trim());
  return clip(arg ? `${name} ${arg}` : name);
}

export class Subagents {
  // the ones not yet over: a subagent goes once its final summary is sent
  private subs = new Map<string, Sub>();
  private byToolUse = new Map<string, Sub>();
  constructor(private emit: (content: string) => void, private onChange: () => void = () => {}) {}

  // any subagent still running: the session counts as working while so
  anyRunning(): boolean {
    for (const s of this.subs.values()) if (s.status === 'running') return true;
    return false;
  }

  // the running ones, oldest first: what holds the session working
  running(): Running[] {
    return [...this.subs.values()].filter(s => s.status === 'running')
      .map(({ type, description, startedAt }) => ({ type, description, startedAt }))
      .sort((a, b) => a.startedAt - b.startedAt);
  }

  // true when the message belonged to a subagent and is consumed
  handle(m: any): boolean {
    if (m?.type === 'system') {
      switch (m.subtype) {
        case 'task_started': this.started(m); return true;
        case 'task_progress': this.progress(m); return true;
        case 'task_updated': this.updated(m); return true;
        case 'task_notification': this.notified(m); return true;
        default: return false;
      }
    }
    if ((m?.type === 'assistant' || m?.type === 'user') && typeof m.parent_tool_use_id === 'string') {
      const sub = this.byToolUse.get(m.parent_tool_use_id);
      if (sub && m.type === 'assistant' && Array.isArray(m.message?.content)) {
        for (const b of m.message.content) {
          if (b?.type === 'tool_use') sub.activity = toolActivity(String(b.name), b.input);
          else if (b?.type === 'text' && typeof b.text === 'string' && b.text.trim()) {
            sub.activity = clip(b.text.trim().split('\n').at(-1) ?? '');
          }
        }
        this.soon(sub);
      }
      return true;
    }
    return false;
  }

  stop(): void { for (const s of this.subs.values()) if (s.timer) clearTimeout(s.timer); }

  // the session is ending: every running subagent ends with it
  stopAll(): void {
    for (const s of this.subs.values()) if (s.status === 'running') { s.status = 'stopped'; this.now(s); }
    this.stop();
  }

  private started(m: any): void {
    if (m.skip_transcript || this.subs.has(m.task_id)) return;
    const sub: Sub = { id: String(m.task_id), type: String(m.subagent_type ?? m.task_type ?? 'agent'),
      description: String(m.description ?? ''), status: 'running', activity: '', startedAt: Date.now(),
      ...(typeof m.tool_use_id === 'string' ? { toolUseId: m.tool_use_id } : {}),
      lastEmit: 0, timer: null, summarized: false, lastSent: '' };
    this.subs.set(sub.id, sub);
    if (sub.toolUseId) this.byToolUse.set(sub.toolUseId, sub);
    this.now(sub);
  }

  private progress(m: any): void {
    const sub = this.subs.get(m.task_id);
    if (!sub || sub.status !== 'running') return;
    if (typeof m.last_tool_name === 'string') sub.activity = clip(m.last_tool_name);
    else if (typeof m.summary === 'string') sub.activity = clip(m.summary);
    this.usage(sub, m.usage);
    this.soon(sub);
  }

  private updated(m: any): void {
    const sub = this.subs.get(m.task_id);
    const st = m.patch?.status;
    if (!sub || sub.status !== 'running') return;
    const end: Status | null = st === 'completed' ? 'done' : st === 'failed' ? 'failed' : st === 'killed' ? 'stopped' : null;
    if (end) { sub.status = end; this.now(sub); }
  }

  private notified(m: any): void {
    const sub = this.subs.get(m.task_id);
    if (!sub || sub.summarized) return;
    if (sub.status === 'running') sub.status = m.status === 'completed' ? 'done' : m.status === 'failed' ? 'failed' : 'stopped';
    this.usage(sub, m.usage);
    if (typeof m.summary === 'string' && m.summary) sub.summary = m.summary;
    sub.summarized = true;
    this.now(sub);
    // nothing more comes for it: its later stream messages are still consumed
    this.subs.delete(sub.id);
    if (sub.toolUseId) this.byToolUse.delete(sub.toolUseId);
  }

  private usage(sub: Sub, u: any): void {
    if (typeof u?.total_tokens === 'number') sub.tokens = u.total_tokens;
    if (typeof u?.duration_ms === 'number') sub.durationMs = u.duration_ms;
  }

  // emit now if the throttle allows, else once when it does, with the newest state
  private soon(sub: Sub): void {
    if (sub.timer) return;
    const wait = sub.lastEmit + THROTTLE_MS - Date.now();
    if (wait <= 0) return this.now(sub);
    sub.timer = setTimeout(() => { sub.timer = null; if (sub.status === 'running') this.now(sub); }, wait);
    sub.timer.unref();
  }

  // send the current state, unless it is what was last sent
  private now(sub: Sub): void {
    if (sub.timer) { clearTimeout(sub.timer); sub.timer = null; }
    const { id, type, description, status, activity, tokens, durationMs, summary, startedAt } = sub;
    const payload = JSON.stringify({ subagent: { id, type, description, status, activity, startedAt,
      ...(tokens !== undefined ? { tokens } : {}), ...(durationMs !== undefined ? { durationMs } : {}),
      ...(summary !== undefined ? { summary } : {}) } });
    if (payload === sub.lastSent) return;
    sub.lastSent = payload;
    sub.lastEmit = Date.now();
    this.emit(payload);
    this.onChange();   // a start or finish may flip the session's working state
  }
}
