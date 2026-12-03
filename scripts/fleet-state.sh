#!/usr/bin/env bash
# fleet-state.sh: the state of the world after a release. Read only.
#
#   scripts/fleet-state.sh [--no-desk-diff] [--dry-run]
#
# The machines are the fleet registry's (scripts/fleet-registry.sh), all
# but the retired ones. For each machine that runs a harness: the commit
# the RUNNING process reports (its hello carries the sha it read at start,
# and the ship keeps it in /x/devices as self.harnessVersion.sha), the
# process's start time, the checkout's HEAD and origin/master; a running
# sha that is not HEAD means a restart is pending. For every ship: the
# %reins desk's revision and %cz hash, whether the agent runs, its state
# version (dbug's state scry) against the newest state-N in origin/master's
# desk, its protocol, and whether the mounted desk matches origin/master's
# desk/. Last, the registry against the controller's device list: a device
# the controller watches that the registry lacks, or a host of the registry
# the controller does not list, is stale.
#
# Exits 0 when everything is current, 1 when anything is stale or could
# not be read. release.sh runs it at the end.
set -euo pipefail
source "$(dirname "$0")/lib/ops.sh"
deskdiff=1
for a in "$@"; do
  case $a in
    --no-desk-diff) deskdiff='' ;;
    --dry-run) ;; # it only reads; accepted so every script takes it
    -h | --help) sed -n '2,/^set -euo/{/^#/p}' "$0"; exit 0 ;;
    *) die "unknown option $a" ;;
  esac
done

stale=0
bad() { printf '  STALE  %s\n' "$*"; stale=1; }
ok() { printf '  ok     %s\n' "$*"; }

origin=$(git -C "$REPO" ls-remote origin refs/heads/master 2>/dev/null | cut -f1)
[[ -n "$origin" ]] || die "cannot read origin's master (git ls-remote origin)"
git -C "$REPO" cat-file -e "$origin^{commit}" 2>/dev/null || git -C "$REPO" fetch -q origin master 2>/dev/null
short=${origin:0:7}
src=$(mktemp -d); cleanup_add "command rm -rf '$src'"
git -C "$REPO" archive "$origin" desk | tar -x -C "$src"
want_state=$(src_state_version "$src/desk/app/reins.hoon")
want_proto=$(sed -nE 's/^\+\+  protocol  ([0-9]+).*/\1/p' "$src/desk/lib/reins.hoon")
say "origin/master $short: desk state-$want_state, protocol $want_proto"

