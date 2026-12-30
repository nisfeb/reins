// Claude Code driver: drives a Claude Code session via the Claude Agent SDK.
// The SDK spawns the locally-installed/authenticated `claude` — no API key
// is handled here.
import { EventEmitter } from 'node:events';
import { randomUUID } from 'node:crypto';
import { readFile, realpath, stat } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { dirname, resolve, sep } from 'node:path';
import { REVIEW_SYSTEM_PROMPT } from '../review.js';
import { query, type McpServerConfig, type SDKUserMessage, type PermissionResult, type RewindFilesResult } from '@anthropic-ai/claude-agent-sdk';
import { ALWAYS_OFFER, ANSWERS_OFFER, CONFIRM_OFFER, allowedEnv, decodeAnswers, isModel, splitAlways, splitAnswers, turnHash, type Driver, type DriverSession, withReinsSid } from '../driver.js';
import { isEffort, isMode, type AgentDescriptor, type Image, type Sid } from '../envelope.js';
import type { Account } from '../config.js';
import { tokenFor } from '../tokens.js';
import { accountLogin, type AccountLogin } from '../login.js';
import { CapTracker, type SessionSpend } from '../caps.js';
import { unifiedDiff } from '../diff.js';
import { Subagents, type Running } from '../subagents.js';
import type { RateLimitInfo } from '../reporter.js';
import { CLAUDE_MODELS, type ModelEntry } from '../models.js';
import { guardLocal, hostDown, hostFor, hostGitEnv, hostNote, type ProjectHost } from '../hosts.js';
import { hostHandlers, hostTools, isJobId, jobOver } from '../host-tools.js';
import { Labeler, sdkAsk, sdkLabelAsk } from '../labels.js';
import { JUDGE_MODEL } from '../goal.js';
import { isMailSecret, parseGrants, type ConnSecret, type Grant } from '../connections.js';
import { backendOf, redact } from '../mail/index.js';
import { isMailTool, MAIL_SERVER, mailTools, type AuditEntry } from '../mail/tools.js';

type QueryFn = typeof query;

// start opts and control turns this harness understands (see the meta)
export const CLAUDE_FEATURES = ['rollover', 'stop-task', 'rewind', 'host-jobs', 'task-worktrees', 'labels', 'general', 'inference', 'move', 'ship'];
// what a general (no-project) session is told on top of the user's full
// Claude Code prompt: it keeps CLAUDE.md, plugins, skills and MCP servers
// (memory among them), and only learns it has no codebase to work in
export const GENERAL_PROMPT_NOTE =
  'This session is not tied to any project or codebase. Its working directory is a scratch directory. Help with whatever is asked, using your memory, tools and general knowledge.';
// how a session raises its hand (stripNeedsAttention): its owner is
// notified, whichever session they have open
export const ATTENTION_NOTE =
  'When you end a turn and cannot go on without the user (a question, an approval, a blocker), make the last line `[needs-attention: what you need, in under 12 words]`. It is sent to them as a notification and not shown in the text. Leave it out when nothing is needed.';
// tools a reviewer never gets: anything that writes, or starts an agent
export const REVIEW_DENIED_TOOLS = ['Write', 'Edit', 'MultiEdit', 'NotebookEdit', 'Task', 'Agent', 'Bash', 'BashOutput', 'KillShell', 'WebFetch', 'WebSearch'];
// pure text inference: no tools, no filesystem, no MCP, no user settings
export const INFERENCE_SYSTEM_PROMPT =
  'You are a pure text inference endpoint with no tools, no filesystem access, and no external integrations. Follow the prompt and return only the requested answer.';
