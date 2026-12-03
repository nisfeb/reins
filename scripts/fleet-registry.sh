#!/usr/bin/env bash
# fleet-registry.sh: make, show, check and edit the fleet registry, the
# file the ops scripts read their machines from (scripts/lib/ops.sh). It
# edits that one local file and nothing else: no ship, no other machine.
#
#   scripts/fleet-registry.sh init [--write [--force]]
#   scripts/fleet-registry.sh show
#   scripts/fleet-registry.sh check
#   scripts/fleet-registry.sh add NAME --ship ~SHIP --ssh TARGET --pier PATH
#                             [--port N] [--home PATH] [--checkout PATH]
#                             [--no-harness] [--role host|controller]
#                             [--state STATE] [--tmux-server NAME]
#                             [--tmux-pane TARGET] [--via dojo|mcp]
#                             [--mcp-url URL] [--mcp-server NAME]
#   scripts/fleet-registry.sh remove NAME
#   scripts/fleet-registry.sh set-state NAME active|paused|draining|retired
#
# The registry is ${REINS_FLEET:-~/.config/reins/fleet.json}, mode 600. A
# registry that group or others can read is refused by every script.
#
#   init       the registry for the fleet of ops.sh's built-in tables, on
#              stdout; --write puts it at the registry's path, mode 600,
#              and refuses to replace a file that is there without --force
#   show       a table of the machines (the built-in ones when there is
#              no registry)
#   check      validate the registry; exit 1 when it is wrong or absent
#   add        add a machine. --ssh is local, user@host or a host alias;
#              --port (default 22) and --home (the home directory there)
#              are needed unless --ssh is local. A machine with --checkout
#              runs a harness unless --no-harness. --tmux-server (default
#              gw-reins; `default` for the default server) and --tmux-pane
#              (default gw-reins) name its dojo; --via mcp with --mcp-url
#              is a ship reached through its %mcp server instead.
#   remove     take a machine out
#   set-state  retired machines are skipped by every script; paused and
#              draining ones are still checked and deployed
# An edit is checked whole before it replaces the file (a temp file in the
# same directory, then a rename), so a refused edit changes nothing.
set -euo pipefail
REINS_FLEET_SKIP=1 source "$(dirname "$0")/lib/ops.sh"

# machine_json NAME: NAME's registry entry, from the tables
machine_json() {
  local n=$1 t=${SHIP_TMUX[$1]:-}
  jq -n --arg name "$n" --arg ship "${SHIP_NAME[$n]}" --arg role "${SHIP_ROLE[$n]}" --arg state "${SHIP_STATE[$n]}" \
    --arg ssh "${SHIP_HOST[$n]}" --argjson port "${SHIP_PORT[$n]}" --arg pier "${SHIP_PIER[$n]}" \
    --arg co "${SHIP_CHECKOUT[$n]:-}" --arg home "${SHIP_HOME[$n]}" --arg harness "${SHIP_HARNESS[$n]:-}" \
    --arg via "${SHIP_VIA[$n]}" --arg ts "${t%% *}" --arg tp "${t#* }" --arg url "$RICSUL_MCP_URL" --arg server "$MCP_SERVER" '
    {name: $name, ship: $ship, role: $role, state: $state, ssh: $ssh, port: $port, pier: $pier,
     checkout: (if $co == "" then null else $co end), home: $home, harness: ($harness != ""),
     tmux: (if $via == "dojo" then {server: $ts, pane: $tp} else null end),
     desk: (if $via == "mcp" then {via: $via, url: $url, server: $server} else {via: $via} end)}'
}
tables_json() { # the registry for the tables as they are
  local n
  for n in "${FLEET_ORDER[@]}"; do machine_json "$n"; done | jq -s '{machines: .}'
}