for ship in $(fleet_machines --harness); do
  co=${SHIP_CHECKOUT[$ship]}
  hr "harness on $ship (${SHIP_NAME[$ship]%%-*})"
  # shellcheck disable=SC2016
  info=$(on_host "$ship" bash -c '
    co=$1
    printf "head=%s\n" "$(git -C "$co" rev-parse HEAD 2>/dev/null)"
    printf "dirty=%s\n" "$(git -C "$co" status --porcelain --untracked-files=no 2>/dev/null | wc -l)"
    [[ -d "$co/harness/node_modules" && ! -L "$co/harness/node_modules" ]] && echo nm=dir || echo nm=missing-or-link
    for p in $(pgrep -f -- "src/index.ts" || true); do
      [[ "$(readlink "/proc/$p/cwd" 2>/dev/null)" == "$co/harness" ]] || continue
      grep -q node "/proc/$p/comm" 2>/dev/null || continue
      printf "pid=%s\nstarted=%s\n" "$p" "$(ps -o lstart= -p "$p" | sed "s/  */ /g")"
      break
    done
    printf "unit=%s\n" "$(systemctl --user is-active reins-harness 2>/dev/null)"
  ' _ "$co" || true)
  get() { sed -n "s/^$1=//p" <<<"$info" | head -1; }
  head=$(get head) pid=$(get pid)
  running=$(ship_json "$ship" /devices/json 2>/dev/null | jq -r '.self.harnessVersion.sha // empty' 2>/dev/null || true)
  if [[ -n "$pid" ]]; then say "  process   pid $pid, started $(get started) (unit $(get unit))"
  else say "  process   none found (unit $(get unit))"; fi
  say "  running   ${running:-unknown} (what the harness reported to its ship at start)"
  say "  checkout  ${head:0:7} at $co$( (($(get dirty) > 0)) && echo ', DIRTY')"
  say "  origin    $short"
  [[ "$head" == "$origin" ]] && ok "checkout is at origin/master" || bad "checkout ${head:0:7} is not origin/master $short (the harness has not updated: Update all in the app)"
  if [[ -z "$running" ]]; then bad "the running harness's commit is unknown (no harness report on the ship)"
  elif [[ "$head" == "$running"* ]]; then ok "the running process is the checkout's commit"
  else bad "restart pending: the process runs $running, the checkout is ${head:0:7}"; fi
  (($(get dirty) == 0)) || bad "the checkout has uncommitted changes"
  [[ "$(get nm)" == dir ]] || bad "harness/node_modules is missing or a symlink (run npm ci in $co/harness)"
done

# staged here, at top level, so the EXIT trap shreds it (not in a subshell)
for ship in $(fleet_machines); do if is_mcp "$ship"; then ricsul_stage_cookie; fi; done
declare -A DEVICES
for ship in $(fleet_machines); do
  hr "desk on $ship (${SHIP_NAME[$ship]})"
  hash=$(ship_hash "$ship" || true) rev=$(ship_rev "$ship" || true)
  say "  %reins    revision ${rev:-?}, hash ${hash:-?}"
  if ship_running "$ship"; then ok "the agent runs"; else bad "the agent is not running (or the ship did not answer)"; fi
  st=$(ship_state_version "$ship" || true)
  if [[ -z "$st" ]]; then bad "state version unknown"
  elif ((st == want_state)); then ok "state-$st"
  else bad "state-$st, origin/master's desk is state-$want_state (deploy the desk: scripts/deploy-desk.sh)"; fi
  DEVICES[$ship]=$(ship_json "$ship" /devices/json 2>/dev/null || true)
  pr=$(jq -r '.protocol // empty' <<<"${DEVICES[$ship]}" 2>/dev/null || true)
  if [[ "$pr" == "$want_proto" ]]; then ok "protocol $pr"; else bad "protocol ${pr:-unknown}, origin/master's is $want_proto"; fi
  if [[ -n "$deskdiff" ]]; then
    diffs=$(rsync -n -rci --exclude=.urb -e "$(rsync_ssh "$ship")" "$src/desk/" "$(rsync_dest "$ship" "${SHIP_PIER[$ship]}/reins/")" 2>/dev/null | grep -c '^[<>c]' || true)
    if ((diffs == 0)); then ok "mounted desk matches origin/master's desk/"; else bad "mounted desk differs from origin/master's desk/ in $diffs file(s)"; fi
  fi
done

hr "registry ($FLEET_SOURCE)"
ctl=$(fleet_controller)
if [[ -z "$ctl" ]]; then
  say "  no controller in the registry: no device list to compare it with"
elif ! diffs=$(fleet_registry_diff "${DEVICES[$ctl]:-}"); then
  bad "could not read $ctl's device list (/x/devices), so the registry is unchecked"
elif [[ -z "$diffs" ]]; then
  ok "$ctl watches the registry's hosts and no others ($(fleet_machines --role host | tr '\n' ' ' | sed 's/ $//'))"
else
  while read -r kind a b; do
    case $kind in
      unregistered) bad "$ctl watches $a, which is not in the registry (scripts/fleet-registry.sh add NAME --ship $a ..., or stop watching it on $ctl)" ;;
      retired) bad "$ctl still watches $a ($b), retired in the registry (retire it in the app, or scripts/fleet-registry.sh set-state $a active)" ;;
      state) read -r reg st <<<"$b"; say "  NOTE $a is $st on $ctl and $reg in the registry (scripts/fleet-registry.sh set-state $a $st makes the registry agree)" ;;
      unwatched) bad "$ctl does not list the registry's host $a ($b) (watch and allow it on $ctl, or scripts/fleet-registry.sh set-state $a retired)" ;;
    esac
  done <<<"$diffs"
fi

hr "summary"
if ((stale)); then say "  something is stale (see STALE above)"; else say "  everything is current at $short"; fi
exit $stale
