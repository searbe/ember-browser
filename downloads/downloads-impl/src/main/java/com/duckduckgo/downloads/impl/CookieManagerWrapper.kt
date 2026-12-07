/*
 * Copyright (c) 2022 DuckDuckGo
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

package com.duckduckgo.downloads.impl

import com.duckduckgo.browsermode.api.BrowserMode
import com.duckduckgo.common.utils.DispatcherProvider
import com.duckduckgo.cookies.api.CookieManagerProvider
import com.duckduckgo.di.scopes.AppScope
import dev.zacsweers.metro.ContributesBinding
import kotlinx.coroutines.runBlocking
import javax.inject.Inject

// This class is basically a convenience wrapper for easier testing
interface CookieManagerWrapper {
    /**
     * @param cookieProfile the WebView profile of a tab that has one of its own. When given, only that profile's
     * cookies are used: if the profile is gone, the download goes out without cookies.
     * @return the cookie stored for the given [url] in that cookie store, or null if none.
     */
    fun getCookie(url: String, browserMode: BrowserMode, cookieProfile: String? = null): String?
}

@ContributesBinding(AppScope::class)
class CookieManagerWrapperImpl @Inject constructor(
    private val cookieManagerProvider: CookieManagerProvider,
    private val dispatcherProvider: DispatcherProvider,
) : CookieManagerWrapper {
    override fun getCookie(url: String, browserMode: BrowserMode, cookieProfile: String?): String? {
        if (cookieProfile != null) {
            val profileCookies = cookieManagerProvider.forProfile(cookieProfile)
                ?: runBlocking(dispatcherProvider.main()) { cookieManagerProvider.forProfile(cookieProfile) }
            return profileCookies?.getCookie(url)
        }

        // Downloads run on a worker thread; the Fire manager (ProfileStore-backed, @UiThread) resolves
        // to null off-main until warmed, so fall back to the main thread only in that cold case.
        val cookieManager = cookieManagerProvider.forMode(browserMode)
            ?: runBlocking(dispatcherProvider.main()) { cookieManagerProvider.forMode(browserMode) }
        return cookieManager?.getCookie(url)
    }
}
