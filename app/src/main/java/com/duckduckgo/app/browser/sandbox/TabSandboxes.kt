/*
 * Copyright (c) 2026 DuckDuckGo
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.duckduckgo.app.browser.sandbox

import android.annotation.SuppressLint
import android.content.SharedPreferences
import android.webkit.WebView
import androidx.annotation.UiThread
import androidx.core.content.edit
import androidx.core.net.toUri
import androidx.webkit.ProfileStore
import androidx.webkit.WebStorageCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.duckduckgo.app.browser.customtabs.CustomTabViewModel.Companion.CUSTOM_TAB_NAME_PREFIX
import com.duckduckgo.app.browser.googlesession.GoogleSessions
import com.duckduckgo.common.utils.extensions.toTldPlusOneOrSelf
import com.duckduckgo.data.store.api.SharedPreferencesProvider
import com.duckduckgo.di.scopes.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import logcat.LogPriority.WARN
import logcat.logcat
import java.util.UUID
import javax.inject.Inject

/**
 * A sandbox that several tabs can share cookies and site storage in.
 *
 * @param profile the name of the WebView profile that holds its data
 * @param fireproofed true if it is the sandbox of a fireproofed site, which names it and decides how long it lives
 */
data class SharedSandbox(val profile: String, val name: String, val fireproofed: Boolean = false)

/**
 * Keeps tabs apart. Every regular tab has cookies and site storage of its own, in a WebView profile no other
 * tab uses, and they are deleted when the tab closes. A site in one tab cannot see what it stored in another.
 *
 * Tabs share storage in two cases only. A tab opened by a page (a pop-up, for example a sign-in window) uses
 * its opener's storage, because the two pages have to be able to talk to each other. And the user can make a
 * [SharedSandbox]: tabs added to it, and tabs opened from those, share its storage, which is kept until the
 * sandbox is deleted.
 *
 * Fire tabs are not handled here. They already have a profile that is burned with them.
 */
interface TabSandboxes {
    /** Whether this device's WebView can keep separate profiles and wipe them. */
    fun isSupported(): Boolean

    /** @return the name of the profile that holds the tab's storage, or null if it has not been given one */
    fun sandboxOf(tabId: String): String?

    /**
     * Gives the tab storage of its own if it has none.
     *
     * @return the profile name, or null where profiles are not supported
     */
    fun assign(tabId: String): String?

    /** Every shared sandbox, oldest first. */
    fun sharedSandboxes(): List<SharedSandbox>

    /** Counts up whenever tabs or sandboxes change, so that views of them can refresh. */
    val changes: StateFlow<Int>

    /**
     * A name for a new sandbox made from a tab showing [url]: the site's name and the first number not in use,
     * such as "Amazon 2".
     */
    fun nextNameFor(url: String?): String

    /** Renames a sandbox. Sandboxes of fireproofed sites keep the site's name. */
    fun rename(sandbox: SharedSandbox, name: String)

    /** Makes two sandboxes change places in the order [sharedSandboxes] lists them. */
    fun swapOrder(first: SharedSandbox, second: SharedSandbox)

    /** Whether the tab view shows the sandbox folded up, with its tabs hidden. */
    fun isCollapsed(sandbox: SharedSandbox): Boolean

    fun setCollapsed(sandbox: SharedSandbox, collapsed: Boolean)

    /** Whether tabs in the sandbox reach the network through the browser's VPN. */
    fun usesVpn(sandbox: SharedSandbox): Boolean

    fun setUsesVpn(sandbox: SharedSandbox, usesVpn: Boolean)

    /** @return the shared sandbox the tab is in, or null if its storage is private to it */
    fun sharedSandboxOf(tabId: String): SharedSandbox?

    /** Turns the tab's own storage into a shared sandbox called [name]. Nothing is moved, so the page stays as it is. */
    fun share(tabId: String, name: String): SharedSandbox?

    /** Moves the tab into an existing shared sandbox. The caller must give the tab a new WebView. */
    fun join(tabId: String, sandbox: SharedSandbox)

    /** Takes the tab out of its shared sandbox and gives it new, empty storage. The caller must give the tab a new WebView. */
    fun makePrivate(tabId: String)

    /** Deletes a shared sandbox. Its data goes at the next [cleanUp]. Tabs still in it get new storage with their next WebView. */
    fun deleteSharedSandbox(sandbox: SharedSandbox)

    /** @return the sandbox kept for the fireproofed site [site] (its registrable domain, such as example.com), or null */
    fun siteSandboxOf(site: String): SharedSandbox?

