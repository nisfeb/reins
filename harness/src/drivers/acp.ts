// An agent that speaks the Agent Client Protocol (newline-delimited
// JSON-RPC 2.0 over stdio), run as a child: Hermes (`hermes acp`) and
// Google Antigravity (`agy acp`). Message chunks are coalesced into one
// output per stretch of text, sent once the stretch ends or the agent goes
// quiet. A plain session (Hermes) shows a tool call as
// its title only. A rich one (Antigravity) shows each tool call with its
// input and result, its mode, its commands and its title, and can be
// interrupted, switched between modes and given a model.
import { EventEmitter } from 'node:events';
import { spawn, type ChildProcess } from 'node:child_process';
import { tmpdir } from 'node:os';
import { createInterface } from 'node:readline';
import { ALWAYS_OFFER, allowedEnv, splitAlways, type DriverSession } from '../driver.js';
import type { Running } from '../subagents.js';

// how long output must settle before a request still waiting is shown again
const REASK_MS = 1500;
// how long text must settle before it is sent with no tool call after it:
// an agent waiting on a timer or a background command says so, then goes
// quiet for minutes, and held text left the session looking stuck
const SETTLE_MS = 1000;
import type { Image } from '../envelope.js';

export interface Spend { check(): string | null; refresh(): Promise<void> }

export interface AcpOptions {
  /** The agent's name in what the session says ("hermes exited 3"). */
  name: string;
  bin: string;
  args: string[];
  /** Spend guardrails: a start is refused over the cap, and each turn refreshes it. */
  spend?: Spend | null;
  /** Tool calls in full, modes, commands, titles, interrupt and model. */
  rich?: boolean;
  /** What to tell the user when the agent says it is not signed in. */
  signIn?: string;
  /**
   * A permission request the harness answers allow at once, without asking
   * the user: [call] is its toolCall, [meta] its _meta, [mode] the
   * session's mode as reins names it (null until known), [dir] the
   * directory the agent runs in.
   */
  autoAllow?: (call: any, meta: any, mode: string | null, dir: string) => boolean;
  /**
   * A reins mode run as another of the agent's modes underneath, the
   * session still saying the reins one: {auto: 'accept-edits'} runs reins
   * auto as the agent's accept-edits, so its commands come to autoAllow.
   */
  modeAs?: Record<string, string>;
  /** A note to show for a tool call that waits (a timer), or null. */
  waitNote?: (update: any, now: number) => string | null;
  /**
   * The agent takes a prompt while another runs: it ends the running one
   * and goes on with the new, its calls still open (agy does). A message
   * is then sent at once, never queued behind a turn that may not end.
   */
  overlaps?: boolean;
}

// reins's permission modes and the ACP mode ids that mean the same
const MODE_IDS: Record<string, string[]> = {
  default: ['default'],
  acceptEdits: ['accept-edits', 'acceptEdits'],
  plan: ['plan'],
  auto: ['auto'],
  bypassPermissions: ['bypassPermissions', 'yolo'],
};

// an agent's mode id as reins names it, where reins has one
function reinsMode(id: string): string {
  return Object.keys(MODE_IDS).find(k => MODE_IDS[k].includes(id)) ?? id;
}

// what an agent says of the session itself, not of its conversation: taken
// even while an old conversation replays
const SESSION_STATE = new Set(['current_mode_update', 'available_commands_update', 'session_info_update', 'config_option_update']);

// what a tool's result shows at most, as Claude's sessions do
const RESULT_MAX_BYTES = 4096;

