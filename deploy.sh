#!/usr/bin/env bash
# deploy.sh <zod|tyr> [--install]
# Copies desk/ into the named fake ship's mounted %reins desk and commits.
set -euo pipefail
SHIP="${1:?usage: deploy.sh <zod|tyr> [--install]}"
case "$SHIP" in
  zod) PIER=/home/sneagan/software/zod; PANE=0:2.0 ;;
  tyr) PIER=/home/sneagan/software/tyr; PANE=0:8.0 ;;
  *) echo "unknown ship $SHIP"; exit 1 ;;
esac
tmux has-session -t "$PANE" 2>/dev/null || { echo "tmux pane $PANE not found"; exit 1; }
SRC="$(cd "$(dirname "$0")" && pwd)/desk"

dojo() {
  tmux send-keys -t "$PANE" "$1" Enter
  sleep 3
}

if [ ! -d "$PIER/reins" ]; then
  echo ">> creating and mounting %reins on ~$SHIP"
  dojo '|new-desk %reins'
  dojo '|mount %reins'
  _i=0
  until [ -d "$PIER/reins" ]; do
    sleep 1
    _i=$((_i + 1))
    if [ "$_i" -ge 30 ]; then
      echo "error: $PIER/reins did not appear after 30s"; exit 1
    fi
  done
fi

# rsync into the mount; --delete is safe because the desk is entirely ours.
[ -z "$(ls -A "$SRC")" ] && { echo "error: $SRC is empty, aborting"; exit 1; }
rsync -a --delete \
  --exclude='.urb' \
  "$SRC"/ "$PIER/reins/"

dojo '|commit %reins'
if [ "${2:-}" = "--install" ]; then
  dojo '|install our %reins'
fi
echo ">> done. Check the dojo pane for build errors:"
tmux capture-pane -t "$PANE" -p | tail -20
