# Testing reins

GitHub Actions (`.github/workflows/test.yml`) runs `desk-guard`, the harness typecheck and test suite, the client desktop tests (under `xvfb-run`), and the Android debug APK build on pushes to `master` and pull requests. Local verification adds the offline Hoon suites, the Python watchdog probe tests, the ops script suite, and live Urbit ship end-to-end tests.

Live `%reins` agent tests run on the `reins` dev fleet set from [hoon-development](https://github.com/nisfeb/hoon-development): two local fake ships, one acting as controller (`~fus`) and one acting as host (`~dux`) running the echo harness.

| Setting | Value |
| --- | --- |
| Fleet set | `reins` (in `hoon-development`'s `fleet/sets.conf`) |
| Ships | `~fus` (controller), `~dux` (host), piers under `~/fleet/piers/<ship>` |
| HTTP | `http://localhost:8131` (`~fus`), `http://localhost:8132` (`~dux`) |
| Dojo | `tmux attach -t fleet`, windows `fus` and `dux` |
| `%reins` | Installed and running on both; lick socket at `<pier>/.urb/dev/reins/reins.sock` |
| Test desk | `%reins-test` on `~fus`, mounted and initialized for `hoon-test-kit` |

Set `F=<path-to-hoon-development>/fleet/fleet`, `U=<path-to-hoon-development>/bridge/u`, `VERE=<path-to-vere>`, and `FLEET_WHO=<your-session-name>` before running live fleet commands.

## Everything at once

```sh
scripts/check-all.sh              # every suite, live ones included (about 15 minutes)
scripts/check-all.sh --no-live    # offline suites only (no fleet required)
scripts/check-all.sh --fleet-up   # start ~fus and ~dux first if they are down
scripts/check-all.sh --dry-run    # print each suite's command without running it
```

`scripts/check-all.sh` runs in order:

1. `desk-guard`: `python3 scripts/check-desk-guard.py`
2. `scripts-ops`: `scripts/check-ops.sh` (offline tests for `scripts/lib/ops.sh`, fleet registry validation and commands, and `add-machine.sh` / `remove-machine.sh` against a mocked ssh environment)
3. `harness-types` and `harness-tests`: `npm run typecheck` and `npm test` in `harness/`
4. `desk-offline`: `scripts/offline-tests.sh` (both Hoon suites via `vere eval`)
5. `client-desktop`: `./gradlew :composeApp:desktopTest` under `xvfb-run`
6. `client-android`: `./gradlew :androidApp:assembleDebug`
7. `desk-ship` and `e2e` (live): deploys `desk/` to `~fus` and `~dux`, runs `hoon-test.sh` on `~fus`, and runs `scripts/fleet-e2e.sh`

Every suite runs even if an earlier one fails, ending with a PASS/FAIL summary and the directory containing full logs. Reset the fleet set to `compiled` after a live e2e run.

## Resetting the dev fleet

```sh
$F reset reins compiled   # %reins on both ships, test desk ready, no allows
$F reset reins            # golden snapshot (platform only)
$F ls                     # check running ships
$F up reins               # restart ships from event logs
$F down reins             # stop the set when done
```

Start live tests from `compiled`, and reset afterwards since e2e runs leave allows, watched devices, and finished sessions behind. Update the snapshot after a baseline deploy with `$F snap reins compiled`.

## Offline tests (no ship required)

```sh
python3 scripts/check-desk-guard.py                                            # marks + protocol lockstep
scripts/offline-tests.sh                                                       # both Hoon suites (~589 arms)
scripts/offline-tests.sh desk/tests/app/reins.hoon                             # one Hoon suite
python3 scripts/hoon-test-kit/offline-test.py desk/tests/lib/reins.hoon test-de-admin  # one Hoon arm
python3 -m unittest discover -s probe                                          # watchdog probe (11 tests)
node --test tools/jamcue.test.mjs                                              # jam/cue codec
(cd harness && npm ci && npm run typecheck && npm test)                        # harness (~716 tests)
(cd client && JAVA_HOME=<path-to-jdk-25> xvfb-run -a ./gradlew :composeApp:desktopTest) # client (~1,322 tests)
```

Counts grow over time; check current totals without running:

```sh
grep -hE '^\+\+  test-' desk/tests/*/*.hoon | wc -l                 # Hoon test arms
grep -hE '^\s*(test|it)\(' harness/test/*.ts | wc -l                # harness tests
grep -rh '@Test' client/composeApp/src/desktopTest | wc -l          # client tests (live e2e included)
grep -h 'def test_' probe/test_probe.py | wc -l                     # probe tests
```

The offline Hoon suites run through `vere eval` via `scripts/hoon-test-kit/offline-test.py`. `desk/tests/lib/reins.hoon` tests pure codecs and helpers in `lib/reins.hoon`. `desk/tests/app/reins.hoon` drives the agent core in-process with `lib/test-agent.hoon`. Always treat the live ship run as the final verdict for Clay/Gall behavior.

`harness/test/run.mjs` isolates each run in a temporary `TMPDIR` removed on exit. Pass specific files to narrow a run (for example `node test/run.mjs test/update.test.ts`). Failures and hangs are summarized at the end via `test/fail-reporter.mjs`.

The client's `desktopTest` includes Compose UI smoke tests, which require a display (`xvfb-run -a` on headless Linux). Live cluster e2e tests in `LiveE2eTest` stay skipped unless `REINS_E2E=1`.

## Desk guard

```sh
python3 scripts/check-desk-guard.py            # compare against merge base with origin/master
python3 scripts/check-desk-guard.py HEAD~3     # compare against another base
```

Requires Python 3 standard library only and runs in CI as the `desk-guard` job. It fails when:

- **A mark lacks a default-sample test:** every `desk/mar/reins/*.hoon` (and any changed mark under `desk/mar/`) must have a test arm named `test-<mark>-mark-default-sample-validates` in `desk/tests/`. Clay builds a mark's dais from its default sample, so a mark that crashes on its bunt nacks every fact of that mark. Add any new mark to `FILES` in `hoon-test.conf` in the same change.
- **Protocol numbers disagree:** `++protocol` in `desk/lib/reins.hoon`, `PROTOCOL` in `harness/src/version.ts`, and `CLIENT_PROTOCOL` in `client/composeApp/src/commonMain/kotlin/io/nisfeb/reins/reins/Version.kt` must match (keep `PROTOCOL` in `probe/reins_probe.py` in sync as well).

Working-tree edits are inspected too, so you can run the guard before committing.

## Ship tests

```sh
scripts/hoon-test-kit/hoon-test.sh ~/fleet/piers/fus                           # both Hoon suites on the ship
scripts/fleet-e2e.sh                                                           # client live e2e on ~fus and ~dux (8 cases)
python3 scripts/hoon-test-kit/hoon-mutate.py ~/fleet/piers/fus --since HEAD    # mutation test recent changes
python3 scripts/hoon-test-kit/hoon-mutate.py ~/fleet/piers/fus --ops branch,equal,flag
$F reset reins compiled
```

`hoon-test.sh` syncs `lib/reins.hoon`, the agent, imported libs, and both test suites into `%reins-test` (never `%reins`), commits, and runs every `test-` arm over `conn.sock`.

`fleet-e2e.sh` configures `~dux` and `~fus` over `conn.sock`, starts the echo harness on `~dux` with `REINS_ECHO_USAGE=1` and a temporary project repo, reads each ship's `+code` without printing it, and executes 8 `LiveE2eTest` cases:

1. `fullStackEchoSession`: full client -> Eyre -> `~fus` -> Ames -> `~dux` -> lick -> harness round trip with turn echo, permission approval, and session end.
2. `taskLoopEcho`: task host behn tick loop binds a session, prompts the echo agent, and self-completes on the echoed completion token.
3. `dispatchSuggestsAndStarts`: fleet dispatch ranks `~dux` and its test account from reports and starts an echo session there.
4. `imageTurnEcho`: sends four ~400 KB images in one turn across Eyre, Ames, and lick, followed by a text turn.
5. `setModelQuiet`: verifies mid-session model switches travel as commands without logging a `/model` user turn.
6. `changesLookEcho`: verifies the Changes agent lists commits and renders diffs from the host repo.
7. `scheduleRunNowEcho`: fires a schedule immediately, confirms its fresh echo session runs, and removes the schedule.
8. `requestQueueEcho`: queues two feature requests for one app and confirms they execute sequentially.

Drivers that consume real model tokens (`claude-code`, `antigravity`, `hermes`) and manual two-ship task mirroring remain manual verification steps.

## Deploying a test change to the dev fleet

```sh
scripts/fleet-deploy.sh ~/fleet/piers/fus               # sync desk/, commit, install, wait for socket
scripts/fleet-deploy.sh ~/fleet/piers/dux
scripts/fleet-deploy.sh ~/fleet/piers/fus --test-desk   # also initialize %reins-test
```

`fleet-deploy.sh` refuses piers outside `~/fleet/piers`. For real ships, see [`RELEASING.md`](RELEASING.md#deploying-the-desk).

## Inspecting ship state

```sh
$U reins 'our'                                                                 # ~fus
$U reins:dux 'our'                                                             # ~dux
$U reins state reins                                                           # %reins state via dbug
$U reins '(en:json:html .^(json %gx /(scot %p our)/reins/(scot %da now)/devices/json))'
```

Only scry paths handled by `+on-peek` in `desk/app/reins.hoon` (listed in [`desk/README.md`](desk/README.md#scry-endpoints-on-peek)), since a missing raw `.^` scry crashes spider on the ship.