export const INFERENCE_DENIED_TOOLS = [
  ...REVIEW_DENIED_TOOLS, 'Read', 'Glob', 'Grep', 'LS', 'TodoWrite', 'Skill', 'ToolSearch',
];
// the status detail a session started with sayReady gives once the CLI is up
export const READY_DETAIL = 'ready';
// a run whose every listed account refused it
const OUT_OF_ACCOUNTS = 'usage limit: every account this run may use is at its limit';
// an existing file bigger than this, or slower to read, is not diffed
const OLD_FILE_MAX_BYTES = 256 * 1024;
const OLD_FILE_MS = 2_000;
const PERMISSION_TIMEOUT_MS = 10 * 60 * 1000;
// a resumed session under a project host waits this long for its mount
const HOST_WAIT_MS = 10 * 60 * 1000;
const HOST_POLL_MS = 5_000;
// a remote job is watched for a day at most, and asked after again this
// long after an answer that was not one (the link down)
const JOB_WATCH_MS = 24 * 60 * 60 * 1000;
const JOB_RETRY_MS = 30_000;   // spec: default 10 min → deny
// how long the CLI may take over a rewind before turns go on without it
const REWIND_MS = 2 * 60_000;
// a rewind's files as said: in its preview, and to the user and the model after
const PREVIEW_FILES = 50;
const REWOUND_FILES = 10;
// sent messages and checkpoints remembered, and directories guarded, at most
const CHECKPOINTS_KEPT = 500;
const CHECKPOINT_DIRS_MAX = 2000;
const EDIT_TOOLS: Record<string, string> = { Write: 'file_path', Edit: 'file_path', MultiEdit: 'file_path', NotebookEdit: 'notebook_path' };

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
    suggestions?: unknown[];
    tool: string;
  }>();
  private permSeq = 0;
  // onChange re-syncs the turn: a session stays working while any subagent
  // runs, even after the main turn goes idle, and ends when the last finishes
  private subagents = new Subagents(
    content => this.events.emit('output', { content }),
    () => this.setTurn(this.turning),
  );
  // tool calls by id, so a Write's result can diff against the old file
  private toolInputs = new Map<string, { name: string; input: any }>();
  private killed = false;
  // set when the CLI answered a turn with authentication_failed: the reason
  private authFailed: string | null = null;
  private preamble = '';
  private postamble = '';   // said once, after the first message: what comes first names the session
  private firstSent = false;
  private query: { setPermissionMode?: (m: any) => Promise<void>; setModel?: (m?: string) => Promise<void>; interrupt?: () => Promise<void>; stopTask?: (id: string) => Promise<void>;
    rewindFiles?: (id: string, o?: { dryRun?: boolean }) => Promise<RewindFilesResult> } | null = null;
  // a model asked for before the query exists; the query starts on it
  private pendingModel: string | null = null;
  // the explicit model this session started on (null for the SDK default), kept
  // so a start failure can tell the user when the SDK simply does not know it
  private startModel: string | null = null;
  // a mode asked for before the query exists; the query starts in it
  private pendingMode: string | null = null;
  // F3: the needs-attention reason the session last raised (null when none),
  // so the next turn start can clear it with an empty-reason status event
  private needsAttention: string | null = null;

  private spend: SessionSpend | null;
  // what the session is working on, in a couple of words (labels.ts); the
  // model that says so is asked as this session's account, whose env is
  // known once the session starts
  private labeler: Labeler | null = null;
  private envKnown: (env: NodeJS.ProcessEnv) => void = () => {};
  private agentEnv = new Promise<NodeJS.ProcessEnv>(resolve => { this.envKnown = resolve; });
  // a label made while a permission request is open waits for its answer:
  // an app older than the labels takes any output it does not know as the
  // agent moving on, and drops the request from the screen
  private heldLabel: string | null = null;
  private giveLabel(label: string): void {
    if (this.pendingPerms.size) { this.heldLabel = label; return; }
    this.heldLabel = null;
    this.events.emit('output', { content: JSON.stringify({ sessionTitle: label }) });
  }
  // goal mode's judge: asked as this session's account, once it started
  ask(system: string, prompt: string): Promise<string> {
    return sdkAsk(this.queryFn as any, () => this.agentEnv, system, prompt, JUDGE_MODEL);
  }

  private flushLabel(): void {
    if (this.heldLabel !== null && !this.pendingPerms.size && !this.killed) this.giveLabel(this.heldLabel);
  }

  constructor(cwd: string, opts: string, private accounts: Account[], private queryFn: QueryFn,
              private caps: CapTracker | null = null,
              // looks up an account's stored setup-token (CLAUDE_CODE_OAUTH_TOKEN);
              // injectable so tests need not touch the real token file
              private tokenLookup: (account: string) => string | undefined = tokenFor,
              // projects that live on another machine (hosts.ts); down is
              // injectable so tests need no real mount
              private hosts: ProjectHost[] = [],
              private down: (h: ProjectHost) => Promise<string | null> = hostDown,
              // off unless the driver asks: a test's fake SDK is not a model
              labels = false,
              // a mail connection this machine holds (connections.ts), by id
              private connLookup: (id: string) => ConnSecret | undefined = () => undefined,
              // the activity log: each mail call and each secret given
              private audit: (e: AuditEntry) => void = () => {}) {
    let parsed: Record<string, unknown> = {};
    try { parsed = JSON.parse(opts); } catch { /* opts optional */ }
    if (labels) {
      this.labeler = new Labeler(sdkLabelAsk(queryFn as any, () => this.agentEnv), label => this.giveLabel(label),
        typeof parsed.title === 'string' ? parsed.title : '');
    }
    // counted even with no cap set, so a cap set later from the app applies at once
    this.spend = caps ? caps.session() : null;
    if (this.spend && parsed.overrideCap === true) this.spend.overridden = true;
    this.preamble = typeof parsed.preamble === 'string' ? parsed.preamble : '';
    this.postamble = typeof parsed.postamble === 'string' ? parsed.postamble : '';
    // what a resumed session carries over: its checkpoint count, where its
    // checkpointed files are, and a rewind the model has not been told of
    this.cwd = cwd;
    if (Number.isInteger(parsed.checkpoints) && (parsed.checkpoints as number) > 0) this.checkpointN = parsed.checkpoints as number;
    if (Array.isArray(parsed.checkpointDirs)) {
      for (const d of parsed.checkpointDirs.slice(0, CHECKPOINT_DIRS_MAX)) if (typeof d === 'string' && d.startsWith('/')) this.editDirs.add(d);
    }
    if (typeof parsed.rewindNote === 'string') this.rewindNote = parsed.rewindNote;
    void this.run(cwd, parsed);
  }

  // A scheduled run may list accounts to go on with (fallbackAccounts) when
  // its own is at its usage limit. Only while nothing has been done: the
  // refused prompt is given whole to a fresh conversation on the next
  // account, since another account cannot resume this one. `handed` is what
  // was given so far, null once the model has worked (or with no list).
  private handed: SDKUserMessage[] | null = null;
  private fallbacks: string[] = [];
  private next: string | null = null;       // the account to go on with
  private outOfAccounts = false;            // the last of them refused too
  private rejected = false;                 // the newest rate_limit_event said so
  private heldSession: string | null = null; // the conversation id, said once it is the one kept
  private asked: { permissionMode?: string; model?: string } = {};   // changed since the start

  private async run(cwd: string, opts: Record<string, unknown>): Promise<void> {
    if (typeof opts.resume !== 'string' && Array.isArray(opts.fallbackAccounts) && opts.fallbackAccounts.length) {
      const first = typeof opts.account === 'string' ? opts.account : this.accounts[0]?.id;
      this.handed = [];
      this.fallbacks = [...new Set(opts.fallbackAccounts)].filter((id): id is string => id !== first && this.accounts.some(a => a.id === id));
    }
    for (;;) {
      await this.attempt(cwd, opts);
      if (this.next === null) return;
      this.input.close();
      this.abort.abort();
      if (this.killed) { this.events.emit('status', { status: 'killed', detail: '' }); return; }
      opts = { ...opts, ...this.asked, account: this.next, note: undefined };
      this.next = null;
      this.query = null;
      this.rejected = false;
      this.stateEvents = false;
      this.abort = new AbortController();
      this.input = new AsyncQueue();
      for (const m of this.handed ?? []) this.input.push(m);
    }
  }
  private give(msg: SDKUserMessage): void {
    this.handed?.push(msg);
    this.input.push(msg);
  }
  // whether [m] ends this attempt: a refusal over the account's limit before
  // any work, with another account to go on with
  private switches(m: any, account: string): boolean {
    if (!this.handed) return false;
    const err = m.type === 'assistant' && typeof m.error === 'string' ? m.error : '';
    // the CLI can also wait for the reset, hours away, and only say so
    const limited = err === 'rate_limit' || err === 'billing_error' || (err !== '' && this.rejected)
      || (m.type === 'system' && m.subtype === 'api_retry' && !!m.usage_limit);
    if (!limited && m.type !== 'assistant' && m.type !== 'result') return false;
    const next = limited ? this.fallbacks.shift() : undefined;
    if (next !== undefined) {
      this.next = next;
      this.heldSession = null;
      this.events.emit('conversation', { id: '' });
      this.events.emit('output', { content: JSON.stringify({ note: `${account} is at its usage limit; running on ${next} instead` }) });
      this.events.emit('output', { content: JSON.stringify({ account: next }) });
      return true;
    }
    this.handed = null;
    if (this.heldSession !== null) this.events.emit('output', { content: JSON.stringify({ claudeSession: this.heldSession }) });
    this.heldSession = null;
    // its words still reach the log; then the run ends, as failed
    if (limited) { this.outOfAccounts = true; this.input.close(); }
    return false;
  }

  private async attempt(cwd: string, opts: Record<string, unknown>): Promise<void> {
    // Contract: no emissions before start() returns — defer past the
    // synchronous constructor call chain.
    await Promise.resolve();
    try {
      const general = opts.general === true;
      // a peer reviewer the harness runs (review.ts): trimmed like a general
      // session, but in the project, with no tool that writes
      const review = opts.review === true;
      // pure text inference (used by Orrery and other untrusted-input callers):
      // no tools, no settings, no MCP, no mail grants
      const inference = opts.inference === true;
      // never the harness's own directory (its checkout, under systemd);
      // a general or inference (no-project) session defaults to the OS temp directory
      const dir = cwd || (general || inference ? tmpdir() : '');
      if (!dir) {
        this.events.emit('status', { status: 'failed', detail: 'no directory to work in' });
        return;
      }
      this.cwd = dir;
      const accountId = typeof opts.account === 'string' ? opts.account : this.accounts[0]?.id;
      const account = this.accounts.find(a => a.id === accountId);
      if (!account) {
        this.events.emit('status', { status: 'failed', detail: `unknown account ${accountId}` });
        return;
      }
      // ship-controlled: only the harness's own keys pass (see allowedEnv)
      const extraEnv = allowedEnv(opts.env);
      // a stored setup-token for this account logs the SDK in headlessly; the
      // token is a secret, so it rides the env and is never logged or echoed
      const oauthToken = this.tokenLookup(account.id);
      // a start that names no mode (a task-board task, an older client) runs
      // in auto: nothing starts in manual unless asked for
      const mode = this.pendingMode ?? (isMode(opts.permissionMode) ? opts.permissionMode : 'auto');
      this.pendingMode = null;
      const model = this.pendingModel ?? (isModel(opts.model) ? opts.model : null);
      this.pendingModel = null;
      this.startModel = model && model !== 'default' ? model : null;
      // reasoning effort: start-only, the SDK's Query exposes no setter
      const effort = isEffort(opts.effort) ? opts.effort : null;
      // a project on another machine: its mount must answer first. A
      // resumed session waits for it (a restart may beat the mount back).
      // A general, review, or inference session is never bound to a project host.
      const host = general || review || inference ? null : hostFor(this.hosts, dir);
      if (host) {
        const gone = await this.awaitHost(host, typeof opts.resume === 'string');
        if (this.killed) return;
        if (gone) {
          this.events.emit('status', { status: 'failed', detail: gone });
          return;
        }
        // jobs it started before a restart are watched again
        if (Array.isArray(opts.hostJobs)) for (const id of opts.hostJobs) if (isJobId(id)) this.watchJob(host, dir, id);
      }
      // the mail connections its start grants (owner-only: the harness
      // strips them from any other start), served by this process; never
      // for a reviewer or pure inference session
      const grants = review || inference ? [] : parseGrants(opts.connections);
      // a plain secret is set in the environment; the rest are mail
      const held = new Map(grants.map(g => [g.id, this.connLookup(g.id)] as const));
      const mailGrants = grants.filter(g => { const h = held.get(g.id); return h ? isMailSecret(h) : g.scopes.some(x => x !== 'use'); });
      const secretEnv = grantedEnv(grants, held, this.audit);
      const mail = mailGrants.length ? mailTools(mailGrants, {
        backend: id => { const sec = held.get(id) ?? this.connLookup(id); return sec && isMailSecret(sec) ? backendOf(sec) : null; },
        confirm: (tool, input) => this.confirm(tool, input),
        // a backend's error may quote the secret: the log, kept on the ship, never does
        audit: e => { const sec = held.get(e.id) ?? this.connLookup(e.id); this.audit(sec ? { ...e, note: redact(e.note, sec) } : e); },
        cwd: dir,
      }) : null;
      this.mail = mail;
      const mailServers: Record<string, McpServerConfig> = mail ? { [MAIL_SERVER]: mail.server } : {};
      const env = { ...process.env, ...extraEnv, ...secretEnv, CLAUDE_CONFIG_DIR: account.configDir,
                    ...(oauthToken ? { CLAUDE_CODE_OAUTH_TOKEN: oauthToken } : {}),
                    ...autocompactEnv(process.env),
                    ...(host ? hostGitEnv(host, process.env) : {}),
                    // session_state_changed: the CLI's own word that all its turns are over
                    CLAUDE_CODE_EMIT_SESSION_STATE_EVENTS: '1',
                    // the reins CLI's "self" (control.ts)
                    ...(typeof opts.reinsSid === 'string' && opts.reinsSid ? { REINS_SID: opts.reinsSid } : {}) };
      this.envKnown(env);
      this.agentEnv = Promise.resolve(env);   // a switched account's, after the first
      const response = this.queryFn({
        prompt: this.input,
        options: {
          cwd: dir,
          ...(inference ? {
            systemPrompt: INFERENCE_SYSTEM_PROMPT,
            settingSources: [],
            mcpServers: {},
            strictMcpConfig: true,
            skills: [],
            tools: [],
            disallowedTools: INFERENCE_DENIED_TOOLS,
          } : review ? {
            systemPrompt: REVIEW_SYSTEM_PROMPT,
            settingSources: [],
            mcpServers: {},
            strictMcpConfig: true,
            skills: [],
            disallowedTools: REVIEW_DENIED_TOOLS,
          } : general ? {
            // the user's Claude Code prompt, CLAUDE.md, plugins and MCP, as a
            // project session has, told it has no project. No checkpoints:
            // there are no project files to rewind.
            systemPrompt: { type: 'preset', preset: 'claude_code', append: `${GENERAL_PROMPT_NOTE}\n\n${ATTENTION_NOTE}` },
            settingSources: ['user', 'project', 'local'],
            ...(mail ? { mcpServers: mailServers } : {}),
          } : {
            // the user's Claude Code prompt, CLAUDE.md, plugins and MCP, like the CLI
            systemPrompt: { type: 'preset', preset: 'claude_code', append: host ? `${hostNote(host, dir)}\n\n${ATTENTION_NOTE}` : ATTENTION_NOTE },
            // its commands run there through these tools, and the toolchain
            // is kept from running here on its files
            ...(host ? {
              mcpServers: { ...mailServers, reins: hostTools(host, dir, {
                onStarted: id => this.watchJob(host, dir, id),
                onEnded: id => this.unwatchJob(id),
              }) },
              hooks: { PreToolUse: [{ matcher: 'Bash', hooks: [async (input: any) => {
                const why = typeof input?.tool_input?.command === 'string'
                  ? guardLocal(host, typeof input.cwd === 'string' ? input.cwd : dir, input.tool_input.command) : null;
                return why ? { hookSpecificOutput: { hookEventName: 'PreToolUse' as const, permissionDecision: 'deny' as const, permissionDecisionReason: why } } : {};
              }] }] },
            } : mail ? { mcpServers: mailServers } : {}),
            settingSources: ['user', 'project', 'local'],
            // the CLI backs up each file its tools change, so the files can
            // be rewound to before any user message (rewind, below); with
            // replay-user-messages it says each user message back with its
            // uuid when it takes it, and that is the checkpoint's moment
            enableFileCheckpointing: true,
            extraArgs: { 'replay-user-messages': null },
          }),
          abortController: this.abort,
          permissionMode: mode as 'default',
          env,
          ...(typeof opts.resume === 'string' ? { resume: opts.resume } : {}),
          ...(model && model !== 'default' ? { model } : {}),
          ...(effort ? { effort } : {}),
          // the mail tools hold themselves to their grants and ask the
          // user themselves (confirm), so the CLI's own prompt is skipped.
          // pure inference sessions deny every tool unconditionally.
          canUseTool: (toolName: string, input: Record<string, unknown>, o?: { suggestions?: unknown[] }) =>
            inference ? Promise.resolve({ behavior: 'deny' as const, message: 'tools are disabled in inference mode' })
              : isMailTool(toolName) ? Promise.resolve({ behavior: 'allow' as const, updatedInput: input })
              : this.requestPermission(toolName, input, o?.suggestions),
        },
      });
      this.query = response as any;
      this.events.emit('status', { status: 'running', detail: '' });
      this.events.emit('output', { content: JSON.stringify({ mode }) });
      if (model) this.events.emit('output', { content: JSON.stringify({ model }) });
      if (effort) this.events.emit('output', { content: JSON.stringify({ effort }) });
      // a note from whoever started it (a handoff: where it came from)
      if (typeof opts.note === 'string' && opts.note) this.events.emit('output', { content: JSON.stringify({ note: opts.note }) });
      // a start that asks is told when the CLI has come up (a move ends the
      // session it came from only then): its answer to the SDK's init, which
      // a resume of a conversation that is not here never gives
      if (opts.sayReady === true) {
        void (response as any).initializationResult?.().then(() => {
          if (!this.killed) this.events.emit('status', { status: 'running', detail: READY_DETAIL });
        }, () => { /* the session's own failure says why */ });
      }
      for await (const message of response) {
        if (this.switches(message, account.id)) break;
        // waiting out a limit, hours away, with nowhere else to go
        if (this.outOfAccounts && message.type === 'system' && (message as any).subtype === 'api_retry') break;
        if (message.type === 'system' && (message as any).subtype === 'session_state_changed') {
          // the CLI's own word on its turns: with it, idle (and only idle)
          // ends a turn, so a count of results can never drift
          this.stateEvents = true;
          const st = (message as any).state;
          if (st === 'idle') this.endTurn();
          else if (st === 'running' && !this.turning && this.ownTurn > 0) {
            // it does: an inject that came as the CLI ended the turn
            this.ownTurn = 0;
            this.turning = true;
            this.setTurn(true);
          }
          continue;
        }
        // a new turn after a result: not the end yet (an inject run on its
        // own); one the CLI starts by itself (a background task ended) is working
        if ((message.type === 'system' && (message as any).subtype === 'init') || message.type === 'assistant') {
          this.unsettle();
          if (message.type === 'assistant' && this.stateEvents && !this.turning) {
            this.turning = true;
            this.setTurn(true);
          }
        }
        // a subagent's edits are checkpointed too
        if (message.type === 'assistant') this.noteEdits((message as any).message?.content);
        if (this.subagents.handle(message)) continue;
        if (message.type === 'system' && (message as any).subtype === 'init') {
          if (this.handed) {
            this.heldSession = String((message as any).session_id);
            // the harness keeps it, unlogged: a restart now can resume it
            this.events.emit('conversation', { id: this.heldSession });
          }
          else this.events.emit('output', { content: JSON.stringify({ claudeSession: (message as any).session_id }) });
          // every command the session has (built-ins, skills, plugins), for
          // the client's slash menu; a resume inits again and sends them anew
          const names = commandNames((message as any).slash_commands);
          if (names.length) this.events.emit('output', { content: JSON.stringify({ commands: names }) });
          continue;
        }
        if (message.type === 'system' && (message as any).subtype === 'commands_changed') {
          const cmds = commandList((message as any).commands);
          if (cmds.length) this.events.emit('output', { content: JSON.stringify({ commands: cmds }) });
          continue;
        }
        if ((message as any).type === 'rate_limit_event') {
          this.rejected = (message as any).rate_limit_info?.status === 'rejected';
          this.events.emit('usage', { account: account.id, infos: rateLimitWindows((message as any).rate_limit_info) });
          continue;
        }
        if (message.type === 'assistant') {
          // a malformed message with non-array content must skip, not throw out
          // of the loop and fail the whole session
          const blocks = Array.isArray(message.message?.content) ? message.message.content : [];
          // A logged-out account doesn't throw while the session is open: the
          // CLI answers the turn with "Not logged in · Please run /login" and
          // a successful result, and only throws once input closes. Close it
          // now, so the session fails logged-out (below) instead of idling on
          // an account that can't work, and the client offers a login.
          if ((message as any).error === 'authentication_failed' && this.authFailed === null) {
            const said = blocks.filter((b: any) => b?.type === 'text').map((b: any) => String(b.text)).join(' ').trim();
            this.authFailed = said.replace(/\s+/g, ' ').slice(0, LOGGED_OUT_REASON_MAX) || 'authentication failed';
            this.input.close();
          }
          if (typeof (message as any).error === 'string' && (message as any).error) {
            this.events.emit('status', { status: 'running', detail: `turn failed: ${(message as any).error}` });
          }
          for (const block of blocks) {
            if (block.type === 'text') {
              // F3: pull out any [needs-attention: ...] line before forwarding
              const { text, reason } = stripNeedsAttention(block.text);
              if (reason !== null) {
                this.needsAttention = reason;
                this.events.emit('status', { status: 'running', detail: 'needs-attention', attention: reason });
              }
              this.events.emit('output', { content: JSON.stringify({ text }) });
              this.labeler?.said(text);
            } else if (block.type === 'tool_use') {
              this.toolInputs.set(block.id, { name: block.name, input: block.input });
              this.events.emit('output', { content: JSON.stringify({
                tool: { id: block.id, name: block.name, input: clip(block.input), ...toolDiff(block.name, block.input) } }) });
            }
          }
        } else if (message.type === 'user') {
          // a user message said back as the CLI takes it: its checkpoint
          if ((message as any).isReplay === true) { this.checkpoint((message as any).uuid); continue; }
          const content = (message as any).message?.content;
          if (!Array.isArray(content)) continue;
          for (const block of content) {
            if (block?.type !== 'tool_result') continue;
            this.events.emit('output', { content: JSON.stringify({
              toolResult: this.toolResult(block, (message as any).tool_use_result) }) });
          }
        } else if (message.type === 'result') {
          const ok = message.subtype === 'success';
          this.emitUsage(message);
          this.events.emit('status', { status: 'running',
            detail: ok ? 'turn done' : `turn failed: ${message.subtype}` });
          // with the CLI's state events, its idle ends the turn (above)
          if (this.stateEvents) {
            // the CLI waits on a background task without saying idle: the
            // turn ends a moment after its result unless more comes
            this.unsettle();
            this.settle = setTimeout(() => this.endTurn(), this.settleMs);
            void this.reportPlanUsage(response, account.id);
            continue;
          }
          // the next queued turn, now that this one's spend is counted, goes
          // before the idle check, so a queue never reads idle then working
          this.turning = false;
          this.pushed = Math.max(0, this.pushed - 1);
          this.release();
          if (this.pushed === 0) this.setTurn(false);
          void this.reportPlanUsage(response, account.id);
        }
      }
      if (this.next !== null) return;   // on to the next account (run)
      // input closed or generator finished
      this.events.emit('status',
        this.killed ? { status: 'killed', detail: '' }
          : this.outOfAccounts ? { status: 'failed', detail: OUT_OF_ACCOUNTS }
          : this.authFailed !== null ? { status: 'failed', detail: `logged-out: ${this.authFailed}` }
          : { status: 'done', detail: '' });
    } catch (err) {
      if (this.killed) this.events.emit('status', { status: 'killed', detail: '' });
      else if (this.next !== null) { /* the refused attempt's own end: run goes on */ }
      else if (this.outOfAccounts) this.events.emit('status', { status: 'failed', detail: OUT_OF_ACCOUNTS });
      else {
        // An auth/login failure (account logged out, token expired, bad key)
        // gets a detail that starts with the token `logged-out:` so the client
        // can tell it apart from any other failure and offer switching account.
        // Any other error keeps its plain string as before.
        const reason = loggedOutReason(err) ?? this.authFailed;
        if (reason !== null) {
          this.events.emit('status', { status: 'failed', detail: `logged-out: ${reason}` });
        } else if (this.startModel && modelUnsupported(err, this.startModel)) {
          // a pinned model this device's SDK does not know: name the likely cause
          this.events.emit('status', { status: 'failed',
            detail: `model ${this.startModel} not supported by this device's Claude SDK; update the harness (${String(err)})` });
        } else {
          this.events.emit('status', { status: 'failed', detail: String(err) });
        }
      }
    } finally {
      this.unsettle();
      this.subagents.stop();
      void this.mail?.close();
      this.mail = null;
      for (const { resolve, timer } of this.pendingPerms.values()) {
        clearTimeout(timer);
        resolve({ behavior: 'deny', message: 'session ended' });
      }
      this.pendingPerms.clear();
    }
  }

  // rate_limit_event's own utilization comes only on warnings (seen live
  // 2026-10-12), so after each turn read the plan windows from the SDK's
  // usage call. A setup-token has no profile scope, so for it the call
  // says rate_limits_available false and rateLimitWindows is all there
  // is. ponytail: that call is marked experimental; if it goes away or
  // throws, usage falls back to rate_limit_event alone.
  private async reportPlanUsage(response: unknown, account: string): Promise<void> {
    const call = (response as any)?.usage_EXPERIMENTAL_MAY_CHANGE_DO_NOT_RELY_ON_THIS_API_YET;
    if (typeof call !== 'function') return;
    let u: any;
    try { u = await call.call(response, { skipBehaviors: true }); } catch { return; }
    if (!u?.rate_limits_available || !u.rate_limits) return;
    const infos: RateLimitInfo[] = [];
    for (const w of ['five_hour', 'seven_day', 'seven_day_opus', 'seven_day_sonnet']) {
      const r = u.rate_limits[w];
      if (!r || typeof r.utilization !== 'number') continue;
      const resets = Date.parse(r.resets_at ?? '');
      infos.push({
        status: r.locked_reason ? 'rejected' : planStatus(r.utilization),
        rateLimitType: w,
        utilization: r.utilization / 100,
        ...(Number.isFinite(resets) ? { resetsAt: resets / 1000 } : {}),
      });
    }
    if (infos.length) this.events.emit('usage', { account, infos });
  }

  // total_cost_usd counts the whole session, so a turn's cost is the
  // rise since the last result (or all of it, if the total ever drops)
  private lastCost = 0;
  // the session's cumulative spend: usd in micro-dollars (floats are not
  // on the Hoon side), tokens the input+output+cache reads and writes this turn showed.
  // reported as a {sessionSpend} output block, additive to the wire so an
  // older desk simply ignores it.
  private spentUsdMicros = 0;
  private spentTokens = 0;
  private emitUsage(m: any): void {
    if (!m.usage && typeof m.total_cost_usd !== 'number') return;
    const u = m.usage ?? {};
    const n = (x: unknown) => (typeof x === 'number' && Number.isFinite(x) ? x : 0);
    const usage: Record<string, number> = {
      inputTokens: n(u.input_tokens), outputTokens: n(u.output_tokens), cacheRead: n(u.cache_read_input_tokens),
      cacheWrite: n(u.cache_creation_input_tokens),
    };
    const tokens = usage.inputTokens + usage.outputTokens + usage.cacheRead + usage.cacheWrite;
    if (typeof m.total_cost_usd === 'number') {
      const total = m.total_cost_usd;
      usage.costUsd = Math.round((total >= this.lastCost ? total - this.lastCost : total) * 1e6) / 1e6;
      this.lastCost = total;
    }
    this.events.emit('output', { content: JSON.stringify({ usage }) });
    this.spentUsdMicros += Math.round((usage.costUsd ?? 0) * 1e6);
    this.spentTokens += tokens;
    this.events.emit('output', { content: JSON.stringify({
      sessionSpend: { usd: this.spentUsdMicros, tokens: this.spentTokens } }) });
    // the caps: this turn's spend counts toward the session's and the day's
    if (this.caps && this.spend) {
      for (const note of this.caps.afterTurn(this.spend, usage.costUsd ?? 0, tokens)) {
        this.events.emit('output', { content: JSON.stringify({ note }) });
      }
    }
  }

  // null once [h] answers, else why not: at once for a new session, after
  // HOST_WAIT_MS of asking for a resumed one
  private async awaitHost(h: ProjectHost, wait: boolean): Promise<string | null> {
    const until = Date.now() + (wait ? HOST_WAIT_MS : 0);
    for (;;) {
      const gone = await this.down(h);
      if (!gone || this.killed) return null;
      if (Date.now() >= until) return gone;
      if (!this.hostWaited) {
        this.hostWaited = true;
        this.events.emit('output', { content: JSON.stringify({ text: `${gone}; waiting for it to come back` }) });
      }
      await new Promise(r => setTimeout(r, HOST_POLL_MS).unref());
    }
  }
  private hostWaited = false;

  // Jobs this session started on its host and has not yet heard the end
  // of. Each is asked after with a long wait until it is over; then the
  // session is told, as a turn of its own, unless it looked first. The
  // ids ride a host-jobs event, kept by the harness, so a resumed session
  // watches them again. A watch is one idle ssh; the job runs without it.
  private jobs = new Map<string, AbortController>();
  private jobIds() { this.events.emit('host-jobs', { ids: [...this.jobs.keys()] }); }
  private unwatchJob(id: string): void {
    const w = this.jobs.get(id);
    if (!w) return;
    this.jobs.delete(id);
    w.abort();
    this.jobIds();
  }
  private watchJob(h: ProjectHost, cwd: string, id: string): void {
    if (this.jobs.has(id) || this.killed) return;
    const stop = new AbortController();
    this.jobs.set(id, stop);
    this.jobIds();
    const ask = this.jobAsk ?? hostHandlers(h, cwd).jobStatus;
    void (async () => {
      const until = Date.now() + JOB_WATCH_MS;
      while (!stop.signal.aborted && !this.killed && Date.now() < until) {
        let said = '';
        try { said = (await ask({ id, wait_seconds: 600, tail_lines: 15 }, stop.signal)).content[0]?.text ?? ''; } catch { /* asked again */ }
        if (stop.signal.aborted || this.killed) return;
        if (jobOver(said)) {
          this.jobs.delete(id);
          this.jobIds();
          this.events.emit('output', { content: JSON.stringify({ note: `remote job ${id} ended` }) });
          this.send(`[reins] The remote job ${id} on ${h.ssh} is over. remote_job_status says:\n${said}`);
          return;
        }
        // still running comes back after the wait; anything else (the
        // link down) is asked again more slowly
        if (!/^running/.test(said)) await new Promise(r => setTimeout(r, this.jobRetryMs).unref());
      }
    })();
  }
  // tests give a fake in place of ssh, and a short wait between asks
  jobRetryMs = JOB_RETRY_MS;
  jobAsk: ((a: { id: string; wait_seconds?: number; tail_lines?: number }, signal?: AbortSignal) =>
    Promise<{ content: Array<{ text: string }> }>) | null = null;

  private toolResult(block: any, structured: any): Record<string, unknown> {
    const raw = typeof block.content === 'string' ? block.content
      : Array.isArray(block.content)
        ? block.content.filter((c: any) => c?.type === 'text').map((c: any) => c.text).join('\n')
        : '';
    const { text, truncated } = cutBytes(raw, RESULT_MAX_BYTES);
    const call = this.toolInputs.get(block.tool_use_id);
    this.toolInputs.delete(block.tool_use_id);
    const out: Record<string, unknown> = { id: block.tool_use_id, ok: block.is_error !== true, text, truncated };
    // the call's diff was against an empty file; the result knows the old one
    if (call?.name === 'Write' && typeof structured?.originalFile === 'string' && typeof call.input?.content === 'string') {
      Object.assign(out, diffFields(structured.originalFile, call.input.content));
    }
    return out;
  }

  // the mail tools of this session, while it runs
  private mail: { close(): Promise<void> } | null = null;

  // a mail tool asks the user (its grant's confirm): a card like any other,
  // marked so auto-allow never answers it and with no "always"
  private async confirm(tool: string, input: Record<string, unknown>): Promise<boolean> {
    if (this.killed) return false;
    const r = await this.requestPermission(tool, input, undefined, true);
    return r.behavior === 'allow';
  }

  // What a Write is about to replace: the file's text, null for no file
  // there, undefined for one that could not be read in time or as text, or
  // is outside the session's directory: the diff is logged before anyone
  // answers, and must not be a way to read a key or token elsewhere.
  private slowFiles = false;
  private async oldText(path: unknown): Promise<string | null | undefined> {
    if (typeof path !== 'string' || !path || this.slowFiles) return undefined;
    const asked = resolve(this.cwd, path);
    const read = (async () => {
      try {
        const [file, root] = await Promise.all([realpath(asked), realpath(this.cwd)]);   // links followed
        if (!file.startsWith(root + sep)) return undefined;
        const st = await stat(file);
        if (!st.isFile() || st.size > OLD_FILE_MAX_BYTES) return undefined;
        const text = await readFile(file, 'utf8');
        return text.includes('\0') ? undefined : text;
      } catch (e: any) { return e?.code === 'ENOENT' ? null : undefined; }
    })();
    // a project host's mount can hang: the request goes out without it, and
    // no later one tries, since each stuck read holds one of node's few threads
    let timer: NodeJS.Timeout | undefined;
    const late = new Promise<undefined>(r => { timer = setTimeout(() => { this.slowFiles = true; r(undefined); }, OLD_FILE_MS); });
    try { return await Promise.race([read, late]); } finally { clearTimeout(timer); }
  }

  private async requestPermission(toolName: string, input: Record<string, unknown>, suggestions?: unknown[], confirm = false): Promise<PermissionResult> {
    // a Write over a file is shown as what it changes there. The app is told
    // which it got: __reins_replaces "diff", or "unread" for a file it will
    // replace that could not be shown; nothing for a new file
    const old = toolName === 'Write' ? await this.oldText(input.file_path) : null;
    if (this.killed) return { behavior: 'deny', message: 'session ended' };
    // the SDK's suggestions are what "always allow" applies
    const always = !confirm && Array.isArray(suggestions) && suggestions.length > 0;
    const reqId = `perm-${++this.permSeq}${always ? ALWAYS_OFFER : ''}${toolName === 'AskUserQuestion' ? ANSWERS_OFFER : ''}${confirm ? CONFIRM_OFFER : ''}`;
    return new Promise<PermissionResult>((resolve) => {
      const timer = setTimeout(() => {
        this.pendingPerms.delete(reqId);
        resolve({ behavior: 'deny', message: 'permission request timed out (reins)' });
        this.flushLabel();
      }, PERMISSION_TIMEOUT_MS);
      timer.unref();
      this.pendingPerms.set(reqId, { resolve: (r) => { clearTimeout(timer); resolve(r); }, timer, input, tool: toolName,
        ...(always ? { suggestions } : {}) });
      // the ship relays tool and input as they are, so an edit's diff rides
      // in the shown input under a reserved key; updatedInput never has it
      // (any __reins_ key the model put in the input is dropped first)
      const d = typeof old === 'string' ? diffFields(old, typeof input.content === 'string' ? input.content : '') : toolDiff(toolName, input);
      const own = Object.fromEntries(Object.entries(input).filter(([k]) => !k.startsWith('__reins_')));
      const shown = d.diff !== undefined
        ? { ...own, __reins_diff: d.diff, ...(d.diffTruncated ? { __reins_diffTruncated: true } : {}),
            ...(old === null ? {} : { __reins_replaces: old === undefined ? 'unread' : 'diff' }) } : own;
      this.events.emit('permission-request',
        { reqId, tool: toolName, input: JSON.stringify(shown) });
    });
  }

  // Turns go to the SDK one at a time, each checked against any caps when
  // its turn comes, so sends queued behind a running turn cannot slip past
  // a cap reached by it. A refusal is a note only.
  // a turn in flight: prompts handed to the SDK less the results it gave;
  // idle only at none (each prompt, a slash command too, ends in a result)
  readonly reportsTurns = true;
  private pushed = 0;
  private inTurn = false;
  // the session is working while the main turn is in flight OR a subagent
  // runs: a turn that dispatched Task tools is not idle until they finish
  private setTurn(working: boolean): void {
    const eff = working || this.subagents.anyRunning();
    if (this.inTurn === eff) return;
    // F3: a turn starting clears a standing needs-attention reason — the next
    // turn is the session's answer to its own hand-raise; tell the ship to drop
    if (eff) this.lowerHand();
    this.inTurn = eff;
    this.events.emit('turn', { working: eff });
  }
  // also on every prompt handed over: one sent while the session is working
  // already (into its turn, or beside a background task) starts no turn above
  private lowerHand(): void {
    if (this.needsAttention === null) return;
    this.needsAttention = null;
    this.events.emit('status', { status: 'running', detail: 'needs-attention', attention: '' });
  }
  private waiting: SDKUserMessage[] = [];
  // the CLI sends session_state_changed (CLAUDE_CODE_EMIT_SESSION_STATE_EVENTS):
  // its idle ends each turn. an injected prompt folds into the running
  // turn (one result) or runs after it as a turn of its own (its own
  // result), and the CLI's idle comes once after all of it (checked
  // against the real CLI, SDK 0.3.173). injectedTurn counts the running
  // turn's injects; ownTurn, those of the turn just ended, which the CLI
  // may still run on their own (it then says running)
  private stateEvents = false;
  private injectedTurn = 0;
  private ownTurn = 0;
  // ends the turn this long after a result when the CLI has not said idle
  // (it waits on a background task: checked against the real CLI)
  settleMs = 5_000;
  private settle: NodeJS.Timeout | null = null;
  private unsettle(): void { if (this.settle) { clearTimeout(this.settle); this.settle = null; } }
  // the CLI's idle, or the wait after a result: the turn is over
  private endTurn(): void {
    this.unsettle();
    if (!this.turning) return;
    this.turning = false;
    this.pushed = 0;
    // an inject of the turn just ended may run as a turn of its own
    this.ownTurn = this.injectedTurn;
    this.injectedTurn = 0;
    this.release();
    if (!this.turning) this.setTurn(false);
  }
  private turning = false;
  private refuse(): boolean {
    const refused = this.caps && this.spend ? this.caps.refusal(this.spend) : null;
    if (refused) this.events.emit('output', { content: JSON.stringify({ note: refused, action: 'override-cap' }) });
    return refused !== null;
  }
  private release(): void {
    while (!this.turning && !this.rewinding && this.waiting.length) {
      const next = this.waiting.shift()!;
      if (this.refuse()) continue;
      this.turning = true;
      this.ownTurn = 0;
      this.give(this.told(next));
      this.pushed++;
      this.lowerHand();
      this.setTurn(true);
    }
  }

  // Every prompt goes to the SDK one at a time (+release), so each result
  // ends exactly one turn: a message sent mid-turn runs as the next turn.
  // inject pushes it into the running turn instead and opens no turn of
  // its own ("send now"). with no turn running, or without the CLI's
  // state events to end the turn by, it waits as a plain send.
  send(text: string, images: Image[] = [], o: { inject?: boolean } = {}): void {
    let body = !this.firstSent && this.preamble ? `${this.preamble}\n\n${text}` : text;
    // not after a slash command, which would take it as its arguments
    if (this.postamble && !text.trimStart().startsWith('/')) {
      body = body ? `${body}\n\n${this.postamble}` : this.postamble;
      this.postamble = '';
    }
    this.firstSent = true;
    this.labeler?.heard(text);
    // a turn may be images only: no empty text block then
    const content: any[] = [...(body ? [{ type: 'text', text: body }] : []),
      ...images.map(i => ({ type: 'image', source: { type: 'base64', media_type: i.mime, data: i.data } }))];
    // the uuid is ours, so the checkpoint the CLI makes for this message
    // is known by it: by what the user sent, not what was put before it
    const uuid = randomUUID();
    this.sent.set(uuid, { h: turnHash(text), said: text.trim().replace(/\s+/g, ' ').slice(0, 80) });
    forget(this.sent);
    const msg = { type: 'user', message: { role: 'user', content }, parent_tool_use_id: null, uuid } as SDKUserMessage;
    if (o.inject && this.turning && this.stateEvents) {
      this.give(this.told(msg));
      this.injectedTurn++;
      this.lowerHand();
      return;
    }
    this.waiting.push(msg);
    this.release();
  }

  answerPermission(answer: string, verdict: 'allow' | 'deny'): void {
    const { reqId: base, answers: b64 } = splitAnswers(answer);
    const { reqId, always } = splitAlways(base);
    const pending = this.pendingPerms.get(reqId);
    if (!pending) return;
    this.pendingPerms.delete(reqId);
    // after the answer is on its way (the rest of this runs first)
    queueMicrotask(() => this.flushLabel());
    if (b64 !== null && verdict === 'allow') {
      // answers only for a request that offered them
      if (pending.tool !== 'AskUserQuestion' || !reqId.split('+').includes(ANSWERS_OFFER.slice(1))) {
        pending.resolve({ behavior: 'deny', message: 'reins: answers for a request that asked no questions' });
        return;
      }
      const answers = decodeAnswers(b64, pending.input);
      pending.resolve(answers
        ? { behavior: 'allow', updatedInput: { ...pending.input, answers } }
        : { behavior: 'deny', message: 'reins: answers were malformed or for questions not asked' });
      return;
    }
    pending.resolve(verdict === 'allow'
      ? { behavior: 'allow', updatedInput: pending.input,
          ...(always && pending.suggestions ? { updatedPermissions: pending.suggestions as any } : {}) }
      : { behavior: 'deny', message: 'denied via reins' });
  }

  setMode(mode: string): void {
    if (!isMode(mode)) return;
    this.asked.permissionMode = mode;
    if (!this.query) { this.pendingMode = mode; return; }
    if (!this.query.setPermissionMode) return;
    this.query.setPermissionMode(mode).then(
      () => this.events.emit('output', { content: JSON.stringify({ mode }) }),
      (err) => this.events.emit('output', { content: JSON.stringify({ text: `mode change failed: ${String(err)}` }) }));
  }

  // the user lets this session go past its caps
  overrideCap(): void {
    if (!this.spend || !this.caps?.enabled) {
      this.events.emit('output', { content: JSON.stringify({ text: 'this machine has no cost cap' }) });
      return;
    }
    this.spend.overridden = true;
    this.events.emit('output', { content: JSON.stringify({ note: 'cost cap overridden for this session' }) });
    this.release();
  }

  setModel(model: string): void {
    this.asked.model = model;
    if (!this.query) { this.pendingModel = model; return; }
    if (!this.query.setModel) {
      this.events.emit('output', { content: JSON.stringify({ text: 'this SDK cannot switch models mid-session' }) });
      return;
    }
    this.query.setModel(model === 'default' ? undefined : model).then(
      () => this.events.emit('output', { content: JSON.stringify({ model }) }),
      (err) => this.events.emit('output', { content: JSON.stringify({ text: `model change failed: ${String(err)}` }) }));
  }

  // Stop the current turn and its running subagents, leaving the session
  // alive for the next prompt. The SDK's interrupt() ends generation; the
  // turn then settles to idle, so a queued message can go.
  // One background task or subagent stopped, by the id its subagent
  // blocks carry; the SDK says when it has ended, as for any other end.
  stopTask(id: string): void {
    if (this.killed || !this.query?.stopTask) return;
    this.query.stopTask(id).catch(e =>
      this.events.emit('output', { content: JSON.stringify({ text: `could not stop task ${id}: ${String(e?.message ?? e)}` }) }));
  }
  interrupt(): void {
    if (this.killed || !this.query?.interrupt) return;
    this.subagents.stopAll();
    this.query.interrupt().then(
      () => this.events.emit('output', { content: JSON.stringify({ note: 'stopped by you' }) }),
      (err) => this.events.emit('output', { content: JSON.stringify({ text: `stop failed: ${String(err)}` }) }));
  }

  tasks(): Running[] { return this.subagents.running(); }
  asking(): boolean { return this.pendingPerms.size > 0; }

  // Checkpoints. Every message handed to the SDK has a uuid of ours; when
  // the CLI says the message back it has taken it, and the files as they
  // are then are what a rewind to that uuid restores. Each is told as a
  // {checkpoint:{id,n,h}} output: n counts them, h is turnHash of the
  // text the user sent, by which the app finds the turn it logged.
  private cwd = '';
  private sent = new Map<string, { h: string; said: string }>();
  private marks = new Map<string, { n: number; said: string }>();
  private checkpointN = 0;
  private checkpoint(uuid: unknown): void {
    const s = typeof uuid === 'string' ? this.sent.get(uuid) : undefined;
    if (!s) return;   // not a message of this run (a resume's replay)
    this.sent.delete(uuid as string);
    const n = ++this.checkpointN;
    this.marks.set(uuid as string, { n, said: s.said });
    forget(this.marks);
    this.events.emit('output', { content: JSON.stringify({ checkpoint: { id: uuid, n, h: s.h } }) });
  }

  // where the files its edit tools change are: a cleanup leaves those
  // directories alone while the session lives (reclaim.ts, worktrees.ts)
  private editDirs = new Set<string>();
  private noteEdits(blocks: unknown): void {
    if (!Array.isArray(blocks)) return;
    let fresh = false;
    for (const b of blocks) {
      const key = b?.type === 'tool_use' ? EDIT_TOOLS[String(b.name)] : undefined;
      const path = key ? b.input?.[key] : undefined;
      if (typeof path !== 'string' || !path || !this.cwd || this.editDirs.size >= CHECKPOINT_DIRS_MAX) continue;
      const dir = dirname(resolve(this.cwd, path));
      if (!this.editDirs.has(dir)) { this.editDirs.add(dir); fresh = true; }
    }
    if (fresh) this.events.emit('checkpoint-dirs', { dirs: [...this.editDirs] });
  }
  checkpointDirs(): string[] { return [...this.editDirs]; }

  // Rewind: the files this session's tools changed go back to how they
  // were before the user message [id]; the conversation stays as it is,
  // so the model is told with its next message. Without confirm it is a
  // dry run, told as {rewind:{id,preview}}; with it the files are
  // restored and {rewound:{id,..}} and a note say so. Refused while a turn
  // or a background task runs (its tools would race the restore), and no
  // turn starts until it is over.
  private rewinding = false;
  private rewindNote = '';
  // [msg] as it goes to the SDK: a rewind since the last message is said
  // before its text, once (a message that waited through the rewind too)
  private told(msg: SDKUserMessage): SDKUserMessage {
    if (!this.rewindNote) return msg;
    const note = this.rewindNote;
    this.rewindNote = '';
    this.events.emit('rewind-note', { note: '' });
    const content = Array.isArray(msg.message.content) ? [...msg.message.content] as any[] : [{ type: 'text', text: String(msg.message.content) }];
    const i = content.findIndex(b => b?.type === 'text');
    if (i < 0) content.unshift({ type: 'text', text: note });
    else content[i] = { ...content[i], text: `${note}\n\n${content[i].text}` };
    return { ...msg, message: { ...msg.message, content } };
  }
  rewind(id: string, confirm: boolean): void { void this.doRewind(id, confirm); }
  private async doRewind(id: string, confirm: boolean): Promise<void> {
    const out = (o: unknown): void => { this.events.emit('output', { content: JSON.stringify(o) }); };
    const fail = (error: string): void => {
      if (!confirm) return out({ rewind: { id, preview: { canRewind: false, error } } });
      out({ rewound: { id, error } });
      out({ note: `files not rewound: ${error}` });
    };
    const q = this.query;
    if (this.killed || !q?.rewindFiles) return fail('this session cannot rewind files');
    if (this.rewinding) return fail('a rewind is already running');
    if (this.turning || this.inTurn) return fail('a turn is running: stop it or wait for it to end, then rewind');
    const ask = (dryRun: boolean) => new Promise<RewindFilesResult>((res, rej) => {
      const t = setTimeout(() => rej(new Error('the rewind took too long')), this.rewindMs);
      t.unref();
      q.rewindFiles!(id, dryRun ? { dryRun: true } : undefined).then(res, rej).finally(() => clearTimeout(t));
    });
    this.rewinding = true;
    try {
      const preview = rewindPreview(await ask(true));
      if (!confirm) return out({ rewind: { id, preview } });
      if (!preview.canRewind) return fail(preview.error ?? 'there is no checkpoint for that message');
      const done = await ask(false);
      if (!done?.canRewind) return fail(typeof done?.error === 'string' && done.error ? done.error : 'the rewind failed');
      const mark = this.marks.get(id);
      const skipped = typeof done.skippedLinks === 'number' && done.skippedLinks > 0 ? done.skippedLinks : 0;
      // the real rewind names no files: the dry run just before it did
      const all = Array.isArray(done.filesChanged) ? done.filesChanged.filter(f => typeof f === 'string') : preview.all;
      out({ rewound: { id, ...(mark ? { n: mark.n } : {}), files: all.length, filesChanged: all.slice(0, REWOUND_FILES),
        insertions: preview.insertions, deletions: preview.deletions, ...(skipped ? { skippedLinks: skipped } : {}) } });
      const which = mark ? `message ${mark.n}` : 'that message';
      out({ note: `${all.length ? `${count(all.length)} rewound` : 'no file differed'} to before ${which}`
        + `${skipped ? `; ${count(skipped)} left alone (a link, or its directory moved)` : ''}; the conversation is as it was` });
      // one line, so a rewind after a rewind replaces what was to be said
      this.rewindNote = '[reins] The user rewound this session\'s files, not the conversation: '
        + `every file your tools had changed since before ${mark ? `message ${mark.n} ("${mark.said}")` : 'an earlier message of theirs'} `
        + 'is back as it was then, so what you remember of those files may be wrong. Read a file again before you rely on it or edit it. '
        + (all.length ? `Restored: ${all.slice(0, REWOUND_FILES).join(', ')}${all.length > REWOUND_FILES ? ` and ${all.length - REWOUND_FILES} more` : ''}.` : 'No file differed.');
      this.events.emit('rewind-note', { note: this.rewindNote });
    } catch (e: any) {
      fail(String(e?.message ?? e));
    } finally {
      this.rewinding = false;
      this.release();
    }
  }
  rewindMs = REWIND_MS;

  kill(): void {
    if (!this.killed) this.subagents.stopAll();
    this.killed = true;
    this.labeler?.stop();
    this.toolInputs.clear();
    this.input.close();
    this.abort.abort();
    // the watches end; the jobs, and the harness's note of them, stay
    for (const w of this.jobs.values()) w.abort();
  }
}

