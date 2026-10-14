# Device provisioning design

Date: 2026-10-14
Status: approved (brainstorm), pending implementation plan

## Intent

Make devices cattle, not pets. From the Devices page, point reins at a server, and have it stand up a complete reins device with no hand-tuning: an Urbit comet, the reins desk, the harness, your AI accounts logged in, a sane dev baseline, and a security review. A device should be disposable. Tearing one down and standing up a replacement should be one action, not an afternoon.

This is the user's ask, verbatim in intent: "provision a new server, provide ssh access, and have reins set everything up for the new machine to be one of my available devices. If possible it should log in all of my AI API accounts and prepare the machine for development. Maybe even checking the security layout of the machine and suggesting improvements if appropriate. Cattle not pets."

## Decisions (from the brainstorm)

1. Server source is phased. SSH first: you bring a box and hand reins an IP plus an SSH key, and reins does the rest. A cloud provider driver that creates and destroys the box itself comes later as a clean wrapper.
2. The bootstrap engine is a hybrid. A deterministic scripted bootstrap builds the runtime (Urbit, harness, accounts), because the fleet should come up identical every time. A bounded Claude agent handles the two parts that need judgment: the security review and any dev-environment review beyond the fixed baseline.
3. Accounts log in fresh per box. Bootstrap installs the tooling, then surfaces an interactive login gate (a Claude OAuth code to paste, plus key injection for other providers from a reins-held key file). This sidesteps host-bound tokens and avoids copying a credential image around.
4. Each device boots its own throwaway comet. Comets are free and self-signing, which fits disposability.
5. Box footprint is an opinionated baseline plus suggest-only security. A fixed dev baseline installs unattended. The security pass audits and proposes per-item changes you approve one by one. It never auto-applies.
6. Dispose means decommission plus deregister plus wipe secrets. reins cannot destroy a box it did not create. Destroying the box itself arrives with the cloud phase.

## Architecture

The design reuses the three rails reins already has: the allow-list plus watch registration model, the session event and log stream, and the permission-prompt mechanism. It adds almost no new client UI or streaming code.

Components:

- bootstrap.sh. One idempotent script, the cattle core. It takes a manifest and runs steps that each check "already done?" before acting, the same pattern as the existing scripts/fleet-deploy.sh. A re-run converges instead of duplicating. This script is the single source of truth for what a device is made of.
- Provisioner. An existing device's harness runs the SSH and rsync work, streams output back as a session-style log, and relays the interactive gates to the client. The harness is Node, so ssh and rsync are straightforward. This keeps provisioning off the user's laptop and reuses the harness backend.
- Desk protocol. Two new pokes, %reins-provision and %reins-decommission, both gated by the existing allow-list (accepted only from allow-listed controller ships, the same trust model as %reins-command). A provision run is exposed as a session-kind job the client follows like any other session.
- Security and dev-review agent. Once the box is a live device, reins spawns a bounded Claude agent on it with an audit brief. It returns findings, each surfaced as an approvable prompt card.
- Provider driver (cloud phase). A create/destroy/describe interface behind which DigitalOcean, Linode, or AWS sit. The cloud phase wraps the SSH bootstrap, it does not replace it.

### Registration reuses what exists

The desk already has everything needed to register a device. Device reporting is pull-based: a controller %allows a ship, then %watches its /inventory, /report, /health, and /version paths, and the device appears in /x/devices. The device harness is passive.

- allow=(set ship) lives in agent state. The %allow and %disallow admin pokes are local-only (they require src.bowl == our.bowl). See desk/app/reins.hoon around the +allowed core (lines ~1155-1158) and the handlers (lines ~1420-1461).
- %watch-device is the idempotent re-sync poke that starts the four watches for a known ship.

So provisioning needs no new trust primitive. When the new comet's harness comes up and reports its ship name back through the provision log, the controller auto-issues %allow for that ship and then %watch-device, and the new device appears in the Devices list. Decommission issues %disallow, which also kicks the subscriptions and clears the device's entries.

## The bootstrap pipeline

bootstrap.sh takes a manifest produced by the Devices form and runs on the target over SSH. The target is assumed to be a fresh Debian or Ubuntu VPS with a sudo-capable user.

Manifest fields: target host and SSH identity reference, device name, comet (default) or bring-a-planet, pier path, HTTP port (default 8140), pinned vere version and reins git ref (so the fleet stays uniform), dev-baseline list, optional dotfiles, and the controller ship to register with.

Steps, each idempotent:

1. Preflight. Detect OS and arch, confirm a supported base, apt update, and enable linger (loginctl enable-linger) so the user's systemd units run without an active login session.
2. Dev baseline. Install git, build-essential, curl, python3, Node, and the common CLIs, plus dotfiles if given. This is the opinionated part and installs unattended.
3. Urbit runtime. Fetch the pinned vere binary.
4. Comet boot. Boot a fresh comet under the reins-comet systemd user unit. This is the slowest and flakiest step: it fetches the pill, boots the pier, finds a sponsor, and must reach a live conn.sock before the desk step can start. It can take several minutes, so the run streams its progress. The step is idempotent: a re-run adopts the existing pier rather than booting a second comet.
5. Desk. |new-desk and |mount %reins, rsync desk/ in, |commit, |install our %reins, and wait for the lick socket to appear. This is the generalized logic of scripts/fleet-deploy.sh, lifted off fleet piers.
6. Harness. Fetch reins at the pinned ref, npm install, write ~/.config/reins/harness.json pointing at the comet's lick socket, and install the reins-harness systemd user unit on the chosen HTTP port.
7. Account scaffold. Write the non-secret ~/.claude config (CLAUDE.md, settings.json, plugins, mcpServers wiring), then stop at the login gate (see below).
8. Register. The new harness reports its ship name back. The controller %allows it and %watch-devices it, and the device joins the Devices list.

