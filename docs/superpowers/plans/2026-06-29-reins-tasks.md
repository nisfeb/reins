# reins Task Manager Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking. Use superpowers:test-driven-development within each task.

> **HARD RULES (override any skill default):**
> 1. **NEVER run `git commit`.** Suggest a commit message at each checkpoint.
> 2. **Ship work on fakes only:** ~zod (pier `/home/sneagan/software/zod`, dojo tmux pane `0:2.0`, HTTP **localhost:8081**), ~tyr (pier `/home/sneagan/software/tyr`, pane `0:8.0`, HTTP **localhost:8082**). Never ~ricsul-bilwyt. Never boot/restart/kill piers.
> 3. Kill every background process you start (gradle daemons are fine to leave).
> 4. Reference repos are READ-ONLY: `/home/sneagan/software/personal/talon`, `/home/sneagan/software/personal/lattice`. Copy/adapt, never modify them.

**Goal:** Add a synced task manager to reins. The user adds **action items** — each with a `project`, an **assignee** = `[device agent model]`, and a working dir — to a shared list. The list **syncs across all authorized ships**. One designated **task-host** ship owns the canonical list and runs a periodic **behn loop** that, for every open task due to be prompted, drives the assignee agent in a persistent reins session (start once, `send-turn` to nudge each interval) until the user marks the task done.

