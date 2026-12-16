# Orrery Work Tracking from Reins

Date: 2026-12-16
Status: approved (reins desk Phase 1 in progress; orrery and lattice follow the contract below)

## Problem

Working across many parallel reins sessions makes it easy to lose track of unfinished work as soon as a session is cleared or deleted. The live session list is currently acting as the only work-in-progress tracker, so tidying up sessions erases the reminder that a feature, bug, or uncommitted branch still needs attention.

## Decisions

1. **System of record:** Orrery tracks coding workstreams as situations in a single sphere (`sphere/coding`) for now. Splitting Brave repos into `sphere/work` can be added later as a project-to-sphere rule.
2. **Cadence:** Orrery runs a reins reader pass every 60 minutes by default (configurable, e.g. 30 to 60 minutes). It does not run on every turn or within seconds of edits.
3. **Completion policy:** Start with the AI auto-closing situations when session logs and git state show the work is finished (merged, released, or explicitly completed). Manual `[x]` check-off in the Lattice journal and Orrery UI also closes situations anytime. If auto-close proves too aggressive, flip a config toggle to mark `likely done` instead.
4. **Calendar hygiene:** Coding work lives as Orrery situations, not calendar todos. It does not populate the calendar app.
5. **Surface:** Today's Lattice journal (`journal/YYYY-MM-DD`) gets a managed `## Active Work` section refreshed intraday whenever coding situations change.

## Architecture Overview

`%reins`, Orrery, and Lattice already run on the same controller ship (`~ricsul-bilwyt`).

1. **`%reins` (this repo):** Exposes live sessions (`/gx/reins/sessions/json`), incremental logs (`/gx/reins/session/<who>/<key>/log/<from>/json`), feature requests (`/gx/reins/requests/json`), and a new bounded cleared-session snapshot feed (`/gx/reins/cleared/json` and `/gx/reins/cleared/<since>/json`). Reins needs no LLM calls and no hardcoded coupling to Orrery.
2. **Orrery (separate repo):** Runs a periodic `reins` reader pass (every 60 minutes, plus manual wake) using its existing Armillary model config. It distills session deltas and git state into coding situations under `sphere/coding`, regenerates the `## Active Work` block in `briefs/<YYYY-MM-DD>` whenever coding situations change, and watches `journal/YYYY-MM-DD` every 5 minutes for `[x]` ticks and newly captured lines.
3. **Lattice (separate repo):** Its existing 5-minute `+orrery-journal-pass` mirrors updated briefs into `journal/YYYY-MM-DD`. `+journal-merge` preserves owner-written text, `## Notes`, and `[x]` ticks while replacing managed brief sections cleanly on intraday refreshes.

## Contract 1: `%reins` Desk (State 24, Protocol 22)

Protocol stays 22 because the new state and scries are local to the controller ship and do not change the ames or harness wire protocol.

### Existing scries Orrery reads

- `/gx/reins/sessions/json`: array of live and finished sessions with `sid`, `host`, `agentId`, `cwd`, `status`, `events` (`next-seq`), `title`, `project`, `account`, `mode`, `opts`, `created`, `active`, `working`, and `git` (`{branch, ahead, behind, dirty, commits}` or `null`).
- `/gx/reins/session/<controller>/<key>/log/<from>/json`: ascending array of `{seq, event}` starting at `from`. Returns `[]` when a session no longer exists.
- `/gx/reins/requests/json`: array of held, queued, running, done, and stopped feature requests (`id`, `app`, `text`, `status`, `created`, `queued`, `run`, `sid`, `note`).

### New cleared-session snapshot buffer

When `+forget` drops a session that this ship controls (`controller.sid == our`), `%reins` snapshots it before deleting `hosted`/`mirrored`, `meta`, and `git-state`, unless the session should be skipped:

- Skip helper agents (`helper-agent:lib`) and `%shell` sessions.
- Skip quiet scheduled runs cleared automatically by `+sched-clear`.
- Skip sessions with zero user or assistant text turns in their log.

Each `cleared-sess` record keeps:

- `sid`: `{controller, key}`
- `host`: ship `@p`
- `agentId`: agent id string
- `cwd`: working directory string
- `status`: last `sess-status` before forget
- `project`: project name from `sess-meta`
- `title`: title/label from `sess-meta`
- `opts`: raw start opts JSON string
- `created`: unix seconds
- `active`: unix seconds
- `cleared`: unix seconds (`now.bowl` when forgotten)
- `events`: `next-seq` at forget time
- `git`: `{branch, ahead, behind, dirty, commits}` or `null`
- `turns`: ascending list of up to 16 recent `{seq, role, text}` entries extracted from `%output` blocks carrying `"user"` (`role: "user"`) or `"text"` (`role: "assistant"`), each `text` clipped to 1000 characters. Tool calls, tool outputs, thinking blocks, and base64 images are excluded.

Bounds and retention:

- Stored newest-first in `cleared=(list cleared-sess:reins)` in `state-24`.
- Capped at 50 entries (`max-cleared = 50`).
- Entries older than 7 days (`cleared-ttl = ~d7`) are pruned on every new insert and on the daily forget sweep.

