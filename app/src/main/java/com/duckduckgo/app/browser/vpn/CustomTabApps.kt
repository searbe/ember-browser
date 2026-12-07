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
 * The apps that have opened pages in a custom tab, and which of them have their pages sent through the VPN.
 *
 * A custom tab is not in a sandbox the user can put a shield on, so the choice is made per app: a page opened
 * from a chosen app uses the VPN, whatever the page is.
 */
interface CustomTabApps {
    /** Package names of the apps seen so far, in alphabetical order. */
    fun seen(): List<String>

    /** Call when [packageName] opens a custom tab. */
    fun noteOpenedBy(packageName: String)

    fun usesVpn(packageName: String?): Boolean

    fun setUsesVpn(packageName: String, usesVpn: Boolean)
}

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class RealCustomTabApps @Inject constructor(
    sharedPreferencesProvider: SharedPreferencesProvider,
) : CustomTabApps {

    // Package name to whether its pages use the VPN.
    private val preferences: SharedPreferences = sharedPreferencesProvider.getSharedPreferences(FILENAME, multiprocess = false)

    override fun seen(): List<String> = preferences.all.keys.sorted()

    override fun noteOpenedBy(packageName: String) {
        if (packageName.isNotBlank() && !preferences.contains(packageName)) preferences.edit { putBoolean(packageName, false) }
    }

    override fun usesVpn(packageName: String?): Boolean = packageName != null && preferences.getBoolean(packageName, false)

    override fun setUsesVpn(packageName: String, usesVpn: Boolean) {
        preferences.edit { putBoolean(packageName, usesVpn) }
    }

    private companion object {
        const val FILENAME = "com.duckduckgo.app.browser.vpn.customtabapps"
    }
}
