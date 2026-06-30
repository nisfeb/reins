# reins — design

2026-06-10

A unified interface for commanding AI agents (coding CLIs, long-running agent
daemons, local LLM servers) running on multiple machines, built on Urbit.
Every machine runs an Urbit ship with the same Gall agent; ships relay
commands over ames; each ship reaches its machine's local AI agents through a
host-side harness daemon connected via the Lick vane. A native Kotlin Compose
client is the human interface.

We are not developing AI agents — only commanding existing ones.

## Requirements

- Select a device (machine in the cluster) and an agent on that device, then
  converse with it from wherever the user currently is.
- **Conversational interactivity**: multi-turn sessions — send a message,
  receive output as it arrives, reply, answer permission prompts. Not full
  terminal fidelity (no TTY mirroring); not fire-and-forget either.
- **Heterogeneous agents** behind one abstraction: Claude Code / coding CLIs
  (v1), long-running agent daemons and local LLM servers (post-v1; the driver
  interface must accommodate them).
- **Cluster identity**: each machine runs any ship (planet, moon, comet);
  trust is an explicit per-ship allowlist, not sponsorship.
- **Primary UI**: native client (Kotlin Compose Multiplatform, talon/lattice
  lineage) speaking to a ship over Eyre.
- v1 success scenario: from the client attached to machine A's ship, pick
  machine B, start a Claude Code session in a chosen directory, converse
  turn-by-turn, answer a permission prompt, see the result.

### Non-goals (v1)

- ollama and http-daemon drivers (interface accommodates them, nothing more).
- Session sharing between humans; multi-user.
- File transfer, TTY access.
- Remote provisioning (installing ships/harnesses on machines).

## Topology

Every machine in the cluster runs the same two components, plus the client
wherever the human is:

```
┌─ machine ────────────────────────────────────────────┐
│  urbit ship (%reins gall agent)                       │
│      │ lick socket: <pier>/.urb/dev/reins/reins.sock  │
│  harness daemon (Node/TS, systemd user service)       │
│      ├─ driver: claude-code (Agent SDK)               │
│      ├─ driver: echo (test)                           │
│      └─ drivers: http-daemon, ollama (post-v1)        │
└───────────────────────────────────────────────────────┘
```

Every `%reins` instance is symmetric: each acts as **controller** (serves the
client, fans commands out over ames) and **host** (relays to its local
harness). There is no hub ship. Call flow:

```
client → Eyre → ship A → ames → ship B → lick → harness B → claude-code
```

Events flow back along the same path as subscription facts.

Rationale for the daemon: Urbit cannot spawn processes. Lick only opens a
unix socket and waits; the harness connects inbound and owns everything
process-shaped. Lick was chosen over an Eyre/HTTP bridge because the security
boundary is the pier's filesystem permissions — the daemon holds **no ship
credentials** (`+code`, cookies), which matters for a component that executes
code on the machine. Driving agents directly from the ship (Iris) was
rejected: nothing on the ship can spawn a CLI process.

## Division of responsibility

- **Hoon (`%reins`)**: routing, auth, session bookkeeping, subscription
  fan-out. Knows nothing about specific agent types; agents are opaque
  descriptors reported by the harness.
- **Harness (TS)**: process management, driver registry, agent discovery,
  permission hook. Knows nothing about Urbit beyond the lick envelope.
- **Client (Kotlin)**: pure consumer of the ship's JSON API. Sees one ship
  that knows about many devices; no cluster or transport knowledge.

## Protocol layers

### 1. Client ↔ ship (Eyre, JSON)

Talon-style Eyre channel: pokes in, SSE facts out, scries for reads. The
JSON API mirrors the cluster protocol one-to-one (devices, agents, sessions).
Authenticated Eyre session (ship login); no unauthenticated surface.

### 2. Ship ↔ ship (ames)

One shared structure file `sur/reins.hoon` defines the cluster protocol.

Pokes, controller → host (`%reins-command`):

| action | payload |
|---|---|
| `%start-session` | `sid`, `agent-id`, `cwd`, `opts` (map) |
| `%send-turn` | `sid`, `text` |
| `%answer-permission` | `sid`, `req-id`, verdict (`%allow`/`%deny`) |
| `%end-session` | `sid` |

Subscription paths on the host:

- `/inventory` — agent descriptors + harness up/down. Facts on change;
  initial state on watch.
