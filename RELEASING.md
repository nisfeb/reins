# Releasing reins

A release is a version bump on `master`, pushed with its tag to both remotes, built locally and published as a GitHub release. CI does not build releases. The release workflow is manual only, and GitHub Actions billing is blocked, so it cannot run at all for now.

Never commit a keystore, a keystore properties file, a token or a `+code`. They live under `~/.config/reins/`, outside the repo.

## The scripts

`scripts/release.sh` does sections 1 to 4 below in one run, and `scripts/deploy-desk.sh` does "Deploying the desk". The manual steps stay documented because the scripts follow them, and because a failure midway is easier to finish by hand when you know what the step was. Every script takes `--dry-run`, which reads and checks everything it can and prints each step it would take, changing nothing.

```sh
scripts/release.sh 0.2.58 --dry-run --notes notes.md         # rehearse
scripts/release.sh 0.2.58 --notes notes.md                   # release
scripts/release.sh 0.2.58 --notes notes.md --from build      # resume at a step
scripts/release.sh 0.2.58 --notes notes.md --accept-review "why"  # over a blocking review
scripts/deploy-desk.sh all --yes-ricsul --dry-run             # rehearse a desk deploy
scripts/deploy-desk.sh foundation beast                       # the comets
scripts/deploy-desk.sh ricsul --yes-ricsul                    # then the controller
scripts/fleet-state.sh                                        # what runs where
scripts/fleet-registry.sh show                                # the machines the scripts cover
```

The machines these scripts cover come from the fleet registry (see "The fleet registry" below), not from the scripts themselves.

**release.sh** runs from a worktree on a branch, never from the live checkout. It refuses unless the worktree is clean, its HEAD fast-forwards both `origin/master` and `github/master`, the live checkout is clean, on `master`, not ahead of `origin/master` and fast-forwarded by HEAD, and the three protocol numbers agree. Then it runs these steps in order, each of which checks whether it is already done, so a run that stopped is resumed by running it again or with `--from STEP`:

