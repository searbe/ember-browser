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
import androidx.core.net.toUri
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
    private val sessions: GoogleSessions,
    private val cookies: GoogleCookies,
) {
    private var store: String = GoogleSessionVault.DEFAULT_STORE
    private var supported = false

    @Volatile
    private var currentHost: String? = null
    private val signInSeen = MutableStateFlow(false)
    private val attached = MutableStateFlow(0)

    val state: Flow<GoogleSessionState> = combine(sessions.connectedStores, signInSeen, attached) { connected, seen, _ ->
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

    fun hasSavedSession(): Boolean = sessions.hasSavedSession()

    /**
     * Call when the tab is shown. The session's cookies are only ever in one cookie store, so if this tab's
     * store is connected and another one holds them, they are moved here.
     */
    fun onTabShown() {
        if (supported) sessions.onStoreShown(store)
    }

    /** @return false if the tab's cookie store could not be reached */
    fun connect(): Boolean = sessions.connect(store)

    /** @param forget also delete the saved session, so the next connection starts with Google's sign-in page */
    fun disconnect(forget: Boolean) = sessions.disconnect(store, forget)

    companion object {
        fun isSignInResource(url: Uri): Boolean =
            url.host == GoogleDomains.ACCOUNTS_HOST && (url.path?.startsWith("/gsi/") == true || url.path?.startsWith("/o/oauth2/") == true)
    }
}
