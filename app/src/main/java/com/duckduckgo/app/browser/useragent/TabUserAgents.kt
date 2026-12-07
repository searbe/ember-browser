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

package com.duckduckgo.app.browser.useragent

import android.content.SharedPreferences
import androidx.core.content.edit
import com.duckduckgo.data.store.api.SharedPreferencesProvider
import com.duckduckgo.di.scopes.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import javax.inject.Inject

/**
 * A browser the user can make a tab present itself as.
 */
enum class UserAgentOverride {
    CHROME_ANDROID,
    FIREFOX_ANDROID,
    SAFARI_IPHONE,
    CHROME_DESKTOP,
    FIREFOX_DESKTOP,
    SAFARI_MAC,
    ;

    /**
     * @param defaultUserAgent the WebView's own user agent. Chrome strings copy its Chrome version, because sites
     * feature-detect against the engine that is really rendering them.
     */
    fun userAgentString(defaultUserAgent: String): String {
        val chromeVersion = CHROME_VERSION_REGEX.find(defaultUserAgent)?.groupValues?.get(1) ?: FALLBACK_CHROME_VERSION
        val chrome = "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$chromeVersion.0.0.0"
        return when (this) {
            CHROME_ANDROID -> "Mozilla/5.0 (Linux; Android 10; K) $chrome Mobile Safari/537.36"
            CHROME_DESKTOP -> "Mozilla/5.0 (Windows NT 10.0; Win64; x64) $chrome Safari/537.36"
            FIREFOX_ANDROID -> "Mozilla/5.0 (Android 16; Mobile; rv:$FIREFOX_VERSION) Gecko/$FIREFOX_VERSION Firefox/$FIREFOX_VERSION"
            FIREFOX_DESKTOP -> "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:$FIREFOX_VERSION) Gecko/20100101 Firefox/$FIREFOX_VERSION"
            SAFARI_IPHONE ->
                "Mozilla/5.0 (iPhone; CPU iPhone OS 18_6 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) " +
                    "Version/$SAFARI_VERSION Mobile/15E148 Safari/604.1"
            SAFARI_MAC ->
                "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) " +
                    "Version/$SAFARI_VERSION Safari/605.1.15"
        }
    }

    private companion object {
        val CHROME_VERSION_REGEX = Regex("Chrome/(\\d+)")
        const val FALLBACK_CHROME_VERSION = "140"

        // Firefox and Safari have no version here to copy, so these are fixed and will age.
        const val FIREFOX_VERSION = "147.0"
        const val SAFARI_VERSION = "26.1"
    }
}

/**
 * The user agent each tab was told to use. A choice belongs to the tab, not to a website: every request and
 * script in that tab sees it, whatever site the tab is on, until the user changes it back.
 */
interface TabUserAgents {
    fun overrideFor(tabId: String): UserAgentOverride?

    /** @param override null goes back to the default user agent */
    fun setOverrideFor(tabId: String, override: UserAgentOverride?)
}

@ContributesBinding(AppScope::class)
@SingleIn(AppScope::class)
class RealTabUserAgents @Inject constructor(
    sharedPreferencesProvider: SharedPreferencesProvider,
) : TabUserAgents {

    private val preferences: SharedPreferences =
        sharedPreferencesProvider.getSharedPreferences(FILENAME, multiprocess = false)

    override fun overrideFor(tabId: String): UserAgentOverride? =
        preferences.getString(tabId, null)?.let { name -> UserAgentOverride.entries.firstOrNull { it.name == name } }

    override fun setOverrideFor(tabId: String, override: UserAgentOverride?) {
        preferences.edit {
            if (override == null) remove(tabId) else putString(tabId, override.name)
        }
    }

    companion object {
        private const val FILENAME = "com.duckduckgo.app.browser.useragent.tabs.prefs"
    }
}
