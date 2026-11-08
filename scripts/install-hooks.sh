#!/usr/bin/env bash
# install-hooks.sh: install scripts/hooks/pre-commit into this repo's git
# hooks directory. See RELEASING.md, "Commit hooks".
#
#   scripts/install-hooks.sh [--dry-run] [--force]
#
# The hooks directory is the one git itself uses (git rev-parse --git-path
# hooks): it honours a core.hooksPath already set and, in a worktree, is the
# main repo's, so one install covers every worktree. This script never sets
# core.hooksPath and never touches any other hook, the commit-msg lint
# included. It copies the hook rather than linking it, so a branch without
# scripts/hooks/ is still checked. Rerun it after the hook changes.
#
#   --force  replace a pre-commit hook that is not this one (the old one is
#            kept beside it as pre-commit.bak-<time>)
set -euo pipefail
cd "$(dirname "$0")/.."
DRY='' force=''
for a in "$@"; do
  case $a in
    --dry-run) DRY=1 ;;
    --force) force=1 ;;
    -h | --help) sed -n '2,/^set -euo/{/^#/p}' "$0"; exit 0 ;;
    *) echo "install-hooks: unknown option $a" >&2; exit 2 ;;
  esac
done

src=scripts/hooks/pre-commit
hooks=$(git rev-parse --path-format=absolute --git-path hooks)
dst=$hooks/pre-commit
echo "hooks directory: $hooks"
[[ "$(git rev-parse --git-dir)" != "$(git rev-parse --git-common-dir)" ]] &&
  echo "  (this is a worktree; the directory is shared with the main repo and every worktree)"
if hp=$(git config --get core.hooksPath); then echo "  core.hooksPath is set ($hp); left as it is"; fi

if [[ -e "$dst" ]] && cmp -s "$src" "$dst"; then
  echo "pre-commit: already installed and current"
elif [[ -e "$dst" ]] && ! grep -q '^# reins pre-commit hook' "$dst"; then
  [[ -n "$force" ]] || { echo "install-hooks: $dst exists and is not the reins hook; rerun with --force to replace it (it is kept as a .bak)" >&2; exit 1; }
  bak="$dst.bak-$(date +%Y%m%d-%H%M%S)"
  if [[ -n "$DRY" ]]; then echo "  [dry-run] would move $dst to $bak"; else command mv "$dst" "$bak"; echo "  kept the old hook as $bak"; fi
fi
if ! { [[ -e "$dst" ]] && cmp -s "$src" "$dst"; }; then
  if [[ -n "$DRY" ]]; then echo "  [dry-run] would install $src as $dst (mode 755)"
  else
    mkdir -p "$hooks"
    command cp "$src" "$dst.new" && chmod 755 "$dst.new" && command mv -f "$dst.new" "$dst"
    echo "pre-commit: installed at $dst"
  fi
fi

if [[ -x "$hooks/commit-msg" ]]; then echo "commit-msg: present, untouched"
else echo "commit-msg: none installed (the commit lint is not active here; this script does not add it)"; fi
