#!/usr/bin/env bash
# add-machine.sh: turn a fresh Linux machine reached over ssh into a reins
# fleet machine. Run it on the main machine (foundation), from any
# checkout. See docs/FLEET.md.
#
#   scripts/add-machine.sh TARGET [--name NAME] [--port N]
#                          [--project-root DIR ...] [--watcher]
#                          [--checks-config FILE] [--from STEP]
#                          [--yes-controller] [--dry-run]
#
# TARGET is an ssh target (user@host or a host alias) this machine reaches
# with its keys, no password. NAME is what the fleet registry will call the
# machine (default: the host's first label). Steps, in order:
#   check     the target: Linux on x86_64, git, tmux, socat, rsync, curl,
#             tar, node (harness/package.json's engines) and npm, systemd
#             user services with lingering, free disk and memory, the clock
#             against this machine's, that it can read the repo's `origin`
#             (the harness updates itself from there), and that it is not a
#             fleet machine already
#   comet     the pinned Groundwire release (the one this machine's comet
#             runs, downloaded from its GitHub release and checked against
#             its SHA-256) under ~/.local/share/groundwire-reins, a comet
#             mined and booted by gw-onboard --skip-attestation, then kept
#             running by the systemd user unit reins-comet with its dojo in
#             tmux -L gw-reins, and the short symlink ~/piers/<first word>
#   desk      %reins from origin/master's desk/: |new-desk, |mount, rsync,
#             |commit, |install, then the agent running at that desk's
#             state version and protocol
#   harness   the repo cloned from `origin` to ~/software/personal/reins,
#             npm ci, a starter ~/.config/reins/harness.json (mode 600: the
#             pier and the project roots, no accounts), the reins-harness
#             user unit with the self-repair line, started
#   register  the comet allows the controller; the controller allows and
#             watches the comet. THE ONLY STEP THAT WRITES TO THE
#             CONTROLLER: without --yes-controller it prints what it would
#             poke and stops. With it, the controller's state is backed up
#             first (as deploy-desk.sh does), and both sides are checked
#   registry  scripts/fleet-registry.sh add, with everything learned
#   state     scripts/fleet-state.sh, which must show the machine current
# Every step checks whether it is already done and says so, so a run that
# stopped midway is resumed by running it again, or with --from STEP. A
# failure names the step, what was done and the command that resumes.
#
#   --name NAME         lowercase letters, digits and dashes
#   --port N            the target's ssh port (default 22)
#   --project-root DIR  a directory the harness scans for projects, as the
#                       target sees it (~/... or absolute); may be repeated
#                       (default ~/software/personal)
#   --yes-controller    let the register step write to the controller
#   --dry-run           print every step; connect to nothing, change nothing
#
# gw-onboard shows the new comet's master ticket on its screen (the tmux
# session gw-reins on the target). This script never reads that screen
# while gw-onboard runs, and restarts the comet in a fresh tmux server
# before it reads the dojo. To keep the ticket, attach while it boots.
#
#   REINS_COMET_TIMEOUT  seconds the comet may take to mine and boot (3600)
#   REINS_ORIGIN_URL     the repo URL the machine clones (default: this
#                        checkout's `origin`)
#   REINS_HI_FIRST       ships the comet greets (|hi) before the controller, so
#                        the network knows it (default: ~tyr and its star)
#   REINS_MIN_DISK_MB, REINS_MIN_MEM_MB, REINS_MAX_SKEW  check's limits
#                        (10000, 2000, 60 seconds)
set -euo pipefail
source "$(dirname "$0")/lib/ops.sh"
cd "$REPO"

STEPS=(check comet desk harness register registry state)

# ---- what every reins comet is (as foundation's and beast's are) -------------
GW_REL=.local/share/groundwire-reins        # the release and the pier, under ~
CO_REL=software/personal/reins              # the harness checkout, under ~
GW_TMUX=gw-reins                            # tmux -L server, and its session
GW_HTTP_PORT=8140
# the pinned release: the tag foundation's comet was booted from. Its
# gw-vere must be the binary this machine's comet runs (checked below).
GW_TAG=groundwire-alpha-2026.10.8
GW_ASSET=groundwire-linux-x86_64.tar.gz
GW_URL=https://github.com/gwbtc/urbit/releases/download/$GW_TAG/$GW_ASSET
GW_ASSET_SHA=b1d207c856aaeb4cf0f3fb03fd22c3be0525cc551dbaf56943cdef5f844e54e2
GW_VERE_SHA=db8bad963974e5fd22e2f08847b6ab0e69e233aa35a4c8b506a16d0674d3d490
# gw-vere's built-in PKI gateway is gone; a first boot (-w) names this one
GW_GATEWAY=http://146.190.199.0:80
GW_SNAPSHOT_URL=https://groundwire.nyc3.cdn.digitaloceanspaces.com/snapshot/urb-snapshot.jam
COMET_TIMEOUT=${REINS_COMET_TIMEOUT:-3600}
MIN_DISK_MB=${REINS_MIN_DISK_MB:-10000}
MIN_MEM_MB=${REINS_MIN_MEM_MB:-2000}
MAX_SKEW=${REINS_MAX_SKEW:-60}
POLL=${REINS_POLL:-5}                       # seconds between looks at the target
TICK=$((POLL > 0 ? POLL : 1))

target='' name='' port=22 from=check yes='' watcher='' checks_cfg='' roots=()
while (($#)); do
  case $1 in
    --name) name=${2:?--name needs a value}; shift ;;
    --port) port=${2:?--port needs a value}; shift ;;
    --project-root) roots+=("${2:?--project-root needs a directory}"); shift ;;
    --watcher) watcher=1 ;;
    --checks-config) checks_cfg=${2:?--checks-config needs a file}; shift ;;
    --from) from=${2:?--from needs a step}; shift ;;
    --yes-controller) yes=1 ;;
    --dry-run) DRY=1 ;;
    -h | --help) sed -n '2,/^set -euo/{/^#/p}' "$0"; exit 0 ;;
    -*) die "unknown option $1 (see --help)" ;;
    *) [[ -z "$target" ]] || die "one target only (got $target and $1)"; target=$1 ;;
  esac
  shift