const RESULT_MAX_BYTES = 4096;

const count = (n: number) => `${n} file${n === 1 ? '' : 's'}`;
// the oldest entries of [m] past CHECKPOINTS_KEPT go
function forget(m: Map<string, unknown>): void {
  for (const k of m.keys()) { if (m.size <= CHECKPOINTS_KEPT) break; m.delete(k); }
}

// A dry run as the app is told it: whether it can be done, the files
// that would change (PREVIEW_FILES of them at most, `files` counts all),
// and the lines added and removed. [all] is every path, for the harness.
export function rewindPreview(r: RewindFilesResult | undefined): {
  canRewind: boolean; filesChanged: string[]; files: number; insertions: number; deletions: number; error?: string; all: string[];
} {
  const n = (x: unknown) => (typeof x === 'number' && Number.isFinite(x) && x > 0 ? Math.floor(x) : 0);
  const all = Array.isArray(r?.filesChanged) ? r.filesChanged.filter(f => typeof f === 'string') : [];
  const p = { canRewind: r?.canRewind === true, filesChanged: all.slice(0, PREVIEW_FILES), files: all.length,
    insertions: n(r?.insertions), deletions: n(r?.deletions),
    ...(typeof r?.error === 'string' && r.error ? { error: r.error } : {}) };
  // not enumerable: it never rides the output
  return Object.defineProperty(p, 'all', { value: all, enumerable: false }) as typeof p & { all: string[] };
}
const INPUT_STRING_MAX = 2048;

