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

package com.duckduckgo.downloads.impl

import com.duckduckgo.di.scopes.AppScope
import dev.zacsweers.metro.ContributesBinding
import javax.inject.Inject

/**
 * Lets whatever decides how the app reaches the network know whose request a download is making. A download
 * belongs to the tab that started it, not to the tab on screen while it runs.
 */
interface DownloadRouting {
    /**
     * Makes [request] on this thread, on the route of the tab the download came from.
     *
     * @param cookieProfile the WebView profile of that tab, or null if it has none of its own
     */
    fun <T> forDownloadFrom(cookieProfile: String?, request: () -> T): T
}

@ContributesBinding(AppScope::class)
class NoDownloadRouting @Inject constructor() : DownloadRouting {
    override fun <T> forDownloadFrom(cookieProfile: String?, request: () -> T): T = request()
}
