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
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject

/**
 * Keeps the one Google session in step across cookie stores.
 *
 * Google replaces some session cookies while the session is in use, and two copies that change separately can
 * be rejected. So the session's cookies are only ever in one store at a time. Several stores can be connected,
 * and the cookies follow the user: when a tab in another connected store is shown, they are saved, removed
 * from the store they were in and put into that tab's store. They are also saved before anything deletes them.
 *
 * A sandbox's cookie store can only be looked up on the main thread, so call these from there when a sandbox
 * may be involved. Off the main thread such a store is skipped and the last saved copy is used.
 */
interface GoogleSessions {
    /** Names of the cookie stores the session is connected to. */
    val connectedStores: StateFlow<Set<String>>

    fun hasSavedSession(): Boolean

    /**
     * Connects [store] and moves the session into it. Without a saved session this only records that the
     * store's Google cookies now belong to the session, so they are saved from then on.
     *
     * @return false if the cookie store could not be reached
     */
    fun connect(store: String): Boolean

    /**
     * Saves the session if [store] holds it and removes every Google cookie from [store].
     *
     * @param forget also delete the saved session and disconnect every other store, so the next connection
     * starts with Google's sign-in page
     */
    fun disconnect(store: String, forget: Boolean)

    /** Call when a tab that uses [store] is shown. Moves the session there if the store is connected. */
    fun onStoreShown(store: String)

    /** Saves the session as it is now. */
    fun saveNow()

    /** Call before [store] is emptied or deleted. Saves the session if the store holds it, and disconnects it. */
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

    override val connectedStores: StateFlow<Set<String>> = vault.connectedStores

    override fun hasSavedSession(): Boolean = vault.hasSession()

    @Synchronized
    override fun connect(store: String): Boolean {
        if (!moveTo(store)) return false
        vault.setConnected(store, true)
        return true
    }

    @Synchronized
    override fun disconnect(store: String, forget: Boolean) {
        takeOutOf(store)
        if (forget) {
            vault.liveStore?.let { takeOutOf(it) }
            vault.forget()
            vault.connectedStores.value.forEach { vault.setConnected(it, false) }
        } else {
            vault.setConnected(store, false)
        }
    }

    @Synchronized
    override fun onStoreShown(store: String) {
        if (store in vault.connectedStores.value) moveTo(store)
    }

    @Synchronized
    override fun saveNow() {
        vault.liveStore?.let { cookieManager(it) }?.let { save(it) }
    }

    @Synchronized
    override fun beforeStoreCleared(store: String) {
        if (store !in vault.connectedStores.value && vault.liveStore != store) return
        takeOutOf(store)
        vault.setConnected(store, false)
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
}