- `/session/<sid>` — session events: output, permission requests, status
  changes. Each fact carries a per-session sequence number.

Auth: every poke and watch requires `src.bowl` ∈ allowlist ∪ `our`.
The allowlist is `(set ship)` in agent state, managed only by local pokes
(`src.bowl = our.bowl`, via client or dojo). A removed ship's subscriptions
are kicked.

Session ids: `sid = [controller=ship key=@uv]`, minted by the controller —
unique cluster-wide without coordination. The **host ship owns authoritative
session state**; controllers hold a mirror via subscription.

Ordering/delivery: ames gives ordered, exactly-once pokes per flow; facts
carry sequence numbers so the client can detect gaps after a reconnect and
re-fetch via scry.

Host-side scries (also exposed through Eyre as JSON):

- `/x/inventory` — current agent descriptors + harness status.
- `/x/sessions` — live + recent sessions.
- `/x/session/<sid>/log/<from>` — event log from sequence number `from`.

### 3. Ship ↔ harness (lick)

Socket `reins.sock`, `%spin`'d by `%reins` in `on-init` (re-spun in
`on-load`). Envelope: every message is a single noun — a cord holding JSON:

```json
{"v": 1, "id": "<uuid>", "kind": "req" | "event", "body": {…}}
```

Daemon-side noun handling collapses to cue → atom → utf8 → `JSON.parse`
(and the reverse with jam). The envelope is versioned; unknown versions are
rejected with an error event, never crash either side. On the Hoon side all
envelope parsing is wrapped in `+mule` — foreign input nacks, never bumps the
agent.

Requests, ship → harness (`kind: req`, `body.action`):

| action | body |
|---|---|
| `start` | `sid`, `agentId`, `cwd`, `opts` |
| `send` | `sid`, `text` |
| `permission` | `sid`, `reqId`, `verdict` |
| `kill` | `sid` |

Events, harness → ship (`kind: event`, `body.type`):

| type | body |
|---|---|
| `hello` | harness version, driver list, agent descriptors, live `sid`s |
| `inventory` | updated agent descriptors |
| `output` | `sid`, turn content block (assistant text / tool-use summary) |
| `permission-request` | `sid`, `reqId`, `tool`, `input` |
| `status` | `sid`, `running`/`done`/`failed`/`killed` (+ detail) |
| `error` | `id` of offending req (if any), message |

Agent descriptors are opaque to Hoon: `{id, type, name, meta}`.

### 4. Harness ↔ agent (drivers)

The harness is Node/TypeScript (Claude Agent SDK is TS-native;
urbit-mcp-server is the in-house precedent). Driver interface:

```ts
interface Driver {
  type: string;                          // "claude-code", "echo", …
  discover(): Promise<AgentDescriptor[]>;
  start(sid, agentId, cwd, opts): Session;
}
interface Session {
  send(text): void;
  answerPermission(reqId, verdict): void;
  kill(): void;
  events: EventEmitter;  // output | permission-request | status
}
```

- **claude-code driver**: Agent SDK sessions. `canUseTool` hook → emits
  `permission-request`, returns a promise resolved by `answerPermission`.
  Streamed SDK messages are coalesced into discrete output events (message
  blocks, tool-use summaries) — conversational granularity, not token-level.
- **echo driver**: deterministic test agent — echoes turns, emits one
  permission request on a magic input. Zero tokens; used by all e2e tests.

The harness runs as a systemd user service, connects to the lick socket,
retries with backoff while the ship is down.

## Session lifecycle

1. **Start**: client poke → controller **subscribes to
   `/session/<sid>` on the host first, then pokes** `%start-session`
   (subscribe-then-poke; no missed events). Host forwards to harness; driver
   spawns the agent; `status running` flows back.
2. **Turns**: `%send-turn` rides the same path down; output events ride
   facts back up. Sequence numbers per session.
3. **Permission relay**: SDK hook fires → `permission-request` event → fact
   → client dialog → `%answer-permission` rides back down → hook resolves.
   The pending SDK call simply waits; the harness applies a timeout
   (configurable, default 10 min) after which it denies and logs to the
   session.
4. **End**: explicit `%end-session`, agent completion, or failure. The host
   retains the session record (event log) until pruned; recent sessions are
   scryable.

## Failure handling

