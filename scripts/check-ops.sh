#!/usr/bin/env bash
# check-ops.sh: offline checks of scripts/lib/ops.sh. Touches no ship and
# no real cookie: it runs with a fake HOME and an MCP URL nothing answers.
#
#   scripts/check-ops.sh
#
# Checks that the ricsul cookie is staged once at top level and shredded on
# exit even though every ricsul read runs in a subshell, and that a read
# with no staged cookie dies with a clear message instead of staging one
# (a cookie staged in a subshell is never shredded).
#
# Checks release.sh's review step (release_review) with a fake reviewer in
# REINS_REVIEW_CMD: a pass, a block, --accept-review, an answer without the
# JSON, a reviewer that fails or times out, --skip-review and --dry-run.
#
# Checks the fleet registry (ops.sh's fleet_load and scripts/
# fleet-registry.sh) with registries in temp files named by REINS_FLEET:
# the fallback to the built-in tables, the load into the tables, every
# validation failure, the mode check, init, add, remove and set-state, and
# that retired machines are left out of what the scripts iterate.
#
# Checks add-machine.sh and remove-machine.sh against a fake machine: an
# `ssh` on PATH that runs the command here under a fake home directory,
# fake systemctl, loginctl, tmux, node, npm and curl beside it, and
# REINS_OPS_FAKES standing in for every read and write of a ship. Argument
# rules, what check refuses, each step run and then found done, the dry
# run, the stop before the controller, the resume command of a failed
# step, and remove-machine's flags.
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
work=$(mktemp -d "${TMPDIR:-/tmp}/reins-check-ops.XXXXXX")
trap 'command rm -rf "$work"' EXIT
mkdir -p "$work/home" "$work/tmp"
printf '{"mcpServers":{"ricsul":{"headers":{"Cookie":"urbauth-~zod=fake"}}}}\n' >"$work/home/.claude.json"

pass=0 fail=0
ok() { printf 'PASS %s\n' "$1"; pass=$((pass + 1)); }
no() { printf 'FAIL %s\n' "$1"; fail=$((fail + 1)); }

