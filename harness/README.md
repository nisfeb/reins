# reins harness

A small Node daemon that bridges the local `%reins` urbit agent to local AI
agents over the pier's lick socket. It connects to the socket, announces the
drivers it can run, and then relays the ship's session requests (spawn, send,
permission decisions, kill) to the matching driver, streaming events back as
jammed nouns.

## Environment variables

| Variable        | Meaning                                                            | Default              |
| --------------- | ------------------------------------------------------------------ | -------------------- |
| `REINS_SOCKET`  | Full path to the lick socket (wins over `REINS_PIER`)              | —                    |
| `REINS_PIER`    | Pier path; socket becomes `<pier>/.urb/dev/reins/reins.sock`       | —                    |
| `REINS_DRIVERS` | Comma-separated driver list                                         | `echo,claude-code`   |
| `REINS_CONFIG`  | Path of the config file                                            | `~/.config/reins/harness.json` |
| `REINS_ECHO_USAGE` | Set to `1` and the echo driver emits fake usage for the session's account | unset |

One of `REINS_SOCKET` or `REINS_PIER` is required. `REINS_PIER` may also come from the config file.

## Config

The harness reads `~/.config/reins/harness.json`. Set `REINS_CONFIG` to use another path. The file holds a key for OpenRouter, so keep it at mode 600 (`chmod 600`). It lives outside the repo and is never committed. A missing file or field falls back to its default, and env vars win over the file. [`harness.example.json`](harness.example.json) is a full example.

| Field | Meaning | Default |
| --- | --- | --- |
| `pier` | Pier path, used when neither `REINS_SOCKET` nor `REINS_PIER` is set. The socket path `<pier>/.urb/dev/reins/reins.sock` must be under 108 bytes, so a Groundwire comet with a long name needs a short symlink, e.g. `~/piers/<name>` | none |
| `accounts` | List of `{ "id", "configDir" }`, one per Claude login | one account `default` at `~/.claude` |
| `projectRoots` | Directories scanned for git repos (three levels deep) | none |
| `fleet` | `{ "bin", "sets" }`: the `fleet` CLI and a map from full project name (`<root>/<path>`, as the client shows it, e.g. `personal/reins`) to fleet set | none |
| `hermes` | `{ "enabled", "bin", "dailyCapUsd", "openrouterKey" }` | disabled, `hermes`, 5, empty |
| `newProject` | `{ "bin", "root" }` | none (no new-project agent) |

The harness never searches for keys. `openrouterKey` stays empty until you fill it in.

## Accounts

An account id is the same string on every machine. That is how usage from two machines merges into one account, and how the client picks an account for a session. Log each account in once per machine:

```sh
CLAUDE_CONFIG_DIR=~/.claude-work claude /login
```

A session started with an account runs with that account's `configDir` as `CLAUDE_CONFIG_DIR`. An unknown account fails the start. With no account the first one in the config is used.

## Line-mode shell

Off by default. With `"shell": true` in `harness.json` the harness offers a `shell` agent; without it the agent is not advertised and cannot be started. It needs util-linux `script(1)` (for the pseudo-terminal) and uses `systemd-run --user --scope` when a user systemd is running.

A start is refused unless all of these hold: its controller is listed in `"shellControllers": ["~ship", ...]` (an empty or missing list refuses every start); its opts carry `"shell": true` (the app sets it; the task loop never does) and no `task`; and the start comes from a desk of protocol 10 or later, which keeps only the tail of a shell session's log.

The shell is one persistent `bash --noprofile --norc` in a pseudo-terminal, in the session's directory, with echo and prompts off and only `HOME`, `PATH`, `USER`, `LANG`, `TERM` and `SHELL` from the harness's environment. Each turn is written to a file in a private directory and sourced with stdin from `/dev/null`, then one marker (random per session, never shown) closes it, so heredocs, open quotes and reads stay inside the turn. A turn holding control characters other than tab and newline, or a line over 4000 bytes, is refused with a note. Output goes out as `{"shell": text}` blocks with terminal escapes and carriage returns stripped, each at most 64 KB; the rest is dropped with a note. A turn still running after `timeoutS` (start opts, default 60) gets a notice and is not stopped. Ending the session kills its systemd scope (or its process group), then every process tagged with the shell's id, walked again before SIGKILL. On start, the harness kills any shell whose harness is gone.

The ship keeps only the last 200 log entries of a shell session, hosted or mirrored, and never takes its first turn as the session's title. That limits what reins shows and stores in its state; the pier's event log still holds every poke and fact until it is truncated, so a shell's turns and output reach disk on both ships.

## Harness settings from the app

The `harness-config` pseudo-agent (listed in the inventory as "Harness settings") reads and sets four sections of `harness.json`: `claudeCaps`, `backups`, `shell` and `shellControllers`. It never reads back or changes any other key. Opts are `{"action":"get"}` or `{"action":"set", ...}` with any of the four sections. A section sent replaces that section whole, and `null` removes it. A set that turns the shell on must also carry `"confirmShell": true` and a non-empty list of canonical ship names in `shellControllers`. Every field is checked, and an unknown key refuses the whole request. The session sends one `{"harnessConfig":{...},"applied":[...],"restart":[...]}` output, then ends done or failed.