    /**
     * Makes the site sandboxes match the fireproofed [sites]: a fireproofed site keeps its cookies and storage in
     * a shared sandbox named after it, which tabs join when they open the site. A site that is no longer
     * fireproofed loses the sandbox, but tabs that were in it keep their storage until they close.
     */
    fun syncSiteSandboxes(sites: Set<String>)

    /**
     * Call when the user fireproofs [site] from the tab that shows it. The tab's storage becomes the site's
     * sandbox, so what the site stored there, such as a sign-in, is what gets kept.
     */
    fun adoptTabForSite(tabId: String, site: String)

    /** The next tab that is created joins [sandbox]. Follow it with the call that creates the tab. */
    fun openNextTabIn(sandbox: SharedSandbox)

    /** Call for a tab that has just been created. Puts it in the sandbox chosen with [openNextTabIn], if any. */
    fun claimChosenSandbox(newTabId: String)

    /** Call when [sourceTabId] opens [newTabId], for example from a link. The new tab joins the source's shared sandbox, if it is in one. */
    fun inherit(newTabId: String, sourceTabId: String)

    /** Call when the tab closes. Its own storage is deleted by [cleanUp]; a shared sandbox it was in stays. */
    fun leave(tabId: String)

    /**
     * Forgets tabs that are not among [openTabIds], so that no way of closing a tab can leave its storage behind.
     * Custom tabs are not in the tab list and are left to [leave].
     * A tab is recorded here just before it is created, so one is only forgotten once it has been missing on two
     * calls in a row. Shared sandboxes are left alone.
     */
    fun forgetClosedTabs(openTabIds: Set<String>)

    /** Forgets every tab except [keptTabIds], and every shared sandbox that none of those tabs is in and no fireproofed site uses. */
    fun leaveAllExcept(keptTabIds: Set<String>)

    /** Call when [openerTabId] is about to open a pop-up, which must share its storage. */
    fun expectChildOf(openerTabId: String)

    /** Call for a tab that was opened as a pop-up. Gives it the storage announced by [expectChildOf]. */
    fun adoptExpectedChild(tabId: String)

    /** Binds [webView] to [sandbox]. Must be the first thing done to the WebView. */
    @UiThread
    fun bind(webView: WebView, sandbox: String): Result<Unit>

    /** Deletes the data of every profile that no tab or shared sandbox uses. Call after the WebViews that used it are destroyed. */
    @UiThread
    fun cleanUp()
}

