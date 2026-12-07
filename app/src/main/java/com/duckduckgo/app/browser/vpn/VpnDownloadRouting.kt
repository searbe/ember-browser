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

import com.duckduckgo.app.browser.sandbox.TabSandboxes
import com.duckduckgo.di.scopes.AppScope
import com.duckduckgo.downloads.impl.DownloadRouting
import com.duckduckgo.downloads.impl.NoDownloadRouting
import dev.zacsweers.metro.ContributesBinding
import javax.inject.Inject

/**
 * The route the request being made on this thread must take, where that differs from the route of the tab on
 * screen. The app's proxy selector reads it when the request connects.
 */
object RequestRoute {
    private val route = ThreadLocal<Route?>()

    val current: Route? get() = route.get()

    fun <T> on(wanted: Route, request: () -> T): T {
        val before = route.get()
        route.set(wanted)
        try {
            return request()
        } finally {
            route.set(before)
        }
    }
}

/**
 * A download from a sandbox goes the way that sandbox goes, whichever tab is on screen when it connects,
 * resumes or tries again. A download from any other tab goes direct.
 */
@ContributesBinding(AppScope::class, replaces = [NoDownloadRouting::class])
class VpnDownloadRouting @Inject constructor(
    private val sandboxes: TabSandboxes,
) : DownloadRouting {
    override fun <T> forDownloadFrom(cookieProfile: String?, request: () -> T): T {
        val sandbox = sandboxes.sharedSandboxes().firstOrNull { it.profile == cookieProfile }
        val route = if (sandbox != null && sandboxes.usesVpn(sandbox)) Route.VPN else Route.DIRECT
        return RequestRoute.on(route, request)
    }
}
