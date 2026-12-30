# reins harness

A small Node daemon that bridges the local `%reins` urbit agent to local AI agents over the pier's lick socket. It connects to the socket, announces the drivers it can run, and relays the ship's session requests (spawn, send, permission decisions, kill) to the matching driver. Events stream back as jammed nouns.

## Security

A ship you allow into the cluster can start agents on this machine. Those agents run as your Unix user, with your files, keys and shell. Allowing a ship therefore grants it full access to your user account. Allow only ships you own.

## Environment variables

| Variable | Meaning | Default |
| --- | --- | --- |
| `REINS_SOCKET` | Full path to the lick socket. It wins over `REINS_PIER`. | none |
| `REINS_PIER` | Pier path. The socket becomes `<pier>/.urb/dev/reins/reins.sock`. | `pier` from the config |
| `REINS_DRIVERS` | Comma-separated driver list. Hermes, the shell, new-project, backups and the Changes agent come from the config instead. | `echo,claude-code` |
| `REINS_CONFIG` | Path of the config file. Every file the harness keeps beside the config moves with it. | `~/.config/reins/harness.json` |
| `REINS_ECHO_USAGE` | Set to `1` and the echo driver emits fake usage for the session's account. The fleet e2e uses it. | unset |
| `FLEET_HOME` | The `fleet` CLI's home, where the harness reads claim files and snapshots. | `~/fleet` |
| `HTTPS_PROXY` / `https_proxy` | When set, the harness turns on Node's own proxy support so its API requests (the token check) go through the proxy. | unset |
| `NODE_USE_ENV_PROXY` | Set to `1` and Node already heeds the proxy, so the harness leaves it alone. | unset |
| `REINS_CTL` | Path of the socket the `reins` command talks to. The harness sets it for its sessions. | `$XDG_STATE_HOME/reins/ctl.sock`, else `~/.local/state/reins/ctl.sock` |
| `CLAUDE_AUTOCOMPACT_PCT_OVERRIDE` | Passed to Claude Code sessions. When unset, the harness sets it to `80`, so a session compacts at 80% of the model's context window. A value you set is kept. | `80` |

One of `REINS_SOCKET` or `REINS_PIER` is required. `REINS_PIER` may also come from the config file.