1. `review` has a fresh Claude session review everything since the previous tag, and stops the release on a serious finding (see "The release review" below). `--skip-review` skips it and says so in capitals. `--from` any later step skips it too.
2. `checks` runs `scripts/check-all.sh` (see [`TESTING.md`](TESTING.md#everything-at-once)). `--no-live` passes `--no-live` on. `--skip-checks` skips it and says so in capitals.
3. `bump` sets `reins.versionCode` up by one, `reins.versionName` and `CLIENT_VERSION`, and commits `release: reins vX.Y.Z` (the commit lint refuses a summary that starts with the version itself).
4. `push` pushes `master` to `origin`, fast-forwards the live checkout to it (refused if the checkout is dirty or the move is not a fast-forward), then pushes `master` to `github`.
5. `tag` tags the release commit `vX.Y.Z` and pushes the tag to both remotes.
6. `build` builds the release APKs with `RELEASE_KEYSTORE_PROPS` (default `~/.config/reins/keystore.properties`, and the script refuses when the file is missing rather than build unsigned APKs) and the AppImage, copies the three assets into `client/dist/release-X.Y.Z/`, and checks each APK with `aapt2 dump badging` (versionCode and versionName) and `apksigner verify`. It copies `client/local.properties` from the main checkout when a worktree lacks it.
7. `publish` runs `gh release create vX.Y.Z -R nisfeb/reins --verify-tag` with the assets and `--notes FILE`. A release that exists already only gets its missing assets.
8. `state` runs `scripts/fleet-state.sh`.

GitHub is reached as the `nisfeb` account whatever account `gh` has active: the script takes `gh auth token -u nisfeb` into the environment as `GH_TOKEN` for `gh`, and git over https gets it from a one-off credential helper. The token never appears on a command line or in output.

**The review gate.** When `desk/sur`, `desk/mar` (the marks other ships read), the desk's state version (the newest `state-N` in `desk/app/reins.hoon`) or any of the three protocol numbers changed since the previous tag, release.sh refuses unless `--reviewed NOTE` names the review of that change, such as a lattice wiki page. The note, with what changed, is appended to the release notes. This gate records that a person, or a review across the components, looked at a protocol change. It is separate from the release review, and a release that trips it needs both.

**The release review.** The `review` step runs the Claude CLI bundled with the harness (`harness/node_modules/@anthropic-ai/claude-agent-sdk-*/claude`, from this worktree or, when it has no `node_modules`, from the live checkout) as a new session with no hooks, plugins, MCP servers or `CLAUDE.md`, in the worktree. The session can only read: it has `Read`, `Grep`, `Glob`, and `Bash` for `git diff`, `git log` and `git show`, and every other tool call is denied. It is asked for a correctness review of the diff from the previous tag to HEAD across the desk, the harness and the client, with attention to races and the restart and update paths, anything that deletes files or runs a destructive command, contract changes between the components, migrations, and secrets handling. It must end its answer with JSON: a verdict, `pass` or `block`, and findings, each with a severity (`blocker`, `major` or `minor`), a file, a line, a summary and a scenario.

- The findings are written to `~/reins-release/vX.Y.Z-review.md`, with the record the script reads next to it in `vX.Y.Z-review.json`. The step prints the counts and each blocker and major with its file and line.
- A `block` verdict, or any `blocker` finding, stops the release. Fix what it found and run again, or pass `--accept-review "reason"` to release anyway. The reason is recorded in the findings file and the release notes.
- A reviewer that times out (20 minutes), a CLI that fails, or an answer without the JSON means the review could not run. That stops the release too, unless `--skip-review` is given. The reviewer's output is kept in `~/reins-release/vX.Y.Z-review.raw` when this happens.
- A run on a commit that has a review record uses it and does not review again, so a rerun with `--accept-review` judges the findings you read. Delete `vX.Y.Z-review.json` to get a new review. New commits always get a new review.
- `publish` appends `Reviewed: N findings (B blocker, M major, m minor); see ~/reins-release/vX.Y.Z-review.md` to the release notes, with the accept reason when there is one, or says the review was skipped.
- `--dry-run` names the reviewer and the range and runs nothing.

`REINS_REVIEW_MODEL` picks the reviewer's model (the default is the CLI's own), and `REINS_REVIEW_TIMEOUT` its seconds. `REINS_REVIEW_CMD` replaces the bundled CLI with a command line that gets the prompt on stdin and prints the CLI's JSON output. `scripts/check-ops.sh` tests the step that way, offline.

**deploy-desk.sh** takes machine names from the fleet registry as targets (today `foundation`, `beast` and `ricsul`), or `all` for every machine that is not retired, and deploys this checkout's committed `desk/`. It reads every target first (desk hash, state version, session count, which files would change, whether the ship's desk has the `/x/export` scry) and stops before touching any if one is not ready. Then, ship by ship:

1. It takes a state backup. The dojo line `.reins-backup-<stamp>-<tag>/jam .^(@ %gx /=reins=/export/noun)` writes the jammed state to `<pier>/.urb/put/`, and the script copies it to `~/reins-bak/<ship>/<stamp>-<tag>.jam` on the machine running the script, mode 600. Once the copy's size matches, it deletes the file on the ship, which holds every session log at the default umask. A desk older than the export scry cannot be backed up this way, so the script stops and says so, unless `--no-state-backup` is given.
2. It copies the mounted desk to `~/reins-bak-<stamp>-<tag>-<ship>` on the machine that runs the pier, as before. The tag defaults to `pre-v<version>` with dashes, such as `pre-v0-2-58`, or is set with `--tag`.
3. It syncs `desk/` into the mount with `rsync -a --exclude=.urb`, never `--delete`, and warns about files the mount has that `desk/` does not.
4. It commits. On a ship reached through a dojo (foundation and beast) it types `|commit %reins` into the dojo's tmux pane (the registry's `tmux` server and pane, today `tmux -L gw-reins`, target `gw-reins`), waits for the desk hash to change and, when `app/`, `lib/` or `sur/` changed, for `gall: bumped %reins` or a failure such as `gall: failed` or `reins-state-migration-failed`. It reads only pane lines printed after it typed the command, so an old line never counts. On a ship reached through its %mcp server (ricsul) it calls `mcp/commit-desk` there.
5. It verifies that the agent runs, its state version is the newest in `desk/`, it reports `desk/`'s protocol, and its session count did not drop to zero from nonzero. A drop to zero is reported as a failure, never a success.

