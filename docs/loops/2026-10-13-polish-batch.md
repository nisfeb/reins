# Loop: reins polish batch (2026-10-13)

Run with `/loop follow docs/loops/2026-10-13-polish-batch.md`. Each iteration does one step of the first unchecked item, updates this file, and reports in one or two lines. Approved by the user on 2026-10-13 ("do them all except theme pass on a phone and nightly e2e").

## Each iteration

1. Re-read this file. Find the first item whose box is unchecked. If an item is marked `IN PROGRESS`, continue it from its `State:` line.
2. Advance it one stage: brief, build, review, fix, rehearse, release. Write the new stage and any commit hashes into its `State:` line.
3. When an item is released, check its box and add the version and date.
4. When every box is checked, write a short summary at the bottom, tell the user, and stop the loop.

## Standing rules

- **Worktrees:** every item gets its own worktree at `~/software/personal/reins-<tag>` on branch `<tag>`, based on current master. Only one agent works in a worktree at a time. Never touch `~/software/personal/reins` except to merge, tag and deploy.
- **Implementers:** opus implementer subagents with a brief in the scratchpad. TDD with a recorded RED. Commit lint: Doom type, no scope, subject and body lines at most 72 characters, never `--no-verify`, no AI trailers, identity nisfeb <business@nisfeb.com>.
- **Reviews:** opus review for anything touching the desk, harness security, deletion or remote execution; sonnet for small client-only changes. Fix every Critical and Important before release.
- **Ship changes:** default-sample tests for any changed mark, tested migrations for state changes, mixed desk versions must nack cleanly, facts to all subscribed paths. Rehearse on the `reins` fleet set (~fus controller, ~dux host) with `scripts/fleet-deploy.sh`, `hoon-test.sh` and `scripts/fleet-e2e.sh`. Deploy the comets (hosts) before ricsul (controller). Back up the ricsul mount to `~/reins-bak-<date>` first.
- **Gates:** never pipe a test or e2e script through `tail` or `head`. Save the full output to a file, check the exit code, and grep every PASS and FAIL line.
- **Processes:** stop test processes by PID only. Never `pkill -f` a pattern that can match the production harness.
- **Harness restarts:** before restarting a harness, check ricsul's `/x/sessions` for running or starting sessions on that machine. If any exist, wait for them to go idle, or ask the user. Prefer client-only releases when possible.
- **Releases:** bump `reins.versionName` and `reins.versionCode` in `client/gradle.properties` and `CLIENT_VERSION` in `client/.../reins/Version.kt`, tag `v<x.y.z>`, push to `origin` and `github`, pull on beast, reinstall the desktop app at `~/.local/share/reins-client`. Several small items may share one release.
- **Reporting:** after each iteration, one or two lines to the user: the item, its new stage, and the next step. Post progress at least every five minutes during long steps.
- **Lattice:** update `/project/reins/fleet-dispatch` when an item ships.

## Items

In flight before this loop: v0.2.8 task status (last run, next run, session link, Run now) in `reins-v028`. Let it finish first, and base the next items on master after it merges.

### Polish

- [x] **P1. Leftovers from 2026-10-12.**
  - Health pier size reads 1 MB: `du` measures the `~/piers` symlink. Resolve the real path (`du -sL` or `realpath`).
  - The connection pip shows red before the first channel exists and briefly after a replacement. Show amber ("connecting") in both cases.
  - The working-row timer resets when a session is reopened. Derive the turn start and last output time from the log instead.
  - Release the stale old-format fleet claim on `lattice-dev` (holder `reins-m7hrbas6318`) with `fleet release lattice-dev`, after confirming no live session holds it.
  - State: RELEASED in v0.2.8 (2026-10-13). Harness half (pier size) live at the next harness restart.