# run_ops BODY: run BODY after sourcing ops.sh, in a fresh bash
run_ops() {
  VERE=/bin/false HOME=$work/home TMPDIR=$work/tmp RICSUL_MCP_URL=${RICSUL_MCP_URL-http://127.0.0.1:9/mcp} MCP_TIMEOUT=2 \
    REINS_FLEET=${REINS_FLEET:-$work/no-fleet.json} REINS_FLEET_NOTED=${NOTED-1} \
    bash -c "set -euo pipefail; source $(printf %q "$here/lib/ops.sh"); $1"
}

# staged at top level, read in subshells as the scripts do: shredded on exit
out=$(run_ops '
  ricsul_stage_cookie
  [[ -s "$RICSUL_COOKIE" ]] || { echo "not staged"; exit 3; }
  [[ "$(stat -c %a "$RICSUL_COOKIE")" == 600 ]] || { echo "mode $(stat -c %a "$RICSUL_COOKIE")"; exit 3; }
  h=$(ship_hash ricsul || true); ship_running ricsul || true; s=$(ship_sessions ricsul || true)
  ricsul_stage_cookie; ls "$TMPDIR" | grep -c "^reins-ricsul\." ' 2>&1) || true
[[ "$out" == 1 ]] && ok "the cookie is staged once, mode 600" || no "the cookie is staged once, mode 600 (got: $out)"
left=$(find "$work/tmp" -name 'reins-ricsul.*' | wc -l)
((left == 0)) && ok "no cookie copy is left after exit" || no "no cookie copy is left after exit ($left left)"

# a read with no staged cookie dies and stages nothing
out=$(run_ops 'h=$(ship_hash ricsul) || true; x=$(mcp mcp/scry-agent "{}") || echo "rc=$?"' 2>&1) || true
grep -q 'no staged ricsul cookie' <<<"$out" && grep -q 'rc=1' <<<"$out" &&
  ok "a read without a staged cookie dies with a clear message" ||
  no "a read without a staged cookie dies with a clear message (got: $out)"
left=$(find "$work/tmp" -name 'reins-ricsul.*' | wc -l)
((left == 0)) && ok "a read without a staged cookie stages none" || no "a read without a staged cookie stages none ($left left)"

# a missing cookie dies at top level and leaves no file
out=$(VERE=/bin/false HOME=$work/tmp TMPDIR=$work/tmp bash -c "set -euo pipefail; source $(printf %q "$here/lib/ops.sh"); ricsul_stage_cookie; echo staged" 2>&1) || true
grep -q 'no ricsul cookie' <<<"$out" && [[ -z "$(find "$work/tmp" -name 'reins-ricsul.*')" ]] &&
  ok "no cookie in ~/.claude.json dies and leaves no file" || no "no cookie in ~/.claude.json dies and leaves no file (got: $out)"

# ---- the release review, with a fake reviewer ---------------------------------
rel=$work/home/reins-release
# reviewer_says FILE TEXT: FILE holds the CLI's JSON output with TEXT as .result
reviewer_says() { jq -n --arg r "$2" '{type: "result", subtype: "success", is_error: false, result: $r}' >"$1"; }
# review TAG [SKIP [ACCEPT]]: the step for HEAD~1..HEAD, then its notes line
review() {
  run_ops "release_review $1 HEAD~1 $(printf '%q %q' "${2:-}" "${3:-}"); echo \"status: \$REVIEW_STATUS\"; echo \"line: \$(review_line $1)\"" 2>&1
}
reviewer_says "$work/pass.json" 'Looks fine. An example: {"verdict":"block","findings":[]} is not it.
```json
{"verdict":"pass","findings":[{"severity":"minor","file":"harness/src/a.ts","line":12,"summary":"a stray } brace {","scenario":"none"}]}
```'
reviewer_says "$work/block.json" '{"verdict":"block","findings":[{"severity":"blocker","file":"desk/app/reins.hoon","line":40,"summary":"state-9 is dropped","scenario":"upgrade from v1"},{"severity":"major","file":"client/A.kt","line":7,"summary":"double send","scenario":"two taps"},{"severity":"minor","file":"x","line":0,"summary":"nit","scenario":""}]}
That is all.'
reviewer_says "$work/garbage.json" 'I could not finish, {"verdict": "maybe"} sorry.'

rc=0; out=$(REINS_REVIEW_CMD="cat >$work/prompt; cat $work/pass.json" review v9.0.1) || rc=$?
((rc == 0)) && grep -q 'status: passed, 1 finding (0 blocker, 0 major, 1 minor)' <<<"$out" &&
  grep -q 'line: Reviewed: 1 finding (0 blocker, 0 major, 1 minor); see ~/reins-release/v9.0.1-review.md$' <<<"$out" &&
  grep -q 'harness/src/a.ts:12' "$rel/v9.0.1-review.md" && grep -q 'HEAD~1\.\.HEAD' "$work/prompt" &&
  ok "a passing review passes, and writes the findings and the notes line" ||
  no "a passing review passes, and writes the findings and the notes line (rc $rc, got: $out)"

rc=0; out=$(REINS_REVIEW_CMD="cat >/dev/null; cat $work/block.json" review v9.0.2) || rc=$?
((rc != 0)) && grep -q 'the review blocks this release' <<<"$out" && ! grep -q '^status:' <<<"$out" &&
  grep -q 'blocker desk/app/reins.hoon:40: state-9 is dropped' <<<"$out" && grep -q 'major client/A.kt:7: double send' <<<"$out" &&
  grep -q '3 findings (1 blocker, 1 major, 1 minor)' <<<"$out" && grep -q 'upgrade from v1' "$rel/v9.0.2-review.md" &&
  ok "a blocking review stops the release and names each blocker and major" ||
  no "a blocking review stops the release and names each blocker and major (rc $rc, got: $out)"

# the same commit again: the kept review is used (this reviewer would fail)
rc=0; out=$(REINS_REVIEW_CMD="exit 9" review v9.0.2 '' 'the state-9 ships are gone') || rc=$?
((rc == 0)) && grep -q 'RELEASING OVER A BLOCKING REVIEW: the state-9 ships are gone' <<<"$out" &&
  grep -q 'line: Reviewed: 3 findings (1 blocker, 1 major, 1 minor); see .*; blocking verdict accepted: the state-9 ships are gone$' <<<"$out" &&
  grep -q 'the state-9 ships are gone' "$rel/v9.0.2-review.md" &&
  ok "--accept-review releases over the kept blocking review and records the reason" ||
  no "--accept-review releases over the kept blocking review and records the reason (rc $rc, got: $out)"

rc=0; out=$(REINS_REVIEW_CMD="cat >/dev/null; cat $work/garbage.json" review v9.0.3) || rc=$?
((rc != 0)) && grep -q 'the review could not run: no verdict JSON' <<<"$out" && [[ ! -e "$rel/v9.0.3-review.json" ]] &&
  ok "an answer without the verdict JSON stops the release" || no "an answer without the verdict JSON stops the release (rc $rc, got: $out)"

rc=0; out=$(REINS_REVIEW_CMD="echo no login >&2; exit 3" review v9.0.4) || rc=$?
rc2=0; out2=$(REINS_REVIEW_TIMEOUT=1 REINS_REVIEW_CMD="sleep 20" review v9.0.4) || rc2=$?
((rc != 0 && rc2 != 0)) && grep -q 'the review could not run: the reviewer exited 3 (no login' <<<"$out" &&
  grep -q 'the review could not run: the reviewer timed out after 1s' <<<"$out2" && [[ ! -e "$rel/v9.0.4-review.json" ]] &&
  ok "a reviewer that fails or times out stops the release" ||
  no "a reviewer that fails or times out stops the release (rc $rc, got: $out; rc $rc2, got: $out2)"

rc=0; out=$(REINS_REVIEW_CMD="touch $work/ran-skip" review v9.0.5 1) || rc=$?
((rc == 0)) && grep -q -- '--skip-review: NOBODY REVIEWED' <<<"$out" && grep -q 'status: SKIPPED' <<<"$out" &&
  grep -q 'line: Reviewed: no, the release review was skipped' <<<"$out" && [[ ! -e "$work/ran-skip" ]] &&
  ok "--skip-review runs no reviewer and says so" || no "--skip-review runs no reviewer and says so (rc $rc, got: $out)"

rc=0; out=$(DRY=1 REINS_REVIEW_CMD="touch $work/ran-dry" review v9.0.6) || rc=$?
((rc == 0)) && grep -q 'dry-run\] would have a fresh Claude session' <<<"$out" && [[ ! -e "$work/ran-dry" && ! -e "$rel/v9.0.6-review.json" ]] &&
  ok "--dry-run runs no reviewer and writes nothing" || no "--dry-run runs no reviewer and writes nothing (rc $rc, got: $out)"

# ---- the fleet registry ---------------------------------------------------------
reg=$work/fleet.json
registry() { VERE=/bin/false HOME=$work/home TMPDIR=$work/tmp REINS_FLEET=$reg "$here/fleet-registry.sh" "$@" 2>&1; }
# every table, one line per machine and field, in a fixed order
DUMP='for n in "${FLEET_ORDER[@]}" fus; do
  echo "$n|${SHIP_NAME[$n]}|${SHIP_ROLE[$n]}|${SHIP_STATE[$n]}|${SHIP_HOST[$n]}|${SHIP_PORT[$n]:-}|${SHIP_PIER[$n]}|${SHIP_CHECKOUT[$n]:-}|${SHIP_HOME[$n]}|${SHIP_HARNESS[$n]:-}|${SHIP_VIA[$n]}|${SHIP_TMUX[$n]:-}"
done; echo "order ${FLEET_ORDER[*]}; mcp $MCP_SERVER $RICSUL_MCP_URL"'

# no registry: the built-in tables, said once, and not again by a child
builtin=$(run_ops "$DUMP")
out=$(NOTED='' run_ops "bash -c 'source $(printf %q "$here/lib/ops.sh")'; $DUMP" 2>&1 >/dev/null) || true
[[ "$(grep -c 'no fleet registry at .*no-fleet.json: using the built-in machine tables' <<<"$out")" == 1 && "$(wc -l <<<"$out")" == 1 ]] &&
  grep -q '^foundation|~lodnyd-.*|host|active|local|4141|.*|1|dojo|gw-reins gw-reins$' <<<"$builtin" &&
  grep -q '^ricsul|~ricsul-bilwyt|controller|active|sneagan@45.33.75.69|4141|.*||/home/sneagan||mcp|$' <<<"$builtin" &&
  grep -q '^order foundation beast ricsul; mcp ricsul ' <<<"$builtin" &&
  ok "without a registry the built-in tables are used, and it is said once" ||
  no "without a registry the built-in tables are used, and it is said once (got: $out; $builtin)"

# init: the registry it prints loads to the same tables as the built-ins
(umask 077; registry init >"$reg")
out=$(REINS_FLEET=$reg run_ops "$DUMP" 2>&1) || true
[[ -n "$builtin" && "$out" == "$builtin" ]] && ok "init's registry loads to the same tables as the built-ins" ||
  no "init's registry loads to the same tables as the built-ins (got: $(diff <(echo "$builtin") <(echo "$out") || true))"

command rm -f "$reg"
out=$(registry init --write) && [[ "$(stat -c %a "$reg")" == 600 ]] && out2=$(REINS_FLEET=$reg run_ops "$DUMP" 2>&1) &&
  [[ "$out2" == "$builtin" ]] && ! registry init --write >/dev/null && registry init --write --force >/dev/null && registry check >/dev/null &&
  ok "init --write makes a mode-600 registry and replaces one only with --force" ||
  no "init --write makes a mode-600 registry and replaces one only with --force (got: $out)"

# a registry of its own: every field reaches the tables
cat >"$work/own.json" <<'JSON'
{"machines": [
  {"name": "mini", "ship": "~sampel-palnet", "role": "host", "state": "paused", "ssh": "me@mini.example", "port": 2222,
   "pier": "/srv/piers/sampel palnet", "checkout": "/srv/reins", "home": "/home/me", "harness": true,
   "tmux": {"server": "-L urb", "pane": "=urb:0"}, "desk": {"via": "dojo"}},
  {"name": "here", "ship": "~zod", "role": "host", "state": "active", "ssh": "local",
   "pier": "/srv/piers/zod", "checkout": null, "harness": false,
   "tmux": {"server": "default", "pane": "zod"}, "desk": {"via": "dojo"}},
  {"name": "boss", "ship": "~nec", "role": "controller", "state": "active", "ssh": "boss", "port": 22,
   "pier": "/srv/nec", "checkout": null, "home": "/root", "harness": false, "tmux": null,
   "desk": {"via": "mcp", "url": "https://nec.example/mcp"}}
]}
JSON
chmod 600 "$work/own.json"
out=$(REINS_FLEET=$work/own.json RICSUL_MCP_URL='' run_ops "$DUMP"'; rsync_ssh mini; echo; rsync_dest mini /x; echo; attach_hint mini; echo; attach_hint here; echo; is_mcp boss && echo boss-mcp' 2>&1) || true
grep -qxF 'mini|~sampel-palnet|host|paused|me@mini.example|2222|/srv/piers/sampel palnet|/srv/reins|/home/me|1|dojo|urb =urb:0' <<<"$out" &&
  grep -qxF "here|~zod|host|active|local|22|/srv/piers/zod||$work/home||dojo|default zod" <<<"$out" &&
  grep -qxF 'boss|~nec|controller|active|boss|22|/srv/nec||/root||mcp|' <<<"$out" &&
  grep -q '^fus|~fus|host|active|local|' <<<"$out" && ! grep -q 'foundation\|beast\|ricsul' <<<"$out" &&
  grep -qxF 'order mini here boss; mcp boss https://nec.example/mcp' <<<"$out" &&
  grep -qxF 'ssh -x -o BatchMode=yes -o ConnectTimeout=15 -p 2222' <<<"$out" && grep -qxF 'me@mini.example:/x' <<<"$out" &&
  grep -qxF 'tmux -L urb attach -t =urb:0' <<<"$out" && grep -qxF 'tmux attach -t zod' <<<"$out" && grep -qx 'boss-mcp' <<<"$out" &&
  ok "a registry replaces the tables: ssh, port, paths, tmux, role, state, the mcp server" ||
  no "a registry replaces the tables: ssh, port, paths, tmux, role, state, the mcp server (got: $out)"

# the cookie is read from the registry's mcp server entry of ~/.claude.json
out=$(REINS_FLEET=$work/own.json run_ops 'ricsul_stage_cookie; echo staged' 2>&1) || true
grep -q 'no ricsul cookie in ~/.claude.json (mcpServers.boss.headers.Cookie)' <<<"$out" && ! grep -q 'staged\|urbauth' <<<"$out" &&
  [[ -z "$(find "$work/tmp" -name 'reins-ricsul.*')" ]] &&
  ok "the cookie comes from the registry's mcp server entry, and none is staged when it has none" ||
  no "the cookie comes from the registry's mcp server entry, and none is staged when it has none (got: $out)"

# every validation failure dies naming the machine and the field
# refuses EDIT MESSAGE: own.json changed by the jq EDIT is refused with MESSAGE
refuses() {
  local out rc=0
  jq "$1" "$work/own.json" >"$work/bad.json"; chmod 600 "$work/bad.json"
  out=$(REINS_FLEET=$work/bad.json run_ops 'echo loaded' 2>&1) || rc=$?
  ((rc != 0)) && grep -qF "fleet registry $work/bad.json: $2" <<<"$out" && ! grep -q loaded <<<"$out" &&
    ok "refused: $2" || no "refused: $2 (rc $rc, got: $out)"
}
refuses '.machines = {}' 'no "machines" array'
refuses '.machines = []' 'the "machines" array is empty'
refuses '.machines[1] = "here"' 'machine 2: not an object'
refuses '.machines[0].name = "Mini"' 'machine 1 (Mini): name must be lowercase'
refuses 'del(.machines[1].name)' 'machine 2: name must be lowercase'
refuses '.machines[0].name = "all"' 'machine 1 (all): name is reserved'
refuses '.machines[1].name = "mini"' 'the name mini appears 2 times'
refuses '.machines[1].ship = "~sampel-palnet"' 'the ship ~sampel-palnet appears 2 times'
refuses '.machines[0].ship = "sampel-palnet"' 'machine 1 (mini): ship must be a ship name'
refuses '.machines[0].role = "boss"' 'machine 1 (mini): role must be controller or host'
refuses '.machines[0].state = "gone"' 'machine 1 (mini): state must be one of active, paused, draining, retired'
refuses 'del(.machines[0].state)' 'machine 1 (mini): state must be one of'
refuses '.machines[0].ssh = "-oProxyCommand=x"' 'machine 1 (mini): ssh must be local, user@host or a host alias'
refuses '.machines[0].port = "2222"' 'machine 1 (mini): port must be a number from 1 to 65535'
refuses 'del(.machines[0].port)' 'machine 1 (mini): port must be a number from 1 to 65535'
refuses '.machines[0].pier = "piers/sampel"' 'machine 1 (mini): pier must be an absolute path'
refuses '.machines[0].checkout = "~/reins"' 'machine 1 (mini): checkout must be an absolute path or null'
refuses '.machines[0].checkout = null' 'machine 1 (mini): checkout is required for a machine that runs a harness'
refuses 'del(.machines[0].home)' 'machine 1 (mini): home must be an absolute path'
refuses '.machines[0].harness = "yes"' 'machine 1 (mini): harness must be true or false'
refuses '.machines[0].desk = {"via": "ssh"}' 'machine 1 (mini): desk.via must be dojo or mcp'
refuses '.machines[0].tmux = null' 'machine 1 (mini): tmux.server must be default or the name'
refuses '.machines[0].tmux.pane = ""' 'machine 1 (mini): tmux.pane must be a tmux target'
refuses '.machines[2].desk.url = "http://nec.example/mcp"' 'machine 3 (boss): desk.url must be the https URL'
refuses '.machines[2].desk.server = "a b"' 'machine 3 (boss): desk.server must be the name of an MCP server'
refuses '.machines[1].role = "controller"' 'more than one controller that is not retired'
refuses '.machines[1].desk = {"via": "mcp", "url": "https://zod.example/mcp"}' 'more than one machine reached through an %mcp server'
printf '{"machines": [' >"$work/bad.json"
out=$(REINS_FLEET=$work/bad.json run_ops 'echo loaded' 2>&1) || true
grep -q 'bad.json is not valid JSON' <<<"$out" && ! grep -q loaded <<<"$out" && ok "refused: a registry that is not JSON" ||
  no "refused: a registry that is not JSON (got: $out)"

# a registry that group or others can read is refused, by every script
cp "$work/own.json" "$work/open.json"
bads=''
for m in 640 604 660 644; do
  chmod "$m" "$work/open.json"
  out=$(REINS_FLEET=$work/open.json run_ops 'echo loaded' 2>&1) || true
  grep -q "open.json is mode $m, open to group or others; chmod 600 it" <<<"$out" && ! grep -q loaded <<<"$out" || bads+="$m: $out; "
done
out=$(VERE=/bin/false HOME=$work/home REINS_FLEET=$work/open.json "$here/fleet-registry.sh" check 2>&1) || true
grep -q 'open to group or others' <<<"$out" || bads+="check: $out"
[[ -z "$bads" ]] && ok "a registry open to group or others is refused" || no "a registry open to group or others is refused (got: $bads)"

# retired machines are left out of what the scripts iterate
jq '.machines[0].state = "retired" | .machines[1].state = "draining"' "$work/own.json" >"$work/ret.json"; chmod 600 "$work/ret.json"
out=$(REINS_FLEET=$work/ret.json run_ops 'echo "default: $(fleet_machines | tr "\n" " ")"; echo "harness: $(fleet_machines --harness | tr "\n" " ")"
  echo "hosts: $(fleet_machines --role host | tr "\n" " ")"; echo "all: $(fleet_machines --all | tr "\n" " ")"
  echo "retired: $(fleet_machines --state retired | tr "\n" " ")"; echo "busy: $(fleet_machines --state active,paused | tr "\n" " ")"
  echo "allharness: $(fleet_machines --all --harness | tr "\n" " ")"; echo "controller: $(fleet_controller)"' 2>&1) || true
[[ "$out" == 'default: here boss 
harness: 
hosts: here 
all: mini here boss 
retired: mini 
busy: boss 
allharness: mini 
controller: boss' ]] && ok "fleet_machines leaves retired machines out, and keeps paused and draining ones" ||
  no "fleet_machines leaves retired machines out, and keeps paused and draining ones (got: $out)"
rc=0; out=$(VERE=/bin/false HOME=$work/home REINS_FLEET=$work/ret.json REINS_FLEET_NOTED=1 "$here/deploy-desk.sh" mini --dry-run 2>&1) || rc=$?
rc2=0; out2=$(VERE=/bin/false HOME=$work/home REINS_FLEET=$work/ret.json REINS_FLEET_NOTED=1 "$here/deploy-desk.sh" beast --dry-run 2>&1) || rc2=$?
rc3=0; out3=$(VERE=/bin/false HOME=$work/home REINS_FLEET=$work/ret.json REINS_FLEET_NOTED=1 "$here/deploy-desk.sh" boss --dry-run 2>&1) || rc3=$?
((rc != 0 && rc2 != 0 && rc3 != 0)) && grep -q 'mini is retired in the fleet registry' <<<"$out" &&
  grep -q 'unknown argument beast: the machines are here boss' <<<"$out2" &&
  [[ "$out3" == 'deploy-desk: warning: boss is a target but --yes-boss was not given: boss is left out' ]] &&
  ok "deploy-desk.sh refuses a retired or unknown machine, and the controller without its yes" ||
  no "deploy-desk.sh refuses a retired or unknown machine, and the controller without its yes (got: $out; $out2; $out3)"

# the registry against a controller's device list
dev() { jq -cn '{protocol: 1, devices: [$ARGS.positional[] | {ship: .}], self: {ship: "~nec"}}' --args "$@"; }
out=$(REINS_FLEET=$work/own.json run_ops "
  echo \"same: \$(fleet_registry_diff '$(dev '~zod' '~sampel-palnet')' | tr '\n' ';')\"
  echo \"extra: \$(fleet_registry_diff '$(dev '~zod' '~sampel-palnet' '~bus')' | tr '\n' ';')\"
  echo \"missing: \$(fleet_registry_diff '$(dev '~zod')' | tr '\n' ';')\"
  echo \"none: \$(fleet_registry_diff '$(dev)' | tr '\n' ';')\"
  fleet_registry_diff '' || echo \"empty: rc \$?\"; fleet_registry_diff '{\"protocol\":1}' || echo \"shape: rc \$?\"" 2>&1) || true
out2=$(REINS_FLEET=$work/ret.json run_ops "fleet_registry_diff '$(dev '~zod' '~sampel-palnet')'; fleet_registry_diff '$(dev '~zod')'" 2>&1) || true
# the ship's own state for a machine (state-17 on) against the registry's
out3=$(REINS_FLEET=$work/own.json run_ops "fleet_registry_diff '$(dev '~zod' '~sampel-palnet' | jq -c '.devices[0].state = "active" | .devices[1].state = "draining"')'" 2>&1) || true
[[ "$out" == 'same: 
extra: unregistered ~bus;
missing: unwatched mini ~sampel-palnet;
none: unwatched mini ~sampel-palnet;unwatched here ~zod;
empty: rc 1
shape: rc 1' && "$out2" == 'retired mini ~sampel-palnet' && "$out3" == 'state mini paused draining' ]] &&
  ok "fleet_registry_diff names a device the registry lacks and a host the controller does not list" ||
  no "fleet_registry_diff names a device the registry lacks and a host the controller does not list (got: $out; $out2)"

# add, remove and set-state edit the file whole, mode 600, or not at all
command rm -f "$reg"
rc=0; out=$(registry add mini --ship '~sampel-palnet' --ssh local --pier /p) || rc=$?
((rc != 0)) && grep -q 'no fleet registry at' <<<"$out" && [[ ! -e "$reg" ]] || bads="no file: $out; "
registry init --write >/dev/null
bads=''
registry add mini --ship '~sampel-palnet' --ssh me@mini --port 2222 --pier /srv/sampel --checkout /srv/reins --home /home/me \
  --tmux-server default --tmux-pane =urb:0 >/dev/null || bads+='add failed; '
registry add bare --ship '~zod' --ssh local --pier /srv/zod --state paused >/dev/null || bads+='add bare failed; '
out=$(REINS_FLEET=$reg run_ops "$DUMP" 2>&1) || true
grep -qxF 'mini|~sampel-palnet|host|active|me@mini|2222|/srv/sampel|/srv/reins|/home/me|1|dojo|default =urb:0' <<<"$out" &&
  grep -qxF "bare|~zod|host|paused|local|22|/srv/zod||$work/home||dojo|gw-reins gw-reins" <<<"$out" &&
  grep -q '^order foundation beast ricsul mini bare;' <<<"$out" || bads+="added: $out; "
before=$(sha256sum <"$reg")
for bad in 'add mini --ship ~nec --ssh local --pier /p' 'add twin --ship ~zod --ssh local --pier /p' 'add far --ship ~nec --ssh far --pier /p' \
  'add rel --ship ~nec --ssh local --pier p' 'add two --ship ~nec --ssh local --pier /p --role controller' 'add x --ship ~nec' \
  'set-state mini gone' 'set-state nobody paused' 'remove nobody' 'frobnicate'; do
  # shellcheck disable=SC2086
  if registry $bad >/dev/null; then bads+="accepted: $bad; "; fi
done
[[ "$(sha256sum <"$reg")" == "$before" && "$(stat -c %a "$reg")" == 600 && -z "$(find "$work/home/.config" "$(dirname "$reg")" -name '.fleet.json.*' 2>/dev/null)" ]] ||
  bads+='a refused edit changed the file or left a temp file; '
registry set-state mini retired >/dev/null && registry set-state bare draining >/dev/null && registry remove beast >/dev/null || bads+='edit failed; '
out=$(REINS_FLEET=$reg run_ops 'echo "$(fleet_machines | tr "\n" " ")/$(fleet_machines --all | tr "\n" " ")/${SHIP_STATE[bare]}"' 2>&1) || true
[[ "$out" == 'foundation ricsul bare /foundation ricsul mini bare /draining' && "$(stat -c %a "$reg")" == 600 ]] || bads+="after the edits: $out; "
registry show | grep '^mini  *host  *retired  *me@mini  *2222 ' >/dev/null || bads+="show: $(registry show); "
[[ -z "$bads" ]] && ok "add, remove and set-state edit the registry, keep it mode 600, and refuse a bad edit whole" ||
  no "add, remove and set-state edit the registry, keep it mode 600, and refuse a bad edit whole (got: $bads)"

# ---- add-machine.sh and remove-machine.sh, against a fake machine ----------------
# the VERE lookup does not end a script on a machine without ~/software
out=$(env -u VERE HOME=$work/tmp REINS_FLEET=$work/no-fleet.json REINS_FLEET_NOTED=1 bash -c "set -euo pipefail; source $(printf %q "$here/lib/ops.sh"); echo \"vere=[\$VERE]\"" 2>&1) || true
[[ "$out" == 'vere=[]' ]] && ok "ops.sh loads on a machine with no ~/software (no vere found)" ||
  no "ops.sh loads on a machine with no ~/software (got: $out)"

am=$work/am FH=$work/am/home F=$work/am/fake
comet=sampel-palnet-sampel-palnet--sampel-palnet-sampel-daplyd
mkdir -p "$am/bin" "$FH" "$F"
cat >"$am/bin/ssh" <<'FAKE'
#!/usr/bin/env bash
# a fake ssh: the command runs here, under the fake home directory
while (($#)); do
  case $1 in
    -o | -p | -l | -i | -e) shift 2 ;;
    -*) shift ;;
    *) break ;;
  esac
done
host=$1; shift
echo "$host: $*" >>"$F/ssh.log"
[[ ! -e "$F/ssh-down" ]] || { echo "ssh: connect to host $host: Connection refused" >&2; exit 255; }
cd "$FAKE_HOME" && HOME=$FAKE_HOME exec bash -c "$*"
FAKE
cat >"$am/bin/systemctl" <<'FAKE'
#!/usr/bin/env bash
[[ $1 == --user ]] && shift
verb=$1; shift; now=''
[[ ${1:-} == --now ]] && { now=1; shift; }
u=${1:-}; d=$F/units; mkdir -p "$d"
case $verb in
  show-environment | daemon-reload) [[ $verb == show-environment ]] || echo "systemctl daemon-reload" >>"$F/log" ;;
  is-active) if [[ -e "$d/$u" ]]; then echo active; else echo inactive; exit 3; fi ;;
  enable) echo "systemctl enable${now:+ --now} $u" >>"$F/log"; [[ -z "$now" ]] || touch "$d/$u" ;;
  disable) echo "systemctl disable${now:+ --now} $u" >>"$F/log"; [[ -z "$now" ]] || rm -f "$d/$u" ;;
  *) echo "systemctl $verb $*" >>"$F/log" ;;
esac
FAKE
cat >"$am/bin/loginctl" <<'FAKE'
#!/usr/bin/env bash
echo "Linger=$(cat "$F/linger" 2>/dev/null || echo yes)"
FAKE
cat >"$am/bin/tmux" <<'FAKE'
#!/usr/bin/env bash
[[ $1 == -L ]] && shift 2
case $1 in
  has-session) [[ -e "$F/session" ]] ;;
  new-session) touch "$F/session"; echo "tmux $*" >>"$F/log" ;;
  kill-server) rm -f "$F/session"; echo "tmux $*" >>"$F/log" ;;
  *) echo "tmux $*" >>"$F/log" ;;