The controller (the registry's machine with role `controller`, today ricsul) goes last. It is deployed only when its yes flag is given as well as the target (`--yes-ricsul`, which is `--yes-NAME` for the controller's name, or `--yes-controller`), and only after the hosts: the hosts named in the same run must succeed first, and every host the run does not deploy needs its mount to match `desk/` and its agent to run the newest state. The hosts go in the registry's order. A retired machine is refused as a target and left out of `all`; a paused or draining one is deployed like an active one. ricsul is read and committed through its %mcp server (the registry's `desk.url`, today `https://urbit.sneagan.com/mcp`) with the cookie from that MCP server's headers in `~/.claude.json` (the registry's `desk.server`, today `ricsul`). The script stages that cookie in a mode 600 temp file and shreds it on exit, and never prints it. Ships with a dojo are read with khan threads over the pier's `conn.sock`.

`scripts/deploy-desk.sh fus` rehearses the whole procedure on the fake ship `~fus` of the fleet set `reins`, which must be claimed by your `FLEET_WHO`. Its source backup goes to `~/fleet/rehearsal-reins-bak-*`, out of the app's Backups view.

**fleet-state.sh** reads, and changes nothing. It covers every machine of the registry that is not retired. For each machine that runs a harness (today foundation and beast) it compares the commit the running harness reported when it started (the ship keeps it in `/x/devices` as `self.harnessVersion.sha`) with the checkout's HEAD and `origin/master`, and shows the harness process's start time; a running commit that is not HEAD means a restart is pending. For each ship (today lodnyd, talreg and ricsul) it shows the desk's revision and hash, whether the agent runs, its state version and protocol against `origin/master`'s desk, and whether the mount matches `origin/master`'s `desk/`. Its last section, `registry`, compares the registry's hosts with the device list the controller reports in `/x/devices`: a device the controller watches that the registry lacks, a host of the registry the controller does not list, or a machine still watched after it was retired in the registry is a STALE line that names the fix. It exits nonzero when anything is stale.

### The fleet registry

The registry is `~/.config/reins/fleet.json` on foundation, mode 600, or the file `REINS_FLEET` names. `scripts/lib/ops.sh` loads it for every script, checks it, and dies naming the machine and the field when something is wrong. It refuses a registry that group or others can read or write, since the file holds the ssh targets and paths the scripts run commands with. When the file does not exist the scripts use the tables built into `ops.sh` (foundation, beast and ricsul as they were when the registry was introduced) and say so once on stderr.

```json
{"machines": [
  {"name": "beast", "ship": "~talreg-...", "role": "host", "state": "active",
   "ssh": "beast", "port": 4141, "home": "/home/sneagan",
   "pier": "/home/sneagan/.local/share/groundwire-reins/talreg-...",
   "checkout": "/home/sneagan/software/personal/reins", "harness": true,
   "tmux": {"server": "gw-reins", "pane": "gw-reins"}, "desk": {"via": "dojo"}}
]}
```