Only the machine's owner may use it, meaning its own ship or its only allowed ship. The desk nacks anyone else and marks the owner's start with `"owner": true`; a start without that mark (an older desk) is refused. The file is written to a unique temp file at mode 600, synced, renamed over the original, and the directory is synced too. A `harness.json` that is a symlink or not a JSON object is refused and left as it is. The caps and backups take effect at once, with daily caps counting for running sessions too. Turning the shell off takes effect at once (running shells go on). Turning it on needs a restart when the harness started with the shell off. When `harness.json` holds bad input, `loadConfig` says what it drops.

## New project

Session handoff moves a Claude Code transcript between machines or accounts through reins alone, with three pseudo-agents that ride the session routing (not in the inventory). `handoff-export` (opts `{account, cwd, claudeSession}`) reads `<configDir>/projects/<cwd slug>/<id>.jsonl` and the `<id>/` directory beside it (subagent transcripts), refuses over 20 MB, and emits `{"handoffChunk":{i,n,data}}` base64 chunks then `{"handoffReady":{n,sha256,bytes}}`. `handoff-import` (opts `{account, cwd, srcCwd, claudeSession, n, sha256}`) refuses when `cwd` (the project checkout) is missing here, takes the chunks as turns, checks the sha256, and writes the files under its account's project dir for `cwd`, moving each JSON line's `cwd` from `srcCwd`. `handoff-copy` (opts `{fromAccount, toAccount, cwd, claudeSession}`) does the same on one machine. A Claude session started with opts `note` logs it as `{"note":...}`.

Optional cost caps for Claude sessions go in `claudeCaps`: `{"perDayUsd": 5, "perSessionUsd": 1, "perDayTokens": 2000000, "perSessionTokens": 500000}` (any subset), plus `warnPct` (1 to 99, default 80) for the early note. Each turn's cost and tokens (from the SDK's result) count toward the session and the day (local midnight to midnight; the day's spend is kept in `claude-spend.json` beside the config, mode 600, while a cap is set; with none it is counted in memory only). At `warnPct` (80%) and at 100% of each cap the session logs a note once (a daily cap's once a day). A new turn over a cap is refused with a note carrying `"action":"override-cap"` and a running status detail `turn refused: over …`; a running turn is never stopped. Sending `/override-cap` lets that session go on, as does `"overrideCap": true` in its start opts. The claude-code agent's meta carries `caps` (the caps, today's spend and the day) and the harness re-sends its inventory after spend changes.

Claude Code sessions survive a harness restart. Each running one is kept in `sessions.json` beside the config (mode 600, rewritten through a temp file and rename on every change, so a crash leaves it current): its sid, agent, cwd, start opts with the current mode and model, the SDK session id, whether a turn was running, and any fleet claim it holds. A graceful stop (SIGTERM, or the update agent) ends those sessions without a terminal status. On start the harness lists them as live in its hello, so the ship keeps them running, then restarts each under the same sid with the SDK's `resume`, logs `{"note":"resumed after harness restart"}` (adding that the last turn was interrupted when one was), and sends no prompt. A fleet set keeps its claim (re-taken if free, never reset). A pending permission request is lost; the SDK asks again at the next tool use. A session that has not produced a turn's output after three resumes is dropped, and the ship marks it lost; an end from the ship drops a kept session at once.

With `newProject` set and its `bin` present, the harness offers a `new-project` agent (meta `{"kind":"scaffold"}`). Starting it with opts `{"name": "<name>", "github": false}` runs `new-project <name> --root <root>` without `TMUX`, and streams each line it prints. On success the harness adds `"<root basename>/<name>": "<name>"` to `fleet.sets` in this config file (written to a temp file and renamed, mode 600, other keys kept) and rescans projects at once. With `"github": true` it then makes a private `nisfeb/<name>` repo and pushes `master` over https with gh's credential helper; it refuses unless `gh api user` says `nisfeb`. A refusal (bad name, an existing project dir, or new-project exiting before its first `[n/9]` step) ends with a detail starting `refused:`. A run that fails or is ended after it began making things emits `{"newProject":{"cleanupEligible":true,"name":...}}` and its name is kept in `new-project-failed.json` beside the config; opts `{"cleanup": true, "name": ...}` run `new-project --cleanup` only for such a name, and the client offers Clean up only then. Ending the session sends SIGTERM to the run's process group.

## Hermes

Hermes is a second agent that runs `hermes acp` on OpenRouter, so it costs money. It is off by default. To enable it, set `hermes.enabled` to `true` and put your key in `hermes.openrouterKey`. The harness then offers the `hermes` driver and reports today's spend every 5 minutes.