esac
FAKE
cat >"$am/bin/node" <<'FAKE'
#!/usr/bin/env bash
cat "$F/node-version" 2>/dev/null || echo v22.1.0
FAKE
cat >"$am/bin/npm" <<'FAKE'
#!/usr/bin/env bash
echo "npm $* in ${PWD#"$FAKE_HOME"/}" >>"$F/log"
[[ $1 != ci ]] || mkdir -p node_modules/tsx && touch node_modules/.package-lock.json
FAKE
cat >"$am/bin/curl" <<'FAKE'
#!/usr/bin/env bash
# "downloads" a file that is not the release
while (($#)); do [[ $1 == -o ]] && { echo "not the release" >"$2"; echo "curl -o ${2##*/}" >>"$F/log"; exit 0; }; shift; done
FAKE
printf '#!/usr/bin/env bash\nexit 0\n' | tee "$am/bin/socat" >"$am/bin/ss"
# a git that cannot reach `origin` (fleet-state.sh asks it first), and is git otherwise
cat >"$am/bin/git" <<FAKE
#!/usr/bin/env bash
for a in "\$@"; do [[ \$a != ls-remote ]] || { [[ " \$* " != *" origin "* ]] || exit 1; }; done
exec $(command -v git) "\$@"
FAKE
chmod +x "$am/bin"/*
# every read and write of a ship, faked: writes go to the log
cat >"$am/fakes.sh" <<'FAKE'
ricsul_stage_cookie() { :; }
flog() { echo "$*" >>"$F/log"; }
ted() {
  case $2 in
    *poke-our*) flog "poke $1: $(sed -n 's/.*!>(\(\[.*\]\)))  (pure.*/\1/p' <<<"$2")"; echo '[0 %avow 0 %noun 0]' ;;
    *) [[ -e "$F/silent" ]] || echo "[0 %avow 0 %noun '0v1.abcde']" ;;
  esac
}
ship_running() { [[ -e "$F/running-$1" ]]; }
ship_hash() { cat "$F/hash" 2>/dev/null || echo 0v1; }
ship_state_version() { src_state_version; }
ship_json() { cat "$F/devices-$1.json" 2>/dev/null || echo '{"protocol":'"$(proto_desk)"',"devices":[],"self":{"harnessVersion":null}}'; }
ship_file_sha() { [[ -e "$F/committed" ]] && sha256sum "$SRC/desk/$2" | cut -d' ' -f1; }
dojo_ready() { [[ ! -e "$F/busy" ]]; }
pane_mark() { echo 0; }
pane_since() { :; }
dojo_wait() { [[ ! -e "$F/no-hi" ]]; }
dojo_send() {
  flog "dojo $1: $2"
  case $2 in
    '|mount %reins') mkdir -p "${SHIP_PIER[$1]}/reins"; echo '[%zuse 409]' >"${SHIP_PIER[$1]}/reins/sys.kelvin" ;;
    '|commit %reins') echo 0v2 >"$F/hash"; touch "$F/committed" ;;
    '|install our %reins') touch "$F/running-$1" ;;
  esac
}
ricsul_dojo() {
  flog "ricsul: $1"
  case $1 in *watch-device*)
    jq -n --arg s "${1##* }" --argjson h "$([[ -e "$F/no-health" ]] && echo null || echo '{"load1":1}')" \
      '{protocol: 1, devices: [{ship: ($s | rtrimstr("]")), online: true, harness: "up", health: $h}], self: {}}' >"$F/devices-ricsul.json" ;;
  esac
}
state_backup() { flog "backup $1 $tag"; }
FAKE
git clone -q --bare --shared "$here/.." "$am/origin.git"
git -C "$am/origin.git" update-ref refs/heads/master "$(git -C "$here/.." rev-parse HEAD)"
amreg=$work/no-fleet.json
# am ARGS...: add-machine.sh against the fake machine; rm_ the same for remove-machine.sh
am_env() {
  PATH=$am/bin:$PATH HOME=$work/home TMPDIR=$work/tmp FAKE_HOME=$FH F=$F VERE=/bin/false REINS_FLEET=$amreg REINS_FLEET_NOTED=1 \
    REINS_OPS_FAKES=$am/fakes.sh REINS_ORIGIN_URL=${ORIGIN-$am/origin.git} REINS_POLL=0 REINS_MIN_DISK_MB=1 REINS_MIN_MEM_MB=1 \
    REINS_COMET_TIMEOUT=${COMET_TIMEOUT-5} "$@" 2>&1
}
am() { am_env "$here/add-machine.sh" "$@"; }
rm_() { am_env "$here/remove-machine.sh" "$@"; }
# what the fake machine holds, to see that nothing changed
snap() { (cd "$FH" && find . -path ./software -prune -o -print | sort | sha256sum; cat "$F/log" "$amreg" 2>/dev/null | sha256sum || true); }