| Field | What it holds |
| --- | --- |
| `name` | What the scripts call the machine: lowercase letters, digits and dashes, unique. `all`, `fus` and `controller` are reserved. |
| `ship` | The ship's name, unique. |
| `role` | `host`, or `controller` for the ship that watches the hosts. One controller at most is not retired. |
| `state` | `active`, `paused`, `draining` or `retired`. Every script skips a retired machine. A paused or draining one is still checked and deployed. |
| `ssh`, `port` | `local` for the machine the scripts run on, else an ssh target (`user@host` or a host alias) and its port. |
| `home` | The home directory on that machine, where the source backups (`reins-bak-*`) go. Needed unless `ssh` is `local`. |
| `pier` | The pier's absolute path. The mounted desk is `<pier>/reins`. |
| `checkout`, `harness` | The harness checkout's absolute path, or `null`, and whether the machine runs a harness. `fleet-state.sh` checks the harness only where `harness` is true. |
| `tmux` | For `desk.via` `dojo`: the dojo's tmux `server` (`default`, or the name given to `tmux -L`) and `pane` target. |
| `desk` | `{"via": "dojo"}` for a ship committed in a dojo pane and read over `conn.sock`. `{"via": "mcp", "url": "https://...", "server": "NAME"}` for a ship committed and read through its %mcp server, where `server` is the MCP server's name in `~/.claude.json` (default: the machine's name). One machine at most is reached this way. |

The order of the entries is the order the scripts check and deploy the hosts in. The rehearsal target `fus` is not a registry machine. It stays built into `ops.sh` and takes its pier and pane from `REINS_FUS_PIER` and `REINS_FUS_TMUX`.

`scripts/fleet-registry.sh` makes and edits the file. It changes that one local file and nothing else.

```sh
scripts/fleet-registry.sh init                    # today's fleet as a registry, on stdout
scripts/fleet-registry.sh init --write            # write it, mode 600 (--force to replace one)
scripts/fleet-registry.sh show                    # a table of the machines
scripts/fleet-registry.sh check                   # validate the file
scripts/fleet-registry.sh add mini --ship ~sampel-palnet --ssh me@mini --port 22 \
  --home /home/me --pier /home/me/piers/sampel-palnet --checkout /home/me/reins
scripts/fleet-registry.sh set-state mini draining
scripts/fleet-registry.sh remove mini
```

`init` builds the registry from the tables built into `ops.sh`. An edit is checked whole before it replaces the file (a temp file in the same directory, then a rename), so a refused edit leaves the file as it was. Adding a machine to the registry does not make the controller watch it, and retiring one does not make the controller forget it: `fleet-state.sh` reports either gap until both sides agree.

`scripts/add-machine.sh` sets a new machine up end to end and adds it here as its last step but one, and `scripts/remove-machine.sh` retires one. Both are described in [`docs/FLEET.md`](docs/FLEET.md).

## Commit hooks

`scripts/install-hooks.sh` installs `scripts/hooks/pre-commit` into the hooks directory git uses for this repo. Worktrees share the main repo's hooks directory, so one install covers them all. The script honours a `core.hooksPath` that is already set, never sets it, and never touches the `commit-msg` hook. Rerun it after the hook changes. `--dry-run` shows where it would go.

The hook refuses a commit that adds a symlink (a new mode 120000 entry), anything under `node_modules`, a file over 5 MB, or a likely secret: a keystore (`*.jks`, `*.keystore`, `*.p12`, `*.pfx`, `keystore.properties`), `account-tokens.json`, a private key file, or an added line holding a private key block or an API token such as an Anthropic or GitHub one. When a refusal is a false alarm you have checked, commit with `REINS_HOOK_ALLOW=1 git commit ...`, which skips the hook for that commit only.

## Remotes

The repo has two remotes, and every release goes to both.

| Remote | What it is |
| --- | --- |
| `origin` | The ssh repo on the foundation machine. Harness self-updates fetch `origin master`, so a release reaches the fleet's harnesses only once it is here. |
| `github` | `nisfeb/reins` on GitHub, which is private. Releases and their assets are published here. |

## 1. Bump the version

Change all three in one commit:

