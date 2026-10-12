# reins fleet dispatch: design

2026-10-12

Pick a project in the native client and reins suggests a machine (by free resources) and a Claude account (by usage left), then starts the session. Hermes on OpenRouter is a costly third option. Sessions on projects with a hoon-development fleet set get that set claimed and reset for them. This extends the 2026-06-10 design; everything there still holds unless this file says otherwise.

## Goals

- One place to drive both machines and both Claude accounts: the native client logged in to `~ricsul-bilwyt`.
- An account is no longer tied to a machine. Either account runs on either machine.
- Suggestions, not decisions: the client preselects the best machine and account and the user can override both.
- Hermes is available but guarded: a confirmation on every start and a daily USD cap.
- hoon-development fleet sets are handled per session without manual `fleet` commands.

## Non-goals

- A web UI. The native client stays the only UI.
- Moving a running session between machines.
- Syncing working trees between machines. reins only warns about unpushed or dirty copies.
- Automatic failover when an account hits its limit mid-session.

## Topology

```
~ricsul-bilwyt (management: %reins, stores reports, scores, serves the client)
   ├─ ames ─ comet on foundation ─ lick ─ harness ─ claude-code (any account), hermes
   │                                         └─ fleet CLI ─ hoon-development fake sets
   └─ ames ─ comet on the second machine ─ (same)
```

- Every ship runs the same `%reins` desk. `~ricsul-bilwyt` runs no harness, so it hosts no sessions. It is a controller only.
- Each machine runs one Groundwire comet booted with `--skip-attestation`. The comet runs `%reins` and is the machine's only real ship.
- The fake ships stay what hoon-development made them: per-project test sets on each machine, driven by the harness through the `fleet` CLI. They never run `%reins` for this feature and never talk to ricsul.

## 1. Harness

### Config

One file, `~/.config/reins/harness.json`, mode 600. It lives outside the repo, so it is never committed. Env vars from the old harness still work and override the file.

```json
{
  "pier": "~/gw/comet",
  "accounts": [
    { "id": "personal", "configDir": "~/.claude" },
    { "id": "work", "configDir": "~/.claude-work" }
  ],
  "projectRoots": ["~/software/personal", "~/software/groundwire"],
  "fleet": {
    "bin": "~/software/personal/hoon-development/fleet/fleet",
    "sets": { "lattice": "lattice-dev", "reins": "reins" }
  },
  "hermes": { "enabled": false, "bin": "hermes", "dailyCapUsd": 5, "openrouterKey": "" }
}
```

- An account id is the same string on every machine. That is how usage from two machines merges into one account.
- The user logs each account in once per machine: `CLAUDE_CONFIG_DIR=~/.claude-work claude /login`.
- The harness never searches for keys. `openrouterKey` ships empty for the user to fill in.
- A project maps to a fleet set through `fleet.sets`. A project missing from the map has no set.

### New lick event: `report`

```json
{"type": "report", "kind": "machine", "body": {...}}
```

| kind | body | sent |
|---|---|---|
| `machine` | `cores`, `load1` (×100, integer), `memTotalMb`, `memFreeMb`, `diskFreeMb` (home filesystem), `liveSessions`, `accounts` (configured account ids) | on hello, then every 60 s |
| `projects` | list of `name` (path under its root, e.g. `personal/reins`), `path`, `branch`, `dirty` (bool), `ahead`, `behind` (integers, 0 with no upstream) | on hello, then every 5 min, and after every session ends |
| `usage` | `account`, `windows`: list of `window` (`five_hour`, `seven_day`, `seven_day_opus`, `seven_day_sonnet`), `utilization` (0 to 100), `resetsAt` (unix seconds), `status` (`allowed`, `allowed_warning`, `rejected`); `at` (unix seconds) | whenever a session gets a `rate_limit_event`, merged per window |
| `spend` | `todayUsd` (×100, integer cents), `capUsd` (cents), `limitRemainingUsd` (cents or null) | on hello, every 5 min while Hermes is enabled, and after each Hermes turn |

Numbers are integers so the Hoon side parses them with `ni:dejs`. The harness keeps the latest `usage` per account in memory and resends it on hello. It holds no other state.