### New scry endpoints

- `/gx/reins/cleared/json`: returns the JSON array of all retained cleared sessions (newest first).
- `/gx/reins/cleared/<since>/json`: returns cleared sessions with `cleared >= since` (where `since` is unix seconds, parsed via `de-seq:lib`).

## Contract 2: Orrery Reins Reader and Journal Sync

### Reins reader pass

- Schedule: every `interval_minutes` (default 60), plus `POST /apps/orrery/api/reins/wake`.
- State kept by the reader:
  - `cursors`: map from `sid` string (`~ship/0v...`) to `{last_seq, cleared_seen}`.
  - `last_cleared_at`: newest `cleared` unix timestamp processed.
  - `last_requests_hash` (or per-request cursor) for Phase 2 feature request mirroring.
- Filtering:
  - Skip helper agents, `%shell`, and unflagged scheduled runs (`opts` or schedule membership).
  - For active sessions, only read sessions where `events > last_seq`. Fetch `/gx/reins/session/<who>/<key>/log/<last_seq>/json` and extract user and assistant text turns.
  - For cleared sessions, fetch `/gx/reins/cleared/<last_cleared_at>/json` and include any turns with `seq >= last_seq` (or all turns if the session was never seen live), marking `session_state: "cleared"`.
- Model call (per project batch or per changed session):
  - Input: project, host, branch and git state (`ahead`, `behind`, `dirty`, `commits`), `session_state` (`active` or `cleared`), turn delta, and all currently open situations in `sphere/coding` for that project.
  - Output actions (applied directly without a proposal gate):
    - `update(situation_id, title?, description, status, branch?, session_state)`
    - `create(project, title, description, status, branch?, session_state)`
    - `close(situation_id, resolution_note)` (when auto-close is enabled; otherwise `update` with `status: "likely done: ..."`)
    - `ignore` (pure Q&A or trivial lookup with no ongoing work)

### Daily brief `## Active Work` section and stable tags

- Each coding situation gets a permanent short tag `[S-<4hex>]` derived from its situation id (never positional numbering, so intraday refreshes never cause tag collisions).
- Format in `briefs/<YYYY-MM-DD>`:

```markdown
## Active Work
- [ ] **reins: fleet watchdog alerts** (`watchdog`, session cleared) [S-a4f2]
  Off-site dead-man's switch and probe script. Status: committed locally and tests pass, needs release build and deploy to beast.
- [ ] **lattice: shared folder ACLs** (`feat/folder-acl`, active) [S-b91c]
  Inheriting read grants on nested folders. Status: fixing scry path edge case, uncommitted edits on foundation.
```

- Whenever the reins reader pass creates, updates, or closes any coding situation, Orrery rewrites the `## Active Work` block in today's brief and advances the brief's `at` timestamp so Lattice picks it up within 5 minutes.
- Closed situations from today remain ticked `- [x]` for the rest of today and drop off tomorrow's brief.

### Two-way checkboxes and fast capture (`+brief-checks-pass` / `+brief-ticks-pass`)

- **Clearing:** Ticking `[x]` on any `[S-xxxx]` line in `journal/YYYY-MM-DD` closes the matching situation in Orrery on the next 5-minute pass. Closing a situation in Orrery or Talon flips its `[S-xxxx]` box to `[x]` in today's brief.
- **Fast capture (Phase 2):** Any new untagged `- [ ] <text>` line typed by the owner under `## Active Work` (or `## Queue`) is parsed on the 5-minute pass into a new `sphere/coding` situation (`status: "queued"`), assigned an `[S-xxxx]` tag, and folded back into `journal/YYYY-MM-DD` on the next refresh.
- **Reins Feature Requests (Phase 2):** Held and queued requests from `/gx/reins/requests/json` map to queued `sphere/coding` situations linked by request id.

## Contract 3: Lattice Journal Merge

- Verify `+journal-merge` / `+journal-fold` in `lattice-orrery.hoon` handles intraday updates of `## Active Work` cleanly:
  - Preserves owner-written sections (including `## Notes`) and any untagged `- [ ]` lines added by the owner until Orrery assigns them an `[S-xxxx]` tag.
  - Preserves owner `[x]` ticks on `[S-xxxx]` lines (same `+keep-tick` rule used for `[T<n>]`).
  - Replaces the managed `## Active Work` body cleanly when Orrery advances `at`.

## Phased Rollout

1. **Phase 1:** `%reins` cleared-session snapshots and `/x/cleared` scries (this repo); Orrery hourly reins reader + `sphere/coding` direct upserts with auto-close + `## Active Work` brief section + `[S-xxxx]` checkbox close; Lattice merge verification.
2. **Phase 2:** Untagged `- [ ]` fast capture from `journal/YYYY-MM-DD` and reins Feature Requests sync.
3. **Phase 3:** Stale cleared-branch nudges in Orrery's open-loop pass, optional project-to-sphere routing (Brave to `sphere/work`), and one-tap "Start in reins" from Orrery using `%reins`'s `%json` do poke.
