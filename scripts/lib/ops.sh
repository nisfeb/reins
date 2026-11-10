# shellcheck shell=bash
# ops.sh: helpers shared by release.sh, deploy-desk.sh, fleet-state.sh,
# fleet-registry.sh and check-all.sh. Source it after `set -euo pipefail`;
# it sets REPO to the checkout it lives in and never changes directory
# itself.
#
# The machines come from the fleet registry, ${REINS_FLEET:-
# ~/.config/reins/fleet.json} (mode 600; scripts/fleet-registry.sh makes
# and edits it; RELEASING.md, "The fleet registry"). Without that file the
# built-in tables below are used, which describe the fleet as it was when
# the registry was introduced:
#   foundation  comet ~lodnyd on this machine, dojo in tmux -L gw-reins
#   beast       comet ~talreg on beast (ssh -p 4141 beast), same tmux
#   ricsul      ~ricsul-bilwyt on asimov, committed and read through its
#               %mcp server (the cookie is staged mode 600 and shredded)
# Reads (scries) of a ship whose desk is reached through a dojo go over the
# pier's conn.sock as a khan thread; writes to a dojo are typed into its
# tmux pane. One machine at most is reached through an %mcp server instead.

REPO=$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)
LIVE=${REINS_LIVE:-$HOME/software/personal/reins}
DRY=${DRY:-}
SSH_BASE=(-x -o BatchMode=yes -o ConnectTimeout=15)
# find fails when ~/software does not exist, and under pipefail that would
# end the script right here: a machine without a vere just has no VERE
VERE=${VERE:-$({ find "$HOME"/software -maxdepth 1 -name 'vere-*-linux-x86_64' 2>/dev/null || true; } | sort -V | tail -1)}

# ---- the built-in tables (the fallback when there is no registry) ------------

