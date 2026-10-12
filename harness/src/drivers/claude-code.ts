// Claude Code driver: drives a Claude Code session via the Claude Agent SDK.
// The SDK spawns the locally-installed/authenticated `claude` — no API key
// is handled here.
import { EventEmitter } from 'node:events';
import { query, type SDKUserMessage, type PermissionResult } from '@anthropic-ai/claude-agent-sdk';
import type { Driver, DriverSession } from '../driver.js';
import type { AgentDescriptor, Sid } from '../envelope.js';
import type { Account } from '../config.js';

type QueryFn = typeof query;

const PERMISSION_TIMEOUT_MS = 10 * 60 * 1000;   // spec: default 10 min → deny

class AsyncQueue<T> implements AsyncIterable<T> {
  private items: T[] = [];
  private waiters: Array<(r: IteratorResult<T>) => void> = [];
  private closed = false;
  push(item: T): void {
    const w = this.waiters.shift();
    if (w) w({ value: item, done: false });
    else this.items.push(item);
  }
  close(): void {
    this.closed = true;
    for (const w of this.waiters.splice(0)) w({ value: undefined as never, done: true });
  }
  [Symbol.asyncIterator](): AsyncIterator<T> {
    return {
      next: (): Promise<IteratorResult<T>> => {
        if (this.items.length) return Promise.resolve({ value: this.items.shift()!, done: false });
        if (this.closed) return Promise.resolve({ value: undefined as never, done: true });
        return new Promise(r => this.waiters.push(r));
      },
    };
  }
}

class ClaudeCodeSession implements DriverSession {
  readonly events = new EventEmitter();
  private input = new AsyncQueue<SDKUserMessage>();
  private abort = new AbortController();
  // input is kept so %allow can echo it back as updatedInput — the CLI's
  // runtime schema requires `updatedInput` on allow (its .d.ts says optional;
  // omitting it fails with "Tool permission request failed: ZodError").
  private pendingPerms = new Map<string, {
    resolve: (r: PermissionResult) => void;
    timer: NodeJS.Timeout;
    input: Record<string, unknown>;
  }>();
  private permSeq = 0;
  private killed = false;
  private preamble = '';
  private firstSent = false;

  constructor(cwd: string, opts: string, private accounts: Account[], private queryFn: QueryFn) {
    let parsed: Record<string, unknown> = {};
    try { parsed = JSON.parse(opts); } catch { /* opts optional */ }
    this.preamble = typeof parsed.preamble === 'string' ? parsed.preamble : '';
    void this.run(cwd, parsed);
  }

  private async run(cwd: string, opts: Record<string, unknown>): Promise<void> {
    // Contract: no emissions before start() returns — defer past the
    // synchronous constructor call chain.
    await Promise.resolve();
    try {
      const accountId = typeof opts.account === 'string' ? opts.account : this.accounts[0]?.id;
      const account = this.accounts.find(a => a.id === accountId);
      if (!account) {
        this.events.emit('status', { status: 'failed', detail: `unknown account ${accountId}` });
        return;
      }
      const extraEnv = (opts.env && typeof opts.env === 'object') ? opts.env as Record<string, string> : {};
      const response = this.queryFn({
        prompt: this.input,
        options: {
          cwd: cwd || process.cwd(),
          abortController: this.abort,
          permissionMode: 'default',
          env: { ...process.env, ...extraEnv, CLAUDE_CONFIG_DIR: account.configDir },
          ...(typeof opts.resume === 'string' ? { resume: opts.resume } : {}),
          ...(typeof opts.model === 'string' ? { model: opts.model } : {}),
          canUseTool: (toolName: string, input: Record<string, unknown>) =>
            this.requestPermission(toolName, input),
        },
      });
      this.events.emit('status', { status: 'running', detail: '' });
      for await (const message of response) {
        if (message.type === 'system' && (message as any).subtype === 'init') {
          this.events.emit('output', { content: JSON.stringify({ claudeSession: (message as any).session_id }) });
          continue;
        }
        if ((message as any).type === 'rate_limit_event') {
          this.events.emit('usage', { account: account.id, info: (message as any).rate_limit_info });
          continue;
        }
        if (message.type === 'assistant') {
          for (const block of message.message.content) {
            if (block.type === 'text') {
              this.events.emit('output', { content: JSON.stringify({ text: block.text }) });
            } else if (block.type === 'tool_use') {
              this.events.emit('output', { content: JSON.stringify({
                toolUse: { name: block.name, input: summarize(block.input) } }) });
            }
          }
        } else if (message.type === 'result') {
          const ok = message.subtype === 'success';
          this.events.emit('status', { status: 'running',
            detail: ok ? 'turn done' : `turn failed: ${message.subtype}` });
        }
      }
      // input closed or generator finished
      this.events.emit('status',
        this.killed ? { status: 'killed', detail: '' } : { status: 'done', detail: '' });
    } catch (err) {
      if (this.killed) this.events.emit('status', { status: 'killed', detail: '' });
      else this.events.emit('status', { status: 'failed', detail: String(err) });
    } finally {
      for (const { resolve, timer } of this.pendingPerms.values()) {
        clearTimeout(timer);
        resolve({ behavior: 'deny', message: 'session ended' });
      }
      this.pendingPerms.clear();
    }
  }

  private requestPermission(toolName: string, input: Record<string, unknown>): Promise<PermissionResult> {
    const reqId = `perm-${++this.permSeq}`;
    return new Promise<PermissionResult>((resolve) => {
      const timer = setTimeout(() => {
        this.pendingPerms.delete(reqId);
        resolve({ behavior: 'deny', message: 'permission request timed out (reins)' });
      }, PERMISSION_TIMEOUT_MS);
      timer.unref();
      this.pendingPerms.set(reqId, { resolve: (r) => { clearTimeout(timer); resolve(r); }, timer, input });
      this.events.emit('permission-request',
        { reqId, tool: toolName, input: JSON.stringify(input) });
    });
  }

  send(text: string): void {
    const body = !this.firstSent && this.preamble ? `${this.preamble}\n\n${text}` : text;
    this.firstSent = true;
    this.input.push({
      type: 'user',
      message: { role: 'user', content: [{ type: 'text', text: body }] },
      parent_tool_use_id: null,
    });
  }

  answerPermission(reqId: string, verdict: 'allow' | 'deny'): void {
    const pending = this.pendingPerms.get(reqId);
    if (!pending) return;
    this.pendingPerms.delete(reqId);
    pending.resolve(verdict === 'allow'
      ? { behavior: 'allow', updatedInput: pending.input }
      : { behavior: 'deny', message: 'denied via reins' });
  }

  kill(): void {
    this.killed = true;
    this.input.close();
    this.abort.abort();
  }
}

function summarize(input: unknown): string {
  const s = JSON.stringify(input) ?? '';
  return s.length > 400 ? `${s.slice(0, 400)}…` : s;
}

export class ClaudeCodeDriver implements Driver {
  readonly type = 'claude-code';
  constructor(private accounts: Account[], private queryFn: QueryFn = query) {}
  discover(): Promise<AgentDescriptor[]> {
    return Promise.resolve([{ id: 'claude-code', type: 'claude-code', name: 'Claude Code',
      meta: JSON.stringify({ accounts: this.accounts.map(a => a.id) }) }]);
  }
  start(_sid: Sid, _agentId: string, cwd: string, opts: string): DriverSession {
    return new ClaudeCodeSession(cwd, opts, this.accounts, this.queryFn);
  }
}
