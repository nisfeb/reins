#!/usr/bin/env bash
# deploy-desk.sh: deploy this checkout's desk/ to the real ships, with a
# state backup first and a check after. See RELEASING.md, "Deploying the
# desk".
#
#   scripts/deploy-desk.sh [MACHINE ...|all|fus] [--dry-run]
#                          [--no-state-backup] [--yes-CONTROLLER] [--tag TAG]
#
# MACHINE is a name in the fleet registry (scripts/fleet-registry.sh show),
# such as foundation, beast or ricsul. A retired machine is refused; a
# paused or draining one is deployed like an active one.
# `fus` (alone) rehearses the whole procedure on ~fus of the fleet set
# `reins`, which must be claimed by this FLEET_WHO, or on a clone of it
# (REINS_FUS_PIER=~/fleet/clones/fus-1/fus REINS_FUS_TMUX==fleet-fus-1:fus).
# `all` is every machine that is not retired: the hosts in the registry's
# order, then the controller (ricsul). The controller is deployed only with
# its yes flag as well (--yes-ricsul, or --yes-controller), and only after
# the hosts: those in the same run must succeed first, and the others'
# mounts must already match desk/ and their agents run the newest state.
#
# For each ship, after a preflight of every target:
#   1. state backup: the dojo line
#        .reins-backup-<stamp>-<tag>/jam .^(@ %gx /=reins=/export/noun)
#      writes <pier>/.urb/put/reins-backup-<stamp>-<tag>.jam, copied off
#      the ship to ~/reins-bak/<ship>/<stamp>-<tag>.jam on this machine
#      (mode 600). Once the copy's size matches, the file on the ship is
#      deleted (it holds every session log, at the default umask). A desk without the /x/export scry stops the run unless
#      --no-state-backup is given.
#   2. source backup: cp -a <mount> ~/reins-bak-<stamp>-<tag>-<ship> on
#      the machine that runs the pier (the app's Backups view lists these).
#   3. sync: rsync -a --exclude=.urb desk/ <mount>/ (never --delete).
#   4. commit: |commit %reins in the dojo's tmux pane (ricsul: the %mcp
#      server's mcp/commit-desk). Waits for the desk hash to change, and in
#      a dojo for "gall: bumped %reins" or a failure line
#      printed after the commit was typed (the pane is read from a mark,
#      never its older lines).
#   5. verify: the agent runs, its state version is the newest state-N in
#      desk/, its protocol is desk/'s, and the session count did not drop
#      to zero from nonzero.
#
#   --tag TAG          backup tag (lowercase letters, digits, dashes);
#                      default pre-v<versionName with dashes>
#   --no-state-backup  deploy a desk that has no /x/export scry yet
#   --yes-ricsul       required, with the target, to touch the controller
#                      (--yes-NAME for a controller NAME; --yes-controller
#                      for whichever it is)
#   --dry-run          run the preflight (reads only), print every step
set -euo pipefail
source "$(dirname "$0")/lib/ops.sh"
cd "$REPO"

names=$(fleet_machines | tr '\n' ' ')
targets=() nostate='' yes=' ' tag=''
while (($#)); do
  case $1 in
    fus) targets+=(fus) ;;
    all) read -ra every <<<"$names"; targets+=("${every[@]}") ;;
    --dry-run) DRY=1 ;;
    --no-state-backup) nostate=1 ;;
    --yes-controller) yes+="controller " ;;
    --yes-*)
      [[ "${SHIP_ROLE[${1#--yes-}]:-}" == controller ]] || die "$1: ${1#--yes-} is not a controller in the fleet registry"
      yes+="${1#--yes-} " ;;
    --tag) tag=${2:?--tag needs a value}; shift ;;
    -h | --help) sed -n '2,/^set -euo/{/^#/p}' "$0"; exit 0 ;;
    -*) die "unknown argument $1 (see --help)" ;;
    *)
      is_machine "$1" || die "unknown argument $1: the machines are ${names}(see --help)"
      [[ "${SHIP_STATE[$1]}" != retired ]] || die "$1 is retired in the fleet registry ($FLEET_SOURCE); a retired machine is not deployed"
      targets+=("$1") ;;
  esac
  shift