# the machines, in the order they are checked and deployed
FLEET_ORDER=(foundation beast ricsul)
declare -A SHIP_HOST=(
  [foundation]=local
  [beast]=beast
  [ricsul]=sneagan@45.33.75.69
)
declare -A SHIP_PORT=(
  [foundation]=4141
  [beast]=4141
  [ricsul]=4141
)
declare -A SHIP_PIER=(
  [foundation]=$HOME/.local/share/groundwire-reins/lodnyd-bonrev-ramhex-simsup--mintuc-malrev-nomfer-daplyd
  [beast]=/home/sneagan/.local/share/groundwire-reins/talreg-hannux-migtes-lorsub--fanpes-nortyl-hasbec-daplyd
  [ricsul]=/home/sneagan/ricsul-bilwyt/_data/ricsul-bilwyt
)
declare -A SHIP_NAME=(
  [foundation]=~lodnyd-bonrev-ramhex-simsup--mintuc-malrev-nomfer-daplyd
  [beast]=~talreg-hannux-migtes-lorsub--fanpes-nortyl-hasbec-daplyd
  [ricsul]=~ricsul-bilwyt
)
# the harness checkout on the machines that run a harness
declare -A SHIP_CHECKOUT=(
  [foundation]=$HOME/software/personal/reins
  [beast]=/home/sneagan/software/personal/reins
)
# nonempty for a machine that runs a harness
declare -A SHIP_HARNESS=(
  [foundation]=1
  [beast]=1
)
# the dojo's tmux server (-L name, or default) and pane target
declare -A SHIP_TMUX=(
  [foundation]="gw-reins gw-reins"
  [beast]="gw-reins gw-reins"
)
# controller (watches the hosts; deployed last, on an explicit yes) or host
declare -A SHIP_ROLE=(
  [foundation]=host
  [beast]=host
  [ricsul]=controller
)
# active, paused, draining or retired; a retired machine is skipped
declare -A SHIP_STATE=(
  [foundation]=active
  [beast]=active
  [ricsul]=active
)
# how the desk is committed and read: a dojo pane, or the ship's %mcp server
declare -A SHIP_VIA=(
  [foundation]=dojo
  [beast]=dojo
  [ricsul]=mcp
)
# the home directory on the machine (the source backups go there)
declare -A SHIP_HOME=(
  [foundation]=$HOME
  [beast]=/home/sneagan
  [ricsul]=/home/sneagan
)
# the %mcp server of the one machine reached that way: its URL, and its
# name in ~/.claude.json (the cookie is read from that entry's headers).
# RICSUL_MCP_URL in the environment wins over the registry's URL.
MCP_URL_ENV=${RICSUL_MCP_URL:-}
RICSUL_MCP_URL=${RICSUL_MCP_URL:-https://urbit.sneagan.com/mcp}
MCP_SERVER=ricsul

ME=$(basename "$0" .sh)
say() { printf '%s\n' "$*"; }
warn() { printf '%s: warning: %s\n' "$ME" "$*" >&2; }
die() { printf '%s: %s\n' "$ME" "$*" >&2; exit 1; }
hr() { printf '== %s\n' "$*"; }

# act DESCRIPTION CMD...: run CMD, or under --dry-run only say it would
act() {
  local what=$1; shift
  if [[ -n "$DRY" ]]; then
    printf '  [dry-run] would %s:' "$what"; printf ' %q' "$@"; printf '\n'
    return 0
  fi
  printf '  -> %s\n' "$what"
  "$@"
}

# cleanups run on exit, last added first
CLEANUPS=()
cleanup_add() { CLEANUPS+=("$1"); }
run_cleanups() {
  local i
  for ((i = ${#CLEANUPS[@]} - 1; i >= 0; i--)); do eval "${CLEANUPS[$i]}" || true; done
}
trap run_cleanups EXIT

# ---- the fleet registry ------------------------------------------------------

FLEET_FILE=${REINS_FLEET:-$HOME/.config/reins/fleet.json}
FLEET_STATES='active paused draining retired'
FLEET_SOURCE='built-in tables'

# the registry's checks, and one line per machine with the fields split
# by the unit separator; a first line starting with E is what is wrong
# shellcheck disable=SC2016
FLEET_JQ='
  def clean: type == "string" and length > 0 and all(explode[]; . > 31 and . != 127);
  def word: clean and (test("\\s") | not) and (startswith("-") | not);
  def abs: clean and startswith("/");
  def errs($i):
    ("machine \($i + 1)" + (if type == "object" and (.name | type) == "string" then " (\(.name))" else "" end)) as $l
    | if type != "object" then "\($l): not an object" else
        (select((.name | word and test("^[a-z][a-z0-9-]*$")) | not) | "\($l): name must be lowercase letters, digits and dashes, starting with a letter"),
        (select(.name == "all" or .name == "fus" or .name == "controller") | "\($l): name is reserved (all, fus, controller)"),
        (select((.ship | word and test("^~[a-z]+(-[a-z]+)*(--[a-z]+(-[a-z]+)*)?$")) | not) | "\($l): ship must be a ship name such as ~sampel-palnet"),
        (select((.role | IN("controller", "host")) | not) | "\($l): role must be controller or host"),
        (select((.state | IN("active", "paused", "draining", "retired")) | not) | "\($l): state must be one of active, paused, draining, retired"),
        (select((.ssh | word) | not) | "\($l): ssh must be local, user@host or a host alias"),
        (select(.ssh != "local" or .port != null) | select((.port | type == "number" and . == floor and . >= 1 and . <= 65535) | not) | "\($l): port must be a number from 1 to 65535"),
        (select((.pier | abs) | not) | "\($l): pier must be an absolute path"),
        (select(.checkout != null and ((.checkout | abs) | not)) | "\($l): checkout must be an absolute path or null"),
        (select(.ssh != "local" or .home != null) | select((.home | abs) | not) | "\($l): home must be an absolute path (the home directory on that machine)"),
        (select((.harness | type) != "boolean") | "\($l): harness must be true or false"),
        (select(.harness == true and .checkout == null) | "\($l): checkout is required for a machine that runs a harness"),
        (select((.desk | type) != "object" or ((.desk.via | IN("dojo", "mcp")) | not)) | "\($l): desk.via must be dojo or mcp"),
        (select((.desk | type) == "object" and .desk.via == "dojo")
          | select((.tmux | type) != "object" or ((.tmux.server | sub("^-L\\s+"; "")? // "" | word) | not)) | "\($l): tmux.server must be default or the name of a tmux -L server"),
        (select((.desk | type) == "object" and .desk.via == "dojo")
          | select((.tmux | type) != "object" or ((.tmux.pane | word) | not)) | "\($l): tmux.pane must be a tmux target"),
        (select((.desk | type) == "object" and .desk.via == "mcp")
          | select((.desk.url | clean and test("^https://[^\\s]+$")) | not) | "\($l): desk.url must be the https URL of the %mcp server"),
        (select((.desk | type) == "object" and .desk.via == "mcp" and .desk.server != null)
          | select((.desk.server | clean and test("^[A-Za-z0-9_.-]+$")) | not) | "\($l): desk.server must be the name of an MCP server in ~/.claude.json")
      end;
  def dup(f; $what): [.[] | select(type == "object") | f | select(type == "string")]
    | group_by(.)[] | select(length > 1) | "\($what) \(.[0]) appears \(length) times";
  if type != "object" or (.machines | type) != "array" then "E\u001fno \"machines\" array"
  elif (.machines | length) == 0 then "E\u001fthe \"machines\" array is empty"
  else .machines as $m
    | [ ($m | to_entries[] | .key as $i | .value | errs($i)),
        ($m | dup(.name; "the name")), ($m | dup(.ship; "the ship")) ] as $e
    | if ($e | length) > 0 then "E\u001f" + $e[0]
      elif ([$m[] | select(.role == "controller" and .state != "retired")] | length) > 1 then "E\u001fmore than one controller that is not retired"
      elif ([$m[] | select(.desk.via == "mcp" and .state != "retired")] | length) > 1 then "E\u001fmore than one machine reached through an %mcp server (desk.via mcp) that is not retired"
      else $m[] | [ .name, .ship, .role, .state, .ssh, (.port // 22 | tostring), .pier, (.checkout // ""),
          (.home // ""), (if .harness then "1" else "" end), .desk.via,
          (if .desk.via == "dojo" then (.tmux.server | sub("^-L\\s+"; "")) else "" end),
          (if .desk.via == "dojo" then .tmux.pane else "" end),
          (.desk.url // ""), (.desk.server // .name) ] | join("\u001f")
      end
  end'

# fleet_load FILE: replace the tables with the registry in FILE, or die
# naming what is wrong with it. The file names ssh targets and paths that
# commands are run with, so one that anyone else can read is refused.
fleet_load() {
  local f=$1 mode out line name ship role state ssh port pier co home harness via tserver tpane url server
  [[ -f "$f" && -r "$f" ]] || die "fleet registry $f is not a readable file"
  mode=$(stat -Lc %a "$f")
  if ((8#$mode & 8#77)); then die "fleet registry $f is mode $mode, open to group or others; chmod 600 it"; fi
  out=$(jq -r "$FLEET_JQ" "$f" 2>/dev/null) || die "fleet registry $f is not valid JSON"
  [[ "$out" != E$'\x1f'* ]] || die "fleet registry $f: ${out#E$'\x1f'}"
  FLEET_ORDER=() SHIP_HOST=() SHIP_PORT=() SHIP_PIER=() SHIP_NAME=() SHIP_CHECKOUT=() SHIP_HARNESS=()
  SHIP_TMUX=() SHIP_ROLE=() SHIP_STATE=() SHIP_VIA=() SHIP_HOME=()
  while IFS=$'\x1f' read -r name ship role state ssh port pier co home harness via tserver tpane url server; do
    [[ -n "$name" ]] || continue
    FLEET_ORDER+=("$name")
    SHIP_HOST[$name]=$ssh SHIP_PORT[$name]=$port SHIP_PIER[$name]=$pier SHIP_NAME[$name]=$ship
    SHIP_ROLE[$name]=$role SHIP_STATE[$name]=$state SHIP_VIA[$name]=$via SHIP_HOME[$name]=${home:-$HOME}
    [[ -z "$co" ]] || SHIP_CHECKOUT[$name]=$co
    [[ -z "$harness" ]] || SHIP_HARNESS[$name]=1
    [[ $via != dojo ]] || SHIP_TMUX[$name]="$tserver $tpane"
    if [[ $via == mcp && $state != retired ]]; then
      MCP_SERVER=$server
      RICSUL_MCP_URL=${MCP_URL_ENV:-$url}
    fi
  done <<<"$out"
  FLEET_SOURCE=$f
}

# fleet_rehearsal: ~fus of the fleet set `reins`, a rehearsal target for
# deploy-desk.sh (a fake ship), whatever the registry holds; it is not a
# machine of the fleet, so no list names it. REINS_FUS_PIER and
# REINS_FUS_TMUX point it at a clone, such as ~/fleet/clones/fus-1/fus and
# =fleet-fus-1:fus.
fleet_rehearsal() {
  SHIP_HOST[fus]=local
  SHIP_PIER[fus]=${REINS_FUS_PIER:-$HOME/fleet/piers/fus}
  SHIP_NAME[fus]=~fus
  SHIP_TMUX[fus]="default ${REINS_FUS_TMUX:-=fleet:fus}"
  SHIP_ROLE[fus]=host SHIP_STATE[fus]=active SHIP_VIA[fus]=dojo SHIP_HOME[fus]=$HOME
}

# fleet_adhoc NAME SSH PORT [HOME [PIER [SHIP]]]: a host that is not in the
# registry (yet), in the tables only, so on_host, the dojo helpers and the
# ship_* reads work for it. It is not added to FLEET_ORDER: no list names
# it. add-machine.sh fills in HOME, PIER and SHIP as it learns them. Its
# dojo is where every comet's is: tmux -L gw-reins, target gw-reins.
fleet_adhoc() {
  local n=$1
  SHIP_HOST[$n]=$2 SHIP_PORT[$n]=$3 SHIP_HOME[$n]=${4:-} SHIP_PIER[$n]=${5:-} SHIP_NAME[$n]=${6:-}
  SHIP_TMUX[$n]="gw-reins gw-reins"
  SHIP_ROLE[$n]=host SHIP_STATE[$n]=active SHIP_VIA[$n]=dojo
}

# fleet_machines [--harness] [--role controller|host] [--state S,S...]
# [--all]: the machines' names, one a line, in the registry's order.
# Retired machines are left out unless --state or --all asks for them.
fleet_machines() {
  local harness='' role='' states=active,paused,draining s
  while (($#)); do
    case $1 in
      --harness) harness=1 ;;
      --role) role=${2:?--role needs a value}; shift ;;
      --state) states=${2:?--state needs a value}; shift ;;
      --all) states=${FLEET_STATES// /,} ;;
      *) die "fleet_machines: unknown option $1" ;;
    esac
    shift
  done
  for s in "${FLEET_ORDER[@]}"; do
    [[ ",$states," == *",${SHIP_STATE[$s]},"* ]] || continue
    [[ -z "$role" || "${SHIP_ROLE[$s]}" == "$role" ]] || continue
    [[ -z "$harness" || -n "${SHIP_HARNESS[$s]:-}" ]] || continue
    printf '%s\n' "$s"
  done
}
# the controller that is not retired (the registry allows one), or nothing
fleet_controller() { fleet_machines --role controller; }
# is_machine NAME: exit 0 when the registry has a machine of that name
is_machine() { [[ -n "${SHIP_STATE[$1]:-}" && $1 != fus ]]; }
# is_mcp SHIP: exit 0 when SHIP is reached through its %mcp server
is_mcp() { [[ "${SHIP_VIA[$1]:-dojo}" == mcp ]]; }

# fleet_registry_diff DEVICES-JSON: the registry's hosts against a
# controller's /x/devices JSON, one line for each difference:
#   unregistered SHIP        a device the controller watches, not in the registry
#   retired NAME SHIP        watched, but retired in the registry
#   unwatched NAME SHIP      a host of the registry the controller does not list
#   state NAME REG SHIP      the registry says REG, the controller's ship SHIP
#                            (active, paused or draining; state-17 desks on)
# Exit 1 when the JSON is not a device list.
fleet_registry_diff() {
  local ships s n found st
  ships=$(jq -er 'if (.devices | type) == "array" then [.devices[].ship | strings] | join(" ") else error("no devices") end' <<<"$1" 2>/dev/null) || return 1
  for s in $ships; do
    found=''
    for n in "${FLEET_ORDER[@]}"; do
      [[ "${SHIP_NAME[$n]}" == "$s" && "${SHIP_ROLE[$n]}" == host ]] || continue
      found=1
      if [[ "${SHIP_STATE[$n]}" == retired ]]; then printf 'retired %s %s\n' "$n" "$s"; continue; fi
      st=$(jq -r --arg s "$s" '[.devices[] | select(.ship == $s) | .state | strings][0] // empty' <<<"$1" 2>/dev/null || true)
      [[ -z "$st" || "$st" == "${SHIP_STATE[$n]}" ]] || printf 'state %s %s %s\n' "$n" "${SHIP_STATE[$n]}" "$st"
    done
    [[ -n "$found" ]] || printf 'unregistered %s\n' "$s"
  done
  for n in $(fleet_machines --role host); do
    [[ " $ships " == *" ${SHIP_NAME[$n]} "* ]] || printf 'unwatched %s %s\n' "$n" "${SHIP_NAME[$n]}"
  done
}

# the registry when there is one, else the built-in tables, said once (a
# script this one runs does not say it again). REINS_FLEET_SKIP leaves the
# built-in tables in place for a script that loads the registry itself.
if [[ -z "${REINS_FLEET_SKIP:-}" ]]; then
  if [[ -e "$FLEET_FILE" ]]; then fleet_load "$FLEET_FILE"
  elif [[ -z "${REINS_FLEET_NOTED:-}" ]]; then
    printf '%s: no fleet registry at %s: using the built-in machine tables (scripts/fleet-registry.sh init --write makes one)\n' "$ME" "$FLEET_FILE" >&2
    export REINS_FLEET_NOTED=1
  fi
fi
fleet_rehearsal

# on_host SHIP CMD...: run CMD on the machine that runs SHIP's pier
on_host() {
  local ship=$1; shift
  if [[ "${SHIP_HOST[$ship]}" == local ]]; then "$@"
  else ssh "${SSH_BASE[@]}" -p "${SHIP_PORT[$ship]}" "${SHIP_HOST[$ship]}" "$(printf '%q ' "$@")" 2>&1 | { grep -v -e '^X11 forwarding' -e 'git-completion.bash' || true; }
    return "${PIPESTATUS[0]}"
  fi
}
# on_host_in SHIP: run stdin-to-stdout CMD on SHIP's host without merging stderr
on_host_io() {
  local ship=$1; shift
  if [[ "${SHIP_HOST[$ship]}" == local ]]; then "$@"
  else ssh "${SSH_BASE[@]}" -p "${SHIP_PORT[$ship]}" "${SHIP_HOST[$ship]}" "$(printf '%q ' "$@")" 2>/dev/null
  fi
}
rsync_dest() { # SHIP PATH: a path on SHIP's host as rsync wants it
  if [[ "${SHIP_HOST[$1]}" == local ]]; then printf '%s' "$2"; else printf '%s:%s' "${SHIP_HOST[$1]}" "$2"; fi
}
rsync_ssh() { printf 'ssh %s -p %s' "${SSH_BASE[*]}" "${SHIP_PORT[$1]:-22}"; } # SHIP: rsync's -e for its host

# ---- reading a ship ------------------------------------------------------

# ted SHIP HOON: one line of strand hoon run as a khan thread over the
# pier's conn.sock (a ship with a dojo); prints the product line. The
# socket path is longer than a unix socket allows, so socat runs in .urb.
ted() {
  local ship=$1 pier=${SHIP_PIER[$1]}
  [[ -x "$VERE" ]] || die "no vere binary for jam framing (set VERE)"
  printf '%s\n' "[0 %fyrd [%base %khan-eval %noun [%ted-eval '=/  m  (strand ,vase)  $2']]]" |
    "$VERE" eval --jam -n 2>/dev/null |
    on_host_io "$ship" bash -c "cd $(printf '%q' "$pier/.urb") && exec socat -T 300 -,ignoreeof UNIX-CONNECT:conn.sock" |
    "$VERE" eval --cue -n 2>/dev/null | tail -1
}
# the %avow product of a ted call, or nothing when the thread failed
avow() { sed -n 's/^\[0 %avow 0 %noun \(.*\)\]$/\1/p'; }
# a printed cord back to its text
# a printed cord back to its text: the noun printer quotes a cord it can,
# else prints the atom in hex, or in decimal when it is small (like '[]')
uncord() {
  python3 -c '
import sys
s = sys.stdin.read().strip()
if s.startswith("0x") or s.isdigit():
    n = int(s[2:].replace(".", ""), 16) if s.startswith("0x") else int(s)
    sys.stdout.write(n.to_bytes((n.bit_length() + 7) // 8, "little").decode("utf-8", "replace"))
elif s.startswith("\x27") and s.endswith("\x27"):
    sys.stdout.write(s[1:-1].replace("\\\x27", "\x27").replace("\\\\", "\\"))
else:
    sys.stdout.write(s)
'
}

# ---- the controller (ricsul) through its %mcp server -------------------------

# ricsul_stage_cookie: stage the cookie header in a mode-600 temp file and
# register its shred. Call it once at top level, before the first ricsul
# read: every ricsul read runs in a command substitution or a pipeline, a
# subshell, so a cookie staged there would never be shredded.
RICSUL_COOKIE=''
ricsul_stage_cookie() {
  [[ -n "$RICSUL_COOKIE" ]] && return 0
  local f
  f=$(umask 077 && mktemp "${TMPDIR:-/tmp}/reins-ricsul.XXXXXX")
  cleanup_add "shred -u '$f' 2>/dev/null || command rm -f '$f'"
  # header line only; the value is never printed or put on argv
  jq -er --arg s "$MCP_SERVER" '.mcpServers[$s].headers.Cookie | select(type == "string" and length > 0) | "Cookie: " + .' \
    "$HOME/.claude.json" >"$f" 2>/dev/null || die "no ricsul cookie in ~/.claude.json (mcpServers.$MCP_SERVER.headers.Cookie)"
  chmod 600 "$f"
  RICSUL_COOKIE=$f
}
# mcp TOOL ARGS-JSON: the tool's structured result as JSON, or exit 1
mcp() {
  [[ -n "$RICSUL_COOKIE" && -s "$RICSUL_COOKIE" ]] ||
    die "no staged ricsul cookie: the script must call ricsul_stage_cookie at top level before reading ricsul"
  local body out
  body=$(jq -cn --arg n "$1" --argjson a "$2" '{jsonrpc:"2.0",id:1,method:"tools/call",params:{name:$n,arguments:$a}}')
  out=$(curl -sS -m "${MCP_TIMEOUT:-120}" -H @"$RICSUL_COOKIE" -H 'Content-Type: application/json' \
    -H 'Accept: application/json, text/event-stream' -d "$body" "$RICSUL_MCP_URL" 2>/dev/null |
    sed -n 's/^data: //p') || return 1
  [[ -n "$out" ]] || return 1
  jq -e '.result.isError == false' >/dev/null <<<"$out" || { jq -c '.error // .result' <<<"$out" >&2; return 1; }
  jq -c '.result.structuredContent' <<<"$out"
}
# ricsul_dojo LINE: the dojo's output for LINE (the echoed line removed)
ricsul_dojo() {
  local args
  args=$(jq -cn --arg c "$1" --argjson t "${2:-60}" '{command:$c, "timeout-seconds":$t}')
  mcp dojo/command "$args" | jq -r '."dojo-output"' | sed '1{/^> /d}'
}
ricsul_scry() { mcp mcp/scry-agent "$(jq -cn --arg p "$1" '{agent:"reins",path:$p}')" | jq -c '.result'; }

# ---- what a ship says, the same for every ship -----------------------------

ship_hash() { # the %reins desk's %cz hash as @uv, or nothing
  case ${SHIP_VIA[$1]:-dojo} in
    mcp) ricsul_dojo '.^(@uv %cz /=reins=)' | grep -oE '^0v[0-9a-v.]+' | head -1 ;;
    *) ted "$1" ';<  h=@uvI  bind:m  (scry @uvI /cz/reins)  (pure:m !>((scot %uv h)))' | avow | uncord ;;
  esac
}
ship_rev() { # the %reins desk's revision number
  case ${SHIP_VIA[$1]:-dojo} in
    mcp) ricsul_dojo 'ud:.^(cass:clay %cw /=reins=)' | grep -oE '^[0-9]+' | head -1 ;;
    *) ted "$1" ';<  c=cass:clay  bind:m  (scry cass:clay /cw/reins)  (pure:m !>(ud.c))' | avow ;;
  esac
}
ship_running() { # exit 0 when %reins runs
  case ${SHIP_VIA[$1]:-dojo} in
    mcp) ricsul_dojo '.^(? %gu /=reins=/$)' | grep -qx '%.y' ;;
    *) ted "$1" ';<  r=?  bind:m  (scry ? /gu/reins/$)  (pure:m !>(r))' | grep -q '%noun 0\]$' ;;
  esac
}
ship_state_version() { # the agent's state tag, through dbug's state scry
  case ${SHIP_VIA[$1]:-dojo} in
    mcp) ricsul_dojo ';;(@ud -:+:.^(* %gx /=reins=/dbug/state/noun))' | grep -oE '^[0-9]+' | head -1 ;;
    *) ted "$1" ';<  v=*  bind:m  (scry * /gx/reins/dbug/state/noun)  (pure:m !>(?@(v 0 ?@(+.v 0 -.+.v))))' | avow ;;
  esac
}
ship_json() { # PATH (such as /sessions/json): the agent's JSON there
  case ${SHIP_VIA[$1]:-dojo} in
    mcp) ricsul_scry "$2" ;;
    *) ted "$1" ";<  j=json  bind:m  (scry json /gx/reins$2)  (pure:m !>((en:json:html j)))" | avow | uncord ;;
  esac
}
# ship_file_sha SHIP RELPATH: sha256 of a committed .hoon file of %reins
# (RELPATH as in desk/, such as app/reins.hoon), as sha256sum prints it;
# shax is sha-256 with the digest read as a little-endian atom
ship_file_sha() {
  local p=${2%.hoon} out
  [[ "$2" == *.hoon ]] || return 1
  case ${SHIP_VIA[$1]:-dojo} in
    mcp) out=$(ricsul_dojo "\`@ux\`(shax .^(@ %cx /=reins=/$p/hoon))" | grep -oE '^0x[0-9a-f.]+' | head -1) ;;
    *) out=$(ted "$1" ";<  f=@  bind:m  (scry @ /cx/reins/$p/hoon)  (pure:m !>((scot %ux (shax f))))" | avow | uncord) ;;
  esac
  [[ "$out" == 0x* ]] || return 1
  python3 -c 'import sys; print(int(sys.argv[1][2:].replace(".", ""), 16).to_bytes(32, "little").hex())' "$out"
}
ship_sessions() { ship_json "$1" /sessions/json | jq -er 'if type == "array" then length else error end' 2>/dev/null; }

# ---- the source --------------------------------------------------------------

src_state_version() { # latest state-N in an app/reins.hoon (default desk/)
  grep -oE '^\+\$  state-[0-9]+' "${1:-$REPO/desk/app/reins.hoon}" | grep -oE '[0-9]+$' | sort -n | tail -1
}
proto_desk() { sed -nE 's/^\+\+  protocol  ([0-9]+).*/\1/p' "${1:-$REPO}/desk/lib/reins.hoon"; }
proto_harness() { sed -nE 's/^export const PROTOCOL = ([0-9]+);.*/\1/p' "${1:-$REPO}/harness/src/version.ts"; }
VERSION_KT=client/composeApp/src/commonMain/kotlin/io/nisfeb/reins/reins/Version.kt
proto_client() { sed -nE 's/^const val CLIENT_PROTOCOL = ([0-9]+)L?.*/\1/p' "${1:-$REPO}/$VERSION_KT"; }
version_name() { sed -nE 's/^reins\.versionName=(.*)$/\1/p' "${1:-$REPO}/client/gradle.properties"; }
version_code() { sed -nE 's/^reins\.versionCode=([0-9]+)$/\1/p' "${1:-$REPO}/client/gradle.properties"; }

# ---- the tmux dojo of a ship reached that way ---------------------------------

tmx() {
  local ship=$1 sock; shift
  sock=${SHIP_TMUX[$ship]%% *}
  if [[ "$sock" == default ]]; then on_host "$ship" tmux "$@"; else on_host "$ship" tmux -L "$sock" "$@"; fi
}
ptarget() { printf '%s' "${SHIP_TMUX[$1]#* }"; }
attach_hint() { # how a person reaches SHIP's dojo
  local sock=${SHIP_TMUX[$1]%% *}
  printf 'tmux %sattach -t %s' "$([[ $sock == default ]] || echo "-L $sock ")" "$(ptarget "$1")"
}
# pane_mark SHIP: the absolute line number the next output will start at
pane_mark() {
  local ship=$1 h lim y
  read -r h lim < <(tmx "$ship" display-message -p -t "$(ptarget "$ship")" '#{history_size} #{history_limit}')
  # near the limit lines fall off the top and numbers shift: start fresh
  if ((h > lim - 3000)); then tmx "$ship" clear-history -t "$(ptarget "$ship")"; h=0; fi
  y=$(tmx "$ship" display-message -p -t "$(ptarget "$ship")" '#{cursor_y}')
  echo $((h + y))
}
# pane_since SHIP MARK: every pane line from MARK on
pane_since() {
  local ship=$1 mark=$2 h
  h=$(tmx "$ship" display-message -p -t "$(ptarget "$ship")" '#{history_size}')
  tmx "$ship" capture-pane -p -J -t "$(ptarget "$ship")" -S $((mark - h)) -E -
}
# dojo_ready SHIP: exit 0 when the pane shows an empty dojo prompt
dojo_ready() {
  tmx "$1" capture-pane -p -t "$(ptarget "$1")" | grep -v '^\s*$' | tail -1 | grep -qE ':dojo> *$'
}
dojo_send() { # SHIP LINE
  tmx "$1" send-keys -t "$(ptarget "$1")" -l "$2"
  tmx "$1" send-keys -t "$(ptarget "$1")" Enter
}
# dojo_wait SHIP MARK OK-REGEX FAIL-REGEX SECONDS: wait for a line after MARK
# matching either; print it; exit 0 on OK, 1 on FAIL, 2 on timeout
dojo_wait() {
  local ship=$1 mark=$2 ok=$3 bad=$4 secs=$5 i out
  for ((i = 0; i < secs; i += 2)); do
    out=$(pane_since "$ship" "$mark")
    if grep -qE "$bad" <<<"$out"; then grep -E "$bad" <<<"$out" | head -5; return 1; fi
    if grep -qE "$ok" <<<"$out"; then grep -E "$ok" <<<"$out" | head -3; return 0; fi
    sleep 2
  done
  return 2
}

# ---- backing a ship's state up before a write ----------------------------------

# what a dojo prints when a commit, a reload or a line typed there failed
FAIL_RE='gall: failed|/sys/vane/clay/hoon:<|reins-state-migration-failed|dojo: hoon expression failed|nest-fail|mint-(nice|vain|lost)|-find\.|syntax error|bail: |crud|clay: .*(fail|error)|%reins.*(crash|error)|ford: '

# state_backup SHIP: the agent's whole state (/x/export) jammed by SHIP's
# dojo and copied off the ship to ~/reins-bak/SHIP/STAMP-TAG.jam on this
# machine, mode 600; the ship keeps no copy. The caller sets $stamp and
# $tag. deploy-desk.sh takes one before a deploy, add-machine.sh before it
# writes to the controller.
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
        pane_since "$ship" "$mark" | tail -8 | sed 's/^/     /'; die "$ship: the export failed in the dojo; nothing was written to it"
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
  ((size > 0)) || die "$ship: no state backup appeared at $put; nothing was written to it"
  mkdir -p "$(dirname "$out")"; chmod 700 "$HOME/reins-bak" "$(dirname "$out")"
  (umask 077; on_host_io "$ship" cat "$put" >"$out")
  [[ "$(stat -c %s "$out")" == "$size" ]] || die "$ship: the copy $out is not $size bytes"
  say "     state backup: $out ($size bytes)"
  # the ship's copy holds every session log at the default umask: the
  # off-ship copy is the backup, so the ship keeps none
  on_host "$ship" command rm -f "$put" || warn "$ship: could not delete $put; delete it by hand"
  ! on_host "$ship" test -e "$put" || warn "$ship: $put is still there; delete it by hand"
}

# ---- the release review (release.sh's first step) ----------------------------

# what the reviewer may do: read, and look at git; nothing that writes
REVIEW_TOOLS='Read,Grep,Glob,Bash(git diff:*),Bash(git log:*),Bash(git show:*)'
review_dir() { printf '%s' "$HOME/reins-release"; }

# review_cli: the Claude CLI bundled with the harness, this checkout's or,
# when a worktree has no node_modules, the live checkout's
review_cli() {
  local d b
  for d in "$REPO" "$LIVE"; do
    for b in "$d"/harness/node_modules/@anthropic-ai/claude-agent-sdk-*/claude; do
      [[ -f "$b" && -x "$b" ]] && { printf '%s' "$b"; return 0; }
    done
  done
  return 1
}

review_prompt() { # BASE: the reviewer's prompt for BASE..HEAD
  local base=$1
  cat <<PROMPT
You are reviewing a release of reins before it ships. The repository is the
current directory. Review everything that changed in the range $base..HEAD:
the desk (Hoon, desk/), the harness (TypeScript, harness/) and the client
(Kotlin, client/). You can read files and run git diff, git log and git show.
You cannot change anything, and must not try.

This is a correctness review. Style, naming and missing comments are not
findings. Read the diff, then read enough of the code around each change to
judge it. Pay special attention to:
- races, and the restart and update paths (a harness restart or self-update
  midway, a ship restart, an agent upgrade, two things at once)
- anything that deletes files or runs a destructive command
- contract changes between the components: wire shapes, meta fields, marks,
  protocol numbers, and whether every side changed together
- migrations of saved state, and what an old state or an old peer does
- secrets handling: tokens, cookies, keys, +codes, what is logged or sent

The commits:
$(git -C "$REPO" log --oneline --no-decorate "$base..HEAD" | head -200)

The files:
$(git -C "$REPO" diff --stat=120 "$base" HEAD | tail -200)

Severity: "blocker" is a defect that loses data, breaks an update or a
restart, leaks a secret or breaks a peer on another version, and that must
not ship. "major" is a real bug with a narrower reach. "minor" is anything
else worth fixing. Report only what you can name a concrete scenario for.
The verdict is "block" when any finding is a blocker, else "pass".

End your answer with one JSON object, and nothing after it, in exactly this
shape (findings may be empty; line is a number in the new file, or 0):
{"verdict":"pass"|"block","findings":[{"severity":"blocker"|"major"|"minor","file":"path/from/repo/root","line":N,"summary":"one sentence","scenario":"the steps that go wrong"}]}
PROMPT
}

# review_ask BASE: the prompt to the reviewer on stdin, its raw output on
# stdout. REINS_REVIEW_CMD, a shell command line, stands in for the bundled
# CLI (check-ops.sh's fake reviewer). Exit 124 is a timeout.
review_ask() {
  local base=$1 secs=${REINS_REVIEW_TIMEOUT:-1200} cli
  if [[ -n "${REINS_REVIEW_CMD:-}" ]]; then
    review_prompt "$base" | (cd "$REPO" && timeout -k 5 "$secs" bash -c "$REINS_REVIEW_CMD")
    return
  fi
  cli=$(review_cli) || return 127
  # --tools is what exists, --allowedTools what runs unasked, and with
  # dontAsk and no one to prompt everything else is denied; --safe-mode
  # keeps hooks, plugins, MCP servers and CLAUDE.md out of the review
  review_prompt "$base" | (cd "$REPO" && timeout -k 10 "$secs" "$cli" -p --output-format json \
    --safe-mode --strict-mcp-config --no-session-persistence \
    --tools 'Read,Grep,Glob,Bash' --allowedTools "$REVIEW_TOOLS" \
    --permission-mode dontAsk --permission-prompts none \
    ${REINS_REVIEW_MODEL:+--model "$REINS_REVIEW_MODEL"})
}

# review_parse: the CLI's JSON output on stdin to {"verdict","findings"} on
# stdout, or exit 1. The model's text is in .result and may carry prose or
# a code fence around the JSON, so this takes the last JSON object in it
# that has a verdict.
review_parse() {
  jq -ces '
    def norm:
      select(type == "object" and (.verdict | type) == "string")
      | .verdict |= ascii_downcase
      | select(.verdict == "pass" or .verdict == "block")
      | .findings = [(.findings // [])[] | select(type == "object") | {
          severity: ((.severity // "") | tostring | ascii_downcase),
          file: ((.file // "") | tostring),
          line: ((.line // 0) | if type == "number" then floor else (tonumber? // 0) end),
          summary: ((.summary // "") | tostring),
          scenario: ((.scenario // "") | tostring)}]
      | select(all(.findings[]; .severity == "blocker" or .severity == "major" or .severity == "minor"))
      | {verdict, findings};
    def last_object:
      . as $t | (explode | to_entries) as $c
      | [$c[] | select(.value == 123) | .key] as $opens
      | [$c[] | select(.value == 125) | .key] as $closes
      | first(($closes | reverse)[] as $e | $opens[] as $s | select($s < $e)
          | ($t[$s:$e + 1] | try fromjson catch empty) | norm);
    (if length == 1 then .[0] else . end)
    | (if type == "array" then last(.[] | select(type == "object" and .type == "result")) else . end)
    | select(type == "object" and .is_error != true and (.result | type) == "string")
    | .result | last_object' 2>/dev/null
}

review_counts() { # RECORD: "N findings (B blocker, M major, m minor)"
  jq -r '.findings as $f | def n(s): [$f[] | select(.severity == s)] | length;
    "\($f | length) finding\(if ($f | length) == 1 then "" else "s" end) (\(n("blocker")) blocker, \(n("major")) major, \(n("minor")) minor)"' "$1"
}
review_blocks() { jq -e '.verdict == "block" or any(.findings[]; .severity == "blocker")' "$1" >/dev/null; }

review_markdown() { # RECORD: the findings as markdown
  jq -r --arg counts "$(review_counts "$1")" '
    def where: if .file == "" then "(no file)" elif .line > 0 then "\(.file):\(.line)" else .file end;
    def section(s; title): [.findings[] | select(.severity == s)] as $f
      | if ($f | length) == 0 then empty else "## \(title)\n",
          ($f[] | "### `\(where)`: \(.summary)\n\n\(if .scenario == "" then "(no scenario given)" else .scenario end)\n") end;
    "# Review of reins \(.tag)\n",
    "Range `\(.base)..\(.head[0:7])`, reviewed \(.at) by \(.reviewer).\n",
    "Verdict: **\(.verdict)**. \($counts).\n",
    (if .accepted then "Accepted with `--accept-review`: \(.accepted)\n" else empty end),
    section("blocker"; "Blockers"), section("major"; "Major"), section("minor"; "Minor")' "$1"
}

# review_line TAG: the release notes line of TAG's review record, or nothing
review_line() {
  local rec; rec=$(review_dir)/$1-review.json
  [[ -s "$rec" ]] || return 0
  if jq -e '.skipped == true' "$rec" >/dev/null; then say "Reviewed: no, the release review was skipped (--skip-review)."; return 0; fi
  # shellcheck disable=SC2088
  say "Reviewed: $(review_counts "$rec"); see ~/reins-release/$1-review.md$(jq -r 'if .accepted then "; blocking verdict accepted: \(.accepted)" else "" end' "$rec")"
}

# review_fits RECORD TAG BASE: exit 0 when RECORD is a review of this range:
# of BASE to HEAD, or to HEAD's parent when HEAD is TAG's release commit
review_fits() {
  local h
  [[ -s "$1" ]] || return 1
  jq -e --arg b "$3" '.skipped != true and .base == $b' "$1" >/dev/null || return 1
  h=$(jq -r '.head' "$1")
  [[ "$h" == "$(git -C "$REPO" rev-parse HEAD)" ]] && return 0
  [[ "$(git -C "$REPO" log -1 --format=%s)" == "release: reins $2" && "$h" == "$(git -C "$REPO" rev-parse HEAD~1)" ]]
}

# release_review TAG BASE SKIP ACCEPT: review BASE..HEAD with a fresh Claude
# session and die when it blocks the release. SKIP nonempty is --skip-review
# and ACCEPT is --accept-review's reason. The record goes to
# ~/reins-release/TAG-review.json and the findings to TAG-review.md; a record
# of this same range is used again instead of a second review. Sets
# REVIEW_STATUS for the summary.
release_review() {
  local tag=$1 base=$2 skip=$3 accept=$4 dir rec md raw rc=0 out head stamp
  dir=$(review_dir) rec=$dir/$tag-review.json md=$dir/$tag-review.md raw=$dir/$tag-review.raw
  head=$(git -C "$REPO" rev-parse HEAD)
  REVIEW_STATUS=''
  if [[ -n "$skip" ]]; then
    say "  !!!!!!!! --skip-review: NOBODY REVIEWED THE DIFF OF THIS RELEASE !!!!!!!!"
    if [[ -z "$DRY" ]] && ! review_fits "$rec" "$tag" "$base"; then
      mkdir -p "$dir"
      jq -n --arg tag "$tag" --arg base "$base" --arg head "$head" '{tag: $tag, base: $base, head: $head, skipped: true}' >"$rec"
    fi
    REVIEW_STATUS="SKIPPED (--skip-review)"
    return 0
  fi
  if review_fits "$rec" "$tag" "$base"; then
    say "  already reviewed $base..$(jq -r '.head[0:7]' "$rec") (delete $rec to review it again)"
  elif [[ -n "$DRY" ]]; then
    [[ -n "${REINS_REVIEW_CMD:-}" ]] || review_cli >/dev/null || die "no bundled Claude CLI (harness/node_modules/@anthropic-ai/claude-agent-sdk-*/claude) in $REPO or $LIVE; npm ci in harness/"
    say "  [dry-run] would have a fresh Claude session (${REINS_REVIEW_CMD:-$(review_cli)}, model ${REINS_REVIEW_MODEL:-default}, read-only: $REVIEW_TOOLS) review $base..${head:0:7}: $(git -C "$REPO" rev-list --count "$base..HEAD") commits, $(git -C "$REPO" diff --name-only "$base" HEAD | wc -l) files"
    say "  [dry-run] would write $md and stop on a block verdict or a blocker${accept:+ (accepted: $accept)}"
    REVIEW_STATUS="would review $base..${head:0:7}"
    return 0
  else
    [[ -n "${REINS_REVIEW_CMD:-}" ]] || review_cli >/dev/null || die "no bundled Claude CLI (harness/node_modules/@anthropic-ai/claude-agent-sdk-*/claude) in $REPO or $LIVE; npm ci in harness/, or (knowingly) rerun with --skip-review"
    mkdir -p "$dir"
    say "  -> a fresh Claude session reviews $base..${head:0:7} (read-only, up to $(((${REINS_REVIEW_TIMEOUT:-1200} + 59) / 60)) min)"
    out=$(review_ask "$base" 2>"$raw.err") || rc=$?
    printf '%s\n' "$out" >"$raw"
    if ((rc == 124 || rc == 137)); then
      die "the review could not run: the reviewer timed out after ${REINS_REVIEW_TIMEOUT:-1200}s; rerun, or (knowingly) rerun with --skip-review"
    elif ((rc)); then
      die "the review could not run: the reviewer exited $rc ($(sed -n 1p "$raw.err" | cut -c1-200); output in $raw); rerun, or (knowingly) rerun with --skip-review"
    fi
    out=$(review_parse <"$raw") ||
      die "the review could not run: no verdict JSON in the reviewer's answer (kept in $raw); rerun, or (knowingly) rerun with --skip-review"
    stamp=$(date -u +%Y-%m-%dT%H:%MZ)
    jq --arg tag "$tag" --arg base "$base" --arg head "$head" --arg at "$stamp" \
      --arg reviewer "$(jq -rs '(if length == 1 then .[0] else . end) | (if type == "array" then last else . end) | (.modelUsage // {} | keys | join(", ")) as $m | if $m == "" then "the reviewer" else $m end' "$raw" 2>/dev/null || echo "the reviewer")" \
      '{tag: $tag, base: $base, head: $head, at: $at, reviewer: $reviewer, accepted: null} + .' <<<"$out" >"$rec.new"
    command mv "$rec.new" "$rec"
    review_markdown "$rec" >"$md"
    command rm -f "$raw" "$raw.err"
  fi
  say "  review: $(jq -r '.verdict' "$rec"), $(review_counts "$rec"); $md"
  jq -r '.findings[] | select(.severity != "minor")
    | "    \(.severity) \(if .file == "" then "(no file)" elif .line > 0 then "\(.file):\(.line)" else .file end): \(.summary)"' "$rec"
  if review_blocks "$rec"; then
    if [[ -n "$accept" && -z "$DRY" ]]; then
      jq --arg a "$accept" '.accepted = $a' "$rec" >"$rec.new" && command mv "$rec.new" "$rec"
      review_markdown "$rec" >"$md"
    fi
    [[ -n "$accept" ]] || accept=$(jq -r '.accepted // ""' "$rec")
    [[ -n "$accept" ]] || die "the review blocks this release (see $md); fix what it found, or pass --accept-review \"reason\""
    say "  !!!!!!!! --accept-review: RELEASING OVER A BLOCKING REVIEW: $accept !!!!!!!!"
    REVIEW_STATUS="BLOCKED, accepted: $accept"
  else
    [[ -z "$accept" ]] || say "  --accept-review was not needed: the review does not block"
    REVIEW_STATUS="passed, $(review_counts "$rec")"
  fi
}

# REINS_OPS_FAKES: a file sourced last, so check-ops.sh can stand fakes in
# for the reads and writes of a ship (ted, ship_*, the dojo helpers)
if [[ -n "${REINS_OPS_FAKES:-}" ]]; then source "$REINS_OPS_FAKES"; fi