`projects` scans each root for directories containing `.git`, at most three levels deep, and runs `git status --porcelain=v2 --branch` in each. Scanning is skipped for a root that does not exist.

`spend.todayUsd` comes from OpenRouter's `GET /api/v1/key` (`usage` minus the value recorded at local midnight, kept in `~/.config/reins/spend.json`). If the endpoint fails, the last value is sent with the report unchanged and Hermes starts are refused until a fresh read succeeds.

### Claude driver

- `opts.account` names an account id. The driver passes that account's `configDir` as `CLAUDE_CONFIG_DIR` in the SDK's `env` option. An unknown account fails the start with a `failed` status naming it. No account means the first one in config.
- `rate_limit_event` messages become `usage` reports.
- The SDK's session id goes out once as an output block `{"claudeSession": "<id>"}`. It lands in the session log on the ship, which is enough to resume by.
- `opts.resume` (a Claude session id) is passed to the SDK's `resume` option.

### Hermes driver

- Type `hermes`, agent id `hermes`, meta `{"cost": "openrouter"}`. Discovered only when `hermes.enabled` is true.
- Runs `hermes acp` as a child process in the session's cwd and speaks the Agent Client Protocol (JSON-RPC over stdio): `initialize`, `session/new`, `session/prompt` per turn, `session/update` notifications become output events, `session/request_permission` becomes a reins permission request, `session/cancel` on kill.
- The start is refused with a `failed` status when `todayUsd >= capUsd` or the spend read is stale.

### Fleet sets

On start, when the project maps to a set:

1. `fleet --as <sid> claim <set> <sid>`. If the set is claimed by someone else, the session still starts, with a first output block saying the set is busy. It never forces.
2. `fleet --as <sid> reset <set> compiled` (falls back to the golden snapshot when there is no `compiled`).
3. The session gets `FLEET_WHO=<sid>` in its env, and a first prompt preamble naming the set, its ships and their HTTP ports (read from `sets.conf`).

When the session ends, for any reason: `fleet release <set>`. The harness releases claims it holds for dead sessions on startup.

The project for a session comes from `opts.project`. `sid` in these commands is rendered as `reins-<key>`.

## 2. `%reins` agent

### Types (`sur/reins.hoon`)

```hoon
+$  machine-report
  $:  cores=@ud  load1=@ud  mem-total=@ud  mem-free=@ud
      disk-free=@ud  live=@ud  accounts=(list @t)
  ==
+$  project-info
  [name=@t path=@t branch=@t dirty=? ahead=@ud behind=@ud]
+$  window  ?(%five-hour %seven-day %seven-day-opus %seven-day-sonnet)
+$  rate-status  ?(%allowed %allowed-warning %rejected)
+$  usage-window  [=window util=@ud resets=@da status=rate-status]
+$  account-usage  [account=@t windows=(list usage-window) at=@da]
+$  spend  [today=@ud cap=@ud remaining=(unit @ud)]
+$  report
  $%  [%machine machine-report]
      [%projects (list project-info)]
      [%usage account-usage]
      [%spend spend]
  ==
+$  host-report
  $:  machine=(unit machine-report)
      projects=(list project-info)
      usage=(map @t account-usage)
      spend=(unit spend)
      at=@da
  ==
```

The JSON parsers for `report` live in `lib/reins.hoon` and run under `+mule`, like the other harness parsers. A bad report is dropped with a printf.

### State and flow