- **Harness disconnect**: Lick delivers `%soak [%disconnect ~]`. Host marks
  itself degraded, emits `status orphaned` for live sessions, updates
  `/inventory`. On reconnect the harness's `hello` lists live processes and
  the host **reconciles — the daemon is the source of truth for what is
  actually running**: surviving sessions re-attach, the rest are marked dead.
- **`%spit` with nothing connected**: Lick returns `%soak [%error
  'not connected']` — immediate clean failure on the poke path, no hang.
- **Host ship unreachable**: ames never times out on its own. The controller
  pairs each cross-ship request with a behn timer (default 30 s); expiry →
  `%device-unreachable` fact to the client. Subscription kicks/nacks mark the
  device offline. Liveness probing (lightweight ping poke) runs only while a
  client is actively watching the device list.
- **Bad input**: unknown `sid`, malformed envelope, unauthorized `src` —
  poke nack with a tank; agent never crashes on foreign input.
- **Client reconnect**: scry the session log from the last seen sequence
  number; re-subscribe.

## Agent state (`%reins`, state-0)

```hoon
+$  state-0
  $:  %0
      allow=(set ship)                       :: cluster allowlist
      :: host side
      harness=?(%up %down)
      inventory=(list agent-desc)            :: from harness hello/inventory
      hosted=(map sid session)               :: authoritative sessions
      :: controller side
      devices=(map ship device)              :: watched peers, status
      mirrored=(map sid session)             :: subscribed session mirrors
      pending=(map @uv [=ship deadline=@da]) :: behn-timed requests
  ==
```

`session` holds agent-id, cwd, status, and the ordered event log
(`(list [seq=@ud event])`). Logs are pruned by count (keep last N sessions,
configurable; default 50).

## Client (Kotlin Compose Multiplatform)

Reuses talon/lattice patterns: OkHttp + SSE Eyre channel client,
kotlinx-serialization, MockWebServer tests, kover gate. Screens:

1. **Devices** — cluster ships, reachability, harness status.
2. **Agents** — descriptors on the selected device.
3. **Session** — chat-style turn view (text + tool-use summaries),
   permission dialogs, session start form (cwd, options), recent sessions.

Ship connection is configurable (URL + login), normally the ship on the
machine the user is sitting at.

## Implementation notes (Plan A as built)

Deltas between this spec and the implemented `%reins` agent, recorded after
the cross-ship e2e passed:

- **Marks must use mold-style noun grabs** (`++ noun do:reins`). Gate-style
  grabs (`|=(n=* ;;(type n))`) crash clay's dais vale path, silently killing
  every cross-ship fact and poke while local use works.
- The agent uses a two-core layout (`=<` agent door over a helper door
  returning `(quip card _state)`) — `agent:gall` cores cannot carry extra
  arms.
- `pending` is keyed by a unique `(sham eny now key)` @uv per request (the
  sid-key scheme collided under concurrent commands); poke-acks rest the
  behn timer.
- `session` records gained `host`, `created`, `finished=(unit @da)`, and a
  newest-first log with `next-seq`.
- `/session/<controller>/<key>` watches replay the full existing log as
  initial facts; `mirror-event` skips replayed seqs and slogs on gaps
  (closes the subscribe/poke cross-flow race).
- Envelope parsing uses total unit-returning decoders rather than `+mule`
  (equivalent safety); unsupported envelope versions are logged and dropped,
  not answered with an error event.
- Device unreachability surfaces as a `%status %unreachable` session event
  plus a devices-map update (no separate `%device-unreachable` fact); a
  `%watch-device` admin action subscribes to a host's `/inventory`.
- **Deferred from v1** (in addition to the listed non-goals): session log
  pruning, and the liveness ping while watching the device list (today
  reachability comes from subscription kicks/nacks and per-request
  timeouts).
- **For Plan B (the real daemon):** harness `error` events are parsed as
  `{reqId, msg}` — this is the one envelope path with no reference
  implementation yet; pin it. The daemon must validate envelope `v` and
  should check the mark cord before parsing.

## Task Manager (state-2)

Added after Plan A: a synced action-item list layered on the same
host/controller/mirror split as sessions.

