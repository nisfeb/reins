# reins Harness Daemon Implementation Plan (Plan B of 3)

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

> **HARD RULES (override any skill default):**
> 1. **NEVER run `git commit`.** Suggest a commit message at each checkpoint instead.
> 2. **Ship work on fakes only:** ~zod (pier `/home/sneagan/software/zod`, dojo tmux pane `0:2.0`), ~tyr (pier `/home/sneagan/software/tyr`, pane `0:8.0`). Never ~ricsul-bilwyt. Never boot/restart/kill piers.
> 3. **Kill every background process you start** (harness instances, fake ships) before reporting a task done.
> 4. **Never guess Claude Agent SDK API surface** — Task 8 mandates reading the installed package's `.d.ts` first.

**Goal:** The real TypeScript harness daemon: connects to the `%reins` lick socket, speaks the v1 envelope, manages AI-agent sessions through a driver abstraction (echo + claude-code drivers), and passes the cross-ship e2e with a real Claude Code session.

**Architecture:** Node ≥ 20 + TypeScript (run via `tsx`, typechecked via `tsc --noEmit`), zero runtime deps except `@anthropic-ai/claude-agent-sdk`. The Hoon side (Plan A, committed) is DONE and frozen — the wire protocol is pinned; any mismatch found is a harness bug unless proven otherwise. Reference daemon behavior: `tools/fake-harness.mjs`.

**Tech Stack:** TypeScript, node:test, node:net (unix sockets), Claude Agent SDK, systemd user service.

---

## Pinned wire protocol (from Plan A — do not deviate)

- Newt framing: `[1B version=0][4B LE byte length][jam bytes LE]`; noun = cell `[mark-cord envelope-cord]`; mark cord is `reins`; cords are utf-8 bytes as LE bigints.
- Envelope: `{"v":1,"id":string,"kind":"req"|"event","body":{…}}`. The ship rejects `v≠1`; the harness must too (log + ignore). The harness must also check the mark cord before parsing (final-review note from Plan A).
- Ship→harness req bodies: `{action:"start", sid, agentId, cwd, opts}`, `{action:"send", sid, text}`, `{action:"permission", sid, reqId, verdict:"allow"|"deny"}`, `{action:"kill", sid}` — where `sid = {controller:"~ship", key:"0v…"}`.
- Harness→ship event bodies: `{type:"hello", version:1, drivers:[string], agents:[{id,type,name,meta}], live:[sid]}`, `{type:"inventory", agents}`, `{type:"output", sid, content:string}`, `{type:"permission-request", sid, reqId, tool, input:string}`, `{type:"status", sid, status:"running"|"done"|"failed"|"killed", detail}`, `{type:"error", reqId, msg}` (error fields pinned here — first implementation of this path).
- `meta`, `content`, `input`, `opts` are strings containing raw JSON. Agent `id` must be a valid `@ta` (lowercase, no spaces) or the ship drops the descriptor.
- Ship statuses other than running/done/failed/killed are ship-internal — never emit them.

## File structure (end state)

```
harness/
├── package.json            type:module; dep @anthropic-ai/claude-agent-sdk; dev: typescript, tsx, @types/node
├── tsconfig.json           strict, NodeNext, noEmit
├── src/
│   ├── jamcue.ts           TS port of tools/jamcue.mjs + Plan A polish items
│   ├── envelope.ts         envelope/req/event types + encode/decode/validate
│   ├── driver.ts           Driver/DriverSession interfaces, sidKey helper
│   ├── drivers/echo.ts     deterministic echo driver (parity w/ fake-harness)
│   ├── drivers/claude-code.ts  Claude Agent SDK driver
│   ├── lick-client.ts      socket connect, frame reassembly, reconnect/backoff
│   ├── harness.ts          core: drivers + sessions + req dispatch + hello
│   └── index.ts            entry: env config, driver registry, start
├── test/
│   ├── jamcue.test.ts
│   ├── envelope.test.ts
│   ├── fake-ship.ts        test util: ship-side lick server on a tmp socket
│   ├── lick-client.test.ts
│   ├── echo-driver.test.ts
│   └── harness.test.ts     harness e2e against fake-ship + echo driver
└── systemd/reins-harness.service
```

---

### Task 1: Harness project scaffold

**Files:** Create `harness/package.json`, `harness/tsconfig.json`. Modify `.gitignore`.

- [ ] **Step 1: Check the toolchain**

Run: `node --version && npm --version`
Expected: node ≥ 20. Record the version in your report.

- [ ] **Step 2: Write package.json**

`harness/package.json`:
```json
{
  "name": "reins-harness",
  "version": "0.1.0",
  "private": true,
  "type": "module",
  "engines": { "node": ">=20" },
  "scripts": {
    "test": "node --import tsx --test test/",
    "typecheck": "tsc --noEmit",
    "start": "node --import tsx src/index.ts"
  }
}
```

`harness/tsconfig.json`:
```json
{
  "compilerOptions": {
    "target": "ES2022",
    "module": "NodeNext",
    "moduleResolution": "NodeNext",
    "strict": true,
    "noEmit": true,
    "skipLibCheck": true,
    "types": ["node"]
  },
  "include": ["src/**/*.ts", "test/**/*.ts"]
}
```

Append `harness/node_modules/` is already covered by `.gitignore`'s `node_modules/` — verify; if the pattern is anchored, fix it to cover nested dirs.

- [ ] **Step 3: Install dev deps + the Agent SDK**

Run: `cd harness && npm install --save-dev typescript tsx @types/node && npm install @anthropic-ai/claude-agent-sdk && npx tsc --noEmit`
Expected: installs succeed; typecheck passes trivially (no sources yet). Record the installed `@anthropic-ai/claude-agent-sdk` version.

- [ ] **Step 4: Commit checkpoint** — suggest: `chore: harness project scaffold`

---

### Task 2: jamcue TS port (TDD)

**Files:** Create `harness/src/jamcue.ts`, `harness/test/jamcue.test.ts`.

- [ ] **Step 1: Port the test file** — copy `tools/jamcue.test.mjs` to `harness/test/jamcue.test.ts`, change the import to `'../src/jamcue.js'` (NodeNext requires the .js suffix on TS imports), add types where trivially needed. Keep ALL pinned dojo vectors verbatim (jam(0)=2, jam([0,0])=41, jam([%reins 'hello'])=70623051704114934080700707053057).