// Phrases (case-insensitive, whole words) that mark a run failure as an
// auth/login problem rather than anything else. A match means the account is
// not usable until it logs in again. Bare words such as "oauth" or a 401
// inside a number would also catch a port or an MCP server's own login.
const LOGGED_OUT_SIGNS = [
  /\bnot logged in\b/, /\b(please|must|need to) (log ?in|re-?authenticate)\b/,
  /\blog ?in (failed|required|expired)\b/, /\bre-?auth\b/,
  /\bauthentication[ _](failed|required|error)\b/, /\bfailed to authenticate\b/,
  /\bunauthori[sz]ed\b/, /\b401\b/, /\binvalid api key\b/,
  /\boauth token (has |is |was )?(expired|invalid|revoked)\b/, /\b(invalid|expired|missing) credentials\b/,
  /please run \/login/i, /invalid auth token/i,
];
// an MCP server's auth trouble is that server's, not the account's: a sign
// on a line naming MCP is passed over, one on another line still counts
const NOT_THE_ACCOUNT = /\bmcp\b/;
// If the error looks like an auth/login failure, return a short reason (the
// error's own text, trimmed and capped); otherwise null. Used to prefix a
// failed status detail with `logged-out:`.
const LOGGED_OUT_REASON_MAX = 200;
export function loggedOutReason(err: unknown): string | null {
  const msg = String((err as any)?.message ?? err ?? '');
  const low = msg.toLowerCase();
  const signed = low.split('\n').some(line => !NOT_THE_ACCOUNT.test(line) && LOGGED_OUT_SIGNS.some(s => s.test(line)));
  if (!signed) return null;
  const reason = msg.trim().replace(/\s+/g, ' ').slice(0, LOGGED_OUT_REASON_MAX);
  return reason || 'authentication required';
}

