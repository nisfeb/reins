# reins: task completion feedback

**Date:** 2026-07-10
**Status:** built — all tests green incl. live e2e (2026-07-10)
**Problem:** the task loop can start agent work but cannot observe it. A task
that finished on the first prompt gets re-sent the same instruction every tick
forever — re-doing work, burning tokens — until a human marks it done. The
harness protocol has no task awareness at all; the agent doesn't know it's
driving a task or how to report back.

## Design

### The contract: a completion token in agent output

The assignee signals completion by writing the exact token
**`%%reins-task-done%%`** in its output. The task-host watches the bound
session's `%output` events for it and flips the task to `%done` through the
existing mutation path.

Why a token and not a tool/protocol change:

- **Zero harness/driver surface.** Works with every driver today (including
  `echo`, which makes the e2e deterministic). An MCP tool or a `%task-report`
  harness command is the upgrade path if the token's ceiling bites.
- **The host already sees every output event** of loop-driven sessions — it is
  the session's controller. Local assignee: events arrive over lick
  (`handle-harness %output`). Remote assignee: events arrive as `%reins-update`
  facts on the host's mirror (`mirror-event`). One helper hooked at those two
  choke points covers everything.

**Known ceiling (accepted for v1):** detection is a substring match, so an
agent that *echoes* the instruction ("I will output %%reins-task-done%% when
finished") completes the task prematurely. The prompt wording below minimizes
this; a structured tool call is the fix if it happens in practice. `echo`
driver trivially triggers it — which the e2e exploits as a feature.

### Prompt wrapping

`prompt-task` stops sending the bare item. Two shapes:

- **First prompt** (session mint):
  `"<item>\n\nThis is reins task <id> (project: <project>). When the task is
  fully complete — and only then — output the exact token %%reins-task-done%%
  on its own line. Never write that token in any other context."`
- **Nudge** (bound live session, still `%open`):
  `"Status check on reins task <id>: if the work is complete, output
  %%reins-task-done%%. Otherwise continue working on: <item>"`

The nudge no longer re-issues the full instruction cold — the session already
has context; re-sending the bare item is what caused from-scratch re-work.

### Detection: `check-task-done`

```
++  check-task-done
  |=  [s=sid:reins e=event:reins]
  ^-  (quip card _state)
```

- Guard: we are the task-host (`task-host == our`). The assignee ship also
  sees these events for its own hosted sessions and mirrors the task list, but
  it must NOT act — mutations belong to the host (the host's mirror of a
  remote session receives the same output as a fact, so host-side coverage is
  complete).
- Guard: `?=(%output -.e)` and the token appears in `content.e` (substring —
  claude-code output events are JSON blobs, line-anchoring is unreliable).
- Find a task with `status=%open` and `session == `s`` (there is at most one:
  sids are minted per task). None → no-op.
- Act by **reusing** `(handle-task-do our.bowl [%set-status id %done])` —
  teardown, unbind, and the `%snapshot` fact are already implemented and
  regression-tested there. After it runs the session is unbound, so a repeated
  token is inherently a no-op (guarded again by `status=%open`).

Hooks:
- `handle-harness` `%output` arm: after `emit-event`, run `check-task-done`.
- `mirror-event`: after applying the update, run `check-task-done` with
  `event.upd`.

### What does NOT change

- **sur/marks:** no new types, no new statuses. (A `%blocked` signal is a
  natural follow-on with the retry-policy work, not this change.)
- **Client:** nothing. The status flip arrives as the existing `%snapshot`
  fact; the UI already renders `done` and hides the open-task buttons.
- **Harness:** nothing.

## Tasks

- [x] **Task 1 — lib: token + prompt builders.**
  `++done-token` constant; `++task-first-prompt` and `++task-nudge` builders
  (task → @t). Unit tests: both contain the item/token; nudge contains the id.
- [x] **Task 2 — app: detector + hooks.**
  `check-task-done` helper (host-guarded, `%open`-guarded, substring match);
  hook from `handle-harness %output` and `mirror-event`; `prompt-task` sends
  the wrapped first-prompt on mint and the nudge on re-prompt.
- [x] **Task 3 — agent tests.**
  (a) token in `%output` of a bound `%open` task on the host → saved state
  shows `%done` + session unbound, `%snapshot` fact emitted, teardown card
  present; (b) token for an unbound session → no-op; (c) token on a NON-host
  ship (mirror) → no-op; (d) token for an already-`%done` task → no-op;
  (e) mirror-event path (remote assignee) detects identically.
- [x] **Task 4 — e2e + docs.**
  Extend the gated `taskLoopEcho` e2e: the echo driver reflects the wrapped
  prompt (token included), so the task self-completes — assert the task
  reaches `done` end-to-end with no manual mutation. Update README task-manager
  section + client README with the contract.

## Decisions

- Completion signal = output token, host-detected. No harness protocol change.
- Substring match; false-positive ceiling documented, upgrade path = MCP tool.
- Reuse `handle-task-do %set-status %done` for the flip (single mutation path).
- Host-only detection; assignee ships never mutate.
- Nudges are status-checks, not full re-instructions.
- `%blocked`/failure reporting deferred to the retry-policy feature.