export class AcpSession implements DriverSession {
  readonly events = new EventEmitter();
  private child: ChildProcess | null = null;
  private nextId = 1;
  private pending = new Map<number, (r: any) => void>();
  // call: the tool call it asks about; shown: the request as the ship saw it
  protected perms = new Map<string, { id: number; options: any[]; call?: string; shown: { reqId: string; tool: string; input: string } }>();
  private reask: NodeJS.Timeout | null = null;
  private settle: NodeJS.Timeout | null = null;
  // the session's mode, as reins names it; null until known
  protected modeNow: string | null = null;
  // the reins mode last set, which an aliased agent mode reports as
  protected modeWanted: string | null = null;
  // where the agent runs, for autoAllow
  private dir = '';
  private permSeq = 0;
  // Settles once the child is up and the ACP session exists. Created up front
  // so send() before the deferred spawn queues instead of being dropped.
  protected sessionId: Promise<string>;
  private setSession!: (p: Promise<string>) => void;
  private chunk = '';
  private preamble = '';
  private postamble = '';   // said once, after the first message: what comes first names the session
  private firstSent = false;
  // the running turn: a prompt sent during it waits for its end, as some
  // agents refuse a second session/prompt while one runs (agy refuses only
  // while a permission waits: see overlaps)
  private turn: Promise<void> = Promise.resolve();
  private turns = 0;
  // prompts queued behind the running turn, not yet sent: none is overtaken
  private queued = 0;
  private dead = false;
  private finished = false;
  // an old conversation being opened: what it replays is not new output
  private replaying = false;
  protected interrupted = false;
  // cost so far, from ACP usage_update (cumulative); null until reported
  private cost: number | null = null;
  private costReported = 0;
  // what session/new offered: modes, and the selectable options (model among them)
  private modes: string[] = [];
  private options: any[] = [];
  // the turn's tool calls not yet over: name, and when each began
  private tools = new Map<string, string>();
  private toolSince = new Map<string, number>();

  constructor(private o: AcpOptions, cwd: string, opts: string) {
    let given: Record<string, unknown> = {};
    try { given = JSON.parse(opts); } catch { /* opaque */ }
    this.sessionId = new Promise<string>(res => { this.setSession = p => res(p); });
    this.sessionId.catch(() => {});
    this.preamble = typeof given.preamble === 'string' ? given.preamble : '';
    this.postamble = typeof given.postamble === 'string' ? given.postamble : '';
    queueMicrotask(() => {
      if (this.dead) return;
      const refusal = o.spend?.check() ?? null;
      if (refusal) { this.dead = true; return this.finish('failed', refusal); }
      // never the harness's own directory (its checkout, under systemd);
      // a general (no-project) session defaults to the OS temp directory
      const dir = cwd || (given.general === true ? tmpdir() : '');
      this.dir = dir || process.cwd();
      if (!dir) { this.dead = true; return this.finish('failed', 'no directory to work in'); }
      // ship-controlled: only the harness's own keys pass (see allowedEnv)
      // REINS_SID: what the reins CLI's "self" names
      const env = { ...process.env, ...allowedEnv(given.env),
        ...(typeof given.reinsSid === 'string' && given.reinsSid ? { REINS_SID: given.reinsSid } : {}) };
      const child = spawn(o.bin, o.args, { cwd: dir, env, stdio: ['pipe', 'pipe', 'inherit'] });
      this.child = child;
      child.on('error', e => { this.finish('failed', String(e)); this.failPending(e); });
      child.on('exit', code => { this.finish(code === 0 || this.dead ? 'done' : 'failed', `${o.name} exited ${code}`); this.failPending(new Error(`${o.name} exited ${code}`)); });
      createInterface({ input: child.stdout! }).on('line', l => this.onLine(l));
      this.events.emit('status', { status: 'running', detail: '' });
      const resume = typeof given.resume === 'string' && given.resume ? given.resume : null;
      const session = this.rpc('initialize', { protocolVersion: 1, clientCapabilities: {}, clientInfo: { name: 'reins', version: '1' } })
        .then(init => this.open(dir, resume, init))
        .then(async ({ id, r }) => {
          // logged for a restart to resume (the app's Restart reads it)
          this.out({ acpSession: id });
          if (o.rich) await this.setUp(id, r, given);
          return id;
        });
      session.catch(e => this.finish('failed', this.setupError(e)));
      this.setSession(session);
    });
  }

  // A restart's conversation is taken up again where the agent can:
  // resumed, else loaded, else a new one, said so. A load replays the
  // conversation, and so does Hermes's resume (0.20): neither is shown
  private async open(cwd: string, resume: string | null, init: any): Promise<{ id: string; r: any }> {
    const fresh = async (why?: string) => {
      if (why) this.out({ note: `${why}: started a new conversation` });
      const r = await this.rpc('session/new', { cwd, mcpServers: [] });
      return { id: r.sessionId as string, r };
    };
    if (!resume) return fresh();
    const caps = init?.agentCapabilities ?? {};
    const how = caps.sessionCapabilities?.resume ? 'session/resume' : caps.loadSession ? 'session/load' : null;
    if (!how) return fresh(`${this.o.name} cannot resume a conversation`);
    this.replaying = true;
    try {
      const r = await this.rpc(how, { sessionId: resume, cwd, mcpServers: [] });
      // Hermes (0.20) answers a resume of a conversation it lacks with a
      // new one, named only in its _meta: that one is the session now
      const now = r?.sessionId ?? r?._meta?.hermes?.sessionProvenance?.acpSessionId ?? resume;
      if (now !== resume) this.out({ note: `the conversation could not be resumed (${this.o.name} did not find it): started a new conversation` });
      return { id: now, r };
    } catch (e: any) {
      return fresh(`the conversation could not be resumed (${e?.message ?? e})`);
    } finally { this.replaying = false; }
  }

