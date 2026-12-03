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

package com.duckduckgo.app.browser.googlesession

import android.net.Uri
import android.webkit.CookieManager
import androidx.core.net.toUri
import com.duckduckgo.browsermode.api.BrowserMode
import com.duckduckgo.cookies.api.CookieManagerProvider
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import javax.inject.Inject

enum class GoogleSessionState {
    /** Nothing on the page asks for a Google sign-in, or the WebView cannot do this. */
    HIDDEN,

    /** The page offers or is a Google sign-in, and the session is not connected. */
    AVAILABLE,

    /** Google's cookies are in this tab's cookie store. Shown on every page so they can always be removed. */
    CONNECTED,
}

/**
 * One tab's view of the Google session: notices when a page asks for a Google sign-in, and connects or
 * disconnects the session for the cookie store that the tab uses.
 */
class GoogleSessionController @Inject constructor(
    private val vault: GoogleSessionVault,
    private val cookies: GoogleCookies,
    private val cookieManagerProvider: CookieManagerProvider,
) {
    private var store: String = GoogleSessionVault.DEFAULT_STORE
    private var supported = false

    @Volatile
    private var currentHost: String? = null
    private val signInSeen = MutableStateFlow(false)
    private val attached = MutableStateFlow(0)

    val state: Flow<GoogleSessionState> = combine(vault.connectedStores, signInSeen, attached) { connected, seen, _ ->
        when {
            !supported -> GoogleSessionState.HIDDEN
            store in connected -> GoogleSessionState.CONNECTED
            seen -> GoogleSessionState.AVAILABLE
            else -> GoogleSessionState.HIDDEN
        }
    }

    /**
     * @param profile the WebView profile of a tab that has its own cookie store, or null for the shared one
     * @param available false where the session must never be offered, such as Fire tabs
     */
    fun attach(profile: String?, available: Boolean) {
        store = profile ?: GoogleSessionVault.DEFAULT_STORE
        supported = available && cookies.isSupported()
        attached.value += 1
    }

    fun onMainFrameNavigation(url: String?) {
        val host = url?.toUri()?.host
        if (host == currentHost) return
        currentHost = host
        signInSeen.value = host == GoogleDomains.ACCOUNTS_HOST
    }

    /** Call for every request the page makes. May be called on any thread. */
    fun onResourceRequested(url: Uri) {
        if (isSignInResource(url)) signInSeen.value = true
    }

    fun hasSavedSession(): Boolean = vault.hasSession()

    /**
     * Puts the saved session, if there is one, into this tab's cookie store. Without a saved session this only
     * records that Google's cookies now belong to the session, so the next disconnect saves them.
     *
     * @return false if the cookie store could not be reached
     */
    fun connect(): Boolean {
        val cookieManager = cookieManager() ?: return false
        if (vault.hasSession()) cookies.restore(cookieManager, vault.load())
        vault.setConnected(store, true)
        return true
    }

    /**
     * Saves the session as it is now and removes every Google cookie from this tab's cookie store. If the user
     * signed out of Google while connected there is nothing worth saving, and the earlier copy is kept.
     *
     * @param forget also delete the saved session, so the next connection starts with Google's sign-in page
     */
    fun disconnect(forget: Boolean) {
        cookieManager()?.let { cookieManager ->
            val current = cookies.capture(cookieManager)
            if (current.any { it.name in GoogleDomains.sessionCookieNames }) vault.save(current)
            cookies.deleteAll(cookieManager)
        }
        if (forget) vault.forget()
        vault.setConnected(store, false)
    }

    private fun cookieManager(): CookieManager? =
        if (store == GoogleSessionVault.DEFAULT_STORE) {
            cookieManagerProvider.forMode(BrowserMode.REGULAR)
        } else {
            cookieManagerProvider.forProfile(store)
        }

    companion object {
        fun isSignInResource(url: Uri): Boolean =
            url.host == GoogleDomains.ACCOUNTS_HOST && (url.path?.startsWith("/gsi/") == true || url.path?.startsWith("/o/oauth2/") == true)
    }
}