done
[[ -z "$checks_cfg" || -f "$checks_cfg" ]] || die "--checks-config '$checks_cfg' does not exist"
[[ -n "$target" ]] || die "usage: add-machine.sh TARGET [--name NAME] [options] (see --help)"
[[ "$target" =~ ^[A-Za-z0-9][A-Za-z0-9._@-]*$ ]] || die "target '$target' must be user@host or a host alias"
[[ "$target" != local ]] || die "the target is another machine: this one is not added with this script"
[[ "$port" =~ ^[0-9]+$ ]] && ((port >= 1 && port <= 65535)) || die "--port must be a number from 1 to 65535"
[[ " ${STEPS[*]} " == *" $from "* ]] || die "--from is one of: ${STEPS[*]}"
if [[ -z "$name" ]]; then
  name=${target#*@}; name=${name%%.*}; name=${name,,}
  [[ "$name" =~ ^[a-z][a-z0-9-]*$ ]] || die "no name can be made from $target; give --name NAME"
fi
[[ "$name" =~ ^[a-z][a-z0-9-]*$ ]] || die "--name must be lowercase letters, digits and dashes, starting with a letter"
[[ "$name" != all && "$name" != fus && "$name" != controller ]] || die "--name $name is reserved (all, fus, controller)"
((${#roots[@]})) || roots=("~/software/personal")
for r in "${roots[@]}"; do
  [[ "$r" =~ ^(~/|/)[A-Za-z0-9._/@+\ -]*$ ]] || die "--project-root '$r' must start with ~/ or / (letters, digits, . _ / @ + - and spaces)"
done

# ---- not a fleet machine already (the registry; nothing is connected to) -----
registered=''
for n in "${FLEET_ORDER[@]}"; do
  if [[ $n == "$name" ]]; then
    [[ "${SHIP_HOST[$n]}" == "$target" && "${SHIP_PORT[$n]}" == "$port" && "${SHIP_ROLE[$n]}" == host ]] ||
      die "the fleet ($FLEET_SOURCE) already has a machine named $name, at ${SHIP_HOST[$n]}; pick another --name"
    [[ "${SHIP_STATE[$n]}" != retired ]] ||
      die "$name is retired in the fleet registry; scripts/fleet-registry.sh remove $name first, to add it anew"
    registered=${SHIP_NAME[$n]}
  elif [[ "${SHIP_HOST[$n]}" == "$target" && "${SHIP_PORT[$n]}" == "$port" ]]; then
    die "$target is already the fleet machine $n (${SHIP_NAME[$n]}) in $FLEET_SOURCE"
  fi
done
ctl=$(fleet_controller)
M=$name
fleet_adhoc "$M" "$target" "$port"

runs() { # STEP: exit 0 when STEP is at or after --from
  local s seen=''
  for s in "${STEPS[@]}"; do [[ $s == "$from" ]] && seen=1; [[ $s == "$1" ]] && { [[ -n "$seen" ]]; return; }; done
  return 1
}
would() { say "  [dry-run] would $*"; }
RESUME="scripts/add-machine.sh $target --name $name$( ((port == 22)) || echo " --port $port")${watcher:+ --watcher}${checks_cfg:+ --checks-config $(printf '%q' "$checks_cfg")}"
for r in "${roots[@]}"; do [[ "$r" == "~/software/personal" && ${#roots[@]} == 1 ]] || RESUME+=" --project-root $(printf '%q' "$r")"; done
ssh_hint="ssh -t -p $port $target"

# on a failure: which step, what was done, the one command that resumes
declare -a DONE=()
CURRENT='' STOPPED=''
done_step() { DONE+=("$(printf '%-9s %s' "$1" "$2")"); }
report() {
  local rc=$1 d
  if ((rc != 0)) && [[ -n "$CURRENT" && -z "$STOPPED" ]]; then
    {
      printf '%s: stopped in step %s (above). Nothing after it was started.\n' "$ME" "$CURRENT"
      if ((${#DONE[@]})); then printf '  done before it:\n'; for d in "${DONE[@]}"; do printf '    %s\n' "$d"; done
      else printf '  no step was done before it\n'; fi
      printf '  to resume, fix what it names and run:\n    %s --from %s%s\n' "$RESUME" "$CURRENT" "${yes:+ --yes-controller}"
    } >&2
  fi
  run_cleanups
}
trap 'report $?' EXIT

ORIGIN_URL=${REINS_ORIGIN_URL:-$(git remote get-url origin 2>/dev/null || true)}
[[ -n "$ORIGIN_URL" ]] || die "this checkout has no remote named origin (the machine clones from it)"
[[ -n "${REINS_ORIGIN_URL:-}" || "$ORIGIN_URL" == *://* || "$ORIGIN_URL" == *@*:* ]] ||
  die "origin ($ORIGIN_URL) is a path on this machine; the new machine cannot clone it (set REINS_ORIGIN_URL)"
GIT_SSH='ssh -o BatchMode=yes -o ConnectTimeout=15 -o StrictHostKeyChecking=accept-new'
node_min=$(sed -nE 's/.*"node": *">=([0-9]+).*/\1/p' harness/package.json | head -1)
[[ -n "$node_min" ]] || die "cannot read the node version the harness needs (engines.node in harness/package.json)"
REPAIR=$(sed -n '/^# an install cut short/,/^ExecStartPre=/p' harness/systemd/reins-harness.service)
grep -q '^ExecStartPre=.*npm ci' <<<"$REPAIR" || die "harness/systemd/reins-harness.service has no self-repair ExecStartPre line"

# the pinned gw-vere is the one this machine's comet runs
pinned_note="pinned in this script"
for n in "${FLEET_ORDER[@]}"; do
  [[ "${SHIP_HOST[$n]}" == local && "${SHIP_PIER[$n]}" == */"$GW_REL"/* ]] || continue
  if [[ -f "$(dirname "${SHIP_PIER[$n]}")/gw-vere.real" ]]; then
    mine=$(sha256sum "$(dirname "${SHIP_PIER[$n]}")/gw-vere.real" | cut -d' ' -f1)
    [[ "$mine" == "$GW_VERE_SHA" ]] ||
      die "$n's comet runs a gw-vere (sha256 ${mine:0:12}) that is not $GW_TAG's (${GW_VERE_SHA:0:12}): update GW_TAG and the two checksums in $0 to the release $n runs"
    pinned_note="the gw-vere $n's comet runs"
  fi
done

hr "add $name ($target, ssh port $port)"
say "  fleet: $FLEET_SOURCE; controller: ${ctl:-none}"
say "  Groundwire release $GW_TAG, gw-vere ${GW_VERE_SHA:0:12} ($pinned_note)"
say "  repo: $ORIGIN_URL"
[[ -z "$DRY" ]] || say "  dry run: nothing is connected to, nothing is written"
[[ -z "$registered" ]] || say "  $name is in the registry already ($registered): resuming"

# staged here, at top level, so the EXIT trap shreds it (not in a subshell)
if [[ -z "$DRY" && -n "$ctl" ]] && is_mcp "$ctl" && { runs check || runs register; }; then ricsul_stage_cookie; fi

# ---- reading the target ---------------------------------------------------------
# one ssh: everything the steps decide on, as key=value lines. It reads
# names, modes and checksums only: never a file's content.
# shellcheck disable=SC2016
PROBE='
gw=$HOME/$1 co=$HOME/$2 port=$3 sess=$4
p() { printf "%s=%s\n" "$1" "$2"; }
p user "$(id -un)"; p home "$HOME"; p kernel "$(uname -s)"; p arch "$(uname -m)"
p os "$(. /etc/os-release 2>/dev/null; echo "${PRETTY_NAME:-unknown}")"
for t in git tmux socat rsync curl tar sha256sum node npm python3 systemctl loginctl; do p "has_$t" "$(command -v "$t" 2>/dev/null || true)"; done
p node "$(node --version 2>/dev/null || true)"
p systemd "$(systemctl --user show-environment >/dev/null 2>&1 && echo yes || echo no)"
p linger "$(loginctl show-user "$(id -un)" -p Linger 2>/dev/null | sed "s/^Linger=//" || true)"
p disk_mb "$(df -Pm "$HOME" 2>/dev/null | awk "NR==2 {print \$4}")"
p mem_mb "$(awk "/^MemAvailable:/ {print int(\$2/1024)}" /proc/meminfo 2>/dev/null)"
p port_busy "$( (ss -Hltn "sport = :$port" 2>/dev/null || true) | wc -l)"
p vere_real "$(sha256sum "$gw/gw-vere.real" 2>/dev/null | cut -d" " -f1)"
p vere_plain "$(sha256sum "$gw/gw-vere" 2>/dev/null | cut -d" " -f1)"
[[ -x "$gw/gw-onboard" ]] && p onboard yes
n=0 pier=
for d in "$gw"/*--*/; do [[ -d "$d/.urb" ]] || continue; n=$((n + 1)); pier=${d%/}; done
p piers "$n"; p pier "$pier"
tmux -L "$sess" has-session -t "$sess" 2>/dev/null && p session yes
if [[ -n "$pier" ]]; then
  short=$(basename "$pier"); short=${short%%-*}
  p pier_mode "$(stat -c %a "$pier")"
  [[ -S "$pier/.urb/conn.sock" ]] && p sock yes
  [[ -x "$pier/.run" ]] && p run yes
  [[ -f "$pier/reins/sys.kelvin" ]] && p mount yes
  [[ -S "$pier/.urb/dev/reins/reins.sock" ]] && p lick yes
  p link "$(readlink "$HOME/piers/$short" 2>/dev/null || true)"
  [[ -e "$HOME/piers/$short" && ! -L "$HOME/piers/$short" ]] && p link_other yes
  for q in $(pgrep -u "$(id -u)" -f -- "$(basename "$pier")" 2>/dev/null || true); do
    case "$(basename "$(readlink "/proc/$q/exe" 2>/dev/null)" 2>/dev/null)" in .run | gw-vere | gw-vere.real) p alive yes ;; esac
  done
fi
u=$HOME/.config/systemd/user
p comet_unit "$(sha256sum "$u/reins-comet.service" 2>/dev/null | cut -d" " -f1)"
p comet_active "$(systemctl --user is-active reins-comet 2>/dev/null || true)"
p harness_unit "$(sha256sum "$u/reins-harness.service" 2>/dev/null | cut -d" " -f1)"
p harness_active "$(systemctl --user is-active reins-harness 2>/dev/null || true)"
p watcher_unit "$(sha256sum "$u/reins-watcher.service" 2>/dev/null | cut -d" " -f1)"
p watcher_active "$(systemctl --user is-active reins-watcher 2>/dev/null || true)"
p checks_mode "$(stat -c %a "$HOME/.config/reins/checks.json" 2>/dev/null || true)"
p stop_script "$(sha256sum "$HOME/.local/bin/reins-comet-stop" 2>/dev/null | cut -d" " -f1)"
[[ -e "$co" ]] && p co_exists yes
p co_head "$(git -C "$co" rev-parse HEAD 2>/dev/null || true)"
p co_origin "$(git -C "$co" remote get-url origin 2>/dev/null || true)"
[[ -f "$co/harness/node_modules/.package-lock.json" && -d "$co/harness/node_modules/tsx" ]] && p nm yes
p cfg_mode "$(stat -c %a "$HOME/.config/reins/harness.json" 2>/dev/null || true)"
p now "$(date +%s)"
'
declare -A P=()
T_HOME='' T_GW='' T_CO='' T_PIER='' T_SHIP='' T_SHORT='' SKEW=''
probe() {
  local out k v t0 t1
  t0=$(date +%s)
  out=$(on_host "$M" bash -c "$PROBE" _ "$GW_REL" "$CO_REL" "$GW_HTTP_PORT" "$GW_TMUX") ||
    die "cannot run commands on $target over ssh (port $port, keys only): $(tail -2 <<<"$out" | tr '\n' ' ')"
  t1=$(date +%s)
  P=()
  while IFS='=' read -r k v; do
    if [[ "$k" =~ ^[a-z_0-9]+$ ]]; then P[$k]=$v; fi
  done <<<"$out"
  [[ "${P[home]:-}" == /* && -n "${P[now]:-}" ]] || die "$target did not answer the probe (is its login shell bash-compatible?): $(head -2 <<<"$out" | tr '\n' ' ')"
  SKEW=$((P[now] - (t0 + t1) / 2))
  T_HOME=${P[home]} T_GW=${P[home]}/$GW_REL T_CO=${P[home]}/$CO_REL
  T_PIER=${P[pier]:-}
  SHIP_HOME[$M]=$T_HOME
  if [[ -n "$T_PIER" ]]; then
    T_SHIP="~$(basename "$T_PIER")"
    [[ "$T_SHIP" =~ ^~[a-z]+(-[a-z]+)*--[a-z]+(-[a-z]+)*$ ]] || die "the pier $T_PIER on $target is not named as a comet is"
    T_SHORT=${T_SHIP#\~}; T_SHORT=${T_SHORT%%-*}
    SHIP_PIER[$M]=$T_PIER SHIP_NAME[$M]=$T_SHIP
  fi
}
have() { [[ -n "${P[$1]:-}" ]]; }
need_comet() { # the later steps need a running comet
  [[ -n "$T_PIER" ]] || die "$target has no comet yet under ~/$GW_REL: run the comet step first"
  have sock || die "the comet on $target is not running (no conn.sock): systemctl --user start reins-comet there, or run the comet step"
}
# put_file PATH MODE: stdin becomes PATH on the target, whole or not at all
# (a temp file beside it, then a rename)
put_file() {
  # shellcheck disable=SC2016
  on_host_io "$M" bash -c 'umask 077; d=$(dirname "$1"); mkdir -p "$d" || exit 1
    t=$(mktemp "$d/.reins-new.XXXXXX") || exit 1
    if cat >"$t" && chmod "$2" "$t" && mv -f "$t" "$1"; then exit 0; fi
    rm -f "$t"; exit 1' _ "$1" "$2"
}
# ship_admin SHIP NOUN: poke SHIP's %reins with a reins-admin action
ship_admin() {
  local out
  case ${SHIP_VIA[$1]:-dojo} in
    mcp) out=$(ricsul_dojo ":reins &reins-admin $2" 60) || return 1
      ! grep -qE "$FAIL_RE" <<<"$out" ;;
    *) ted "$1" ";<  ~  bind:m  (poke-our %reins %reins-admin !>($2))  (pure:m !>(&))" | grep -q '%noun 0\]$' ;;
  esac
}
# device_of SHIP WHO: SHIP's /x/devices entry for the ship WHO, or nothing
device_of() {
  ship_json "$1" /devices/json 2>/dev/null | jq -c --arg s "$2" '.devices[]? | select(.ship == $s)' 2>/dev/null || true
}
ship_answers() { # the comet answers a read over conn.sock
  [[ -n "$(ted "$M" ';<  h=@uvI  bind:m  (scry @uvI /cz/base)  (pure:m !>((scot %uv h)))' | avow)" ]]
}

if [[ -z "$DRY" ]]; then
  probe
  [[ -z "$registered" || -z "$T_SHIP" || "$registered" == "$T_SHIP" ]] ||
    die "the registry's $name is $registered, but the comet on $target is $T_SHIP"
  for n in "${FLEET_ORDER[@]}"; do
    [[ -z "$T_SHIP" || $n == "$name" || "${SHIP_NAME[$n]}" != "$T_SHIP" ]] ||
      die "the comet on $target, $T_SHIP, is already the fleet machine $n in $FLEET_SOURCE"
  done
fi

# ---- check ------------------------------------------------------------------------
CHECKS="Linux on x86_64; git, tmux, socat, rsync, curl, tar, sha256sum; node >= $node_min and npm; systemd user services with lingering (loginctl show-user); >= $MIN_DISK_MB MB free in the home directory; >= $MIN_MEM_MB MB of memory available; the clock within $MAX_SKEW s of this machine's; port $GW_HTTP_PORT free; git ls-remote of the repo from the target; not a fleet machine already"
step_check() {
  local bad=0 t out major
  if [[ -n "$DRY" ]]; then
    would "ssh to $target once and check: $CHECKS"
    would "stop when lingering is off, and print: sudo loginctl enable-linger USER"
    done_step check "would check"; return 0
  fi
  no() { printf '  NO     %s\n' "$*"; bad=1; }
  yes_() { printf '  ok     %s\n' "$*"; }
  [[ "${P[kernel]:-}" == Linux && "${P[arch]:-}" == x86_64 ]] && yes_ "${P[os]:-Linux} on x86_64, user ${P[user]:-?}, home $T_HOME" ||
    no "${P[kernel]:-?} on ${P[arch]:-?}: the pinned Groundwire release ($GW_ASSET) and this script are for Linux on x86_64"
  if [[ -n "$watcher" ]]; then
    for t in tmux socat rsync curl tar sha256sum python3; do
      have "has_$t" || no "$t is not installed (or not on the PATH of a non-interactive ssh shell)"
    done
    have has_python3 && yes_ "watcher-only mode: python3 at ${P[has_python3]}, and tmux, socat, rsync, curl, tar"
  else
    for t in git tmux socat rsync curl tar sha256sum npm; do
      have "has_$t" || no "$t is not installed (or not on the PATH of a non-interactive ssh shell)"
    done
    major=$(sed -nE 's/^v([0-9]+)\..*/\1/p' <<<"${P[node]:-}")
    if [[ -z "$major" ]]; then no "node is not installed (the harness needs node >= $node_min on the PATH of a non-interactive ssh shell)"
    elif ((major < node_min)); then no "node ${P[node]} is older than the harness needs (>= $node_min)"
    else yes_ "node ${P[node]} at ${P[has_node]}, and git, tmux, socat, rsync, curl, tar"; fi
  fi
  if [[ "${P[systemd]:-}" != yes ]]; then no "systemd user services do not work for ${P[user]:-the user} (systemctl --user)"
  elif [[ "${P[linger]:-}" != yes ]]; then
    no "lingering is off for ${P[user]}: its services would stop at logout and not start at boot. Run this on $target, then run this script again:"
    printf '           sudo loginctl enable-linger %s\n' "${P[user]}"
  else yes_ "systemd user services, lingering on"; fi
  ((${P[disk_mb]:-0} >= MIN_DISK_MB)) && yes_ "${P[disk_mb]} MB free in $T_HOME" ||
    no "${P[disk_mb]:-?} MB free in $T_HOME; the pier, the release and node_modules need $MIN_DISK_MB"
  ((${P[mem_mb]:-0} >= MIN_MEM_MB)) && yes_ "${P[mem_mb]} MB of memory available" ||
    no "${P[mem_mb]:-?} MB of memory available; the comet and a harness need $MIN_MEM_MB"
  ((SKEW <= MAX_SKEW && SKEW >= -MAX_SKEW)) && yes_ "clock within ${SKEW#-} s of this machine's" ||
    no "the clock is $SKEW s off this machine's (ames and git both mind): set the time (timedatectl set-ntp true)"
  if [[ -z "$T_PIER" ]]; then
    ((${P[port_busy]:-0} == 0)) || no "port $GW_HTTP_PORT is taken on $target; the comet's web port is $GW_HTTP_PORT on every machine"
    ((${P[piers]:-0} == 0)) || no "$T_GW holds a pier without a name"
  else
    ((${P[piers]:-0} == 1)) && yes_ "a comet is there already: $T_SHIP" || no "$T_GW holds ${P[piers]} piers; one machine runs one comet"
  fi
  # a comet's first word, the link's name, is six letters
  local sockpath="$T_HOME/piers/sampel/.urb/dev/reins/reins.sock"
  ((${#sockpath} < 108)) || no "the home directory $T_HOME is too long: the harness socket path under ~/piers would pass 108 bytes"
  # the harness updates itself with git fetch origin: the machine itself
  # must reach the repo, with its own key (skipped in --watcher mode, which
  # installs probe/reins_probe.py directly over rsync)
  if [[ -z "$watcher" ]]; then
    out=$(on_host "$M" env GIT_TERMINAL_PROMPT=0 GIT_SSH_COMMAND="$GIT_SSH" git ls-remote "$ORIGIN_URL" refs/heads/master) || true
    if grep -qE '^[0-9a-f]{40}[[:space:]]+refs/heads/master$' <<<"$out"; then yes_ "reads the repo ($ORIGIN_URL)"
    else
      no "cannot read the repo $ORIGIN_URL from $target: $(grep -v '^$' <<<"$out" | tail -1)"
      say "           The harness is cloned from there and updates itself from there. For an ssh remote, give"
      say "           $target's user a key (ssh-keygen -t ed25519, no passphrase) and add its public half to"
      say "           ~/.ssh/authorized_keys of the repo's host, then: ssh $target git ls-remote $ORIGIN_URL"
    fi
  fi
  if [[ -n "$T_SHIP" && -n "$ctl" ]]; then
    if [[ -n "$(device_of "$ctl" "$T_SHIP")" ]]; then say "  note   $ctl already watches $T_SHIP (the register step will find that done)"; fi
  fi
  [[ -e "$FLEET_FILE" ]] || say "  note   there is no fleet registry at $FLEET_FILE yet: the registry step will stop until scripts/fleet-registry.sh init --write has made one"
  ((bad == 0)) || die "$target is not ready (the NO lines above)"
  done_step check "passed"
}

# ---- comet ------------------------------------------------------------------------
# foundation's shim, as it is there: the release's gw-vere, renamed
# gw-vere.real, behind a wrapper that names the gateway on a first boot
gw_shim() {
  cat <<SHIM
#!/usr/bin/env -S -u LD_LIBRARY_PATH bash
# reins shim: gw-vere's built-in PKI gateway is gone. Name the sponsor's
# on a first boot (-w given). Restarts never fetch the galaxy table, so
# they run unchanged. Written by reins scripts/add-machine.sh.
here="\$(dirname "\$0")"
for a in "\$@"; do
  [[ "\$a" == "-w" ]] && exec "\$here/gw-vere.real" --gateway $GW_GATEWAY "\$@"
done
exec "\$here/gw-vere.real" "\$@"
SHIM
}
comet_stop_script() {
  cat <<STOP
#!/bin/bash
# Stop the reins comet gracefully: Ctrl-D in its dojo, then wait for vere
# to exit (never kill vere). Used as ExecStop by reins-comet.service.
T="tmux -L $GW_TMUX"
\$T has-session -t $GW_TMUX 2>/dev/null || exit 0
\$T send-keys -t $GW_TMUX C-d
for i in \$(seq 1 90); do \$T has-session -t $GW_TMUX 2>/dev/null || exit 0; sleep 2; done
echo "reins comet did not exit within 180s" >&2; exit 1
STOP
}
comet_unit() { # the comet's directory name
  cat <<UNIT
[Unit]
Description=reins Groundwire comet ($1), dojo in tmux -L $GW_TMUX
After=network-online.target

[Service]
Type=forking
WorkingDirectory=%h/$GW_REL
ExecStart=${P[has_tmux]:-/usr/bin/tmux} -L $GW_TMUX -f /dev/null new-session -d -s $GW_TMUX -c %h/$GW_REL "./$1/.run --http-port $GW_HTTP_PORT $1"
ExecStop=%h/.local/bin/reins-comet-stop
TimeoutStopSec=200
Restart=always
RestartSec=30

[Install]
WantedBy=default.target
UNIT
}
install_release() {
  local rc=0
  if [[ "${P[vere_real]:-}" == "$GW_VERE_SHA" ]]; then say "  the Groundwire release is installed already (gw-vere ${GW_VERE_SHA:0:12})"
  elif have vere_real; then die "$T_GW/gw-vere.real on $target is not $GW_TAG's (sha256 ${P[vere_real]:0:12}); it is left alone. Move that directory aside to install the pinned release"
  elif have vere_plain && [[ "${P[vere_plain]}" != "$GW_VERE_SHA" ]]; then
    die "$T_GW/gw-vere on $target is not $GW_TAG's (sha256 ${P[vere_plain]:0:12}); it is left alone. Move that directory aside to install the pinned release"
  else
    if ! have vere_plain; then
      say "  -> download $GW_URL to $target and check its SHA-256"
      # shellcheck disable=SC2016
      on_host "$M" bash -c 'set -e; gw=$1 url=$2 want=$3
        mkdir -p "$gw"; t=$(mktemp -d "$gw/.download.XXXXXX"); trap "rm -rf \"$t\"" EXIT
        curl -fsSL --proto "=https" --tlsv1.2 --retry 3 -o "$t/release.tar.gz" "$url"
        got=$(sha256sum "$t/release.tar.gz" | cut -d" " -f1)
        [[ "$got" == "$want" ]] || { echo "sha256 is $got, not $want"; exit 3; }
        tar -xzf "$t/release.tar.gz" -C "$gw"' _ "$T_GW" "$GW_URL" "$GW_ASSET_SHA" || rc=$?
      ((rc != 3)) || die "the download's checksum is wrong (above); nothing was unpacked"
      ((rc == 0)) || die "could not download or unpack the release on $target"
    fi
    # shellcheck disable=SC2016
    on_host "$M" bash -c 'set -e; cd "$1"; [[ "$(sha256sum gw-vere | cut -d" " -f1)" == "$2" ]] || { echo "gw-vere is not the pinned binary"; exit 1; }
      mv gw-vere gw-vere.real' _ "$T_GW" "$GW_VERE_SHA" || die "the unpacked gw-vere on $target is not the pinned binary; nothing was booted"
    say "  -> gw-vere becomes gw-vere.real behind the gateway shim"
  fi
  if [[ "${P[vere_plain]:-}" != "$(gw_shim | sha256sum | cut -d' ' -f1)" ]]; then
    gw_shim | put_file "$T_GW/gw-vere" 755 || die "could not write $T_GW/gw-vere on $target"
  fi
}
# poll_onboard: "SESSION|PIER|SOCK" of the target (yes or empty, the pier's path)
poll_onboard() {
  # shellcheck disable=SC2016
  on_host "$M" bash -c 's= k= pier=; tmux -L "$2" has-session -t "$2" 2>/dev/null && s=yes
    for d in "$1"/*--*/; do [[ -d "$d/.urb" ]] && pier=${d%/}; done
    [[ -n "$pier" && -S "$pier/.urb/conn.sock" ]] && k=yes; echo "$s|$pier|$k"' _ "$T_GW" "$GW_TMUX" | tail -1
}
boot_comet() {
  local t0 last=0 now s pier sock line
  if have session; then say "  an onboarding is already running on $target (tmux -L $GW_TMUX): waiting for it"
  else
    ((${P[port_busy]:-0} == 0)) || die "port $GW_HTTP_PORT is taken on $target"
    say "  -> gw-onboard --skip-attestation in tmux -L $GW_TMUX on $target: it mines the comet's key, then boots it"
    tmx "$M" new-session -d -s "$GW_TMUX" -c "$T_GW" "./gw-onboard --skip-attestation --snapshot-url $GW_SNAPSHOT_URL" ||
      die "could not start gw-onboard in tmux on $target"
  fi
  say "     Its screen shows the comet's MASTER TICKET, which this script never reads. To keep it, or to"
  say "     answer gw-onboard if it asks something, attach:  $ssh_hint tmux -L $GW_TMUX attach -t $GW_TMUX"
  say "     Mining takes minutes. A line here every minute, for at most $((COMET_TIMEOUT / 60)) min."
  t0=$(date +%s)
  while :; do
    now=$(($(date +%s) - t0))
    line=$(poll_onboard || true)
    # an ssh that failed this once says nothing about gw-onboard
    [[ "$line" == *'|'*'|'* ]] || line='yes||'
    IFS='|' read -r s pier sock <<<"$line"
    [[ -z "$sock" ]] || break
    [[ -n "$s" || -n "$pier" ]] ||
      die "gw-onboard ended on $target without a comet. Run it by hand to see why (its screen is not read here):  $ssh_hint 'cd ~/$GW_REL && ./gw-onboard --skip-attestation --snapshot-url $GW_SNAPSHOT_URL'"
    if ((now - last >= 60)); then
      last=$now
      say "     $((now / 60)) min: $([[ -n "$pier" ]] && echo "the comet $(basename "$pier" | cut -d- -f1) is booting" || echo "mining the comet's key (no pier yet)")"
    fi
    ((now < COMET_TIMEOUT)) || die "no running comet on $target after $((COMET_TIMEOUT / 60)) min. gw-onboard may still be at work, or waiting for an answer: attach ($ssh_hint tmux -L $GW_TMUX attach -t $GW_TMUX). Running this script again goes on waiting"
    sleep "$POLL"
  done
  probe
  say "     the comet is up: $T_SHIP"
}
wait_answer() { # SECONDS: until the comet answers a read
  local i
  for ((i = 0; i < $1; i += TICK)); do if ship_answers; then return 0; fi; sleep "$POLL"; done
  return 1
}
wait_up() { # until the comet the unit started has its conn.sock and answers
  local i
  for ((i = 0; i < 300; i += TICK)); do probe; if have sock && ship_answers; then return 0; fi; sleep "$POLL"; done
  return 1
}
# from gw-onboard's session (whose scrollback shows the master ticket) to
# the unit's: a graceful stop, a fresh tmux server, systemd from here on
hand_over() {
  local i
  if have alive || have session; then
    wait_answer 600 || die "the comet on $target does not answer over conn.sock yet; it may still be booting. Run this script again in a few minutes"
    say "  -> stop the comet gracefully (Ctrl-D in its dojo), so the unit starts it in a fresh tmux server"
    tmx "$M" send-keys -t "$GW_TMUX" C-d || true
    for ((i = 0; i < 180; i += TICK)); do probe; have alive || break; sleep "$POLL"; done
    ! have alive || die "the comet on $target did not exit within 3 min of Ctrl-D. vere is never killed: attach ($ssh_hint tmux -L $GW_TMUX attach -t $GW_TMUX), stop it there, and run this script again"
    # vere is gone; what is left of the session is gw-onboard's screen
    if have session; then tmx "$M" kill-server 2>/dev/null || true; fi
  fi
  have run || die "the pier $T_PIER has no docked binary (.run); the unit starts the comet with it"
  comet_stop_script | put_file "$T_HOME/.local/bin/reins-comet-stop" 755 || die "could not write ~/.local/bin/reins-comet-stop on $target"
  comet_unit "$(basename "$T_PIER")" | put_file "$T_HOME/.config/systemd/user/reins-comet.service" 644 || die "could not write the reins-comet unit on $target"
  act "enable and start reins-comet on $target" on_host "$M" bash -c 'systemctl --user daemon-reload && systemctl --user enable --now reins-comet'
  wait_up || die "reins-comet was started on $target but the comet did not come up (journalctl --user -u reins-comet there)"
}
step_comet() {
  if [[ -n "$DRY" ]]; then
    would "install $GW_TAG under ~/$GW_REL on $target if it is not there: download $GW_URL, check sha256 $GW_ASSET_SHA, unpack, check gw-vere is ${GW_VERE_SHA:0:12}, rename it gw-vere.real behind the gateway shim ($GW_GATEWAY)"
    would "run in tmux -L $GW_TMUX on $target: ./gw-onboard --skip-attestation --snapshot-url $GW_SNAPSHOT_URL"
    would "wait up to $((COMET_TIMEOUT / 60)) min for the pier ~/$GW_REL/<comet> and its conn.sock, a line every minute, never reading gw-onboard's screen (it shows the master ticket)"
    would "chmod 700 the pier, stop the comet gracefully (Ctrl-D), end gw-onboard's tmux server"
    would "write ~/.local/bin/reins-comet-stop and ~/.config/systemd/user/reins-comet.service (temp file, then rename), then: systemctl --user enable --now reins-comet"
    would "link ~/piers/<comet's first word> to the pier (the harness socket path must stay under 108 bytes)"
    done_step comet "would boot a comet"; return 0
  fi
  local want
  if [[ -z "$T_PIER" ]]; then
    # an onboarding under way was started from an installed release
    have session || install_release
    boot_comet
  else
    say "  the comet is booted already: $T_SHIP"
  fi
  ((${P[piers]:-0} == 1)) || die "$T_GW on $target holds ${P[piers]:-0} piers; one machine runs one comet"
  [[ "${P[pier_mode]:-}" == 700 ]] || act "make the pier private (mode 700)" on_host "$M" chmod 700 "$T_PIER"
  want=$(comet_unit "$(basename "$T_PIER")" | sha256sum | cut -d' ' -f1)
  if [[ "${P[comet_active]:-}" == active ]]; then
    # a running comet is never stopped here, whatever its unit says
    have sock || wait_up || die "reins-comet is active on $target but the comet has no conn.sock (journalctl --user -u reins-comet there)"
    say "  reins-comet runs it already (systemd user unit, dojo in tmux -L $GW_TMUX)"
    [[ "${P[comet_unit]:-}" == "$want" ]] || warn "the reins-comet unit on $target is not the one this script writes; it is left as it is"
  else
    hand_over
  fi
  if [[ "${P[link]:-}" == "$T_PIER" || "${P[link]:-}" == "$T_PIER/" ]]; then say "  ~/piers/$T_SHORT points at the pier already"
  else
    ! have link_other && [[ -z "${P[link]:-}" ]] || die "~/piers/$T_SHORT on $target is something else (${P[link]:-not a link}); move it aside"
    act "link ~/piers/$T_SHORT to the pier" on_host "$M" bash -c 'mkdir -p "$HOME/piers" && ln -s "$1" "$HOME/piers/$2"' _ "$T_PIER" "$T_SHORT"
  fi
  wait_answer 120 || die "the comet $T_SHIP on $target does not answer over conn.sock"
  done_step comet "$T_SHIP, unit reins-comet"
}

# ---- desk -------------------------------------------------------------------------
SRC='' want_state='' want_proto='' origin_sha=''
desk_source() { # origin/master's desk/, as fleet-state.sh reads it
  [[ -z "$SRC" ]] || return 0
  if [[ -n "$DRY" ]]; then origin_sha=$(git rev-parse -q --verify origin/master 2>/dev/null || true)
  else
    origin_sha=$(git ls-remote "$ORIGIN_URL" refs/heads/master 2>/dev/null | cut -f1)
    [[ -n "$origin_sha" ]] || die "cannot read the repo's master (git ls-remote $ORIGIN_URL)"
    git cat-file -e "$origin_sha^{commit}" 2>/dev/null || git fetch -q "$ORIGIN_URL" master 2>/dev/null || die "cannot fetch the repo's master"
  fi
  [[ -n "$origin_sha" ]] || die "no origin/master in this checkout"
  SRC=$(mktemp -d); cleanup_add "command rm -rf '$SRC'"
  git archive "$origin_sha" desk | tar -x -C "$SRC"
  want_state=$(src_state_version "$SRC/desk/app/reins.hoon")
  want_proto=$(sed -nE 's/^\+\+  protocol  ([0-9]+).*/\1/p' "$SRC/desk/lib/reins.hoon")
}
desk_committed() { # the agent's three files on the ship are origin/master's
  local f
  for f in app/reins.hoon lib/reins.hoon sur/reins.hoon; do
    [[ "$(ship_file_sha "$M" "$f" || true)" == "$(sha256sum "$SRC/desk/$f" | cut -d' ' -f1)" ]] || return 1
  done
}
desk_diffs() {
  rsync -n -rci --exclude=.urb -e "$(rsync_ssh "$M")" "$SRC/desk/" "$(rsync_dest "$M" "$T_PIER/reins/")" 2>/dev/null | grep -c '^[<>c]f' || true
}
need_prompt() { dojo_ready "$M" || die "$name: the dojo pane does not show an empty prompt; clear it ($ssh_hint $(attach_hint "$M"))"; }
step_desk() {
  desk_source
  if [[ -n "$DRY" ]]; then
    would "type in the comet's dojo (tmux -L $GW_TMUX on $target), unless %reins is mounted: |new-desk %reins, then |mount %reins"
    would "rsync -a --exclude=.urb origin/master's desk/ (${origin_sha:0:7}) into <pier>/reins/"
    would "type |commit %reins and wait for the desk hash to change, then |install our %reins and wait for the agent"
    would "check: the agent runs, state-$want_state, protocol $want_proto"
    done_step desk "would install ${origin_sha:0:7}'s desk"; return 0
  fi
  need_comet
  local i d before h mark st pr commit=''
  if ! have mount; then
    need_prompt
    say "  -> |new-desk %reins, |mount %reins"
    dojo_send "$M" "|new-desk %reins"
    for ((i = 0; i < 120; i++)); do
      # |mount answers an error until the desk exists: ask again every 10 s
      ((i % 10 != 2)) || dojo_send "$M" "|mount %reins"
      if on_host "$M" test -f "$T_PIER/reins/sys.kelvin"; then break; fi
      sleep "$((POLL > 0 ? 1 : 0))"
    done
    on_host "$M" test -f "$T_PIER/reins/sys.kelvin" || die "%reins did not appear at $T_PIER/reins; read the dojo ($ssh_hint $(attach_hint "$M"))"
  fi
  # a mount that differs needs a commit; one that matches may still be
  # ahead of the desk, after a commit that failed (the files are asked for
  # only then: a fresh desk does not have them)
  d=$(desk_diffs)
  if ((d > 0)) || ! desk_committed; then commit=1; fi
  if [[ -z "$commit" ]] && ship_running "$M"; then
    say "  %reins is installed already, and is origin/master's desk (${origin_sha:0:7})"
  else
    ((d == 0)) || act "sync origin/master's desk/ (${origin_sha:0:7}) into $T_PIER/reins" \
      rsync -a --exclude=.urb -e "$(rsync_ssh "$M")" "$SRC/desk/" "$(rsync_dest "$M" "$T_PIER/reins/")"
    if [[ -n "$commit" ]]; then
      need_prompt
      before=$(ship_hash "$M" || true)
      mark=$(pane_mark "$M")
      say "  -> |commit %reins"
      dojo_send "$M" "|commit %reins"
      h=''
      for ((i = 0; i < 300; i += TICK)); do
        if pane_since "$M" "$mark" | grep -qE "$FAIL_RE"; then
          pane_since "$M" "$mark" | tail -12 | sed 's/^/     /'
          die "|commit %reins failed on $T_SHIP (above)"
        fi
        h=$(ship_hash "$M" || true)
        [[ -n "$h" && "$h" != "$before" ]] && break
        h=''; sleep "$POLL"
      done
      [[ -n "$h" ]] || die "the desk hash did not change within 5 min of |commit %reins; read the dojo ($ssh_hint $(attach_hint "$M"))"
      say "     committed: hash $h"
    fi
    if ! ship_running "$M"; then
      need_prompt
      say "  -> |install our %reins"
      dojo_send "$M" "|install our %reins"
      # a compile that hangs needs a person at the dojo: report it, never retry
      for ((i = 0; i < 600; i += TICK)); do if ship_running "$M"; then break; fi; sleep "$POLL"; done
      ship_running "$M" || die "%reins is not running on $T_SHIP after 10 min; read the dojo ($ssh_hint $(attach_hint "$M"))"
    fi
  fi
  st=$(ship_state_version "$M" || true)
  [[ "$st" == "$want_state" ]] || die "the agent on $T_SHIP runs state-${st:-?}, origin/master's desk is state-$want_state"
  pr=$(ship_json "$M" /devices/json | jq -r '.protocol // empty' 2>/dev/null || true)
  [[ "$pr" == "$want_proto" ]] || die "the agent on $T_SHIP reports protocol ${pr:-unknown}, origin/master's desk is $want_proto"
  say "  ok: %reins runs, state-$st, protocol $pr"
  done_step desk "state-$st, protocol $pr"
}

# ---- harness ----------------------------------------------------------------------
harness_unit() {
  local nodedir
  nodedir=$(dirname "${P[has_node]:-/usr/bin/node}")
  cat <<UNIT
[Unit]
Description=reins harness: bridges the local %%reins urbit agent to local AI agents
After=default.target reins-comet.service

[Service]
Environment=REINS_DRIVERS=claude-code
$(case $nodedir in /usr/bin | /usr/local/bin | /bin) ;; *) printf 'Environment=PATH=%s:/usr/local/bin:/usr/bin:/bin\n' "$nodedir" ;; esac)
WorkingDirectory=%h/$CO_REL/harness
$REPAIR
TimeoutStartSec=900
ExecStart=${P[has_node]:-/usr/bin/node} --import tsx src/index.ts
Restart=always
RestartSec=5

[Install]
WantedBy=default.target
UNIT
}
harness_json() { jq -n --arg pier "~/piers/$1" '{pier: $pier, projectRoots: $ARGS.positional}' --args "${roots[@]}"; }
harness_sha() { device_of_self | jq -r '.harnessVersion.sha // empty' 2>/dev/null || true; }
device_of_self() { ship_json "$M" /devices/json 2>/dev/null | jq -c '.self' 2>/dev/null || true; }
watcher_unit() {
  cat <<UNIT
[Unit]
Description=reins watcher: local service health probes over the comet lick socket
After=default.target reins-comet.service

[Service]
WorkingDirectory=%h/.local/share/reins-watcher
ExecStart=${P[has_python3]:-/usr/bin/python3} %h/.local/share/reins-watcher/reins_probe.py --daemon --config %h/.config/reins/checks.json
Restart=always
RestartSec=5

[Install]
WantedBy=default.target
UNIT
}
watcher_checks_json() {
  if [[ -n "$checks_cfg" ]]; then
    jq --arg pier "~/piers/$1" --arg name "$name" '. + {pier: $pier, role: "watcher", name: (.name // $name)}' "$checks_cfg"
  else
    jq -n --arg pier "~/piers/$1" --arg name "$name" '{name: $name, role: "watcher", pier: $pier, intervalS: 60, checks: []}'
  fi
}
step_harness() {
  if [[ -n "$watcher" ]]; then
    if [[ -n "$DRY" ]]; then
      would "install probe/reins_probe.py to ~/.local/share/reins-watcher/reins_probe.py on $target"
      would "write ~/.config/reins/checks.json (mode 600), unless there is one"
      would "write ~/.config/systemd/user/reins-watcher.service (Restart=always)"
      would "systemctl --user enable --now reins-watcher, then wait for the watcher to report to the comet"
      done_step harness "would install the watcher probe daemon"; return 0
    fi
    need_comet
    local want i sha
    act "install reins_probe.py on $target" on_host "$M" mkdir -p "$T_HOME/.local/share/reins-watcher"
    rsync -a -e "$(rsync_ssh "$M")" "$REPO/probe/reins_probe.py" "$(rsync_dest "$M" "$T_HOME/.local/share/reins-watcher/reins_probe.py")"
    on_host "$M" chmod 755 "$T_HOME/.local/share/reins-watcher/reins_probe.py"
    if have checks_mode; then
      say "  ~/.config/reins/checks.json is there already (left as it is)"
      [[ "${P[checks_mode]}" == 600 ]] || act "make checks.json private (mode 600)" on_host "$M" chmod 600 "$T_HOME/.config/reins/checks.json"
    else
      say "  -> write ~/.config/reins/checks.json (mode 600): watcher role, pier ~/piers/$T_SHORT"
      watcher_checks_json "$T_SHORT" | put_file "$T_HOME/.config/reins/checks.json" 600 || die "could not write checks.json on $target"
    fi
    want=$(watcher_unit | sha256sum | cut -d' ' -f1)
    if [[ "${P[watcher_unit]:-}" == "$want" ]]; then say "  the reins-watcher unit is installed already"
    else
      say "  -> write ~/.config/systemd/user/reins-watcher.service"
      watcher_unit | put_file "$T_HOME/.config/systemd/user/reins-watcher.service" 644 || die "could not write reins-watcher.service on $target"
      on_host "$M" systemctl --user daemon-reload || die "systemctl --user daemon-reload failed on $target"
    fi
    if [[ "${P[watcher_active]:-}" == active ]]; then say "  reins-watcher runs already"
    else act "enable and start reins-watcher on $target" on_host "$M" systemctl --user enable --now reins-watcher; fi
    sha=''
    for ((i = 0; i < 180; i += TICK)); do sha=$(harness_sha); [[ -z "$sha" ]] || break; sleep "$POLL"; done
    [[ -n "$sha" ]] || die "reins-watcher on $target has not reported to $T_SHIP within 3 min (journalctl --user -u reins-watcher there)"
    say "  ok: reins-watcher runs and reports to $T_SHIP"
    done_step harness "watcher running ($sha)"
    return 0
  fi
  if [[ -n "$DRY" ]]; then
    would "clone $ORIGIN_URL to ~/$CO_REL on $target, unless it is there"
    would "run npm ci in ~/$CO_REL/harness, unless node_modules is whole"
    would "write ~/.config/reins/harness.json, mode 600, unless there is one (temp file, then rename): $(harness_json '<comet>' | jq -c .)"
    would "write ~/.config/systemd/user/reins-harness.service (temp file, then rename), with: $(grep '^ExecStartPre=' <<<"$REPAIR")"
    would "systemctl --user enable --now reins-harness, then wait for the harness to report to the comet"
    done_step harness "would install the harness"; return 0
  fi
  need_comet
  local want i sha
  if have co_head; then
    [[ "${P[co_origin]:-}" == "$ORIGIN_URL" ]] || die "$T_CO on $target is a checkout of ${P[co_origin]:-something without an origin}, not $ORIGIN_URL; move it aside"
    say "  the repo is cloned already: $T_CO at ${P[co_head]:0:7}"
  else
    ! have co_exists || die "$T_CO exists on $target and is not a git checkout; move it aside"
    act "clone $ORIGIN_URL to $T_CO" on_host "$M" env GIT_TERMINAL_PROMPT=0 GIT_SSH_COMMAND="$GIT_SSH" git clone -q "$ORIGIN_URL" "$T_CO"
  fi
  if have nm; then say "  node_modules is whole already"
  else act "npm ci in $T_CO/harness (a few minutes)" on_host "$M" bash -c 'cd "$1/harness" && npm ci --no-audit --no-fund 2>&1 | tail -3' _ "$T_CO"; fi
  if have cfg_mode; then
    say "  ~/.config/reins/harness.json is there already (left as it is)"
    [[ "${P[cfg_mode]}" == 600 ]] || act "make harness.json private (mode 600)" on_host "$M" chmod 600 "$T_HOME/.config/reins/harness.json"
  else
    say "  -> write ~/.config/reins/harness.json (mode 600): pier ~/piers/$T_SHORT, project roots ${roots[*]}, no accounts"
    harness_json "$T_SHORT" | put_file "$T_HOME/.config/reins/harness.json" 600 || die "could not write harness.json on $target"
  fi
  for r in "${roots[@]}"; do
    # shellcheck disable=SC2016
    on_host "$M" bash -c 'test -d "${1/#\~/$HOME}"' _ "$r" || warn "the project root $r does not exist on $target yet (the harness skips it until it does)"
  done
  want=$(harness_unit | sha256sum | cut -d' ' -f1)
  if [[ "${P[harness_unit]:-}" == "$want" ]]; then say "  the reins-harness unit is installed already"
  else
    say "  -> write ~/.config/systemd/user/reins-harness.service"
    harness_unit | put_file "$T_HOME/.config/systemd/user/reins-harness.service" 644 || die "could not write the reins-harness unit on $target"
    on_host "$M" systemctl --user daemon-reload || die "systemctl --user daemon-reload failed on $target"
    [[ "${P[harness_active]:-}" != active ]] || warn "the reins-harness unit changed while the harness runs; it takes effect at its next restart (not restarted here)"
  fi
  if [[ "${P[harness_active]:-}" == active ]]; then say "  reins-harness runs already"
  else act "enable and start reins-harness on $target" on_host "$M" systemctl --user enable --now reins-harness; fi
  sha=''
  for ((i = 0; i < 180; i += TICK)); do sha=$(harness_sha); [[ -z "$sha" ]] || break; sleep "$POLL"; done
  [[ -n "$sha" ]] || die "the harness on $target has not reported to $T_SHIP within 3 min (journalctl --user -u reins-harness there)"
  say "  ok: the harness runs at $sha and reports to $T_SHIP"
  done_step harness "running at $sha"
}

# ---- register ---------------------------------------------------------------------
registered_ok() { # the controller lists the comet, online, with a health report
  device_of "$ctl" "$T_SHIP" | jq -e '.online == true and .health != null' >/dev/null 2>&1
}
step_register() {
  local ship=${T_SHIP:-'~<comet>'} cship i mark r first
  [[ -n "$ctl" ]] || die "the fleet ($FLEET_SOURCE) has no controller to register with"
  cship=${SHIP_NAME[$ctl]}
  first=${REINS_HI_FIRST:-~tyr $([[ -n "$T_SHIP" ]] && echo "~${T_SHIP##*-}" || echo '~<its star>')}
  local -a what=(
    "on $ship (the new comet, in its dojo):  |hi to each of: $first $cship   (a Groundwire comet must speak first)"
    "on $ship (over its conn.sock):          :reins &reins-admin [%allow $cship]"
    "on $cship ($ctl, the controller):       :reins &reins-admin [%allow $ship]"
    "on $cship ($ctl, the controller):       :reins &reins-admin [%watch-device $ship]"
  )
  if [[ -n "$DRY" ]]; then
    if [[ -z "$yes" ]]; then would "stop here: --yes-controller was not given. With it:"; fi
    would "back up $ctl's state first: ~/reins-bak/$ctl/<stamp>-pre-add-$name.jam"
    for r in "${what[@]}"; do would "send, $r"; done
    would "check both sides: $ctl lists $ship online with a health report (which the comet gives only to a ship it allows)"
    done_step register "would register with $ctl"; return 0
  fi
  need_comet
  if registered_ok; then
    say "  $ctl already watches $T_SHIP, and has its health report"
    done_step register "already registered with $ctl"; return 0
  fi
  if [[ -z "$yes" ]]; then
    say "  This step writes to the controller, $cship ($ctl). Nothing was sent. It would, in this order:"
    say "    back up $ctl's state to ~/reins-bak/$ctl/<stamp>-pre-add-$name.jam on this machine"
    for r in "${what[@]}"; do say "    $r"; done
    say "  To do it, run:"
    say "    $RESUME --from register --yes-controller"
    STOPPED=1
    done_step register "NOT DONE: needs --yes-controller"
    summary
    exit 2
  fi
  ship_running "$ctl" || die "$ctl: %reins is not running, or the controller did not answer"
  stamp=$(date +%Y%m%d-%H%M) tag=pre-add-$name
  state_backup "$ctl"
  for r in $first "$cship"; do
    need_prompt
    mark=$(pane_mark "$M")
    say "  -> on $T_SHIP: |hi $r"
    dojo_send "$M" "|hi $r"
    i=0; dojo_wait "$M" "$mark" "hi $r successful" "$FAIL_RE" 90 >/dev/null || i=$?
    if ((i != 0)); then
      [[ "$r" != "$cship" ]] || die "$T_SHIP got no answer from $cship to |hi within 90 s; nothing was poked. Try it in the comet's dojo ($ssh_hint $(attach_hint "$M")), then run this again"
      warn "$T_SHIP got no answer from $r to |hi within 90 s (going on)"
    fi
  done
  say "  -> on $T_SHIP: :reins &reins-admin [%allow $cship]"
  ship_admin "$M" "[%allow $cship]" || die "the %allow poke on $T_SHIP was not acked; the controller was not written to"
  say "  -> on $cship: :reins &reins-admin [%allow $T_SHIP]"
  ship_admin "$ctl" "[%allow $T_SHIP]" || die "the %allow poke on $ctl failed"
  say "  -> on $cship: :reins &reins-admin [%watch-device $T_SHIP]"
  ship_admin "$ctl" "[%watch-device $T_SHIP]" || die "the %watch-device poke on $ctl failed (the %allow before it was sent)"
  for ((i = 0; i < 180; i += TICK)); do if registered_ok; then break; fi; sleep "$POLL"; done
  if ! registered_ok; then
    r=$(device_of "$ctl" "$T_SHIP")
    [[ -n "$r" ]] || die "$ctl does not list $T_SHIP after the pokes"
    die "$ctl lists $T_SHIP but has no health report from it after 3 min ($(jq -r '"online \(.online), harness \(.harness)"' <<<"$r")): is the harness up on $target, and does $T_SHIP allow $cship?"
  fi
  say "  ok: $ctl lists $T_SHIP online with its health report (the comet serves that only to a ship it allows)"
  done_step register "$ctl watches $T_SHIP"
}

# ---- registry ---------------------------------------------------------------------
step_registry() {
  if [[ -n "$DRY" ]]; then
    would "run: scripts/fleet-registry.sh add $name --ship '~<comet>' --ssh $target --port $port --home <home> --pier <home>/$GW_REL/<comet> --checkout <home>/$CO_REL --tmux-server $GW_TMUX --tmux-pane $GW_TMUX"
    [[ -e "$FLEET_FILE" ]] || would "stop first: there is no fleet registry at $FLEET_FILE (scripts/fleet-registry.sh init --write makes one)"
    done_step registry "would add $name"; return 0
  fi
  [[ -n "$T_PIER" ]] || die "$target has no comet yet: run the comet step first"
  if [[ -n "$registered" ]]; then
    say "  $name ($registered) is in $FLEET_SOURCE already"
    done_step registry "already there"; return 0
  fi
  [[ -e "$FLEET_FILE" ]] ||
    die "there is no fleet registry at $FLEET_FILE yet. Run scripts/fleet-registry.sh init --write first (it writes today's fleet there), then run this again"
  if [[ -n "$watcher" ]]; then
    act "add $name (watcher) to $FLEET_FILE" "$REPO/scripts/fleet-registry.sh" add "$name" --ship "$T_SHIP" --ssh "$target" --port "$port" \
      --home "$T_HOME" --pier "$T_PIER" --no-harness --tmux-server "$GW_TMUX" --tmux-pane "$GW_TMUX"
  else
    act "add $name to $FLEET_FILE" "$REPO/scripts/fleet-registry.sh" add "$name" --ship "$T_SHIP" --ssh "$target" --port "$port" \
      --home "$T_HOME" --pier "$T_PIER" --checkout "$T_CO" --tmux-server "$GW_TMUX" --tmux-pane "$GW_TMUX"
  fi
  done_step registry "added $name"
}

# ---- state ------------------------------------------------------------------------
step_state() {
  if [[ -n "$DRY" ]]; then would "run scripts/fleet-state.sh, which must show $name current"; done_step state "would run fleet-state.sh"; return 0; fi
  "$REPO/scripts/fleet-state.sh" || die "fleet-state.sh shows something stale (above)"
  done_step state "everything current"
}

summary() {
  local d
  hr "summary$([[ -n "$DRY" ]] && echo ' (dry run: nothing changed)')"
  for d in "${DONE[@]}"; do say "  $d"; done
}

for s in "${STEPS[@]}"; do
  runs "$s" || continue
  CURRENT=$s
  hr "$s"
  "step_$s"
done
CURRENT=''
summary
if [[ -n "$watcher" ]]; then
  say "  Watcher-only host ${T_SHIP:-the new machine} is non-dispatchable and reports health checks to ${ctl:-the controller}."
else
  say "  One thing is left, and it is yours: the Claude login. In the app, Machines, ${T_SHIP:-the new machine}, Accounts:"
  say "  paste a setup token (claude setup-token). Until then the machine can start no Claude session."
fi