- [ ] **Step 2: Run → fail** (`npm test` from harness/): module missing.

- [ ] **Step 3: Port the implementation** — copy `tools/jamcue.mjs` into `harness/src/jamcue.ts` with types:

```ts
export type Noun = bigint | [Noun, Noun];
```
Type the classes/functions accordingly (`jam(noun: Noun): bigint`, `cue(n: bigint): Noun`, `frame(noun: Noun): Uint8Array`, `deframe(buf: Uint8Array): {noun: Noun, rest: Uint8Array} | null`, `stringToCord(s: string): bigint`, `cordToString(n: bigint): string`).

Apply the three Plan A review polish items while porting:
1. In `deframe`, construct the DataView with explicit bounds: `new DataView(buf.buffer, buf.byteOffset, buf.byteLength)`.
2. Add the wire-format comment above `frame`:
```ts
// Wire format: [0x00][length: uint32 LE][body: jam'd noun, LE bytes].
// The type byte is always 0 (lick newt convention); length excludes the 5-byte header.
```
3. Add above `rub`:
```ts
// Assumes input is a complete jam: a truncated bitstream would loop forever here
// (BigInt shifts past the end read as 0). deframe's length check guarantees
// completeness — never call cue on unframed/possibly-truncated input.
```

- [ ] **Step 4: Run → all pass.** Also `npm run typecheck` clean.

- [ ] **Step 5: Commit checkpoint** — suggest: `feat: typed jam/cue + newt framing in harness`

---

### Task 3: Envelope codec + validation (TDD)

**Files:** Create `harness/src/envelope.ts`, `harness/test/envelope.test.ts`.

- [ ] **Step 1: Write failing tests**

```ts
import test from 'node:test';
import assert from 'node:assert/strict';
import { decodeMessage, encodeEvent, type ShipRequest, type HarnessEvent } from '../src/envelope.js';
import { frame, stringToCord } from '../src/jamcue.js';

function shipFrame(env: object, mark = 'reins'): Uint8Array {
  return frame([stringToCord(mark), stringToCord(JSON.stringify(env))]);
}

test('decodes a start request', () => {
  const env = { v: 1, id: 'r1', kind: 'req', body: {
    action: 'start', sid: { controller: '~zod', key: '0v1' },
    agentId: 'echo', cwd: '/tmp', opts: '{}' } };
  const got = decodeMessage(shipFrame(env));
  assert.ok(got && !('error' in got));
  assert.equal(got.req.action, 'start');
  if (got.req.action === 'start') assert.equal(got.req.agentId, 'echo');
});

test('rejects wrong mark cord', () => {
  const got = decodeMessage(shipFrame({ v: 1, id: 'x', kind: 'req', body: { action: 'kill', sid: { controller: '~zod', key: '0v1' } } }, 'nope'));
  assert.deepEqual(got, { error: 'bad mark' });
});

test('rejects wrong envelope version', () => {
  const got = decodeMessage(shipFrame({ v: 2, id: 'x', kind: 'req', body: { action: 'kill', sid: { controller: '~zod', key: '0v1' } } }));
  assert.deepEqual(got, { error: 'unsupported version' });
});

test('rejects malformed bodies without throwing', () => {
  for (const body of [null, {}, { action: 'frobnicate' }, { action: 'send', sid: { controller: '~zod', key: '0v1' } }]) {
    const got = decodeMessage(shipFrame({ v: 1, id: 'x', kind: 'req', body }));
    assert.ok(got && 'error' in got, JSON.stringify(body));
  }
});

test('encodes an output event round-trippably', () => {
  const ev: HarnessEvent = { type: 'output', sid: { controller: '~zod', key: '0v1' }, content: '{"text":"hi"}' };
  const buf = encodeEvent('ev-1', ev);
  const got = decodeMessage(buf);
  // events are not reqs — decodeMessage returns {event} for kind:'event'
  assert.ok(got && 'event' in got && got.event.type === 'output');
});
```

- [ ] **Step 2: Run → fail.**

- [ ] **Step 3: Implement `envelope.ts`**

```ts
// v1 envelope codec for the reins lick protocol. Field names are PINNED by
// the Hoon side (desk/lib/reins.hoon) — change nothing here without changing
// the ship first.
import { jam, cue, frame, deframe, stringToCord, cordToString, type Noun } from './jamcue.js';

export interface Sid { controller: string; key: string }
export interface AgentDescriptor { id: string; type: string; name: string; meta: string }

export type ShipRequest =
  | { action: 'start'; sid: Sid; agentId: string; cwd: string; opts: string }
  | { action: 'send'; sid: Sid; text: string }
  | { action: 'permission'; sid: Sid; reqId: string; verdict: 'allow' | 'deny' }
  | { action: 'kill'; sid: Sid };

export type HarnessEvent =
  | { type: 'hello'; version: 1; drivers: string[]; agents: AgentDescriptor[]; live: Sid[] }
  | { type: 'inventory'; agents: AgentDescriptor[] }
  | { type: 'output'; sid: Sid; content: string }
  | { type: 'permission-request'; sid: Sid; reqId: string; tool: string; input: string }
  | { type: 'status'; sid: Sid; status: 'running' | 'done' | 'failed' | 'killed'; detail: string }
  | { type: 'error'; reqId: string; msg: string };

export type Decoded =
  | { id: string; req: ShipRequest }
  | { id: string; event: Record<string, unknown> }   // echoes/tests only; ship never sends events
  | { error: string };

const MARK = 'reins';

function isSid(x: unknown): x is Sid {
  return !!x && typeof x === 'object'
    && typeof (x as Sid).controller === 'string' && (x as Sid).controller.startsWith('~')
    && typeof (x as Sid).key === 'string' && (x as Sid).key.startsWith('0v');
}

function parseReq(body: unknown): ShipRequest | null {
  if (!body || typeof body !== 'object') return null;
  const b = body as Record<string, unknown>;
  if (!isSid(b.sid)) return null;
  switch (b.action) {
    case 'start':
      if (typeof b.agentId !== 'string') return null;
      return { action: 'start', sid: b.sid, agentId: b.agentId,
               cwd: typeof b.cwd === 'string' ? b.cwd : '',
               opts: typeof b.opts === 'string' ? b.opts : '{}' };
    case 'send':
      if (typeof b.text !== 'string') return null;
      return { action: 'send', sid: b.sid, text: b.text };
    case 'permission':
      if (typeof b.reqId !== 'string' || (b.verdict !== 'allow' && b.verdict !== 'deny')) return null;
      return { action: 'permission', sid: b.sid, reqId: b.reqId, verdict: b.verdict };
    case 'kill':
      return { action: 'kill', sid: b.sid };
    default:
      return null;
  }
}

export function decodeMessage(buf: Uint8Array): Decoded | null {
  const got = deframe(buf);
  if (!got) return null;
  const { noun } = got;
  if (typeof noun === 'bigint') return { error: 'atom message' };
  const [markNoun, envNoun] = noun;
  if (typeof markNoun !== 'bigint' || typeof envNoun !== 'bigint') return { error: 'bad cell shape' };
  if (cordToString(markNoun) !== MARK) return { error: 'bad mark' };
  let env: unknown;
  try { env = JSON.parse(cordToString(envNoun)); } catch { return { error: 'bad json' }; }
  if (!env || typeof env !== 'object') return { error: 'bad envelope' };
  const e = env as Record<string, unknown>;
  if (e.v !== 1) return { error: 'unsupported version' };
  if (typeof e.id !== 'string') return { error: 'missing id' };
  if (e.kind === 'event') return { id: e.id, event: (e.body ?? {}) as Record<string, unknown> };
  if (e.kind !== 'req') return { error: 'bad kind' };
  const req = parseReq(e.body);
  if (!req) return { error: 'bad request body' };
  return { id: e.id, req };
}

export function encodeEvent(id: string, event: HarnessEvent): Uint8Array {
  const env = JSON.stringify({ v: 1, id, kind: 'event', body: event });
  return frame([stringToCord(MARK), stringToCord(env)]);
}
```

