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

import android.webkit.CookieManager
import androidx.lifecycle.LifecycleOwner
import com.duckduckgo.app.lifecycle.MainProcessLifecycleObserver
import com.duckduckgo.browsermode.api.BrowserMode
import com.duckduckgo.cookies.api.CookieManagerProvider
import com.duckduckgo.di.scopes.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject

/**
 * Keeps the one Google session and decides which cookie store holds it.
 *
 * Every tab has a cookie store of its own, so the session cannot simply sit in a store the tabs share. While
 * the user has it connected, its cookies follow them: when a tab is shown, they are saved, removed from the
 * store they were in and put into that tab's store. They are only ever in one store, because Google replaces
 * some of them while the session is in use and two copies that change separately can be rejected. They are
 * also saved before anything deletes them.
 *
 * A tab's cookie store can only be looked up on the main thread, so call these from there. Off the main
 * thread a store that has not been used yet is skipped and the last saved copy is used.
 */
interface GoogleSessions {
    /** Whether the user has the session connected. */
    val connected: Flow<Boolean>

    fun isConnected(): Boolean

    fun hasSavedSession(): Boolean

    /**
     * Connects the session and puts it into [store]. Without a saved session this only records that the
     * store's Google cookies now belong to the session, so they are saved from then on.
     *
     * @return false if the cookie store could not be reached
     */
    fun connect(store: String): Boolean

    /**
     * Saves the session and removes every Google cookie from the store that holds it and from [store].
     *
     * @param forget also delete the saved session, so the next connection starts with Google's sign-in page
     */
    fun disconnect(store: String, forget: Boolean)

    /** Call when a tab that uses [store] is shown. Moves the session there while it is connected. */
    fun onStoreShown(store: String)

    /** Saves the session as it is now. */
    fun saveNow()

    /** Call before [store] is emptied or deleted. Saves the session if the store holds it. */
    fun beforeStoreCleared(store: String)
}

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class, binding = binding<GoogleSessions>())
@ContributesIntoSet(scope = AppScope::class, binding = binding<MainProcessLifecycleObserver>())
class RealGoogleSessions @Inject constructor(
    private val vault: GoogleSessionVault,
    private val cookies: GoogleCookies,
    private val cookieManagerProvider: CookieManagerProvider,
) : GoogleSessions, MainProcessLifecycleObserver {

    override val connected: Flow<Boolean> = vault.connectedStores.map { it.isNotEmpty() }

    override fun isConnected(): Boolean = vault.connectedStores.value.isNotEmpty()

    override fun hasSavedSession(): Boolean = vault.hasSession()

    @Synchronized
    override fun connect(store: String): Boolean {
        if (!moveTo(store)) return false
        vault.setConnected(CONNECTED, true)
        return true
    }

    @Synchronized
    override fun disconnect(store: String, forget: Boolean) {
        vault.liveStore?.let { takeOutOf(it) }
        takeOutOf(store)
        if (forget) vault.forget()
        vault.connectedStores.value.forEach { vault.setConnected(it, false) }
    }

    @Synchronized
    override fun onStoreShown(store: String) {
        if (vault.connectedStores.value.isNotEmpty()) moveTo(store)
    }

    @Synchronized
    override fun saveNow() {
        vault.liveStore?.let { cookieManager(it) }?.let { save(it) }
    }

    @Synchronized
    override fun beforeStoreCleared(store: String) {
        if (vault.liveStore == store) takeOutOf(store)
    }

    // The app going to the background is the last moment the session is sure to be readable.
    override fun onStop(owner: LifecycleOwner) {
        saveNow()
    }

    private fun moveTo(store: String): Boolean {
        val target = cookieManager(store) ?: return false
        val current = vault.liveStore
        if (current == store) return true
        if (current != null) takeOutOf(current)
        if (vault.hasSession()) cookies.restore(target, vault.load())
        vault.liveStore = store
        return true
    }

    private fun takeOutOf(store: String) {
        val holdsSession = vault.liveStore == store
        cookieManager(store)?.let {
            if (holdsSession) save(it)
            cookies.deleteAll(it)
        }
        if (holdsSession) vault.liveStore = null
    }

    // If the user signed out of Google while connected there is nothing worth saving, and the earlier copy is kept.
    private fun save(cookieManager: CookieManager) {
        val current = cookies.capture(cookieManager)
        if (current.any { it.name in GoogleDomains.sessionCookieNames }) vault.save(current)
    }

    private fun cookieManager(store: String): CookieManager? =
        if (store == GoogleSessionVault.DEFAULT_STORE) {
            cookieManagerProvider.forMode(BrowserMode.REGULAR)
        } else {
            cookieManagerProvider.forProfile(store)
        }

    private companion object {
        // The vault used to record a connection per cookie store. Any entry means connected.
        const val CONNECTED = "connected"
    }
}
