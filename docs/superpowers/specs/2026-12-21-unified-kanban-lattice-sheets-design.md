# Unified Kanban Board and Collaborative Lattice Sheets

Date: 2026-12-21
Status: approved design (implementation specification)

## Problem

Reins currently splits task management across two separate interfaces: a 6-column Task Board (`TasksScreen`) that runs open tasks on a global timer, and a separate flat Feature Requests list (`RequestsScreen`) that runs per-app queues sequentially. Neither surface supports inviting collaborators to propose and refine feature specifications without granting them access to your Reins client or fleet.

At the same time, Lattice already provides native spreadsheets (`fods`), ship-to-ship read/write sharing, revision history, presence, and LibreOffice Calc compatibility on the same controller ship.

This specification unifies all task management in Reins around a single global, permanent Kanban board and adds collaborative, short-lived workstream sheets backed by Lattice `fods` spreadsheets.

## Approved Design Decisions

1. **Unified Kanban board:** Eliminate `RequestsScreen` and consolidate ad-hoc tasks, queued feature requests, and collaborative Lattice sheet tasks onto one global, permanent, owner-only Kanban board. Filter by workstream sheet, project, and source instead of maintaining separate views.
2. **Trust model:** Read/write sharing of the Lattice spreadsheet is the trust model. Inviting collaborators to edit a shared sheet in Lattice authorizes them to add and edit rows on that workstream. Reins creates every workstream sheet itself (no attaching arbitrary pre-existing spreadsheets) and holds all execution defaults (machine dispatch, agent, model, permission mode, concurrency), so collaborators never configure fleet paths or host targets.
3. **Short-lived sheets, permanent global board:** Sheets act like short-lived workstreams (analogous to Orrery situations). Each sheet's rows appear on the owner's global Kanban board tagged with the sheet's name. Detaching or archiving a sheet stops syncing and automatically hides its cards from the active global board.
4. **Table layout and split ownership:** Every sheet uses a simple `1 row = 1 card` table with canonical headers. Collaborators own `Ready`, `Project`, `Title`, `Spec`, and `Priority`. Reins owns `ID`, `Status`, and `Notes`. Any extra columns or extra tabs collaborators add are preserved untouched.
5. **Explicit human readiness:** Rows not explicitly marked `Ready` appear in the `Parked` column clearly labeled as drafts. Under no circumstances may work start unless a human has explicitly marked the task ready. Creating, editing, importing, or syncing a row never implicitly marks it ready.
6. **Workstream-wide concurrency and slot handoff:** Concurrency is configurable per sheet, defaulting to `1`. The limit applies strictly across the entire workstream regardless of which projects or repositories individual rows target. Do not track concurrency per project within a workstream. A card in `Review` continues occupying its concurrency slot until it moves to `Done`. Moving a card to `Done` immediately starts the next eligible `Ready` card. When concurrency exceeds `1`, Reins automatically uses per-task Git worktrees to isolate parallel agents.
7. **Frozen specs and row deletions:** Once execution begins, the task's execution specification is frozen and preserved permanently for historical reference. Subsequent collaborator edits to `Spec` are never injected into an active session. Instead, they are flagged on the card as potential follow-up work. Deleting an unstarted row cancels and hides the corresponding task. Deleting a row whose task has already started preserves the task and its full history, marking it as removed from the source sheet.
8. **Sync architecture:** `%reins` owns the board state, reconciliation logic, and periodic safety-net sync timer. Lattice runs on the same controller ship (`~sampel-palnet`) and exposes a local same-ship read/patch bridge for `fods` table rows over Gall, pushing instant updates on sheet save. No secrets are stored in `%reins`, regular Lattice agent keys remain blocked from writing to shared pages, and `%reins` never parses or generates OpenDocument XML.

## System Architecture