- [ ] **Step 4: Run → pass; typecheck clean.**

- [ ] **Step 5: Commit checkpoint** — suggest: `feat: typed envelope codec with mark and version validation`

---

### Task 4: fake-ship test util + lick client (TDD)

**Files:** Create `harness/test/fake-ship.ts`, `harness/src/lick-client.ts`, `harness/test/lick-client.test.ts`.

- [ ] **Step 1: Write the fake ship** (test infrastructure — write directly, its correctness is proven by the tests that use it):

```ts
// fake-ship.ts — plays the SHIP side of the lick socket for tests.
import net from 'node:net';
import os from 'node:os';
import path from 'node:path';
import fs from 'node:fs';
import { EventEmitter } from 'node:events';
import { decodeMessage, type Decoded } from '../src/envelope.js';
import { frame, stringToCord } from '../src/jamcue.js';

export class FakeShip extends EventEmitter {
  readonly sockPath: string;
  private server: net.Server;
  private conn: net.Socket | null = null;
  private inbuf = new Uint8Array(0);
  readonly received: Decoded[] = [];

  constructor() {
    super();
    const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'reins-fake-'));
    this.sockPath = path.join(dir, 'reins.sock');
    this.server = net.createServer((sock) => {
      this.conn = sock;
      this.emit('connect');
      sock.on('data', (chunk) => {
        const merged = new Uint8Array(this.inbuf.length + chunk.length);
        merged.set(this.inbuf); merged.set(chunk, this.inbuf.length);
        this.inbuf = merged;
        for (;;) {
          // decodeMessage deframes one message; track rest manually
          const got = decodeOne(this.inbuf);
          if (!got) break;
          this.inbuf = got.rest;
          this.received.push(got.decoded!);
          this.emit('message', got.decoded);
        }
      });
      sock.on('close', () => { this.conn = null; this.emit('disconnect'); });
    });
  }
  listen(): Promise<void> { return new Promise(r => this.server.listen(this.sockPath, r)); }
  sendReq(id: string, body: object): void {
    const env = JSON.stringify({ v: 1, id, kind: 'req', body });
    this.conn!.write(frame([stringToCord('reins'), stringToCord(env)]));
  }
  dropConnection(): void { this.conn?.destroy(); }
  close(): Promise<void> { this.conn?.destroy(); return new Promise(r => this.server.close(() => r())); }
}

import { deframe } from '../src/jamcue.js';
function decodeOne(buf: Uint8Array): { decoded: Decoded | null; rest: Uint8Array } | null {
  const f = deframe(buf);
  if (!f) return null;
  // re-frame just the consumed part for decodeMessage: simpler — decode from the original buffer
  const consumed = buf.subarray(0, buf.length - f.rest.length);
  return { decoded: decodeMessage(consumed), rest: f.rest };
}
```

- [ ] **Step 2: Write failing lick-client tests** — `harness/test/lick-client.test.ts`:

```ts
import test from 'node:test';
import assert from 'node:assert/strict';
import { setTimeout as sleep } from 'node:timers/promises';
import { FakeShip } from './fake-ship.js';
import { LickClient } from '../src/lick-client.js';

test('connects, sends an event, receives a req', async () => {
  const ship = new FakeShip();
  await ship.listen();
  const client = new LickClient(ship.sockPath, { reconnectMs: 50 });
  const reqs: unknown[] = [];
  client.on('request', (id, req) => reqs.push({ id, req }));
  await client.start();
  await sleep(100);
  client.sendEvent({ type: 'inventory', agents: [] });
  ship.sendReq('r1', { action: 'kill', sid: { controller: '~zod', key: '0v1' } });
  await sleep(100);
  assert.equal(ship.received.length, 1);
  assert.ok('event' in ship.received[0]!);
  assert.equal(reqs.length, 1);
  await client.stop();
  await ship.close();
});

test('reconnects with backoff after the ship drops', async () => {
  const ship = new FakeShip();
  await ship.listen();
  const client = new LickClient(ship.sockPath, { reconnectMs: 50 });
  let connects = 0;
  client.on('connect', () => connects++);
  await client.start();
  await sleep(100);
  ship.dropConnection();
  await sleep(300);
  assert.ok(connects >= 2, `connected ${connects} times`);
  await client.stop();
  await ship.close();
});

test('survives a frame split across writes', async () => {
  const ship = new FakeShip();
  await ship.listen();
  const client = new LickClient(ship.sockPath, { reconnectMs: 50 });
  const reqs: unknown[] = [];
  client.on('request', (id, req) => reqs.push(req));
  await client.start();
  await sleep(100);
  // hand-split a frame: send first 3 bytes, then the rest
  const { frame, stringToCord } = await import('../src/jamcue.js');
  const env = JSON.stringify({ v: 1, id: 'r2', kind: 'req', body: { action: 'kill', sid: { controller: '~zod', key: '0v2' } } });
  const buf = frame([stringToCord('reins'), stringToCord(env)]);
  // access the raw socket via the ship's connection
  (ship as any).conn.write(buf.subarray(0, 3));
  await sleep(50);
  (ship as any).conn.write(buf.subarray(3));
  await sleep(100);
  assert.equal(reqs.length, 1);
  await client.stop();
  await ship.close();
});
```

