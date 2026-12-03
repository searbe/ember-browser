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
import androidx.webkit.ProfileStore
import androidx.webkit.WebStorageCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.duckduckgo.app.browser.googlesession.GoogleSessions
import com.duckduckgo.data.store.api.SharedPreferencesProvider
import com.duckduckgo.di.scopes.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import logcat.LogPriority.WARN
import logcat.logcat
import java.util.UUID
import javax.inject.Inject

/**
 * Sandboxed tabs. A sandboxed tab keeps its cookies and site storage in a WebView profile of its own, so other
 * tabs cannot see them, and they are deleted when the tab closes or leaves the sandbox.
 *
 * A tab opened by a sandboxed tab (a pop-up, for example a sign-in window) shares its opener's sandbox, because
 * the two pages have to be able to talk to each other. The sandbox goes when the last tab using it does.
 *
 * Only regular-mode tabs are sandboxed. Fire tabs already have a profile that is burned with them.
 */
interface TabSandboxes {
    /** Whether this device's WebView can keep separate profiles and wipe them. */
    fun isSupported(): Boolean

    /** @return the name of the sandbox the tab is in, or null */
    fun sandboxOf(tabId: String): String?

    /** Puts the tab in a new, empty sandbox. The caller must give the tab a new WebView. */
    fun enter(tabId: String): String

    /**
     * Takes the tab out of its sandbox, because the user asked or because the tab closed. The sandbox's data is
     * deleted by [cleanUp] once no tab uses it.
     */
    fun leave(tabId: String)

    /** Takes every tab except [keptTabIds] out of its sandbox. */
    fun leaveAllExcept(keptTabIds: Set<String>)

    /** Call when [openerTabId] is about to open a new tab that must share its sandbox. */
    fun expectChildOf(openerTabId: String)

    /** Call for a tab that was opened by another tab. Joins it to the sandbox announced by [expectChildOf]. */
    fun adoptExpectedChild(tabId: String)

    /** Binds [webView] to [sandbox]. Must be the first thing done to the WebView. */
    @UiThread
    fun bind(webView: WebView, sandbox: String): Result<Unit>

    /** Deletes the data of every sandbox that no tab is in. Call after the WebViews that used it are destroyed. */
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

    private val preferences: SharedPreferences =
        sharedPreferencesProvider.getSharedPreferences(FILENAME, multiprocess = false)

    private var expectedChildSandbox: String? = null

    override fun isSupported(): Boolean = profiles.isSupported()

    override fun sandboxOf(tabId: String): String? = preferences.getString(tabId, null)

    override fun enter(tabId: String): String {
        val sandbox = PROFILE_PREFIX + UUID.randomUUID().toString()
        preferences.edit { putString(tabId, sandbox) }
        return sandbox
    }

    override fun leave(tabId: String) {
        if (preferences.contains(tabId)) preferences.edit { remove(tabId) }
    }

    override fun leaveAllExcept(keptTabIds: Set<String>) {
        val leaving = preferences.all.keys - keptTabIds
        if (leaving.isNotEmpty()) preferences.edit { leaving.forEach { remove(it) } }
    }

    override fun expectChildOf(openerTabId: String) {
        expectedChildSandbox = sandboxOf(openerTabId)
    }

    override fun adoptExpectedChild(tabId: String) {
        val sandbox = expectedChildSandbox ?: return
        expectedChildSandbox = null
        if (sandboxOf(tabId) == null) preferences.edit { putString(tabId, sandbox) }
    }

    override fun bind(webView: WebView, sandbox: String): Result<Unit> {
        if (!isSupported()) return Result.failure(IllegalStateException("This WebView cannot keep separate profiles"))
        return runCatching { profiles.bind(webView, sandbox) }
    }

    override fun cleanUp() {
        if (!isSupported()) return
        val inUse = preferences.all.values.filterIsInstance<String>().toSet()
        profiles.names().filter { it.startsWith(PROFILE_PREFIX) && it !in inUse }.forEach {
            // A connected Google session is saved before its cookies go with the sandbox.
            googleSessions.beforeStoreCleared(it)
            profiles.deleteOrWipe(it)
        }
    }

    companion object {
        private const val FILENAME = "com.duckduckgo.app.browser.sandbox.tabs.prefs"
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

    override fun enter(tabId: String): String = throw UnsupportedOperationException("Sandboxes are not available here")

    override fun leave(tabId: String) = Unit

    override fun leaveAllExcept(keptTabIds: Set<String>) = Unit

    override fun expectChildOf(openerTabId: String) = Unit

    override fun adoptExpectedChild(tabId: String) = Unit

    override fun bind(webView: WebView, sandbox: String): Result<Unit> =
        Result.failure(UnsupportedOperationException("Sandboxes are not available here"))

    override fun cleanUp() = Unit
}
