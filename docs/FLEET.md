# Adding and removing a fleet machine

A reins session host runs three components: a Groundwire comet running the `%reins` desk, the Node harness daemon, and two systemd user units (`reins-comet.service` and `reins-harness.service`). A watcher-only appliance replaces the Node harness with `probe/reins_probe.py --daemon` (`reins-watcher.service`) and never receives interactive coding sessions.

`scripts/add-machine.sh` provisions a fresh Linux host over ssh, registers its comet with your controller ship, and adds it to your local [fleet registry](../RELEASING.md#the-fleet-registry). `scripts/remove-machine.sh` tears down the machine's side cleanly.

## Before you start

- **Key-based ssh to the new machine.** `ssh user@host true` must succeed without a password prompt (`BatchMode=yes`).
- **Linux on `x86_64`** with `git`, `tmux`, `socat`, `rsync`, `curl`, `tar`, and `python3` on a non-interactive ssh shell's `PATH`. Session hosts also need `node` (version 20 or newer, matching `harness/package.json`) and `npm` on that non-interactive `PATH`. Watcher-only hosts (`--watcher`) do not need Node or npm.
- **Systemd user lingering enabled**, so services start at boot and survive logout. The script does not run `sudo`; if lingering is off, it prints `sudo loginctl enable-linger USER` and stops.
- **Repo access from the new machine.** The harness clones from your checkout's `origin` and self-updates from there. Make sure the new machine can run `git ls-remote` against that remote (for the public GitHub remote over HTTPS, no key is needed; for a private ssh mirror, add an ssh key on the host).
- **Resources:** 10 GB free in `$HOME`, 2 GB RAM available, port `8140` free, and a clock within one minute of the provisioning host.
- **Local fleet registry:** ensure `~/.config/reins/fleet.json` (mode `600`) exists before the `registry` step.

## Adding a machine

```sh
scripts/add-machine.sh user@host --name worker-1 --dry-run    # print planned steps; changes nothing
scripts/add-machine.sh user@host --name worker-1              # provision up to controller registration
scripts/add-machine.sh user@host --name worker-1 --from register --yes-controller
scripts/add-machine.sh user@host --name monitor-1 --port 22 --watcher --checks-config probe/checks.example.json
```

Options:

- `--name NAME`: machine name in the registry and scripts (defaults to the host's first label).
- `--port N`: ssh port (default `22`; pass explicitly even if `~/.ssh/config` defines it, so the registry records it).
- `--project-root DIR`: repeatable directory scanned for git repositories by the harness.
- `--watcher`: provisions a watcher-only appliance (no Node/npm harness; installs `probe/reins_probe.py` as `reins-watcher.service`; marks the host non-dispatchable for interactive sessions).
- `--checks-config FILE`: copies a local probe checks file to `~/.config/reins/checks.json` on the machine (used with `--watcher` or on a session host).

The client's Machines screen also includes an **Add machine** helper that builds this command and displays new machines as their health reports arrive.

## What each step does

| Step | What it does | Already done when |
| --- | --- | --- |
| `check` | Verifies OS, required tools, Node (unless `--watcher`), systemd lingering, disk, memory, clock, port `8140`, and `git ls-remote` from the host. Refuses targets or comets already registered under another name. | Always runs. |
| `comet` | Downloads and SHA-256 verifies the pinned Groundwire release into `~/.local/share/groundwire-reins`, installs a `gw-vere` shim, runs `gw-onboard --skip-attestation` in `tmux -L gw-reins` (up to one hour for comet mining), locks the pier to mode `700`, writes `reins-comet.service` (using `tmux -L gw-reins -f /dev/null` so tmux plugins cannot keep a zombie server alive) and `~/.local/bin/reins-comet-stop`, starts the unit, and creates `~/piers/<short-name>`. | Pier exists, `reins-comet` is active, and the comet answers. |
| `desk` | Creates and mounts `%reins` in the comet's dojo, syncs `origin/master`'s `desk/`, commits, installs `%reins`, and verifies the expected state version and protocol. | Mount and committed files match and `%reins` runs. |
| `harness` | For session hosts: clones the repo, runs `npm ci`, writes `~/.config/reins/harness.json` (mode `600`, preserving any existing file), installs `reins-harness.service` with self-repair `ExecStartPre`, starts it, and waits for its report. For `--watcher`: installs `probe/reins_probe.py`, optional `checks.json`, and `reins-watcher.service`. | Clone/install, config, unit, and running service all check out. |
| `register` | On the comet: runs `\|hi` to its star and the controller (a Groundwire comet must initiate contact) and pokes `[%allow ~controller]`. On the controller: pokes `[%allow ~comet]` and `[%watch-device ~comet]`, then confirms the comet appears online with health telemetry. | Controller already lists the comet online with health. |
| `registry` | Registers the machine in `~/.config/reins/fleet.json` via `scripts/fleet-registry.sh add`. | Machine is already present in the registry. |
| `state` | Runs `scripts/fleet-state.sh` to verify everything is current. | Always runs. |

`register` is the only step that modifies the controller ship. Without `--yes-controller`, the script prints the pokes and exits with status `2`. With `--yes-controller`, it takes a live state backup of the controller first (`~/reins-bak/<controller>/<stamp>-pre-add-<name>.jam`).

After provisioning a session host, log Claude in by opening **Machines -> machine -> Accounts** in the client and pasting a setup token from `claude setup-token` (or run `claude /login` interactively on the host).

## Fleet watchdog and watcher-only hosts

`probe/reins_probe.py` is a zero-dependency Python 3 health probe that runs in two modes:

- **`--once` (on session hosts):** when `~/.config/reins/checks.json` exists on a session host, the Node harness automatically runs `probe/reins_probe.py --once` on its reporting cadence and forwards the `watchdog` report (`role: "host"`) to the controller ship.
- **`--daemon` (on watcher-only appliances):** connects directly to the local comet's lick socket (`<pier>/.urb/dev/reins/reins.sock`) via `probe/systemd/reins-watcher.service` and sends machine health and check heartbeats every `intervalS` seconds (`role: "watcher"`). Watcher-only hosts never receive interactive coding sessions and are excluded from fleet updates (**Update when quiet**).

Supported check types in `~/.config/reins/checks.json` (see [`../probe/checks.example.json`](../probe/checks.example.json)):

- `http`: checks an HTTP URL for an expected status code within `timeoutS`.
- `docker`: verifies containers are running and checks restart counts within a sliding window (`maxRestartsInWindow` / `restartWindowS`).
- `systemd`: checks active status for `user` or `system` units.
- `path`: checks filesystem paths and/or USB vendor:product IDs.
- `disk`: warns or fails when a filesystem crosses `warnPct` or `critPct`.
- `freshness`: verifies the newest file matching a `glob` is younger than `maxAgeHours`.
- `command`: runs an explicit argv command and checks its exit code.

Set `bootGraceS` in `checks.json` (for example `120`) to defer service checks during the post-boot grace window while containers or units are starting. On the controller ship, `%reins` tracks host heartbeats (default 3-minute host-down threshold), debounces check failures across two consecutive reports, sends single recovery notices with outage duration, repeats critical alerts on a reminder cadence, and supports per-host or per-check mute windows from the Machines screen (or via `reins-watchdog` pokes).

## The master ticket

`gw-onboard` prints the new comet's master ticket to its tmux screen. `add-machine.sh` never captures that screen and restarts the comet in a fresh tmux server before interacting with the dojo, so the ticket never enters any log. To record it during onboarding, attach with `ssh -t user@host tmux -L gw-reins attach -t gw-reins` while the `comet` step runs.

The pier directory holds the comet's networking keys and is kept at mode `700`.

## Resuming a stopped run

Every step checks whether it is already complete before acting. Re-run the same command (or pass `--from STEP`) to resume after fixing an error:

```text
add-machine: stopped in step harness (above). Nothing after it was started.
  done before it:
    check     passed
    comet     ~sampel-palnet-..., unit reins-comet
    desk      state-25, protocol 22
  to resume, fix what it names and run:
    scripts/add-machine.sh user@host --name worker-1 --from harness
```

Config and unit files are written atomically via temp file + rename. If comet mining times out, the comet continues mining on the host and re-running resumes waiting.

## Removing a machine

First retire the machine in the client: open **Machines**, choose **Start draining**, clear live sessions, open tasks, and drain warnings, then click **Retire** so the controller forgets it (see [Pausing and retiring machines](../README.md#pausing-and-retiring-machines)). `remove-machine.sh` refuses to run while the controller still watches the machine unless `--watched` is passed (for dead machines dropped via Force retire).

```sh
scripts/remove-machine.sh worker-1 --dry-run
scripts/remove-machine.sh worker-1                       # stop and remove units; keep pier and checkout
scripts/remove-machine.sh worker-1 --purge               # also remove clean harness checkout
scripts/remove-machine.sh worker-1 --purge --purge-pier  # also delete pier (comet is gone permanently)
```

`remove-machine.sh` stops and disables `reins-harness` (or `reins-watcher`) and `reins-comet` gracefully (sending Ctrl-D to the dojo without killing `vere`), removes the systemd units and stop helper, and marks the machine `retired` in the local registry. Project directories are never touched.

## Upgrading the pinned Groundwire release

`add-machine.sh` pins `GW_TAG`, the SHA-256 of `groundwire-linux-x86_64.tar.gz`, and the SHA-256 of the `gw-vere` binary inside so new machines match your fleet's runtime. Update all three constants together when upgrading your fleet's Groundwire version.