  private setupError(e: any): string {
    if (e?.code === -32000 || /auth/i.test(String(e?.message ?? e))) return this.o.signIn ?? `${this.o.name} is not signed in`;
    return `acp setup: ${e?.message ?? e}`;
  }

  // the modes and options a session offers, then the start's mode and model
  private async setUp(id: string, r: any, given: Record<string, unknown>): Promise<void> {
    const available = r?.modes?.availableModes;
    if (Array.isArray(available)) this.modes = available.map((m: any) => String(m?.id)).filter(Boolean);
    if (Array.isArray(r?.configOptions)) this.options = r.configOptions;
    const model = typeof given.model === 'string' && given.model && given.model !== 'default' ? given.model : null;
    if (model) await this.applyModel(id, model, r?.models).catch(e => this.say(`model ${model} not set: ${e?.message ?? e}`));
    // a start that names no mode runs in auto where the agent has one:
    // nothing starts in manual unless asked for
    const asked = given.permissionMode ?? given.mode;
    const wanted = typeof asked === 'string' ? asked : 'auto';
    const mode = this.modeId(wanted);
    if (mode) this.modeWanted = wanted;
    if (mode && mode !== r?.modes?.currentModeId) await this.rpc('session/set_mode', { sessionId: id, modeId: mode }).catch(() => {});
    const current = mode ?? r?.modes?.currentModeId;
    if (current) this.showMode(current);
    if (model) this.out({ model });
  }

  // a model, as the agent takes it: a model option, or (unstable) session/set_model
  protected async applyModel(sessionId: string, model: string, models?: any): Promise<void> {
    const opt = this.options.find(c => c?.category === 'model' || c?.id === 'model');
    if (opt) {
      await this.rpc('session/set_config_option', { sessionId, configId: opt.id, value: model });
      return;
    }
    if (models || this.options.length === 0) {
      await this.rpc('session/set_model', { sessionId, modelId: model });
      return;
    }
    throw new Error('this agent offers no model choice');
  }

  protected modeId(mode: string): string | null {
    const as = this.o.modeAs?.[mode];
    if (as && this.modes.includes(as)) return as;
    if (this.modes.includes(mode)) return mode;
    return (MODE_IDS[mode] ?? []).find(m => this.modes.includes(m)) ?? null;
  }

  // the agent's mode id as reins shows it: the reins mode last set when
  // that is what it runs as, else the mode the id names
  protected showMode(id: string): void {
    this.modeNow = this.modeWanted && this.modeId(this.modeWanted) === id ? this.modeWanted : reinsMode(id);
    this.out({ mode: this.modeNow });
  }

  protected write(m: unknown) { this.child?.stdin?.write(JSON.stringify(m) + '\n'); }
  protected out(o: unknown) {
    this.events.emit('output', { content: JSON.stringify(o) });
    if (this.perms.size) this.reaskSoon();
  }

  // The app takes any output after a request as the request answered and
  // drops its card. agy goes on with other calls (a background command, a
  // result) while one waits, so the card went and the turn hung on an
  // answer no one was asked for. Once its output settles, the newest
  // request still waiting is shown again.
  private reaskSoon() {
    if (this.reask) clearTimeout(this.reask);
    this.reask = setTimeout(() => {
      this.reask = null;
      const last = [...this.perms.values()].pop();
      if (last && !this.finished) this.events.emit('permission-request', last.shown);
    }, REASK_MS);
    this.reask.unref?.();
  }
  protected say(text: string) { this.out({ text }); }
  private failPending(e: Error) {
    const waiting = [...this.pending.values()];
    this.pending.clear();
    for (const w of waiting) w({ error: { message: e.message } });
  }
  protected rpc(method: string, params: unknown): Promise<any> {
    const id = this.nextId++;
    this.write({ jsonrpc: '2.0', id, method, params });
    return new Promise((res, rej) => this.pending.set(id, r => r.error
      ? rej(Object.assign(new Error(r.error.message), { code: r.error.code })) : res(r.result)));
  }