**Model.** One designated **task-host** ship owns the canonical `tasks` map;
every authorized ship subscribes to its `/tasks` feed and routes mutations to
it as `allow`-gated pokes. The task-host also runs a periodic **behn loop**
that, each global **tick** interval, prompts every open task's assignee in one
persistent reins session — `start-session` + `send-turn(item)` on the first due
tick, `send-turn` nudges thereafter — until the user marks the task done (which
`end-session`s it). Single authority, no multi-master merge; if the task-host
is down the list is unreachable and the loop is stopped (v1: pick an always-on
device, no failover).

**Assignee** = `[device=ship agent=@ta model=@t]` — maps a task straight onto a
session: `device` is the session host, `agent` the agent-id, `model` rides the
session `opts`. A remote assignee is driven over the same ames path as a
client-started session; an unreachable one surfaces via the existing
`%status %unreachable` event, no crash.

**State delta.** state-1 added `task-host=(unit ship)`, `tick=(unit @dr)`,
`tasks=(map task-id task)`; **state-2** added `tick-timer=(unit @da)` — the
deadline of the single outstanding `/tick` behn timer, tracked so `arm-tick`
can `%rest` the prior wait before issuing a new one (behn keys timers by
`[date duct]`, so exact cancellation needs the date). Exactly one live `/tick`
timer at a time; every arming path (`%set-tick` / `%set-task-host`, on-load,
each wake) funnels through `arm-tick`.

**Shapes (`sur`).** `task-id=@uv`, `assignee`, `task-status=?(%open %done
%cancelled)`, `task`, `task-do` (`%add` / `%set-status` / `%delete`),
`task-update` (`%snapshot` / `%removed`); `admin` gained `%set-task-host` and
`%set-tick`.

**Marks.** `reins-task-do` (json-in self poke + noun, like `do`), `reins-task`
(noun-only ames poke carrying `task-do`, allow-gated, like `command`),
`reins-task-update` (json-out fact, like `update`); `reins-admin` extended. All
**mold-style noun grabs** (the Plan-A clay/dais lesson).

**Routing.** `route-task-do` (controller): a self-poke applies locally if we
are the host, else forwards a `reins-task` poke to the host. `handle-task-do`
(host): mutate `tasks`, `emit-task` a fact on `/tasks`; a finished task with a
bound session is `end-session`ed. `mirror-task` (controller): apply a remote
snapshot/removed to the local mirror + re-fact to local `/tasks` watchers.
`on-watch /tasks` replays every current task as a snapshot.

**Scries / paths.** `/x/tasks` (JSON array of all tasks), `/x/task-host`
(`{host, tick}`); subscription `/tasks` carries `reins-task-update` facts.

**Loop hardening (Task 6).** The `[%tick ~]` wake skips a due task whose
`assignee.device` is the local ship while `harness=%down`: driving it would hit
`handle-command`'s `~| %harness-down !!`, rolling back the whole wake (state +
re-arm) and consuming the already-fired timer — the loop would die silently
forever. The skip leaves the task `%open` (retried next tick); other due tasks
still run and the wake always re-arms. (`ponytail:` — only the
local-harness-down crash is isolated; broader per-task failure isolation can
come later if other crash sources appear.) Verified by `tests/app/reins.hoon`:
the wake survives + skips when `harness=%down`, drives the same task when
`%up`, and always re-arms — and the down case crashes without the guard.

## Testing

- **Hoon**: unit tests for envelope encode/decode and session state
  transitions (`tests/lib`), plus agent tests for the task loop
  (`tests/app`, via `lib/test-agent`) covering the harness-down skip / re-arm
  and the harness-up drive. Cluster protocol exercised on the existing
  ~zod/~tyr fakenet pair via the urbit MCP tooling — a real 2-ship ames
  cluster; all development on fakes, never on production ships.
- **Task loop e2e**: a gated single-ship `LiveE2eTest.taskLoopEcho` drives the
  full task stack (loop → handle-command → lick → echo harness → events →
  teardown) minus the ames hop; the two-ship task mirror is a manual procedure
  (a second ship needs reins installed — `~zod` has no reins desk in this
  toolchain), the same subscribe/replay/fact-over-ames path Plan A validated.
- **Harness**: TS unit tests against a fake lick server (a unix socket
  speaking the ship side of the envelope); driver tests against the echo
  driver; jam/cue round-trip property tests.
- **Client**: MockWebServer tests per house convention.
- **Acceptance** (the v1 demo): ~zod controller + ~tyr host, echo driver
  end-to-end first, then real Claude Code on two physical machines.
