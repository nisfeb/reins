# reins

Command AI coding agents running across a cluster of your Urbit ships. A ship runs the `%reins` Gall agent as the source of truth. A local harness bridges it to AI CLI drivers such as Claude Code. A desktop and mobile client drives it all over Eyre. Sessions and a shared task list sync across every authorized ship.

## The three pieces

| Component | What it is | Lives in | Setup |
|-----------|-----------|----------|-------|
| **Agent** (`%reins`) | Gall agent on the ship. Owns sessions, the device list, and the synced task list. Talks to the harness over a **lick** socket, to other ships over **ames**, and to the client over **Eyre**. | [`desk/`](desk/) | below |
| **Harness** | Node daemon that connects to the agent's lick socket and runs the actual AI drivers (`echo`, `claude-code`), relaying spawn, send and output. | [`harness/`](harness/) | [`harness/README.md`](harness/README.md) |
| **Client** | Compose Multiplatform app (desktop and Android). Logs into your ship over Eyre, browses devices and agents, runs sessions, manages tasks. | [`client/`](client/) | [`client/README.md`](client/README.md) |

## Features

- **Sessions** on any agent of any machine in the cluster, with permission prompts, images in a turn, slash commands, and model and mode switches. The desktop app opens sessions in panes and tabs.
- **Task manager**: a synced task list whose host prompts each task's assignee on a timer until the task is done.
- **Schedules**: a saved prompt fired into a project on a cadence (hourly, daily, every N hours or weekly). Each run is a fresh session. Schedules live on your own ship. Open them from the clock button beside Tasks: the desktop rail, the phone's home bar, or the command palette.
- **Schedule outcomes**: a run is over at its first idle after its prompt, or when its session ends. The ship records it as reported, quiet, failed or skipped, with its last text, and keeps the last 20 runs. A new schedule asks for quiet runs: its prompt ends with "If there is nothing worth reporting, reply with exactly [SILENT].", and a run that answers only that marker is recorded quiet and its session is ended and cleared. A run with something to say flags its session `routine: <name>` until you send it a turn. A third failure in a row flags that run's session `routine failing: <name>`. A fire while the last run is still going is skipped. Old reported sessions are not tidied yet, so clear them as any other.
- **Feature requests**: write a request now and run it later. Start puts it in its app's queue, and each app runs its queued requests one at a time, each in a fresh session.
- **Fleet dispatch**: New Session suggests the machine and Claude account to use for a project. See [Fleet dispatch](#fleet-dispatch).
- **Changes panel**: a read-only view of a session's commits and diffs, read from the host's checkout.
- **Fleet update**: Update all updates every host's harness in turn. A single machine updates from its own screen. See [Remote update](harness/README.md#remote-update).
- **Accounts**: each machine's Claude logins, usage windows and setup-token login.
- **Session handoff** between machines or accounts, **cost caps** for Claude sessions, an optional **line-mode shell**, desk **backups**, and a **new project** scaffold. These are described in [`harness/README.md`](harness/README.md).
- **Log limits**: a session keeps its newest 5000 log events, on the ship and in the app. A shell session keeps 200 on the ship. When the app trims a log, it keeps the slash menu, the session's usage total and its latest status.
- **Forget sweep**: once a day the ship forgets finished sessions that have been idle for 30 days, with their logs.
- **Keyboard shortcuts** on desktop, listed in [`client/README.md`](client/README.md#keyboard-shortcuts).

### Network architecture

```mermaid
flowchart TB
    subgraph clients["Your devices"]
        desktop["Desktop app (Compose)"]
        android["Android app (Compose)"]
    end

    subgraph master["Master ship: control and aggregator (e.g. ~ricsul)"]
        magent["%reins agent<br/>sessions, device list, task host"]
    end

    desktop -->|"Eyre (HTTPS channel)"| magent
    android -->|"Eyre (HTTPS channel)"| magent

    subgraph dev1["Client ship / device (comet)"]
        c1["%reins agent"]
        h1["harness (Node daemon)"]
        k1["claude-code CLI"]
        c1 -->|"lick socket: .urb/dev/reins/reins.sock"| h1
        h1 -->|"spawns, per account"| k1
    end

    subgraph dev2["Client ship / device (comet)"]
        c2["%reins agent"]
        h2["harness (Node daemon)"]
        k2["claude-code CLI"]
        c2 -->|"lick socket"| h2
        h2 -->|"spawns, per account"| k2
    end

    magent <-->|"ames: commands + session/task sync.<br/>NAT traversal via sponsors, no port-forwarding"| c1
    magent <-->|"ames"| c2

    k1 -.->|HTTPS| api["Anthropic API"]
    k2 -.->|HTTPS| api
```

The master ship aggregates every authorized device over **ames**. Ames routes through each ship's sponsor and punches through NAT, so devices need no public IP or port-forwarding. The client only ever speaks **Eyre** to one ship. On a device, the `%reins` agent reaches its local **harness** over a **lick** socket at `<pier>/.urb/dev/reins/reins.sock`. The harness spawns the AI CLI under the selected account. Any ship can be both master and device at once.

For the quick single-machine case it collapses to one line:

```
client ──Eyre──▶ %reins agent ──lick──▶ harness ──▶ AI driver (claude-code / echo)
```

A single ship can run everything, with agent and harness on the same machine and the client pointed at it. Multiple ships form a cluster. One is designated the **task host**, and a ship-side loop periodically prompts each task's assignee.

## Security

A ship you allow can start agents on your machines, and those agents run as your Unix user. Allowing a ship into the cluster therefore grants it full access to your user account on every machine whose harness it can reach. Allow only ships you own.

## Prerequisites

- An Urbit ship and its **pier** path. A fakezod is fine for dev.
- **Node** for the harness. See [`harness/README.md`](harness/README.md).
- **JDK 25 and the Android SDK** for the client. See [`client/README.md`](client/README.md).

## Install the `%reins` agent on a ship

The desk is self-contained. It carries its own `lib/` (`default-agent`, `dbug`, and others) and `mar/` marks, so there is nothing to copy from `%base`.

In the ship's **dojo**, create and mount the desk:

```
|new-desk %reins
|mount %reins
```

From your **shell**, copy the desk into the mount (replace `<pier>`):

```
rsync -a --delete --exclude='.urb' desk/ <pier>/reins/
```

Back in the **dojo**, commit and install:

```
|commit %reins
|install our %reins
```

`|commit` surfaces any build errors. A clean commit means it compiled. Repeat on every ship that should join the cluster. All of them run the same agent. They authorize each other through the client's device list, or with `:reins &reins-admin [%allow ~othership]`.

Updating a running ship's desk is covered in [`RELEASING.md`](RELEASING.md#deploying-the-desk).

> **Author's shortcut:** [`deploy.sh`](deploy.sh) automates the rsync and commit, with an optional `--install`. It is hardcoded to this repo's `~zod` and `~tyr` fakezod piers and drives the dojo over **tmux** panes. Use the manual flow above for any other ship, or adapt `deploy.sh`.

### Run the agent tests

In the dojo, after a commit:

```
-test /=reins=/tests ~
```

[`TESTING.md`](TESTING.md) covers every suite.

## Start the harness

Point the harness at the same pier so it finds the agent's lick socket (`<pier>/.urb/dev/reins/reins.sock`):

```
cd harness
npm install
REINS_PIER=<pier> npm start
```

Drivers default to `echo,claude-code`. Full env vars, the config file, the systemd user unit, and driver details are in [`harness/README.md`](harness/README.md).

## Run the client

```
cd client
# desktop (needs a non-headless JDK + display):
JAVA_HOME=<full-jdk> ./gradlew :composeApp:run
# Android debug APK:
ANDROID_HOME=<sdk> ./gradlew :androidApp:assembleDebug
```

Log in with your ship's URL and `+code`, then browse devices, start sessions, or open the task board. Login, usage, the task manager, and the live e2e tests are covered in [`client/README.md`](client/README.md).

## Task manager

The task host owns a list of action items. Each has a **project**, an **item**, and an **assignee** (`device · agent · model`). The list syncs to every authorized ship over ames. On a global **tick** interval the host runs a behn loop that prompts each open task's assignee to work. Designate the host and arm the tick from the client's task board. The tick is an Urbit `@dr`, such as `~m30`.

**Completion contract:** the first prompt tells the agent the exact token to output when the task is fully complete. The host watches the bound session's output, locally over lick or remotely through its session mirror. It flips the task to `done` and tears the session down the moment the token appears. Later ticks send a short status-check nudge rather than re-issuing the full instruction. Detection is a substring match, so an agent that *quotes* the token completes the task early.

### Fleet dispatch

Pick a project in **New Session** and reins suggests where to run it. The controller ship merges the reports that each machine's harness sends. Those hold free cores, load, memory and disk for the machines, and the usage windows of each Claude account. Machines that hold the project are ranked by free resources, with a clean and current checkout ahead of a dirty or behind one. Accounts are ranked by the usage they have left, and an account that is rate limited or has stale data sorts last. The top machine and account are preselected and you can change either. Hermes (OpenRouter) is a costly option that asks for a confirmation and respects a daily cap. When the project has a hoon-development fleet set, the harness claims and resets it for the session and releases it after. Setup is in [`harness/README.md`](harness/README.md).

## Pausing and retiring machines

Each machine on the controller is active, paused or draining. Set it from the Machines screen, or with the admin poke `{"action":"set-device-state","ship":"~ship","state":"paused"}` (mark `reins-admin`).

- **Paused.** No new session or task run starts there: New Session and the task form stop offering it, the task host starts no new session for a task assigned to it (the task stays open and its card says it is held), and a schedule or feature request for it waits. The ship also refuses a start that reaches it anyway, such as one from a client that has not caught up, with `reins: the machine is paused; resume it first`. Sessions that already run carry on and can be sent turns and ended, a task whose session runs there keeps being nudged, and Update all still includes the machine. The helper sessions that place no new work still start: the drain check, reclaim, the harness update, harness settings, a session's changes and backups, a handoff or move that exports from the machine, and a shell, so you can push or tidy what the drain check found. A move that imports into it is refused. Resume puts it back.
- **Draining.** Paused, and the app shows a checklist for the machine: the sessions still live there, each with End; the open tasks assigned there, each with Reassign; and what would be left behind, from the harness's read-only drain check (branches with unpushed commits, checkouts with uncommitted or unmerged work, running remote jobs, file checkpoints of live sessions), as warnings to tick.
- **Retired.** Retire is offered once the first two lists are empty and every warning is ticked. The controller stops watching the machine, disallows it, drops its reports and forgets its mirrors of the machine's sessions, and the machine leaves the device list. The poke is `{"action":"forget-device","ship":"~ship","force":false}`, which the ship refuses while a session there is not finished or a task for it is open. Force retire, for a machine that is offline, skips the checklist and cancels the machine's open tasks. Either way, each schedule aimed at the machine is turned off and each feature request queued or running for it is stopped, both with a note that the machine was retired. Edit the schedule to another machine to turn it on again, and start the request again on another machine. The machine that is the task host is not retired, forced or not: the ship answers `reins: this machine is the task host; choose another task host first`. Nothing is deleted on the retired machine itself, and adding it again starts it active.

A session starts only on the controller's own machine or on a machine in its device list. A start for any other ship is refused with `reins: the machine is not a device here; add it first`, a schedule for it is skipped, a request for it is stopped, and the controller's task loop leaves a task for it open and unprompted. So a retired or disallowed machine does not come back through a stale client, a schedule or a re-opened task.

The states are kept on the ship they were set on. The task host follows its own, so the rule for tasks holds when the controller is the task host. A pause set on one controller is not known to another controller of the same machine, or to a task host that is not that controller. A machine does refuse new work while its own state, set on that machine, is paused or draining, whichever ship asks.

## Owners and members

Each machine has owners and members. A ship the machine allows is a member and can run sessions there. An owner can also log in a Claude account, add or change a connection, change the harness settings, force a harness update, and change the owners. The machine's own ship is always an owner and cannot be removed.

A machine with no explicit owners keeps the old rule. Its only allowed ship is its owner, and with two or more allowed ships only the machine's own ship is. Naming an owner makes the rule explicit. An upgrade changes nothing until you do.

Change the owners from the Machines screen, where each machine lists its owners and members, or with the admin poke `{"action":"own","ship":"~ship"}` or `{"action":"disown","ship":"~ship"}` (mark `reins-admin`). Add `"host":"~machine"` to change another machine you own. A machine that is not yours shows the lines but disables the buttons and says only an owner can use them. On a member's own app, the owner-only actions (log in an account, add a connection, harness settings, forced update) are disabled with the same reason.

The rules are these.

- Adding an owner also allows it.
- Disallowing an owner removes it from the owners.
- The last explicit owner cannot be disallowed while any other ship stays allowed. Own another ship first, or the empty-owners rule would hand the machine to that member.
- The last remote owner cannot be disowned while two or more ships are allowed, because that would leave nobody who owns the machine.
- Allowing a second ship on a machine with no owners set first writes the only allowed ship down as its owner, so it keeps the machine.
- Retiring a machine removes it from the owners, and the guards do not hold the retirement back.
- Members see nothing of other members' sessions.

A session that runs `reins new` passes its own key as its parent. The parent only counts when this machine hosts that session. The start then goes to the machine's controller for that parent session, so a session's children are listed with it. With no parent, the start goes to the machine's only remote owner, or runs on the machine itself.

### Copying between ships

Projects (the held feature requests), schedules and connection records move straight from one ship to another, with no file in between. On the ship that receives, choose **Copy from ship** in the Machines screen and name the sending ship, or poke `{"action":"accept-copy","ship":"~sender"}`. That arms one copy from that ship for an hour. Then, on the sending ship, choose **Copy to ship** and name the receiver, or poke `{"action":"copy-to","ship":"~receiver"}`.

A copy holds at most 500 of each kind, and a connection whose machine is not this one or one of its devices is skipped. The copy carries ids, names, hosts, grants, allowlists and confirm sets, and never a password or key. Those stay in each machine's `connections.json`, so a copied connection arrives as unknown and needs its secret entered on its machine. Schedules arrive turned off. A request arrives held. An entry whose id or name the receiver already has is not overwritten. The receiver's log lists what came across and what was skipped. The arm is spent by one copy and lapses after an hour.

## Docs

- Releasing and deploying: [`RELEASING.md`](RELEASING.md)
- Testing: [`TESTING.md`](TESTING.md)
- Adding and removing a fleet machine: [`docs/FLEET.md`](docs/FLEET.md)
- Original design spec, historical: [`docs/superpowers/specs/2026-06-10-reins-design.md`](docs/superpowers/specs/2026-06-10-reins-design.md). It describes the state-2 era. The desk is now at state 15 and protocol 14.
- Fleet dispatch spec: [`docs/superpowers/specs/2026-10-12-reins-fleet-dispatch-design.md`](docs/superpowers/specs/2026-10-12-reins-fleet-dispatch-design.md)
- Later specs (turn images, desktop workspace, device provisioning, scheduled runs): [`docs/superpowers/specs/`](docs/superpowers/specs/)
- Build plans (historical, detailed): [`docs/superpowers/plans/`](docs/superpowers/plans/)
