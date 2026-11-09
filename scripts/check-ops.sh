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

printf 'check-ops: %d passed of %d\n' "$pass" $((pass + fail))
((fail == 0))