// best-effort: does this start failure look like the SDK rejecting the pinned
// model (so the hint "update the harness" is right)? either the error names the
// model id, or it mentions a model together with a not-known phrase.
export function modelUnsupported(err: unknown, model: string): boolean {
  const low = String((err as any)?.message ?? err ?? '').toLowerCase();
  if (low.includes(model.toLowerCase())) return true;
  return /\bmodel\b/.test(low) && /(not found|unknown|invalid|unsupported|does not exist|not available)/.test(low);
}

// F3: a session raises its hand with a line `[needs-attention: <reason>]` in
// its text. Strip every such line (the tag never reaches the transcript) and
// return the last reason seen, or null. Like the Telegram [react:] tag: match,
// strip, act. The reason is trimmed and capped so a runaway line can't flood.
const NEEDS_ATTENTION_MAX = 200;
function stripNeedsAttention(text: string): { text: string; reason: string | null } {
  let reason: string | null = null;
  const stripped = text.replace(/^[ \t]*\[needs-attention:([^\]]*)\][ \t]*\n?/gm, (_m, r: string) => {
    reason = r.trim().slice(0, NEEDS_ATTENTION_MAX);
    return '';
  });
  return { text: reason === null ? text : stripped.replace(/\n$/, ''), reason };
}

// a tool input as shown: long strings (a Write's content) shortened
function clip(x: unknown): unknown {
  if (typeof x === 'string') return x.length > INPUT_STRING_MAX ? `${cutChars(x, INPUT_STRING_MAX)}…` : x;
  if (Array.isArray(x)) return x.map(clip);
  if (x && typeof x === 'object') return Object.fromEntries(Object.entries(x).map(([k, v]) => [k, clip(v)]));
  return x;
}
const DIFF_MAX_LINES = 200;
const DIFF_LINE_MAX = 500;
const DIFF_MAX_BYTES = 8192;

