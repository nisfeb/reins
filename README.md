# reins

Command AI coding agents running across a cluster of your Urbit ships. A ship runs the `%reins` Gall agent as the source of truth. A local harness bridges it to AI CLI drivers such as Claude Code, Google Antigravity (Gemini), and Hermes. A Compose Multiplatform app drives it all from desktop and Android over Eyre, while a lightweight watchdog probe monitors host health across the fleet. Sessions and a shared task list sync across every authorized ship over Ames.

## Architecture

| Component | What it is | Lives in | Docs |
| --- | --- | --- | --- |
| **Agent** (`%reins`) | Symmetric Gall agent on each ship. Owns sessions, devices, schedules, feature requests, connections, watchdog state, and the synced task list. Talks to the local harness or probe over **lick**, to peers over **Ames**, and to clients over **Eyre**. | [`desk/`](desk/) | [`desk/README.md`](desk/README.md) |
| **Harness** | Node daemon that connects to the ship's lick socket and runs AI drivers (`claude-code`, `antigravity`, `hermes`, `echo`, optional `shell`, and `new-project`), relaying turns, permissions, reports, and git state. | [`harness/`](harness/) | [`harness/README.md`](harness/README.md) |
| **Client** | Kotlin Compose Multiplatform app (Linux/desktop JVM and Android). Logs into one controller ship over Eyre to run sessions, manage tasks and schedules, use voice mode, and administer the fleet. | [`client/`](client/) | [`client/README.md`](client/README.md) |
| **Watchdog probe** | Zero-dependency Python 3 health probe. Runs one-shot checks under the harness on session hosts, or as a standalone lick daemon on watcher-only appliances. | [`probe/`](probe/) | [`docs/FLEET.md`](docs/FLEET.md) |

```mermaid
flowchart TB
    subgraph clients["Your devices"]
        desktop["Desktop app (Compose)"]
        android["Android app (Compose)"]
    end

    subgraph controller["Controller ship (e.g. ~sampel-palnet)"]
        magent["%reins agent<br/>sessions, device list, task host, watchdog"]
    end

    desktop -->|"Eyre (HTTPS channel)"| magent
    android -->|"Eyre (HTTPS channel)"| magent

    subgraph host1["Session host ship (comet)"]
        c1["%reins agent"]
        h1["harness (Node daemon)"]
        k1["AI drivers (Claude Code / Antigravity / Hermes)"]
        c1 -->|"lick socket: .urb/dev/reins/reins.sock"| h1
        h1 -->|"spawns per account / ACP"| k1
    end

    subgraph watcher["Watcher-only ship (comet)"]
        c2["%reins agent"]
        p2["reins_probe.py --daemon"]
        c2 -->|"lick socket"| p2
    end

    magent <-->|"Ames: commands, session/task sync, health<br/>NAT traversal via sponsors, no port-forwarding"| c1
    magent <-->|"Ames"| c2

    k1 -.->|HTTPS| api["LLM APIs"]
```

The controller ship aggregates every authorized machine over **Ames**. Ames routes through each ship's sponsor and punches through NAT, so host machines need no public IP or port forwarding. The client speaks **Eyre** to one ship. On a host, `%reins` talks to its local **harness** (or watcher probe) over a **lick** socket at `<pier>/.urb/dev/reins/reins.sock`. Any ship can act as both controller and host at once.

For a single-machine setup, the stack collapses to one line:

```text
client -> Eyre -> %reins agent -> lick -> harness -> AI driver
```

## Features