`hermes.dailyCapUsd` is the daily limit. A start is refused when today's spend has reached the cap, or when the last spend read failed. Claude sessions are not affected. The client asks for a confirmation on every Hermes start and shows the spend against the cap.

## Fleet sets

When a session's project maps to a set in `fleet.sets`, the harness uses the hoon-development `fleet` CLI for it. On start it claims the set for the session, then resets the set to its `compiled` snapshot (or the golden one if there is none). The session gets `FLEET_WHO` in its env and a first prompt that names the set, its ships and their ports.

The holder is `reins-<tag>-<session key>`, where the tag names this harness by its pier's ship (a comet cut to its first and last words), so two harnesses on one machine never share holders.

When the session ends, the harness releases the claim. On startup it releases its own stale claims, those whose holder carries its tag; another harness's claims are left alone, and an old-format `reins-<key>` holder is logged, never released. The real `fleet claim` takes over a set whatever its holder, so the harness checks the claim file itself. A set held by anyone else is reported busy and left alone: no claim, no reset, and the session still starts with a first output that says so. The harness only releases claims it holds, and never runs `fleet --force`.

## Development

```sh
npm test           # full suite
npm run typecheck  # tsc --noEmit
REINS_PIER=~/piers/zod npm start
```

## Drivers

- **echo** — test double; echoes prompts back. Useful for end-to-end checks
  without an AI agent.
- **claude-code** — drives the locally-authenticated Claude Code via the
  Agent SDK. It uses the machine's existing Claude Code login; no API key
  needed.

## Running under systemd (user unit)

```sh
cp systemd/reins-harness.service ~/.config/systemd/user/
# Edit ~/.config/systemd/user/reins-harness.service:
#   set Environment=REINS_PIER=... (and WorkingDirectory) for this machine.
systemctl --user daemon-reload
systemctl --user enable --now reins-harness
```

Logs: `journalctl --user -u reins-harness -f`

## Remote update

The client's Devices → machine → **Update harness** starts an
`update-harness` session on that machine (not an advertised agent). The
harness, with no shell, a timeout and git that never prompts, refuses if
another session has a turn in flight (unless forced, which only the host or its sole allowed
controller may ask), if its checkout is not on master or has uncommitted
changes, fetches `origin master`, refuses anything but a fast-forward, and
when `harness/package-lock.json` changed refuses with "dependencies
changed; npm missing" where there is no npm, all before merging. It then
merges, runs `npm ci` if the lock changed, reports old → new and exits so
systemd's `Restart=always` brings it back on the new code. It never touches
vere or the comet.

Started with `{"whenIdle":true}` in its opts, the update does all of the
above up to the merge, then, while sessions work, says "update ready;
waiting for N working sessions" and asks again every 5 s; it merges and
restarts once none works. HEAD and the tree stay put while it waits, so
giving up (after 2 hours, failed) or a kill (killed) leaves the checkout
as a refused update does, with only `origin/master` moved. An older
harness ignores `whenIdle` and refuses as before.

Unless forced, a turn that starts during the fetch, merge or `npm ci`
holds the restart: the update says "update merged; waiting for N working
sessions to restart" and waits with no limit, since the tree is already
merged. A kill before the merge merges nothing; a kill after it leaves
the merge and never restarts. If `npm ci` fails after the merge, the
update fails saying node_modules is likely wiped and the harness was not
restarted. Its hello carries its version, checkout sha and the desk
protocol it expects (`src/version.ts`, equal to the desk's `++protocol`).

## Turns

Each agent session tells the ship its turn state, as a logged output `{"turn":"working"}`, `{"turn":"idle"}` or `{"turn":"unknown"}`, sent only on a change. A driver may report its turns itself (it declares `reportsTurns` and sends `turn` events): the Claude driver hands the SDK one prompt at a time (a message sent mid-turn runs as the next turn; an `inject` send option, unused so far, joins the running turn instead without opening one) and counts the prompts it has handed over less the results it has had, idle only at none, so queued prompts, a prompt released at a result under cost caps, and slash commands (each ends in a result; checked with SDK 0.3.173 for `/clear`, `/compact` and `/cost`) keep it right, and a prompt refused over a cap never opens a turn. For the other drivers the harness counts the same way: a send opens a turn and a `turn …` status closes one. A turn that stays silent (no output, permission request, usage or status) for 10 minutes is marked unknown and logged; any later sign of life marks it working again, and its result or the session's end marks it idle. Ending the session (kill) clears an unknown turn. A session's end marks it idle before its terminal status; a graceful stop marks each kept session idle, and on start every kept session is marked idle before it resumes (with no prompt). A remote update counts agent sessions working or unknown as busy; pseudo-agent sessions (an update, a handoff) have no turns and never count, so two updates never wait on each other. Idle Claude sessions resume after the restart.

## More

Design spec: [`../docs/superpowers/specs/2026-06-10-reins-design.md`](../docs/superpowers/specs/2026-06-10-reins-design.md)