**Why this shape (decisions already made):**
- **Assignee = `[device=ship agent=@ta model=@t]`** — the loop maps a task straight onto a reins session: `device` is the session host, `agent` is the agent-id, `model` rides in the session `opts`.
- **Loop = ship-side behn timer**, not a client coroutine — always-on while the ship is up, and "a loop on one of my devices" *is* a ship. Generalizes the existing one-shot `%timeout` wake (`app/reins.hoon` `handle-do`/`on-arvo`) into a self-re-arming recurring wake (talon's "re-arm in finally" pattern, in Hoon).
- **One persistent session per task** — first prompt does `start-session` + `send-turn(item)`; later ticks `send-turn` a nudge into the same `sid` so the agent keeps context; marking the task done does `end-session`.
- **Global tick interval + per-task `last-prompted`** — one cluster knob (`tick=(unit @dr)`), each task remembers when it was last nudged; a task is "due" when `now - last-prompted >= tick`.
- **Authority = one `task-host` ship** owns `tasks`; other authorized ships subscribe to its `/tasks` feed and route mutations to it as `allow`-gated pokes. This is the existing **host / controller / mirror** split (`handle-command` on the host, `handle-do` forwards, `mirror-event` mirrors) applied to a list instead of a session. No multi-master merge. The task-host is also the runner (the loop needs authoritative `tasks` in hand).

**Out of scope (v1):** projects as first-class records (project is a free-form `@t` label, not a registry); auto-completing a task from the agent's `%status %done` (user marks done; revisit later); per-task cadence (global only); task reassignment UI niceties; dependencies/ordering between tasks; notifications.

---

## Existing reins anchors this builds on

All in `desk/`. The task feature is a parallel sibling of the session feature; copy its shapes.

- **State + versioning:** `app/reins.hoon` `state-0` (lines ~10-20) and the `on-load` `?-` version switch (~40-49). Add `state-1` and a `%0`→`%1` migration arm.
- **Auth:** `+allowed` (~268-272) and the `allow=(set ship)` set. Reuse verbatim for task mutation + subscription gating.
- **Host/controller/mirror transport (the template):**
  - `handle-do` (~445-478) — controller: if target is `our`, apply locally; else subscribe-then-poke-then-timeout to the remote. **Mirror this for task mutations** (route to `task-host`).
  - `handle-command` (~414-442) — host: apply a forwarded command.
  - `emit-event` (~287-308) — host: append to a seq-numbered log + `%give %fact` on the object path. **Mirror this for task mutations** → fact on `/tasks`.
  - `mirror-event` (~481-496) — controller: apply a remote fact to the local mirror + re-fact to local watchers, with seq-gap handling.
  - `sess-path` (~274-277) — path builder. Add `task-path` = `/tasks`.
  - `on-watch /session/...` (~85-101) — replays the full backlog on subscribe. **Mirror this for `/tasks`** (replay all current tasks as snapshot facts).
  - `on-agent` wire families `[%cmd ..]` / `[%sess ..]` / `[%inv ..]` (~159-219). Add a `[%tasks ~]` wire for the mirror subscription.
- **The one-shot behn timer** (`handle-do` sets `[%pass [%timeout ..] %arvo %b %wait deadline]`; `on-arvo` `[%timeout @ ~]` ~246-258). **Generalize to a recurring `[%tick ~]` wake** that re-arms itself.
- **Harness/session drive path:** `spit-req` + `en-harness-req` (`app` ~280-284, `lib` ~153-185) and the `command` union (`sur`). The loop emits the *same* `%start-session` / `%send-turn` / `%end-session` commands a client would — via `handle-command`/`handle-do`, so cross-device assignees Just Work over ames.
- **Mark trio pattern:** `mar/reins/do.hoon` (json-in, self-only client poke) / `command.hoon` (noun-only, ames, allow-gated) / `update.hoon` (json-out fact). The task feature adds the parallel trio + extends `admin.hoon`.
- **Client:** `client/composeApp/src/commonMain/.../reins/` — `WireShapes.kt`, `ReinsApi.kt`, `ReinsStore.kt`, `Models.kt`; UI in `.../ui/`. New Tasks screen joins Devices/Agents/Session.

---

## New cluster shapes (`desk/sur/reins.hoon`)

```hoon
+$  task-id  @uv                       :: minted by creator, like sid.key
+$  assignee  [device=ship agent=@ta model=@t]
+$  task-status  ?(%open %done %cancelled)
+$  task
  $:  id=task-id
      project=@t                       :: free-form label
      item=@t                          :: the action item text (the prompt body)
      =assignee
      cwd=@t                           :: session working dir for the assignee
      status=task-status
      created=@da
      creator=ship
      last-prompted=(unit @da)
      session=(unit sid)               :: bound persistent session, once started
  ==
::  client -> local ship (json), then local -> task-host (noun, allow-gated)
+$  task-do
  $%  [%add project=@t item=@t =assignee cwd=@t]   :: id minted by task-host
      [%set-status id=task-id status=task-status]
      [%delete id=task-id]
  ==
::  task-host -> subscribers, fact on /tasks (json out)
+$  task-update
  $%  [%snapshot =task]                :: full task (replay on subscribe + on change)
      [%removed id=task-id]
  ==
+$  task-admin
  $%  [%set-task-host host=(unit ship)]   :: designate the owner+runner ship
      [%set-tick interval=(unit @dr)]     :: arm/disarm the loop (host only)
  ==
```

`admin` (existing) gains the two `task-admin` arms (or fold `task-admin` into `admin`). Keep `task-do` mutations carrying the creator implicitly (`src.bowl` on the host poke), like `command` does.

## State delta (`app/reins.hoon`, `state-1`)

```hoon
+$  versioned-state  $%(state-0 state-1)
+$  state-1
  $:  %1
      ::  ... all state-0 fields unchanged ...
      task-host=(unit ship)            :: who owns the list + runs the loop
      tick=(unit @dr)                  :: loop interval; ~ = disarmed
      tasks=(map task-id task)         :: authoritative on task-host, mirror elsewhere
  ==
```

`on-load`: `%0`→`%1` adds `task-host=~ tick=~ tasks=~`. `on-save` unchanged shape.

---

## Tasks

### Task 1 — Hoon shapes, marks, state migration (foundation)

- [x] `sur/reins.hoon`: add `task-id`, `assignee`, `task-status`, `task`, `task-do`, `task-update`, `task-admin`; extend `admin` with the two task-admin arms.
- [x] `lib/reins.hoon`: add codecs mirroring the existing ones — `de-task-do` (json→`task-do`), `en-task-update` (`task-update`→json), `en-task` (task→json for scry), `de-task-admin`/extend `de-admin`. Reuse `so-at`, `de-sid`/`en-sid`, the `assignee` is `{device,agent,model}` JSON.
- [x] `mar/reins/`: add `task-do.hoon` (noun + json grab = `de-task-do`, like `do.hoon`), `task.hoon` (noun-only ames mark carrying `task-do`, allow-gated, like `command.hoon`), `task-update.hoon` (noun + json grow = `en-task-update`, like `update.hoon`). All `grad %noun`, **mold-style noun grabs** (`++ noun do:...`) per the Plan-A clay/dais lesson.
- [x] `app/reins.hoon`: add `state-1` + `versioned-state` arm + `on-load` migration. Agent still compiles, existing session behavior untouched.
- [x] **Test** (`tests/lib/reins.hoon` + agent state test): codec round-trips for `task-do`/`task-update`/`task`/`task-admin`; `%0`→`%1` migration preserves all session state and seeds empty task fields.
- [x] Build the desk on ~zod fakezod (`commit-desk`) — compiles, no nacks.

**Checkpoint.** Suggested commit: `feat(reins): task manager shapes, marks, state-1 migration`

### Task 2 — Task-host: mutations, sync feed, mirror, scries

- [x] `handle-task-do` (host role, mirrors `handle-command`): on `%add`, mint `id=(sham eny now ..)`, build `task` with `creator=src.bowl status=%open last-prompted=~ session=~`, put in `tasks`, `emit-task` a `%snapshot` fact. On `%set-status`/`%delete`, mutate/remove + fact (`%snapshot`/`%removed`). Gate with `allowed:hc src.bowl`.
- [x] `route-task-do` (controller role, mirrors `handle-do`): client poke (`reins-task-do`, self-only) → if `our == u.task-host` apply via `handle-task-do`; else forward as noun `reins-task` poke to `u.task-host` (allow-gated on the far side). If `task-host=~`, nack with a tank.
- [x] `emit-task` (mirrors `emit-event`): `%give %fact ~[/tasks] %reins-task-update !>(upd)`.
- [x] `on-watch /tasks` (mirrors session on-watch): gate `allowed`; replay every current task as a `%snapshot` fact, ascending/any order.
- [x] Mirror subscription: when `task-host` is set to a remote ship (Task 3 admin), `%watch /tasks` on it under wire `[%tasks ~]`; `on-agent [%tasks ~]` applies `%snapshot`/`%removed` to local `tasks` and re-facts to local `/tasks` watchers (mirrors `mirror-event`); `%kick`/watch-nack clears the mirror.
- [x] Scries: `/x/tasks` → JSON array of all `tasks` (via `en-task`); `/x/task-host` → `{host, tick}` so the client can show who owns the list and whether the loop is armed.
- [x] **Test**: add→list→set-status→delete state transitions; mutation from a non-allowed `src` nacks; snapshot fact emitted on each mutation; mirror applies a remote `%snapshot`. Cross-ship add on the ~zod/~tyr fakenet pair: add on ~zod (task-host=~zod), confirm ~tyr sees it via subscription.

**Checkpoint.** Suggested commit: `feat(reins): task-host mutations, /tasks sync feed, mirror + scries`

### Task 3 — Admin designation + the periodic loop

- [x] Extend `handle-admin` with `%set-task-host` (sets `task-host`; if remote, `%watch /tasks` on it; if cleared/changed, `%leave` the old one and clear mirror) and `%set-tick` (sets `tick`; **only arms the behn loop when `our == u.task-host`**). Self-only, like the other admin actions.
- [x] **The loop.** Add `arm-tick` helper: if `our == u.task-host` and `tick` is `[~ iv]`, `[%pass [%tick ~] %arvo %b %wait (add now iv)]`. Call it when `set-tick` arms, on `on-load` (re-arm across upgrade if armed), and at the end of every tick wake (self-re-arm — the talon "re-arm in finally" pattern).
- [x] `on-arvo [%tick ~]` (recurring wake): for each `task` in `tasks` with `status=%open` and (`last-prompted=~` OR `now - u.last-prompted >= tick`):
  - **No bound session** (`session=~`): mint a `sid` `[our (sham eny now id)]`, build a `%start-session` command (`agent-id=agent.assignee`, `cwd=cwd.task`, `opts` = JSON `{"model": model.assignee}`), and a `%send-turn` with `item.task`, both routed through the existing `handle-do`/`handle-command` path to `device.assignee`. Store `session=`​`[~ sid]`, `last-prompted=`​`[~ now]`.
  - **Bound session**: `%send-turn` a nudge (`item` again, or `"Task still open — continue."`) into `u.session`; set `last-prompted`.
  - Skip tasks whose `device.assignee` is unreachable (let the existing session `%unreachable` path surface it; don't special-case here).
  - On `%set-status %done`/`%delete` of a task with a bound `session`, emit `%end-session` for it.
  - Re-arm the next tick.
- [x] **Test**: with two open tasks and a fresh `%tick`, the first wake starts two sessions + sends two turns and sets `last-prompted`; a second wake *before* `tick` elapses prompts nothing; a wake *after* `tick` elapses `send-turn`s into the existing sessions (not new ones); a `%done` task is skipped and its session ended; disarming (`set-tick ~`) stops re-arming. Use the echo driver on ~tyr for a live single-tick e2e (set a short `tick`, watch the echo session receive the item).

**Checkpoint.** Suggested commit: `feat(reins): task-host designation + periodic prompt loop`

### Task 4 — Client wire shapes, API, store

- [x] `WireShapes.kt`: `Assignee(device, agent, model)`, `Task(id, project, item, assignee, cwd, status, created, creator, lastPrompted, session)`, `TaskDo` sealed (Add/SetStatus/Delete), `TaskUpdate` (Snapshot/Removed), matching the mark JSON. Tests in `WireShapesTest.kt`.
- [x] `ReinsApi.kt`: `poke %reins-task-do` for add/set-status/delete; `subscribe /tasks` (decode `reins-task-update` facts); scry `/x/tasks` and `/x/task-host`; admin pokes `set-task-host` / `set-tick` via the extended `reins-admin`. Tests via MockWebServer (`ReinsApiTest.kt`).
- [x] `ReinsStore.kt`: a `tasks: Map<id, Task>` state updated from `/tasks` snapshot/removed facts and seeded by the `/x/tasks` scry on connect (subscribe replays, so a gap-refetch like the session store isn't needed — snapshots are idempotent by id). Expose add/markDone/cancel/delete actions. Tests (`ReinsStoreTest.kt`).

**Checkpoint.** Suggested commit: `feat(client): task manager wire shapes, API, store`

### Task 5 — Client Tasks screen

- [x] New `TasksScreen.kt`: list grouped by `project`, each row shows item / assignee (`device · agent · model`) / status, with mark-done / cancel / delete. An **Add** form: project (text), item (text), assignee pickers — device dropdown from `devices`, agent dropdown from that device's `inventory`, model (text), cwd (text, default `/tmp`).
- [x] A small **task-host** control (visible to the operator): set this ship / a peer as task-host, and an interval field (`set-tick`, e.g. `30m`; clear to disarm). Show current host + armed/disarmed from `/x/task-host`.
- [x] Wire into `App.kt` nav alongside Devices/Agents/Session.
- [x] **Test**: `UiSmokeTest.kt` — Tasks screen renders a seeded list, the add form composes, mark-done calls the store. Run under xvfb.

**Checkpoint.** Suggested commit: `feat(client): tasks screen`

### Task 6 — End-to-end + docs

- [x] Full e2e on the ~zod/~tyr fakenet: ~zod = task-host with `tick=~m1` (short, for the test), add a task assigned to ~tyr's `echo` agent, watch the loop start a session on ~tyr and deliver the item, mark it done, confirm the session ends and re-arm stops prompting it. Gate it like the existing `LiveE2eTest` (off by default).
- [x] Update `client/README.md` and the design spec (`docs/superpowers/specs/2026-06-10-reins-design.md`) with a Task Manager section: shapes, the `task-host`/`tick` model, the loop semantics, and the new marks/scries/paths.
- [x] Verify the full suite green: `desk` `-test`, `:composeApp:desktopTest`, `koverVerify` (keep the 80% gate — add tests if task code drops it).

**Checkpoint.** Suggested commit: `feat(reins): task manager e2e + docs`

---

## Notes / risks

- **Mark noun-grab style**: use mold-style `++ noun ...` grabs on every new mark — gate-style grabs silently kill cross-ship facts/pokes (Plan-A lesson, design spec "Implementation notes").
- **task-host = single point of authority**: if the task-host ship is down, the list is unreachable and the loop is stopped — acceptable for v1 (the user picks an always-on device). No failover.
- **Reachability of assignees**: the loop reuses the session unreachability path; a down `device` just yields a `%status %unreachable` session event, no crash. The task stays open and retries next tick.
- **No de-dup of nudges if a tick fires while a session is mid-turn**: acceptable; `send-turn` queues. If it becomes noisy, add a per-task "prompted, awaiting output" guard later (`ponytail:` upgrade path).
- **opts/model wiring**: confirm the harness/claude-code driver actually reads `opts.model`; if not yet, the field is carried end-to-end and the driver wires it when model-selection lands (echo ignores it, so e2e is unaffected).
