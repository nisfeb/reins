# Testing reins on the dev platform

CI does not run. The workflows in `.github/workflows/` are kept, but GitHub Actions billing is blocked, so every suite below is run locally before a change lands.

The `%reins` agent is tested on its own fleet set from [hoon-development](https://github.com/nisfeb/hoon-development). It has two fake ships built from the dev platform. One is the controller and one is the host that runs the echo harness. The old ~zod/~tyr pair (`deploy.sh`) is separate and untouched by anything here.

| | |
|---|---|
| set | `reins` (in hoon-development's `fleet/sets.conf`) |
| ships | `~fus` (controller), `~dux` (host), fake, piers `~/fleet/piers/<ship>` |
| HTTP | http://localhost:8131 (~fus), http://localhost:8132 (~dux) |
| dojo | `tmux attach -t fleet`, windows `fus`, `dux` |
| platform | grubbery and `%unix` (hoon-development `platform/`). Reins does not use them. |
| `%reins` | installed and running on both. Its lick socket is `<pier>/.urb/dev/reins/reins.sock`. |
| test desk | `%reins-test` on `~fus`, mounted, set up for the kit |

Below, `F=~/software/personal/hoon-development/fleet/fleet` and `U=~/software/personal/hoon-development/bridge/u`. Set `FLEET_WHO` to your session's name so claims know who is asking.

```sh
export VERE=~/software/vere-v4.6-linux-x86_64
```

## Everything at once

```sh
scripts/check-all.sh              # every suite, live ones included (about 15 minutes)
scripts/check-all.sh --no-live    # without the fleet
scripts/check-all.sh --fleet-up   # start ~fus and ~dux first if they are down
scripts/check-all.sh --dry-run    # print each suite's command
```

It runs, in order: the desk guard, `scripts/check-ops.sh` (offline checks of the release scripts' `ops.sh`: the ricsul cookie is staged once at top level and shredded on exit, and a ricsul read without it dies instead of staging a copy no trap shreds; the release review step with a fake reviewer; and the fleet registry in temp files: the load into the tables, each validation failure, the mode check, the fallback to the built-in tables, `fleet-registry.sh`'s `init`, `add`, `remove` and `set-state`, and that retired machines are skipped; and `add-machine.sh` and `remove-machine.sh` against a fake machine, which is an `ssh` on `PATH` that runs each command locally under a temp home directory, with fake `systemctl`, `tmux`, `node`, `npm` and `curl` and with `REINS_OPS_FAKES` standing in for every read and write of a ship), the harness typecheck and tests, the offline Hoon suites, the client's `desktopTest` under `xvfb-run`, the Android debug build, then the live suites. The live suites deploy `desk/` to `~fus` and `~dux` with `fleet-deploy.sh`, run `hoon-test.sh` on `~fus`, and run `fleet-e2e.sh`. Before them it checks the fleet: set `reins` claimed by your `FLEET_WHO`, and `~fus` and `~dux` up in the `fleet` tmux session with their `conn.sock` and HTTP answering. When something is off it says what and the command that fixes it, and skips the live suites, which then count as a failure. `--fleet-up` runs `fleet up reins` for you when the set is yours. It never stops a ship. Every suite runs even when an earlier one fails, and the run ends with one line per suite, PASS or FAIL with its counts, and the directory holding each suite's log. The e2e leaves state on the ships, so reset to `compiled` afterwards.

## Reset

```sh
$F reset reins compiled   # %reins on both ships, test desk set up, no allows
$F reset reins            # golden: the platform only
$F ls                     # are the ships up?
$F up reins               # restart from the event logs (vere 4.6 sometimes segfaults)
$F down reins             # stop the set when you are done
```

Start every test from `compiled`. Reset after the e2e, since it leaves the allow, the watched device and a finished session behind. Refresh the snapshot after a deploy that tests should start from, with `$F snap reins compiled`. For a throwaway point, `$F --fast snap reins before-x` takes seconds.

## Offline tests (no ship)

```sh
scripts/offline-tests.sh                                   # both Hoon suites, ~386 tests
scripts/offline-tests.sh desk/tests/app/reins.hoon         # one suite
python3 scripts/hoon-test-kit/offline-test.py desk/tests/lib/reins.hoon test-de-admin   # one arm
node --test tools/jamcue.test.mjs                          # the jam/cue codec
(cd harness && npm ci && npm test && npm run typecheck)    # the harness, ~406 tests, fake ship
JAVA_HOME=~/jdk-install/jdk-25 xvfb-run -a ./gradlew :composeApp:desktopTest   # in client/, ~828 tests
```

The counts are rough and grow with every change. Each runner prints its own total. To count without running:

```sh
grep -hE '^\+\+  test-' desk/tests/*/*.hoon | wc -l                 # Hoon arms
grep -hE '^\s*(test|it)\(' harness/test/*.ts | wc -l                 # harness tests
grep -rh '@Test' client/composeApp/src/*Test | wc -l                 # client tests, live e2e included
```

The Hoon suites run through `vere eval` with the kit's `offline-test.py`. `desk/tests/lib/reins.hoon` covers the pure codecs in `lib/reins.hoon`. `desk/tests/app/reins.hoon` drives the agent's door in-process with `lib/test-agent.hoon`. Its `/=  reins-agent  /app/reins` is built from the `FILES` entry `desk/app/reins.hoon=app/reins.hoon` in `hoon-test.conf`. The ship run is the verdict. To check a suite bites, break the code and rerun. For example, flipping the harness-down guard in `+on-tick`'s due filter (`?=(%down harness)` to `%up`) fails two agent tests.

The harness's `npm test` runs `harness/test/run.mjs`. It makes one temp directory per run, points `TMPDIR` at it for the tests, and removes it afterwards. Temp dirs made by tests therefore never outlive the run. With file arguments it runs only those, such as `node test/run.mjs test/update.test.ts`. With none it runs every `test/*.test.ts`. When anything fails, the run ends with a summary block naming each failed test (its file, its suites and its name, and the first line of the error) and each file that hung, so a flaky failure is never anonymous. On a hang it kills the hung files first, so the files that finished are still reported. The names come from `test/fail-reporter.mjs`, a reporter that runs beside the usual spec output.

The client's `desktopTest` includes the Compose UI smoke tests, hence `xvfb-run`. The live e2e in it is gated off unless `REINS_E2E=1`.

## Desk guard

```sh
python3 scripts/check-desk-guard.py            # against the merge base with origin/master
python3 scripts/check-desk-guard.py HEAD~3     # against another base
```

A check with no dependencies beyond Python 3. It is the `desk-guard` job in `.github/workflows/test.yml`, which would run on every push and pull request if Actions billing allowed. Run it locally before a push. It fails when:

- **A mark has no default-sample test.** Every `desk/mar/reins/*.hoon`, and any other file under `desk/mar/` changed since the base, needs an arm named `test-<mark>-mark-default-sample-validates` in `desk/tests/`. `<mark>` is the file name without `.hoon`. The arm runs the mark's `grab:noun` on its bunt and checks that garbage fails. Clay builds a mark's dais from its default sample, and a mark that crashes there nacks every fact of that mark. A new mark gets its arm, and its file in `hoon-test.conf`'s `FILES`, in the same change.
- **The protocol numbers disagree.** `++protocol` in `desk/lib/reins.hoon`, `PROTOCOL` in `harness/src/version.ts` and `CLIENT_PROTOCOL` in the client's `Version.kt` must be one number. Bump all three together.

Changes in the working tree count, so it can run before a commit.

## Ship tests

```sh
scripts/hoon-test-kit/hoon-test.sh ~/fleet/piers/fus       # both Hoon suites on the ship
scripts/fleet-e2e.sh                                       # the client's live e2e on ~fus and ~dux (8 cases)
python3 scripts/hoon-test-kit/hoon-mutate.py ~/fleet/piers/fus --since HEAD   # mutants no test kills
python3 scripts/hoon-test-kit/hoon-mutate.py ~/fleet/piers/fus --ops branch,equal,flag
$F reset reins compiled
```

On 2026-10-12 every mutant of `lib/reins.hoon` that builds was killed. That run used the default ops and `branch,equal,flag`, 64 mutants in all, and took about 5 minutes.

`hoon-test.sh` syncs `lib/reins.hoon`, the suites, the agent and the libs it imports into `%reins-test`, never `%reins`. It commits the test desk and runs every `test-` arm over the pier's conn.sock. The agent suite lands on the test desk as `tests/lib/reins-agent.hoon`, beside the lib suite of the same file name.

`fleet-e2e.sh` first sets the ships up over conn.sock with `reins-admin` pokes. `~dux` allows `~fus`, and `~fus` watches `~dux`. `~dux` becomes its own task host. The script explains why, since on a ship that never had a host, `taskLoopEcho`'s add can land before its own set-task-host and be refused. The script then writes a temp harness config with an `e2e` account and a temp project root holding one git repo named `e2e`. It starts the echo harness on `~dux`'s lick socket with `REINS_CONFIG` pointing at that config and `REINS_ECHO_USAGE=1`. Each ship's `+code` is read over conn.sock and handed to the test in its environment, never printed. The test takes the ships from `REINS_CONTROLLER` and `REINS_HOST`, whose defaults are `~zod` and `~tyr`.

It runs these 8 `LiveE2eTest` cases, each reported PASS or FAIL:

1. `fullStackEchoSession`, logged in to `~fus`. The path is client, Eyre, `~fus`, ames, `~dux`, lick, harness. A turn is echoed, a permission is asked and allowed, and the session ends.
2. `taskLoopEcho`, logged in to `~dux`, which is the task host, the assignee device and the harness's ship. A task is added, prompted by the behn loop, and done off the echoed completion token.
3. `dispatchSuggestsAndStarts`, logged in to `~fus`. It covers fleet dispatch. With `REINS_ECHO_USAGE=1` the echo driver gives the session's account fake usage, so the account has usage to rank. The account itself comes from the machine report. `~fus` watches `~dux` and its `/report`. The test polls `api.dispatch()` for up to 60 s until the project `REINS_E2E_PROJECT` (`<temp root name>/e2e`) lists `~dux` as its top machine and the `e2e` account is ranked. Then it starts an echo session on that machine with that account, sends `yo` and waits for `echo: yo`.
4. `imageTurnEcho`, logged in to `~fus`. Four images of about 400 KB go in one turn across Eyre, ames and lick, and the echo harness reports how many it got. A later text turn must still echo.
5. `setModelQuiet`. A model switch crosses both desks to the harness as a command, not a turn. The echo agent cannot switch, so its note comes back, and no `/model` user turn is logged.
6. `changesLookEcho`. A commit made in the e2e repo on the host is listed by the Changes agent, and its diff shows the file.
7. `scheduleRunNowEcho`. A schedule on the controller is run now. It starts a fresh echo session on the host with its prompt, which comes back echoed. Then the schedule is deleted.
8. `requestQueueEcho`. Two feature requests for one app are both started and run one at a time. The echo agent repeats its prompt with the done token, so each finishes as soon as it runs and the next starts.

Cases 5 to 8 log in to `~fus`. The script stops the harness at the end, and the ships keep running.

Not covered here: the `claude-code` driver, the Android build, and the two-ship task mirror the client README describes as manual. The driver would spend real tokens through the Agent SDK, so it stays a manual check. A real session on each account and a real Hermes turn are manual only.

## Deploying a change

```sh
scripts/fleet-deploy.sh ~/fleet/piers/fus               # copy desk/ in, commit, install, wait for the socket
scripts/fleet-deploy.sh ~/fleet/piers/dux
scripts/fleet-deploy.sh ~/fleet/piers/fus --test-desk   # also make %reins-test and run the kit's setup
```

On a ship without `%reins` it types `|new-desk %reins` and `|mount %reins` into the ship's dojo. Then it copies `desk/` into the mount as `deploy.sh` does and runs `|commit`. It waits for the desk's hash to change, runs `|install our %reins` when the agent is not running, and waits for the lick socket. It refuses a pier outside `~/fleet/piers`. Deploying to real ships is in [`RELEASING.md`](RELEASING.md#deploying-the-desk).

## Looking inside

```sh
$U reins 'our'                                     # ~fus
$U reins:dux 'our'                                 # set:ship picks the other ship
$U reins state reins                               # %reins's state through dbug (checked first)
$U reins '(en:json:html .^(json %gx /(scot %p our)/reins/(scot %da now)/devices/json))'
```

`state` checks the agent runs before reading. A raw `.^` you write is not checked, and one that misses crashes spider on the ship. Read only paths that `+on-peek` answers. The agent's own scry paths are in `desk/app/reins.hoon`'s `+on-peek`, such as `/x/devices`, `/x/tasks`, `/x/task-host` and the session paths.
