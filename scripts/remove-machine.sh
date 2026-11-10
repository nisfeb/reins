#!/usr/bin/env bash
# remove-machine.sh: the machine's side of retiring a fleet machine. Run it
# on the main machine (foundation). See docs/FLEET.md.
#
#   scripts/remove-machine.sh NAME [--purge [--purge-pier]] [--watched] [--dry-run]
#
# NAME is a host in the fleet registry (scripts/fleet-registry.sh show).
# On that machine, over ssh, it:
#   1. stops and disables reins-harness, then reins-comet (the comet's unit
#      stops it gracefully: Ctrl-D in its dojo, vere is never killed)
#   2. removes the two unit files and ~/.local/bin/reins-comet-stop
#   3. with --purge, removes the harness checkout, unless it holds
#      uncommitted changes or commits its origin lacks
#   4. with --purge --purge-pier, removes the pier and its ~/piers link.
#      THE COMET'S KEYS GO WITH IT: that ship can never be booted again
# and then marks NAME retired in the registry, so every script skips it.
#
# Without --purge the pier, the checkout and ~/.config/reins stay where
# they are. Project directories are never touched, with any flag. Nothing
# is written to the controller. Sessions that run on the machine end with
# its harness, so retire it in the app first (Machines: Start draining, the
# checklist, Retire): this script refuses while the controller still lists
# the machine, or when its device list cannot be read.
#
#   --watched   run although the controller still lists the machine, or
#               cannot be asked (a dead machine, before a Force retire)
#   --dry-run   print every step; connect to nothing, change nothing
set -euo pipefail
source "$(dirname "$0")/lib/ops.sh"
cd "$REPO"

name='' purge='' purgepier='' watched=''
while (($#)); do
  case $1 in
    --purge) purge=1 ;;
    --purge-pier) purgepier=1 ;;
    --watched) watched=1 ;;
    --dry-run) DRY=1 ;;
    -h | --help) sed -n '2,/^set -euo/{/^#/p}' "$0"; exit 0 ;;
    -*) die "unknown option $1 (see --help)" ;;
    *) [[ -z "$name" ]] || die "one machine only (got $name and $1)"; name=$1 ;;
  esac
  shift
