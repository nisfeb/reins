// Hermes driver: runs `hermes acp` and speaks the Agent Client Protocol
// (newline-delimited JSON-RPC 2.0 over stdio). Message chunks are coalesced
// into one output per turn.
import { EventEmitter } from 'node:events';
import { spawn, type ChildProcess } from 'node:child_process';
import { createInterface } from 'node:readline';
import { ALWAYS_OFFER, allowedEnv, splitAlways, type Driver, type DriverSession } from '../driver.js';
import type { AgentDescriptor, Image, Sid } from '../envelope.js';

interface Spend { check(): string | null; refresh(): Promise<void> }

class HermesSession implements DriverSession {
  readonly events = new EventEmitter();
  private child: ChildProcess | null = null;
  private nextId = 1;
  private pending = new Map<number, (r: any) => void>();
  private perms = new Map<string, { id: number; options: any[] }>();
  private permSeq = 0;
  // Settles once the child is up and the ACP session exists. Created up front
  // so send() before the deferred spawn queues instead of being dropped.
  private sessionId: Promise<string>;
  private setSession!: (p: Promise<string>) => void;
  private chunk = '';
  private preamble = '';
  private firstSent = false;
  private dead = false;
  private finished = false;
  // OpenRouter cost so far, from ACP usage_update (cumulative); null until reported
  private cost: number | null = null;
  private costReported = 0;

  constructor(bin: string, args: string[], cwd: string, opts: string, private spend: Spend) {
    let o: Record<string, unknown> = {};
    try { o = JSON.parse(opts); } catch { /* opaque */ }
    this.sessionId = new Promise<string>(res => { this.setSession = p => res(p); });
    this.sessionId.catch(() => {});
    this.preamble = typeof o.preamble === 'string' ? o.preamble : '';
    queueMicrotask(() => {
      if (this.dead) return;
      const refusal = spend.check();
      if (refusal) { this.dead = true; return this.finish('failed', refusal); }
      // never the harness's own directory (its checkout, under systemd)
      if (!cwd) { this.dead = true; return this.finish('failed', 'no directory to work in'); }
      // ship-controlled: only the harness's own keys pass (see allowedEnv)
      const env = { ...process.env, ...allowedEnv(o.env) };
      const child = spawn(bin, args, { cwd, env, stdio: ['pipe', 'pipe', 'inherit'] });
      this.child = child;
      child.on('error', e => { this.finish('failed', String(e)); this.failPending(e); });
      child.on('exit', code => { this.finish(code === 0 || this.dead ? 'done' : 'failed', `hermes exited ${code}`); this.failPending(new Error(`hermes exited ${code}`)); });
      createInterface({ input: child.stdout! }).on('line', l => this.onLine(l));
      this.events.emit('status', { status: 'running', detail: '' });
      const session = this.rpc('initialize', { protocolVersion: 1, clientCapabilities: {} })
        .then(() => this.rpc('session/new', { cwd, mcpServers: [] }))
        .then(r => r.sessionId as string);
      session.catch(e => this.finish('failed', `acp setup: ${e}`));
      this.setSession(session);
    });
  }

  private write(m: unknown) { this.child?.stdin?.write(JSON.stringify(m) + '\n'); }
  private failPending(e: Error) {
    const waiting = [...this.pending.values()];
    this.pending.clear();
    for (const w of waiting) w({ error: { message: e.message } });
  }
  private rpc(method: string, params: unknown): Promise<any> {
    const id = this.nextId++;
    this.write({ jsonrpc: '2.0', id, method, params });
    return new Promise((res, rej) => this.pending.set(id, r => r.error ? rej(new Error(r.error.message)) : res(r.result)));
  }

  private onLine(line: string) {
    let m: any;
    try { m = JSON.parse(line); } catch { return; }
    if (m.id !== undefined && !m.method) { this.pending.get(m.id)?.(m); this.pending.delete(m.id); return; }
    if (m.method === 'session/update') {
      const u = m.params?.update;
      if (u?.sessionUpdate === 'agent_message_chunk' && u.content?.type === 'text') this.chunk += u.content.text;
      else if (u?.sessionUpdate === 'usage_update' && typeof u.cost?.amount === 'number'
        && (u.cost.currency ?? 'USD') === 'USD') this.cost = u.cost.amount;
      else if (u?.sessionUpdate === 'tool_call')
        this.events.emit('output', { content: JSON.stringify({ toolUse: { name: String(u.title ?? 'tool'), input: '' } }) });
      return;
    }
    if (m.method === 'session/request_permission') {
      const options = m.params?.options ?? [];
      const always = options.some((o: any) => o?.kind === 'allow_always');
      const reqId = `perm-${++this.permSeq}${always ? ALWAYS_OFFER : ''}`;
      this.perms.set(reqId, { id: m.id, options });
      this.events.emit('permission-request', { reqId, tool: String(m.params?.toolCall?.title ?? 'tool'),
        input: JSON.stringify(m.params?.toolCall ?? {}) });
      return;
    }
    if (m.id !== undefined && m.method) this.write({ jsonrpc: '2.0', id: m.id, error: { code: -32601, message: 'not supported' } });
  }

  private flush() {
    if (this.chunk) this.events.emit('output', { content: JSON.stringify({ text: this.chunk }) });
    this.chunk = '';
  }

  send(text: string, images: Image[] = []): void {
    if (this.dead) return;
    const imageBlocks = images.map(i => ({ type: 'image', mimeType: i.mime, data: i.data }));
    const body = !this.firstSent && this.preamble ? `${this.preamble}\n\n${text}` : text;
    this.firstSent = true;
    this.sessionId
      .then(sessionId => this.rpc('session/prompt', { sessionId, prompt: [...(body ? [{ type: 'text', text: body }] : []), ...imageBlocks] }))
      .then(r => {
        if (this.finished) return;
        this.flush();
        this.emitUsage(r?.usage);
        this.events.emit('status', { status: 'running', detail: r?.stopReason === 'end_turn' ? 'turn done' : `turn ended: ${r?.stopReason}` });
        void this.spend.refresh();
      }, e => { if (this.finished) return; this.flush(); this.events.emit('status', { status: 'running', detail: `turn failed: ${e}` }); });
  }

  // ACP's (unstable) prompt result usage; cost only when the agent reported one
  private emitUsage(u: any): void {
    if (!u || typeof u !== 'object') return;
    const n = (x: unknown) => (typeof x === 'number' && Number.isFinite(x) ? x : 0);
    const usage: Record<string, number> = {
      inputTokens: n(u.inputTokens), outputTokens: n(u.outputTokens), cacheRead: n(u.cachedReadTokens),
    };
    if (this.cost !== null && this.cost !== this.costReported) {
      usage.costUsd = Math.round((this.cost - this.costReported) * 1e6) / 1e6;
      this.costReported = this.cost;
    }
    this.events.emit('output', { content: JSON.stringify({ usage }) });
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

export class HermesDriver implements Driver {
  readonly type = 'hermes';
  constructor(private bin: string, private spend: Spend, private args: string[] = ['acp']) {}
  discover(): Promise<AgentDescriptor[]> {
    return Promise.resolve([{ id: 'hermes', type: 'hermes', name: 'Hermes (OpenRouter)', meta: JSON.stringify({ cost: 'openrouter' }) }]);
  }
  start(_sid: Sid, _agentId: string, cwd: string, opts: string): DriverSession {
    return new HermesSession(this.bin, this.args, cwd, opts, this.spend);
  }
}