# arguments: each is refused before anything is connected to
bads=''
refuse() { # MESSAGE ARGS...
  local msg=$1 out rc=0; shift
  out=$(am "$@") || rc=$?
  ((rc == 1)) && grep -qF -- "$msg" <<<"$out" || bads+="[$*: rc $rc, $out] "
}
refuse 'usage: add-machine.sh TARGET'
refuse "must be user@host or a host alias" 'me@host; rm -rf x'
refuse 'unknown option -oProxyCommand=x' -oProxyCommand=x
refuse 'one target only' a@b c@d
refuse 'this one is not added with this script' local
refuse '--name must be lowercase' me@mini --name Mini
refuse '--name all is reserved' me@mini --name all
refuse 'no name can be made from me@10.0.0.7' me@10.0.0.7
refuse '--port must be a number from 1 to 65535' me@mini --port 70000
refuse '--from is one of: check comet desk harness register registry state' me@mini --from boot
refuse "--project-root 'software' must start with ~/ or /" me@mini --project-root software
refuse 'already has a machine named beast, at beast; pick another --name' me@mini --name beast
refuse 'beast is already the fleet machine beast' beast --port 4141 --name other
[[ -z "$bads" && ! -e "$F/ssh.log" ]] && ok "add-machine.sh refuses bad arguments and a machine that is in the fleet, before any ssh" ||
  no "add-machine.sh refuses bad arguments and a machine that is in the fleet, before any ssh (got: $bads$(cat "$F/ssh.log" 2>/dev/null))"

