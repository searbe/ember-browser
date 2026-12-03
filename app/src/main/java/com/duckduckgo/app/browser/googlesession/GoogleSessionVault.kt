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

import android.content.SharedPreferences
import androidx.core.content.edit
import com.duckduckgo.data.store.api.SharedPreferencesProvider
import com.duckduckgo.di.scopes.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import javax.inject.Inject

/**
 * Keeps the user's Google session out of the browser's cookie stores. While the session is disconnected its
 * cookies exist only here, so no website and no Google page sees them. Connecting copies them into one cookie
 * store; disconnecting copies the refreshed cookies back and removes them from that store.
 */
interface GoogleSessionVault {
    /** Not empty while the session is connected. [DEFAULT_STORE] names the cookie store of tabs without storage of their own. */
    val connectedStores: StateFlow<Set<String>>

    /** The one cookie store that holds the session's cookies right now, or null when they are only saved here. */
    var liveStore: String?

    fun hasSession(): Boolean

    fun load(): List<StoredCookie>

    fun save(cookies: List<StoredCookie>)

    fun forget()

    fun setConnected(store: String, connected: Boolean)

    companion object {
        const val DEFAULT_STORE = "default"
    }
}

@ContributesBinding(AppScope::class)
@SingleIn(AppScope::class)
class RealGoogleSessionVault @Inject constructor(
    sharedPreferencesProvider: SharedPreferencesProvider,
) : GoogleSessionVault {

    private val preferences: SharedPreferences =
        sharedPreferencesProvider.getEncryptedSharedPreferences(FILENAME, multiprocess = false)
            ?: sharedPreferencesProvider.getSharedPreferences(FILENAME, multiprocess = false)

    private val _connectedStores = MutableStateFlow(preferences.getStringSet(KEY_CONNECTED, emptySet()).orEmpty().toSet())
    override val connectedStores: StateFlow<Set<String>> = _connectedStores.asStateFlow()

    override var liveStore: String?
        get() = preferences.getString(KEY_LIVE_STORE, null)
        set(value) = preferences.edit { if (value == null) remove(KEY_LIVE_STORE) else putString(KEY_LIVE_STORE, value) }

    override fun hasSession(): Boolean = preferences.contains(KEY_COOKIES)

    override fun load(): List<StoredCookie> {
        val json = preferences.getString(KEY_COOKIES, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(json)
            (0 until array.length()).map { array.getJSONObject(it) }.map { StoredCookie(it.getString("url"), it.getString("line")) }
        }.getOrDefault(emptyList())
    }

    override fun save(cookies: List<StoredCookie>) {
        val array = JSONArray()
        cookies.forEach { array.put(JSONObject().put("url", it.url).put("line", it.line)) }
        preferences.edit { putString(KEY_COOKIES, array.toString()) }
    }

    override fun forget() {
        preferences.edit { remove(KEY_COOKIES) }
    }

    @Synchronized
    override fun setConnected(store: String, connected: Boolean) {
        val updated = if (connected) _connectedStores.value + store else _connectedStores.value - store
        if (updated == _connectedStores.value) return
        preferences.edit { putStringSet(KEY_CONNECTED, updated) }
        _connectedStores.value = updated
    }

    companion object {
        private const val FILENAME = "com.duckduckgo.app.browser.googlesession.vault"
        private const val KEY_COOKIES = "KEY_COOKIES"
        private const val KEY_CONNECTED = "KEY_CONNECTED_STORES"
        private const val KEY_LIVE_STORE = "KEY_LIVE_STORE"
    }
}