- **Multi-agent sessions**: run Claude Code, Google Antigravity (Gemini via ACP), Hermes (OpenRouter via ACP), an optional line-mode shell, or the `echo` test driver on any machine in your cluster. Sessions support permission prompts with optional auto-allow, image attachments, slash commands, model and permission mode switches, message queuing, inject-now turns, general (no-project) sessions, and tool-free pure-inference mode.
- **Desktop workspace and cross-device sync**: arrange sessions in panes and tabs on desktop, drag sessions between tabs, switch quickly with **Go to anything** (`Ctrl+K`), and receive corner toasts for sessions waiting on you. Read state and starred/bookmarked sessions sync through the ship across all devices, keeping starred sessions pinned at the top and protected from finished-session sweeps.
- **Voice mode**: built-in offline speech-to-text and text-to-speech (sherpa-onnx), optional remote OpenAI-compatible STT/TTS server with automatic offline fallback, push-to-talk hold gesture on the composer microphone, hands-free voice loop, and optional Meta smart glasses integration.
- **Peer review and goal mode**: run automated multi-round peer reviews between Claude Code and Antigravity sessions (`/review`), or set a long-horizon goal (`/goal`) that keeps a Claude or Antigravity session working across turns until a judge marks it done or blocked.
- **Work safety and mobility**: file checkpoints with dry-run preview and rewind, session rollover to a fresh context, transcript handoff, full session moves (commits, uncommitted changes, and transcript) between machines, isolated per-task git worktrees, read-only Changes diffs, safe disk reclaim ("Free up space"), and read-only drain checks.
- **Unified Kanban board and collaborative Lattice sheets**: manage ad-hoc tasks, migrated feature requests, and collaborative workstreams backed by shared Lattice `fods` spreadsheets on one global 6-column Kanban board (`Parked`, `Queued`, `Working`, `Needs you`, `Review`, `Done`). Filter by sheet, project, or source, gate execution on explicit human `Ready` marks, enforce configurable workstream-wide concurrency (automatically isolating parallel runs in per-task git worktrees when concurrency exceeds `1`), freeze specs on start while flagging post-start collaborator edits for follow-up, and archive finished sheets to hide their cards automatically.
- **Schedules**: run saved prompts in fresh sessions on a timer (hourly, daily, every N hours, weekly) or on events (new mail in a watched connection or an HTTP webhook POST). Repeat an existing session on a schedule from its details. A run whose Claude account is at its usage limit can go on with other accounts you list. Supports quiet runs via a `[SILENT]` marker, failure streak tracking, and 20-run outcome history.
- **Service connections**: grant projects scoped access to IMAP/SMTP mail, Gmail (desktop OAuth), or plain environment secrets, with per-scope confirmation cards, recipient allowlists, and an audit log. Credentials stay on the host harness and never live in ship state.
- **Fleet dispatch, updates, and watchdog**: New Session ranks candidate machines and Claude accounts by resources, repo cleanliness, and remaining usage windows. Machines can be updated remotely, one at a time or all that are behind, paused, drained, or retired. Watchdog probes monitor host heartbeats and local services (`http`, `docker`, `systemd`, `path`, `disk`, `freshness`, `command`) on both full hosts and non-dispatchable watcher-only appliances.
- **Owners, members, and ship copy**: distinguish machine owners from session-only members, and copy projects, schedules, and secret-free connection records directly between ships.
- **`reins` CLI**: drive sessions from shells, cron jobs, or other agent sessions via `harness/bin/reins.mjs`.
- **Bounded history**: sessions retain their newest 5,000 log events (200 for shells). A daily sweep forgets finished sessions idle for 30 days, while keeping bounded snapshots of recently cleared sessions (`/x/cleared`, up to 50 entries for 7 days) for external readers.

## Security

A ship you allow into your cluster can start agents on your machines, and those agents run as your Unix user with access to your files, keys, and shell. Allowing a ship therefore grants it full access to your user account on every machine whose harness it reaches. Allow only ships you control.

Never commit keystores, setup tokens, ship `+code`s, `account-tokens.json`, `connections.json`, or `.mcp.json`. Keep harness configuration and secrets under `~/.config/reins/` at mode `600`.

## Prerequisites

- An Urbit ship and its pier path. A local fakezod works well for development.
- **Node.js 20 or newer** for the harness. See [`harness/README.md`](harness/README.md).
- **JDK 25** (a full non-headless JDK for desktop runs and Compose UI tests) and **Android SDK 35** (for Android builds). See [`client/README.md`](client/README.md).
- **Python 3** (standard library only) for `scripts/check-desk-guard.py` and the watchdog probe in `probe/`.

## Quick start

### 1. Install the `%reins` agent on a ship

The desk is self-contained. It bundles its own `lib/` and `mar/` files, so nothing needs to be copied from `%base`.

In the ship's dojo, create and mount the desk:

```hoon
|new-desk %reins
|mount %reins
```

From your shell, copy `desk/` into the mount (replace `<pier>`):

```sh
rsync -a --delete --exclude='.urb' desk/ <pier>/reins/
```

Back in the dojo, commit and install:

```hoon
|commit %reins
|install our %reins
```

A clean `|commit` confirms the desk compiled. Repeat on every ship joining the cluster, then authorize peers through the client's Machines screen or with `:reins &reins-admin [%allow ~othership]`.