// cut to at most max UTF-8 bytes, never mid-character
function cutBytes(s: string, max: number): { text: string; truncated: boolean } {
  const buf = Buffer.from(s, 'utf8');
  if (buf.length <= max) return { text: s, truncated: false };
  let end = max;
  while (end > 0 && (buf[end] & 0xc0) === 0x80) end--;
  return { text: buf.subarray(0, end).toString('utf8'), truncated: true };
}

// cut to at most max UTF-16 units, never between a surrogate pair
function cutChars(s: string, max: number): string {
  if (s.length <= max) return s;
  const hi = s.charCodeAt(max - 1);
  return s.slice(0, hi >= 0xd800 && hi <= 0xdbff ? max - 1 : max);
}

// what a diff may cost on the wire: lines clipped, the whole capped in
// bytes and cut back to a whole line
function capDiff(diff: string, truncated: boolean): { diff: string; diffTruncated?: true } {
  let cut = truncated;
  let out = diff.split('\n').map(l => {
    if (l.length <= DIFF_LINE_MAX) return l;
    cut = true;
    return `${cutChars(l, DIFF_LINE_MAX)}…`;
  }).join('\n');
  const bytes = cutBytes(out, DIFF_MAX_BYTES);
  if (bytes.truncated) {
    cut = true;
    const nl = bytes.text.lastIndexOf('\n');
    out = nl > 0 ? bytes.text.slice(0, nl) : bytes.text;
  }
  return cut ? { diff: out, diffTruncated: true } : { diff: out };
}

