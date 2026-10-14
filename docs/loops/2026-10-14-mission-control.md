# Loop: reins mission control, git state, needs-me, polish (2026-10-14)

Run with `/loop follow docs/loops/2026-10-14-mission-control.md`. Each iteration does one step of the first unchecked item, updates this file, and reports in one or two lines. Approved by the user on 2026-10-14 ("1, 2, and 4 plus the polish").

## Each iteration

1. Re-read this file. Find the first item whose box is unchecked. If an item is marked `IN PROGRESS`, continue it from its `State:` line.
2. Advance it one stage: brief, build, review, fix, rehearse, release. Write the new stage and any commit hashes into its `State:` line.
3. When an item is released, check its box and add the version and date.
4. When every box is checked, write a short summary at the bottom, tell the user, and stop the loop.

## Standing rules

The standing rules of [2026-10-13-polish-batch.md](2026-10-13-polish-batch.md) apply unchanged: worktrees per item at `~/software/personal/reins-<tag>`, opus implementers with TDD and a recorded RED, opus review for any desk, harness-security, deletion or remote-execution change, Doom commit lint as nisfeb <business@nisfeb.com> with no AI trailers and never `--no-verify`, default-sample tests for changed marks, tested migrations, mixed-version nacks, rehearsal on the `reins` fleet set, comets before ricsul, ricsul backup first, never tail a gate, stop processes by PID, check sessions before a harness restart, lattice `/project/reins/fleet-dispatch` updated when an item ships.

Current realities (changed since that batch):

- **Protocol is 11.** Bump all three constants together or none: `++protocol` in `desk/lib/reins.hoon`, `CLIENT_PROTOCOL` in `client/.../reins/Version.kt`, `PROTOCOL` in `harness/src/version.ts`. The R5 CI guard fails a protocol change that misses one, and a changed `desk/mar/` file with no default-sample test. Do not bypass it. Only bump protocol when the wire actually changes. Prefer client-only and mixed-version-safe desk changes so a harness restart is not forced.
- **ricsul deploy is via the %mcp server**, not its dojo. Back up the mount to `~/reins-bak-<date>-pre-<tag>` on asimov first. rsync `desk/` to `/home/sneagan/ricsul-bilwyt/_data/ricsul-bilwyt/reins/` without `--delete`, then POST to `https://urbit.sneagan.com/mcp`: `mcp/test-build {desk:"reins", path:"/app/reins/hoon"}` then `mcp/commit-desk {desk:"reins"}`. Use the eyre Cookie from the `ricsul` entry in `~/.claude.json`, staged into a mode-600 file and shredded after, never printed. Verify with `dojo/command` running `.^(json %gx /=reins=/<path>/json)` (no leading `/x`, because the scry-agent tool double-prefixes it and returns -32603).
- **The machine hosting this loop** cannot restart its own harness without ending the loop session (the session resumes, but the in-flight turn is lost). Do foundation's harness restart from another terminal, or accept the resume on an explicit go.
- **GitHub Release publishing is blocked** by the Actions spending limit: every job dies at `steps=0`, so nothing builds and the manual-artifact workaround cannot run either. Fleet deploy does not depend on it. Deploy the fleet, flag the unpublished release to the user, and do not get stuck trying to publish.

## Items

### Polish first (the grid reuses it)

- [ ] **P1. Per-tool activity label.** Each session card and working row shows a short human label for what the turn is doing right now, derived from the tool stream the client already receives (the `tool` output block carries name and input). Map Edit/Write to "editing <file>", Bash to "running <cmd head>", Read/Grep/Glob to "reading <file>" or "searching", Task to "subagent: <desc>", MCP tools to the tool name. Clears to "thinking" between tool uses and to idle at turn end. Client-only, no wire change. Feeds F1.
  - State: IN PROGRESS. Build done, commit 8643010 on p1-activity (worktree ~/software/personal/reins-p1-activity). TDD: RED recorded (/tmp/p1-red.log), full desktopTest green (/tmp/p1-desktopTest.log, exit 0). Pure derivation for F1: toolActivityLabel(name, input: Map<String,String>): String and activityLabel(log): String? in io.nisfeb.reins.ui, plus ReinsStore.activityOf(sid). Changed Activity.kt, SessionScreen.kt, SessionsList.kt, DesktopWorkspace.kt, App.kt, ReinsStore.kt, + ActivityLabelTest.kt. Next: review (client-only, sonnet).

### Features

- [ ] **F1. Fleet mission-control grid.** One screen listing every session the controller knows across every machine, grouped by machine: working or idle, the P1 activity label, account, model, token and dollar spend this session, event count, and the project. Tap a row to open the session. Stop is available inline. Live via the existing `/sessions` subscription. The session summary does not yet carry hosting machine, activity or per-session spend, so enrich it mixed-version-safe (older ships omit the new fields and the grid degrades to what they send); per-session spend comes from the harness `claude-spend.json`, reported like the providers pane does by account. Desktop: a dense grid. Android: a scrollable list grouped by machine. Read-only except Stop and jump.
  - State: not started.

- [ ] **F2. Git state on the session card.** The harness reports, per session, the git state of its `cwd`: branch, ahead and behind counts, dirty-file count, and commits made during the session. The harness runs git in the cwd on turn end (cheap) and on demand. The card and the F1 grid show, for example, `main ✎3` when dirty and a count of session commits. Ship the read-only display first. A one-tap push and an open-PR action are a SECOND stage, behind a confirm, management-ship only, flagged for opus security review: they are remote execution, they must use the repo's own git and gh identity and never override it (see `/feedback/nisfeb-identity-never-sneagan`), and open-PR may be just a GitHub compare URL rather than a `gh` call if that is safer.
  - State: not started.

- [ ] **F3. Needs-me flag.** A session can be flagged "needs attention", distinct from a pending permission or an AskUserQuestion. Automatic triggers: a turn that ends failed or killed, and an idle session holding a queued message it could not deliver. Explicit trigger: the agent raises it itself; firm up the mechanism in the brief (favoured: the harness watches the assistant text for a sentinel such as `[needs-attention: <reason>]`, strips it, and sets the flag, mirroring how the Telegram `[react:]` tag is handled). The flag shows loudly on the card and the F1 grid, sends a notification, is stored on the controller so every device sees it, and clears when the session is opened or the next turn starts.
  - State: not started.

### More polish

- [ ] **P2. Health threshold alerts.** The C2 health history gains thresholds: disk over 90 percent, RAM over 90 percent, and Claude usage near its cap. Crossing one raises a flag on the machine card and sends a notification. Sane defaults, overridable in harness config. Bounded, no new storage beyond the existing history.
  - State: not started.

- [ ] **P3. Markdown report export.** Alongside F4's raw markdown export, add a clean "report" format: title, project, machine, account, model, duration, the commits made this session (F2), the files touched, and the final assistant message. Suitable to paste into a Furum post or a doc. Copy, save as file, and Android share sheet, like F4.
  - State: not started.

- [ ] **P4. Context-aware quick replies.** Replace the generic quick-reply chips with suggestions derived client-side from the last assistant message and recent tools: offer "run the tests" after test talk or a failed turn, "commit and push" after edits, and always "continue". Unknown context falls back to the current generic chips.
  - State: not started.

## Summary

(written when every box is checked)
