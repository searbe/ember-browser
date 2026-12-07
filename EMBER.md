# Ember

Ember is a personal fork of the DuckDuckGo Android browser. This file is for anyone, human or agent, about to
change Ember or move it onto a newer DuckDuckGo release. Read it before editing.

DuckDuckGo's own guidance in `AGENTS.md` still applies. Where the two disagree about Ember's own code, this
file wins.

## How Ember sits on DuckDuckGo

DuckDuckGo releases about once a week. Each release is a tag such as `5.307.0`. Ember is a short stack of
commits on top of one of those tags, and it moves to the next tag by **rebase**.

```text
5.307.0  (DuckDuckGo)
  Resize the web page once when the toolbars hide or show
  Add pause, resume, automatic retry and list tools to downloads
  Add Go Full Screen to the browser menu
  Add pinned tabs
  Add opt-in payment apps for web pages
  Add a per-tab user agent choice
  Give every tab its own storage and add shared sandboxes
  Add an opt-in Google session
  Add a browser VPN
  Give the fork its own name and look
  Change the fork's privacy defaults
  Wire the features into the browser's shared files
  Document how the fork tracks DuckDuckGo
```

- **Remotes:** `origin` is DuckDuckGo. `fork` is Ember (`searbe/ember-browser`), branch `develop`.
- **Never open a pull request, issue or comment on DuckDuckGo's repository** unless the owner asks.

## The one rule that keeps the rebase cheap

**Every DuckDuckGo file is edited by at most one Ember commit.**

A rebase replays Ember's commits one at a time. If five commits edit `BrowserTabFragment.kt`, a change upstream
can conflict five times. If one commit does, it conflicts once. `ember/check-stack.sh` checks the rule.

So each commit owns:

- **A feature commit:** the files the feature adds, and the DuckDuckGo files only that feature edits.
- **The wiring commit (last):** every DuckDuckGo file edited for more than one feature. Today that is the tab
  fragment, the WebView client, the address bar, the browser menu, the tab view, the tab repository, the
  manifest and their tests.

## Rules for new work

1. **Put new code in new files.** A new class in the feature's own package can never conflict. Leave only a
   short call in DuckDuckGo's file.
2. **Give each feature its own strings file**, `donottranslate-<feature>.xml`, next to the module's other
   strings. Do not add to DuckDuckGo's `strings*.xml` or `donottranslate.xml`, and never edit a translation.
3. **Do not add parameters to a DuckDuckGo constructor** if a property with a default will do. `TabDataRepository`
   takes `pinnedTabs` and `tabSandboxes` that way. A new constructor parameter collides with upstream adding
   one, in the class and in every test that builds it.
4. **Commit into the stack, not onto it.** A change to a file some commit already owns is a fixup of that commit:

   ```bash
   git commit --fixup=<commit that owns the file>
   git rebase -i --autosquash <release tag>
   ```

   A new feature is a new commit placed before the wiring commit. Its edits to shared files go in the wiring
   commit as a fixup.
5. **Run `ember/check-stack.sh` before pushing.**
6. **Follow the owner's writing style** for commits, UI text and docs: short, plain, British spelling.

## Moving to a new DuckDuckGo release

```bash
cd Android
ember/sync.sh            # newest release tag, or: ember/sync.sh 5.308.0
```

The script makes a backup branch, rebases the stack, then builds, runs Ember's tests and checks the stack.
It stops at the first conflict, as any rebase does:

1. Resolve the conflict. Keep upstream's change and re-apply Ember's small edit around it.
2. `git add` the file, `git rebase --continue`.
3. When the rebase finishes, `ember/sync.sh --verify`.
4. Try the app on the `ember` emulator (see the checks below).
5. `git push --force-with-lease fork HEAD:develop`.

A conflict is the easy case. **Upstream can also break Ember without one**:

- by renaming or removing something Ember calls. The build catches that.
- by deleting a line next to one Ember edited. Git can keep the deleted line and report nothing. On the first
  sync this left a tab's storage being forgotten twice and its previews deleted twice, and only the tests
  showed it. For each file in the wiring commit, `git diff <tag> -- <file> | grep '^-'` lists what Ember
  removes from upstream's version; anything there that Ember did not mean to remove is such a leftover.

The tests and the emulator checks catch what the build cannot.

### Emulator checks after a sync