# the dry run prints every step, connects to nothing, changes nothing
before=$(snap); rc=0
out=$(am me@mini.example --dry-run) || rc=$?
heads=$(grep -c '^== \(check\|comet\|desk\|harness\|register\|registry\|state\)$' <<<"$out" || true)
((rc == 0 && heads == 7)) && [[ "$(snap)" == "$before" && ! -e "$F/ssh.log" ]] && grep -q '^== add mini (me@mini.example, ssh port 22)' <<<"$out" &&
  grep -q 'would run in tmux -L gw-reins on me@mini.example: ./gw-onboard --skip-attestation' <<<"$out" &&
  grep -q 'would stop here: --yes-controller was not given' <<<"$out" && grep -qF ':reins &reins-admin [%watch-device ~<comet>]' <<<"$out" &&
  grep -q 'would run: scripts/fleet-registry.sh add mini ' <<<"$out" && grep -q 'would stop first: there is no fleet registry' <<<"$out" &&
  grep -q 'the Claude login' <<<"$out" &&
  ok "add-machine.sh --dry-run prints all seven steps, runs no ssh and changes nothing" ||
  no "add-machine.sh --dry-run prints all seven steps, runs no ssh and changes nothing (rc $rc, $heads steps, got: $out)"

# check: an unreachable target, then everything it refuses, with the resume command
touch "$F/ssh-down"; rc=0; out=$(am me@mini) || rc=$?; command rm -f "$F/ssh-down"
((rc == 1)) && grep -q 'cannot run commands on me@mini over ssh' <<<"$out" && ok "add-machine.sh says when the target cannot be reached over ssh" ||
  no "add-machine.sh says when the target cannot be reached over ssh (rc $rc, got: $out)"