See [`desk/README.md`](desk/README.md) for marks, scries, subscriptions, and state details, and [`RELEASING.md`](RELEASING.md#deploying-the-desk) for upgrading a running ship safely.

### 2. Start the harness

Point the harness at the same pier so it connects to `<pier>/.urb/dev/reins/reins.sock`:

```sh
cd harness
npm ci
REINS_PIER=<pier> npm start
```

Drivers default to `echo,claude-code`. Antigravity is enabled automatically when `agy` is found on `PATH`. Full configuration, accounts, connections, drivers, and the systemd user unit are covered in [`harness/README.md`](harness/README.md).

### 3. Run the client

Download a release from [GitHub Releases](https://github.com/nisfeb/reins/releases), or build from source:

```sh
cd client
# Desktop (requires a full JDK 25 and a display):
JAVA_HOME=<path-to-jdk-25> ./gradlew :composeApp:run
# Android debug APK (arm64-v8a):
ANDROID_HOME=<path-to-android-sdk> ./gradlew :androidApp:assembleDebug
```

Log in with your ship's URL and `+code`, then browse Machines, start sessions, or open Tasks and Schedules. See [`client/README.md`](client/README.md) for shortcuts, voice setup, and build details.

## Cluster operations

### Task manager

One ship is designated the **task host** and owns the canonical task list, which syncs to authorized peers over Ames. Each task has a project, an item description, a working directory, and an assignee (`device · agent · model`). On a global Urbit `@dr` tick interval (such as `~m30`), the host's behn loop prompts each open task's persistent session until it completes.

**Completion contract:** the first prompt instructs the agent to output a specific completion token when the task is finished. The host watches the session's output, flips the task to `done`, and ends the session as soon as that token appears. Later ticks send a short status nudge instead of repeating the full prompt. Because detection is a substring match, an agent that quotes the token completes the task early.

### Fleet dispatch

Pick a project in **New session** and reins suggests where to run it. The controller merges reports sent by each host's harness covering CPU cores, load, memory, disk space, repository state, and Claude account usage windows. Machines holding the project rank by free resources, preferring clean and up-to-date checkouts. Accounts rank by remaining usage, sorting rate-limited or stale accounts last. Hermes (OpenRouter) asks for confirmation and enforces a daily spend cap. Projects mapped to a `hoon-development` fleet set claim and reset their set when the session runs `reins ships`, and release it on end.

### Pausing and retiring machines

Each machine on a controller is `active`, `paused`, or `draining`. Change it from the Machines screen or with the admin poke `{"action":"set-device-state","ship":"~ship","state":"paused"}` (mark `reins-admin`).

- **Paused:** no new sessions or task runs start on the machine, schedules and feature requests targeting it wait, and starts arriving anyway are refused with `reins: the machine is paused; resume it first`. Live sessions carry on, active task sessions keep receiving nudges, and updates still reach the machine. Maintenance helper sessions (drain check, reclaim, harness update, harness settings, changes, backups, outbound handoff or move, and shell) still run. Inbound moves are refused.
- **Draining:** paused, plus a checklist in the app listing live sessions (with End), open tasks (with Reassign), and read-only drain-check warnings (unpushed branches, dirty or unmerged worktrees, running remote jobs, active file checkpoints).
- **Retired:** available once live sessions and open tasks are cleared and every drain warning is acknowledged. The controller unwatches and disallows the ship, drops its reports and session mirrors, disables its schedules, and stops its queued or running requests (`{"action":"forget-device","ship":"~ship","force":false}`). Force retire handles offline machines by skipping the checklist and cancelling open tasks. The task host cannot be retired until another ship is designated first.

A controller only starts sessions on itself or on ships in its device list. Machine states live on the ship where they were set, and any host whose own state is paused or draining refuses new work from every controller.

### Owners and members

Each machine distinguishes **owners** from **members**. Any allowed ship is a member and can run sessions. Owners can additionally send Claude setup tokens, manage service connections, edit harness settings, force harness updates, and modify ownership. A machine's own ship is always an owner and cannot be removed.

A machine with no explicit owners follows the legacy rule: its sole allowed ship is its owner, and if two or more ships are allowed, only the machine itself is an owner. Naming an owner makes the policy explicit. Manage owners from the Machines screen or with `{"action":"own","ship":"~ship"}` and `{"action":"disown","ship":"~ship"}` (add `"host":"~machine"` to manage a remote machine you own).

Key ownership rules:

- Adding an owner also allows that ship. Disallowing an owner removes it from owners.
- The last explicit owner cannot be disallowed while another ship remains allowed.
- The last remote owner cannot be disowned while two or more ships are allowed.
- Allowing a second ship on a machine with no explicit owners records the existing allowed ship as its owner.
- Retiring a machine removes it from owners without triggering these guards.
- Members cannot see other members' sessions.

When a session invokes `reins new`, it passes its own session key as its parent (validated on the host). The new session starts under that parent's controller so child sessions stay grouped with it. Without a parent, starts go to the machine's sole remote owner or run locally.

### Copying between ships

Project feature requests, schedules, and connection records copy directly from one ship to another without intermediate files. On the receiving ship, choose **Copy from ship** in Machines (or poke `{"action":"accept-copy","ship":"~sender"}`) to arm a one-shot copy window for one hour. On the sending ship, choose **Copy to ship** (or poke `{"action":"copy-to","ship":"~receiver"}`).

Copies carry at most 500 items of each kind and skip connections whose host is not the receiver or one of its devices. Secrets never travel in a copy, so copied connections arrive with status `unknown` until their credentials are entered on their host. Copied schedules arrive disabled, requests arrive held, and existing IDs or names on the receiver are never overwritten.

## Documentation

- **Agent (`%reins` desk):** [`desk/README.md`](desk/README.md) (currently **state 26**, **protocol 23**)
- **Harness daemon:** [`harness/README.md`](harness/README.md)
- **Desktop and Android client:** [`client/README.md`](client/README.md)
- **Fleet provisioning and watchdog:** [`docs/FLEET.md`](docs/FLEET.md)
- **Testing:** [`TESTING.md`](TESTING.md)
- **Releasing and deploying:** [`RELEASING.md`](RELEASING.md)
- **Coding-agent guide:** [`AGENTS.md`](AGENTS.md)
- **Design specs and build plans (historical):** [`docs/superpowers/specs/`](docs/superpowers/specs/) and [`docs/superpowers/plans/`](docs/superpowers/plans/)