- A marker set in one tab (cookie and local storage) is not visible in a second tab.
- A tab added to a sandbox keeps its data, and a new tab opened in that sandbox sees it.
- Closing a tab removes its storage folder.
- A page opened from another app gets storage of its own.
- Pin a tab, close all tabs: the pinned one stays.
- With reporting blocked, a short session contacts `staticcdn.duckduckgo.com` but not `improving.duckduckgo.com`.
- A sandbox with the VPN shield on, and no working login, shows no page and a faint shield.

## Where the features live

| Feature | Its own code | Notes |
| --- | --- | --- |
| Viewport fix | `browser/webview/BrowserContainerLayoutBehavior.kt` | Self-contained. The best candidate to offer upstream. |
| Downloads | `downloads/` | Pause, resume, retry, list tools. |
| Pinned tabs | `tabs/pinned/` | Guards in `TabDataRepository`. |
| Payment apps | `browser/payments/` | Off per site until turned on. |
| User agent | `browser/useragent/` | Per tab. |
| Tab storage | `browser/sandbox/TabSandboxes.kt` | One WebView profile per tab; shared sandboxes; fireproofed sites; custom tabs. |
| Google session | `browser/googlesession/` | One live copy of the cookies, moved to the tab on screen. |
| Browser VPN | `browser/vpn/`, `vpn-tunnel/` | WireGuard in Go, built into `vpn-tunnel/libs/tunnel.aar`. |
| Look | `fire/ember/`, `design/`, launcher and logo drawables | Name, icons, logo, burn animation. |
| Privacy defaults | `global/api/TelemetryBlockingInterceptor.kt`, `autofill/`, `autoconsent/` | No reporting, no built-in passwords, reject-only cookie prompt. |

## Traps

- **The browser menu hides every item, then shows the ones it knows.** A new item in
  `bottom_sheet_browser_menu.xml` stays hidden until `BrowserMenuBottomSheet` shows it.
- **`PopupMenu` is ambiguous** in `BrowserTabFragment` and `TabSwitcherActivity`: DuckDuckGo has its own class
  of that name. Write `android.widget.PopupMenu` in full.
- **The dependency sorter rejects `files('../x')`** in `app/build.gradle`. Use `"${rootDir}/x"`.
- **A WebView takes one proxy for the whole app**, not one per profile. That is why the VPN route follows the
  tab on screen and other tabs are held or put to sleep.
- **A WebView's profile is fixed when it is created.** Moving a tab to other storage means a new WebView.
- **A profile this process has loaded cannot be deleted**, only emptied. It is deleted at the next start.
- **Reporting is blocked in the HTTP clients**, in `NetworkModule`. A new client that talks to
  `improving.duckduckgo.com` needs the same interceptor.
- **Many upstream tests assert upstream's defaults.** When Ember changes a default, update the test in the same
  commit.
- **`uiautomator` and `am start` can fake a custom tab** with `--es android.support.customtabs.extra.SESSION x`.
  On the emulator the app sometimes dies in the WebView's `onTrimMemory` after such a tab closes. The first
  Ember release did too; it is not caused by Ember's storage work.

## Offering a change to DuckDuckGo

DuckDuckGo's `CONTRIBUTING.md` says they do not take feature pull requests from outside, so this is for bug
fixes, or for when they ask.

- **Ready now:** the viewport fix is one commit that touches nothing else.
- **Not ready:** the other features. Each one's own code is in its own commit, but its hooks into shared files
  are mixed into the wiring commit. To offer one, split its lines out of the wiring commit into the feature's
  commit and check that the feature builds and passes its tests on DuckDuckGo's `develop` alone.
- **They would also expect:** translatable strings in `strings-<module>.xml`, their design-system components
  where Ember used plain Android ones (the sandbox name field, the drop-down menus), a remote feature flag, and
  their own review of any new `-api` surface.
- **Leave out:** the look and the privacy-defaults commits. They are Ember's alone.

## Building and releasing

Builds run in a container. From `Android/`:

```bash
../dev ./gradlew :app:assemblePlayRelease -PpersonalBuild -PuseProprietaryFont=false
../dev vpn-tunnel/build.sh        # only after changing vpn-tunnel/go
```

Releases are GitHub releases on the fork, tagged `ember-YYYY-MM-DD`, with the APK attached.