```mermaid
flowchart LR
    subgraph Collaborators["Collaborators (Other Urbit Ships)"]
        collab["Lattice UI / Calc<br/>read/write share"]
    end

    subgraph Controller["Controller Ship (e.g. ~sampel-palnet)"]
        lattice["Lattice (Grubbery)<br/>fods table read/patch + save hook"]
        reins["%reins Gall Agent (Source of Truth)<br/>unified board, sheets, concurrency scheduler, sync timer"]
    end

    subgraph Client["Owner Client (Desktop / Android)"]
        ui["Unified Kanban Board<br/>filters: sheet, project, source"]
    end

    subgraph Hosts["Session Host Ships"]
        harness["Harness + TaskTrees<br/>isolated git worktrees when concurrency > 1"]
    end

    collab <-->|"Ames / Lattice sharing"| lattice
    reins -->|"/sheets subscription (%json intents)"| lattice
    lattice -->|"owner %json poke (rows / patched / stale)"| reins
    ui <-->|"Eyre pokes + scries"| reins
    reins <-->|"Ames commands + session sync"| harness
```

## Canonical Spreadsheet Schema (`fods`)

Every sheet created by Reins lives in Lattice at `boards/<slug>` (for example, `boards/mobile-redesign`) as a `fods` spreadsheet containing a primary worksheet named `Board`. Row 1 is the canonical header row.

| Column | Header | Owner | Format and Behavior |
| --- | --- | --- | --- |
| A | `ID` | Reins | Short stable card tag such as `K-4f9a`, minted by `%reins` on first ingestion. Blank on new collaborator rows. |
| B | `Ready` | Collaborator | Explicit readiness gate. Truthy values (trimmed, case-insensitive): `yes`, `y`, `ready`, `true`, `1`, `x`. Any other value or blank means draft (not ready). Reins never writes to this column. |
| C | `Status` | Reins | Mirrors the card's Kanban state: `Draft`, `Parked`, `Queued`, `Working`, `Needs you`, `Review`, `Done`, or `Cancelled`. |
| D | `Project` | Collaborator | Optional per-row project name matching a fleet project. Falls back to the sheet's default project when blank. Rows in one sheet may freely target different projects. |
| E | `Title` | Collaborator | Short human-readable title for the card. |
| F | `Spec` | Collaborator | Full feature specification (up to 32,768 UTF-8 bytes). Frozen verbatim when execution begins. |
| G | `Priority` | Collaborator | Optional ordering hint (`high`, `medium`, `low`, or a positive integer where lower runs first). Defaults to normal priority (`100`), with ties broken by top-to-bottom row order. |
| H | `Notes` | Reins | Operational feedback written by Reins: blocker questions, completion summaries, worktree branch names, follow-up spec edit flags, or configuration errors such as an unknown project. |

Rules for columns and rows:

- Column lookup on read matches headers case-insensitively by name rather than fixed letter index. If a collaborator inserts an extra column (such as `Requester` or `Category`) anywhere in the table, Lattice preserves it and column mapping still resolves cleanly.
- Any row below Row 1 where both `Title` and `Spec` are blank is treated as empty padding and ignored.
- Extra worksheets added by collaborators in the same `fods` workbook are left untouched by Lattice's row patcher.

## Contract 1: `%reins` Desk (`state-26`, Protocol `23`)

### Protocol Lockstep

This change adds new wire marks, task actions, and task metadata shapes, so all four protocol constants bump from `22` to `23` in the same change:

- `++protocol` in `desk/lib/reins.hoon`
- `PROTOCOL` in `harness/src/version.ts`
- `CLIENT_PROTOCOL` in `client/composeApp/src/commonMain/kotlin/io/nisfeb/reins/reins/Version.kt`
- `PROTOCOL` in `probe/reins_probe.py`

Verify lockstep with `python3 scripts/check-desk-guard.py`.

### New Types in `desk/sur/reins.hoon`