- `client/gradle.properties`: `reins.versionCode` goes up by one and `reins.versionName` becomes `X.Y.Z`.
- `client/composeApp/src/commonMain/kotlin/io/nisfeb/reins/reins/Version.kt`: `CLIENT_VERSION` becomes `"X.Y.Z"`. A client test checks that it equals `reins.versionName`.

A change to the ship and harness protocol also bumps the protocol number in three places. They are `++protocol` in `desk/lib/reins.hoon`, `PROTOCOL` in `harness/src/version.ts` and `CLIENT_PROTOCOL` in `Version.kt`. `scripts/check-desk-guard.py` fails when they disagree. That bump belongs with the change itself, not the release commit.

Run the test suites first, as [`TESTING.md`](TESTING.md) describes, since CI does not.

```sh
git commit -am "release: reins vX.Y.Z"
```

## 2. Push and tag

```sh
git push origin master
git push github master
git tag vX.Y.Z
git push origin vX.Y.Z
git push github vX.Y.Z
```

`origin` must get `master` before any harness is updated, because the update fetches from there. `gh release create` would also make the tag on GitHub if it were missing, but push it yourself so both remotes carry it.

## 3. Build

Build from a clean checkout at the release commit, in `client/`, with JDK 25 and the Android SDK:

```sh
cd client
export JAVA_HOME=~/jdk-install/jdk-25
export ANDROID_HOME=~/Android/Sdk
```

**Android APKs.**

```sh
RELEASE_KEYSTORE_PROPS=~/.config/reins/keystore.properties ./gradlew :androidApp:assembleRelease
```

`RELEASE_KEYSTORE_PROPS` names a properties file holding `storeFile`, `storePassword`, `keyAlias` and `keyPassword`. When it is unset, or the file does not exist, the build still succeeds but the APKs are unsigned. There is no error, and Android will not install an unsigned APK, so check the variable is set. ABI splits produce `androidApp-arm64-v8a-release.apk`, `androidApp-armeabi-v7a-release.apk`, `androidApp-x86_64-release.apk` and `androidApp-universal-release.apk` in `androidApp/build/outputs/apk/release/`.

**Linux AppImage.**

```sh
scripts/build-appimage.sh
```

It runs `:composeApp:createReleaseDistributable` and wraps the app image, with its bundled JRE, into `client/dist/reins-x86_64.AppImage`. Pass `--skip-build` to reuse an existing distributable. The first run downloads `appimagetool` into `client/build/tools/`.

Copy the outputs to their release names:

| Built file | Release asset |
| --- | --- |
| `androidApp-arm64-v8a-release.apk` | `reins-X.Y.Z-arm64-v8a.apk` |
| `androidApp-universal-release.apk` | `reins-X.Y.Z-universal.apk` |
| `dist/reins-x86_64.AppImage` | `reins-X.Y.Z-x86_64.AppImage` |

## 4. Publish

```sh
gh release create vX.Y.Z -R nisfeb/reins --title vX.Y.Z --notes-file notes.md \
  reins-X.Y.Z-arm64-v8a.apk reins-X.Y.Z-universal.apk reins-X.Y.Z-x86_64.AppImage
```

The notes say the protocol number, whether the desk state changed and must be deployed on every ship, and how the harnesses update (Update all). Then they list the user-facing changes. Recent releases end with "Built locally."

## The in-app update check

The client checks for a newer release at most once a day. It reads GitHub's `releases/latest` API for `nisfeb/reins` and uses only `tag_name` and `html_url`. When the tag is newer than `CLIENT_VERSION`, the Machines screen links to the release page, and the user downloads the asset from there. A pre-release tag is never offered. The repo is private, so without GitHub credentials the request usually fails, quietly, and nothing is offered.

The client does not read `latest.json` and does not discover assets itself. Asset names therefore only matter to people downloading by hand. `latest.json` is a manifest of asset URLs and sha256 sums that only the CI release workflow writes. It exists for an updater that downloads and verifies the asset for its platform, which the client does not have. A local release does not need one.