echo no >"$F/linger"; echo v18.2.0 >"$F/node-version"; rc=0
out=$(ORIGIN=$work/no-such-repo.git am me@mini --port 2222 --project-root '~/my code') || rc=$?
command rm -f "$F/linger" "$F/node-version"
((rc == 1)) && grep -q 'NO     node v18.2.0 is older than the harness needs (>= 20)' <<<"$out" &&
  grep -q 'NO     lingering is off' <<<"$out" && grep -qx "           sudo loginctl enable-linger $(id -un)" <<<"$out" &&
  grep -q "NO     cannot read the repo $work/no-such-repo.git from me@mini" <<<"$out" && grep -q 'ok     clock within' <<<"$out" &&
  grep -q 'stopped in step check' <<<"$out" && grep -q 'no step was done before it' <<<"$out" &&
  grep -qxF "    scripts/add-machine.sh me@mini --name mini --port 2222 --project-root \\~/my\\ code --from check" <<<"$out" &&
  ! grep -q '^== comet' <<<"$out" && [[ ! -e "$F/log" ]] &&
  ok "check refuses old node, no lingering (naming the sudo line) and an unreadable repo, and names the resume command" ||
  no "check refuses old node, no lingering (naming the sudo line) and an unreadable repo, and names the resume command (rc $rc, got: $out)"

# comet: a download that is not the release is refused and nothing is unpacked
rc=0; out=$(am me@mini) || rc=$?
((rc == 1)) && grep -q '^  ok     reads the repo' <<<"$out" && grep -q "the download's checksum is wrong" <<<"$out" && grep -q 'sha256 is .*, not b1d207c8' <<<"$out" &&
  grep -q 'stopped in step comet' <<<"$out" && grep -q '    check     passed' <<<"$out" && grep -qx '    scripts/add-machine.sh me@mini --name mini --from comet' <<<"$out" &&
  [[ -z "$(find "$FH/.local/share/groundwire-reins" -mindepth 1 2>/dev/null)" && ! -e "$F/session" ]] &&
  ok "comet refuses a download whose checksum is wrong, unpacks nothing, and reports the step and how to resume" ||
  no "comet refuses a download whose checksum is wrong, unpacks nothing, and reports the step and how to resume (rc $rc, got: $out)"
# a gw-vere that is not the pinned one is left alone
echo other >"$FH/.local/share/groundwire-reins/gw-vere.real"; rc=0; out=$(am me@mini --from comet) || rc=$?
((rc == 1)) && grep -q "gw-vere.real on me@mini is not groundwire-alpha-2026.10.8's .*; it is left alone" <<<"$out" &&
  [[ "$(cat "$FH/.local/share/groundwire-reins/gw-vere.real")" == other ]] && ok "comet leaves a release that is not the pinned one alone" ||
  no "comet leaves a release that is not the pinned one alone (rc $rc, got: $out)"
command rm -f "$FH/.local/share/groundwire-reins/gw-vere.real" "$F/log"
# an onboarding already under way is waited for, and its screen never read
touch "$F/session"; : >"$F/ssh.log"
rc=0; out=$(COMET_TIMEOUT=0 am me@mini --from comet) || rc=$?
command rm -f "$F/session"
((rc == 1)) && ! grep -q 'capture-pane' "$F/ssh.log" && [[ ! -e "$F/log" ]] &&
  grep -q 'an onboarding is already running on me@mini (tmux -L gw-reins): waiting for it' <<<"$out" &&
  grep -q 'MASTER TICKET, which this script never reads' <<<"$out" && grep -q 'no running comet on me@mini after 0 min' <<<"$out" &&
  ok "comet waits for an onboarding that is running, never reads its screen, and stops at its timeout" ||
  no "comet waits for an onboarding that is running, never reads its screen, and stops at its timeout (rc $rc, got: $out)"