- [x] **P2. Complete slash menu.** List every command the session really has (the SDK init message's `slash_commands`, which include `/loop`, `/schedule` and skills such as `/lattice:recall`), with our own `/model`, `/mode`, `/clear`, `/compact` on top. The harness forwards the list as an output block when the session starts; the client filters it as you type. Unknown commands are still sent as text.
  - State: RELEASED in v0.2.8 (2026-10-13). The command list needs the new harness, live at the next harness restart.
- [x] **P4. Search inside a transcript.** A search field in the session top bar or menu that highlights matches in the transcript and jumps between them (next and previous, match count). It works on the full backfilled log and ignores collapsed tool blocks unless expanded.
  - State: RELEASED in v0.2.8 (2026-10-13).
- [x] **P5. Better notifications.** Notifications include the last line of output, clipped. Permission notifications get Allow and Deny actions that answer without opening the app (Android notification actions; desktop tray where supported). AskUserQuestion still opens the app.
  - State: RELEASED in v0.2.9 (2026-10-13).

### Features

- [x] **F1. Session handoff.** Move a finished or running Claude session to another machine or account: end it where it is, then resume it from its Claude session id on the target. The transcript file must exist on the target machine, so copy the session's `.jsonl` from the source account's projects folder to the target's (over the harness, not by hand). Running sessions are stopped cleanly first. Offered from the session details sheet. Refuse when the project is missing on the target.
  - State: RELEASED in v0.2.9 (2026-10-13); beast harness restarted, foundation's waits for idle.
- [x] **F2. Per-project defaults.** Remember the last machine, account, model and mode per project, on the ship so every device shares them. New Session preselects them, so a start is one tap.
  - State: RELEASED in v0.2.9 (2026-10-13).
- [x] **F3. Cost guardrails.** A per-session and a per-day token and cost cap for Claude, set in the harness config and visible in the app. Warn at 80 percent and refuse new turns at 100 percent unless the user overrides for that session. Mirror how Hermes enforces `dailyCapUsd`.
  - State: RELEASED in v0.2.10 (caps off until claudeCaps is set in harness.json).
- [x] **F4. Share out.** Export a session as markdown (copy, save as file, Android share sheet), and send a single message's text to the share sheet.
  - State: RELEASED in v0.2.9 (2026-10-13).
- [x] **F5. Line-mode shell.** Opt-in per machine with `"shell": true` in `harness.json`, off by default. Commands only from the machine's own management ship. A harness `shell` driver runs each line in a pseudo-terminal without native modules (`script -qfc` or Python's `pty`). The client shows a clear shell badge. Shell output is never kept in the ship log beyond a short ring buffer, so typed secrets are not stored. Full terminal emulation is out of scope.
  - State: RELEASED in v0.2.12 (two security review rounds; protocol 10). Off until `shell: true` and `shellControllers` are set in harness.json.

### Reliability and ops

- [x] **R2. Local crash and error reports.** The client keeps uncaught exceptions and refused actions in a local log, with a "Send to Claude" action that files the report as a reins task on the reins project.
  - State: RELEASED in v0.2.10.
- [x] **R3. One-tap fleet update.** "Update all" in Settings: deploy desk and harness in the right order (comets, then ricsul, then harnesses through the existing update-harness path), checking for running sessions first and asking before ending any. Shows progress per step.
  - State: RELEASED in v0.2.10.
- [x] **R4. Backups view.** List the ricsul desk backups (`~/reins-bak-*`) with date and size, and prune old ones (keep the newest five) after a confirm. It needs a way to reach the asimov host; if no safe path exists from the app, do it as a harness-side command on foundation over ssh and say so.
  - State: RELEASED in v0.2.11 (needs `backups` in foundation's harness.json and foundation's harness restart).
- [x] **R5. Desk protocol guard in CI.** A test-workflow step that fails when a file under `desk/mar/` changes without a matching default-sample test in `desk/tests/`, and when `++protocol` changes without the harness and client `PROTOCOL` constants changing too.
  - State: RELEASED in v0.2.10.

### Follow-ups found while running

- [x] **X1. Harness restart for v0.2.8.** P1's pier size and P2's command list need both harnesses restarted. Do it only when ricsul shows no running or starting sessions on that machine.
  - State: DONE. beast restarted idle; foundation restarted 2026-10-13 08:10 on 363828b (protocol 10) at the user's go.
- [x] **X3. Log-exempt handoff transfer.** F1 moves transcripts as chunks that land in ship session logs (helpers are forgotten afterwards). Add a log-exempt event kind or a direct harness-to-harness path so transcript bytes are never written to a ship log.
  - State: DEPLOYED to all three ships (4beec35, 2026-10-13); rehearsal proved live chunks arrive and logs hold only placeholders.
- [x] **X5. Harness state vs client logins.** Fixed in ab4ace7 (harness-sessions.json). Foundation's harness still runs the old code until its idle restart (X1).
  - State: DONE with X1 (foundation restart 2026-10-13 08:10).
- [x] **X4. Flaky harness test.** One harness test fails about one run in seven (seen in reins-f1 and reins-f2), probably timing. Find it (loop the suite with the TAP reporter until it fails) and make it deterministic.
  - State: FIXED (4be9521): the new-project kill test's stub set its trap after the first progress line; 30 clean runs.
- [x] **X2. Next tick off the host.** The task host is the foundation comet, so ricsul's /x/task-host shows nextTick null and the Tasks screen reads "not scheduled". Forward the host's nextTick to controllers (a fact on /tasks or the task-host watch), with a mixed-version-safe wire change.
  - State: DEPLOYED to all three ships (92e190e, 2026-10-13). It exposed that the foundation comet was never told it is the task host, so no ship ever ticked; awaiting the user's choice (make ricsul the host, or fix designation).

- [x] **X6. Remote task-host designation.** Setting a remote task host from a controller never configures the host itself, so the loop never runs. Either propagate host + tick to the designated ship, or restrict the host to the controller.
  - State: DONE by option 1 (2026-10-13 08:2x): ricsul is its own task host with a ~m30 tick; the one task (mud steam-scale) was re-added there. A designation fix that configures a remote host is left for later.

## Summary

Every item shipped between v0.2.8 and v0.2.12, plus desk-only X2 and X3 (untagged). Both harnesses run protocol 10. ricsul now ticks tasks every 30 minutes. Open for later: remote task-host designation (X6 option 2), and an optional v0.2.13 tag.