## The CI release workflow

`.github/workflows/release.yml` runs only through `workflow_dispatch`, from a `v*` tag. Its tag trigger is commented out because every tag push failed in seconds while Actions billing is blocked. When it can run, it checks the tag against `reins.versionName`, builds a signed APK from repo secrets, builds deb, dmg, msi and AppImage installers on three runners, writes `latest.json`, and publishes the release. Its asset names differ from the local ones. For example, its universal APK is `reins-X.Y.Z.apk`. `.github/workflows/test.yml` is set to run on pushes and pull requests but does not run for the same reason.

## Deploying the desk

A release whose desk changed must be deployed on every ship. Harnesses update themselves, but no ship's desk does. `scripts/deploy-desk.sh` does the steps below (see [The scripts](#the-scripts)); they are listed here for a deploy by hand. Rehearse on the `reins` fleet set first with `scripts/fleet-deploy.sh`, `hoon-test.sh` and `scripts/fleet-e2e.sh` (see [`TESTING.md`](TESTING.md)). Deploy the host comets before the controller.

For each ship:

1. **Back up** the mounted desk on the machine that runs the pier. Copy it to `~/reins-bak-<yyyymmdd>-<hhmm>-<tag>`, such as `~/reins-bak-20261017-2130-pre-v0-2-53`. The tag holds only lowercase letters, digits and dashes. The app's Backups view lists names of that form, and only those. This copy restores the code. The agent's data is backed up in the next step.
2. **Back up the state** in the ship's dojo, with the ship running: `.reins-backup-<tag>/jam .^(@ %gx /=reins=/export/noun)`, with the same tag as the desk copy. The scry gives the agent's whole saved state, jammed, and the dojo writes it to `<pier>/.urb/put/reins-backup-<tag>.jam`. Check that the file exists and is not empty, copy it off the ship (mode 600), and delete it from `.urb/put/`, since it holds every session log at the default umask. A state migration that passes the type check but mangles data is recovered from this file, as the section below describes.
3. **Sync** `desk/` into the ship's mounted `%reins` desk, such as `rsync -a --exclude='.urb' desk/ <pier>/reins/`. The desk is self-contained. Add `--delete` only when files were removed from `desk/` and you have checked the mount holds nothing else.
4. **Commit** in the dojo with `|commit %reins`. Build errors show here, and a clean commit means it compiled. Run `|install our %reins` only on a ship that does not run the agent yet.
5. **Verify** that the agent is running and reports the new protocol. Scry `.^(json %gx /=reins=/devices/json)` and check its `protocol`, or open the client and check that no update-needed banner shows for the ship.

The protocol numbers must match across the desk's `++protocol`, the harness's `PROTOCOL` and the client's `CLIENT_PROTOCOL`. After a protocol bump, deploy the desk, update the harnesses with Update all, and install the new client. Until all three agree, the client shows an update-needed banner naming each mismatch.

### The state-17 migration

The desk that adds machine states saves state-17: state-16 with one new map, each watched device's state (`active`, `paused` or `draining`). Loading an older state sets every device in its device list to `active` and changes nothing else, so nothing is paused by the upgrade. The wire protocol number does not change, and a harness needs no update for the desk to load. A deploy of this desk must check, on every ship:

- The commit prints `gall: bumped %reins` and no `reins-state-migration-failed`. A state the new desk cannot read crashes the load, and gall keeps the old agent and its state.
- The state version reads 17, such as with `-:(cue .^(@ %gx /=reins=/export/noun))` in the dojo. `deploy-desk.sh` checks this as its verify step.
- `/x/devices` lists the same devices as before the deploy, each with `"state":"active"`, and `self` carries `"state":"active"` too.
- The session count did not drop, and the task list and the task host are as they were.

