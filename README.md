# Ember

Ember is a personal fork of the [DuckDuckGo Android browser](https://github.com/duckduckgo/Android).
It is not made or endorsed by DuckDuckGo. It keeps DuckDuckGo's Apache 2.0 licence
([LICENSE](LICENSE)) and tracks upstream `develop`.

What this fork changes:

- **Downloads:** pause and resume, automatic retry, progress details, sorting, filtering and multi-select.
- **Tabs:** pin a tab so nothing closes it, including the Fire Button.
- **Separate tabs:** every tab has its own cookies and storage, deleted when it closes, so a site cannot follow you from tab to tab. That includes pages other apps open inside the browser.
- **Sandboxes:** put tabs in a sandbox when you want them to share cookies and storage, for example to stay signed in. The tab view shows each sandbox as a section: drag a tab onto another to join them, rename, collapse or reorder sandboxes there.
- **Fireproofed sites:** fireproofing a site gives it a sandbox of its own, and tabs that open the site join it, so you stay signed in there. Links from it to other sites open in a new tab with separate storage.
- **Google session:** connect Google when you choose to and it is signed in on whichever tab you look at. Disconnect to delete Google's cookies.
- **User agent:** make a tab present itself as Chrome, Firefox or Safari.
- **Full screen:** "Go Full Screen" in the browser menu.
- **Browser VPN:** put a sandbox's tabs, or pages opened from chosen apps, on a Private Internet Access account, over a WireGuard tunnel inside the app. Other tabs go direct, and it works alongside any VPN the phone is using.
- **No built-in password manager:** logins are left to the password manager selected in Android. Email Protection is kept.
- **No reporting:** usage events, crash reports and install pings are not sent to DuckDuckGo. Privacy rules and other config are still downloaded from them.
- **Payment apps:** Google Pay on websites, off until you turn it on for a site.
- **Viewport:** the page is resized once, not on every frame, when the toolbars hide or show.
- **Look:** its own icon set and launcher icon. The sources are in [design/](design/README.md).

The app still uses DuckDuckGo's search and services, and most text inside it still says DuckDuckGo.

Builds are on the [releases page](https://github.com/searbe/ember-browser/releases). They are signed with a
debug key and install beside the DuckDuckGo app.

DuckDuckGo's own README follows.

---

# DuckDuckGo Android

Welcome to our android application. We are excited to engage the community in development, see [CONTRIBUTING.md](CONTRIBUTING.md).

## We are hiring!
DuckDuckGo is growing fast and we continue to expand our fully distributed team. We embrace diverse perspectives, and seek out passionate, self-motivated people, committed to our shared vision of raising the standard of trust online. If you are a senior software engineer capable in either iOS or Android, visit our [careers](https://duckduckgo.com/hiring/#open) page to find out more about our openings!

## Building the Project
We use git submodules and so when you are checking out the app, you'll need to ensure the submodules are initialized properly. You can use the `--recursive` flag when cloning the project to do this.

    git clone --recursive https://github.com/duckduckgo/android.git

Alternatively, if you already have the project checked out, you can initialize the submodules manually.

    git submodule update --init
    
## Terminology

We have taken steps to update our terminology and remove words with problematic racial connotations, most notably the change to `main` branches, `allow lists`, and `blocklists`. Closed issues or PRs may contain deprecated terminology that should not be used going forward.

## Contribute

Please refer to [contributing](CONTRIBUTING.md).

## Discuss

Contact us at https://duckduckgo.com/feedback if you have feedback, questions or want to chat. You can also use the feedback form embedded within our Mobile App - to do so please navigate to Settings and select "Leave Feedback".

## License
DuckDuckGo android is distributed under the Apache 2.0 [license](LICENSE).
