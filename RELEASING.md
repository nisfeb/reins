# Releasing reins

A release is a version bump on `master` tagged `vX.Y.Z`, pushed to your remotes, and published on [GitHub Releases](https://github.com/nisfeb/reins/releases). Because `nisfeb/reins` is public, GitHub Actions runs both CI tests (`.github/workflows/test.yml`) and release builds (`.github/workflows/release.yml`), and the client's in-app update check works without GitHub authentication.

Never commit a keystore, a keystore properties file, a token, or a `+code`. Keep them under `~/.config/reins/`, outside the repo, at mode `600`.

Current desk version: **state 26**, **protocol 23**.

## The scripts

`scripts/release.sh` automates version bumping, pushing, tagging, and local building/publishing, and `scripts/deploy-desk.sh` automates deploying `desk/` across a fleet. Every script supports `--dry-run`, which validates prerequisites and prints each planned action without making changes.

```sh
scripts/release.sh 0.2.107 --dry-run --notes notes.md          # rehearse
scripts/release.sh 0.2.107 --notes notes.md                    # release
scripts/release.sh 0.2.107 --notes notes.md --from build       # resume at a step
scripts/deploy-desk.sh all --yes-controller --dry-run          # rehearse a desk deploy
scripts/deploy-desk.sh host-a host-b                           # deploy host comets first
scripts/deploy-desk.sh controller --yes-controller             # then deploy the controller
scripts/fleet-state.sh                                         # inspect what runs where
scripts/fleet-registry.sh show                                 # list machines in the registry
```

The machines these scripts manage come from your local fleet registry (`~/.config/reins/fleet.json`, see [The fleet registry](#the-fleet-registry)).

**`release.sh`** runs from a clean worktree on a branch (never from the live checkout). It verifies that HEAD fast-forwards `origin/master` and `github/master`, that the live checkout is clean on `master`, and that all protocol numbers agree. Its steps are resumable via `--from STEP`:

1. `checks`: runs `scripts/check-all.sh` (see [`TESTING.md`](TESTING.md#everything-at-once)). Pass `--no-live` to skip fleet suites, or `--skip-checks` to bypass checks loudly.
2. `bump`: increments `reins.versionCode`, updates `reins.versionName` and `CLIENT_VERSION`, and commits `release: reins vX.Y.Z`.
3. `push`: pushes `master` to `origin`, fast-forwards the live checkout, and pushes `master` to `github`.
4. `tag`: tags `vX.Y.Z` at the release commit and pushes the tag to both remotes.
5. `build`: builds local release artifacts using `RELEASE_KEYSTORE_PROPS` (default `~/.config/reins/keystore.properties`) and `client/scripts/build-appimage.sh`, verifying APK metadata and signature. Note that `client/androidApp/build.gradle.kts` currently builds only `arm64-v8a` (`isUniversalApk = false`), so for CI-built releases use `.github/workflows/release.yml` after the `tag` step (or stop `release.sh` before `build`).
6. `publish`: creates or updates the GitHub release via `gh release create`.
7. `state`: runs `scripts/fleet-state.sh`.

**The review gate:** whenever `desk/sur`, `desk/mar`, the newest `state-N` in `desk/app/reins.hoon`, or any protocol number changed since the previous tag, `release.sh` refuses unless `--reviewed NOTE` records a reference to the cross-component review.

**`deploy-desk.sh`** takes machine names from the fleet registry (or `all` for every non-retired machine) and deploys committed `desk/` files. It inspects every target first (desk hash, state version, session count, changed files, `/x/export` availability) and aborts before touching any ship if a target is not ready. For each ship:

1. Exports a live state backup via `.reins-backup-<stamp>-<tag>/jam .^(@ %gx /=reins=/export/noun)`, copies it locally to `~/reins-bak/<ship>/<stamp>-<tag>.jam` (mode `600`), verifies size, and deletes the temporary copy in `.urb/put/`.
2. Copies the mounted desk to `~/reins-bak-<stamp>-<tag>-<ship>` on the ship's host.
3. Syncs `desk/` into the mount with `rsync -a --exclude=.urb` (never `--delete`), warning if extra files exist in the mount.
4. Commits `%reins` (via the ship's tmux dojo pane or its `%mcp` server) and waits for the desk hash to change and for `gall: bumped %reins` without migration errors.
5. Verifies that `%reins` is running at the expected state version and protocol, and that the session count did not drop to zero from nonzero.

The controller ship always deploys last, after all hosts succeed, and requires `--yes-controller` (or `--yes-<name>`). Rehearse on the fake dev ship `~fus` first with `scripts/deploy-desk.sh fus`.

**`fleet-state.sh`** is read-only. For every non-retired host with a harness it compares the running harness commit against the checkout HEAD and `origin/master`. For every ship it checks desk revision, hash, state version, protocol, and mount parity, and verifies that the fleet registry matches the controller's `/x/devices` list.

### The fleet registry

Store your fleet topology locally at `~/.config/reins/fleet.json` (mode `600`, or the path in `REINS_FLEET`). `scripts/lib/ops.sh` loads and validates this file, refusing permissions readable or writable by group or others.

```json
{
  "machines": [
    {
      "name": "host-a",
      "ship": "~sampel-comet-...",
      "role": "host",
      "state": "active",
      "ssh": "user@host-a",
      "port": 22,
      "home": "/home/user",
      "pier": "/home/user/.local/share/groundwire-reins/sampel-comet-...",
      "checkout": "/home/user/reins",
      "harness": true,
      "tmux": { "server": "gw-reins", "pane": "gw-reins" },
      "desk": { "via": "dojo" }
    }
  ]
}
```

| Field | What it holds |
| --- | --- |
| `name` | Unique machine name (lowercase letters, digits, dashes). `all`, `fus`, and `controller` are reserved. |
| `ship` | Unique Urbit ship `@p`. |
| `role` | `host` or `controller` (at most one non-retired controller). |
| `state` | `active`, `paused`, `draining`, or `retired`. Scripts skip retired machines. |
| `ssh`, `port` | `local` for the machine running the scripts, or an ssh target (`user@host` or host alias) and port. |
| `home` | Remote home directory where desk backups (`reins-bak-*`) are stored. Required unless `ssh` is `local`. |
| `pier` | Absolute path to the ship's pier (`<pier>/reins` is the mounted desk). |
| `checkout`, `harness` | Absolute path to the harness checkout (or `null`) and whether the machine runs a harness (`false` for controller-only or watcher-only machines). |
| `tmux` | For `desk.via` `dojo`: tmux `server` (`default` or `-L` name) and `pane` target. |
| `desk` | `{"via": "dojo"}` for tmux dojo + `conn.sock`, or `{"via": "mcp", "url": "https://ship.example.com/mcp", "server": "NAME"}` for a ship managed via its `%mcp` server (at most one ship). |

Manage the registry with `scripts/fleet-registry.sh`:

```sh
scripts/fleet-registry.sh show
scripts/fleet-registry.sh check
scripts/fleet-registry.sh add host-b --ship ~sampel-palnet --ssh user@host-b --port 22 \
  --home /home/user --pier /home/user/piers/sampel-palnet --checkout /home/user/reins
scripts/fleet-registry.sh set-state host-b draining
scripts/fleet-registry.sh remove host-b
```

Adding or retiring a machine in the registry does not update the controller ship itself. Use `scripts/add-machine.sh` and `scripts/remove-machine.sh` (see [`docs/FLEET.md`](docs/FLEET.md)) for end-to-end provisioning and teardown.

## Commit hooks

Run `scripts/install-hooks.sh` to install `scripts/hooks/pre-commit` into git's hooks directory (shared across worktrees). It respects any existing `core.hooksPath` and leaves `commit-msg` hooks untouched.

The pre-commit hook blocks symlinks, `node_modules`, files over 5 MB, and likely secrets (`*.jks`, `*.keystore`, `*.p12`, `*.pfx`, `keystore.properties`, `account-tokens.json`, `connections.json`, private key blocks, and API tokens). Override a verified false positive for one commit with `REINS_HOOK_ALLOW=1 git commit ...`.

## Remotes

If you run a private fleet mirror alongside GitHub, push releases to both remotes:

| Remote | What it is |
| --- | --- |
| `origin` | The git remote your fleet harnesses fetch on `Update harness` and `Update when quiet`. |
| `github` | `https://github.com/nisfeb/reins` (public). Hosts CI, GitHub Releases, and client downloads. |

If your fleet harnesses pull directly from `https://github.com/nisfeb/reins`, a single `origin` remote pointing at GitHub is enough.

## 1. Bump the version

Update both version files in one commit:

- `client/gradle.properties`: increment `reins.versionCode` by 1 and set `reins.versionName=X.Y.Z`.
- `client/composeApp/src/commonMain/kotlin/io/nisfeb/reins/reins/Version.kt`: set `CLIENT_VERSION = "X.Y.Z"` (enforced by `VersionTest`).

Any wire protocol change must bump the protocol number in all four locations as part of the feature change (not the release commit): `++protocol` in `desk/lib/reins.hoon`, `PROTOCOL` in `harness/src/version.ts`, `CLIENT_PROTOCOL` in `Version.kt`, and `PROTOCOL` in `probe/reins_probe.py`. Run `python3 scripts/check-desk-guard.py` to verify.

Run the test suites (see [`TESTING.md`](TESTING.md)), then commit:

```sh
git commit -am "release: reins vX.Y.Z"
```

## 2. Push and tag

```sh
git push origin master
git push github master   # if separate from origin
git tag vX.Y.Z
git push origin vX.Y.Z
git push github vX.Y.Z   # if separate from origin
```

Push `master` to the remote your harnesses pull from before running `Update when quiet`.

## 3. Build and publish via GitHub Actions

`.github/workflows/release.yml` runs via `workflow_dispatch` on a `vX.Y.Z` tag (in the GitHub UI: Actions -> `release` -> Run workflow -> select tag `vX.Y.Z`, or `gh workflow run release.yml --ref vX.Y.Z -R nisfeb/reins`). It runs every job of `test.yml` on the tag first, and drafts, builds and publishes nothing if one fails.

The workflow performs four jobs:

1. **`tagcheck`:** verifies the tag matches `reins.versionName` in `client/gradle.properties` and creates (or reuses) a draft GitHub Release.
2. **`build-android`:** when repository signing secrets (`RELEASE_KEYSTORE_BASE64`, `RELEASE_STORE_PASSWORD`, `RELEASE_KEY_ALIAS`, `RELEASE_KEY_PASSWORD`) are set, installs JDK 25 and Android SDK 35, builds the signed `arm64-v8a` APK (`reins-X.Y.Z-arm64-v8a.apk`), generates `latest.json`, and uploads both directly to the draft release. Without signing secrets, the job skips cleanly and the release ships desktop only.
3. **`build-desktop`:** builds the Linux `x86_64` AppImage (`reins-x86_64.AppImage`) via `client/scripts/build-appimage.sh` and uploads it directly to the draft release.
4. **`release`:** verifies assets, adds the AppImage URL and SHA-256 digest to `latest.json` (if present), and publishes the release (marking `-rc`, `-beta`, and `-alpha` tags as pre-releases).

## Local build (alternative)

To build release installers locally from a clean checkout at the release commit with JDK 25 and Android SDK 35:

```sh
cd client
export JAVA_HOME=<path-to-jdk-25>
export ANDROID_HOME=<path-to-android-sdk>

# Signed Android arm64-v8a APK (requires RELEASE_KEYSTORE_PROPS):
RELEASE_KEYSTORE_PROPS=~/.config/reins/keystore.properties ./gradlew :androidApp:assembleRelease

# Linux x86_64 AppImage (outputs client/dist/reins-x86_64.AppImage):
scripts/build-appimage.sh
```

`RELEASE_KEYSTORE_PROPS` must point to a properties file containing `storeFile`, `storePassword`, `keyAlias`, and `keyPassword`. If it is unset or missing, Gradle still succeeds but produces an unsigned APK that Android will refuse to install.

Release notes should state the protocol number, whether the desk state changed (requiring a desk deploy across all ships), how harnesses update (`Update when quiet`), and the user-facing changes.

## The in-app update check

The client checks `https://api.github.com/repos/nisfeb/reins/releases/latest` at most once a day, reading only `tag_name` and `html_url`. Because `nisfeb/reins` is public, this works out of the box without GitHub credentials. When `tag_name` is newer than `CLIENT_VERSION` (ignoring pre-releases), the Machines screen links to the release page.

The client does not read `latest.json` or auto-download binaries itself. `latest.json` is generated by the CI release workflow as a SHA-256 manifest for downstream updaters or scripts.

## Deploying the desk

Any release that modifies `desk/` must be deployed to every ship in the cluster. Harnesses self-update, but desks do not. Rehearse on the `reins` dev fleet set first (`scripts/fleet-deploy.sh`, `hoon-test.sh`, `scripts/fleet-e2e.sh`; see [`TESTING.md`](TESTING.md)), then deploy host comets before the controller ship.

`scripts/deploy-desk.sh` automates these steps. To deploy manually on a ship:

1. **Back up the mounted desk** on the ship's host to `~/reins-bak-<yyyymmdd>-<hhmm>-<tag>` (tag uses lowercase letters, digits, and dashes only so the app's Backups view recognizes it).
2. **Back up live agent state** in the dojo: `.reins-backup-<tag>/jam .^(@ %gx /=reins=/export/noun)`. Verify `<pier>/.urb/put/reins-backup-<tag>.jam` is non-empty, copy it off the ship at mode `600`, and delete the file in `.urb/put/` (it contains session logs).
3. **Sync `desk/`** into the mount: `rsync -a --exclude='.urb' desk/ <pier>/reins/`. Add `--delete` only when files were removed from `desk/` and you have verified nothing extra lives in the mount.
4. **Commit** in the dojo with `|commit %reins` (run `|install our %reins` only on a fresh install). Confirm `gall: bumped %reins` with no `reins-state-migration-failed`.
5. **Verify** the agent is running at the expected state version and protocol: check `-:(cue .^(@ %gx /=reins=/export/noun))` and `.^(json %gx /=reins=/devices/json)`, verify the session count did not drop, and confirm no update-needed banner appears in the client.

When a release bumps the protocol number, deploy the desk on all ships, update harnesses with **Update when quiet**, and install the matching client release.

### Restoring the agent's state

Use a `.jam` backup from `/x/export` to roll back agent state after a bad migration or when reverting to an older desk. Changes made after the backup was taken are lost.

After a restore:

- Sessions started after the backup are ended by the harness on its next hello.
- Sessions in the backup that the harness is no longer running become `failed` (`lost on harness restart`).
- Clients receive no push facts on restore and reflect the restored state once they refresh or reconnect.
- Transient maps (git state, attention reason, login verification results, host ticks) repopulate automatically as harnesses and hosts report in.

To restore on the ship the backup came from:

1. Create and mount a scratch desk once per ship in the dojo: `|new-desk %reins-bak` and `|mount %reins-bak`.
2. Copy required marks into the scratch desk on the host: `cp <pier>/base/mar/jam.hoon <pier>/base/mar/mime.hoon <pier>/reins-bak/mar/`.
3. Copy the backup file to `<pier>/reins-bak/reins-backup-<tag>.jam`.
4. Commit in the dojo: `|commit %reins-bak`.
5. Load and inspect the backup: `=dat .^(@ %cx /=reins-bak=/reins-backup-<tag>/jam)` and check `-:(cue ;;(@ (cue dat)))` prints the expected state version.
6. Restore: `:reins &reins-admin [%restore-state ;;(@ (cue dat))]`. The agent migrates older states to the current state and re-arms timers and watches.
7. Verify with `=(.^(@ %gx /=reins=/export/noun) ;;(@ (cue dat)))` (prints `%.y` for same-version restores; migrated states print `%.n` and should be checked in the client).

Invalid or unrecognized data fails the poke without touching the current state. Only the ship itself can execute `%restore-state`.
