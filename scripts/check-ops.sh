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
[[ "$out" == 'same: 
extra: unregistered ~bus;
missing: unwatched mini ~sampel-palnet;
none: unwatched mini ~sampel-palnet;unwatched here ~zod;
empty: rc 1
shape: rc 1' && "$out2" == 'retired mini ~sampel-palnet' ]] &&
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

printf 'check-ops: %d passed of %d\n' "$pass" $((pass + fail))
((fail == 0))
