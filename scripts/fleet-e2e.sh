#!/usr/bin/env bash
# fleet-e2e.sh: the client's gated live e2e (LiveE2eTest) on the fleet set
# `reins`: ~fus is the controller, ~dux hosts the echo harness. See
# TESTING.md.
#
#   scripts/fleet-e2e.sh [<controller-pier> <host-pier>]
#   (defaults ~/fleet/piers/fus ~/fleet/piers/dux)
#
# Both ships need %reins installed (scripts/fleet-deploy.sh). This
#   1. pokes the host to allow the controller and the controller to watch
#      the host (reins-admin %allow and %watch-device, over conn.sock), and
#      makes the host its own task host (see below),
#   2. starts the echo harness (harness/, REINS_DRIVERS=echo, fake usage) on the host's
#      lick socket,
#   3. runs LiveE2eTest.fullStackEchoSession logged in to the controller:
#      client -> Eyre -> controller -> ames -> host -> lick -> harness,
#   4. runs LiveE2eTest.taskLoopEcho logged in to the host (the task host,
#      the assignee device and the harness's ship),
#   5. runs LiveE2eTest.dispatchSuggestsAndStarts logged in to the controller
#      (an e2e account and a temp git repo in the harness config; reads the
#      suggestion for that project, starts an echo session on it),
#   6. runs, each logged in to the controller: imageTurnEcho (4 images of
#      ~400 KB in one turn), setModelQuiet (a model switch as a command),
#      changesLookEcho (the Changes agent lists a commit and its diff),
#      scheduleRunNowEcho (a schedule run now) and requestQueueEcho (two
#      feature requests run one at a time): 8 cases in all, each PASS/FAIL,
#   7. stops the harness (it is node; the ships keep running).
# Each ship's +code is read over conn.sock and handed to the test in its
# environment, never printed.
#
# Needs harness/node_modules (npm ci in harness/), the JDK below and
# xvfb-run (the desktop test task also runs the Compose UI smoke tests).
set -euo pipefail
cd "$(dirname "$0")/.."
die() { echo "fleet-e2e: $*" >&2; exit 1; }
ctl=${1:-$HOME/fleet/piers/fus} hst=${2:-$HOME/fleet/piers/dux}
ctl=${ctl%/} hst=${hst%/}
for p in "$ctl" "$hst"; do
  [[ "$(cd "$p" 2>/dev/null && pwd -P)" == "$HOME"/fleet/piers/* ]] || die "$p is not a fleet pier"
  [[ -S "$p/.urb/conn.sock" ]] || die "the ship at $p is not running (fleet up reins)"
done
[[ -S "$hst/.urb/dev/reins/reins.sock" ]] || die "no %reins lick socket on $hst (scripts/fleet-deploy.sh $hst)"
[[ -d harness/node_modules ]] || die "no harness/node_modules (cd harness && npm ci)"
export JAVA_HOME=${JAVA_HOME:-$HOME/jdk-install/jdk-25}
VERE=${VERE:-$({ find "$HOME"/software -maxdepth 1 -name 'vere-*-linux-x86_64' 2>/dev/null || true; } | sort -V | tail -1)}

ted() { # pier, strand hoon on one line: print the product line
  printf '%s\n' "[0 %fyrd [%base %khan-eval %noun [%ted-eval '=/  m  (strand ,vase)  $2']]]" |
    "$VERE" eval --jam -n 2>/dev/null |
    socat -T 60 -,ignoreeof UNIX-CONNECT:"$1/.urb/conn.sock" 2>/dev/null |
    "$VERE" eval --cue -n 2>/dev/null | tail -1
}
url() { # pier: its loopback HTTP URL, checked against /~/host
  local port at
  port=$(awk '$3 == "public" {print $1; exit}' "$1/.http.ports")
  at=$(curl -s -m 5 "http://localhost:$port/~/host" || true)
  [[ "$at" == "~$(basename "$1")" ]] || die "port $port is ${at:-nothing}, not ~$(basename "$1")"
  echo "http://localhost:$port"
}
code() { # pier: its +code (jael), never echoed
  ted "$1" ';<  =bowl  bind:m  get-bowl  ;<  c=@p  bind:m  (scry @p [%j %code (scot %p our.bowl) ~])  (pure:m !>((scot %p c)))' |
    grep -oE "~[a-z]{6}(-[a-z]{6}){3}'" | tr -d "'~"
}
admin() { # pier, admin noun: poke the local %reins
  ted "$1" ";<  ~  bind:m  (poke-our %reins %reins-admin !>($2))  (pure:m !>(&))" | grep -q '%noun 0\]$' ||
    die "the reins-admin poke $2 on $1 was not acked"
}

c=~$(basename "$ctl") h=~$(basename "$hst")
curl_c=$(url "$ctl") curl_h=$(url "$hst")
echo "== $h allows $c; $c watches $h"
admin "$hst" "[%allow $c]"
admin "$ctl" "[%watch-device $h]"
# taskLoopEcho sets the task host itself, but its add can land before
# that set-task-host on a ship that never had a host (the add is then
# refused, "no task-host set", and the test times out at step 3); the old
# ~tyr kept its host from earlier runs. Set it first, as there.
admin "$hst" "[%set-task-host \`$h]"

echo "== echo harness on $h"
# The dispatch case needs an `e2e` account and one project (a git repo
# named e2e under a temp root) in the harness config.
tmp=$(mktemp -d); mkdir "$tmp/e2e"; git init -q "$tmp/e2e"
# changesLookEcho reads this repo's latest commit through the changes agent
ge() { git -C "$tmp/e2e" -c user.name=e2e -c user.email=e2e@x "$@"; }
echo base >"$tmp/e2e/f.txt"; ge add f.txt; ge commit -qm base
echo 'changed by e2e' >"$tmp/e2e/f.txt"; ge commit -qam 'e2e change'
export REINS_E2E_REPO="$tmp/e2e"
cat >"$tmp/harness.json" <<CFG
{"accounts":[{"id":"e2e","configDir":"/tmp/reins-e2e-claude"}],"projectRoots":["$tmp"]}
CFG
export REINS_E2E_PROJECT="$(basename "$tmp")/e2e"
log=$(mktemp); (cd harness && REINS_SOCKET="$hst/.urb/dev/reins/reins.sock" REINS_DRIVERS=echo \
  REINS_ECHO_USAGE=1 REINS_CONFIG="$tmp/harness.json" exec node --import tsx src/index.ts) >"$log" 2>&1 &
hpid=$!
trap 'kill -TERM $hpid 2>/dev/null; wait $hpid 2>/dev/null; rm -rf "$log" "$tmp"' EXIT
sleep 3
kill -0 $hpid 2>/dev/null || { cat "$log"; die "the harness exited"; }

run() { # url, pier, test name
  local code_; code_=$(code "$2"); [[ -n "$code_" ]] || die "could not read the +code of $2"
  (cd client && REINS_E2E=1 REINS_ZOD_URL="$1" REINS_ZOD_CODE="$code_" REINS_CONTROLLER=~$(basename "$2") REINS_HOST="$h" \
    xvfb-run -a ./gradlew -q :composeApp:desktopTest --rerun --tests "*LiveE2eTest.$3")
}
rc=0
echo "== LiveE2eTest.fullStackEchoSession (log in to $c, session on $h)"
if run "$curl_c" "$ctl" fullStackEchoSession; then echo "PASS fullStackEchoSession"; else echo "FAIL fullStackEchoSession"; rc=1; fi
echo "== LiveE2eTest.taskLoopEcho (log in to $h)"
if run "$curl_h" "$hst" taskLoopEcho; then echo "PASS taskLoopEcho"; else echo "FAIL taskLoopEcho"; rc=1; fi
echo "== LiveE2eTest.dispatchSuggestsAndStarts (log in to $c, project $REINS_E2E_PROJECT)"
if run "$curl_c" "$ctl" dispatchSuggestsAndStarts; then echo "PASS dispatchSuggestsAndStarts"; else echo "FAIL dispatchSuggestsAndStarts"; rc=1; fi
echo "== LiveE2eTest.imageTurnEcho (log in to $c, 4 images of 400 KB)"
if run "$curl_c" "$ctl" imageTurnEcho; then echo "PASS imageTurnEcho"; else echo "FAIL imageTurnEcho"; rc=1; fi
# protocol 13: a quiet model switch, the Changes looks, a schedule run now
for t in setModelQuiet changesLookEcho scheduleRunNowEcho requestQueueEcho; do
  echo "== LiveE2eTest.$t (log in to $c)"
  if run "$curl_c" "$ctl" $t; then echo "PASS $t"; else echo "FAIL $t"; rc=1; fi
done
echo "-- harness log (last 15 lines)"; tail -15 "$log"
exit $rc