  private onLine(line: string) {
    let m: any;
    try { m = JSON.parse(line); } catch { return; }
    // a reply (a prompt's end above all) closes the text so far: the next
    // turn's words, arriving before the reply is handled, are not run into it
    if (m.id !== undefined && !m.method) { this.flush(); this.pending.get(m.id)?.(m); this.pending.delete(m.id); return; }
    if (m.method === 'session/update') return this.onUpdate(m.params?.update);
    if (m.method === 'session/request_permission') {
      this.flush();
      const options = m.params?.options ?? [];
      if (this.o.autoAllow?.(m.params?.toolCall ?? {}, m.params?._meta, this.modeNow, this.dir)) {
        // once, never allow_always: nothing is remembered in the agent's own settings
        const ok = options.find((o: any) => o?.kind === 'allow_once')
          ?? options.find((o: any) => /^allow/.test(String(o?.kind)) && o.kind !== 'allow_always');
        if (ok) { this.write({ jsonrpc: '2.0', id: m.id, result: { outcome: { outcome: 'selected', optionId: ok.optionId } } }); return; }
      }
      const always = options.some((o: any) => o?.kind === 'allow_always');
      const reqId = `perm-${++this.permSeq}${always ? ALWAYS_OFFER : ''}`;
      const call = m.params?.toolCall ?? {};
      const title = call.title ?? (call.toolCallId ? this.tools.get(call.toolCallId) : undefined);
      const shown = { reqId, tool: String(title ?? 'tool'),
        input: JSON.stringify(this.o.rich && call.rawInput !== undefined ? call.rawInput : call) };
      this.perms.set(reqId, { id: m.id, options, call: typeof call.toolCallId === 'string' ? call.toolCallId : undefined, shown });
      if (this.reask) { clearTimeout(this.reask); this.reask = null; }
      this.events.emit('permission-request', shown);
      return;
    }
    if (m.id !== undefined && m.method) this.write({ jsonrpc: '2.0', id: m.id, error: { code: -32601, message: 'not supported' } });
  }

  private onUpdate(u: any) {
    const kind = u?.sessionUpdate;
    if (this.replaying && !SESSION_STATE.has(kind)) return;
    if (kind === 'agent_message_chunk' && u.content?.type === 'text') {
      this.chunk += u.content.text;
      if (this.settle) clearTimeout(this.settle);
      this.settle = setTimeout(() => { this.settle = null; if (!this.finished) this.flush(); }, SETTLE_MS);
      this.settle.unref?.();
      return;
    }
    if (kind === 'usage_update' && typeof u.cost?.amount === 'number' && (u.cost.currency ?? 'USD') === 'USD') { this.cost = u.cost.amount; return; }
    if (!this.o.rich) {
      if (kind === 'tool_call') this.out({ toolUse: { name: String(u.title ?? 'tool'), input: '' } });
      return;
    }
    switch (kind) {
      case 'tool_call': {
        this.flush();
        const id = String(u.toolCallId ?? `t${this.tools.size + 1}`);
        const name = String(u.title ?? u.kind ?? 'tool');
        this.tools.set(id, name);
        this.toolSince.set(id, Date.now());
        this.out({ tool: { id, name, input: u.rawInput !== undefined && typeof u.rawInput === 'object' ? u.rawInput : {} } });
        const wait = this.o.waitNote?.(u, Date.now());
        if (wait) this.out({ note: wait });
        this.toolEnd(id, u);
        return;
      }
      case 'tool_call_update': {
        const id = String(u.toolCallId ?? '');
        if (id && this.tools.has(id)) this.toolEnd(id, u);
        return;
      }
      case 'current_mode_update':
        if (typeof u.currentModeId === 'string') this.showMode(u.currentModeId);
        return;
      case 'available_commands_update':
        if (Array.isArray(u.availableCommands)) this.out({ commands: u.availableCommands
          .filter((c: any) => typeof c?.name === 'string' && c.name)
          .map((c: any) => ({ name: c.name, description: String(c.description ?? '') })) });
        return;
      case 'session_info_update':
        if (typeof u.title === 'string' && u.title.trim()) this.out({ sessionTitle: u.title.trim() });
        return;
      case 'config_option_update':
        if (Array.isArray(u.configOptions)) this.options = u.configOptions;
        return;
    }
  }