- State 3 adds `own=host-report` (this ship's harness reports) and `reports=(map ship host-report)` (watched devices).
- A harness `report` event updates `own` and gives a `%reins-report` fact on a new path `/report`. A watcher gets the full `own` on watch.
- A ship that watches a device (`%watch-device`) also watches its `/report`, alongside `/inventory`. Facts update `reports`. Disallowing a device drops its entry.
- Account usage is merged across devices: for each account id, the entry with the newest `at` wins.

### Scoring (`lib/reins.hoon`, pure arms)

`+rank-machines`: given a project name and every device's `host-report`, return the devices that have the project, best first, each with its score and reasons.

- Required: the project is present and the device's harness is up.
- Sort key, in order: clean and `behind=0` first, then free memory fraction (`mem-free/mem-total`), then lowest `load1/cores`, then fewest live sessions.
- Reasons are short cords the client shows, e.g. `'dirty'`, `'3 behind'`, `'load 2.10 on 8 cores'`.

`+rank-accounts`: given the merged usage, return accounts best first.

- An account whose any window is `%rejected` and not yet reset is last, marked `'limited until <time>'`.
- Otherwise the lowest worst-window utilization wins.
- An entry with `at` older than 6 hours is marked `'stale'` and sorts after fresh entries with utilization under 80.
- Accounts named in a device's harness config but with no usage yet are ranked as utilization 0, marked `'no data'`.

### Scries (also JSON over Eyre)

- `/x/reports`: every device's `host-report`.
- `/x/suggest/<project>`: `{machines: [...ranked], accounts: [...ranked], hermes: {device, spend}|null}`. `<project>` is the project name with `/` written as `~`.
- `/x/projects`: the union of every device's projects: name, then per device its branch, dirty, ahead, behind.

### Kelvin

`desk/sys.kelvin` gains `[%zuse 408]`, so the desk runs on the current kernel without the deploy-time patch.

## 3. Client (native)

- New "New session" flow: pick a project from `/x/projects`, then the client reads `/x/suggest/<project>` and preselects the top machine and account. The user can change either. Then the agent: Claude Code (default) or Hermes.
- Each machine row shows its reasons. A project that is dirty, ahead or behind on a machine other than the chosen one shows a warning line, e.g. `foundation: 2 unpushed commits`.
- Hermes shows a cost badge. Starting it opens a dialog: `OpenRouter today: $1.20 of $5.00 cap. Start?` Over the cap, the start button is disabled.
- The start pokes `%start-session` with `opts` `{"account": ..., "project": ..., "model": ...}` and cwd set to the project's path on that machine.
- An `orphaned` or `failed` Claude session that logged a `claudeSession` id gets a Resume button. It starts a new session on the same host with `opts.resume`.
- Reports refresh live from the `/report` facts the ship relays. The client does no scoring.

## 4. Rollout

1. Rehearse on the `reins` fleet set (`~fus` as management, `~dux` as host with the echo harness and fake usage).
2. Boot a Groundwire comet with `--skip-attestation` on foundation. Install `%reins`, start the harness under systemd with the config above.
3. From the comet: `|hi ~tyr`, `|hi ~daplyd`, then `|hi ~ricsul-bilwyt`. A stock ship cannot make first contact with a Groundwire comet, so the comet always speaks first, and it may need its galaxy and star to know it before ricsul can reply.
4. Repeat steps 2 and 3 on the second machine.
5. `~ricsul-bilwyt`: back up the pier, then install `%reins`, then allow and watch both comets. Each comet allows ricsul. **Every step on ricsul needs the user's explicit go at that time.**

## Error handling

- A harness down: its device shows harness down, `rank-machines` drops it, and the last reports stay visible with their age.
- A report that fails to parse is dropped on the ship and does not touch state.
- An account at its limit mid-session: the session fails as today. The client shows the account as limited on the next suggestion.
- Fleet commands that fail: the session starts anyway, and the failure is its first output block. reins never runs `fleet --force`.
- OpenRouter unreachable: Hermes starts are refused, and Claude sessions are unaffected.

## Testing

- Hoon, offline (`scripts/offline-tests.sh`): report parsers (good, bad, missing fields), `+rank-machines` and `+rank-accounts` on fixed inputs (ties, stale, rejected, no data, project missing), state 2 to 3 migration, the `/report` watch and the device report flow in the agent suite.
- Harness (`npm test`): each report source against fixtures (a fake `/proc` reader, a temp git tree, a fake OpenRouter server), the account env passing with a stubbed SDK, the Hermes driver against a fake ACP process, the fleet claim and release order with a stub `fleet` script, and the cap refusal.
- Echo driver: gains `usage` reports with fixed numbers when `REINS_ECHO_USAGE=1`, so the e2e needs no real tokens.
- Client: suggestion decoding, the new session flow in the UI smoke tests, and the Hermes dialog.
- e2e (`scripts/fleet-e2e.sh`): `~fus` watches `~dux`, `~dux`'s harness sends reports, the client reads a suggestion for a project and starts an echo session on the suggested machine and account.
- Manual only: a real Claude session on each account (tokens), a real Hermes session (money), and the comet rollout.
