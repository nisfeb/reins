# v0.2.38 batch: scheduled runs, commit/diff review, and polish

Date: 2026-10-15
Status: approved (brainstorm), pending review

## Intent

Five changes, shipped together as v0.2.38 (protocol 12 to 13, full fleet deploy):

1. Scheduled runs (the one new subsystem).
2. Commit/diff review surface (view only).
3. Fix the red-X CI on every release tag.
4. Model switch without the echo bubble.
5. A real empty state when there are no devices.

Decisions from the brainstorm: a schedule starts a fresh session each time it fires; cadence is simple presets plus a time, not raw cron; commit/diff review is view only in v1 (push and revert come later).

## 1. Scheduled runs (architectural)

### What it is

A schedule fires a saved prompt into a project on a cadence, each fire starting a fresh session. This turns reins from a live console into a scheduler, which fits the owner's recurring-jobs habit (syndicating feeds, periodic checks).

### Foundation it builds on

The desk already runs a single behn `/tick` timer (one live timer at a time; state tracks the tick interval and the outstanding timer's deadline) that the task-host uses to prompt task assignees. The controller already sends `%reins-command` with a `start` to a device over ames (allow-list gated). Scheduled runs reuse both: the tick to wake up, and the start command to launch the session.

### Data model (desk state, new; drives the protocol bump)

A `schedule`:
- `id` (unique), `enabled` (bool).
- target: `host` (ship), `project` (name), `cwd`, `account`, `model`, `mode`.
- `prompt` (the turn text to send).
- `cadence`: one of hourly, daily at HH:MM, every N hours, weekly on a weekday at HH:MM. Stored as a small tagged structure, not a cron string.
- `last-run` (@da or ~), `next-run` (@da).

Times are the controller ship's wall clock. The owner is UTC-4; v1 interprets HH:MM in the controller's timezone and the UI says so. A timezone selector is out of scope for v1.

Schedules live on the task-host (the ship that already owns the tick and the task list), so there is one authority, mirrored to controllers over the existing report path.

### Firing

On each tick the task-host asks: which enabled schedules have `next-run <= now`? For each due one it:
1. Sends `%reins-command` `start` to `host` with the saved project/cwd/account/model/mode, then a `send` with `prompt` (the same two-step the client uses to start a session and send its first turn).
2. Sets `last-run = now` and recomputes `next-run` from the cadence.

The tick interval is set to the soonest `next-run` across schedules (and the existing task-host cadence), so it does not busy-wait. A fire that cannot reach its host (offline) is skipped and retried at the next due time, not queued.

### Commands and scry (new, protocol-bumping)

- `%schedule-add`, `%schedule-edit`, `%schedule-remove`, `%schedule-toggle` (enable/disable), all allow-list gated like `%reins-command`.
- `/x/schedules` returns the list (secret-free) for the client.

### Client

A Schedules section in Settings: a list of schedules (target, cadence, next run, enabled toggle, last-run result) with add/edit/delete. The add/edit form reuses the New Session pickers (project, machine, account, model, mode) plus a cadence picker (preset plus time) and a prompt field. Starting a schedule does not open a session in the client; the fires happen server-side and show up as ordinary sessions on the target machine.

### Testing

Desk: default-sample tests for the new marks; a tick test that a due schedule fires a start and recomputes next-run, and a disabled one does not. Harness: unchanged (it already handles start/send). Client: the form builds a valid schedule and the list renders; cadence to next-run is a pure function with unit tests.

## 2. Commit/diff review (view only)

### What it is

A Changes panel on a session showing the commits it made this run and their diffs, plus the current working-tree diff, read only.

### Foundation

The harness already reports `GitState` per session (branch, ahead, behind, dirty count, commits since start) from the cwd. This adds the actual content on demand.

### Mechanism

- New harness command (protocol-bumping): fetch-changes for a session's cwd. The harness runs `git log --oneline <start>..HEAD` for the commit list, `git show <sha>` for one commit's diff, and `git diff` for the working tree, returning the text. Diffs are fetched on demand (per commit / on opening the panel), not streamed, and clipped to a sane size with a note when truncated.
- Client: a Changes panel (reached from the session, near the existing git-state summary) listing commits (sha, subject) and the dirty count; selecting a commit shows its diff; a Working tree entry shows uncommitted changes. Monospace, read only. No push or revert in v1.

### Testing

Harness: unit tests over a temp git repo (commit list since start, one commit's diff, working-tree diff, truncation note). Client: the panel renders a commit list and a selected diff from fixture data.

## 3. Fix the CI red-X

The `release.yml` workflow dies in about 5 seconds on every `v*` tag because Actions billing is blocked, leaving a red X on each release. Change its trigger from `push: tags: v*` to `workflow_dispatch` only, with a comment saying to restore the tag trigger when billing returns. No capability is lost (it cannot build now anyway); tags stop showing failures. Repo-only change, no deploy.

## 4. Model switch without the echo bubble

Picking a model in the chip sends `/model <alias>` as a turn, which the harness intercepts but which still shows a user bubble. Add a desk `%set-model` command mirroring the existing `%set-mode` (forwards to the harness over lick; the harness already has `setModel`). The client's model chip calls a new `store.setModel` that pokes the command instead of sending a turn, so the switch is quiet like the mode switch. Protocol-bumping. Desk gets a default-sample test; the harness `model` path already exists.

## 5. Real empty state

When no devices are known (a fresh install, or none reporting), the Machines list shows a blank panel. Add an empty state: a short line ("No devices yet") and a pointer to adding one (which will link the provisioning flow once it exists). Client only.

## Release and deploy

Items 1, 2, and 4 touch the desk (new commands and state), so this is a protocol bump 12 to 13 and a full fleet deploy (desk recommit plus harness restart on foundation and beast, desk on ricsul), same shape as v0.2.34. Items 3 and 5 are repo/client only. All five ship as v0.2.38.

## Out of scope (v1)

Push and revert from the Changes panel; cron expressions; per-schedule timezones; catch-up for fires missed while a host was offline.