  // a tool call's result, once it is over
  private toolEnd(id: string, u: any) {
    if (u.status !== 'completed' && u.status !== 'failed') return;
    this.tools.delete(id);
    this.toolSince.delete(id);
    // a call that ran is past its request: closed, never shown again
    for (const [reqId, p] of [...this.perms]) {
      if (p.call !== id) continue;
      this.perms.delete(reqId);
      this.write({ jsonrpc: '2.0', id: p.id, result: { outcome: { outcome: 'cancelled' } } });
    }
    const parts: string[] = [];
    for (const c of Array.isArray(u.content) ? u.content : []) {
      if (c?.type === 'content' && c.content?.type === 'text') parts.push(String(c.content.text));
      else if (c?.type === 'diff' && typeof c.path === 'string') parts.push(`${c.oldText == null ? 'wrote' : 'edited'} ${c.path}`);
    }
    if (!parts.length && typeof u.rawOutput === 'string') parts.push(u.rawOutput);
    else if (!parts.length && u.rawOutput !== undefined && u.rawOutput !== null) parts.push(JSON.stringify(u.rawOutput));
    const { text, truncated } = cutBytes(parts.join('\n'), RESULT_MAX_BYTES);
    this.out({ toolResult: { id, ok: u.status === 'completed', text, truncated } });
  }

  private flush() {
    if (this.settle) { clearTimeout(this.settle); this.settle = null; }
    if (this.chunk) this.say(this.chunk);
    this.chunk = '';
  }

  asking(): boolean { return this.perms.size > 0; }

  // the turn's tool calls still running: a background command or a timer
  // the agent waits on, quiet for as long as it takes (agy's CI watch said
  // nothing for 15 minutes), is work, not a hung turn
  tasks(): Running[] {
    if (this.turns === 0) return [];
    return [...this.tools].map(([id, name]) => ({ type: 'tool', description: name, startedAt: this.toolSince.get(id) ?? Date.now() }));
  }

  // a turn's end leaves no call running: one never closed is moot
  private endTools() { this.tools.clear(); this.toolSince.clear(); }

  send(text: string, images: Image[] = []): void {
    if (this.dead) return;
    const imageBlocks = images.map(i => ({ type: 'image', mimeType: i.mime, data: i.data }));
    let body = !this.firstSent && this.preamble ? `${this.preamble}\n\n${text}` : text;
    // not after a slash command, which would take it as its arguments
    if (this.postamble && !text.trimStart().startsWith('/')) {
      body = body ? `${body}\n\n${this.postamble}` : this.postamble;
      this.postamble = '';
    }
    this.firstSent = true;
    // a turn waiting on a permission answer only ends once it is answered, so
    // a message sent meanwhile would queue behind it for good. Sending is the
    // answer: the request is declined (the agent then ends that turn), and
    // the message goes next
    const declined = this.perms.size > 0;
    if (declined) {
      for (const [reqId] of [...this.perms]) this.answerPermission(reqId, 'deny');
      this.out({ note: 'declined the waiting permission request: your message goes next' });
    }
    // An agent that overlaps takes the message now, even mid-turn: queued,
    // it waited on a turn held open by a call that never returned (an ssh
    // left polling), and the session was deaf until someone killed it
    const now = this.o.overlaps === true && !declined && this.turns > 0 && this.queued === 0;
    if (this.turns > 0 && !declined && !now) this.out({ note: 'queued: sent when the running turn ends' });
    this.turns++;
    const done = () => { this.turns--; };
    if (!now) {
      this.queued++;
      this.turn = this.turn.then(() => { this.queued--; return this.prompt(body, imageBlocks); }).finally(done);
      return;
    }
    // refused after all: it goes behind the running turn, as before
    const behind = this.turn;
    const sent = this.prompt(body, imageBlocks, () => {
      this.queued++;
      return behind.then(() => { this.queued--; return this.prompt(body, imageBlocks); });
    }).finally(done);
    this.turn = Promise.all([behind, sent]).then(() => {});
  }