```hoon
+$  sheet-id  @uv
+$  sheet-status  ?(%creating %active %error %archived)
+$  sheet-defaults
  $:  project=(unit @t)
      host=(unit ship)
      agent=@ta
      model=@t
      mode=@t
      account=(unit @t)
  ==
+$  sheet
  $:  id=sheet-id
      name=@t
      page=@t
      status=sheet-status
      concurrency=@ud
      defaults=sheet-defaults
      rev=@ud
      created=@da
      last-sync=(unit @da)
      last-error=@t
      archived=(unit @da)
  ==
+$  task-source  ?(%manual %request %sheet)
+$  task-meta
  $:  source=task-source
      sheet=(unit sheet-id)
      short-id=@t
      title=@t
      priority=@ud
      row-order=@ud
      draft=?
      ready=?
      started=?
      frozen-spec=(unit @t)
      sheet-spec=(unit @t)
      spec-edited=?
      spec-edit-acked=?
      removed-from-sheet=?
      hidden=?
      opts=@t
      queued-at=(unit @da)
      note=@t
  ==
+$  sheet-do
  $%  [%create name=@t concurrency=@ud defaults=sheet-defaults]
      [%update id=sheet-id name=@t concurrency=@ud defaults=sheet-defaults]
      [%sync id=sheet-id]
      [%archive id=sheet-id]
      [%ack-spec-edit task=task-id spawn=?]
  ==
+$  sheet-row
  $:  row=@ud
      id=@t
      ready=@t
      status=@t
      project=@t
      title=@t
      spec=@t
      priority=@t
      notes=@t
  ==
+$  sheet-bridge
  $%  [%created id=sheet-id page=@t rev=@ud]
      [%error id=sheet-id detail=@t]
      [%rows id=sheet-id rev=@ud rows=(list sheet-row)]
      [%patched id=sheet-id rev=@ud]
      [%stale id=sheet-id rev=@ud rows=(list sheet-row)]
  ==
```

Extend `task-do` with unified board actions while keeping legacy `%add`, `%set-status`, `%delete`, `%prompt-now`, and `%move` intact:

```hoon
+$  task-do
  $%  [%add project=@t item=@t =assignee cwd=@t]
      [%add-card project=@t title=@t item=@t =assignee cwd=@t opts=@t ready=?]
      [%edit id=task-id project=@t title=@t item=@t =assignee cwd=@t opts=@t]
      [%set-status id=task-id status=task-status]
      [%set-ready id=task-id ready=?]
      [%set-priority id=task-id priority=@ud]
      [%delete id=task-id]
      [%prompt-now id=task-id]
      [%move =task]
  ==
```

Keep `task:reins` itself unchanged so existing Ames task-sync paths remain clean, and store all new card fields in the `task-meta=(map task-id:reins task-meta:reins)` sidecar map (matching the existing `results` sidecar pattern).

### State Migration (`state-25` to `state-26`)

Add `state-26` to `versioned-state` in `desk/app/reins.hoon`, prepending the new fields directly after `%26`:

- `sheets=(map sheet-id:reins sheet:reins)` (initialized empty `~`)
- `task-meta=(map task-id:reins task-meta:reins)`
- `sheet-timer=(unit @da)` (periodic reconciliation behn timer, `~m2` while any non-archived sheet exists, disarmed otherwise)
- `sheet-dirty=(set sheet-id:reins)` (sheets awaiting a debounced `patch-sheet` emission)
- `sheet-patch-timer=(unit @da)` (short `~s3` debounce timer for batching rapid status updates back to Lattice)

Migration rules in `on-load` (`state-25 -> state-26`):