Claude Code sessions also get `CLAUDE_CONFIG_DIR` (the account's `configDir`) and, when the account has a stored setup token, `CLAUDE_CODE_OAUTH_TOKEN`. A fleet session gets `FLEET_WHO`. Every Claude Code session gets `REINS_SID`, its own key, and `harness/bin` on its `PATH`, so it can run `reins`.

## Config

The harness reads `~/.config/reins/harness.json`. Set `REINS_CONFIG` to use another path. The file can hold an OpenRouter key, so keep it at mode 600 (`chmod 600`). It lives outside the repo and is never committed. A missing file or field falls back to its default, and env vars win over the file. When a field holds bad input, the harness logs what it drops. [`harness.example.json`](harness.example.json) is a full example.

| Field | Meaning | Default |
| --- | --- | --- |
| `pier` | Pier path, used when neither `REINS_SOCKET` nor `REINS_PIER` is set. The socket path `<pier>/.urb/dev/reins/reins.sock` must be under 108 bytes. A Groundwire comet with a long name needs a short symlink, such as `~/piers/<name>`. | none |
| `accounts` | List of `{ "id", "configDir", "email" }`, one per Claude login. `email` is optional. See [Accounts](#accounts). | one account `default` at `~/.claude` |
| `projectRoots` | Directories scanned for git repos, three levels deep. | none |
| `fleet` | `{ "bin", "sets" }`. `bin` is the `fleet` CLI. `sets` maps a full project name to a fleet set. The name is `<root>/<path>` as the client shows it, such as `personal/reins`. | none |
| `hermes` | `{ "enabled", "bin", "dailyCapUsd", "openrouterKey" }` | disabled, `hermes`, 5, empty |
| `antigravity` | `{ "enabled", "bin" }` | on where `agy` is found, found on `PATH` or in `~/.local/bin` |
| `newProject` | `{ "bin", "root" }` | none (no new-project agent) |
| `claudeCaps` | Cost caps for Claude sessions. See [Cost caps](#cost-caps). | none |
| `claudeModels` | The Claude models the app offers, as `[{"id": "claude-…", "label": "…"}]`, in place of the built-in list in `src/models.ts`. See [Models](#models). | the built-in list |
| `projectHosts` | Projects that live on another machine, reached over ssh. See [Project hosts](#project-hosts). | none |
| `backups` | `{ "sshTarget", "sshPort", "glob", "keep" }` for the controller's desk backups over ssh. `sshTarget` is `user@host`. `glob` must be `~/reins-bak-*`. `keep` defaults to 5. See [Desk backups](#desk-backups). | none (off) |
| `shell` | `true` offers the line-mode shell agent. See [Line-mode shell](#line-mode-shell). | `false` |
| `shellControllers` | Ships allowed to start a shell, such as `["~zod"]`. | none |
| `taskWorktrees` | `false` starts every task's session in the task's own directory, with no git worktree made for it. See [Task worktrees](#task-worktrees). | `true` |
| `autoAllowSeconds` | Automatically allow unanswered permission requests after this many seconds (10 to 540, or `null` for off). See [Harness settings from the app](#harness-settings-from-the-app). | `null` |
| `moveRemotes` | Host names a session move may push to and clone from, such as `["github.com"]`. See [Moving a session](#moving-a-session). | ssh remotes the project already has, and local paths |

The harness never searches for keys. `openrouterKey` stays empty until you fill it in.

Files the harness keeps beside the config, all at mode 600:

| File | What it holds |
| --- | --- |
| `account-tokens.json` | Each account's setup token |
| `connections.json` | Credentials and tokens for mail and secret service connections |
| `harness-sessions.json` | Claude Code, Antigravity and Hermes sessions kept across a restart. An older harness used `sessions.json`, which is read once when the new file is missing and never written. |
| `claude-spend.json` | The day's Claude spend, while a cap is set |
| `new-project-failed.json` | Names of failed new-project runs that may be cleaned up |
| `task-worktrees.json` | The task worktrees the harness made and has not yet removed |

## Accounts

An account id is the same string on every machine. That is how usage from two machines merges into one account, and how the client picks an account for a session. A session started with an account runs with that account's `configDir` as `CLAUDE_CONFIG_DIR`. An unknown account fails the start. With no account, the first one in the config is used.

There are two ways to log an account in.

**Interactive login.** Log each account in once per machine:

```sh
CLAUDE_CONFIG_DIR=~/.claude-work claude /login
```

**Setup token.** Run `claude setup-token` anywhere and paste the token into the client's Accounts panel for that machine and account. Only the machine's owner may send one. The desk refuses it from anyone else. The harness checks the token with the API before it stores it. It first asks the `api.anthropic.com` profile endpoint, which a full login token may read and which names the account. A setup token is scoped to inference and is refused there. The harness then makes a `count_tokens` request, which uses the same credentials as a turn but costs no usage. A refused token never replaces a working one. A token the API could not be asked about is stored only when the account has no token yet. A working token is stored in `account-tokens.json` beside the config, at mode 600. Each Claude Code session of that account then gets it as `CLAUDE_CODE_OAUTH_TOKEN`. The token is never logged and never leaves the machine.

A setup token cannot read the profile, so it cannot report whose account it is. Set `accounts[].email` so the Accounts panel can name it.

**Other accounts at a usage limit.** A Claude Code start may carry `"fallbackAccounts": ["id", ...]` in its opts. A schedule sends it when its form lists other accounts. When the CLI refuses the first turn over the account's usage limit, before any work was done, the harness starts again with the next listed account and gives it the same message. It logs a note, then `{"account":"id"}`, and the ship records that account as the session's. When every listed account is refused, the session ends as `failed`. A resumed conversation never switches, and neither does a session that has already done work, since its conversation belongs to the account it ran on.

A permission request for a `Write` over an existing file carries the change against the file's current text, in `__reins_diff`, with `__reins_replaces` set to `diff`. It is `unread` when the text cannot be shown: a file over 256 KB, a binary one, one the harness cannot read, or one outside the session's directory (links followed), so the request never puts a key or token kept elsewhere in the log. A new file has no `__reins_replaces`. The old lines in the diff go to the session log like the rest of the request.

## Connections

A connection is a mail account or a plain environment secret that sessions may use: a Fastmail (or any IMAP and SMTP) account with an app password, a Gmail account signed in through Google, or a named secret injected into a session's environment. Add one in the app's Settings > Connections, on the machine that should hold it. Only the machine's owner may add one. The desk forwards the fields to the harness and never stores them. The harness stores them in `connections.json` beside the config, at mode 600, then checks them (by logging in for mail accounts), and reports only `ok`, `failing` or `reauth` with a short reason. No password or token ever goes back to the ship.

The ship keeps the rest: each connection's name and status, and its grants. A grant gives one project (or chats without a project) a set of scopes on one connection: `read`, `organize` (mark, move, label), `draft` and `send` for mail, or `use` for a plain secret. A grant can ask the user first for any of its scopes. Sending also needs the grant's allowlist: exact addresses, whole `@domain`s, or `*`. A recipient off the list is refused before anyone is asked, and an empty list reaches no one.

When a session starts, the ship adds the grants for its project, for connections this machine holds. The harness keeps them only on a start from the owner. Mail grants attach a `mail` MCP server with the tools their scopes allow: `mail_accounts`, `mail_folders`, `mail_search`, `mail_read`, `mail_thread`, `mail_attachment`, `mail_mark`, `mail_move`, `mail_label`, `mail_draft`, `mail_delete_draft` and `mail_send` (with batch moves and marks, folder counts, and paged search). Mail text comes back fenced in `<mail-content>` and marked untrusted, since anyone can send mail. A tool whose scope needs confirming raises its own card, which auto-allow never answers. Attachments are saved under the session directory in `mail-attachments/`. Secret grants expose the configured value in the session's environment variable (refusing names reserved by the session runtime). Every mail call and secret injection is reported to the ship's connection activity log (`conn-audit`) without leaking mail text or secret values. Neither a reviewer session nor a tool-free inference session receives connections.

When an enabled event schedule waits on new mail in a connection, the controller asks the host harness to watch that inbox. The harness polls watched inboxes every two minutes and reports a `conn-mail` mark whenever new mail arrives; the watch set and last marks survive a restart.

Gmail needs an OAuth client of your own, of the Desktop type, with the Gmail API enabled. Put its consent screen "In production", or Google expires the sign-in after 7 days. Removing a Gmail connection revokes its token.

## Line-mode shell

Off by default. With `"shell": true` in `harness.json` the harness offers a `shell` agent. Without it the agent is not advertised and cannot be started. It needs util-linux `script(1)` for the pseudo-terminal. It uses `systemd-run --user --scope` when a user systemd is running.

A start is refused unless all of these hold:

- Its controller is listed in `"shellControllers": ["~ship", ...]`. An empty or missing list refuses every start.
- Its opts carry `"shell": true` and no `task`. The app sets `shell`, and the task loop never does.
- The start comes from a desk of protocol 10 or later, which keeps only the tail of a shell session's log.

The shell is one persistent `bash --noprofile --norc` in a pseudo-terminal, in the session's directory, with echo and prompts off. It gets only `HOME`, `PATH`, `USER`, `LANG`, `TERM` and `SHELL` from the harness's environment. Each turn is written to a file in a private directory and sourced with stdin from `/dev/null`. Then one marker closes it. The marker is random per session and never shown. Heredocs, open quotes and reads therefore stay inside the turn. A turn holding control characters other than tab and newline, or a line over 4000 bytes, is refused with a note. Output goes out as `{"shell": text}` blocks with terminal escapes and carriage returns stripped, each at most 64 KB. The rest is dropped with a note. A turn still running after `timeoutS` (start opts, default 60) gets a notice and is not stopped. Ending the session kills its systemd scope or its process group. Then every process tagged with the shell's id is killed, walked again before SIGKILL. On start, the harness kills any shell whose harness is gone.

The ship keeps only the last 200 log entries of a shell session, hosted or mirrored, and never takes its first turn as the session's title. That limits what reins shows and stores in its state. The pier's event log still holds every poke and fact until it is truncated. A shell's turns and output therefore reach disk on both ships.

## Harness settings from the app

The `harness-config` pseudo-agent (listed in the inventory as "Harness settings") reads and sets five sections of `harness.json`: `claudeCaps`, `backups`, `shell`, `shellControllers` and `autoAllowSeconds`. It never reads back or changes any other key. Opts are `{"action":"get"}` or `{"action":"set", ...}` with any of the five sections. A section sent replaces that section whole, and `null` removes it. A set that turns the shell on must also carry `"confirmShell": true` and a non-empty list of canonical ship names in `shellControllers`. Every field is checked, and an unknown key refuses the whole request. The session sends one `{"harnessConfig":{...},"applied":[...],"restart":[...]}` output, then ends done or failed.

`autoAllowSeconds` (a whole number from 10 to 540, or `null` for off) is auto-allow: a permission request nobody answers in that many seconds is allowed by the harness, once, never always, with a note in the session's log. A question (AskUserQuestion) is answered "No answer came in time. Go on with your best judgment." An answer from the app, the turn ending or the session ending first cancels it. It applies live, to requests asked from then on, and turning it off stops any still waiting.

Only the machine's owner may use it, meaning its own ship or its only allowed ship. The desk nacks anyone else and marks the owner's start with `"owner": true`. A start without that mark comes from an older desk and is refused. The file is written to a unique temp file at mode 600 and synced. It is renamed over the original, and the directory is synced too. A `harness.json` that is a symlink or not a JSON object is refused and left as it is. The caps and backups take effect at once, with daily caps counting for running sessions too. Turning the shell off takes effect at once, and running shells go on. Turning it on needs a restart when the harness started with the shell off.

## Desk backups

The controller ship's desk is backed up to `~/reins-bak-<yyyymmdd>-<hhmm>-<tag>` on the host that runs its pier. The app cannot reach that host. A harness with `backups` set reaches it over ssh in batch mode and offers a `backups` agent that lists the backups or prunes all but the newest `keep`. The remote commands are fixed or built only from validated names. The agent is listed only while backups are set up.

## Session handoff

Session handoff moves a Claude Code transcript between machines or accounts through reins alone, and nothing else: the project must already be checked out on the target, and uncommitted work stays behind. [Moving a session](#moving-a-session) carries the work too. Three pseudo-agents ride the session routing and are not in the inventory.

- `handoff-export` (opts `{account, cwd, claudeSession}`) reads `<configDir>/projects/<cwd slug>/<id>.jsonl` and the `<id>/` directory beside it, which holds subagent transcripts. It refuses over 20 MB. It emits `{"handoffChunk":{i,n,data}}` base64 chunks, then `{"handoffReady":{n,sha256,bytes}}`.
- `handoff-import` (opts `{account, cwd, srcCwd, claudeSession, n, sha256}`) refuses when the project checkout `cwd` is missing here. It takes the chunks as turns and checks the sha256. It writes the files under its account's project dir for `cwd`, moving each JSON line's `cwd` from `srcCwd`.
- `handoff-copy` (opts `{fromAccount, toAccount, cwd, claudeSession}`) does the same on one machine.

## Moving a session

A move takes a Claude session to another machine and leaves it resumable there with its work: its commits, its uncommitted changes and its conversation. The app drives it through two more pseudo-agents. Their ids begin `handoff-`, so the desk keeps none of the transcript they relay, and neither is in the inventory. A harness that can do this lists `move` among the `features` in the claude-code agent's meta, and the app offers a move only between two machines that both list it.

`handoff-move-export` runs on the source, with opts `{of: {controller, key}}` naming the session, and for a session that is no longer running also `{cwd, claudeSession, account}`. For a live session the harness uses its own record of where the session works, never the start's word for it.

1. It looks first and pushes nothing. The move is refused, with a `{"moveRefused":{"reason"}}` output and the reason in words, when the session is in the middle of a turn (`busy`), runs a background task or subagent (`background`), works under a project host root (`project-host`: that mapping is per machine, and its remote jobs would stay behind), is not in a git repository (`no-repo`), is on a detached HEAD (`detached`), has no git remote (`no-remote`), has a remote that is not allowed (`remote-not-allowed`), is filed where the target would not take it (`project-path`: more than three directories under its project root, or a directory name with anything but letters, digits, `.`, `_` and `-`), or has a transcript over 200 MB (`too-large`). Otherwise it sends `{"movePreflight":{...}}` with the remote URL, branch, head, whether the tree is dirty, whether the branch has commits to push, and `untracked: {count, first}`: how many untracked files will be carried and the first 20 paths. Those files leave the machine without ever having been committed, so the app shows the list before the user confirms. The look holds nothing: the session takes turns as before until `go`, and a second look at a session a move already has is refused.
2. On the turn `go` it carries the work. The session must be idle then (it is looked at again), and from here until the move is done or has failed it takes no turn: a message sent to it is answered with a note and not delivered. A move between `go` and its end also holds a harness restart, as a working session does. The session's branch is pushed when the remote lacks commits of it, with a plain push that is never forced. If the remote rejects it, the move stops there and nothing else is pushed. If the working tree differs from HEAD, the tree is committed and pushed to `reins/move/<session key>` on the remote (the key's letters and digits). That commit holds tracked and untracked files and no ignored ones. It is built in a temporary index and with `git commit-tree`, and pushed by its sha, so no branch or ref is made in the user's repo. The branch, HEAD, index, stash and `git status` are read before and after, and any difference stops the move before a push. It then sends `{"moveCarried":{"work":{...}}}` and `{"moveTranscript":{n,sha256,bytes,window}}`.
3. The transcript follows as `{"handoffChunk":{i,n,data}}` outputs, `window` at a time. The turn `more` asks for the next few. It is read from disk a block at a time, once for the checksum and once to send, and is never held in memory.
4. On the turn `done` the session on the source is ended for good, and a fleet set it held is released as on any end. The app sends `done` only after the session on the target has come up. The turn `abort`, ending the export, or 30 minutes with no turn stops the move instead: the temporary branch is deleted from the remote and the session takes turns again, exactly as it was. `abort keep` leaves the temporary branch, for a restore that did not match.

`handoff-move-import` runs on the target, with opts `{account, claudeSession, srcCwd, n, sha256, bytes, work}`, the last three and `work` as the export sent them. Every field is checked before any of it reaches git.

1. It gets the project ready. A project that is missing is cloned from the same remote URL under a project root: the root with the same name as on the source when there is one, else the first. Otherwise it is fetched, from the remote of the checkout that has that URL. No remote is ever added.
2. The session's branch is checked out at the session's head. The main checkout is used when no live session works in it and it is clean, on that branch and not ahead of it (it is fast-forwarded when behind). Anything else gets a new worktree beside it, `<repo>-move-<tag>`, on the session's branch when that is free, else on a new branch `move/<tag>` made from the session's head. Nothing that exists is overwritten, reset or removed.
3. The uncommitted work is restored as uncommitted changes: modified and deleted files unstaged, new files untracked. What was staged on the source comes back unstaged. The tree the restored directory would commit is compared with the source's. When they match, the temporary branch is deleted from the remote. When they do not, the import fails with `{"moveFailed":{"reason":"restore-mismatch","tempLeft","cwd"}}` and the temporary branch stays on the remote.
4. It sends `{"movePrepared":{cwd,top,how,branch,restored,note}}`, where `how` is `clone`, `checkout`, `worktree` or `there` (a place an earlier try of the same move left ready), then takes the chunks as turns. Each is appended to a file under the account's project dir for `cwd`, at mode 600. When all are in and the sha256 matches, the files are unpacked through temporary files, with each JSON line's `cwd` moved from `srcCwd`, checked against any transcript already there (it is replaced only by one that holds all of it), and renamed into place. A failure, or ending the import, removes the partial file.

The app then starts a Claude session on the target in `cwd`, resuming the conversation on the account the user picked, with `"sayReady": true` in its opts. A Claude session started with that opt sends a `running` status with detail `ready` once the CLI has answered the SDK's init. A resume of a conversation that is not there fails instead, without a message ever being sent. The app sends `done` to the export only after that status.

When the transcript is over the cap, the app offers to continue in a fresh session there. The export is started with `"fresh": true`: on `go` the session writes its handoff summary as for a [rollover](#rollover-and-background-tasks), the work is carried the same way, and `{"moveSummary":{"preamble"}}` comes in place of a transcript. The app starts the new session on the target with that preamble.

What does not move: file checkpoints, so rewind history starts fresh on the target; background tasks and remote jobs, which is why they refuse the move; and the Claude login, since the target uses its own account.

### Which remotes a move may use

A move pushes to and clones from only a remote the project already has. `moveRemotes` in `harness.json` lists the host names allowed, such as `["github.com"]`, on each machine for itself. When it is unset, the default applies: a remote that is a local path is allowed, and an `ssh://` or scp-style remote is allowed when its host is already a remote of the same repository or of the harness's own checkout. For a push or a fetch that is true of any ssh remote the project has. For a clone of a project that is missing, it means the host must be one the harness's own checkout uses. An `https://` remote is used only when its host is listed. A URL of any other kind is always refused. A remote that is not allowed is refused before it is contacted.

Limits to know about: the session's repository must be on a branch; a branch name outside letters, digits and `._/+@-` is refused; staging is not carried; a nested repository or a submodule with changes of its own is carried only as its commit; and clean and smudge filters do not run (the harness never runs a repo's filters), so files tracked by Git LFS are carried as they are on disk and a clone made by a move holds LFS pointers until `git lfs pull` is run. A worktree a move made stays until the user removes it; [Free up space](#free-up-space) offers it once it is clean and merged.

A Claude session started with opts `note` logs it as `{"note":...}`.

## Project hosts

A project can live on another machine and still be worked on from this one. `projectHosts` in `harness.json` maps a local root, usually an sshfs mount, to an ssh target:

```json
"projectHosts": [
  { "root": "~/mnt/remote-projects", "ssh": "user@remote-host", "port": 22, "remoteRoot": "/home/user/projects" }
]
```

A Claude session started in a directory under `root` still runs on this machine, on this machine's Claude login. It reads and edits files through the mount. Only shell commands cross to the other machine, through four tools the harness gives the session:

- `remote_exec` runs a command over ssh in the directory there that matches the session's, in a login shell, and returns its exit code and output. It stops at `timeout_seconds` (120 by default, 30 minutes at most); the other machine enforces the limit itself, so a command cut off does not run on there.
- `remote_job_start` starts a long command detached. Its log and exit code are kept on the host under `~/.cache/reins-jobs/<id>`, so the job outlives the ssh link, the session and a harness restart. Jobs older than two weeks are removed when a new one starts.
- `remote_job_status` says whether a job runs or has finished, with the end of its log, and with `wait_seconds` (10 minutes at most) waits for it first.
- `remote_job_stop` sends TERM to the job's process group.

When a job ends, the session is told in a turn of its own, with the exit code and the end of the log, unless it had already asked and seen the end. The harness watches each job with one idle ssh, and keeps the ids of the watched jobs with the session, so a session resumed after a restart watches on. A watch never holds an update or a restart. It ends after a day.

Each call asks for permission like any other tool, under the session's permission mode. The session's system prompt carries a note with the mapping and these rules for as long as it lives, a resume included.

Three guards come with it:

- **The other machine's Claude stays its own.** The tools refuse any command that runs the `claude` CLI or touches Claude or Anthropic credentials there, and a hand-written `ssh` to the host that does so is refused too. ssh is started with no `ANTHROPIC*` or `CLAUDE*` variable in its environment and with `SendEnv` cleared, so nothing of this machine's Claude login is sent.
- **The project's toolchain never runs here on its files.** A Bash command that runs one of the `guard` programs in a directory under `root` is refused, with a pointer to `remote_exec`. The default list is poetry, pipenv, uv, pip, pip3, pytest, tox, npm, pnpm, yarn, docker, docker-compose, podman, make, go and cargo; `"guard": [...]` replaces it. The directory is followed through `cd`, so a local copy elsewhere is left alone. This is a guard against mistakes, not a sandbox.
- **The mount must answer.** A new session under a root that is not a mount point, or whose mount hangs, fails at once and says so. A resumed session waits up to 10 minutes for it. `"mounted": false` turns the check off for a root that is not a mount. The harness asks after each mount every minute and lists the hosts, with whether each is up, in the claude-code agent's meta (`hosts`); the app's Machines screen shows a line for each one that is down.

The session's git trusts the repos under `root` (a mount shows the other machine's owner on every file, which git otherwise refuses as dubious ownership). The trust rides the session's environment; no config file is written. Git through an sshfs mount is slow, seconds for a status, so the note steers tree-walking git to `remote_exec`.

The repos right under `root` are listed as projects, named `<root's name>/<repo>`, with no git state: a status of every repo through the mount is not worth its cost. `"list": false` leaves them out. The app's session list has a chip for each group of projects (from the project's root, or from the directory a session's own sits in), once there are two or more groups. A `projectRoots` entry under a host root is dropped with a warning, since scanning it as a local root would stall the harness when the mount hangs.

For the mount itself, a systemd user unit with `reconnect` keeps it up across network drops, and `idmap=user` shows the files as yours:

```ini
# ~/.config/systemd/user/mnt-remote-projects.service
[Unit]
Description=sshfs mount of remote project tree
After=network-online.target

[Service]
ExecStart=/usr/bin/sshfs -f -p 22 -o reconnect,ServerAliveInterval=15,ServerAliveCountMax=3,idmap=user user@remote-host:/home/user/projects %h/mnt/remote-projects
ExecStop=/usr/bin/fusermount3 -u %h/mnt/remote-projects
Restart=always
RestartSec=10

[Install]
WantedBy=default.target
```

## Rollover and background tasks

A long Claude session can carry on in a fresh one. A start whose opts carry `rolloverFrom` (the old session, as `<controller>/<key>`) has the harness ask the old session for a handoff summary, end it, and start the new one in the same directory with that summary ahead of its first message. Nothing else is copied; the old transcript stays on disk. When no summary comes within 10 minutes, or the old session is not a live Claude conversation of the same controller, the new session fails and the old one is left as it was. The app offers it in a session's details ("Continue in a fresh session") and suggests it once a session passes 6000 events.

A running background task or subagent can be stopped alone: the turn `/stop-task <id>` (the id its subagent block carries) is taken by the harness itself, opens no turn, and stops that one task through the SDK. The app's strip of running tasks has a stop on each line.

## Models

The claude-code agent lists the models it offers in its inventory meta, as `models: [{"id","label"}]`, in menu order with `default` first. The app's model pickers show the models every machine lists, merged, so a new model needs only a harness update, never an app release. The built-in list is `CLAUDE_MODELS` in `src/models.ts`. `claudeModels` in `harness.json` replaces it on one machine, with no update at all; entries that are not a model id with a label are dropped, and `default` stays first. An app older than v0.2.60 keeps its own list, and a harness older than v0.2.60 lists none, which leaves the app on its own built-in list. Any model needs a bundled SDK that can run it.

## Cost caps

Optional cost caps for Claude sessions go in `claudeCaps`: `{"perDayUsd": 5, "perSessionUsd": 1, "perDayTokens": 2000000, "perSessionTokens": 500000}` (any subset). Add `warnPct` (1 to 99, default 80) for the early note. Each turn's cost and tokens, from the SDK's result, count toward the session and the day. The day runs from local midnight to midnight. While a cap is set, the day's spend is kept in `claude-spend.json` beside the config, mode 600. With no cap it is counted in memory only.

At `warnPct` and at 100% of each cap, the session logs a note once. A daily cap's note comes once a day. A new turn over a cap is refused with a note carrying `"action":"override-cap"` and a running status detail `turn refused: over …`. A running turn is never stopped. Sending `/override-cap` lets that session go on, as does `"overrideCap": true` in its start opts. The claude-code agent's meta carries `caps`, which holds the caps, today's spend and the day. The harness re-sends its inventory after spend changes.

## Kept sessions

Claude Code, Antigravity and Hermes sessions survive a harness restart. Each running one is kept in `harness-sessions.json` beside the config. The file is mode 600 and is rewritten through a temp file and rename on every change, so a crash leaves it current. It holds each session's sid, agent, cwd, start opts with the current mode and model, the SDK session id or the ACP session id, whether a turn was running, any fleet claim it holds, and what its checkpoints need (see "Checkpoints and rewind"). An older harness used `sessions.json`. Its entries are read once when `harness-sessions.json` is missing, and it is never written.

A graceful stop (SIGTERM, or the update agent) ends those sessions without a terminal status. On start the harness lists them as live in its hello, so the ship keeps them running. It then restarts each under the same sid with `resume` set to its conversation and logs `{"note":"resumed after harness restart"}`. The note adds that the last turn was interrupted when one was. No prompt is sent. A fleet set keeps its claim, re-taken if free and never reset. A pending permission request is lost, and the agent asks again at the next tool use. An Antigravity or Hermes session that has not logged its ACP session id yet has nothing to resume, so a restart still ends it. A session that has not produced a turn's output after three resumes is dropped, and the ship marks it lost. An end from the ship drops a kept session at once.

## Worktree cleanup

Agents make git worktrees and never remove them. Claude Code makes its own under `.claude/worktrees`, and an agent may run `git worktree add` anywhere. Each holds a full build. When a session is ended on purpose, the harness removes the worktrees of its repo that were made while it ran, if nothing would be lost. A worktree is removed only when it is clean, its commits are already on the main worktree's HEAD, and no process is working in it. A worktree that another live session of the same repo could have made is left alone, and so is one that holds a file another live session could rewind. The harness records the repo's worktrees at a session's start, and a kept session keeps that record across a restart.

## Checkpoints and rewind

Every Claude session runs with the SDK's file checkpointing on. The CLI backs up each file before one of its edit tools (Write, Edit, MultiEdit, NotebookEdit) changes it, and can put those files back as they were before any user message.

For each user message the session takes, it sends a `{"checkpoint":{"id","n","h"}}` output. `id` is the message's uuid, which the harness sets itself and the CLI says back when it takes the message (`--replay-user-messages`). `n` counts the session's checkpoints, across restarts. `h` ties the checkpoint to the user turn the ship logged: it is FNV-1a (32 bits, eight hex digits) over the UTF-16 units of the trimmed text the user sent, before any preamble the harness adds. A turn the harness takes itself, or refuses over a cost cap, gets no checkpoint.

A rewind is two turns that the harness takes itself. Neither opens a turn of the model's.

- `/rewind <id>` is a dry run. It sends `{"rewind":{"id","preview":{"canRewind","filesChanged":[...],"files":N,"insertions":N,"deletions":N,"error"?}}}`. `filesChanged` names at most 50 files, and `files` counts them all.
- `/rewind <id> confirm` restores the files. It sends `{"rewound":{"id","n"?,"files":N,"filesChanged":[...],"insertions":N,"deletions":N,"skippedLinks"?}}`, where `filesChanged` names at most 10, or `{"rewound":{"id","error"}}`. A note line says the same to the user.

Both are refused while a turn or a background task of the session is running, since its tools would race the restore. No turn starts until a rewind is over. A bare `/rewind` is not a control turn and goes to the CLI as before.

What a rewind restores, and what it does not:

- It restores the files the session's own edit tools changed since the checkpoint. A file made since then is removed, and a file deleted by an edit tool comes back.
- It does not undo what a shell command did. Files written by Bash, a build, `git checkout` or a formatter are not tracked.
- It does not touch git: commits, branches and the index stay as they are.
- It does not rewind the conversation. The model still remembers its later work, so the harness puts a `[reins]` line ahead of the next message it gets. The line says which message the files went back to and names up to 10 of the restored paths. A restart before that message keeps the line.
- A tracked path that has become a symlink, or whose directory has moved, is left alone and counted in `skippedLinks`.

### Peer review

The turn `/review [neon|claude] [pr=N] [base=REF] [rounds=N] [comment=off] [focus...]` on a Claude or Antigravity session starts a peer review, and `/review stop` ends one. The harness takes both itself, and neither is sent to the agent. On any other agent the text goes to the agent as usual.

The reviewer is the other family's agent on the same machine: Neon (Antigravity) for a Claude session, Claude for an Antigravity one. `neon` or `claude` picks one. The reviewer runs in the session's directory, is never relayed to the ship, and cannot write. Neon runs in plan mode. Claude runs in default mode with no Write, Edit, MultiEdit, NotebookEdit, Task, Agent, Bash, WebFetch or WebSearch tools, and with no CLAUDE.md, settings, plugins, skills or MCP servers. The harness answers every permission request the reviewer makes. It allows reading and searching files inside the repository, with symlinks followed to where they lead. It denies every command, and everything else. No card reaches the user.

A round goes like this:

1. The reviewer gets the diff from the merge base to the working tree, including uncommitted and new untracked files. It also gets the PR's title and body when `pr=N` is given, and the project's CLAUDE.md and AGENTS.md. The base is `base=`, else the PR's base branch, else the remote's default branch.
2. It answers with a fenced `review` block of JSON holding a verdict, a summary and numbered findings. An answer with no readable block is asked for once more and then ends the review as failed.
3. Findings still open go straight to the session as its next turn. When every turn of the session is over, the reviewer gets the agent's reply and what changed in the tree since its last look, and answers again.
4. The review ends on a pass (or minor findings only), at the round cap (`rounds`, 3 by default, 6 at most), on `/review stop`, or when either side fails or ends. A pass with `pr=N` posts one PR comment through `gh pr comment`, unless `comment=off`.

Each change in a review's state goes to the session's log as `{"review":{"id","reviewer","model"?,"round","rounds","status","verdict"?,"summary"?,"findings"?:[{"id","severity","file"?,"line"?,"issue","fix"?,"status"?}],"pr"?,"comment"?,"detail"?}}`. `status` is one of reviewing, author, pass, cap, stopped or failed. The app shows the latest block of each round. A review does not survive a harness restart.

The backups live under the account's config directory, in `<configDir>/file-history/<SDK session id>/`, one file for each version of each tracked file. The transcript holds the index. They are not in the project, the worktree or the temp directory, so no cleanup of those removes a backup. A resumed session can still rewind to a checkpoint from before the restart. A session handed off to another account or machine cannot: the transcript moves and the backups do not, so a rewind there says there is no checkpoint.

The harness never removes a session's backups when the session ends, is killed or rolls over. They stay for a later resume. "Free up space" offers them once they are 30 days old (the `checkpoints` kind below). The CLI sweeps old transcripts by its own `cleanupPeriodDays` setting, and the harness does not rely on that for the backups.

While a session lives, the harness keeps the directories its edit tools wrote to in the kept record. The worktree cleanup and "Free up space" leave anything that holds one of them alone, since a rewind restores files where they were.

The app offers "Rewind files to before this" in the menu of each of the user's turns that has a checkpoint, in a live session. It shows the dry run, asks for a confirm, and shows the result.

### Goal mode

The turn `/goal [turns=N] TEXT` on a Claude Code or Antigravity session sets a goal (up to 16,000 characters). The session keeps working on it across turns until a judge says it is done, it needs you, or its turn budget runs out (20 turns by default, 100 at most). `/goal` says how it stands, `/goal resume` asks the judge again after a pause, and `/goal stop` drops it. The app sets, resumes and drops goals from the session menu and shows the goal in the header.

`/ship [NOTES]` is a ready-made goal: it takes the session's work through its pull request, a last review, CI, the merge, and the release and rollout if the project documents them, on that one approval. It does not cover a force-push, skipping a check, or writing to a production server, unless the notes name it. The app has it as Ship it in the session menu.

A goal that needs you, or that runs out of turns, raises the session's hand, which notifies you. Claude sessions are also told to end a blocked turn with `[needs-attention: ...]`, which does the same.

TEXT goes to the session as its first turn. When every turn of the session is over, the judge (Sonnet, running with no tools as the session's Claude account, or as the harness's first Claude account for an Antigravity session) reads the goal and the end of the session's last reply and answers `DONE`, `CONTINUE` with the next instruction, or `BLOCKED` with a question for you. A `CONTINUE` goes to the session as its next turn. A `BLOCKED`, an interrupt, a judge that does not answer, or a harness restart pauses the goal. Your next turn carries it on once that turn ends. Each verdict goes into the log as a note. A goal is kept across a harness restart and comes back paused.

### Tool-free inference mode

Starting a `claude-code` session with `{"inference": true}` in its start opts runs pure text inference for automated or untrusted-input callers. In inference mode the driver strips all tools, user settings, skills, MCP servers, project host bindings, and connection grants, denies every tool callback unconditionally, defaults an empty `cwd` to the OS temp directory, and reports assistant error messages as failed turns.

## The reins command

`harness/bin/reins.mjs` drives the harness on its machine from a shell, a script, cron or an agent session. It talks to a unix socket the harness serves at `REINS_CTL` (mode 600, so only the harness's user).

```
reins ls                                   sessions on this machine
reins new [--cwd DIR] [--agent A] [--title T] [--model M] [--wait] PROMPT
reins send SESSION TEXT                    TEXT "-" reads stdin
reins wait SESSION [--until ended] [--timeout SECONDS]
reins capture SESSION [-n N]               its last output blocks
reins interrupt SESSION | reins stop SESSION
reins ships [--release] [SESSION]          claim this project's test ships
reins api                                  every op, as JSON
```

SESSION is a session's key, a unique prefix of it, or `self` inside a reins session. `--json` prints the answer as JSON. The exit codes are 0 ok, 1 refused, 2 usage, 3 no such session, 4 harness unreachable and 5 a wait that timed out.

A `new`, `send`, `interrupt` or `stop` goes through the controller as a `do` event (protocol 19), so the session is the controller's and shows in the app as ever. The machine's owner mints a new session's id, and takes the rest only for sessions this machine hosts. `wait` counts a session as working while a turn runs, while a goal is set and not paused, and for a minute after a `send` that has not begun. `capture` holds the last 500 blocks of what the session said, and keeps an ended session's for 30 minutes. The socket speaks one JSON request per line, `{"id","op","args"}`, and answers `{"id","ok","result"|"error"}`.

A session on a project mapped to a fleet set starts without claiming it. Its first message carries a note naming the set. `reins ships` (inside the session, or with its key) claims the set for the session and resets it to a clean state, or exits 1 naming who holds it. A set the session already holds is left as it is. `reins ships --release` gives it back, and so does the end of the session.

## Task worktrees

A session the task loop starts carries the task's id in its opts (`"task": "0v…"`). When such a Claude Code session is asked to start in the main checkout of a git repo, or when any coding driver (`claude-code`, `antigravity`, `hermes`) starts with `"worktree": true` alongside a valid `"task"` id (used automatically for parallel workstream sheets with concurrency above 1), the harness starts it in a git worktree made for that task instead, so two tasks of one project never share a working tree, and neither shares one with you. The worktree is `<repo parent>/<repo name>-task-<tag>` on branch `task/<tag>`, made from the repo's HEAD, where the tag is the first 8 characters of the task id. A start in a subdirectory of the repo works in the same subdirectory of the worktree.

A task prompted again after its session ended gets the same worktree back, with whatever it holds. If the worktree was removed and its branch is still there, the branch is checked out again. A Claude or ACP (`antigravity`, `hermes`) session restarted from the app, which resumes the conversation by its id from the task's own directory, is started in the worktree that conversation ran in.

No worktree is made for a start without a task id, for a directory that is not in a git repo, for one that is already a linked worktree, or for anything under a project host root. Set `"taskWorktrees": false` in `harness.json` to turn the feature off on a machine. Worktrees made before that are still cleaned up.

The session's log starts with a note naming the worktree and its branch, and the agent is told the same before its first prompt, with the instruction to commit on that branch and leave the main checkout alone. When `"worktree"` is omitted or `false`, if the worktree cannot be made (something else sits at its path, or git fails), the session starts in the directory asked for and the note says why; the task never fails for it. When `"worktree": true` is set, worktree isolation is mandatory and fails closed: if git worktree creation fails (for example, a non-git directory, git lock, path collision, or disabled worktrees), the session start fails with a clear error rather than falling back to the shared checkout.

The kept-session record, the session's git reports and its commit count all follow the worktree. So does the app's Changes panel: a `changes` look that names a task session is run in that session's worktree, also after the session has ended, for as long as the worktree is there.

The harness removes a task worktree when all of these hold: no live session works in it, no process has its working directory in it, it is not locked, it is clean with no uncommitted or untracked files and no submodules, and its commits are on the main checkout's HEAD, merged or cherry-picked. It is removed with `git worktree remove` and its branch with `git branch -d`, never forced, so a branch git does not consider merged stays. The check runs when any session ends, when the harness starts, and with each machine report (once a minute), because the merge that frees a worktree usually happens outside any session. Anything else stays for you: a worktree with unmerged commits or uncommitted work is never removed, and [Free up space](#free-up-space) never offers it either. A merged, clean one that is still on disk is offered there like any other worktree.

## Free up space

The `reclaim` pseudo-agent (listed in the inventory as "Free up space") reports what the machine could delete and lose nothing, and deletes it on request. The app shows "Free up space" in the menu of a machine whose harness lists it. Opts are `{"action":"scan"}` or `{"action":"clean","ids":[...]}`. A scan sends one `{"reclaim":{"items":[{id,kind,path,bytes,why}],"totalBytes":N}}` output and removes nothing. A clean scans again, removes only the ids that the new scan still lists, and sends one `{"reclaimed":{"items":[...],"kept":[{path,why}],"bytes":N}}` output. Anything else named is kept, with the reason. One clean runs at a time. Like a plain update, any controller the desk lets start a session here may run it.

Four kinds are offered, and anything in doubt is kept:

- `worktree`: a linked git worktree of a repo under `projectRoots`, never the main one. It must be clean, with no uncommitted or untracked files and no submodules, and its commits must be on the main worktree's HEAD, merged or cherry-picked. It must not be locked. No process may have its working directory or an open file in it, no live session may work in it, and no live session of the same repo may have made it. It is removed with `git worktree remove` and `git branch -d`, never forced.
- `rust-target`: a directory named `target` that holds a `CACHEDIR.TAG` and sits beside a `Cargo.toml`, at most four levels under a project root, with nothing written in it for three days. No process or session may be using the git worktree around it.
- `tmp`: a top-level entry of the OS temp directory that is a plain file or directory owned by the harness's user and untouched for three days. Hidden names and the names running programs use (`tmux-*`, `systemd-*`, `ssh-*`, `claude-*`, `*.sock*`, `*.pid`, `*.lock`, `sddm*`, `kwallet*`, `kde*`, `plasma*`, `pulse*`, `xauth*`, `krb*`, `gpg*`) are kept. So is anything a process has open or works in, and a directory with a git checkout in it or one level down.
- `checkpoints`: a Claude session's file backups, `<configDir>/file-history/<session id>`, for each configured account. It is offered when that session id is not the SDK session of any live or kept session of this harness, and neither the directory nor the session's transcript (`<configDir>/projects/*/<session id>.jsonl`) was written in the last 30 days. Sessions started outside reins share those config directories, which is why age decides and not only "not ours". Only a real directory with a session id's name, owned by the harness's user, under a real `file-history` directory counts. It is removed with `rm -rf` of exactly that directory, after a check that it is still one and its session is still not ours.

Nothing is offered that a live session could still rewind files in: a worktree, a build's checkout or a temp entry that holds a file one of its edit tools changed is kept. So is anything that holds an account's config directory. See "Checkpoints and rewind".

Sizes come from `du`. A scan offers at most the 200 largest things. Symlinks are never followed, and nothing under a project host root is read. Where there is no `/proc` to say what is in use, nothing is offered.

## Drain check

The `drain-scan` pseudo-agent (listed in the inventory as "Drain check", beside `reclaim`) says what would be lost if the machine were retired now. The app's checklist for draining a machine runs it on a machine whose harness lists it. Its opts are not read (`{}`). It scans once, sends one `{"drain":{"sessions":[{key,controller,cwd,working}],"unpushed":[{repo,branch,ahead}],"unpushedMore":N,"dirty":[{path,why}],"dirtyMore":N,"jobs":[{host,id}],"checkpoints":N,"skipped":N}}` output, and ends done. `sessions` are the live agent sessions, and `working` is true while a turn is in flight. `unpushed` lists, for each repo under `projectRoots`, the local branches with commits not on their upstream, and the branches with no upstream that have commits on no remote ref. A main checkout on a detached HEAD whose commits no branch and no remote has is listed there too, with `branch` reading `detached HEAD`. `dirty` lists main checkouts and linked worktrees with uncommitted or untracked files, a repo's stashes (on its main checkout's row, as "2 stashes"), and worktrees whose commits are not on the repo's default branch ("unmerged"). The default branch is the one `origin/HEAD` names, else `main` or `master`, else what the main checkout is on. Each list holds at most 50 entries, and `unpushedMore` and `dirtyMore` count the rest. `jobs` are the remote jobs that live sessions still watch on project hosts, where `host` is the host's ssh target. `checkpoints` counts the live sessions that have edited files a rewind could restore. The scan is read-only: nothing is fetched, written or removed, and git runs hardened, with optional locks off and a timeout on every call. A repo whose git fails or times out is passed over and counted in `skipped`. Nothing under a project host root is read, but what lies beside one is. A project root that is itself a checkout is scanned as one, and a linked worktree is scanned with its repo, also when that repo lies outside the roots. Every other place the scan did not look at is counted in `skipped` as well and listed first in `dirty`, with a `why` that begins `not scanned:`: a directory that could not be read, the first directory left out once 20,000 were walked, a checkout with a project host root inside it (its branches and stashes are read, its files are not), and a linked worktree whose repo cannot be found or is under a project host root. So an answer with `skipped` at 0 and empty lists means everything the scan looks for was looked at. It does not look for repos more than three directories under a root, in hidden directories, in `node_modules` or behind a symlink. Like `reclaim`, any controller the desk lets start a session here may run it.

## New project

With `newProject` set and its `bin` present, the harness offers a `new-project` agent (meta `{"kind":"scaffold"}`). Starting it with opts `{"name": "<name>", "github": false}` runs `new-project <name> --root <root>` without `TMUX`, and streams each line it prints. On success the harness adds `"<root basename>/<name>": "<name>"` to `fleet.sets` in the config file and rescans projects at once. The file is written to a temp file and renamed, mode 600, with other keys kept.

With `"github": true` it then makes a private `nisfeb/<name>` repo and pushes `master` over https with gh's credential helper. It refuses unless `gh api user` says `nisfeb`. A refusal ends with a detail starting `refused:`. A bad name, an existing project dir, or new-project exiting before its first `[n/9]` step is refused. A run that fails or is ended after it began making things emits `{"newProject":{"cleanupEligible":true,"name":...}}`, and its name is kept in `new-project-failed.json` beside the config. Opts `{"cleanup": true, "name": ...}` run `new-project --cleanup`, only for such a name. The client offers Clean up only then. Ending the session sends SIGTERM to the run's process group.

## Antigravity

Antigravity is Google's agent harness, which runs Gemini models such as Gemini 4 Neon. The harness runs its CLI unmodified as `agy acp` and speaks the Agent Client Protocol to it, as the Antigravity terms allow ("wrapping it with a third-party UI (e.g., via agent client protocol)"). The CLI signs in with its own login, kept in the system keyring. The harness never reads or reuses those credentials.

The agent is offered on any machine where `agy` is installed (`curl -fsSL https://antigravity.google/cli/install.sh | bash`). To sign it in, run `agy acp --login` once on that machine; it works over ssh. Set `antigravity.enabled` to `false` to hide it, or `antigravity.bin` to point at a binary elsewhere.

A session shows each tool call with its input and result. The client picks a Gemini model and a permission mode at the start. reins's modes map to Antigravity's (`default`, `auto`, `accept-edits`, `plan`), and Stop cancels the turn. The model can't be switched mid-session yet, because the desk only accepts Claude model ids.

Restart in the app resumes an Antigravity or Hermes conversation, as it does a Claude one. The harness logs the agent's ACP session id as `{"acpSession": "<id>"}`, and the app passes it back as `resume` in the start opts. The driver opens that conversation with `session/resume`, or with `session/load` when that is all the agent offers. A replay of the old turns, which a load sends and Hermes sends on a resume too, is not shown again. When the agent can do neither, or does not find the conversation, the session starts a new one and says so in a note. A session from a harness older than this logged no id, so it starts again blank.

## Hermes

Hermes is a second agent that runs `hermes acp` on OpenRouter, so it costs money. It is off by default. To enable it, set `hermes.enabled` to `true` and put your key in `hermes.openrouterKey`. The harness then offers the `hermes` driver and reports today's spend every 5 minutes.

`hermes.dailyCapUsd` is the daily limit. A start is refused when today's spend has reached the cap, or when the last spend read failed. Claude sessions are not affected. The client asks for a confirmation on every Hermes start and shows the spend against the cap.

## Fleet sets

When a session's project maps to a set in `fleet.sets`, the harness uses the hoon-development `fleet` CLI for it. On start it claims the set for the session, then resets the set to its `compiled` snapshot, or the golden one if there is none. The session gets `FLEET_WHO` in its env and a first prompt that names the set, its ships and their ports.

The holder is `reins-<tag>-<session key>`. The tag names this harness by its pier's ship, with a comet cut to its first and last words. Two harnesses on one machine therefore never share holders.

When the session ends, the harness releases the claim. On startup it releases its own stale claims, which are those whose holder carries its tag. Another harness's claims are left alone. An old-format `reins-<key>` holder is logged and never released. The real `fleet claim` takes over a set whatever its holder, so the harness checks the claim file itself. A set held by anyone else is reported busy and left alone. There is no claim and no reset, and the session still starts with a first output that says so. The harness only releases claims it holds, and never runs `fleet --force`.

## Development

```sh
npm test           # full suite (test/run.mjs)
npm run typecheck  # tsc --noEmit
REINS_PIER=~/piers/zod npm start
```

`npm test` runs `test/run.mjs`. It points `TMPDIR` at a directory made for the run and removes it afterwards, so temp dirs made by tests never outlive the run. Pass test files to run only those, such as `node test/run.mjs test/update.test.ts`.

## Watchdog probes

When `~/.config/reins/checks.json` exists on a session host, the harness's reporter runs `../probe/reins_probe.py --once` on its reporting cadence and sends a `watchdog` report (`role: "host"`) to the ship alongside machine telemetry. For hosts that do not run Node or interactive coding sessions, run `probe/reins_probe.py --daemon` as a standalone watcher-only appliance. See [`../docs/FLEET.md`](../docs/FLEET.md#fleet-watchdog-and-watcher-only-hosts).

## Drivers

- **echo:** a test double that echoes prompts back. Useful for end-to-end checks without an AI agent.
- **claude-code:** drives Claude Code through the Agent SDK using each account's local login or stored setup token. Supports checkpoints/rewind, rollover, handoff/move, task worktrees, cost caps, general sessions, and tool-free inference mode.
- **antigravity:** drives Google Antigravity (`agy acp`) over the Agent Client Protocol for Gemini models. Enabled automatically when `agy` is found.
- **hermes:** drives `hermes acp` over OpenRouter with a configurable daily spend cap. Off by default.
- **shell:** optional persistent line-mode `bash` pseudo-terminal for explicitly listed controllers. Off by default.
- **new-project:** optional project scaffolder backed by `hoon-development`'s `new-project` binary. Off by default.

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

In the client, Machines → machine → **Update harness** updates one machine, and **Update when quiet** on the Machines update card updates every host that is behind, in turn. Each starts an `update-harness` session on the machine. It is not an advertised agent. The harness runs git and npm with no shell, a timeout, and git set never to prompt. It never touches vere or the comet.

Prerequisites on each machine:

- The harness runs from a git checkout on `master`, and `origin` is the release source. The update fetches `origin master`, so `origin` must point at the repo releases are pushed to.
- The checkout is clean, with no uncommitted changes to tracked files.
- Local `master` is never ahead of `origin/master`. The update only fast-forwards and refuses anything else.
- `npm` is on the systemd unit's `PATH`, for when dependencies change.
- `harness/node_modules` is a real directory, never a symlink. The update treats a symlink there as missing node_modules and reinstalls.
- The harness runs under systemd with `Restart=always`. A successful update exits the process, and systemd brings it back on the new code.

The update refuses if another session has a turn in flight, unless forced. Only the host or its sole allowed controller may force it. It refuses if the checkout is not on master or has uncommitted changes. It fetches `origin master` and refuses anything but a fast-forward. When `harness/package-lock.json` changed and there is no npm, it refuses with "dependencies changed; npm missing". All of these checks come before the merge. It then merges and runs `npm ci` when the lock changed or `node_modules` is missing. It reports old → new and exits.

The checkout can already be current while the process still runs older code. That happens when an earlier update merged and was never restarted, or when the checkout was moved by hand. The update then restarts onto the checkout, running `npm ci` first when `node_modules` is missing or the lock differs from the running code's.

Started with `{"whenIdle":true}` in its opts, the update does all of the above up to the merge. While sessions work, it says "update ready; waiting for N working sessions" and asks again every 5 s. It merges and restarts once none works. HEAD and the tree stay put while it waits. Giving up after 2 hours ends the session failed, and a kill ends it killed. Either leaves the checkout as a refused update does, with only `origin/master` moved. An older harness ignores `whenIdle` and refuses as before.

With `"pause":true` as well, a message to an idle session is held while the update waits, so the harness gets its quiet moment. Sessions already at work still take messages. Held messages are kept with the session and sent after the restart, or at once if the update is called off. A hold lasts 30 minutes at most, so one long turn does not stop the others. The app's When idle and Update when quiet both ask for it.

Unless forced, a turn that starts during the fetch, merge or `npm ci` holds the restart. The update says "update merged; waiting for N working sessions to restart" and waits with no limit, since the tree is already merged. A kill before the merge merges nothing. A kill after it leaves the merge in place and never restarts. If `npm ci` fails after the merge, the update fails saying node_modules is likely wiped and the harness was not restarted.

Every text that counts working sessions (the refusal, the force note, the waits, the give-up, and "restart held: …") names them after the count, at most three, as in `1 session working (myapp: background task "poll build", 47 min)`. Each says the session's project (its cwd's basename) and why it counts: a subagent or background task still running (which keeps a Claude session working after its turn ends), a turn silent for 10 minutes and marked unknown, or a turn in flight. The app's prefixes are unchanged, and a wait is said again when who holds it changes, not each minute.

`npm ci` empties `node_modules` before it fills it, so the harness runs one at a time and once per commit, and an update that has earned its restart takes no second update: it is refused with "the harness is restarting onto an update". The unit's `ExecStartPre` runs `npm ci` when `node_modules` is missing at start, so an install cut short by a restart heals at the next start.

The harness also restarts onto a moved checkout by itself, with no update session. Every minute, with the machine report, it reads the checkout's HEAD. A HEAD that has stayed put for a whole minute ahead of the running commit is a restart pending, as when master was fast-forwarded by hand, or an older harness merged an update and never restarted after it. The harness restarts onto it when the checkout is on master and clean, the running commit is an ancestor of HEAD, and nothing would be lost. Nothing is lost when no session has a turn in flight and no open session would end for good, such as a shell. Claude Code, Antigravity and Hermes sessions are resumed after the restart, so an idle one never holds it. It runs `npm ci` first when needed, as above, and nothing is fetched or merged. A checkout moved back or onto another branch for a look is left alone. A check that holds the restart logs why once, as "restart held: …", and tries again a minute later. An `update-harness` session in flight handles its own restart.

The harness's hello carries its version, checkout sha and the desk protocol it expects. The protocol is `PROTOCOL` in `src/version.ts`, equal to the desk's `++protocol`.

## Turns

Each agent session tells the ship its turn state, as a logged output `{"turn":"working"}`, `{"turn":"idle"}` or `{"turn":"unknown"}`, sent only on a change.

A driver may report its turns itself. It declares `reportsTurns` and sends `turn` events. The Claude driver hands the SDK one prompt at a time, so a message sent mid-turn runs as the next turn. An `inject` send option joins the running turn instead without opening one, and nothing uses it so far. The driver counts the prompts it has handed over less the results it has had, and it is idle only at none. Queued prompts, a prompt released at a result under cost caps, and slash commands all keep the count right, since each slash command ends in a result. That was checked with SDK 0.3.173 for `/clear`, `/compact` and `/cost`. A prompt refused over a cap never opens a turn.

For the other drivers the harness counts the same way. A send opens a turn and a `turn …` status closes one.

A turn that stays silent for 10 minutes is marked unknown and logged. Silent means no output, permission request, usage or status. Any later sign of life marks it working again, and its result or the session's end marks it idle. Ending the session clears an unknown turn. A session's end marks it idle before its terminal status. A graceful stop marks each kept session idle, and on start every kept session is marked idle before it resumes with no prompt.

A remote update counts agent sessions working or unknown as busy. Pseudo-agent sessions, such as an update or a handoff, have no turns and never count, so two updates never wait on each other. Idle Claude sessions resume after the restart.

## More

- `%reins` Gall agent reference (currently **state 26**, **protocol 23**): [`../desk/README.md`](../desk/README.md)
- Original design spec (historical, state-2 era): [`../docs/superpowers/specs/2026-06-10-reins-design.md`](../docs/superpowers/specs/2026-06-10-reins-design.md)
