#!/usr/bin/env bash
# Checks the shape that keeps Ember maintainable: one commit per feature, each building on the ones before it,
# and each leaving little in DuckDuckGo's files.
# Usage: ember/check-stack.sh [--build] [base]
#   base     defaults to the newest upstream release tag in this branch's history.
#   --build  also compiles the app at every commit, in order. Slow: about a minute a commit.
set -euo pipefail
cd "$(git rev-parse --show-toplevel)"
build=false
if [ "${1:-}" = "--build" ]; then build=true; shift; fi
base="${1:-$(git describe --tags --abbrev=0 --match '[0-9]*.[0-9]*.[0-9]*' HEAD)}"
budget=40
log=$(mktemp)

echo "Ember stack on $base: $(git rev-list --count "$base"..HEAD) commits"
git log --reverse --format='  %h %s' "$base"..HEAD

# Lines each commit changes in files DuckDuckGo owns. Files Ember added never conflict with upstream.
rows=$(git rev-list --reverse "$base"..HEAD | while read -r c; do
  git show --numstat --format= --diff-filter=M "$c" | while read -r added removed f; do
    [ "$added" = "-" ] && continue
    git cat-file -e "$base:$f" 2>/dev/null && echo "$((added + removed)) $(git log -1 --format=%h "$c") $f"
  done
done)

echo
echo "DuckDuckGo files edited by more than one commit (each is a place a rebase can conflict more than once):"
echo "$rows" | awk '{n[$3]++; t[$3]+=$1} END {for (f in n) if (n[f] > 1) printf "  %d commits, %d lines  %s\n", n[f], t[f], f}' | sort -k1,1nr -k3,3nr | head -15

# The budget applies where it costs most: a file several commits edit.
over=$(echo "$rows" | awk -v b="$budget" '{n[$3]++; line[NR]=$0; f[NR]=$3; v[NR]=$1} END {for (i = 1; i <= NR; i++) if (n[f[i]] > 1 && v[i] > b) print line[i]}' | sort -nr)
if [ -n "$over" ]; then
  echo
  echo "More than $budget lines from one commit in a file other commits also edit. Move code into the feature's own files:"
  echo "$over" | while read -r n c f; do echo "  $n lines  $c  $(git log -1 --format=%s "$c" | cut -c1-34)  ${f##*/}"; done
fi

if $build; then
  start=$(git rev-parse --abbrev-ref HEAD)
  [ -z "$(git status --porcelain)" ] || { echo "The working tree has changes. Commit or stash them first."; exit 1; }
  trap 'git checkout -q "$start"' EXIT
  for c in $(git rev-list --reverse "$base"..HEAD); do
    git checkout -q "$c"
    if ../dev ./gradlew :app:compilePlayDebugKotlin :app:compilePlayDebugUnitTestKotlin -PuseProprietaryFont=false -q >"$log" 2>&1; then
      echo "builds: $(git log -1 --format='%h %s')"
    else
      echo "DOES NOT BUILD ALONE: $(git log -1 --format='%h %s')"
      grep -E '^e: |error:' "$log" | head -10
      exit 1
    fi
  done
fi