1. **Existing `tasks`:** Populate `task-meta` entries for every existing task with `source=%manual`, `draft=(?=(%parked status.t))`, `ready=(?=(%open status.t))`, `started=(|(?=(^ session.t) ?=(^ last-prompted.t) ?=(?(%done %cancelled) status.t)))`, and `frozen-spec=(?:started `item.t ~)`.
2. **Existing `requests`:** Migrate every existing `request` into `tasks` and `task-meta` (preserving `id.r` as `task-id` so IDs remain unique and traceable) when this ship owns the task list (`task-host == ~` or `task-host == `our.bowl``):
   - `%held` -> `status=%parked`, `draft=%.y`, `ready=%.n`, `started=%.n`, `source=%request`
   - `%queued` -> `status=%open`, `draft=%.n`, `ready=%.y`, `started=%.n`, `queued-at=queued.r`, `source=%request`
   - `%running` -> `status=%open`, `draft=%.n`, `ready=%.y`, `started=%.y`, `frozen-spec=`text.r``, `session=sid.r`, `source=%request`
   - `%done` -> `status=%done`, `draft=%.n`, `ready=%.y`, `started=%.y`, `frozen-spec=`text.r``, `source=%request`
   - `%stopped` -> `status=%parked`, `draft=%.n`, `ready=%.n`, `started=%.y`, `frozen-spec=`text.r``, `note=note.r`, `source=%request`
   - Assignee and `cwd` come from `run.r` when present, or default placeholder values resolved on start if `run.r` was `~`. Clear `requests` after migration so items are never duplicated.
3. **Backward compatibility:** Keep `/x/requests` returning `[]` and `%reins-request` returning a clean error or migrating into `%add-card` so older external readers (such as Orrery) never crash on a missing scry path.

### Marks and Pokes

- Add `desk/mar/reins/sheet.hoon` (`%reins-sheet` mark for `sheet-do:reins`, JSON-backed for the client and noun-backed for dojo). Add it to `FILES` in `hoon-test.conf` and add `test-sheet-mark-default-sample-validates` in `desk/tests/`.
- Update `desk/mar/reins/task-do.hoon` to encode/decode the new `task-do` arms (`%add-card`, `%edit`, `%set-ready`, `%set-priority`) and update its default-sample test.
- Route Lattice bridge pokes through the existing owner-only `%json` poke arm in `on-poke`: if the incoming JSON object contains `"bridge"`, decode via `de-sheet-bridge:lib` and dispatch to `+handle-sheet-bridge`. This requires zero custom Reins mark files in Lattice.

### Local Subscription `/sheets` (Reins -> Lattice)

Add `/sheets` to `on-watch`, restricted strictly to `our.bowl` (`?> =(our.bowl src.bowl)`).

- On initial watch, `%reins` immediately gives a `%json` fact `{"type":"sheets-snapshot","sheets":[...]}` listing every non-archived sheet (`sheetId`, `page`, `name`, `rev`, `status`).
- `%reins` computes `latticeConnected` live from `sup.bowl` (whether any subscriber is bound on `/sheets`).
- `%reins` emits `%json` intent facts on `/sheets`:
  - `{"type":"create-sheet","sheetId":"0v...","page":"boards/slug","name":"...","headers":["ID","Ready","Status","Project","Title","Spec","Priority","Notes"]}`
  - `{"type":"patch-sheet","sheetId":"0v...","page":"boards/slug","baseRev":14,"patches":[{"row":2,"cells":{"ID":"K-4f9a","Status":"Working","Notes":"..."}}]}`
  - `{"type":"sync-request","sheetId":"0v...","page":"boards/slug"}`
  - `{"type":"unwatch-sheet","sheetId":"0v...","page":"boards/slug"}`

### Scry Endpoints (`on-peek`)

- Add `/x/sheets` (`/gx/reins/sheets/json`): returns `{"latticeConnected": bool, "sheets": [...]}` with each sheet's config, status, `rev`, `lastSync`, `lastError`, `archived`, and live counts (`active`, `queued`, `drafts`, `done`).
- Enrich `/x/tasks` (`/gx/reins/tasks/json`): attach an additive `"meta"` object to each task JSON record containing `source`, `sheetId`, `sheetName`, `shortId`, `title`, `priority`, `rowOrder`, `draft`, `ready`, `started`, `frozenSpec`, `sheetSpec`, `specEdited`, `specEditAcked`, `removedFromSheet`, `hidden`, `note`, and `opts`.

### Reconciliation Engine (`+reconcile-sheet`)

Runs whenever Lattice delivers `sheet-rows` or `sheet-stale` for a non-archived sheet `S`:

1. Update `rev.S`, `last-sync.S = `now.bowl``, `last-error.S = ''`, and `status.S = %active`.
2. Track `seen-tasks=(set task-id)` and `claimed-ids=(set @t)` for this pass.
3. For each non-empty `sheet-row` in `rows`:
   - Parse `is-ready` strictly from `ready` cell using the allowlist (`yes`, `y`, `ready`, `true`, `1`, `x` after lowercase trim). Everything else is `%.n`.
   - Parse `priority` (`high` -> `10`, `medium` -> `50`, `low` -> `200`, positive decimal `1..9999` -> value, otherwise `100`).
   - Resolve matching existing card in `S`:
     - If `id.row` matches a known card in `S` AND `id.row` is not yet in `claimed-ids`: match that card and add `id.row` to `claimed-ids`.
     - Otherwise (blank `ID`, unknown `ID`, or duplicated `ID` from a collaborator copy-pasting a row): mint a fresh `task-id` and unique short tag `K-<4hex>` (widening to 6 hex on collision within `S`), create a new card + `task-meta`, and mark `S` dirty for `patch-sheet`.
   - Apply field updates according to whether `started` is false or true:
     - **If `started == %.n` (unstarted):**
       - Update `title`, `item` (from `spec`), effective `project`, `priority`, and `row-order`.
       - Never implicitly mark ready. Set `ready = is-ready`, `draft = !is-ready`.
       - If `is-ready` is `%.y` and `status` was `%parked`: transition `status` to `%open` and set `queued-at = `now.bowl`` (if `~`).
       - If `is-ready` is `%.n` and `status` was `%open`: transition `status` to `%parked` and clear `queued-at = ~`.
     - **If `started == %.y` (already started or completed):**
       - Never alter `frozen-spec` or `item` used for execution.
       - Never alter `status`, `ready`, or `draft` from the sheet.
       - Update `row-order` and `title` display label if needed, while preserving `frozen-spec`.
       - Compare trimmed `spec.row` against trimmed `(need frozen-spec)`:
         - If different: set `sheet-spec = `spec.row``, `spec-edited = %.y`, `spec-edit-acked = %.n`, and record a concise note (`'Spec edited in sheet after work started; flagged for follow-up'`). Do NOT inject any turn into the session.
         - If equal: clear `sheet-spec = ~`, `spec-edited = %.n`.
   - Add the card's `task-id` to `seen-tasks`.
4. **Row deletions:** For every existing card belonging to `S` that is NOT in `seen-tasks` and not already marked `removed-from-sheet`:
   - If `started == %.n`: set `status = %cancelled`, `hidden = %.y`, `removed-from-sheet = %.y`.
   - If `started == %.y`: preserve `status`, bound `session`, `frozen-spec`, and `results`; set `removed-from-sheet = %.y` and append note `'Removed from source sheet'`. Never re-add the row to the sheet.
5. Run `+advance-sheet` for `S` to start eligible `Ready` cards up to `concurrency.S`.
6. Compute desired Reins-owned cell values (`ID`, `Status`, `Notes`) for every row still present in the sheet. If any cell differs from the value Lattice reported in `rows`, mark `S` in `sheet-dirty` and arm `sheet-patch-timer` (`~s3`).

### Workstream Concurrency Scheduler (`+advance-sheet`)

Called immediately whenever a sheet reconciles, a task transitions to `%done` / `%cancelled` / `%parked` / deleted, a sheet's `concurrency` increases, a manual card in a sheet is marked ready, a paused machine becomes `%active`, or on periodic `tick-wake`:

1. Abort if `status.S != %active` or `archived.S != ~`.
2. Compute **occupied slots** across ALL tasks belonging to `S`, across ALL projects:
   - `occupied = count of tasks t where sheet.meta == `id.S` AND status.t == %open AND started.meta == %.y`.
   - This includes cards in `Working`, `Needs you`, AND `Review`. A card in `Review` stays `%open` with `started == %.y`, so it holds its slot until moved to `Done` (or manually cancelled/parked).
3. Compute `free = ?:((gte occupied concurrency.S) 0 (sub concurrency.S occupied))`. If `free == 0`, stop.
4. Collect **eligible unstarted cards** in `S`:
   - `sheet.meta == `id.S`` AND `status.t == %open` AND `ready.meta == %.y` AND `draft.meta == %.n` AND `started.meta == %.n` AND `hidden.meta == %.n`.
5. Sort eligible cards ascending by `(priority.meta, row-order.meta, queued-at.meta, created.t, id.t)`.
6. For each eligible card while `free > 0`:
   - Resolve target project: `project.t` if non-empty, else `project.defaults.S`.
   - If target project is empty: record `note = 'missing project: set Project column or sheet default'`, mark `S` dirty for `patch-sheet`, and skip (do not consume a slot, do not mark `started`).
   - Resolve target `(host, cwd)` and `account`:
     - If `host.defaults.S` is set: verify that host is `%active`, reachable, and has a checkout for the resolved project. If its harness is down or machine is paused, record `note = 'waiting: machine unavailable'` and skip.
     - If `host.defaults.S` is `~`: pick the top-ranked `%active` host with a checkout for the resolved project using existing `rank-machines:lib`. If no active host holds that project, record `note = 'no active machine has project <name>'`, mark `S` dirty, and skip.
   - Start execution:
     - Freeze the spec permanently: `started = %.y`, `frozen-spec = `item.t``.
     - Compose start `opts` JSON containing `model`, `project`, `mode`, `account` (if set), `task` (`scot %uv id.t`), and `"worktree": true` whenever `concurrency.S > 1`.
     - Mint `sid`, issue `%start-session` and `%send-turn` with the task prompt (title + frozen spec + completion token contract).
     - Decrement `free`, mark `S` dirty for `patch-sheet` (so `Status` updates to `Working`).

### Completion, Tick Loop, and Archiving

- **Completion token detection (`task-on-event`):** When a task's bound session outputs the completion token, `%reins` marks the task `%done`, saves `task-result`, ends the session, marks its sheet dirty (so Lattice updates `Status` to `Done` and writes the summary into `Notes`), and immediately calls `+advance-sheet` to start the next eligible `Ready` card.
- **Tick loop (`tick-wake`):** Continues nudging already-started open tasks on the configured behn tick, never bypasses workstream concurrency for unstarted sheet cards, and calls `+advance-sheet` for all active sheets so cards waiting on transiently unavailable hosts recover automatically.
- **Archiving / detaching a sheet (`[%archive id]`):**
  - Sets `status.S = %archived`, `archived.S = `now.bowl``.
  - Emits `unwatch-sheet` on `/sheets` so Lattice stops watching that page.
  - Marks all cards belonging to `S` as `hidden = %.y` so they disappear from the active global board automatically. Running sessions are NOT killed; they finish naturally and remain accessible in the session list and archived view.
  - Does NOT delete the `fods` file in Lattice.

## Contract 2: Harness Per-Task Worktrees (`harness/`)

Existing per-task worktrees in `harness/src/task-worktrees.ts` already create isolated branches (`task/<tag>`) at `<repo-parent>/<repo-name>-task-<tag>` when `opts.task` is set. Extend `harness/src/harness.ts` and `harness/src/task-worktrees.ts` with two targeted updates:

1. **Mandatory worktree mode (`opts.worktree === true`):** When `%reins` passes `"worktree": true` (automatically set for any workstream with `concurrency > 1`), enable `TaskTrees.place` for all coding drivers (`claude-code`, `antigravity`, `hermes`), not only `RESUMABLE` (`claude-code`). Track `acpSession` alongside `claudeSession` in `TaskTree` so resumed ACP sessions also return to their worktree.
2. **Fail-closed isolation:** When `opts.worktree === true`, if git worktree creation fails (for example, dirty git lock or non-git directory), fail the session start with a clear error message (`"reins: failed to create isolated worktree for parallel task: ..."`) rather than silently falling back to the main checkout where parallel agents could collide.

## Contract 3: Lattice Same-Ship Sheet Bridge (`nisfeb/lattice`)

Implemented as a self-contained module in Lattice (`code/lib/lattice-reins-sheets.hoon` plus a lightweight watcher fiber in `app.hoon`), keeping Lattice's agent-key security model completely untouched:

1. **Gall subscription:** Lattice watches `/sheets` on `[our %reins]` via Grubbery's `/sys/gall` service. If `%reins` is not installed on the ship, Lattice degrades cleanly with zero errors.
2. **`create-sheet` handler:**
   - Validates `page` path under `boards/<slug>` (safe path characters, no path traversal).
   - Generates a clean minimal Flat ODS (`fods`) XML document with worksheet `Board`, Row 1 populated with the canonical headers (`ID`, `Ready`, `Status`, `Project`, `Title`, `Spec`, `Priority`, `Notes`), bold header styling, and readable column widths.
   - Creates the page through Lattice's owner-side page-save path (registering revisions, search metadata, and sharing eligibility).
   - Pokes `[our %reins]` with `%json`: `{"bridge":"created","sheetId":"...","page":"...","rev":1}`.
3. **`fods` table reader:**
   - Extends `code/lib/lattice-fods.hoon` to parse worksheet `Board` (expanding `table:number-columns-repeated` and `table:number-rows-repeated` correctly), map columns case-insensitively by Row 1 header names, and emit the list of non-empty rows as JSON (`sheet-rows`).
4. **Instant push on save:**
   - Whenever Lattice's page-save path commits a new revision for a `fods` page in the active watch map (whether saved by the owner, a collaborator over Ames, or `lattice-fs`), Lattice parses the table and immediately pokes `[our %reins]` with `{"bridge":"rows","sheetId":"...","rev":N,"rows":[...]}`.
   - Saves initiated by the bridge's own `patch-sheet` are tagged internal so they do not echo back as a new collaborator edit.
5. **Optimistic CAS cell patcher (`patch-sheet`):**
   - Verifies the page's current revision equals `baseRev`.
   - If `currentRev != baseRev`: refuses the write, re-parses the latest table, and pokes `[our %reins]` with `{"bridge":"stale","sheetId":"...","rev":currentRev,"rows":[...]}` so `%reins` re-reconciles cleanly without losing any collaborator edits.
   - If `currentRev == baseRev`: patches ONLY the target cells in Reins-owned columns (`ID`, `Status`, `Notes`) inside worksheet `Board`, preserving all collaborator cells, extra columns, styles, column widths, formulas, and extra worksheets. Saves through Lattice's owner-side save path (bumping revision and notifying live viewers) and pokes `[our %reins]` with `{"bridge":"patched","sheetId":"...","rev":newRev}`.

## Contract 4: Client Unified Kanban Board (`client/`)

### Consolidating and Retiring `RequestsScreen`

- Remove `Screen.Requests`, `RequestsScreen.kt`, `Requests.kt`, and the `"Requests"` top-bar action in `TasksScreen.kt` (along with any request-only navigation hooks in `App.kt` and `ReinsStore.kt`).
- Rename the unified screen title to **Board** (keeping the existing rail entry and amber-on-navy 6-column Kanban layout: `Parked`, `Queued`, `Working`, `Needs you`, `Review`, `Done`).

### Filtering and Workstream Controls

Add multi-facet filtering across the top of the global Kanban board:

- **Workstream / Sheet filter chips:** `All`, plus one chip per active sheet (displaying sheet name and active/queued counts). Selecting a sheet displays a compact context strip with:
  - **Open in Lattice** button (opens `<shipUrl>/apps/lattice/app?name=<page>` so the owner can share it in one click, plus copy link)
  - Concurrency indicator (e.g. `1/1 active · worktrees on` when concurrency > 1)
  - Last sync timestamp and **Sync now** button
  - **Edit sheet** and **Archive** actions
- **Project filter chips:** Filter cards by project across all workstreams.
- **Source filter chips:** `All`, `Sheets`, `Manual` (including migrated legacy requests).
- **Hidden/archived cards:** Cards from archived sheets and deleted unstarted rows are automatically hidden (`hidden == true`). An overflow toggle (`Show archived`) lets the owner inspect archived sheets and historical cards on demand.

### Sheet Creation and Management UI

- Add **+ New sheet** action beside **+ New task** in the board top bar (disabled with tooltip `"Lattice not connected on controller"` when `latticeConnected == false`).
- **New sheet form:**
  - `Name` (required; auto-generates slug preview `boards/<slug>`)
  - `Default project` (optional; leave blank for multi-project workstreams)
  - `Machine` (defaults to `Auto-dispatch`; optionally pin a specific active host)
  - `Agent`, `Model`, `Permission mode`, `Account`
  - `Concurrency` (integer stepper defaulting to `1`; displays `"Parallel tasks automatically run in isolated git worktrees"` when `> 1`)
- After creation completes, show a toast or inline banner with a direct **"Open & share in Lattice"** action.
- **Archive confirmation:** Explains that syncing stops and the sheet's cards will hide from the active board automatically, while any running sessions continue cleanly and the Lattice spreadsheet itself is kept.

### Unified Card States and Follow-Up Workflow

- **Draft cards (`Parked` column):** Unready sheet rows render with a `Draft` pill and a clear hint (`"Waiting for Ready in sheet"`). Manual human actions include **Mark Ready** (explicitly promoting it to `Queued`), **Edit**, and **Delete**.
- **Spec-edited follow-up flag:** Started or completed cards where `specEdited == true` display an amber `Spec edited` badge. Tapping it opens a comparison dialog showing **Original execution spec (frozen)** alongside **Updated sheet spec**, with two explicit actions:
  - **Create follow-up task:** Spawns a new card populated with the updated spec (defaulting to `Parked` / draft unless the owner explicitly marks it Ready) and acknowledges the flag.
  - **Dismiss:** Clears the flag while keeping `frozen-spec` intact.
- **Removed from sheet badge:** Started or completed cards where `removedFromSheet == true` display a subtle `Removed from sheet` pill while keeping full access to session logs, git Changes, and frozen spec history.
- **Manual card creation (`+ New task`):** Allows setting optional `Title`, `Project`, `Spec`, execution target, and an explicit toggle (`Start in Queued` vs `Save as Draft in Parked`).

## Verification and Rollout Plan

### Phase 1: Reins Desk and Harness

- Bump protocol `22 -> 23` across desk, harness, client, and probe; pass `python3 scripts/check-desk-guard.py`.
- Implement `state-26`, `state-25 -> state-26` migration (including `requests` consolidation), `mar/reins/sheet.hoon`, `/sheets` subscription, `%json` bridge handler, `/x/sheets` scry, reconciliation engine, and workstream concurrency scheduler.
- Add comprehensive Hoon unit tests in `desk/tests/app/reins.hoon` and `desk/tests/lib/reins.hoon` covering:
  - Upgrade from `state-25` with tasks and all five `request` statuses.
  - Explicit `Ready` gate: verify blank/invalid/edited/imported rows NEVER start automatically.
  - Workstream-wide concurrency: verify multi-project sheet with `concurrency = 1` runs strictly one task at a time across different projects, verify `Review` holds its slot until moved to `Done`, verify `Done` immediately starts the next eligible `Ready` card, and verify `concurrency = 2` sets `"worktree": true` on both starts.
  - Frozen spec immutability: verify post-start `Spec` edits set `spec-edited`, preserve `frozen-spec`, and never emit `%send-turn` or `%inject-turn`.
  - Row deletions: verify unstarted rows cancel and hide, while started/done rows persist with `removed-from-sheet = %.y`.
  - Archiving: verify `unwatch-sheet` emits and all sheet cards set `hidden = %.y`.
  - Optimistic CAS: verify `sheet-stale` re-reconciles without losing new collaborator rows.
- Implement harness `opts.worktree === true` enforcement and unit tests (`cd harness && npm run typecheck && npm test`).
- Run offline desk tests (`scripts/offline-tests.sh`), ops checks (`scripts/check-ops.sh`), and probe tests (`python3 -m unittest discover -s probe`).

### Phase 2: Lattice Table Bridge (`nisfeb/lattice`)

- Implement `fods` table-row reader and minimal-cell CAS patcher in Hoon, plus the `/sheets` Gall watcher and save-hook trigger.
- Unit test `fods` patching against both minimal Lattice sheets and LibreOffice Calc round-tripped sheets with formatting, formulas, extra columns, and extra tabs.
- Verify live end-to-end sync on fake test ships: create sheet in Reins -> share in Lattice -> collaborator ship adds draft row -> verify `Parked (Draft)` -> collaborator sets `Ready = yes` -> verify agent runs and `Status`/`Notes` patch back -> collaborator edits spec mid-run -> verify frozen spec + follow-up flag -> collaborator deletes started vs unstarted rows -> archive sheet and verify cards hide.

### Phase 3: Client Unified Kanban Board (`client/`)

- Retire `RequestsScreen` and migrate all client API/store/UI code to the unified Kanban board.
- Add unit tests for `TaskBoard.kt` (multi-facet filters, draft/spec-edited/removed badges, hidden archived filtering, concurrency slot display) and Compose UI tests (`cd client && xvfb-run -a ./gradlew :composeApp:desktopTest`).
- Verify Android debug build (`cd client && ./gradlew :androidApp:assembleDebug`) and run full offline verification (`scripts/check-all.sh --no-live`) plus live fleet E2E on test ships before any production deploy.
