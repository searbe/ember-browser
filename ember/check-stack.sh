#!/usr/bin/env bash
# Checks the shape that keeps Ember cheap to rebase: every upstream file is edited by at most one Ember commit.
# Usage: ember/check-stack.sh [base]     base defaults to the newest upstream release tag in this branch's history.
set -euo pipefail
cd "$(git rev-parse --show-toplevel)"
base="${1:-$(git describe --tags --abbrev=0 --match '[0-9]*.[0-9]*.[0-9]*' HEAD)}"
echo "Ember stack on $base: $(git rev-list --count "$base"..HEAD) commits"
git log --reverse --format='  %h %s' "$base"..HEAD
# For each commit, the upstream files it modifies (files that exist in the base). Added files never conflict.
dups=$(git log --format='%h' "$base"..HEAD | while read -r c; do
  git diff-tree --no-commit-id --name-only --diff-filter=M -r "$c" | while read -r f; do
    git cat-file -e "$base:$f" 2>/dev/null && echo "$f"
  done
done | sort | uniq -d)
if [ -n "$dups" ]; then
  echo
  echo "Edited by more than one commit. Fold these edits into the commit that owns the file:"
  echo "$dups" | while read -r f; do echo "  $f  ($(git log --format='%h' "$base"..HEAD -- "$f" | tr '\n' ' '))"; done
  exit 1
fi
echo "OK: no upstream file is edited by more than one commit."
