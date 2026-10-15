# reins

Command AI coding agents running across a cluster of your Urbit ships. A ship
runs the `%reins` Gall agent as the source of truth; a local harness bridges it
to AI CLI drivers (Claude Code, etc.); a desktop/mobile client drives it all
over Eyre. Sessions and a shared task list sync across every authorized ship.

## The three pieces

| Component | What it is | Lives in | Setup |
|-----------|-----------|----------|-------|
| **Agent** (`%reins`) | Gall agent on the ship. Owns sessions, the device list, and the synced task list. Talks to the harness over a **lick** socket, to other ships over **ames**, and to the client over **Eyre**. | [`desk/`](desk/) | below |
| **Harness** | Node daemon that connects to the agent's lick socket and runs the actual AI drivers (`echo`, `claude-code`), relaying spawn/send/output. | [`harness/`](harness/) | [`harness/README.md`](harness/README.md) |
| **Client** | Compose Multiplatform app (desktop + Android). Logs into your ship over Eyre, browses devices/agents, runs sessions, manages tasks. | [`client/`](client/) | [`client/README.md`](client/README.md) |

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

The master ship aggregates every authorized device over **ames**, which routes
through each ship's sponsor and punches through NAT, so devices need no public
IP or port-forwarding. The client only ever speaks **Eyre** to one ship. On a
device, the `%reins` agent reaches its local **harness** over a **lick** socket
(`<pier>/.urb/dev/reins/reins.sock`), and the harness spawns the AI CLI under
the selected account. Any ship can be both master and device at once.

For the quick single-machine case it collapses to one line:

```
client ──Eyre──▶ %reins agent ──lick──▶ harness ──▶ AI driver (claude-code / echo)
```

A single ship can run everything (agent + harness on the same machine, client
pointed at it). Multiple ships form a cluster: one is designated the **task
host**, and a ship-side loop periodically prompts each task's assignee.

## Prerequisites

- An Urbit ship (a fakezod is fine for dev) and its **pier** path.
- **Node** (for the harness), see [`harness/README.md`](harness/README.md).
- **JDK 17 + Android SDK** (for the client), see [`client/README.md`](client/README.md).

## Install the `%reins` agent on a ship

The desk is self-contained. It carries its own `lib/` (`default-agent`,
`dbug`, …) and `mar/` marks, so there's nothing to copy from `%base`.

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

`|commit` surfaces any build errors; a clean commit means it compiled. Repeat on
every ship that should join the cluster. All of them run the same agent, and
they authorize each other via the client's device list (or `:reins &reins-admin
[%allow ~othership]`).

> **Author's shortcut:** [`deploy.sh`](deploy.sh) automates the rsync + commit
> (and optional `--install`) but is hardcoded to this repo's `~zod`/`~tyr`
> fakezod piers and drives the dojo over **tmux** panes. Use the manual flow
> above for any other ship; adapt `deploy.sh` if you want the shortcut.

### Run the agent tests

In the dojo, after a commit:

```
-test /=reins=/tests ~
```

## Start the harness

Point the harness at the same pier so it finds the agent's lick socket
(`<pier>/.urb/dev/reins/reins.sock`):

```
cd harness
npm install
REINS_PIER=<pier> npm start
```

Drivers default to `echo,claude-code`. Full env vars, the systemd user unit, and
driver details are in [`harness/README.md`](harness/README.md).

## Run the client

```
cd client
# desktop (needs a non-headless JDK + display):
JAVA_HOME=<full-jdk> ./gradlew :composeApp:run
# Android debug APK:
ANDROID_HOME=<sdk> ./gradlew :composeApp:assembleDebug
```

Log in with your ship's URL and `+code`, then browse devices, start sessions, or
open the task board. Login, usage, the task manager, and the live e2e tests are
covered in [`client/README.md`](client/README.md).

## Task manager

The task host owns a list of action items, each with a **project**, an **item**,
and an **assignee** (`device · agent · model`). The list syncs to every
authorized ship over ames. On a global **tick** interval the host runs a behn
loop that prompts each open task's assignee to work. Designate the host and arm
the tick from the client's task board (the tick is an Urbit `@dr`, e.g. `~m30`).

**Completion contract:** the first prompt tells the agent to output the exact
token `%%reins-task-done%%` when the task is fully complete. The host watches
the bound session's output (locally over lick, remotely via its session mirror)
and flips the task to `done` (tearing the session down) the moment the token
appears. Later ticks send a short status-check nudge rather than re-issuing the
full instruction. Detection is a substring match, so an agent that *quotes* the
token completes the task early; if that bites, the upgrade path is a structured
report (MCP tool) instead of a token.

### Fleet dispatch

Pick a project in **New Session** and reins suggests where to run it. The controller ship merges the reports that each machine's harness sends: free cores, load, memory and disk for the machines, and the usage windows of each Claude account. Machines that hold the project are ranked by free resources, with a clean and current checkout ahead of a dirty or behind one. Accounts are ranked by the usage they have left, and an account that is rate limited or has stale data sorts last. The top machine and account are preselected and you can change either. Hermes (OpenRouter) is a costly option that asks for a confirmation and respects a daily cap. When the project has a hoon-development fleet set, the harness claims and resets it for the session and releases it after. Setup is in [`harness/README.md`](harness/README.md).

## Docs

- Design spec: [`docs/superpowers/specs/2026-06-10-reins-design.md`](docs/superpowers/specs/2026-06-10-reins-design.md)
- Fleet dispatch spec: [`docs/superpowers/specs/2026-10-12-reins-fleet-dispatch-design.md`](docs/superpowers/specs/2026-10-12-reins-fleet-dispatch-design.md)
- Build plans (historical, detailed): [`docs/superpowers/plans/`](docs/superpowers/plans/)