@ContributesBinding(AppScope::class)
@SingleIn(AppScope::class)
class RealTabSandboxes @Inject constructor(
    sharedPreferencesProvider: SharedPreferencesProvider,
    private val profiles: SandboxProfiles,
    private val googleSessions: GoogleSessions,
) : TabSandboxes {

    // Tab id to profile name.
    private val tabs: SharedPreferences = sharedPreferencesProvider.getSharedPreferences(FILENAME, multiprocess = false)

    // Profile name to "<creation order>|<display name>".
    private val shared: SharedPreferences = sharedPreferencesProvider.getSharedPreferences(SHARED_FILENAME, multiprocess = false)

    // Fireproofed site to profile name.
    private val sites: SharedPreferences = sharedPreferencesProvider.getSharedPreferences(SITES_FILENAME, multiprocess = false)

    // Profile names of the sandboxes the tab view shows folded up.
    private val collapsed: SharedPreferences = sharedPreferencesProvider.getSharedPreferences(COLLAPSED_FILENAME, multiprocess = false)

    // Profile names of the sandboxes whose tabs use the VPN.
    private val vpn: SharedPreferences = sharedPreferencesProvider.getSharedPreferences(VPN_FILENAME, multiprocess = false)

    private var expectedChildSandbox: String? = null
    private var nextTabSandbox: String? = null

    private val _changes = MutableStateFlow(0)
    override val changes: StateFlow<Int> = _changes.asStateFlow()

    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> _changes.update { it + 1 } }

    init {
        // A custom tab lives no longer than the process that showed it, and is not in the tab list that closed
        // tabs are checked against. One still recorded when the app starts was cut short, so it is forgotten here.
        val cutShort = tabs.all.keys.filter { it.startsWith(CUSTOM_TAB_NAME_PREFIX) }
        if (cutShort.isNotEmpty()) tabs.edit { cutShort.forEach { remove(it) } }

        // Held in a field because SharedPreferences only keeps weak references to its listeners.
        listOf(tabs, shared, sites, collapsed, vpn).forEach { it.registerOnSharedPreferenceChangeListener(listener) }
    }

    override fun nextNameFor(url: String?): String {
        val site = url?.toUri()?.host?.toTldPlusOneOrSelf()
        // A numeric address has no name in it, so it is used whole.
        val label = site?.takeIf { it.all { c -> c.isDigit() || c == '.' || c == ':' } } ?: site?.substringBefore('.')?.takeIf { it.isNotBlank() }
        val base = label?.replaceFirstChar { it.titlecase() } ?: DEFAULT_NAME
        val taken = sharedSandboxes().map { it.name }.toSet()
        return generateSequence(1) { it + 1 }.map { "$base $it" }.first { it !in taken }
    }

    @Synchronized
    override fun swapOrder(first: SharedSandbox, second: SharedSandbox) {
        val firstValue = shared.getString(first.profile, null) ?: return
        val secondValue = shared.getString(second.profile, null) ?: return
        shared.edit {
            putString(first.profile, "${secondValue.substringBefore('|')}|${firstValue.substringAfter('|')}")
            putString(second.profile, "${firstValue.substringBefore('|')}|${secondValue.substringAfter('|')}")
        }
    }

    override fun isCollapsed(sandbox: SharedSandbox): Boolean = collapsed.getBoolean(sandbox.profile, false)

    override fun setCollapsed(sandbox: SharedSandbox, collapsed: Boolean) {
        this.collapsed.edit { if (collapsed) putBoolean(sandbox.profile, true) else remove(sandbox.profile) }
    }

    override fun usesVpn(sandbox: SharedSandbox): Boolean = vpn.getBoolean(sandbox.profile, false)

    override fun setUsesVpn(sandbox: SharedSandbox, usesVpn: Boolean) {
        vpn.edit { if (usesVpn) putBoolean(sandbox.profile, true) else remove(sandbox.profile) }
    }

    override fun rename(sandbox: SharedSandbox, name: String) {
        val value = shared.getString(sandbox.profile, null) ?: return
        if (name.isBlank() || sandboxWithProfile(sandbox.profile)?.fireproofed == true) return
        shared.edit { putString(sandbox.profile, "${value.substringBefore('|')}|${name.trim()}") }
    }

    override fun isSupported(): Boolean = profiles.isSupported()

    override fun sandboxOf(tabId: String): String? = tabs.getString(tabId, null)

    @Synchronized
    override fun assign(tabId: String): String? {
        if (!isSupported()) return null
        sandboxOf(tabId)?.let { return it }
        val sandbox = newProfileName()
        tabs.edit { putString(tabId, sandbox) }
        return sandbox
    }

    override fun sharedSandboxes(): List<SharedSandbox> =
        shared.all.entries
            .mapNotNull { (profile, value) -> (value as? String)?.let { profile to it } }
            .sortedBy { (_, value) -> value.substringBefore('|').toLongOrNull() ?: 0 }
            .map { (profile, value) -> sandbox(profile, value) }

    override fun sharedSandboxOf(tabId: String): SharedSandbox? = sandboxOf(tabId)?.let { sandboxWithProfile(it) }

    private fun sandboxWithProfile(profile: String): SharedSandbox? = shared.getString(profile, null)?.let { sandbox(profile, it) }

    // A sandbox made for a fireproofed site carries the site as its name. One the user made stays theirs even if a site in it is fireproofed.
    private fun sandbox(profile: String, value: String): SharedSandbox {
        val name = value.substringAfter('|')
        return SharedSandbox(profile, name, fireproofed = sites.getString(name, null) == profile)
    }

    @Synchronized
    override fun share(tabId: String, name: String): SharedSandbox? {
        val profile = assign(tabId) ?: return null
        shared.edit { putString(profile, "${nextOrder()}|$name") }
        return sandboxWithProfile(profile)
    }

    override fun join(tabId: String, sandbox: SharedSandbox) {
        if (shared.contains(sandbox.profile)) tabs.edit { putString(tabId, sandbox.profile) }
    }

    override fun makePrivate(tabId: String) {
        tabs.edit { putString(tabId, newProfileName()) }
    }

    @Synchronized
    override fun deleteSharedSandbox(sandbox: SharedSandbox) {
        shared.edit { remove(sandbox.profile) }
        collapsed.edit { remove(sandbox.profile) }
        vpn.edit { remove(sandbox.profile) }
        val itsSites = sites.all.filterValues { it == sandbox.profile }.keys
        if (itsSites.isNotEmpty()) sites.edit { itsSites.forEach { remove(it) } }
        val members = tabs.all.filterValues { it == sandbox.profile }.keys
        if (members.isNotEmpty()) tabs.edit { members.forEach { remove(it) } }
    }

    override fun siteSandboxOf(site: String): SharedSandbox? = sites.getString(site, null)?.let { sandboxWithProfile(it) }

    @Synchronized
    override fun syncSiteSandboxes(sites: Set<String>) {
        val known = this.sites.all.keys
        (known - sites).forEach { forgetSite(it) }
        (sites - known).forEach { site ->
            val profile = newProfileName()
            shared.edit { putString(profile, "${nextOrder()}|$site") }
            this.sites.edit { putString(site, profile) }
        }
    }

    @Synchronized
    override fun adoptTabForSite(tabId: String, site: String) {
        val profile = assign(tabId) ?: return
        if (sites.getString(site, null) == profile) return
        forgetSite(site)
        if (!shared.contains(profile)) shared.edit { putString(profile, "${nextOrder()}|$site") }
        sites.edit { putString(site, profile) }
    }

    // Tabs in the sandbox keep its profile, so nothing a page is using disappears; it is deleted once they close.
    private fun forgetSite(site: String) {
        val profile = sites.getString(site, null) ?: return
        sites.edit { remove(site) }
        if (shared.getString(profile, null)?.substringAfter('|') == site) shared.edit { remove(profile) }
    }

    private fun nextOrder(): Long = (shared.all.values.mapNotNull { (it as? String)?.substringBefore('|')?.toLongOrNull() }.maxOrNull() ?: 0) + 1

    override fun openNextTabIn(sandbox: SharedSandbox) {
        nextTabSandbox = sandbox.profile
    }

    @Synchronized
    override fun claimChosenSandbox(newTabId: String) {
        val chosen = nextTabSandbox?.takeIf { shared.contains(it) }
        nextTabSandbox = null
        if (chosen != null) tabs.edit { putString(newTabId, chosen) }
    }

    override fun inherit(newTabId: String, sourceTabId: String) {
        val sandbox = sharedSandboxOf(sourceTabId) ?: return
        if (sandboxOf(newTabId) == null) tabs.edit { putString(newTabId, sandbox.profile) }
    }

    override fun leave(tabId: String) {
        if (tabs.contains(tabId)) tabs.edit { remove(tabId) }
    }

    private var missingLastTime = emptySet<String>()

    @Synchronized
    override fun forgetClosedTabs(openTabIds: Set<String>) {
        val missing = tabs.all.keys.filterNot { it.startsWith(CUSTOM_TAB_NAME_PREFIX) }.toSet() - openTabIds
        val closed = missing intersect missingLastTime
        missingLastTime = missing - closed
        if (closed.isNotEmpty()) tabs.edit { closed.forEach { remove(it) } }
    }

    @Synchronized
    override fun leaveAllExcept(keptTabIds: Set<String>) {
        val leaving = tabs.all.keys - keptTabIds
        if (leaving.isNotEmpty()) tabs.edit { leaving.forEach { remove(it) } }
        val stillUsed = tabs.all.values.toSet()
        val fireproofed = sites.all.values.toSet()
        val unused = shared.all.keys.filter { it !in stillUsed && it !in fireproofed }
        if (unused.isNotEmpty()) shared.edit { unused.forEach { remove(it) } }
    }

    override fun expectChildOf(openerTabId: String) {
        expectedChildSandbox = sandboxOf(openerTabId)
    }

    override fun adoptExpectedChild(tabId: String) {
        val sandbox = expectedChildSandbox ?: return
        expectedChildSandbox = null
        if (sandboxOf(tabId) == null) tabs.edit { putString(tabId, sandbox) }
    }

    override fun bind(webView: WebView, sandbox: String): Result<Unit> {
        if (!isSupported()) return Result.failure(IllegalStateException("This WebView cannot keep separate profiles"))
        return runCatching { profiles.bind(webView, sandbox) }
    }

    override fun cleanUp() {
        if (!isSupported()) return
        val inUse = tabs.all.values.filterIsInstance<String>().toSet() + shared.all.keys
        profiles.names().filter { it.startsWith(PROFILE_PREFIX) && it !in inUse }.forEach {
            // A Google session held in this storage is saved before its cookies go.
            googleSessions.beforeStoreCleared(it)
            profiles.deleteOrWipe(it)
        }
    }

    private fun newProfileName(): String = PROFILE_PREFIX + UUID.randomUUID().toString()

    companion object {
        private const val FILENAME = "com.duckduckgo.app.browser.sandbox.tabs.prefs"
        private const val VPN_FILENAME = "com.duckduckgo.app.browser.sandbox.vpn.prefs"
        private const val COLLAPSED_FILENAME = "com.duckduckgo.app.browser.sandbox.collapsed.prefs"
        private const val SITES_FILENAME = "com.duckduckgo.app.browser.sandbox.sites.prefs"
        private const val SHARED_FILENAME = "com.duckduckgo.app.browser.sandbox.shared.prefs"
        private const val DEFAULT_NAME = "Sandbox"
        const val PROFILE_PREFIX = "sandbox-"
    }
}