done
((${#targets[@]})) || die "name a target: ${names// /, }or all (see --help)"
# dedupe, in the fixed order: the hosts as the registry lists them, then
# the controller, which also needs its yes flag
hosts=$(fleet_machines --role host | tr '\n' ' ')
ordered=() controller=''
for s in fus $hosts $(fleet_controller); do
  [[ " ${targets[*]} " == *" $s "* ]] || continue
  if [[ "${SHIP_ROLE[$s]}" == controller ]]; then
    if [[ "$yes" != *" $s "* && "$yes" != *" controller "* ]]; then
      warn "$s is a target but --yes-$s was not given: $s is left out"
      continue
    fi
    controller=$s
  fi
  ordered+=("$s")
done
((${#ordered[@]})) || exit 1
targets=("${ordered[@]}")

if [[ " ${targets[*]} " == *" fus "* ]]; then
  ((${#targets[@]} == 1)) || die "fus is a rehearsal target; deploy it on its own"
  case "$(cd "${SHIP_PIER[fus]}" 2>/dev/null && pwd -P)" in
    "$HOME"/fleet/clones/*) ;;
    "$HOME"/fleet/piers/*)
      [[ -n "${FLEET_WHO:-}" && "$(cat "$HOME/fleet/claims/reins" 2>/dev/null)" == "$FLEET_WHO" ]] ||
        die "fus: the fleet set reins is not claimed by this FLEET_WHO (${FLEET_WHO:-unset})" ;;
    *) die "fus: ${SHIP_PIER[fus]} is not a fleet pier or clone" ;;
  esac
fi
tag=${tag:-pre-v$(version_name | tr . -)}
[[ "$tag" =~ ^[a-z0-9][a-z0-9-]*[a-z0-9]$ ]] || die "tag '$tag' must be lowercase letters, digits and dashes"
stamp=$(date +%Y%m%d-%H%M)
want_state=$(src_state_version)
want_proto=$(proto_desk)
OK_RE='gall: bumped %reins'
FAIL_RE='gall: failed|/sys/vane/clay/hoon:<|reins-state-migration-failed|dojo: hoon expression failed|nest-fail|mint-(nice|vain|lost)|-find\.|syntax error|bail: |crud|clay: .*(fail|error)|%reins.*(crash|error)|ford: '

[[ -z "$(git status --porcelain -- desk)" ]] || die "desk/ has uncommitted changes; deploy a committed desk"
say "deploying desk/ at $(git rev-parse --short HEAD) ($(git describe --tags --always)) to: ${targets[*]}"
say "  desk state-$want_state, protocol $want_proto; backup tag $stamp-$tag"
[[ -n "$DRY" ]] && say "  dry run: the preflight reads the ships; nothing is written"

# staged here, at top level, so the EXIT trap shreds it (not in a subshell)
for s in "${targets[@]}"; do if is_mcp "$s"; then ricsul_stage_cookie; fi; done

declare -A BEFORE_HASH BEFORE_SESS BEFORE_STATE CHANGED PENDING HAS_EXPORT
mount_of() { printf '%s/reins' "${SHIP_PIER[$1]}"; }

# ---- preflight: read every target before touching any ----------------------
preflight() {
  local ship=$1 pier=${SHIP_PIER[$1]} m
  m=$(mount_of "$ship")
  hr "preflight $ship (${SHIP_NAME[$ship]})"
  on_host "$ship" test -f "$m/sys.kelvin" || die "$ship: no mounted %reins desk at $m"
  if ! is_mcp "$ship"; then
    on_host "$ship" test -S "$pier/.urb/conn.sock" || die "$ship: the pier is not running (no conn.sock)"
    tmx "$ship" has-session -t "$(ptarget "$ship")" 2>/dev/null || die "$ship: no tmux pane for its dojo ($(attach_hint "$ship"))"
    dojo_ready "$ship" || die "$ship: the dojo pane does not show an empty prompt; clear it ($(attach_hint "$ship"))"
  fi
  ship_running "$ship" || die "$ship: %reins is not running; this script updates a running agent only"
  BEFORE_HASH[$ship]=$(ship_hash "$ship")
  BEFORE_STATE[$ship]=$(ship_state_version "$ship" || true)
  BEFORE_SESS[$ship]=$(ship_sessions "$ship" || true)
  [[ -n "${BEFORE_HASH[$ship]}" ]] || die "$ship: could not read the desk hash"
  [[ -n "${BEFORE_SESS[$ship]}" ]] || die "$ship: could not read /x/sessions"
  CHANGED[$ship]=$(rsync -n -rci --exclude=.urb -e "$(rsync_ssh "$ship")" desk/ "$(rsync_dest "$ship" "$m/")" 2>/dev/null |
    awk '$1 ~ /^[<>c]f/ {print $2}' | tr '\n' ' ')
  # files whose committed version already equals desk/'s need no commit
  # (a mount synced by a run whose commit failed differs from the desk)
  PENDING[$ship]=''
  local f
  for f in ${CHANGED[$ship]}; do
    [[ "$(ship_file_sha "$ship" "$f" || true)" == "$(sha256sum "desk/$f" | cut -d' ' -f1)" ]] || PENDING[$ship]+="$f "
  done
  if on_host "$ship" grep -qE '\[%x %export' "$m/app/reins.hoon"; then HAS_EXPORT[$ship]=1; else HAS_EXPORT[$ship]=''; fi
  say "  hash ${BEFORE_HASH[$ship]}"
  say "  state-${BEFORE_STATE[$ship]:-?}, ${BEFORE_SESS[$ship]} sessions"
  say "  files the mount lacks: ${CHANGED[$ship]:-none}"
  [[ "${PENDING[$ship]}" == "${CHANGED[$ship]}" ]] || say "  of those, not yet committed: ${PENDING[$ship]:-none}"
  say "  /x/export scry on the ship: $([[ -n "${HAS_EXPORT[$ship]}" ]] && echo yes || echo no)"
  if [[ -n "${PENDING[$ship]}" && -z "${HAS_EXPORT[$ship]}" && -z "$nostate" ]]; then
    die "$ship: its desk has no /x/export scry, so its state cannot be backed up first. Deploy with --no-state-backup (the source backup is still taken), or deploy a desk with the scry first"
  fi
}
for s in "${targets[@]}"; do preflight "$s"; done

if [[ -n "$controller" ]]; then
  # a host this run does not deploy must already run this desk
  for s in $hosts; do
    [[ " ${targets[*]} " != *" $s "* ]] || continue
    d=$(rsync -n -rci --exclude=.urb -e "$(rsync_ssh "$s")" desk/ "$(rsync_dest "$s" "$(mount_of "$s")/")" 2>/dev/null | grep -c '^[<>c]f' || true)
    st=$(ship_state_version "$s" || true)
    ((d == 0)) && [[ "$st" == "$want_state" ]] ||
      die "$controller goes after the hosts (${hosts% }): $s's mount differs from desk/ in $d file(s) or runs state-${st:-?}, not state-$want_state"
  done
fi

# ---- deploying one ship -----------------------------------------------------
wait_hash() { # ship old-hash seconds: wait for the desk hash to change
  local i h
  for ((i = 0; i < $3; i += 3)); do
    h=$(ship_hash "$1" || true)
    [[ -n "$h" && "$h" != "$2" ]] && { echo "$h"; return 0; }
    sleep 3
  done
  return 1
}

state_backup() {
  local ship=$1 pier=${SHIP_PIER[$1]} name="reins-backup-$stamp-$tag" put out i size=0 last=-1
  put="$pier/.urb/put/$name.jam"
  out=$HOME/reins-bak/$ship/$stamp-$tag.jam
  local line=".$name/jam .^(@ %gx /=reins=/export/noun)"
  if [[ -n "$DRY" ]]; then
    say "  [dry-run] would type in the dojo: $line"
    say "  [dry-run] would copy $put to $out (mode 600), then delete $put"
    return 0
  fi
  say "  -> state backup: $line"
  if is_mcp "$ship"; then
    ricsul_dojo "$line" 300 | sed 's/^/     /'
  else
    local mark; mark=$(pane_mark "$ship")
    dojo_send "$ship" "$line"
    for ((i = 0; i < 300; i += 2)); do
      if pane_since "$ship" "$mark" | grep -qE "$FAIL_RE"; then
        pane_since "$ship" "$mark" | tail -8 | sed 's/^/     /'; die "$ship: the export failed in the dojo; nothing was deployed"
      fi
      on_host "$ship" test -s "$put" && break
      sleep 2
    done
  fi
  # wait for the file to stop growing
  for ((i = 0; i < 120; i += 2)); do
    size=$(on_host "$ship" stat -c %s "$put" 2>/dev/null || echo 0)
    ((size > 0 && size == last)) && break
    last=$size; sleep 2
  done
  ((size > 0)) || die "$ship: no state backup appeared at $put; nothing was deployed"
  mkdir -p "$(dirname "$out")"; chmod 700 "$HOME/reins-bak" "$(dirname "$out")"
  (umask 077; on_host_io "$ship" cat "$put" >"$out")
  [[ "$(stat -c %s "$out")" == "$size" ]] || die "$ship: the copy $out is not $size bytes"
  say "     state backup: $out ($size bytes)"
  # the ship's copy holds every session log at the default umask: the
  # off-ship copy is the backup, so the ship keeps none
  on_host "$ship" command rm -f "$put" || warn "$ship: could not delete $put; delete it by hand"
  ! on_host "$ship" test -e "$put" || warn "$ship: $put is still there; delete it by hand"
}

# commit_dojo SHIP EXPECT: commit in SHIP's dojo pane. EXPECT is "change" after a sync, or
# "maybe" when the mount already matched desk/ (an earlier commit may have
# failed, leaving the mount ahead of the desk): then a commit that changes
# nothing within 45 s means the desk was committed already
commit_dojo() {
  local ship=$1 expect=$2 mark r h i limit=300
  if [[ -n "$DRY" ]]; then say "  [dry-run] would type |commit %reins in $ship's dojo ($(attach_hint "$ship")) and wait for 'gall: bumped %reins'"; return 0; fi
  [[ $expect == maybe ]] && limit=45
  dojo_ready "$ship" || die "$ship: the dojo pane does not show an empty prompt; clear it ($(attach_hint "$ship"))"
  mark=$(pane_mark "$ship")
  say "  -> |commit %reins"
  dojo_send "$ship" "|commit %reins"
  # the hash changes once the commit lands; a build error shows in the
  # pane instead (clay refuses the commit and prints the trace)
  h=''
  for ((i = 0; i < limit; i += 3)); do
    if pane_since "$ship" "$mark" | grep -qE "$FAIL_RE"; then
      pane_since "$ship" "$mark" | { grep -vE '^/(app|sys|lib|sur)/.*hoon:' || true; } | tail -12 | sed 's/^/     /'
      die "$ship: |commit %reins failed (above; the desk did not change, the old agent runs). Read the dojo ($(attach_hint "$ship"))"
    fi
    h=$(ship_hash "$ship" || true)
    [[ -n "$h" && "$h" != "${BEFORE_HASH[$ship]}" ]] && break
    h=''; sleep 3
  done
  if [[ -z "$h" ]]; then
    [[ $expect == maybe ]] && { say "     nothing to commit: the desk was committed already"; return 0; }
    pane_since "$ship" "$mark" | tail -15 | sed 's/^/     /'
    die "$ship: the desk hash did not change within 5 min of |commit %reins; read the dojo ($(attach_hint "$ship"))"
  fi
  say "     committed: hash $h"
  # only a change the agent builds from reloads it; under "maybe" the
  # changed files are unknown, so a missing reload is left to verify
  if [[ $expect == maybe ]] || grep -qE '(^| )(app|lib|sur)/' <<<"${PENDING[$ship]}"; then
    r=0; dojo_wait "$ship" "$mark" "$OK_RE" "$FAIL_RE" "$([[ $expect == maybe ]] && echo 120 || echo 600)" | sed 's/^/     /' || r=${PIPESTATUS[0]}
    case $r in
      0) say "     reloaded" ;;
      1) pane_since "$ship" "$mark" | { grep -vE '^/(app|sys|lib|sur)/.*hoon:' || true; } | tail -25 | sed 's/^/     /'
         die "$ship: the reload failed; gall keeps the old agent and its state. Read the dojo; the backups are above" ;;
      *) [[ $expect == maybe ]] && say "     no reload seen; the checks below decide" ||
           die "$ship: no 'gall: bumped %reins' within 10 min; read the dojo ($(attach_hint "$ship"))" ;;
    esac
  else
    say "     no app/lib/sur change, so no reload is expected"
  fi
}

# commit_mcp SHIP EXPECT: commit through SHIP's %mcp server; EXPECT as above
commit_mcp() {
  local ship=$1 expect=$2 out h
  if [[ -n "$DRY" ]]; then say "  [dry-run] would call mcp/commit-desk {\"desk\":\"reins\"} on $ship's %mcp server"; return 0; fi
  say "  -> mcp/commit-desk reins"
  out=$(MCP_TIMEOUT=600 mcp mcp/commit-desk '{"desk":"reins"}') || die "$ship: mcp/commit-desk failed"
  jq -r 'to_entries[] | "\(.key): \(.value)"' <<<"$out" 2>/dev/null | head -20 | sed 's/^/     /'
  if grep -qE "$FAIL_RE" <<<"$out"; then die "$ship: the commit reported a failure (above)"; fi
  if h=$(wait_hash "$ship" "${BEFORE_HASH[$ship]}" "$([[ $expect == maybe ]] && echo 45 || echo 600)"); then
    say "     committed: hash $h"
  elif [[ $expect == maybe ]]; then say "     nothing to commit: the desk was committed already"
  else die "$ship: the desk hash did not change after the commit"; fi
}
commit() { if is_mcp "$1"; then commit_mcp "$1" "$2"; else commit_dojo "$1" "$2"; fi; } # SHIP EXPECT

verify() {
  local ship=$1 st sess pr
  if [[ -n "$DRY" ]]; then say "  [dry-run] would check: running, state-$want_state, protocol $want_proto, sessions not dropped to 0 from ${BEFORE_SESS[$ship]}"; return 0; fi
  sleep 5
  ship_running "$ship" || die "$ship: %reins is not running after the deploy"
  st=$(ship_state_version "$ship" || true)
  [[ "$st" == "$want_state" ]] || die "$ship: the agent runs state-${st:-?}, desk/ is state-$want_state (the reload did not take)"
  pr=$(ship_json "$ship" /devices/json | jq -r '.protocol // empty' 2>/dev/null || true)
  [[ "$pr" == "$want_proto" ]] || die "$ship: the agent reports protocol ${pr:-unknown}, desk/ is $want_proto"
  sess=$(ship_sessions "$ship" || true)
  [[ -n "$sess" ]] || die "$ship: could not read /x/sessions after the deploy"
  if ((sess == 0 && BEFORE_SESS[$ship] > 0)); then
    die "$ship: sessions dropped from ${BEFORE_SESS[$ship]} to 0; NOT a success. Restore from the backups above"
  fi
  say "  ok: running, state-$st, protocol $pr, sessions ${BEFORE_SESS[$ship]} -> $sess"
}

deploy() {
  local ship=$1 m bak
  m=$(mount_of "$ship")
  case $ship in
    # a rehearsal backup stays out of the app's Backups view (~/reins-bak-*)
    fus) bak="$HOME/fleet/rehearsal-reins-bak-$stamp-$tag-$ship" ;;
    *) bak="${SHIP_HOME[$ship]}/reins-bak-$stamp-$tag-$ship" ;;
  esac
  hr "deploy $ship (${SHIP_NAME[$ship]})"
  if [[ -z "${CHANGED[$ship]}" ]]; then
    say "  the mount already matches desk/; committing anyway, in case an earlier commit failed"
    commit "$ship" maybe
    verify "$ship"; return 0
  fi
  if [[ -z "${PENDING[$ship]}" ]]; then
    say "  the desk already has desk/'s versions of those files; syncing the mount only"
    act "sync desk/ into $m" rsync -a --exclude=.urb -e "$(rsync_ssh "$ship")" desk/ "$(rsync_dest "$ship" "$m/")"
    commit "$ship" maybe
    verify "$ship"; return 0
  fi
  if [[ -n "${HAS_EXPORT[$ship]}" ]]; then state_backup "$ship"
  else say "  no state backup (--no-state-backup; the desk has no /x/export scry)"; fi
  act "back up the mounted desk to $bak on $ship's machine" on_host "$ship" cp -a "$m" "$bak"
  act "sync desk/ into $m" rsync -a --exclude=.urb -e "$(rsync_ssh "$ship")" desk/ "$(rsync_dest "$ship" "$m/")"
  extra=$(rsync -n -a --delete --exclude=.urb -e "$(rsync_ssh "$ship")" desk/ "$(rsync_dest "$ship" "$m/")" 2>/dev/null | sed -n 's/^deleting //p' | tr '\n' ' ')
  [[ -z "$extra" ]] || warn "$ship: the mount holds files desk/ does not (left there): $extra"
  commit "$ship" change
  verify "$ship"
}

done_ok=()
for s in "${targets[@]}"; do
  if [[ $s == "$controller" ]]; then
    for c in "${targets[@]}"; do
      [[ $c == "$s" || " ${done_ok[*]} " == *" $c "* ]] || die "$s goes only after the hosts succeed; $c did not"
    done
  fi
  deploy "$s"
  done_ok+=("$s")
done
hr "done"
say "  deployed to: ${done_ok[*]}$([[ -n "$DRY" ]] && echo ' (dry run: nothing changed)')"
