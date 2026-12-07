#!/usr/bin/env bash
# Moves Ember onto a newer DuckDuckGo release. Run from Android/ on the develop branch with a clean tree.
# Usage: ember/sync.sh [tag]     tag defaults to the newest release tag upstream has.
#
# It stops at the first conflict, like any rebase. Resolve, `git add`, `git rebase --continue`, then run
# `ember/sync.sh --verify` to build and test. Nothing is pushed: see EMBER.md for the last steps.
set -euo pipefail
cd "$(git rev-parse --show-toplevel)"
dev=../dev
verify() {
  "$dev" ./gradlew spotlessCheck :app:assemblePlayRelease -PpersonalBuild -PuseProprietaryFont=false
  "$dev" ./gradlew :app:testPlayDebugUnitTest :downloads-impl:testDebugUnitTest :autoconsent-impl:testDebugUnitTest \
    :autofill-impl:testDebugUnitTest -PuseProprietaryFont=false --continue \
    --tests '*Sandbox*' --tests '*PinnedTabs*' --tests '*PaymentRequest*' --tests '*TabUserAgents*' \
    --tests '*GoogleSession*' --tests '*StoredCookie*' --tests '*PiaVpnController*' --tests '*CustomTabApps*' \
    --tests '*TelemetryBlocking*' --tests '*TabDataRepositoryTest' --tests '*TabSwitcher*' \
    --tests '*BrowserTabViewModelTest' --tests '*BrowserWebViewClientTest' --tests '*Download*' \
    --tests '*CookiePopupOptIn*' --tests '*AutofillCapabilityChecker*' --tests '*FireAnimation*'
  (cd vpn-tunnel/go && "$dev" go test -count=1 ./...)
  ember/check-stack.sh --build
}
if [ "${1:-}" = "--verify" ]; then verify; exit 0; fi

[ -z "$(git status --porcelain)" ] || { echo "The working tree has changes. Commit or stash them first."; exit 1; }
git fetch --tags origin
old=$(git describe --tags --abbrev=0 --match '[0-9]*.[0-9]*.[0-9]*' HEAD)
new="${1:-$(git tag --sort=-creatordate | grep -E '^[0-9]+\.[0-9]+\.[0-9]+$' | head -1)}"
[ "$old" != "$new" ] || { echo "Already on $new."; exit 0; }
backup="backup/before-$new"
git branch -f "$backup" HEAD
echo "Rebasing $(git rev-list --count "$old"..HEAD) Ember commits from $old onto $new. Backup: $backup"
git config rerere.enabled true
git rebase --onto "$new" "$old"
verify
echo "Done. Review, then: git push --force-with-lease fork HEAD:develop"
