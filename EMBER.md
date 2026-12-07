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
  Keep history with the tabs and sandboxes that made it
  Say what a link is before leaving for another app
  Show the page's path in the address bar
  Show a site's address and DNS server from the address bar icon
  Give the fork its own name and look
  Change the fork's privacy defaults
  Document how the fork tracks DuckDuckGo
```

- **Remotes:** `origin` is DuckDuckGo. `fork` is Ember (`searbe/ember-browser`), branch `develop`.
- **Never open a pull request, issue or comment on DuckDuckGo's repository** unless the owner asks.

## One commit per feature

**Each commit is one whole feature**: its own files, its tests, and its lines in DuckDuckGo's files. The app
builds and its tests compile at every commit. `ember/check-stack.sh --build` checks that.

The order matters. A feature may use the features before it, never one after it. Tab storage comes after
pinning, payments and the user agent, so the tab view's `...` menu, which arrives with tab storage, lists
their entries. The Google session and the VPN come after tab storage and add theirs in their own commits.

To work on a feature, change its commit:

```bash
git commit --fixup=<the feature's commit>
git rebase -i --autosquash <release tag>
ember/check-stack.sh --build
```

A new feature is a new commit, placed after the features it uses and before the look and privacy commits.

## Keep little in DuckDuckGo's files

A rebase replays the commits one at a time. A file that seven commits edit can conflict seven times, and
DuckDuckGo changes its busiest files every week. What keeps this cheap is that each feature leaves **only short
calls** in a DuckDuckGo file and keeps its code in files of its own, which can never conflict.

`ember/check-stack.sh` lists the DuckDuckGo files that several commits edit, and every commit with more than
40 lines in one of them. That list is the work still to do. On 2026-12-07 it was:

- `BrowserTabFragment.kt`: tab storage (about 150 lines) and the VPN (about 65).
- `TabSwitcherActivity.kt`, `TabSwitcherAdapter.kt`, `TabSwitcherViewModel.kt`, `TabTouchHelper.kt`: tab storage.

How the features already moved out did it:

| Pattern | Example |
| --- | --- |
| A class that owns the state and the logic, given a small interface to the tab | `vpn/TabRoute.kt` and its `Tab` interface |
| A class that owns a button's state and its dialogs | `googlesession/GoogleSessionTabUi.kt` |
| A function that shows a dialog and calls back with the answer | `useragent/TabUserAgentDialog.kt`, `sandbox/SandboxDropDown.kt` |
| Extension functions on a type another feature owns | `googlesession/GoogleSessionTabMenu.kt` adds to `tabs/ui/TabMenu.kt` |
| Rules as extension functions next to the type they are about | `sandbox/TabSiteSandboxes.kt` |

## Rules for new work

1. **Put new code in new files**, in the feature's own package. Leave one line in DuckDuckGo's file where you
   can, and write it as one line: a feature's lines in a shared file should be whole statements that name the
   feature, not parts of a statement shared with another feature.
2. **Give each feature its own strings file**, `donottranslate-<feature>.xml`, next to the module's other
   strings. Do not add to DuckDuckGo's `strings*.xml` or `donottranslate.xml`, and never edit a translation.
3. **Do not add parameters to a DuckDuckGo constructor** if a property with a default will do. `TabDataRepository`
   takes `pinnedTabs` and `tabSandboxes` that way. A new constructor parameter collides with upstream adding
   one, in the class and in every test that builds it.
4. **Commit into the stack, not onto it**, as shown above.
5. **Run `ember/check-stack.sh --build` before pushing.**
6. **Follow the owner's writing style** for commits, UI text and docs: short, plain, British spelling.

## Moving to a new DuckDuckGo release

```bash
cd Android
ember/sync.sh            # newest release tag, or: ember/sync.sh 5.308.0
```

The script makes a backup branch, rebases the stack, then builds, runs Ember's tests and checks the stack.
It stops at the first conflict, as any rebase does:

1. Resolve the conflict. Keep upstream's change and re-apply Ember's small edit around it.
   A busy file can conflict again at a later commit: each time, only that commit's feature is in question.
2. `git add` the file, `git rebase --continue`.
3. When the rebase finishes, `ember/sync.sh --verify`.
4. Try the app on the `ember` emulator (see the checks below).
5. `git push --force-with-lease fork HEAD:develop`.

A conflict is the easy case. **Upstream can also break Ember without one**:

- by renaming or removing something Ember calls. The build catches that.
- by deleting a line next to one Ember edited. Git can keep the deleted line and report nothing. On the first
  sync this left a tab's storage being forgotten twice and its previews deleted twice, and only the tests
  showed it. For each DuckDuckGo file Ember edits, `git diff <tag> -- <file> | grep '^-'` lists what Ember
  removes from upstream's version; anything there that Ember did not mean to remove is such a leftover.

The tests and the emulator checks catch what the build cannot.

### Emulator checks after a sync

- A marker set in one tab (cookie and local storage) is not visible in a second tab.
- A tab added to a sandbox keeps its data, and a new tab opened in that sandbox sees it.
- Closing a tab removes its storage folder.
- A page opened from another app gets storage of its own.
- Pin a tab, close all tabs: the pinned one stays.
- Visit a site in a new tab and close the tab: the page is gone from `history.db`. With a second tab on the same
  site open, it stays until that one closes too.
- A visit in a sandboxed tab is in `ember_tab_history.db`, not in `history.db`.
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
| Tab storage | `browser/sandbox/`, `tabs/ui/TabMenu.kt` | One WebView profile per tab; shared sandboxes; fireproofed sites; custom tabs. |
| Google session | `browser/googlesession/` | One live copy of the cookies, moved to the tab on screen. |
| Browser VPN | `browser/vpn/`, `vpn-tunnel/` | WireGuard in Go, built into `vpn-tunnel/libs/tunnel.aar`. |
| Tab history | `browser/tabhistory/` | Wraps DuckDuckGo's history. Shared history lasts as long as a tab on the site is open; a sandbox has its own. |
| Leaving for another app | `browser/externalapps/` | Names the link and the apps, offers to open its web page here, and says what it was when nothing can open it. |
| Address bar path | `browser/addressbar/` | The short address is site and path, with the path in the secondary colour. Replaces DuckDuckGo's formatter. |
| Connection details | `browser/connectioninfo/` | Exact address for VPN tabs, from the tunnel. A fresh lookup for other tabs: the WebView does not say which address it used. |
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
- **There are two `AppScope` classes.** Import `com.duckduckgo.di.scopes.AppScope`. With Metro's own
  (`dev.zacsweers.metro.AppScope`) everything compiles and the class is quietly never used.
- **Do not run `sqlite3` as root on a database the app has not made yet.** It creates an empty file the app
  cannot open. Copy the file out and query the copy.
- **Many upstream tests assert upstream's defaults.** When Ember changes a default, update the test in the same
  commit.
- **`uiautomator` and `am start` can fake a custom tab** with `--es android.support.customtabs.extra.SESSION x`.
  On the emulator the app sometimes dies in the WebView's `onTrimMemory` after such a tab closes. The first
  Ember release did too; it is not caused by Ember's storage work.

## Offering a change to DuckDuckGo

DuckDuckGo's `CONTRIBUTING.md` says they do not take feature pull requests from outside, so this is for bug
fixes, or for when they ask.

- **Ready now:** the viewport fix is one commit that touches nothing else.
- **Nearly:** every other feature is one commit that builds on the ones before it. To offer one, move it to
  DuckDuckGo's `develop` with the features it uses, and check it builds and passes its tests there. Pinning,
  payments and the user agent each have one entry in the tab view's menu that lives in the tab storage commit.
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
