# Testing reins on the dev platform

The `%reins` agent is tested on its own fleet set from
[hoon-development](https://github.com/nisfeb/hoon-development): two fake
ships built from the dev platform, one the controller and one the host
that runs the echo harness. The old ~zod/~tyr pair (`deploy.sh`) is
separate and untouched by anything here.

| | |
|---|---|
| set | `reins` (in hoon-development's `fleet/sets.conf`) |
| ships | `~fus` (controller), `~dux` (host), fake, piers `~/fleet/piers/<ship>` |
| HTTP | http://localhost:8131 (~fus), http://localhost:8132 (~dux) |
| dojo | `tmux attach -t fleet`, windows `fus`, `dux` |
| platform | grubbery and `%unix` (hoon-development `platform/`); reins does not use them |
| `%reins` | installed and running on both; its lick socket is `<pier>/.urb/dev/reins/reins.sock` |
| test desk | `%reins-test` on `~fus`, mounted, set up for the kit |

Below, `F=~/software/personal/hoon-development/fleet/fleet` and
`U=~/software/personal/hoon-development/bridge/u`. Set `FLEET_WHO` to
your session's name so claims know who is asking.

```sh
export VERE=~/software/vere-v4.6-linux-x86_64
```

## Reset

```sh
$F reset reins compiled   # %reins on both ships, test desk set up, no allows
$F reset reins            # golden: the platform only
$F ls                     # are the ships up?
$F up reins               # restart from the event logs (vere 4.6 sometimes segfaults)
$F down reins             # stop the set when you are done
```

Start every test from `compiled`, and reset after the e2e (it leaves
the allow, the watched device and a finished session behind). Refresh it
after a deploy that tests should start from: `$F snap reins compiled`.
For a throwaway point, `$F --fast snap reins before-x` takes seconds.

## Offline tests (no ship)

```sh
scripts/offline-tests.sh                                   # both suites, 59 tests, ~10 s
scripts/offline-tests.sh desk/tests/app/reins.hoon         # one suite
python3 scripts/hoon-test-kit/offline-test.py desk/tests/lib/reins.hoon test-de-admin   # one arm
node --test tools/jamcue.test.mjs                          # the jam/cue codec
(cd harness && npm ci && npm test && npm run typecheck)    # the harness, 72 tests, fake ship
JAVA_HOME=~/jdk-install/jdk-17.0.12+7 xvfb-run -a ./gradlew :composeApp:desktopTest   # in client/, 113 tests
```

The Hoon suites run through `vere eval` with the kit's
`offline-test.py`: `desk/tests/lib/reins.hoon` covers the pure codecs in
`lib/reins.hoon`, and `desk/tests/app/reins.hoon` drives the agent's door
in-process with `lib/test-agent.hoon` (its `/=  reins-agent  /app/reins`
is built from the `FILES` entry `desk/app/reins.hoon=app/reins.hoon` in
`hoon-test.conf`). The ship run is the verdict. To check a suite bites,
break the code and rerun: flipping the harness-down guard in `+on-tick`'s
due filter (`?=(%down harness)` to `%up`) fails two agent tests.

The client's `desktopTest` includes the Compose UI smoke tests, hence
`xvfb-run`; the live e2e in it is gated off unless `REINS_E2E=1`.

## Desk guard

```sh
python3 scripts/check-desk-guard.py            # against the merge base with origin/master
python3 scripts/check-desk-guard.py HEAD~3     # against another base
```

A check CI runs on every push and pull request (the `desk-guard` job in
`.github/workflows/test.yml`), with no dependencies beyond Python 3. It
fails when:

- **A mark has no default-sample test.** Every `desk/mar/reins/*.hoon`,
  and any other file under `desk/mar/` changed since the base, needs an
  arm named `test-<mark>-mark-default-sample-validates` in `desk/tests/`,
  where `<mark>` is the file name without `.hoon`. The arm runs the
  mark's `grab:noun` on its bunt (and checks garbage fails): clay builds
  a mark's dais from its default sample, and a mark that crashes there
  nacks every fact of that mark. A new mark gets its arm, and its file in
  `hoon-test.conf`'s `FILES`, in the same change.
- **The protocol numbers disagree.** `++protocol` in `desk/lib/reins.hoon`,
  `PROTOCOL` in `harness/src/version.ts` and `CLIENT_PROTOCOL` in the
  client's `Version.kt` must be one number; bump all three together.

Changes in the working tree count, so it can run before a commit.

## Ship tests

```sh
scripts/hoon-test-kit/hoon-test.sh ~/fleet/piers/fus       # both Hoon suites on the ship
scripts/fleet-e2e.sh                                       # the client's live e2e on ~fus and ~dux (3 cases)
python3 scripts/hoon-test-kit/hoon-mutate.py ~/fleet/piers/fus --since HEAD   # mutants no test kills
python3 scripts/hoon-test-kit/hoon-mutate.py ~/fleet/piers/fus --ops branch,equal,flag
$F reset reins compiled
```

On 2026-10-12 every mutant of `lib/reins.hoon` that builds was killed
(the default ops and `branch,equal,flag`, 64 in all, about 5 minutes).

`hoon-test.sh` syncs `lib/reins.hoon`, the suites, the agent and the libs
it imports into `%reins-test` (never `%reins`), commits it and runs every
`test-` arm over the pier's conn.sock. The agent suite lands on the test
desk as `tests/lib/reins-agent.hoon`, beside the lib suite of the same
file name.

`fleet-e2e.sh` pokes `~dux` to allow `~fus` and `~fus` to watch `~dux`
(`reins-admin`, over conn.sock), makes `~dux` its own task host (on a
ship that never had one, `taskLoopEcho`'s add can land before its own
set-task-host and be refused; see the script), starts the echo harness on `~dux`'s lick
socket, then runs `LiveE2eTest`: `fullStackEchoSession` logged in to `~fus`
(client, Eyre, `~fus`, Ames, `~dux`, lick, harness: a turn echoed, a
permission asked and allowed, the session ended) and `taskLoopEcho`
logged in to `~dux` (task host, assignee device and harness ship: a task
added, prompted by the behn loop and done off the echoed completion
token). Each ship's `+code` is read over conn.sock and handed to the test
in its environment, never printed. The test takes the ships from
`REINS_CONTROLLER` and `REINS_HOST` (defaults `~zod`, `~tyr`).

`dispatchSuggestsAndStarts` covers fleet dispatch, logged in to `~fus`. The script writes a temp harness config with an `e2e` account and a temp project root holding one git repo named `e2e`, and starts the harness with `REINS_CONFIG` pointing at it and `REINS_ECHO_USAGE=1`. With that variable the echo driver gives the session's account fake usage (the account itself comes from the machine report), so the account has usage to rank. `~fus` watches `~dux`, which also watches its `/report`. The test polls `api.dispatch()` for up to 60 s until the project `REINS_E2E_PROJECT` (`<temp root name>/e2e`) lists `~dux` as its top machine and the `e2e` account is ranked. Then it starts an echo session on that machine with that account, sends `yo` and waits for `echo: yo`.

Not covered here: the `claude-code` driver (it would spend real tokens through the Agent SDK, so it stays a manual check), the Android build, and the two-ship task mirror the client README describes as manual.
Manual only: a real session on each account, a real Hermes turn.

## Deploying a change

```sh
scripts/fleet-deploy.sh ~/fleet/piers/fus               # copy desk/ in, commit, install, wait for the socket
scripts/fleet-deploy.sh ~/fleet/piers/dux
scripts/fleet-deploy.sh ~/fleet/piers/fus --test-desk   # also make %reins-test and run the kit's setup
```

On a ship without `%reins` it types `|new-desk %reins` and `|mount
%reins` into the ship's dojo; then it copies `desk/` into the mount as
`deploy.sh` does, `|commit`s, waits for the desk's hash to change,
`|install our %reins` when the agent is not running, and waits for the
lick socket. It refuses a pier outside `~/fleet/piers`.

## Looking inside

```sh
$U reins 'our'                                     # ~fus
$U reins:dux 'our'                                 # set:ship picks the other ship
$U reins state reins                               # %reins's state through dbug (checked first)
$U reins '(en:json:html .^(json %gx /(scot %p our)/reins/(scot %da now)/devices/json))'
```

`state` checks the agent runs before reading. A raw `.^` you write is
not checked, and one that misses crashes spider on the ship: read only
paths `+on-peek` answers. The agent's own scry paths are in `desk/app/reins.hoon`'s
`+on-peek` (`/x/devices`, `/x/tasks`, `/x/task-host`, sessions).
