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

package com.duckduckgo.app.browser.vpn

import android.content.SharedPreferences
import androidx.core.content.edit
import com.duckduckgo.data.store.api.SharedPreferencesProvider
import com.duckduckgo.di.scopes.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import javax.inject.Inject

/**
 * The VPN login and choices. Everything is kept in preferences encrypted with a key from the Android keystore,
 * and nothing is kept at all where encrypted preferences are not available: a password is never written in
 * the clear.
 */
interface VpnAccountStore {
    /** False where the device cannot keep the login encrypted. */
    val canStore: Boolean

    val username: String?

    fun login(): Pair<String, String>?

    fun saveLogin(username: String, password: String)

    /** Removes the login, the token and any pasted config. */
    fun forgetLogin()

    /** A WireGuard config pasted in from any provider. While there is one it is used and the login is not. */
    val config: String?

    /** Keeps [config] and removes the login, so there is one way in at a time. */
    fun saveConfig(config: String)

    /** A sign-in token from the last day, or null. */
    var token: String?

    var regionId: String?
    var regionName: String?
}

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class EncryptedVpnAccountStore @Inject constructor(
    sharedPreferencesProvider: SharedPreferencesProvider,
) : VpnAccountStore {

    private val preferences: SharedPreferences? = sharedPreferencesProvider.getEncryptedSharedPreferences(FILENAME, multiprocess = false)

    override val canStore: Boolean get() = preferences != null

    override val username: String? get() = preferences?.getString(KEY_USERNAME, null)

    override fun login(): Pair<String, String>? {
        val username = preferences?.getString(KEY_USERNAME, null) ?: return null
        val password = preferences.getString(KEY_PASSWORD, null) ?: return null
        return username to password
    }

    override fun saveLogin(username: String, password: String) {
        preferences?.edit {
            putString(KEY_USERNAME, username)
            putString(KEY_PASSWORD, password)
            remove(KEY_TOKEN)
            remove(KEY_TOKEN_TIME)
            remove(KEY_CONFIG)
        }
    }

    override val config: String? get() = preferences?.getString(KEY_CONFIG, null)

    override fun saveConfig(config: String) {
        preferences?.edit {
            putString(KEY_CONFIG, config)
            remove(KEY_USERNAME)
            remove(KEY_PASSWORD)
            remove(KEY_TOKEN)
            remove(KEY_TOKEN_TIME)
        }
    }

    override fun forgetLogin() {
        preferences?.edit {
            remove(KEY_USERNAME)
            remove(KEY_PASSWORD)
            remove(KEY_TOKEN)
            remove(KEY_TOKEN_TIME)
            remove(KEY_CONFIG)
        }
    }

    override var token: String?
        get() {
            val savedAt = preferences?.getLong(KEY_TOKEN_TIME, 0) ?: return null
            if (System.currentTimeMillis() - savedAt > TOKEN_LIFETIME_MS) return null
            return preferences.getString(KEY_TOKEN, null)
        }
        set(value) {
            preferences?.edit {
                if (value == null) {
                    remove(KEY_TOKEN)
                    remove(KEY_TOKEN_TIME)
                } else {
                    putString(KEY_TOKEN, value)
                    putLong(KEY_TOKEN_TIME, System.currentTimeMillis())
                }
            }
        }

    override var regionId: String?
        get() = preferences?.getString(KEY_REGION_ID, null)
        set(value) {
            preferences?.edit { putString(KEY_REGION_ID, value) }
        }

    override var regionName: String?
        get() = preferences?.getString(KEY_REGION_NAME, null)
        set(value) {
            preferences?.edit { putString(KEY_REGION_NAME, value) }
        }

    private companion object {
        const val FILENAME = "com.duckduckgo.app.browser.vpn.account"
        const val KEY_USERNAME = "USERNAME"
        const val KEY_PASSWORD = "PASSWORD"
        const val KEY_TOKEN = "TOKEN"
        const val KEY_TOKEN_TIME = "TOKEN_TIME"
        const val KEY_REGION_ID = "REGION_ID"
        const val KEY_REGION_NAME = "REGION_NAME"
        const val KEY_CONFIG = "CONFIG"

        // The provider's tokens last a day. A fresh one is fetched a little early.
        const val TOKEN_LIFETIME_MS = 20L * 60 * 60 * 1000
    }
}
