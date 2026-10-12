#!/usr/bin/env bash
# offline-tests.sh: run the Hoon suites (desk/tests/lib and desk/tests/app)
# through vere eval, with no ship (scripts/hoon-test-kit/offline-test.py),
# all at once. The lib is pure and the agent suite drives the agent's door
# in-process with test-agent; vere eval brings its own hoon, lull and zuse.
# The ship run (TESTING.md) stays the verdict.
#
#   scripts/offline-tests.sh                          every suite
#   scripts/offline-tests.sh desk/tests/app/reins.hoon  one, by path
set -uo pipefail
cd "$(dirname "$0")/.."
if (($#)); then suites=("$@"); else suites=(desk/tests/lib/*.hoon desk/tests/app/*.hoon); fi
tmp=$(mktemp -d); trap 'rm -rf "$tmp"' EXIT
for i in "${!suites[@]}"; do
  ( python3 scripts/hoon-test-kit/offline-test.py "${suites[$i]}" > "$tmp/$i" 2>&1
    echo $? > "$tmp/$i.rc" ) &
done
wait
fail=0 pass=0 total=0
for i in "${!suites[@]}"; do
  last=$(tail -1 "$tmp/$i")
  printf '%-34s %s\n' "${suites[$i]}" "$last"
  if [[ "$(cat "$tmp/$i.rc")" == 0 ]] && [[ $last =~ ^([0-9]+)\ passed,\ ([0-9]+)\ failed ]]; then
    pass=$((pass + BASH_REMATCH[1])); total=$((total + BASH_REMATCH[1] + BASH_REMATCH[2]))
  else fail=1; sed -n '1,40p' "$tmp/$i"; fi
done
echo "offline: $pass passed of $total, ${#suites[@]} suites"
exit $fail
