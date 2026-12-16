# Adding and removing a fleet machine

A reins fleet machine runs three things: a Groundwire comet with the `%reins` desk, the harness, and two systemd user units that keep both running. `scripts/add-machine.sh` sets all of that up on a fresh Linux machine over ssh, registers the comet with the controller, and adds the machine to the [fleet registry](../RELEASING.md#the-fleet-registry). `scripts/remove-machine.sh` undoes the machine's side. Both run on the main machine (foundation), from any checkout.

## Before you start

- **ssh from the main machine to the new one, with keys.** `ssh user@host true` must work with no password prompt. The scripts use `BatchMode`, so a prompt is a failure.
- **Linux on x86_64**, with `git`, `tmux`, `socat`, `rsync`, `curl`, `tar`, `node` (the version in `harness/package.json`'s `engines`, 20 or newer) and `npm` on the PATH of a non-interactive ssh shell. A node installed by a version manager that only an interactive shell loads does not count.
- **Lingering for the user**, so its services start at boot and survive a logout. The script does not use sudo. When lingering is off it prints the line to run on the machine and stops: `sudo loginctl enable-linger USER`.
- **The new machine can read the repo.** The harness is cloned from this checkout's `origin` and updates itself from there, so the machine needs its own access. For the ssh remote that means a key on the new machine (`ssh-keygen -t ed25519`, no passphrase) whose public half is in `~/.ssh/authorized_keys` on the repo's host. `check` tests this with `git ls-remote` from the machine and says so when it fails. That first contact accepts and keeps the repo host's key, as a first ssh by hand would.
- **10 GB free in the home directory, 2 GB of memory available, port 8140 free, and a clock within a minute of the main machine's.**
- **A fleet registry.** Run `scripts/fleet-registry.sh init --write` once if `~/.config/reins/fleet.json` does not exist. The `registry` step stops without one.

## The command

```sh
scripts/add-machine.sh user@host --name mini --dry-run    # print every step; connects to nothing
scripts/add-machine.sh user@host --name mini              # everything up to the controller
scripts/add-machine.sh user@host --name mini --from register --yes-controller
scripts/add-machine.sh user@host --name beelink --port 4141 --watcher --checks-config probe/checks.beelink.example.json
```

`--name` is what the registry and the other scripts call the machine. It defaults to the host's first label. `--port N` is the ssh port (default 22; give it even when `~/.ssh/config` names one, since the registry records it). `--project-root DIR` (repeatable, default `~/software/personal`) lists the directories the harness scans for projects, as the new machine sees them. `--watcher` sets up a watcher-only appliance (no Node/npm harness, installs `probe/reins_probe.py` as `reins-watcher.service`, marks the host non-dispatchable for interactive coding sessions); pair with `--checks-config FILE` to seed `~/.config/reins/checks.json`.

The app's Machines screen has **Add machine**, which builds this command from a target and a name, and then lists the machines that appear on the controller with their health as it arrives.

## What each step does

| Step | What it does | Already done when |
| --- | --- | --- |
| `check` | One ssh that reads the machine: OS, tools, node, systemd and lingering, disk, memory, clock, port 8140, and `git ls-remote` of the repo from the machine. It also refuses a target or a comet the registry already has under another name. It changes nothing but the machine's `known_hosts`. | It always runs. |
| `comet` | Installs the pinned Groundwire release under `~/.local/share/groundwire-reins` (downloaded from its GitHub release and checked against a SHA-256 kept in the script; its `gw-vere` must be the binary foundation's comet runs). Renames `gw-vere` to `gw-vere.real` behind a shim that names the PKI gateway on a first boot. Runs `gw-onboard --skip-attestation` in `tmux -L gw-reins`, which mines the comet's key and boots it, and waits, with a line every minute, for up to an hour. Then makes the pier mode 700, stops the comet gracefully, ends that tmux server, writes `reins-comet.service` (using `tmux -L gw-reins -f /dev/null` so user tmux plugins cannot keep a zombie server alive) and `~/.local/bin/reins-comet-stop`, starts the unit, and links `~/piers/<first word>` to the pier. | A pier exists, `reins-comet` is active and the comet answers. |
| `desk` | Types `\|new-desk %reins` and `\|mount %reins` in the comet's dojo, syncs `origin/master`'s `desk/` into the mount, types `\|commit %reins` and `\|install our %reins`, and checks that the agent runs at that desk's state version and protocol. | The mount matches, the committed agent files match and the agent runs. |
| `harness` | Clones the repo to `~/software/personal/reins`, runs `npm ci`, writes `~/.config/reins/harness.json` (mode 600: the pier and the project roots, no accounts), writes `reins-harness.service` with the self-repair `ExecStartPre` line from `harness/systemd/reins-harness.service`, starts it, and waits for the harness to report to the comet. An existing `harness.json` is never rewritten. | Each part is checked on its own: the clone, `node_modules`, the config, the unit, the running service. |
| `register` | On the comet: `\|hi` to `~tyr`, its star and the controller (a Groundwire comet must speak first), then `[%allow ~controller]`. On the controller: `[%allow ~comet]` and `[%watch-device ~comet]`. Then checks that the controller lists the comet online with a health report, which a comet gives only to a ship it allows. | The controller already lists the comet online with a health report. |
| `registry` | `scripts/fleet-registry.sh add` with the ship, ssh target and port, home, pier, checkout and tmux names it learned. | The registry has the machine. |
| `state` | `scripts/fleet-state.sh`, which must show everything current. | It always runs. |

`register` is the only step that writes to the controller. Without `--yes-controller` it prints the pokes and where each goes, and stops with exit status 2. With the flag it first takes a state backup of the controller, the same one `deploy-desk.sh` takes, to `~/reins-bak/<controller>/<stamp>-pre-add-<name>.jam`.

One thing is left when the script ends, and it stays a person's: the Claude login. In the app, open Machines, the new machine, Accounts, and paste a setup token from `claude setup-token`. The starter `harness.json` has no accounts, so the token goes to the default account at `~/.claude`.

## The master ticket

`gw-onboard` prints the new comet's master ticket on its screen. The script never reads that screen while `gw-onboard` runs, and it restarts the comet in a fresh tmux server before it reads the dojo, so the ticket is in no log and no transcript. That also means the ticket is gone once the comet step ends. To keep it, attach while the comet boots with the command the script prints (`ssh -t user@host tmux -L gw-reins attach -t gw-reins`). Attach the same way if the step seems stuck: `gw-onboard` may be waiting for an answer.

The pier holds the comet's networking keys. It is mode 700, and no script prints anything from inside it.

## Resuming

Every step first checks whether it is already done and says so. A run that stopped is resumed by running the same command again, or from a step with `--from STEP`. When a step fails the script says which step, lists the steps done before it, and prints the one command that resumes:

```
add-machine: stopped in step harness (above). Nothing after it was started.
  done before it:
    check     passed
    comet     ~sampel-palnet-..., unit reins-comet
    desk      state-16, protocol 14
  to resume, fix what it names and run:
    scripts/add-machine.sh user@host --name mini --from harness
```

`harness.json` and the unit files are written to a temp file beside them and renamed, so a run that dies midway leaves the old file or none. A comet that is still being mined when the script times out keeps going on the machine. Running the script again goes on waiting for it.

## Removing a machine

Retire the machine in the app first: on Machines, Start draining, clear its checklist (move or end its sessions, reassign its tasks), then Retire. That makes the controller forget it. See [Pausing and retiring machines](../README.md#pausing-and-retiring-machines). This script is the second half, the machine's own side, and it refuses to run while the controller still lists the machine.

```sh
scripts/remove-machine.sh mini --dry-run
scripts/remove-machine.sh mini                       # stop and remove the two units; keep everything else
scripts/remove-machine.sh mini --purge               # also remove the harness checkout
scripts/remove-machine.sh mini --purge --purge-pier  # also remove the pier: the comet is gone for good
```

It stops and disables `reins-harness` and then `reins-comet` (a graceful stop: Ctrl-D in the dojo, vere is never killed), removes the two unit files and the stop script, and marks the machine `retired` in the registry, so every script skips it. Sessions running on the machine end with its harness, so move or end them first.

Without `--purge` the pier, the checkout and `~/.config/reins` stay. `--purge` removes the checkout unless it has uncommitted changes or commits no remote has. `--purge-pier` needs `--purge` too, and removes the pier and its `~/piers` link. The comet's keys go with it. Project directories are never touched.

It writes nothing to the controller. For a machine that is already dead and cannot be drained, Force retire in the app drops it from the controller, and `--watched` lets this script run while the controller still lists it.

## Moving to a newer Groundwire release

`add-machine.sh` pins one release: `GW_TAG`, the SHA-256 of its `groundwire-linux-x86_64.tar.gz`, and the SHA-256 of the `gw-vere` inside. It refuses to run when foundation's own `gw-vere.real` is a different binary, so a new machine never runs another runtime than the fleet. After the fleet's comets move to a newer release, update those three values together.
