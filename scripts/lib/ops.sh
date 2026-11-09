# shellcheck shell=bash
# ops.sh: helpers shared by release.sh, deploy-desk.sh, fleet-state.sh and
# check-all.sh. Source it after `set -euo pipefail`; it sets REPO to the
# checkout it lives in and never changes directory itself.
#
# The real ships (RELEASING.md, "Deploying the desk"):
#   foundation  comet ~lodnyd on this machine, dojo in tmux -L gw-reins
#   beast       comet ~talreg on beast (ssh -p 4141 beast), same tmux
#   ricsul      ~ricsul-bilwyt on asimov, committed and read through its
#               %mcp server (the cookie is staged mode 600 and shredded)
# Reads (scries) on foundation and beast go over the pier's conn.sock as a
# khan thread; writes to a dojo are typed into its tmux pane.

REPO=$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)
LIVE=${REINS_LIVE:-$HOME/software/personal/reins}
DRY=${DRY:-}
SSH_OPTS=(-x -o BatchMode=yes -o ConnectTimeout=15 -p 4141)
VERE=${VERE:-$(find "$HOME"/software -maxdepth 1 -name 'vere-*-linux-x86_64' 2>/dev/null | sort -V | tail -1)}

declare -A SHIP_HOST=(
  [foundation]=local
  [beast]=beast
  [ricsul]=sneagan@45.33.75.69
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
# the dojo's tmux server (-L name, or default) and pane target
declare -A SHIP_TMUX=(
  [foundation]="gw-reins gw-reins"
  [beast]="gw-reins gw-reins"
)
# ~fus of the fleet set `reins`: a rehearsal target for deploy-desk.sh
# (a fake ship). REINS_FUS_PIER and REINS_FUS_TMUX point it at a clone,
# such as ~/fleet/clones/fus-1/fus and =fleet-fus-1:fus.
SHIP_HOST[fus]=local
SHIP_PIER[fus]=${REINS_FUS_PIER:-$HOME/fleet/piers/fus}
SHIP_NAME[fus]=~fus
SHIP_TMUX[fus]="default ${REINS_FUS_TMUX:-=fleet:fus}"
RICSUL_MCP_URL=${RICSUL_MCP_URL:-https://urbit.sneagan.com/mcp}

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

# on_host SHIP CMD...: run CMD on the machine that runs SHIP's pier
on_host() {
  local ship=$1; shift
  if [[ "${SHIP_HOST[$ship]}" == local ]]; then "$@"
  else ssh "${SSH_OPTS[@]}" "${SHIP_HOST[$ship]}" "$(printf '%q ' "$@")" 2>&1 | { grep -v -e '^X11 forwarding' -e 'git-completion.bash' || true; }
    return "${PIPESTATUS[0]}"
  fi
}
# on_host_in SHIP: run stdin-to-stdout CMD on SHIP's host without merging stderr
on_host_io() {
  local ship=$1; shift
  if [[ "${SHIP_HOST[$ship]}" == local ]]; then "$@"
  else ssh "${SSH_OPTS[@]}" "${SHIP_HOST[$ship]}" "$(printf '%q ' "$@")" 2>/dev/null
  fi
}
rsync_dest() { # SHIP PATH: a path on SHIP's host as rsync wants it
  if [[ "${SHIP_HOST[$1]}" == local ]]; then printf '%s' "$2"; else printf '%s:%s' "${SHIP_HOST[$1]}" "$2"; fi
}
rsync_ssh() { printf 'ssh %s' "${SSH_OPTS[*]}"; }

# ---- reading a ship ------------------------------------------------------

# ted SHIP HOON: one line of strand hoon run as a khan thread over the
# pier's conn.sock (foundation and beast); prints the product line. The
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

# ---- ricsul through its %mcp server ---------------------------------------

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
  jq -er '.mcpServers.ricsul.headers.Cookie | select(type == "string" and length > 0) | "Cookie: " + .' \
    "$HOME/.claude.json" >"$f" 2>/dev/null || die "no ricsul cookie in ~/.claude.json (mcpServers.ricsul.headers.Cookie)"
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
  case $1 in
    ricsul) ricsul_dojo '.^(@uv %cz /=reins=)' | grep -oE '^0v[0-9a-v.]+' | head -1 ;;
    *) ted "$1" ';<  h=@uvI  bind:m  (scry @uvI /cz/reins)  (pure:m !>((scot %uv h)))' | avow | uncord ;;
  esac
}
ship_rev() { # the %reins desk's revision number
  case $1 in
    ricsul) ricsul_dojo 'ud:.^(cass:clay %cw /=reins=)' | grep -oE '^[0-9]+' | head -1 ;;
    *) ted "$1" ';<  c=cass:clay  bind:m  (scry cass:clay /cw/reins)  (pure:m !>(ud.c))' | avow ;;
  esac
}
ship_running() { # exit 0 when %reins runs
  case $1 in
    ricsul) ricsul_dojo '.^(? %gu /=reins=/$)' | grep -qx '%.y' ;;
    *) ted "$1" ';<  r=?  bind:m  (scry ? /gu/reins/$)  (pure:m !>(r))' | grep -q '%noun 0\]$' ;;
  esac
}
ship_state_version() { # the agent's state tag, through dbug's state scry
  case $1 in
    ricsul) ricsul_dojo ';;(@ud -:+:.^(* %gx /=reins=/dbug/state/noun))' | grep -oE '^[0-9]+' | head -1 ;;
    *) ted "$1" ';<  v=*  bind:m  (scry * /gx/reins/dbug/state/noun)  (pure:m !>(?@(v 0 ?@(+.v 0 -.+.v))))' | avow ;;
  esac
}
ship_json() { # PATH (such as /sessions/json): the agent's JSON there
  case $1 in
    ricsul) ricsul_scry "$2" ;;
    *) ted "$1" ";<  j=json  bind:m  (scry json /gx/reins$2)  (pure:m !>((en:json:html j)))" | avow | uncord ;;
  esac
}
# ship_file_sha SHIP RELPATH: sha256 of a committed .hoon file of %reins
# (RELPATH as in desk/, such as app/reins.hoon), as sha256sum prints it;
# shax is sha-256 with the digest read as a little-endian atom
ship_file_sha() {
  local p=${2%.hoon} out
  [[ "$2" == *.hoon ]] || return 1
  case $1 in
    ricsul) out=$(ricsul_dojo "\`@ux\`(shax .^(@ %cx /=reins=/$p/hoon))" | grep -oE '^0x[0-9a-f.]+' | head -1) ;;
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

# ---- tmux dojo on foundation and beast ----------------------------------------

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
