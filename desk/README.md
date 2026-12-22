# `%reins` Gall agent (desk)

`desk/` is the self-contained Urbit desk for `%reins`, the symmetric Gall agent that coordinates AI agent sessions, task lists, schedules, feature requests, service connections, and fleet health across a cluster of Urbit ships.

Current version: **state 26**, **protocol 23**.

## Architecture

Every ship in a cluster runs the same `%reins` agent, which can play both roles at once:

- **Controller role:** accepts client pokes and scries over Eyre, forwards session commands to host ships over Ames, mirrors remote session logs, aggregates machine health and dispatch reports, runs schedules and feature request queues, tracks watchdog heartbeats, and exposes bounded cleared-session snapshots.
- **Host role:** owns the local **lick** IPC socket at `<pier>/.urb/dev/reins/reins.sock`, receives events and reports from the local harness daemon (or watcher-only probe), enforces ownership and allowlist checks, and publishes `/inventory`, `/session/...`, `/report`, `/health`, and `/version` feeds to authorized controllers.

One ship in the cluster may also be designated the **task host**, running a behn timer loop that prompts each open task's persistent session until completion.

## Layout

| Path | Role |
| --- | --- |
| `app/reins.hoon` | Gall agent core (`state-0` through `state-26`, `on-poke`, `on-watch`, `on-peek`, `on-agent`, `on-arvo`, `on-load`) |
| `sur/reins.hoon` | Shared protocol types: sessions, commands, reports, tasks, unified task metadata, collaborative Lattice sheets, schedules, feature requests, connections, owners, copy, watchdog, and cleared-session snapshots |
| `lib/reins.hoon` | Protocol version (`++protocol`, currently `23`), JSON encoders and decoders, dispatch ranking, and helper functions |
| `mar/reins/*.hoon` | 22 custom marks for client pokes, inter-ship commands, and subscription facts |
| `tests/lib/reins.hoon` | Pure codec, ranking, and helper unit tests |
| `tests/app/reins.hoon` | In-process Gall agent unit tests driven via `lib/test-agent.hoon` |
| `desk.bill`, `sys.kelvin` | Desk manifest and kelvin version |

The desk bundles `lib/default-agent.hoon`, `lib/dbug.hoon`, `lib/skeleton.hoon`, `lib/test.hoon`, `lib/test-agent.hoon`, and standard marks (`bill`, `hoon`, `json`, `kelvin`, `mime`, `noun`, `txt`), so nothing needs to be copied from `%base`.

## Installation

Create and mount the desk in your ship's dojo:

```hoon
|new-desk %reins
|mount %reins
```

Copy `desk/` into the mount from your shell (replace `<pier>`):

```sh
rsync -a --delete --exclude='.urb' desk/ <pier>/reins/
```

Commit and install in the dojo:

```hoon
|commit %reins
|install our %reins
```

Authorize peers through the client's Machines screen or directly in the dojo:

```hoon
:reins &reins-admin [%allow ~sampel-palnet]
:reins &reins-admin [%watch-device ~sampel-palnet]
```