Deploy the host comets before the controller, as always. The states live on the ship the client talks to, and the task host reads its own: a task host that is not the controller does not learn of a pause set on the controller, so keep the controller as its own task host, or pause the machine on the task host too. An older client ignores the new `state`, `held` and `/x/dispatch` fields.

This desk also starts sessions only on its own machine and on the machines in its device list. Before deploying, check that every machine the controller starts sessions on is in `/x/devices`: one that was only allowed, and never added as a device, is refused after the deploy with `reins: the machine is not a device here; add it first`, and its schedules are skipped and its queued requests stopped with the same reason. A task host that another ship designated is the exception: it drives the machines its tasks name whether or not it lists them. A task host that the controller neither lists as a device nor allows is no longer watched again after its feed is kicked, so allow it or add it as a device. A state-17 backup cannot be restored onto a state-16 desk, so going back to the older desk means restoring the state backup taken before the deploy.

### Restoring the agent's state

A state backup puts the agent's data back as it was when the backup was taken. Restore one when a deploy has damaged the data, after deploying a desk that fixes the migration, or after going back to the backed-up desk. Sessions, devices and tasks changed since the backup are lost.

What the harness and the clients see after a restore:

- **Sessions started after the backup** are not in the restored hosted map, so the harness's next hello ends them: the desk ends any live session the harness reports that its hosted map lacks.
- **Sessions in the backup the harness no longer runs** become failed at that hello, with `lost on harness restart`, if the backup had them starting, running or orphaned.
- **Clients** are not told: a restore sends no facts. They show the restored data after they refresh, such as when they reconnect.
- **Transient maps** are not in the backup, so they are not restored: each session's git state, its attention reason, the logins, and the host ticks. They come back as the harness and the hosts report them again.

The file in `.urb/put/` holds the jam of the exported atom. Clay can only read a file inside a desk, so the restore copies it into a scratch desk that holds nothing else, reads it there, cues it once to get the exported atom, and pokes the agent with that atom. The agent cues the atom again to get the state.

1. Make the scratch desk once per ship, in the dojo: `|new-desk %reins-bak`, then `|mount %reins-bak`.
2. Give it the marks a `.jam` file needs, on the machine that runs the pier: `cp <pier>/base/mar/jam.hoon <pier>/base/mar/mime.hoon <pier>/reins-bak/mar/`.
3. Copy the backup in, as `<pier>/reins-bak/reins-backup-<tag>.jam`, from where it was kept, such as `~/reins-bak/<ship>/<stamp>-<tag>.jam` for one `deploy-desk.sh` took (it leaves none in `.urb/put/`).
4. Commit it in the dojo with `|commit %reins-bak`. The dojo lists the new file, such as `+ /~ship/reins-bak/2/reins-backup-<tag>/jam`.
5. Read it into a dojo variable: `=dat .^(@ %cx /=reins-bak=/reins-backup-<tag>/jam)`. Check it holds a reins state with `-:(cue ;;(@ (cue dat)))`, which prints the state version, such as `16`.
6. Restore it: `:reins &reins-admin [%restore-state ;;(@ (cue dat))]`. The plain noun poke `:reins [%restore-state ;;(@ (cue dat))]` works too. The agent reads the data exactly as an upgrade reads a saved state, migrates an older state to the current one, and re-arms its timers and watches.
7. Check it with `=(.^(@ %gx /=reins=/export/noun) ;;(@ (cue dat)))`, which prints `%.y` when the agent holds the backed-up state. An older state is migrated, so for one this prints `%.n` and the client is the check.

Data that is not a jammed noun, or not a state the agent knows, makes the poke fail with `reins: restore data is not a jammed noun; state kept` or `reins: restore data does not fit any known state; state kept`, and the agent keeps the state it held. Only the ship itself can restore. The admin JSON decoder also takes `{"action":"restore-state","data":"<@uw>"}`, but the dojo is the way to restore.

A backup holds every session log the agent kept, and clay keeps every file ever committed to the scratch desk in its history, so restore on the ship the backup came from.