# a machine whose comet is booted and under its unit: every later step runs
# once, up to the stop before the controller
pier=$FH/.local/share/groundwire-reins/$comet
mkdir -p "$pier/.urb" "$F/units"; chmod 755 "$pier"; touch "$F/running-ricsul"; printf '#!/bin/sh\n' >"$pier/.run"; chmod +x "$pier/.run"
(cd "$pier/.urb" && python3 -c 'import socket; socket.socket(socket.AF_UNIX).bind("conn.sock")')
# booted by gw-onboard, still in its tmux session: stopped gracefully, that
# tmux server ended, and the unit written and started in its place
touch "$F/session" "$F/busy"; : >"$F/ssh.log"
rc=0; out=$(am me@mini --port 2222 --from comet) || rc=$?
cu=$FH/.config/systemd/user/reins-comet.service
((rc == 1)) && [[ "$(tr '\n' ';' <"$F/log")" == 'tmux send-keys -t gw-reins C-d;tmux kill-server;systemctl daemon-reload;systemctl enable --now reins-comet;' ]] &&
  ! grep -q 'capture-pane' "$F/ssh.log" && [[ "$(stat -c %a "$pier")" == 700 && -x "$FH/.local/bin/reins-comet-stop" ]] &&
  grep -qxF "ExecStart=$am/bin/tmux -L gw-reins new-session -d -s gw-reins -c %h/.local/share/groundwire-reins \"./$comet/.run --http-port 8140 $comet\"" "$cu" &&
  grep -qx 'ExecStop=%h/.local/bin/reins-comet-stop' "$cu" && [[ "$(readlink "$FH/piers/sampel")" == "$pier" ]] &&
  grep -q "    comet     ~$comet, unit reins-comet" <<<"$out" && grep -q 'stopped in step desk' <<<"$out" && grep -q 'does not show an empty prompt' <<<"$out" &&
  ok "comet hands a booted comet over from gw-onboard's tmux session to the reins-comet unit, without reading the screen" ||
  no "comet hands a booted comet over from gw-onboard's tmux session to the reins-comet unit (rc $rc, log: $(cat "$F/log"), got: $out)"
command rm -f "$F/busy" "$F/log"
rc=0; out=$(am me@mini --port 2222) || rc=$?
cfg=$FH/.config/reins/harness.json unit=$FH/.config/systemd/user/reins-harness.service
((rc == 1)) && grep -q 'stopped in step harness' <<<"$out" && grep -q "the comet is booted already: ~$comet" <<<"$out" && [[ "$(stat -c %a "$pier")" == 700 ]] &&
  grep -q 'reins-comet runs it already' <<<"$out" && ! grep -q 'warning' <<<"$out" && grep -q 'points at the pier already' <<<"$out" &&
  [[ "$(grep '^dojo' "$F/log" | tr '\n' ';')" == 'dojo mini: |new-desk %reins;dojo mini: |mount %reins;dojo mini: |commit %reins;dojo mini: |install our %reins;' ]] &&
  cmp -s "$here/../desk/app/reins.hoon" "$pier/reins/app/reins.hoon" && grep -q "ok: %reins runs, state-$(grep -oE '^\+\$  state-[0-9]+' "$here/../desk/app/reins.hoon" | grep -oE '[0-9]+$' | sort -n | tail -1)" <<<"$out" &&
  [[ -f "$FH/software/personal/reins/harness/package.json" ]] && grep -qx 'npm ci --no-audit --no-fund in software/personal/reins/harness' "$F/log" &&
  [[ "$(stat -c %a "$cfg")" == 600 && "$(jq -c . "$cfg")" == '{"pier":"~/piers/sampel","projectRoots":["~/software/personal"]}' ]] &&
  grep -qxF "ExecStartPre=/bin/sh -c 'test -f node_modules/.package-lock.json -a -d node_modules/tsx || npm ci'" "$unit" &&
  grep -qx "ExecStart=$am/bin/node --import tsx src/index.ts" "$unit" && grep -qx "Environment=PATH=$am/bin:/usr/local/bin:/usr/bin:/bin" "$unit" &&
  grep -qx 'After=default.target reins-comet.service' "$unit" && grep -qx 'systemctl enable --now reins-harness' "$F/log" &&
  [[ -z "$(find "$FH" -name '.reins-new.*')" ]] &&
  ok "desk and harness install on a booted comet: the desk typed in and synced, the clone, npm ci, a mode-600 harness.json, the unit with the repair line" ||
  no "desk and harness install on a booted comet (rc $rc, log: $(cat "$F/log"), got: $out)"
grep -q 'the harness on me@mini has not reported' <<<"$out" && [[ ! -e "$F/devices-mini.json" ]] && bads='' || bads="no harness report: $out"
# the harness reports; register stops without the yes flag and names the pokes
jq -n --argjson p "$(sed -nE 's/^\+\+  protocol  ([0-9]+).*/\1/p' "$here/../desk/lib/reins.hoon")" '{protocol: $p, devices: [], self: {harnessVersion: {sha: "abc1234"}}}' >"$F/devices-mini.json"
before=$(snap); rc=0; out=$(am me@mini --port 2222) || rc=$?
((rc == 2)) && [[ -z "$bads" && "$(snap)" == "$before" ]] && grep -q '^  check     passed' <<<"$out" &&
  grep -q 'the comet is booted already' <<<"$out" && grep -q '~/piers/sampel points at the pier already' <<<"$out" &&
  grep -q "%reins is installed already, and is origin/master's desk" <<<"$out" && grep -q 'the repo is cloned already' <<<"$out" &&
  grep -q 'node_modules is whole already' <<<"$out" && grep -q 'harness.json is there already (left as it is)' <<<"$out" &&
  grep -q 'the reins-harness unit is installed already' <<<"$out" && grep -q 'reins-harness runs already' <<<"$out" &&
  grep -q 'This step writes to the controller, ~ricsul-bilwyt (ricsul). Nothing was sent.' <<<"$out" &&
  grep -qF ":reins &reins-admin [%allow ~$comet]" <<<"$out" && grep -qF ":reins &reins-admin [%watch-device ~$comet]" <<<"$out" &&
  grep -qF ':reins &reins-admin [%allow ~ricsul-bilwyt]' <<<"$out" && grep -q '|hi to each of: ~tyr ~daplyd ~ricsul-bilwyt' <<<"$out" &&
  grep -qx '    scripts/add-machine.sh me@mini --name mini --port 2222 --from register --yes-controller' <<<"$out" &&
  grep -q 'register  NOT DONE: needs --yes-controller' <<<"$out" && ! grep -q 'stopped in step\|^== registry' <<<"$out" && ! grep -q 'ricsul\|backup\|poke' "$F/log" &&
  ok "a second run finds every step done and changes nothing; register stops without --yes-controller and names the pokes" ||
  no "a second run finds every step done and changes nothing; register stops without --yes-controller and names the pokes (rc $rc, $bads, got: $out)"

# with the yes flag: the backup first, then the pokes in order, then both
# sides checked; then the registry step stops for want of a registry
: >"$F/log"; rc=0; out=$(am me@mini --port 2222 --from register --yes-controller) || rc=$?
[[ "$(tr '\n' ';' <"$F/log")" == "backup ricsul pre-add-mini;dojo mini: |hi ~tyr;dojo mini: |hi ~daplyd;dojo mini: |hi ~ricsul-bilwyt;poke mini: [%allow ~ricsul-bilwyt];ricsul: :reins &reins-admin [%allow ~$comet];ricsul: :reins &reins-admin [%watch-device ~$comet];" ]] &&
  ((rc == 1)) && grep -q "ok: ricsul lists ~$comet online with its health report" <<<"$out" &&
  grep -q 'there is no fleet registry at .* yet. Run scripts/fleet-registry.sh init --write first' <<<"$out" &&
  grep -q 'stopped in step registry' <<<"$out" && grep -q "    register  ricsul watches ~$comet" <<<"$out" &&
  grep -qx '    scripts/add-machine.sh me@mini --name mini --port 2222 --from registry --yes-controller' <<<"$out" && [[ ! -e "$amreg" ]] &&
  ok "register with --yes-controller backs the controller up, pokes both sides in order and checks them; registry stops without a registry file" ||
  no "register with --yes-controller backs the controller up, pokes both sides in order and checks them (rc $rc, log: $(cat "$F/log"), got: $out)"
