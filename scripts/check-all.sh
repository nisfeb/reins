#!/usr/bin/env bash
# check-all.sh: every test suite reins has, in one run, with a pass/fail
# count per suite at the end. See TESTING.md, "Everything at once".
#
#   scripts/check-all.sh [--no-live] [--fleet-up] [--dry-run] [--keep-going]
#
# Suites, in order:
#   desk-guard       scripts/check-desk-guard.py
#   scripts-ops      scripts/check-ops.sh (ops.sh offline: the ricsul cookie,
#                    the release review with a fake reviewer, the fleet
#                    registry in temp files, add-machine.sh and
#                    remove-machine.sh against a fake machine)
#   harness-types    npm run typecheck in harness/
#   harness-tests    npm test in harness/ (its summary names every failure)
#   desk-offline     scripts/offline-tests.sh (both Hoon suites, vere eval)
#   client-desktop   :composeApp:desktopTest under xvfb-run
#   client-android   :androidApp:assembleDebug
#   desk-ship        live: deploy desk/ to ~fus and ~dux (fleet-deploy.sh),
#                    then hoon-test.sh on ~fus
#   e2e              live: scripts/fleet-e2e.sh (8 LiveE2eTest cases)
#
# The live suites first check the fleet: set `reins` claimed by this
# FLEET_WHO, ~fus and ~dux up in the `fleet` tmux session with their
# conn.sock and HTTP answering. When something is off it says what and how
# to fix it, and skips the live suites. --fleet-up runs `fleet up reins`
# for ships that are down. It never stops a ship.
#
#   --no-live     skip the fleet check and the live suites
#   --keep-going  is the default; every suite runs even after a failure
#   --dry-run     print each suite's command and run nothing
#
# Logs are kept in a temp directory named at the end. Exits 0 only when
# every suite that ran passed and none was skipped for a broken fleet.
set -euo pipefail
source "$(dirname "$0")/lib/ops.sh"
cd "$REPO"
live=1 fleetup=''
for a in "$@"; do
  case $a in
    --no-live) live='' ;;
    --fleet-up) fleetup=1 ;;
    --dry-run) DRY=1 ;;
    --keep-going) ;;
    -h | --help) sed -n '2,/^set -euo/{/^#/p}' "$0"; exit 0 ;;
    *) die "unknown option $a" ;;
  esac
done

F=${FLEET:-$HOME/software/personal/hoon-development/fleet/fleet}
FUS=$HOME/fleet/piers/fus DUX=$HOME/fleet/piers/dux
export JAVA_HOME=${JAVA_HOME:-$HOME/jdk-install/jdk-25}
export ANDROID_HOME=${ANDROID_HOME:-$HOME/Android/Sdk}
export VERE
logs=$(mktemp -d "${TMPDIR:-/tmp}/reins-check-$(date +%Y%m%d-%H%M).XXXX")
declare -a NAMES=() RESULTS=() COUNTS=()

record() { NAMES+=("$1"); RESULTS+=("$2"); COUNTS+=("$3"); }

# counts NAME LOG: "P passed, F failed" from a suite's log, as best it can
counts() {
  local name=$1 log=$2 p f t
  case $name in
    harness-tests)
      p=$(sed -nE 's/^(ℹ|#) pass ([0-9]+).*/\2/p' "$log" | tail -1)
      f=$(sed -nE 's/^(ℹ|#) fail ([0-9]+).*/\2/p' "$log" | tail -1)
      echo "${p:-?} passed, ${f:-?} failed" ;;
    scripts-ops)
      sed -nE 's/^check-ops: ([0-9]+) passed of ([0-9]+).*/\1 \2/p' "$log" | tail -1 |
        { read -r p t && echo "$p passed, $((t - p)) failed" || echo "? passed"; } ;;
    harness-types)
      f=$(grep -c 'error TS' "$log" || true); echo "$f type errors" ;;
    desk-offline)
      sed -nE 's/^offline: ([0-9]+) passed of ([0-9]+).*/\1 \2/p' "$log" | tail -1 |
        { read -r p t && echo "$p passed, $((t - p)) failed" || echo "? passed"; } ;;
    client-desktop)
      python3 - "$REPO/client/composeApp/build/test-results/desktopTest" <<'PY'
import sys, glob, xml.etree.ElementTree as ET
t = f = s = 0
for x in glob.glob(sys.argv[1] + "/*.xml"):
    r = ET.parse(x).getroot()
    t += int(r.get("tests", 0)); f += int(r.get("failures", 0)) + int(r.get("errors", 0)); s += int(r.get("skipped", 0))
print(f"{t - f - s} passed, {f} failed, {s} skipped")
PY
      ;;
    desk-ship)
      p=$(grep -c '^OK ' "$log" || true); f=$(grep -cE '^(FAILED|CRASHED)' "$log" || true)
      echo "$p passed, $f failed" ;;
    e2e)
      p=$(grep -c '^PASS ' "$log" || true); f=$(grep -c '^FAIL ' "$log" || true)
      echo "$p passed, $f failed" ;;
    *) echo "-" ;;
  esac
}

