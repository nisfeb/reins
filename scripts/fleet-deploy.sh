#!/usr/bin/env bash
# fleet-deploy.sh: install or update %reins on a fake ship of a fleet set
# (hoon-development's fleet: ships in tmux session `fleet`, piers under
# ~/fleet/piers). See TESTING.md.
#
#   scripts/fleet-deploy.sh <pier> [--test-desk]
#   scripts/fleet-deploy.sh ~/fleet/piers/fus --test-desk
#
# Makes and mounts %reins when the ship has none (|new-desk, |mount in the
# ship's dojo), copies desk/ in as deploy.sh does, |commits it (checked
# landed by the desk's %cz hash over conn.sock), |install our %reins the
# first time, and waits for the agent to run and its lick socket
# (<pier>/.urb/dev/reins/reins.sock) to appear.
#
#   --test-desk  make and mount %reins-test, then hoon-test.sh setup
#
# Refuses a pier outside ~/fleet/piers, so it never writes to the old dev
# ships (~/software/zod, ~/software/tyr) or a real ship.
set -euo pipefail
cd "$(dirname "$0")/.."
die() { echo "fleet-deploy: $*" >&2; exit 1; }
(($# >= 1)) || { sed -n '2,18p' "$0"; exit 2; }
pier=${1%/}; shift
testdesk=''
for a in "$@"; do
  case "$a" in
    --test-desk) testdesk=1 ;;
    *) die "unknown option $a" ;;
  esac
done
[[ "$(cd "$pier" 2>/dev/null && pwd -P)" == "$HOME"/fleet/piers/* ]] || die "$pier is not a fleet pier"
[[ -S "$pier/.urb/conn.sock" ]] || die "the ship at $pier is not running (fleet up <set>)"
[[ -f "$pier/base/sys.kelvin" ]] || die "%base is not mounted on the ship at $pier"
ship=$(basename "$pier")
session=${FLEET_SESSION:-fleet}
VERE=${VERE:-$({ find "$HOME"/software -maxdepth 1 -name 'vere-*-linux-x86_64' 2>/dev/null || true; } | sort -V | tail -1)}
export VERE

dojo() { # type one line into the ship's dojo
  tmux list-windows -t "=$session" -F '#W' | grep -qx "$ship" || die "no tmux window $session:$ship"
  tmux send-keys -t "=$session:$ship" -l "$1"
  tmux send-keys -t "=$session:$ship" Enter
}
ted() { # run one line of strand hoon over conn.sock; print the product
  printf '%s\n' "[0 %fyrd [%base %khan-eval %noun [%ted-eval '=/  m  (strand ,vase)  $1']]]" |
    "$VERE" eval --jam -n 2>/dev/null |
    socat -T 60 -,ignoreeof UNIX-CONNECT:"$pier/.urb/conn.sock" 2>/dev/null |
    "$VERE" eval --cue -n 2>/dev/null | tail -1
}
hash() { ted ';<  h=@uvI  bind:m  (scry @uvI /cz/reins)  (pure:m !>(h))'; }
# %gu at the empty path answers whether the agent runs, also when it
# does not exist (u checks the same way); without the $ a miss crashes
# spider
running() { ted ';<  r=?  bind:m  (scry ? /gu/reins/$)  (pure:m !>(r))' | grep -q '%noun 0\]$'; }
desk() { # name: |new-desk and |mount it unless it is mounted already
  local i
  [[ -f "$pier/$1/sys.kelvin" ]] && return 0
  dojo "|new-desk %$1"
  for ((i = 0; i < 120; i++)); do
    # |mount answers an error until the desk exists: ask again every 10 s
    ((i % 10 == 2)) && dojo "|mount %$1"
    [[ -f "$pier/$1/sys.kelvin" ]] && { echo "  %$1 made and mounted"; return 0; }
    sleep 1
  done
  die "%$1 did not appear at $pier/$1"
}

echo "== %reins on ~$ship"
desk reins
# only new, deleted or content-changed files count: rsync -i also lists a
# file whose timestamp alone differs (every file of a fresh worktree), and
# committing those changes nothing, which read as a commit that failed
changed=$(rsync -ai --checksum --delete --exclude '.urb' desk/ "$pier/reins/" |
  grep -E '^(\*deleting|[<>c][fL](\+|c|.s))' || true)
# the committed agent files match desk/? (a mount can match desk/ while the
# desk does not, after a commit that failed to build)
committed() {
  local f out want
  for f in app/reins lib/reins sur/reins; do
    # shax is sha-256 read as a little-endian atom, printed in hex
    out=$(ted ";<  f=@  bind:m  (scry @ /cx/reins/$f/hoon)  (pure:m !>((shax f)))" | grep -oE '0x[0-9a-f.]+' | head -1)
    [[ -n "$out" ]] || return 1
    python3 -c 'import hashlib,sys; sys.exit(0 if int(sys.argv[1][2:].replace(".",""),16) == int.from_bytes(hashlib.sha256(open(sys.argv[2],"rb").read()).digest(),"little") else 1)' "$out" "desk/$f.hoon" || return 1
  done
}
if [[ -n "$changed" ]] || ! committed; then
  before=$(hash)
  dojo "|commit %reins"
  for ((i = 0; i < 90; i++)); do [[ "$(hash)" != "$before" ]] && break; sleep 2; done
  [[ "$(hash)" != "$before" ]] || die "|commit %reins did not land (or changed nothing); read the dojo (tmux attach -t $session)"
  echo "  committed"
else
  echo "  desk/ already committed on the ship, no commit"
fi
if ! running; then
  dojo "|install our %reins"
  # a compile that hangs needs a person at the dojo: report it, never retry
  for ((i = 0; i < 120; i++)); do running && break; sleep 5; done
  running || die "%reins is not running after 10 min; read the dojo (tmux attach -t $session)"
fi
sock="$pier/.urb/dev/reins/reins.sock"
for ((i = 0; i < 30; i++)); do [[ -S "$sock" ]] && break; sleep 1; done
[[ -S "$sock" ]] || die "%reins runs but $sock did not appear"
echo "  %reins runs; lick socket $sock"

if [[ -n "$testdesk" ]]; then
  echo "== test desk %reins-test"
  desk reins-test
  scripts/hoon-test-kit/hoon-test.sh "$pier" setup
fi