/**
 * The WebView profile calls that sandboxes need, behind an interface so the bookkeeping can be tested.
 */
interface SandboxProfiles {
    fun isSupported(): Boolean

    fun names(): List<String>

    fun bind(webView: WebView, profileName: String)

    /**
     * Removes the profile. A profile that this process has already loaded cannot be removed until the app
     * restarts, so its cookies and storage are emptied instead and the profile is removed on a later call.
     */
    fun deleteOrWipe(profileName: String)
}

@ContributesBinding(AppScope::class)
@SuppressLint("RequiresFeature")
class AndroidXSandboxProfiles @Inject constructor() : SandboxProfiles {

    override fun isSupported(): Boolean =
        WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE) &&
            WebViewFeature.isFeatureSupported(WebViewFeature.DELETE_BROWSING_DATA)

    override fun names(): List<String> = ProfileStore.getInstance().allProfileNames

    override fun bind(webView: WebView, profileName: String) {
        ProfileStore.getInstance().getOrCreateProfile(profileName)
        WebViewCompat.setProfile(webView, profileName)
    }

    override fun deleteOrWipe(profileName: String) {
        val store = ProfileStore.getInstance()
        val deleted = runCatching { store.deleteProfile(profileName) }.isSuccess
        if (deleted) return
        runCatching {
            val profile = store.getProfile(profileName) ?: return
            profile.cookieManager.removeAllCookies(null)
            profile.cookieManager.flush()
            WebStorageCompat.deleteBrowsingData(profile.webStorage) {}
        }.onFailure { logcat(WARN) { "Could not empty sandbox profile: ${it.message}" } }
    }
}