  private prompt(body: string, imageBlocks: unknown[], refused?: () => Promise<void>): Promise<void> {
    if (this.dead) return Promise.resolve();
    // the turn's calls end with it, unless another prompt runs on: an
    // overlapping agent carries the open calls into the new turn
    const ended = () => { if (!this.o.overlaps || this.turns <= 1) this.endTools(); };
    return this.sessionId
      .then(sessionId => this.rpc('session/prompt', { sessionId, prompt: [...(body ? [{ type: 'text', text: body }] : []), ...imageBlocks] }))
      .then(r => {
        ended();
        if (this.finished) return;
        // the text was flushed as the reply came (onLine): flushed here, a
        // microtask on, it would cut the next turn's first words
        this.emitUsage(r?.usage);
        if (r?.stopReason === 'cancelled' && this.interrupted) this.out({ note: 'stopped by you' });
        this.interrupted = false;
        this.events.emit('status', { status: 'running', detail: r?.stopReason === 'end_turn' ? 'turn done' : `turn ended: ${r?.stopReason}` });
        void this.o.spend?.refresh();
      }, e => {
        if (refused && !this.finished && !this.dead) return refused();
        ended(); if (this.finished) return; this.events.emit('status', { status: 'running', detail: `turn failed: ${e?.message ?? e}` }); });
  }

  // ACP's (unstable) prompt result usage; cost only when the agent reported one
  private emitUsage(u: any): void {
    if (!u || typeof u !== 'object') return;
    const n = (x: unknown) => (typeof x === 'number' && Number.isFinite(x) ? x : 0);
    const usage: Record<string, number> = {
      inputTokens: n(u.inputTokens), outputTokens: n(u.outputTokens), cacheRead: n(u.cachedReadTokens),
      cacheWrite: n(u.cachedWriteTokens),
    };
    if (this.cost !== null && this.cost !== this.costReported) {
      usage.costUsd = Math.round((this.cost - this.costReported) * 1e6) / 1e6;
      this.costReported = this.cost;
    }
    this.out({ usage });
  }

  answerPermission(answer: string, verdict: 'allow' | 'deny'): void {
    const { reqId, always } = splitAlways(answer);
    const p = this.perms.get(reqId);
    if (!p) return;
    this.perms.delete(reqId);
    const want = verdict === 'deny' ? /^reject/ : always ? /^allow_always$/ : /^allow_once$/;
    const opt = p.options.find((o: any) => want.test(String(o.kind)))
      // a plain allow falls back to another one-time allow, never allow_always
      ?? (verdict === 'allow' && !always
        ? p.options.find((o: any) => /^allow/.test(String(o.kind)) && o.kind !== 'allow_always') : undefined);
    this.write({ jsonrpc: '2.0', id: p.id,
      result: { outcome: opt ? { outcome: 'selected', optionId: opt.optionId } : { outcome: 'cancelled' } } });
  }

  kill(): void {
    if (this.dead) return;
    this.dead = true;
    const child = this.child;
    void this.sessionId.then(sessionId => this.write({ jsonrpc: '2.0', method: 'session/cancel', params: { sessionId } }))
      .catch(() => {}).finally(() => child?.stdin?.end());
    setTimeout(() => this.child?.kill('SIGTERM'), 2000).unref();
    this.finish('killed', '');
  }

  private finish(status: 'done' | 'failed' | 'killed', detail: string) {
    if (this.finished) return;
    this.finished = true;
    this.flush();
    this.events.emit('status', { status, detail });
  }
}

/** A rich ACP session's extras: stop the turn, switch mode or model. */
export class RichAcpSession extends AcpSession {
  interrupt(): void {
    this.interrupted = true;
    // a pending permission is abandoned by the cancel; answer it so the agent isn't left waiting
    for (const [reqId] of this.perms) this.answerPermission(reqId, 'deny');
    void this.sessionId.then(sessionId =>
      this.write({ jsonrpc: '2.0', method: 'session/cancel', params: { sessionId } })).catch(() => {});
  }

  setMode(mode: string): void {
    // the modes are known once the session is
    void this.sessionId.then(sessionId => {
      const id = this.modeId(mode);
      if (!id) return this.say(`this agent has no ${mode} mode`);
      return this.rpc('session/set_mode', { sessionId, modeId: id })
        .then(() => { this.modeWanted = mode; this.showMode(id); }, e => this.say(`mode change failed: ${e?.message ?? e}`));
    }).catch(() => {});
  }

  setModel(model: string): void {
    void this.sessionId
      .then(sessionId => this.applyModel(sessionId, model))
      .then(() => this.out({ model }), e => this.say(`model change failed: ${e?.message ?? e}`));
  }
}

function cutBytes(s: string, max: number): { text: string; truncated: boolean } {
  const buf = Buffer.from(s, 'utf8');
  if (buf.length <= max) return { text: s, truncated: false };
  let end = max;
  while (end > 0 && (buf[end] & 0xc0) === 0x80) end--;
  return { text: buf.subarray(0, end).toString('utf8'), truncated: true };
}