# a controller that lists the comet without a health report is not a success
: >"$F/log"; touch "$F/no-health"; command rm -f "$F/devices-ricsul.json"; rc=0; out=$(am me@mini --port 2222 --from register --yes-controller) || rc=$?
command rm -f "$F/no-health"
((rc == 1)) && grep -q "ricsul lists ~$comet but has no health report from it after 3 min (online true, harness up)" <<<"$out" && grep -q 'stopped in step register' <<<"$out" &&
  ok "register fails when the controller has no health report from the new comet" ||
  no "register fails when the controller has no health report from the new comet (rc $rc, got: $out)"
jq '.devices[0].health = {load1: 1}' "$F/devices-ricsul.json" >"$F/d.new" && command mv "$F/d.new" "$F/devices-ricsul.json"

# with a registry: register is found done, the machine is added with all
# that was learned, and a failed state step names itself
amreg=$work/am/fleet.json
VERE=/bin/false HOME=$work/home REINS_FLEET=$amreg "$here/fleet-registry.sh" init --write >/dev/null
: >"$F/log"; rc=0; out=$(am me@mini --port 2222 --from register) || rc=$?
entry=$(jq -c '.machines[] | select(.name == "mini")' "$amreg")
((rc == 1)) && grep -q "ricsul already watches ~$comet, and has its health report" <<<"$out" && [[ ! -s "$F/log" ]] &&
  [[ "$entry" == "{\"name\":\"mini\",\"ship\":\"~$comet\",\"role\":\"host\",\"state\":\"active\",\"ssh\":\"me@mini\",\"port\":2222,\"pier\":\"$pier\",\"checkout\":\"$FH/software/personal/reins\",\"home\":\"$FH\",\"harness\":true,\"tmux\":{\"server\":\"gw-reins\",\"pane\":\"gw-reins\"},\"desk\":{\"via\":\"dojo\"}}" ]] &&
  [[ "$(stat -c %a "$amreg")" == 600 ]] && grep -q 'stopped in step state' <<<"$out" && grep -q '    registry  added mini' <<<"$out" &&
  grep -qx '    scripts/add-machine.sh me@mini --name mini --port 2222 --from state' <<<"$out" &&
  ok "registry adds the machine with its ship, ssh, home, pier, checkout and tmux; a failed state step names itself and the resume command" ||
  no "registry adds the machine with what was learned; a failed state step names itself (rc $rc, entry: $entry, got: $out)"
rc=0; out=$(am me@mini --port 2222 --from registry) || rc=$?
rc2=0; out2=$(am other@mini --port 2222 --name mini2) || rc2=$?
grep -q "mini (~$comet) is in $amreg already" <<<"$out" && grep -q 'registry  already there' <<<"$out" &&
  ((rc2 == 1)) && grep -q "the comet on other@mini, ~$comet, is already the fleet machine mini" <<<"$out2" &&
  ok "a machine in the registry is found there, and its comet is refused under another name" ||
  no "a machine in the registry is found there, and its comet is refused under another name (rc $rc $rc2, got: $out; $out2)"

# ---- remove-machine.sh ------------------------------------------------------------
bads=''
rrefuse() { # MESSAGE ARGS...
  local msg=$1 out rc=0; shift
  out=$(rm_ "$@") || rc=$?
  ((rc == 1)) && grep -qF -- "$msg" <<<"$out" || bads+="[$*: rc $rc, $out] "
}
: >"$F/ssh.log"; before=$(snap)
rrefuse 'usage: remove-machine.sh NAME'
rrefuse '--purge-pier deletes the comet for good, so it needs --purge as well' mini --purge-pier
rrefuse 'has no machine named nobody' nobody
rrefuse 'ricsul is the controller; this script removes hosts only' ricsul --purge
rrefuse 'foundation is this machine' foundation
rrefuse 'unknown option --force' mini --force
rrefuse 'one machine only' mini beast
# the controller still lists it: retire it in the app first
minis=$(jq -r '.machines[] | select(.name == "mini") | .ship' "$amreg")
keep=$(cat "$F/devices-ricsul.json" 2>/dev/null || true)
jq -n --arg s "$minis" '{protocol: 1, devices: [{ship: $s, state: "draining"}], self: {}}' >"$F/devices-ricsul.json"
rrefuse 'still lists' mini
echo 'not json' >"$F/devices-ricsul.json"
rrefuse 'could not read' mini
jq -n '{protocol: 1, devices: [], self: {}}' >"$F/devices-ricsul.json"
out=$(rm_ mini --purge --purge-pier --dry-run) || bads+="dry run failed: $out"
grep -q "would REMOVE THE PIER $pier" <<<"$out" && grep -q 'would run: scripts/fleet-registry.sh set-state mini retired' <<<"$out" || bads+="dry: $out"
[[ -z "$bads" && "$(snap)" == "$before" && ! -s "$F/ssh.log" ]] && ok "remove-machine.sh refuses bad flags, the controller and this machine; its dry run changes nothing" ||
  no "remove-machine.sh refuses bad flags, the controller and this machine; its dry run changes nothing (got: $bads)"

: >"$F/log"; rc=0; out=$(rm_ mini) || rc=$?
((rc == 0)) && [[ "$(grep '^systemctl' "$F/log" | tr '\n' ';')" == 'systemctl disable --now reins-harness;systemctl disable --now reins-comet;systemctl daemon-reload;' ]] &&
  [[ ! -e "$unit" && ! -e "$F/units/reins-comet" && -d "$pier/.urb" && -f "$FH/software/personal/reins/harness/package.json" && -f "$cfg" ]] &&
  [[ "$(jq -r '.machines[] | select(.name == "mini") | .state' "$amreg")" == retired ]] && grep -q 'ricsul was not written to' <<<"$out" &&
  ! grep -q 'ricsul\|poke\|dojo' "$F/log" &&
  ok "remove-machine.sh stops and removes the two units, keeps the pier, the checkout and the config, and retires the registry entry" ||
  no "remove-machine.sh stops and removes the two units, keeps the pier and the checkout, retires the entry (rc $rc, log: $(cat "$F/log"), got: $out)"
echo stray >"$FH/software/personal/reins/stray.txt"; mkdir -p "$FH/software/personal/other"
rc=0; out=$(rm_ mini --purge) || rc=$?
command rm -f "$FH/software/personal/reins/stray.txt"
rc2=0; out2=$(rm_ mini --purge) || rc2=$?
((rc == 1 && rc2 == 0)) && grep -q 'has uncommitted changes; it is left in place' <<<"$out" && grep -q 'the units\|has no unit already' <<<"$out2" &&
  [[ ! -e "$FH/software/personal/reins" && -d "$FH/software/personal/other" && -d "$pier/.urb" && -L "$FH/piers/sampel" ]] &&
  grep -q -- '--purge-pier removes it, for good' <<<"$out2" &&
  ok "--purge removes a clean checkout only, and neither the pier nor another project" ||
  no "--purge removes a clean checkout only, and neither the pier nor another project (rc $rc $rc2, got: $out; $out2)"
rc=0; out=$(rm_ mini --purge --purge-pier) || rc=$?
((rc == 0)) && [[ ! -e "$pier" && ! -L "$FH/piers/sampel" && -d "$FH/software/personal/other" && -f "$cfg" ]] && grep -q 'mini is retired in the registry already' <<<"$out" &&
  ok "--purge --purge-pier removes the pier and its link, and nothing else" ||
  no "--purge --purge-pier removes the pier and its link, and nothing else (rc $rc, got: $out)"

printf 'check-ops: %d passed of %d\n' "$pass" $((pass + fail))
((fail == 0))