done
[[ -n "$name" ]] || die "usage: remove-machine.sh NAME [--purge [--purge-pier]] [--dry-run] (see --help)"
[[ -z "$purgepier" || -n "$purge" ]] || die "--purge-pier deletes the comet for good, so it needs --purge as well"
[[ -e "$FLEET_FILE" ]] || die "there is no fleet registry at $FLEET_FILE to mark $name retired in (scripts/fleet-registry.sh init --write makes one)"
is_machine "$name" || die "$FLEET_FILE has no machine named $name (scripts/fleet-registry.sh show)"
[[ "${SHIP_ROLE[$name]}" == host ]] || die "$name is the controller; this script removes hosts only"
[[ "${SHIP_HOST[$name]}" != local ]] || die "$name is this machine; this script removes other machines only"
pier=${SHIP_PIER[$name]} co=${SHIP_CHECKOUT[$name]:-} ship=${SHIP_NAME[$name]}
short=${ship#\~}; short=${short%%-*}
[[ "$pier" == /*/* && "$(basename "$pier")" == "${ship#\~}" ]] || die "$name's pier ($pier) is not named after its ship ($ship); nothing is removed by this script"
[[ -z "$co" || "$co" == /*/* ]] || die "$name's checkout ($co) is not a path this script would remove"

hr "remove $name ($ship, ${SHIP_HOST[$name]})"
say "  registry: $FLEET_SOURCE, state ${SHIP_STATE[$name]}"
[[ -z "$DRY" ]] || say "  dry run: nothing is connected to, nothing is written"
would() { say "  [dry-run] would $*"; }

if [[ -n "$DRY" ]]; then
  [[ -n "$watched" ]] || would "read the controller's device list and stop if it still lists $ship"
  would "on ${SHIP_HOST[$name]}: systemctl --user disable --now reins-harness, then reins-comet (a graceful stop)"
  would "remove ~/.config/systemd/user/reins-harness.service, reins-comet.service and ~/.local/bin/reins-comet-stop, then daemon-reload"
  if [[ -n "$purge" && -n "$co" ]]; then would "remove the harness checkout $co, unless it holds uncommitted or unpushed work"
  else would "leave the harness checkout ${co:-(none)} in place"; fi
  if [[ -n "$purgepier" ]]; then would "REMOVE THE PIER $pier and ~/piers/$short: $ship is gone for good"
  else would "leave the pier $pier in place"; fi
  would "run: scripts/fleet-registry.sh set-state $name retired"
  say "  never touched: project directories, ~/.config/reins, the controller"
  exit 0
fi

# ---- the controller has let go of it ------------------------------------------
ctl=$(fleet_controller)
if [[ -z "$watched" && -z "$ctl" ]]; then
  say "  the registry has no controller, so whether $ship is still in use is not checked"
elif [[ -z "$watched" ]]; then
  # staged here, at top level, so the EXIT trap shreds it (not in a subshell)
  if is_mcp "$ctl"; then ricsul_stage_cookie; fi
  dj=$(ship_json "$ctl" /devices/json 2>/dev/null || true)
  if ! jq -e '.devices | type == "array"' <<<"$dj" >/dev/null 2>&1; then
    die "could not read $ctl's device list, so it is unknown whether $ship is still in use; nothing was changed (--watched goes ahead anyway)"
  elif jq -e --arg s "$ship" 'any(.devices[]; .ship == $s)' <<<"$dj" >/dev/null 2>&1; then
    die "$ctl still lists $ship; retire it in the app first (Machines: Start draining, clear the checklist, Retire). Nothing was changed (--watched goes ahead anyway, for a dead machine)"
  fi
  say "  $ctl no longer lists $ship"
fi

# ---- the units ----------------------------------------------------------------
# shellcheck disable=SC2016
out=$(on_host "$name" bash -c '
  for u in reins-harness reins-comet; do
    printf "%s=%s\n" "$u" "$(systemctl --user is-active "$u" 2>/dev/null || true)"
    [[ -e "$HOME/.config/systemd/user/$u.service" ]] && echo "$u-file=yes"
  done
  echo probed=yes' ) || die "cannot run commands on ${SHIP_HOST[$name]} over ssh: $(tail -1 <<<"$out")"
grep -qx 'probed=yes' <<<"$out" || die "${SHIP_HOST[$name]} did not answer: $(head -2 <<<"$out" | tr '\n' ' ')"
for u in reins-harness reins-comet; do
  if grep -qx "$u=active" <<<"$out" || grep -qx "$u=activating" <<<"$out" || grep -qx "$u-file=yes" <<<"$out"; then
    act "stop and disable $u on $name$([[ $u == reins-comet ]] && echo ' (graceful: up to 3 min)')" \
      on_host "$name" systemctl --user disable --now "$u" || die "$u did not stop on $name; nothing was removed (journalctl --user -u $u there)"
  else
    say "  $u is stopped and has no unit already"
  fi
done
# the comet's unit is gone only once vere is: never remove it from under one
# shellcheck disable=SC2016
if on_host "$name" bash -c 'tmux -L gw-reins has-session -t gw-reins 2>/dev/null && exit 0
  for q in $(pgrep -u "$(id -u)" -f -- "$(basename "$1")" 2>/dev/null || true); do
    case "$(basename "$(readlink "/proc/$q/exe" 2>/dev/null)" 2>/dev/null)" in .run | gw-vere | gw-vere.real) exit 0 ;; esac
  done; exit 1' _ "$pier"; then rc=0; else rc=$?; fi
((rc == 0 || rc == 1)) || die "could not ask ${SHIP_HOST[$name]} whether the comet still runs (ssh ended with $rc); the unit files are left in place. Run this again"
if ((rc == 0)); then
  die "the comet on $name still runs after its unit was stopped; stop it in its dojo ($(attach_hint "$name") there, Ctrl-D) and run this again"
fi
# shellcheck disable=SC2016
act "remove the unit files and the stop script" on_host "$name" bash -c '
  rm -f "$HOME/.config/systemd/user/reins-harness.service" "$HOME/.config/systemd/user/reins-comet.service" "$HOME/.local/bin/reins-comet-stop"
  systemctl --user daemon-reload'

# ---- the checkout and the pier ------------------------------------------------
if [[ -n "$purge" && -n "$co" ]]; then
  # shellcheck disable=SC2016
  state=$(on_host "$name" bash -c '
    co=$1
    [[ -e "$co" ]] || { echo gone; exit 0; }
    [[ -f "$co/harness/package.json" && -e "$co/.git" ]] || { echo not-reins; exit 0; }
    [[ -z "$(git -C "$co" status --porcelain 2>/dev/null)" ]] || { echo dirty; exit 0; }
    [[ -z "$(git -C "$co" log --branches --not --remotes --oneline 2>/dev/null | head -1)" ]] || { echo unpushed; exit 0; }
    echo clean' _ "$co" | tail -1) || die "could not look at the checkout $co on $name (ssh failed); the units are removed, the checkout is left in place and $name is not yet marked retired. Run this again"
  case $state in
    gone) say "  the harness checkout $co is gone already" ;;
    clean) act "remove the harness checkout $co" on_host "$name" rm -rf -- "$co" ;;
    dirty) die "the checkout $co on $name has uncommitted changes; it is left in place. Commit or discard them, then run this again" ;;
    unpushed) die "the checkout $co on $name has commits no remote has; it is left in place. Push or drop them, then run this again" ;;
    *) die "$co on $name is not a reins checkout (${state:-no answer}); it is left in place" ;;
  esac
else
  say "  the harness checkout ${co:-(none)} is left in place$([[ -n "$purge" ]] || echo ' (--purge removes it)')"
fi
if [[ -n "$purgepier" ]]; then
  # shellcheck disable=SC2016
  act "REMOVE THE PIER $pier and ~/piers/$short ($ship is gone for good)" on_host "$name" bash -c '
    pier=$1 link=$HOME/piers/$2
    [[ -L "$link" && "$(readlink "$link")" -ef "$pier" ]] && rm -f "$link"
    [[ ! -e "$pier" ]] || { [[ -d "$pier/.urb" ]] && rm -rf -- "$pier"; }' _ "$pier" "$short"
else
  say "  the pier $pier is left in place$([[ -n "$purge" ]] && echo ' (--purge-pier removes it, for good)')"
fi

# ---- the registry ---------------------------------------------------------------
if [[ "${SHIP_STATE[$name]}" == retired ]]; then say "  $name is retired in the registry already"
else act "mark $name retired in $FLEET_FILE" "$REPO/scripts/fleet-registry.sh" set-state "$name" retired; fi
hr "done"
say "  $name's units are gone from ${SHIP_HOST[$name]}. Project directories and ~/.config/reins were not touched."
[[ -z "$ctl" ]] || say "  $ctl was not written to$([[ -z "$watched" ]] || echo ": if it still lists $ship, Force retire in the app drops it")."