/**
 * Used where sandboxes do not apply, so no tab is ever in one.
 */
object NoTabSandboxes : TabSandboxes {
    override fun isSupported(): Boolean = false

    override fun sandboxOf(tabId: String): String? = null

    override fun assign(tabId: String): String? = null

    override fun sharedSandboxes(): List<SharedSandbox> = emptyList()

    override val changes: StateFlow<Int> = MutableStateFlow(0)

    override fun nextNameFor(url: String?): String = ""

    override fun rename(sandbox: SharedSandbox, name: String) = Unit

    override fun swapOrder(first: SharedSandbox, second: SharedSandbox) = Unit

    override fun isCollapsed(sandbox: SharedSandbox): Boolean = false

    override fun setCollapsed(sandbox: SharedSandbox, collapsed: Boolean) = Unit

    override fun usesVpn(sandbox: SharedSandbox): Boolean = false

    override fun setUsesVpn(sandbox: SharedSandbox, usesVpn: Boolean) = Unit

    override fun sharedSandboxOf(tabId: String): SharedSandbox? = null

    override fun share(tabId: String, name: String): SharedSandbox? = null

    override fun join(tabId: String, sandbox: SharedSandbox) = Unit

    override fun makePrivate(tabId: String) = Unit

    override fun deleteSharedSandbox(sandbox: SharedSandbox) = Unit

    override fun siteSandboxOf(site: String): SharedSandbox? = null

    override fun syncSiteSandboxes(sites: Set<String>) = Unit

    override fun adoptTabForSite(tabId: String, site: String) = Unit

    override fun openNextTabIn(sandbox: SharedSandbox) = Unit

    override fun claimChosenSandbox(newTabId: String) = Unit

    override fun inherit(newTabId: String, sourceTabId: String) = Unit

    override fun leave(tabId: String) = Unit

    override fun forgetClosedTabs(openTabIds: Set<String>) = Unit

    override fun leaveAllExcept(keptTabIds: Set<String>) = Unit

    override fun expectChildOf(openerTabId: String) = Unit

    override fun adoptExpectedChild(tabId: String) = Unit

    override fun bind(webView: WebView, sandbox: String): Result<Unit> =
        Result.failure(UnsupportedOperationException("Sandboxes are not available here"))

    override fun cleanUp() = Unit
}