function diffFields(oldText: string, newText: string): { diff: string; diffTruncated?: true } {
  const { diff, truncated } = unifiedDiff(oldText, newText, DIFF_MAX_LINES);
  return capDiff(diff, truncated);
}

// Edit/MultiEdit/Write calls carry a diff of what they change
function toolDiff(name: string, input: any): { diff?: string; diffTruncated?: true } {
  if (!input || typeof input !== 'object') return {};
  const str = (x: unknown) => (typeof x === 'string' ? x : '');
  if (name === 'Edit') return diffFields(str(input.old_string), str(input.new_string));
  if (name === 'Write') return diffFields('', str(input.content));
  if (name === 'MultiEdit' && Array.isArray(input.edits)) {
    const parts = input.edits.map((e: any) => unifiedDiff(str(e?.old_string), str(e?.new_string), DIFF_MAX_LINES).diff)
      .filter((d: string) => d);
    const all = parts.join('\n').split('\n');
    const diff = all.slice(0, DIFF_MAX_LINES).join('\n');
    return capDiff(diff, all.length > DIFF_MAX_LINES);
  }
  return {};
}

// Compact a session's context at this percent of the model's window, not at
// the CLI's default (the window less a small summary buffer). A long session
// reached 923k of a 1M window and one big turn (a tool result and an advisor
// call) took the next request past 1M: "Request size exceeds model context
// window", with no compaction ever run. 80 leaves a fifth of the window for a
// turn. A machine that sets its own CLAUDE_AUTOCOMPACT_PCT_OVERRIDE keeps it.
export const AUTOCOMPACT_PCT = '80';
export function autocompactEnv(env: NodeJS.ProcessEnv): Record<string, string> {
  return env.CLAUDE_AUTOCOMPACT_PCT_OVERRIDE ? {} : { CLAUDE_AUTOCOMPACT_PCT_OVERRIDE: AUTOCOMPACT_PCT };
}

