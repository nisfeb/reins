# AGENTS.md

Instructions and repository conventions for coding agents working in `nisfeb/reins`.

## Repository layout

- `desk/`: `%reins` Urbit Gall agent (`app/reins.hoon`, `sur/reins.hoon`, `lib/reins.hoon`, `mar/reins/*.hoon`, `tests/`). Self-contained desk.
- `harness/`: Node/TypeScript daemon bridging the ship's lick socket to AI drivers (`src/drivers/`), mail/secret connections (`src/mail/`), git/move/reclaim/drain helpers, and the `bin/reins.mjs` CLI.
- `client/`: Kotlin Compose Multiplatform app (`composeApp/` shared code for desktop JVM and Android, `androidApp/` Android application shell).
- `probe/`: Zero-dependency Python 3 local health probe and watcher-only lick daemon (`reins_probe.py`, `test_probe.py`, `checks.example.json`, `systemd/reins-watcher.service`).
- `scripts/`: Verification, fleet provisioning, release, desk deployment, and vendored `hoon-test-kit/`.
- `tools/`: Standalone jam/cue codec utilities (`jamcue.mjs`, `jamcue.test.mjs`).
- `docs/`: Operational guide (`FLEET.md`) plus historical design specs, loop notes, and build plans under `docs/superpowers/` and `docs/loops/`.

## Core invariants

1. **Protocol lockstep (currently `22`).** Whenever you change the ship, harness, probe, or client wire protocol, bump all four protocol constants together in the same change and run `python3 scripts/check-desk-guard.py` to verify the desk, harness, and client numbers match:
   - `++protocol` in `desk/lib/reins.hoon`
   - `PROTOCOL` in `harness/src/version.ts`
   - `CLIENT_PROTOCOL` in `client/composeApp/src/commonMain/kotlin/io/nisfeb/reins/reins/Version.kt`
   - `PROTOCOL` in `probe/reins_probe.py`
2. **Every desk mark needs a default-sample test.** Every `desk/mar/reins/*.hoon` (and any changed mark under `desk/mar/`) must have a test arm named `test-<mark>-mark-default-sample-validates` in `desk/tests/` that runs `grab:noun` on its bunt and verifies invalid input fails. Add any new mark to `FILES` in `hoon-test.conf` in the same change.
3. **Desk state migrations (currently `state-24`).** Never break `on-load` upgrades from older `state-N` versions. Add a new `state-N` entry to `versioned-state`, handle migration in `on-load`, and add unit tests in `desk/tests/app/reins.hoon`.
4. **Client version lockstep.** Keep `reins.versionName` in `client/gradle.properties` equal to `CLIENT_VERSION` in `Version.kt`, and increment `reins.versionCode` on releases. `VersionTest` enforces equality.
5. **Verify both sides of the wire.** When changing any JSON shape, mark, scry, or lick message, inspect both the producer and consumer implementations (desk, harness, probe, client) rather than assuming symmetry.

## Running tests

Run the suites relevant to your change before committing, or run everything offline with `scripts/check-all.sh --no-live`. See [`TESTING.md`](TESTING.md) for full details.

```sh
# Desk protocol and mark guard (Python 3 stdlib only)
python3 scripts/check-desk-guard.py

# Ops scripts offline suite
scripts/check-ops.sh

# Offline Hoon unit suites (requires vere binary in $VERE or PATH)
scripts/offline-tests.sh

# Jam/cue codec tests
node --test tools/jamcue.test.mjs

# Watchdog probe tests
python3 -m unittest discover -s probe

# Harness typecheck and tests (Node >= 20)
(cd harness && npm ci && npm run typecheck && npm test)

# Client desktop unit + Compose UI smoke tests (JDK 25 + display / xvfb)
(cd client && xvfb-run -a ./gradlew :composeApp:desktopTest)

# Client Android debug APK build (JDK 25 + Android SDK 35)
(cd client && ./gradlew :androidApp:assembleDebug)
```

For live Urbit ship tests (`hoon-test.sh` and `fleet-e2e.sh`), claim the `reins` fleet set first and reset to `compiled` afterwards. Never test destructive or experimental changes against a production ship.

## Public repository and security hygiene

`nisfeb/reins` is a **public** GitHub repository.

- Never commit secrets, keystores (`*.jks`, `*.keystore`, `*.p12`, `*.pfx`, `keystore.properties`), ship `+code`s, `account-tokens.json`, `connections.json`, `.mcp.json`, or tokens.
- Never put personal hostnames, LAN or public IP addresses, non-standard personal SSH ports, real ship names, personal usernames or home directory paths, private hardware serials, or real user data in docs, examples, comments, or tests. Use generic stand-ins such as `~sampel-palnet`, `~zod`, `user@host`, `/home/user/...`, `100.64.0.1`, and port `22`.
- Keep operational infrastructure tables in local `~/.config/reins/fleet.json` (mode `600`), never in tracked docs or examples.

## Git and commit conventions

- Install the repository pre-commit hook with `scripts/install-hooks.sh`. It blocks symlinks, `node_modules`, files over 5 MB, and likely secrets.
- Follow Doom Emacs git commit conventions:
  - Subject line of at most 72 characters starting with a valid type (`feat`, `fix`, `docs`, `refactor`, `test`, `tweak`, `perf`, `nit`, `release`, `revert`, `bump`, `dev`, `merge`).
  - No scope except `ci` (write `fix: ...`, not `fix(harness): ...`).
  - Wrap commit message body lines at 72 characters.
  - Avoid `/` before an `@word` in commit bodies (it triggers the bump-hash check).
  - Do not add AI co-author or "Generated with ..." attribution trailers.
- Never bypass commit hooks with `--no-verify`.

## Documentation style

- Keep `README.md`, `desk/README.md`, `harness/README.md`, `client/README.md`, `docs/FLEET.md`, `TESTING.md`, and `RELEASING.md` accurate when adding or changing features.
- Do not use em-dashes in documentation prose.
- Do not hard-wrap markdown paragraphs or list items. Keep each paragraph and each list item on a single line, using line breaks only between blocks, list items, and table rows.
- Leave historical documents in `docs/superpowers/` and `docs/loops/` as point-in-time records unless explicitly asked to revise them.