- [ ] **Step 3: Run → fail.**

- [ ] **Step 4: Implement `lick-client.ts`**

```ts
// Maintains the connection to the ship's lick socket: framing, reassembly,
// reconnect with backoff. Emits: 'connect', 'disconnect',
// 'request' (id, ShipRequest), 'protocol-error' (msg).
import net from 'node:net';
import { EventEmitter } from 'node:events';
import { decodeMessage, encodeEvent, type HarnessEvent, type ShipRequest } from './envelope.js';
import { deframe } from './jamcue.js';

export class LickClient extends EventEmitter {
  private sock: net.Socket | null = null;
  private inbuf = new Uint8Array(0);
  private stopped = false;
  private evId = 0;
  private backoff: number;

  constructor(private sockPath: string, private opts: { reconnectMs?: number } = {}) {
    super();
    this.backoff = opts.reconnectMs ?? 1000;
  }

  start(): Promise<void> { this.stopped = false; this.connect(); return Promise.resolve(); }

  private connect(): void {
    if (this.stopped) return;
    const sock = net.connect(this.sockPath);
    this.sock = sock;
    sock.on('connect', () => { this.backoff = this.opts.reconnectMs ?? 1000; this.emit('connect'); });
    sock.on('data', (chunk) => this.onData(chunk));
    sock.on('error', () => { /* close fires next */ });
    sock.on('close', () => {
      this.sock = null;
      this.inbuf = new Uint8Array(0);
      this.emit('disconnect');
      if (!this.stopped) {
        const wait = this.backoff;
        this.backoff = Math.min(this.backoff * 2, 30_000);
        setTimeout(() => this.connect(), wait).unref();
      }
    });
  }

  private onData(chunk: Buffer): void {
    const merged = new Uint8Array(this.inbuf.length + chunk.length);
    merged.set(this.inbuf); merged.set(chunk, this.inbuf.length);
    this.inbuf = merged;
    for (;;) {
      const f = deframe(this.inbuf);
      if (!f) break;
      const consumed = this.inbuf.subarray(0, this.inbuf.length - f.rest.length);
      this.inbuf = f.rest;
      const got = decodeMessage(consumed);
      if (!got) continue;
      if ('error' in got) { this.emit('protocol-error', got.error); continue; }
      if ('req' in got) this.emit('request', got.id, got.req satisfies ShipRequest);
      // kind:'event' from the ship is unexpected — ignore
    }
  }

  sendEvent(event: HarnessEvent): void {
    if (!this.sock) return;   // disconnected: events are dropped; the ship resyncs via hello on reconnect
    this.sock.write(encodeEvent(`ev-${this.evId++}`, event));
  }

  get connected(): boolean { return this.sock !== null; }

  stop(): Promise<void> {
    this.stopped = true;
    this.sock?.destroy();
    return Promise.resolve();
  }
}
```

- [ ] **Step 5: Run → pass; typecheck clean.** If the split-frame test is flaky on timing, raise the sleeps — never delete the test.

- [ ] **Step 6: Commit checkpoint** — suggest: `feat: lick client with reconnect and frame reassembly`

---

### Task 5: Driver interface + echo driver (TDD)

**Files:** Create `harness/src/driver.ts`, `harness/src/drivers/echo.ts`, `harness/test/echo-driver.test.ts`.

- [ ] **Step 1: Write `driver.ts`** (interfaces — no test needed beyond typecheck):

```ts
import type { EventEmitter } from 'node:events';
import type { AgentDescriptor, Sid } from './envelope.js';

// Session events (driver → harness):
//   'output'             (content: string)            raw JSON content block
//   'permission-request' ({ reqId, tool, input })     input is raw JSON text
//   'status'             ({ status, detail })         running|done|failed|killed
//   exit semantics: after a terminal status (done/failed/killed) the session
//   emits nothing further and the harness drops it from the live map.
export interface DriverSession {
  send(text: string): void;
  answerPermission(reqId: string, verdict: 'allow' | 'deny'): void;
  kill(): void;
  readonly events: EventEmitter;
}

export interface Driver {
  readonly type: string;
  discover(): Promise<AgentDescriptor[]>;
  start(sid: Sid, agentId: string, cwd: string, opts: string): DriverSession;
}

export function sidKey(sid: Sid): string { return `${sid.controller}/${sid.key}`; }
```