# suite NAME CMD...: run one suite into its log, record pass or fail
suite() {
  local name=$1; shift
  hr "$name"
  if [[ -n "$DRY" ]]; then
    printf '  [dry-run] would run:'; printf ' %q' "$@"; printf '\n'
    record "$name" dry-run "-"; return 0
  fi
  local log=$logs/$name.log start=$SECONDS rc=0
  "$@" >"$log" 2>&1 || rc=$?
  local c; c=$(counts "$name" "$log")
  if ((rc == 0)); then
    say "  PASS ($((SECONDS - start)) s) $c"; record "$name" PASS "$c"
  else
    say "  FAIL rc=$rc ($((SECONDS - start)) s) $c; last lines of $log:"
    # the harness summary block, else the log's tail
    if grep -q '^== failing tests summary' "$log"; then sed -n '/^== failing tests summary/,$p' "$log" | sed 's/^/    /'
    else tail -25 "$log" | sed 's/^/    /'; fi
    record "$name" FAIL "$c"
  fi
}

# ---- local.properties in a worktree --------------------------------------
if [[ ! -f client/local.properties ]]; then
  if [[ -f "$LIVE/client/local.properties" ]]; then
    act "copy client/local.properties (sdk.dir) from the main checkout" command cp "$LIVE/client/local.properties" client/local.properties
  else
    printf 'sdk.dir=%s\n' "$ANDROID_HOME" >client/local.properties
  fi
fi

# ---- fleet health --------------------------------------------------------
fleet_problems=()
fleet_check() {
  local who claim s port at
  who=${FLEET_WHO:-}
  [[ -x "$F" ]] || { fleet_problems+=("no fleet tool at $F (set FLEET)"); return; }
  [[ -n "$who" ]] || fleet_problems+=("FLEET_WHO is not set: export FLEET_WHO=<this session's name>")
  claim=$(cat "$HOME/fleet/claims/reins" 2>/dev/null || true)
  if [[ -z "$claim" ]]; then fleet_problems+=("set reins is not claimed: $F --as ${who:-NAME} claim reins ${who:-NAME}")
  elif [[ "$claim" != "$who" ]]; then fleet_problems+=("set reins is claimed by '$claim', not '$who': ask them, or $F --as $claim release reins and claim it")
  fi
  for s in fus dux; do
    port=$([[ $s == fus ]] && echo 8131 || echo 8132)
    if ! tmux list-windows -t =fleet -F '#W' 2>/dev/null | grep -qx "$s"; then
      fleet_problems+=("~$s has no window in tmux session fleet (it is down): $F up reins")
      continue
    fi
    [[ -S "$HOME/fleet/piers/$s/.urb/conn.sock" ]] || fleet_problems+=("~$s has no conn.sock: it may be booting; wait, or $F up reins")
    at=$(curl -s -m 5 "http://localhost:$port/~/host" || true)
    [[ "$at" == "~$s" ]] || fleet_problems+=("~$s does not answer on http://localhost:$port/~/host (got '${at:-nothing}'): $F up reins, or read its dojo (tmux attach -t fleet)")
  done
}
if [[ -n "$live" ]]; then
  hr "fleet health (set reins: ~fus, ~dux)"
  fleet_check
  if ((${#fleet_problems[@]})) && [[ -n "$fleetup" ]]; then
    printf '  %s\n' "${fleet_problems[@]}"
    if [[ "$(cat "$HOME/fleet/claims/reins" 2>/dev/null)" == "${FLEET_WHO:-}" ]]; then
      act "start the set's ships that are down (fleet up reins)" "$F" up reins
      [[ -n "$DRY" ]] || { fleet_problems=(); fleet_check; }
    else say "  not starting anything: the set is not claimed by this FLEET_WHO"; fi
  fi
  if ((${#fleet_problems[@]})); then
    say "  the fleet is not ready, so the live suites are skipped:"; printf '    %s\n' "${fleet_problems[@]}"
  else say "  ok: claimed by ${FLEET_WHO}, ~fus and ~dux up and answering"; fi
fi

# ---- the suites ------------------------------------------------------------
suite desk-guard python3 scripts/check-desk-guard.py
suite scripts-ops scripts/check-ops.sh
suite harness-types bash -c 'cd harness && npm run typecheck'
suite harness-tests bash -c 'cd harness && npm test'
suite desk-offline scripts/offline-tests.sh
suite client-desktop bash -c 'cd client && xvfb-run -a ./gradlew --console=plain :composeApp:desktopTest'
suite client-android bash -c 'cd client && ./gradlew --console=plain :androidApp:assembleDebug'
if [[ -n "$live" ]]; then
  if ((${#fleet_problems[@]})); then
    record desk-ship SKIPPED "fleet not ready"; record e2e SKIPPED "fleet not ready"
  else
    suite desk-ship bash -c "scripts/fleet-deploy.sh $(printf %q "$FUS") && scripts/fleet-deploy.sh $(printf %q "$DUX") &&
      scripts/hoon-test-kit/hoon-test.sh $(printf %q "$FUS")"
    suite e2e scripts/fleet-e2e.sh "$FUS" "$DUX"
  fi
fi

# ---- summary ---------------------------------------------------------------
hr "summary"
rc=0
for i in "${!NAMES[@]}"; do
  printf '  %-15s %-8s %s\n' "${NAMES[$i]}" "${RESULTS[$i]}" "${COUNTS[$i]}"
  [[ "${RESULTS[$i]}" == PASS || "${RESULTS[$i]}" == dry-run ]] || rc=1
done
[[ -n "$live" ]] || say "  (--no-live: the fleet check, desk-ship and e2e did not run)"
[[ -n "$DRY" ]] && command rm -rf "$logs" || say "  logs: $logs"
[[ -n "$live" && -z "$DRY" && $rc -eq 0 ]] && say "  the e2e leaves state on ~fus and ~dux: $F reset reins compiled when done"
exit $rc
