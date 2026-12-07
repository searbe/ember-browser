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

package com.duckduckgo.app.browser.payments

import android.content.SharedPreferences
import androidx.core.content.edit
import androidx.core.net.toUri
import com.duckduckgo.common.utils.extensions.toTldPlusOneOrSelf
import com.duckduckgo.data.store.api.SharedPreferencesProvider
import com.duckduckgo.di.scopes.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import javax.inject.Inject

/**
 * Sites where the user has turned on the web Payment Request API, which Google Pay on the web uses. It is off
 * everywhere else, because the API lets a page learn about and open the payment apps installed on the device.
 *
 * Like site permissions, a choice is forgotten when the site's data is cleared, unless the site is fireproofed.
 */
interface PaymentRequestSites {
    fun isEnabledFor(url: String?): Boolean

    fun setEnabledFor(url: String, enabled: Boolean)

    fun clear(domains: Set<String>)

    fun clearAllExcept(keptDomains: Set<String>)
}

@ContributesBinding(AppScope::class)
@SingleIn(AppScope::class)
class RealPaymentRequestSites @Inject constructor(
    sharedPreferencesProvider: SharedPreferencesProvider,
) : PaymentRequestSites {

    private val preferences: SharedPreferences =
        sharedPreferencesProvider.getSharedPreferences(FILENAME, multiprocess = false)

    @Volatile
    private var sites: Set<String> = preferences.getStringSet(KEY_SITES, emptySet()).orEmpty().toSet()

    override fun isEnabledFor(url: String?): Boolean = siteKey(url)?.let { it in sites } ?: false

    override fun setEnabledFor(url: String, enabled: Boolean) {
        val key = siteKey(url) ?: return
        store(if (enabled) sites + key else sites - key)
    }

    override fun clear(domains: Set<String>) {
        val keys = domains.map { it.toTldPlusOneOrSelf() }.toSet()
        store(sites - keys)
    }

    override fun clearAllExcept(keptDomains: Set<String>) {
        val keys = keptDomains.map { it.toTldPlusOneOrSelf() }.toSet()
        store(sites.intersect(keys))
    }

    @Synchronized
    private fun store(updated: Set<String>) {
        if (updated == sites) return
        preferences.edit { putStringSet(KEY_SITES, updated) }
        sites = updated
    }

    private fun siteKey(url: String?): String? {
        val uri = url?.toUri() ?: return null
        if (uri.scheme != "https") return null
        return uri.host?.toTldPlusOneOrSelf()
    }

    companion object {
        private const val FILENAME = "com.duckduckgo.app.browser.payments.prefs"
        private const val KEY_SITES = "KEY_PAYMENT_REQUEST_SITES"
    }
}