Idempotency plus a pinned vere and git ref are what make this cattle. Every box comes up identical, and re-running fixes a half-finished one.

Decommission is the sibling path, driven by %reins-decommission: stop the reins-harness and reins-comet units, %disallow the ship on the controller (which kicks the watches and clears its entries), and wipe the box's secrets (the ~/.claude credentials and the reins key material). On the cloud phase this also destroys the instance.

## Protocol and job stream

A provision run is a long-running job with a live log and occasional interactive gates, which is what a session already is. So a provision run rides the session rails:

- It is a session-kind job. The provisioner harness emits the same event, log, and status stream a Claude session does. The client reuses the transcript view, the live log, search, and the permission-prompt path for the interactive gates.
- %reins-provision carries the manifest plus a reference to an SSH credential, never the key itself. It starts the run and returns a run id the client follows like a session. Gated by the allow-list.
- Prompt answers reuse the existing permission-answer poke. The login code and each approve-or-skip of a security finding come back the same way a tool-permission answer does today.
- %reins-decommission targets a device and streams the teardown the same way. Gated by the allow-list.

Credential handling. The SSH private key lives in a reins-held key file on the provisioner side, created empty for the user to fill, never fished out of the filesystem. It never transits ship logs (consistent with the existing rule that handoff chunks never land in ship logs). The poke references it, the harness reads it locally.

Device status. Devices gain a status: provisioning, ready, decommissioning, or gone. It is surfaced in the Devices list so a run in flight is visible even after its log is closed.

## Login and security-review flow

This is the judgment layer, the C half of the hybrid.

Account login gate. After the runtime is up, bootstrap pauses and the harness runs the claude login on the box, captures the OAuth URL or code it prints, and surfaces it as a prompt card in the run. The user pastes the code once, the harness feeds it to the waiting claude process, and then it injects the other provider keys (OpenRouter, Hermes, and so on) from the reins-held key file into the right config. Multiple accounts mean multiple gates in sequence. Nothing secret is logged.

Security-review agent. The box is now a live device, so reins spawns a bounded Claude agent on it with an audit brief: SSH config (password auth, root login), firewall and open ports, users and sudo, pending security updates, and listening services. It returns findings, each as an approvable card with a title, why it matters, and the exact command it would run. Approve and the agent applies it and re-checks. Skip and it moves on. Suggest-only, per item.

Dev-environment review. The same agent does a second pass noting anything project-specific worth adding beyond the fixed baseline (a JDK for the Kotlin client, hoon tooling, and the like), surfaced as the same approvable cards.

Both passes are just more cards on the same run. No new UI.

## Devices UI

This extends the existing machines panel (DevicesScreen to MachinesPanel on desktop, the two-tab home on phone). No new screen.

- A Provision device button opens a form that produces the manifest: host and SSH user, SSH credential picker (points at the reins-held key entry), device name, comet (default) or bring-a-planet, HTTP port (prefilled), dev-baseline toggles, optional dotfiles, and which accounts to log in. Start fires %reins-provision.
- The run opens as a session-style log with the login-code and security-finding prompt cards inline. Closing and reopening it from the device row keeps it streaming.
- Each device row gains a status chip (provisioning, ready, decommissioning, gone) and actions: open its provision log, Decommission, and Replace. Replace is the cattle button: decommission plus re-provision from the same saved manifest, one tap.
- Cloud phase layers in without reshaping this. The form gains a Create new instance toggle leading to a provider, region, and size picker that creates the box and then runs the exact same flow. Decommission on a cloud-born device also destroys the instance.

## Phasing

Each phase is its own implementation plan.

1. SSH bootstrap to a working device, plus decommission. You hand reins a host and an SSH key, it brings up a full device (comet, desk, harness, account login gate) and registers it with the controller, and Decommission tears it down and deregisters. This is the hard part and the spine.
2. Judgment layer. The security-audit agent with approvable findings, the dev-environment review, and polish on the account login gates.
3. Cloud driver. The provider interface and the first provider (DigitalOcean or Linode first for the simplest API, AWS spot later), wrapping phases 1 and 2 for one-tap birth and destroy. Note: only AWS offers literal spot instances, which are preemptible and can be reclaimed mid-run. Linode and DigitalOcean bill hourly on-demand, which achieves the same cheap-and-disposable goal without the preemption risk, so they are the safer first target for a live dev box.

## Testing

- bootstrap.sh is exercised against a throwaway VPS or a local container that looks like a fresh Debian box. Idempotency is verified by running it twice and asserting the second run changes nothing and the device still reports healthy.
- The desk pokes get default-sample tests (CI enforces this for every mark change), rehearsed on the fleet set (fus controller, dux host) before any comet or ricsul.
- The registration path is verified end to end on the fleet: provision a fleet host, assert it appears in /x/devices as ready, decommission it, assert it leaves.
- The security-review agent is checked against a deliberately weak box (password SSH on, firewall off) and asserted to surface those as findings.

## Open items to settle in the plan

- The exact shape of the reins-held SSH key file and the provider key file (one file with named entries, created empty, mode 600).
- Whether the provisioner is always a specific designated device or any ready device the controller picks, and how that choice surfaces in the form.
- The precise event vocabulary for a provision-kind session, so the client renders step progress (comet booting, desk committing) cleanly rather than as raw log lines.