# put_registry JSON: JSON becomes the registry, once it passes the checks.
# Call it at top level, not in a pipeline, so the temp file is cleaned up.
put_registry() {
  local dir tmp err
  dir=$(dirname "$FLEET_FILE")
  mkdir -p "$dir"
  tmp=$(umask 077 && mktemp "$dir/.fleet.json.XXXXXX")
  cleanup_add "command rm -f '$tmp'"
  printf '%s\n' "$1" >"$tmp"
  chmod 600 "$tmp"
  err=$( (fleet_load "$tmp") 2>&1) || { err=${err#"$ME: "}; die "not written: ${err//$tmp/$FLEET_FILE}"; }
  command mv -f "$tmp" "$FLEET_FILE"
}
# the registry as it is, checked, or die: an edit starts from a good file
need_registry() {
  [[ -e "$FLEET_FILE" ]] || die "no fleet registry at $FLEET_FILE (scripts/fleet-registry.sh init --write makes one)"
  fleet_load "$FLEET_FILE"
}
has_machine() { jq -e --arg n "$1" 'any(.machines[]; .name == $n)' "$FLEET_FILE" >/dev/null; }

cmd=${1:-}
(($#)) && shift
case $cmd in
  init)
    write='' force=''
    for a in "$@"; do
      case $a in
        --write) write=1 ;;
        --force) force=1 ;;
        *) die "init: unknown option $a" ;;
      esac
    done
    if [[ -z "$write" ]]; then tables_json; exit 0; fi
    [[ ! -e "$FLEET_FILE" || -n "$force" ]] || die "$FLEET_FILE exists; --force replaces it"
    put_registry "$(tables_json)"
    say "wrote $FLEET_FILE (mode 600): ${FLEET_ORDER[*]}"
    ;;
  show)
    (($# == 0)) || die "show takes no argument"
    if [[ -e "$FLEET_FILE" ]]; then fleet_load "$FLEET_FILE"; fi
    say "fleet registry: $FLEET_SOURCE$([[ -e "$FLEET_FILE" ]] || echo " (no file at $FLEET_FILE)")"
    {
      printf 'NAME\tROLE\tSTATE\tSSH\tPORT\tHARNESS\tDESK\tSHIP\n'
      for n in "${FLEET_ORDER[@]}"; do
        printf '%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\n' "$n" "${SHIP_ROLE[$n]}" "${SHIP_STATE[$n]}" "${SHIP_HOST[$n]}" \
          "$([[ "${SHIP_HOST[$n]}" == local ]] && echo - || echo "${SHIP_PORT[$n]}")" \
          "$([[ -n "${SHIP_HARNESS[$n]:-}" ]] && echo yes || echo no)" \
          "$(is_mcp "$n" && echo mcp || echo "dojo, $(attach_hint "$n")")" "${SHIP_NAME[$n]}"
      done
    } | column -t -s $'\t'
    for n in "${FLEET_ORDER[@]}"; do
      say "$n: pier ${SHIP_PIER[$n]}, checkout ${SHIP_CHECKOUT[$n]:-none}"
    done
    ;;
  check)
    (($# == 0)) || die "check takes no argument"
    need_registry
    say "ok: $FLEET_FILE, ${#FLEET_ORDER[@]} machines (${FLEET_ORDER[*]})"
    ;;
  add)
    name=${1:-}
    [[ -n "$name" && "$name" != -* ]] || die "add: name the machine first (see --help)"
    shift
    ship='' ssh='' port='' pier='' co='' home='' role=host state=active via=dojo harness=1 ts=gw-reins tp=gw-reins url='' server=''
    while (($#)); do
      case $1 in
        --ship) ship=${2:?--ship needs a value}; shift ;;
        --ssh) ssh=${2:?--ssh needs a value}; shift ;;
        --port) port=${2:?--port needs a value}; shift ;;
        --pier) pier=${2:?--pier needs a value}; shift ;;
        --checkout) co=${2:?--checkout needs a value}; shift ;;
        --home) home=${2:?--home needs a value}; shift ;;
        --role) role=${2:?--role needs a value}; shift ;;
        --state) state=${2:?--state needs a value}; shift ;;
        --via) via=${2:?--via needs a value}; shift ;;
        --tmux-server) ts=${2:?--tmux-server needs a value}; shift ;;
        --tmux-pane) tp=${2:?--tmux-pane needs a value}; shift ;;
        --mcp-url) url=${2:?--mcp-url needs a value}; shift ;;
        --mcp-server) server=${2:?--mcp-server needs a value}; shift ;;
        --no-harness) harness='' ;;
        *) die "add: unknown option $1 (see --help)" ;;
      esac
      shift
    done
    [[ -n "$ship" && -n "$ssh" && -n "$pier" ]] || die "add: --ship, --ssh and --pier are required"
    [[ -z "$port" || "$port" =~ ^[0-9]+$ ]] || die "add: --port must be a number"
    [[ -n "$port" || "$ssh" == local ]] || port=22
    [[ -n "$co" ]] || harness=''
    need_registry
    ! has_machine "$name" || die "add: $FLEET_FILE already has a machine named $name"
    entry=$(jq -n --arg name "$name" --arg ship "$ship" --arg role "$role" --arg state "$state" --arg ssh "$ssh" \
      --arg port "$port" --arg pier "$pier" --arg co "$co" --arg home "$home" --arg harness "$harness" \
      --arg via "$via" --arg ts "$ts" --arg tp "$tp" --arg url "$url" --arg server "$server" '
      def opt: if . == "" then null else . end;
      {name: $name, ship: $ship, role: $role, state: $state, ssh: $ssh, port: ($port | opt | if . then tonumber else . end),
       pier: $pier, checkout: ($co | opt), home: ($home | opt), harness: ($harness != ""),
       tmux: (if $via == "dojo" then {server: $ts, pane: $tp} else null end),
       desk: ({via: $via} + (if $via == "mcp" then {url: $url} + (if $server == "" then {} else {server: $server} end) else {} end))}')
    put_registry "$(jq --argjson m "$entry" '.machines += [$m]' "$FLEET_FILE")"
    say "added $name ($ship) to $FLEET_FILE"
    ;;
  remove)
    (($# == 1)) || die "remove: name one machine"
    need_registry
    has_machine "$1" || die "remove: $FLEET_FILE has no machine named $1"
    put_registry "$(jq --arg n "$1" '.machines |= map(select(.name != $n))' "$FLEET_FILE")"
    say "removed $1 from $FLEET_FILE"
    ;;
  set-state)
    (($# == 2)) || die "set-state: name a machine and a state ($FLEET_STATES)"
    need_registry
    has_machine "$1" || die "set-state: $FLEET_FILE has no machine named $1"
    put_registry "$(jq --arg n "$1" --arg s "$2" '(.machines[] | select(.name == $n) | .state) = $s' "$FLEET_FILE")"
    say "$1 is now $2 in $FLEET_FILE"
    ;;
  -h | --help | help) sed -n '2,/^set -euo/{/^#/p}' "$0" ;;
  *) die "usage: fleet-registry.sh init|show|check|add|remove|set-state (see --help)" ;;
esac