For upgrading a running ship safely with state backups and verification, see [`../RELEASING.md`](../RELEASING.md#deploying-the-desk).

## Security and ownership model

- **Allowlist (`allow`):** only ships in `allow` (and `our`) can subscribe to feeds or start sessions. Because a host's harness runs agents as the host's Unix user, allow only ships you control.
- **Owners vs. members (`owners`):** any allowed ship is a member and can run its own sessions. Owners can additionally manage ownership, store Claude setup tokens (`%login`), manage service connections, update harness settings, force harness updates, and designate a task host. The ship itself is always an owner. Members never see other members' sessions.
- **Secret pass-through:** Claude setup tokens (`%login`) and service connection credentials (`%connection-put`) are owner-only, forwarded straight over lick to the local harness, and never stored in agent state, scries, or logs.

## Pokes and marks

| Mark | Source | Purpose |
| --- | --- | --- |
| `reins-admin` (or `noun`) | Local ship | Allow/disallow, own/disown, watch device, set task host and tick, update harness, forget finished sessions (skipping starred), star/unstar sessions, pause/drain/retire devices, arm or send ship copies, restore state |
| `reins-do` | Local ship | Controller command envelope `[host cmd]` (start, send, inject, interrupt, answer permission, set mode/model/title, end, forget, login, connection secret ops) |
| `json` | Local ship | Owner-only JSON poke: routes `{"bridge": ...}` payloads from the same-ship Lattice sheet bridge (`created`, `error`, `rows`, `patched`, `stale`), and otherwise decodes `do` commands via `de-do:lib` |
| `reins-command` | Controller -> host | Inter-ship forwarded command |
| `reins-device-do` | Host -> controller | Device-initiated session operations from the `reins` CLI (`start` with optional parent sid, `send`, `interrupt`, `end`) |
| `reins-queue` | Local ship | Send or queue messages while a session works, edit, delete, reorder, send now, or adopt queue on restart |
| `reins-seen` | Local ship | Sync read progress (`[sid active]`) across clients |
| `reins-owners` | Owner -> host | Remote owner changing a host's `owners` set |
| `reins-copy` | Sender -> receiver | One-shot transfer of feature requests, schedules, and secret-free connection records |
| `reins-task-do` | Client / peer | Add, add-card, edit, update status (including `%parked`), set-ready, set-priority, prompt now, delete, or move tasks |
| `reins-sheet` | Local ship | Create, update, sync, or archive collaborative Lattice workstream sheets, and acknowledge or spawn follow-up cards for post-start spec edits |
| `reins-task` | Peer -> task host | Task-host routed task mutation |
| `reins-designate` | Controller -> host | Designate or stand down a task host, or update its tick interval |
| `reins-schedule` | Local ship | Add, edit, remove, toggle, run now, toggle quiet mode, or rotate webhook token for schedules |
| `reins-request` | Local ship | Legacy compatibility mark (`%add` creates a Parked draft card on the unified board; retired queue arms return an error) |
| `reins-connection` | Local ship | Put credentials, set per-project grants, confirmation scopes, recipient allowlists, rename, check, or remove service connections |
| `reins-watchdog` | Local ship | Configure per-host watchdog thresholds/roles (`%host` or `%watcher`) and mute or unmute host or check alerts |
| `handle-http-request` | Eyre | Unauthenticated `POST /apps/reins/hook/<token>` webhook trigger for event schedules (request body fenced as untrusted input) |

Additional fact-only marks carried on subscriptions: `reins-update`, `reins-inventory`, `reins-report`, `reins-health`, `reins-version`, and `reins-task-update`.

## Scry endpoints (`+on-peek`)

All JSON scries are read under `/gx/reins/.../json` (except `/x/export`, which returns a jammed noun under `/gx/reins/export/noun`).

| Path | Returns |
| --- | --- |
| `/x/inventory` | Local harness status (`up` or `down`) and agent descriptors |
| `/x/inventory/<ship>` | Cached harness status and agents for a watched device |
| `/x/devices` | Protocol version, `self` metadata (harness, state, owners), and watched devices list |
| `/x/watchdog` | Per-host watchdog configuration, latest check results, alert status, and active mutes |
| `/x/history` | 24-hour 5-minute health and usage samples per machine |
| `/x/usage` | Per-ship Claude usage windows and spend |
| `/x/sessions` | Hosted and mirrored sessions summary (metadata, turn state, spend, git state, attention, read marks) |
| `/x/session/<who>/<key>/log/<from>` | Session log events from sequence `<from>` onward (returns an empty JSON array `[]` if the session does not exist) |
| `/x/session/<who>/<key>/stamps/<from>` | Entry timestamps (`[{seq, at}]` in Unix ms) from `<from>` onward |
| `/x/cleared` | Bounded snapshots of recently cleared controlled sessions (up to 50 entries, 7-day TTL) for external readers |
| `/x/cleared/<since>` | Cleared-session snapshots with `cleared >= since` (Unix seconds) |
| `/x/queue` | Queued messages per session |
| `/x/tasks` | Synced tasks, latest task results, and additive unified Kanban `meta` fields |
| `/x/sheets` | Collaborative Lattice workstream sheets, live `latticeConnected` status, and per-sheet card counts |
| `/x/task-host` | Current task host, tick schedule, next fire time, and recent task-host notes |
| `/x/dispatch` | Fleet dispatch ranking data and per-project last start options |
| `/x/schedules` | Saved schedules, cadences, quiet settings, and recent run outcomes |
| `/x/requests` | Always returns `[]` for backward compatibility (requests migrated to unified `/x/tasks` on state-26 upgrade) |
| `/x/connections` | Secret-free service connection records, statuses, grants, and allowlists |
| `/x/connection-log/<id>` | Audit activity log for a connection, newest first |
| `/x/logins` | Latest secret-free Claude setup-token verification results |
| `/x/export` | Jammed agent state (`noun`) for live backups and `%restore-state` |

## Subscription paths (`+on-watch`)

| Path | Access | Facts |
| --- | --- | --- |
| `/inventory` | Allowed ships | Initial and updated `reins-inventory` |
| `/session/<who>/<key>[/<from>]` | Session controller or `our` | Replayed and live `reins-update` events plus side-channel `%json` git state and attention |
| `/sessions` | `our` | `%json` notifications when sessions are forgotten, read marks advance, or stars toggle |
| `/sheets` | `our` | `%json` intent facts for the same-ship Lattice bridge (`sheets-snapshot`, `create-sheet`, `patch-sheet`, `sync-request`, `unwatch-sheet`, and `batch` for multi-sheet wakes) |
| `/queue` | `our` | Initial and live `%json` queue state per session |
| `/tasks` | Owner or designator | `reins-task-update` snapshots/removals, `%json` task results, and additive `%json` task metadata updates |
| `/task-tick` | Allowed ships | `%json` task-host tick schedule updates |
| `/report` | Allowed ships | `reins-report` host telemetry and project/usage updates |
| `/health` | Allowed ships | `reins-health` machine metrics, `%json` owner views, and `%json` watchdog heartbeats |
| `/version` | Allowed ships | `reins-version` desk protocol and harness version |

## Testing and protocol guards

Every change to `desk/` must keep `++protocol` in `desk/lib/reins.hoon` aligned with `harness/src/version.ts`, `client/.../Version.kt`, and `probe/reins_probe.py`. Every mark under `desk/mar/reins/` requires a default-sample validation arm in `desk/tests/`.

```sh
# Protocol and mark guard (Python 3 stdlib)
python3 scripts/check-desk-guard.py

# Offline Hoon unit suites (requires vere)
scripts/offline-tests.sh

# Live ship test desk run
scripts/hoon-test-kit/hoon-test.sh <pier>
```

See [`../TESTING.md`](../TESTING.md) for the full test matrix and mutation testing instructions.