- [ ] **Step 2: Failing echo-driver tests** — behavior must be IDENTICAL to `tools/fake-harness.mjs` (it's the cross-implementation reference):

```ts
import test from 'node:test';
import assert from 'node:assert/strict';
import { EchoDriver } from '../src/drivers/echo.js';

const sid = { controller: '~zod', key: '0v1' };

function collect(session: { events: { on(ev: string, fn: (...a: any[]) => void): unknown } }) {
  const out: Array<{ ev: string; payload: unknown }> = [];
  for (const ev of ['output', 'permission-request', 'status']) {
    session.events.on(ev, (payload: unknown) => out.push({ ev, payload }));
  }
  return out;
}

test('discover returns the echo descriptor', async () => {
  const agents = await new EchoDriver().discover();
  assert.deepEqual(agents, [{ id: 'echo', type: 'echo', name: 'Echo Agent', meta: '{}' }]);
});

test('start → running; send → echo output + turn done', async () => {
  const s = new EchoDriver().start(sid, 'echo', '/tmp', '{}');
  const got = collect(s);
  await Promise.resolve();
  s.send('hello there');
  await Promise.resolve();
  assert.deepEqual(got, [
    { ev: 'status', payload: { status: 'running', detail: '' } },
    { ev: 'output', payload: { content: JSON.stringify({ text: 'echo: hello there' }) } },
    { ev: 'status', payload: { status: 'running', detail: 'turn done' } },
  ]);
});

test('permit text → permission-request; answer → output', async () => {
  const s = new EchoDriver().start(sid, 'echo', '/tmp', '{}');
  const got = collect(s);
  await Promise.resolve();
  s.send('please permit this');
  await Promise.resolve();
  assert.deepEqual(got.at(-1), { ev: 'permission-request',
    payload: { reqId: 'perm-1', tool: 'dangerous-tool', input: '{"arg":1}' } });
  s.answerPermission('perm-1', 'allow');
  await Promise.resolve();
  assert.deepEqual(got.at(-1), { ev: 'output',
    payload: { content: JSON.stringify({ text: 'permission allow received' }) } });
});

test('kill → status killed', async () => {
  const s = new EchoDriver().start(sid, 'echo', '/tmp', '{}');
  const got = collect(s);
  s.kill();
  await Promise.resolve();
  assert.deepEqual(got.at(-1), { ev: 'status', payload: { status: 'killed', detail: '' } });
});
```

- [ ] **Step 3: Run → fail.**

- [ ] **Step 4: Implement `drivers/echo.ts`**

```ts
// Deterministic test agent — behavior mirrors tools/fake-harness.mjs exactly.
import { EventEmitter } from 'node:events';
import type { Driver, DriverSession } from '../driver.js';
import type { AgentDescriptor, Sid } from '../envelope.js';

class EchoSession implements DriverSession {
  readonly events = new EventEmitter();
  private permSeq = 1;

  constructor() {
    queueMicrotask(() => this.events.emit('status', { status: 'running', detail: '' }));
  }
  send(text: string): void {
    queueMicrotask(() => {
      if (text.includes('permit')) {
        this.events.emit('permission-request',
          { reqId: `perm-${this.permSeq++}`, tool: 'dangerous-tool', input: '{"arg":1}' });
      } else {
        this.events.emit('output', { content: JSON.stringify({ text: `echo: ${text}` }) });
        this.events.emit('status', { status: 'running', detail: 'turn done' });
      }
    });
  }
  answerPermission(_reqId: string, verdict: 'allow' | 'deny'): void {
    queueMicrotask(() =>
      this.events.emit('output', { content: JSON.stringify({ text: `permission ${verdict} received` }) }));
  }
  kill(): void {
    queueMicrotask(() => this.events.emit('status', { status: 'killed', detail: '' }));
  }
}

export class EchoDriver implements Driver {
  readonly type = 'echo';
  discover(): Promise<AgentDescriptor[]> {
    return Promise.resolve([{ id: 'echo', type: 'echo', name: 'Echo Agent', meta: '{}' }]);
  }
  start(_sid: Sid, _agentId: string, _cwd: string, _opts: string): DriverSession {
    return new EchoSession();
  }
}
```
Note one deliberate improvement over fake-harness: `perm-N` increments (fake-harness hardcoded `perm-1`); the first request is still `perm-1` so the e2e scripts stay valid.

- [ ] **Step 5: Run → pass; typecheck clean.**

- [ ] **Step 6: Commit checkpoint** — suggest: `feat: driver interface and echo driver`

---

### Task 6: Harness core (TDD)

**Files:** Create `harness/src/harness.ts`, `harness/test/harness.test.ts`.

- [ ] **Step 1: Failing tests** — full loop against FakeShip with the echo driver:

```ts
import test from 'node:test';
import assert from 'node:assert/strict';
import { setTimeout as sleep } from 'node:timers/promises';
import { FakeShip } from './fake-ship.js';
import { Harness } from '../src/harness.js';
import { EchoDriver } from '../src/drivers/echo.js';

const sid = { controller: '~zod', key: '0v9' };

async function setup() {
  const ship = new FakeShip();
  await ship.listen();
  const harness = new Harness(ship.sockPath, [new EchoDriver()], { reconnectMs: 50 });
  await harness.start();
  await sleep(150);
  return { ship, harness };
}
function events(ship: FakeShip): any[] {
  return ship.received.filter((m: any) => 'event' in m).map((m: any) => m.event);
}

test('sends hello with echo inventory on connect', async () => {
  const { ship, harness } = await setup();
  const hello = events(ship).find(e => e.type === 'hello');
  assert.ok(hello);
  assert.deepEqual(hello.drivers, ['echo']);
  assert.equal(hello.agents[0].id, 'echo');
  assert.deepEqual(hello.live, []);
  await harness.stop(); await ship.close();
});

test('start → status running; send → output; kill → killed and removed from live', async () => {
  const { ship, harness } = await setup();
  ship.sendReq('r1', { action: 'start', sid, agentId: 'echo', cwd: '/tmp', opts: '{}' });
  await sleep(100);
  ship.sendReq('r2', { action: 'send', sid, text: 'yo' });
  await sleep(100);
  const evs = events(ship);
  assert.ok(evs.some(e => e.type === 'status' && e.status === 'running' && e.sid.key === '0v9'));
  assert.ok(evs.some(e => e.type === 'output' && e.content.includes('echo: yo')));
  ship.sendReq('r3', { action: 'kill', sid });
  await sleep(100);
  assert.ok(events(ship).some(e => e.type === 'status' && e.status === 'killed'));
  assert.deepEqual(harness.liveSids(), []);
  await harness.stop(); await ship.close();
});

test('unknown agentId / unknown sid / duplicate start → error events', async () => {
  const { ship, harness } = await setup();
  ship.sendReq('rA', { action: 'start', sid, agentId: 'nope', cwd: '', opts: '{}' });
  ship.sendReq('rB', { action: 'send', sid: { controller: '~zod', key: '0v77' }, text: 'x' });
  await sleep(100);
  ship.sendReq('rC', { action: 'start', sid, agentId: 'nope', cwd: '', opts: '{}' });  // still unknown agent
  await sleep(100);
  const errs = events(ship).filter(e => e.type === 'error');
  assert.ok(errs.length >= 2);
  assert.ok(errs.some(e => e.reqId === 'rA'));
  assert.ok(errs.some(e => e.reqId === 'rB'));
  await harness.stop(); await ship.close();
});

test('hello after reconnect lists live sessions', async () => {
  const { ship, harness } = await setup();
  ship.sendReq('r1', { action: 'start', sid, agentId: 'echo', cwd: '/tmp', opts: '{}' });
  await sleep(100);
  ship.dropConnection();
  await sleep(300);                       // client reconnects
  const hellos = events(ship).filter(e => e.type === 'hello');
  assert.ok(hellos.length >= 2);
  assert.deepEqual(hellos.at(-1).live, [sid]);
  await harness.stop(); await ship.close();
});
```

- [ ] **Step 2: Run → fail.**

- [ ] **Step 3: Implement `harness.ts`**

```ts
// Core daemon: routes ship requests to driver sessions and driver events
// back to the ship. Driver-agnostic; protocol knowledge lives in envelope.ts.
import { LickClient } from './lick-client.js';
import { sidKey, type Driver, type DriverSession } from './driver.js';
import type { AgentDescriptor, HarnessEvent, ShipRequest, Sid } from './envelope.js';

interface Live { sid: Sid; session: DriverSession }

export class Harness {
  private client: LickClient;
  private sessions = new Map<string, Live>();
  private agentIndex = new Map<string, Driver>();   // agentId → driver
  private descriptors: AgentDescriptor[] = [];

  constructor(sockPath: string, private drivers: Driver[], opts: { reconnectMs?: number } = {}) {
    this.client = new LickClient(sockPath, opts);
    this.client.on('connect', () => void this.sendHello());
    this.client.on('request', (id: string, req: ShipRequest) => this.dispatch(id, req));
    this.client.on('protocol-error', (msg: string) => console.error(`[harness] protocol error: ${msg}`));
  }

  async start(): Promise<void> {
    this.descriptors = [];
    this.agentIndex.clear();
    for (const d of this.drivers) {
      for (const a of await d.discover()) {
        this.descriptors.push(a);
        this.agentIndex.set(a.id, d);
      }
    }
    await this.client.start();
  }

  liveSids(): Sid[] { return [...this.sessions.values()].map(l => l.sid); }

  private async sendHello(): Promise<void> {
    this.client.sendEvent({
      type: 'hello', version: 1,
      drivers: this.drivers.map(d => d.type),
      agents: this.descriptors,
      live: this.liveSids(),
    });
  }

  private error(reqId: string, msg: string): void {
    this.client.sendEvent({ type: 'error', reqId, msg });
  }

  private dispatch(id: string, req: ShipRequest): void {
    const key = sidKey(req.sid);
    switch (req.action) {
      case 'start': {
        if (this.sessions.has(key)) return this.error(id, `duplicate session ${key}`);
        const driver = this.agentIndex.get(req.agentId);
        if (!driver) return this.error(id, `unknown agent ${req.agentId}`);
        const session = driver.start(req.sid, req.agentId, req.cwd, req.opts);
        this.attach(req.sid, key, session);
        this.sessions.set(key, { sid: req.sid, session });
        return;
      }
      case 'send': {
        const live = this.sessions.get(key);
        if (!live) return this.error(id, `unknown session ${key}`);
        return live.session.send(req.text);
      }
      case 'permission': {
        const live = this.sessions.get(key);
        if (!live) return this.error(id, `unknown session ${key}`);
        return live.session.answerPermission(req.reqId, req.verdict);
      }
      case 'kill': {
        const live = this.sessions.get(key);
        if (!live) return this.error(id, `unknown session ${key}`);
        return live.session.kill();
      }
    }
  }

  private attach(sid: Sid, key: string, session: DriverSession): void {
    session.events.on('output', ({ content }: { content: string }) =>
      this.client.sendEvent({ type: 'output', sid, content }));
    session.events.on('permission-request',
      ({ reqId, tool, input }: { reqId: string; tool: string; input: string }) =>
        this.client.sendEvent({ type: 'permission-request', sid, reqId, tool, input }));
    session.events.on('status', ({ status, detail }: { status: HarnessEvent & { type: 'status' } extends never ? never : 'running' | 'done' | 'failed' | 'killed'; detail: string }) => {
      this.client.sendEvent({ type: 'status', sid, status, detail });
      if (status === 'done' || status === 'failed' || status === 'killed') this.sessions.delete(key);
    });
  }

  async stop(): Promise<void> {
    for (const { session } of this.sessions.values()) session.kill();
    await this.client.stop();
  }
}
```
(If the inline conditional type in `attach` is awkward, simplify the status payload type to `{ status: 'running' | 'done' | 'failed' | 'killed'; detail: string }` — that's the intent.)

- [ ] **Step 4: Run → all tests pass; typecheck clean.**

- [ ] **Step 5: Commit checkpoint** — suggest: `feat: harness core wiring drivers to the lick client`

---

### Task 7: Entry point + live verification on ~zod (echo driver)

**Files:** Create `harness/src/index.ts`. Verification against the real ship.

- [ ] **Step 1: Write `index.ts`**

```ts
// reins harness entry point. Config via env:
//   REINS_SOCKET  full socket path (wins), or
//   REINS_PIER    pier path → <pier>/.urb/dev/reins/reins.sock
//   REINS_DRIVERS comma list (default: echo,claude-code)
import { Harness } from './harness.js';
import { EchoDriver } from './drivers/echo.js';
import type { Driver } from './driver.js';

const sockPath = process.env.REINS_SOCKET
  ?? (process.env.REINS_PIER ? `${process.env.REINS_PIER}/.urb/dev/reins/reins.sock` : null);
if (!sockPath) { console.error('set REINS_SOCKET or REINS_PIER'); process.exit(1); }

const wanted = (process.env.REINS_DRIVERS ?? 'echo,claude-code').split(',').map(s => s.trim());
const drivers: Driver[] = [];
for (const name of wanted) {
  if (name === 'echo') drivers.push(new EchoDriver());
  else if (name === 'claude-code') {
    const { ClaudeCodeDriver } = await import('./drivers/claude-code.js');
    drivers.push(new ClaudeCodeDriver());
  } else console.error(`unknown driver ${name}, skipping`);
}

const harness = new Harness(sockPath, drivers);
await harness.start();
console.log(`reins harness up: socket=${sockPath} drivers=${wanted.join(',')}`);

for (const sig of ['SIGINT', 'SIGTERM'] as const) {
  process.on(sig, () => { void harness.stop().then(() => process.exit(0)); });
}
```
Until Task 8 exists, `claude-code` in the default list would crash the import — for THIS task run with `REINS_DRIVERS=echo`.

- [ ] **Step 2: Live check against ~zod**

```bash
cd harness
REINS_PIER=/home/sneagan/software/zod REINS_DRIVERS=echo npm start > /tmp/harness7.log 2>&1 & echo $!
```
After 3s: log shows `reins harness up`; ~zod dojo (`tmux send-keys -t 0:2.0 -- ':reins +dbug %state' Enter`, capture) shows `harness=%up` and the echo agent in inventory. Then a full local session via dojo (fresh sid `0v41`): start/send/scry-log exactly as Plan A Task 9 step 5 — output `echo: …` must appear. Kill the harness process → `harness=%down`. Confirm process dead.

- [ ] **Step 3: Commit checkpoint** — suggest: `feat: harness entry point with env config`

---

### Task 8: claude-code driver

**Files:** Create `harness/src/drivers/claude-code.ts`. Modify nothing else.

- [ ] **Step 1: VERIFY THE SDK SURFACE (mandatory, before any code).**

Read the installed type definitions:
```bash
ls harness/node_modules/@anthropic-ai/claude-agent-sdk/
# then read the .d.ts entry points (sdk.d.ts / index.d.ts / types.d.ts)
```
Confirm (and correct the Step 2 code against what you find — report every correction):
1. The `query()` function signature: `query({ prompt, options })` where `prompt` can be an `AsyncIterable<SDKUserMessage>` (streaming input mode) and the return is an `AsyncGenerator<SDKMessage>` (likely with extra methods like `interrupt()`).
2. The `Options` fields: `cwd`, `canUseTool`, `abortController` (or `signal`), `permissionMode`, `model`, `resume`, `pathToClaudeCodeExecutable`, `maxTurns` — exact names.
3. `CanUseTool` callback signature and the `PermissionResult` shape (`{ behavior: 'allow', updatedInput }` / `{ behavior: 'deny', message }`).
4. `SDKMessage` variants: `system` (subtype `init`, carries `session_id`), `assistant` (carries `message.content` array of Anthropic content blocks), `result` (subtypes like `success` / `error_*`), `user`, and the `SDKUserMessage` shape needed for the input iterable.
5. Whether `permissionMode: 'default'` routes tool calls through `canUseTool`, and which tools bypass it (read-only tools may be pre-allowed).

- [ ] **Step 2: Implement the driver** (canonical-intent code — adjust mechanically to the verified surface):

```ts
// Claude Code driver: drives a Claude Code session via the Claude Agent SDK.
// The SDK spawns the locally-installed/authenticated `claude` — no API key
// is handled here.
import { EventEmitter } from 'node:events';
import { query, type SDKUserMessage, type PermissionResult } from '@anthropic-ai/claude-agent-sdk';
import type { Driver, DriverSession } from '../driver.js';
import type { AgentDescriptor, Sid } from '../envelope.js';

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
  private pendingPerms = new Map<string, { resolve: (r: PermissionResult) => void; timer: NodeJS.Timeout }>();
  private permSeq = 0;
  private killed = false;

  constructor(cwd: string, opts: string) {
    let parsed: Record<string, unknown> = {};
    try { parsed = JSON.parse(opts); } catch { /* opts optional */ }
    void this.run(cwd, parsed);
  }

  private async run(cwd: string, opts: Record<string, unknown>): Promise<void> {
    try {
      const response = query({
        prompt: this.input,
        options: {
          cwd: cwd || process.cwd(),
          abortController: this.abort,
          permissionMode: 'default',
          ...(typeof opts.model === 'string' ? { model: opts.model } : {}),
          canUseTool: (toolName: string, input: Record<string, unknown>) =>
            this.requestPermission(toolName, input),
        },
      });
      this.events.emit('status', { status: 'running', detail: '' });
      for await (const message of response) {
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
      if (!this.killed) this.events.emit('status', { status: 'done', detail: '' });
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
      this.pendingPerms.set(reqId, { resolve: (r) => { clearTimeout(timer); resolve(r); }, timer });
      this.events.emit('permission-request',
        { reqId, tool: toolName, input: JSON.stringify(input) });
    });
  }

  send(text: string): void {
    this.input.push({
      type: 'user',
      message: { role: 'user', content: [{ type: 'text', text }] },
      parent_tool_use_id: null,
      session_id: '',
    } as SDKUserMessage);
  }

  answerPermission(reqId: string, verdict: 'allow' | 'deny'): void {
    const pending = this.pendingPerms.get(reqId);
    if (!pending) return;
    this.pendingPerms.delete(reqId);
    pending.resolve(verdict === 'allow'
      ? { behavior: 'allow', updatedInput: undefined as never }   // verify exact allow shape in .d.ts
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
  discover(): Promise<AgentDescriptor[]> {
    return Promise.resolve([
      { id: 'claude-code', type: 'claude-code', name: 'Claude Code', meta: '{}' },
    ]);
  }
  start(_sid: Sid, _agentId: string, cwd: string, opts: string): DriverSession {
    return new ClaudeCodeSession(cwd, opts);
  }
}
```
Known spots needing .d.ts confirmation (marked above): the allow-result's `updatedInput` requirement, `SDKUserMessage`'s required fields, whether `result` messages exist per-turn in streaming-input mode, and abort semantics (does abort throw `AbortError` out of the generator?). Adjust and report.

- [ ] **Step 3: Typecheck + unit smoke.** `npm run typecheck` clean. No unit test drives a real Claude session (token cost, nondeterminism) — the driver's first execution is the live check below.

- [ ] **Step 4: Single-machine live check on ~zod.**

```bash
mkdir -p /tmp/reins-cc-test && cd harness
REINS_PIER=/home/sneagan/software/zod npm start > /tmp/harness8.log 2>&1 & echo $!
```
Dojo (~zod, fresh sid `0v51`):
1. `:reins &reins-do [~zod [%start-session [~zod 0v51] %claude-code '/tmp/reins-cc-test' '{}']]` → within ~10s the log scry shows `status running`.
2. `:reins &reins-do [~zod [%send-turn [~zod 0v51] 'Create a file named hello.txt containing exactly: hi from reins']]` → wait; scry the session log repeatedly (`/=reins=/session/~zod/0v51/log/0/json`). Expect: output events (text and/or toolUse), a `permission-request` for the Write/file tool (capture its reqId and tool name!), then nothing further (waiting on us).
3. `:reins &reins-do [~zod [%answer-permission [~zod 0v51] '<reqId>' %allow]]` → log gains more output and a `running 'turn done'` status; `cat /tmp/reins-cc-test/hello.txt` → `hi from reins`.
4. `:reins &reins-do [~zod [%end-session [~zod 0v51]]]` → status killed.
If the permission request never arrives (tool pre-allowed by local settings), report which tool ran without asking and test the deny path with a different tool (e.g. a Bash command) before proceeding — the relay itself must be exercised.
Kill the harness; confirm dead.

- [ ] **Step 5: Commit checkpoint** — suggest: `feat: claude-code driver via the Claude Agent SDK`

---

### Task 9: Cross-ship e2e — controller ~zod, host ~tyr, real Claude Code

**Files:** none (verification; small fixes allowed and reported).

- [ ] **Step 1:** Start the harness against ~tyr: `mkdir -p /tmp/reins-e2e && cd harness && REINS_PIER=/home/sneagan/software/tyr npm start > /tmp/harness9.log 2>&1 & echo $!`. ~tyr already allows ~zod and ~zod watches ~tyr (Plan A). Verify from ~zod: `+dbug %state` devices shows ~tyr `harness=%up`, and the inventory now lists BOTH echo and claude-code agents (scry ~zod's mirror of /inventory isn't stored — check ~tyr directly: pane 0:8.0 `.^(json %gx /=reins=/inventory/json)`).
- [ ] **Step 2:** Echo session cross-ship (sid `0v61`, agent %echo) — start/send/kill from ~zod dojo; mirrored log on ~zod shows the echo round-trip. (Regression of Plan A e2e against the REAL harness.)
- [ ] **Step 3:** Claude Code session cross-ship (sid `0v62`, agent %claude-code, cwd '/tmp/reins-e2e'): from ~zod, start → send the hello.txt prompt → watch ~zod's mirrored log for the permission-request → answer %allow from ~zod → verify `/tmp/reins-e2e/hello.txt` exists with the right content and the mirrored log shows the completion output. **This is the v1 demo: commanding Claude Code on another ship's machine over ames with a permission round-trip.**
- [ ] **Step 4:** Failure regression: kill the harness → ~zod sees ~tyr harness=%down + session orphaned; restart harness → reconcile (failed 'lost on harness restart' — note: Claude Code process dies with the harness; that's correct v1 behavior since live re-attach isn't implemented driver-side, the hello must NOT list the dead session).
- [ ] **Step 5:** Cleanup: kill harness + any stray `claude` processes spawned by it (`pgrep -f claude-agent` etc. — but NEVER kill the user's own claude/tmux sessions; match only children of the harness or processes cwd'd to /tmp/reins-e2e; if in doubt list them and leave them, reporting pids). Update lattice memory `project/reins/impl-status` (re-save with Plan B status).
- [ ] **Step 6:** Commit checkpoint — suggest: `test: cross-ship e2e with real Claude Code session`

---

### Task 10: systemd unit + README

**Files:** Create `harness/systemd/reins-harness.service`, `harness/README.md`.

- [ ] **Step 1:** `harness/systemd/reins-harness.service` (a TEMPLATE the user installs per machine — do NOT install or enable it on this machine):

```ini
[Unit]
Description=reins harness — bridges the local %reins urbit agent to local AI agents
After=default.target

[Service]
# Adjust paths per machine.
Environment=REINS_PIER=%h/piers/zod
Environment=REINS_DRIVERS=echo,claude-code
WorkingDirectory=%h/software/personal/reins/harness
ExecStart=/usr/bin/env npm start
Restart=always
RestartSec=5

[Install]
WantedBy=default.target
```

- [ ] **Step 2:** `harness/README.md` — short: what it is, env vars, `npm test` / `npm start`, systemd install steps (`cp` to `~/.config/systemd/user/`, edit paths, `systemctl --user enable --now reins-harness`), pointer to the spec, and the note that the claude-code driver uses the machine's existing Claude Code login.

- [ ] **Step 3:** Full suite once more: `npm test` + `npm run typecheck` green.

- [ ] **Step 4:** Commit checkpoint — suggest: `feat: systemd unit template and harness README`

---

## Self-review (done at plan-writing time)

- **Spec coverage (Plan B scope):** driver interface + echo + claude-code (T5, T8), lick connect/backoff (T4), hello/inventory/live + reconcile source-of-truth (T6), permission relay with 10-min timeout (T8), error events with pinned `{reqId,msg}` (T3, T6), envelope v + mark validation (T3 — closes the Plan A review items), systemd unit (T10), e2e incl. the v1 demo (T9). Deferred (per spec non-goals): ollama/http-daemon drivers, session re-attach across harness restarts for live processes (echo/claude-code sessions die with the daemon — reconcile handles it).
- **Type consistency:** `Sid`/`AgentDescriptor`/`HarnessEvent`/`ShipRequest` defined once in envelope.ts and imported everywhere; `sidKey` defined in driver.ts and used in harness.ts; event payload shapes in echo tests match harness `attach` expectations and fake-harness reference.
- **Risks for the executor:** the Agent SDK surface (T8 Step 1 exists precisely for this — verify, correct, report); `node --import tsx --test` glob behavior (if `test/` dir form fails, list files explicitly); EventEmitter microtask timing in tests (use the `await Promise.resolve()` pattern shown; bump to `setImmediate` if flaky); Claude Code's local permission settings may auto-allow some tools (T8 Step 4 covers it).
