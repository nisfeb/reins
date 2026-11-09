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
  VERE=/bin/false HOME=$work/home TMPDIR=$work/tmp RICSUL_MCP_URL=http://127.0.0.1:9/mcp MCP_TIMEOUT=2 \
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

printf 'check-ops: %d passed of %d\n' "$pass" $((pass + fail))
((fail == 0))