// a window's status from its percent used, where the server gives none
const planStatus = (pct: number) => pct >= 100 ? 'rejected' : pct >= 80 ? 'allowed_warning' : 'allowed';

// A rate_limit_event names one window (rateLimitType), with utilization
// only on a warning. Its unifiedWindows (from the CLI, not in the SDK's
// types; seen live 2026-10-24) holds every window's utilization and
// reset, so each becomes a usage of its own: the named window keeps the
// server's status, the rest are derived. Without it, the event as is.
export function rateLimitWindows(info: any): RateLimitInfo[] {
  const ws = info?.unifiedWindows;
  if (!ws || typeof ws !== 'object') return [info];
  const out: RateLimitInfo[] = Object.entries(ws)
    .filter(([, r]: [string, any]) => typeof r?.utilization === 'number')
    .map(([w, r]: [string, any]) => ({
      status: w === info.rateLimitType ? info.status : planStatus(r.utilization * 100),
      rateLimitType: w,
      utilization: r.utilization,
      ...(typeof r.resetsAt === 'number' ? { resetsAt: r.resetsAt } : {}),
    }));
  return out.some(o => o.rateLimitType === info.rateLimitType) ? out : [info, ...out];
}

export class ClaudeCodeDriver implements Driver {
  readonly reportsTurns = true;
  readonly type = 'claude-code';
  // account id -> who it is logged in as: its email, or '' when logged in
  // with no email to say (a setup-token without one configured); a logged-out
  // or unchecked id is absent
  private logins = new Map<string, string>();
  // once checked, logins rides the meta even when empty: an id missing from
  // it is logged out (an absent key means a harness that doesn't check)
  private loginsChecked = false;
  constructor(private accounts: Account[], private queryFn: QueryFn = query, private caps: CapTracker | null = null,
              private tokenLookup: (account: string) => string | undefined = tokenFor,
              private loginLookup: (configDir: string, token: string | undefined) => Promise<AccountLogin | null> = accountLogin,
              private models: ModelEntry[] = CLAUDE_MODELS,
              private hosts: ProjectHost[] = [],
              private down: (h: ProjectHost) => Promise<string | null> = hostDown,
              private connLookup: (id: string) => ConnSecret | undefined = () => undefined) {}
  // the activity log (harness.ts sets it): a session's entry, with its sid
  onAudit: (sid: Sid, e: AuditEntry) => void = () => {};
  discover(): Promise<AgentDescriptor[]> {
    // the caps and today's spend ride the meta, so clients can show them, and
    // each account's real login, so they can tell two ids on one login apart
    // from two logins (ids are per machine; a login is the actual account),
    // and the models it offers, so a new one needs no app release
    return Promise.resolve([{ id: 'claude-code', type: 'claude-code', name: 'Claude Code',
      meta: JSON.stringify({ accounts: this.accounts.map(a => a.id), models: this.models,
        // what this harness does with a Claude session beyond the plain
        // protocol, so a newer app offers only what will work here
        features: CLAUDE_FEATURES,
        // the project hosts and whether each mount answers, for the app
        ...(this.hosts.length ? { hosts: this.hosts.map(h => ({ root: h.root, ssh: h.ssh,
          ...(this.hostState.has(h.root) ? { up: this.hostState.get(h.root) === '', ...(this.hostState.get(h.root) ? { why: this.hostState.get(h.root) } : {}) } : {}) })) } : {}),
        ...(this.loginsChecked ? { logins: Object.fromEntries(this.logins) } : {}),
        ...(this.caps?.enabled ? { caps: this.caps.snapshot() } : {}) }) }]);
  }
  // each host root -> why it is down, '' when up; unset until first asked
  private hostState = new Map<string, string>();
  // Ask after every project host's mount; true when any changed (the
  // caller then re-sends the inventory, and the app shows it).
  async refreshHosts(): Promise<boolean> {
    let changed = false;
    for (const h of this.hosts) {
      const why = (await this.down(h).catch(() => 'could not be checked')) ?? '';
      if (this.hostState.get(h.root) !== why) changed = true;
      this.hostState.set(h.root, why);
    }
    return changed;
  }
  // Re-check every account's login; true when any changed (the caller then
  // re-sends the inventory). A check that could not be made (the API out of
  // reach) keeps the account as it was last seen; never seen counts as out.
  async refreshLogins(): Promise<boolean> {
    const next = new Map<string, string>();
    for (const a of this.accounts) {
      const r = await this.loginLookup(a.configDir, this.tokenLookup(a.id)).catch(() => null);
      const was = this.logins.get(a.id);
      // the login's own word on who, else the configured email, else unknown
      if (r?.loggedIn) next.set(a.id, r.email ?? a.email ?? '');
      else if (r === null && was !== undefined) next.set(a.id, was);
    }
    const changed = !this.loginsChecked || next.size !== this.logins.size
      || [...next].some(([k, v]) => this.logins.get(k) !== v);
    this.logins = next;
    this.loginsChecked = true;
    return changed;
  }
  start(sid: Sid, _agentId: string, cwd: string, opts: string): DriverSession {
    // labels only with the real SDK behind them
    return new ClaudeCodeSession(cwd, withReinsSid(opts, sid.key), this.accounts, this.queryFn, this.caps, this.tokenLookup, this.hosts, this.down,
      this.queryFn === query, this.connLookup, e => this.onAudit(sid, e));
  }
}

// The variables a start's secret grants set: each held plain secret it
// may use, the first by name winning a name two share. Each one given is
// logged; one not held here is left out and logged as failed.
export function grantedEnv(grants: Grant[], held: Map<string, ConnSecret | undefined>, audit: (e: AuditEntry) => void): Record<string, string> {
  const env: Record<string, string> = {};
  for (const g of grants) {
    if (!g.scopes.includes('use')) continue;
    const h = held.get(g.id);
    if (h && h.kind !== 'secret') continue;
    if (!h) { audit({ id: g.id, tool: 'env', outcome: 'failed', note: 'not held on this machine' }); continue; }
    if (h.env in env) { audit({ id: g.id, tool: 'env', outcome: 'refused', note: `$${h.env} is already set by another secret` }); continue; }
    env[h.env] = h.value;
    audit({ id: g.id, tool: 'env', outcome: 'ok', note: `set as $${h.env}` });
  }
  return env;
}

// The init message's slash_commands: names, deduped, in the SDK's order.
export function commandNames(raw: unknown): string[] {
  if (!Array.isArray(raw)) return [];
  return [...new Set(raw.filter((x): x is string => typeof x === 'string' && x.length > 0))];
}

// A commands_changed message's commands, each its name and description.
export function commandList(raw: unknown): { name: string; description: string }[] {
  if (!Array.isArray(raw)) return [];
  const seen = new Set<string>();
  const out: { name: string; description: string }[] = [];
  for (const c of raw) {
    const name = typeof c?.name === 'string' ? c.name : '';
    if (!name || seen.has(name)) continue;
    seen.add(name);
    out.push({ name, description: typeof c?.description === 'string' ? c.description : '' });
  }
  return out;
}
