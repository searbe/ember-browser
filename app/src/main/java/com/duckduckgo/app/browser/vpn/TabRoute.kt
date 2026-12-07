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

import android.webkit.WebResourceRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * Keeps one tab on its route. The browser has one route at a time and it follows the tab on screen. A tab's
 * requests are held until its route is in force, and a tab left behind on the other route is put to sleep.
 */
class TabRoute(
    private val vpn: VpnController,
    private val tab: Tab,
) {
    /** What the keeper needs from the tab it looks after. */
    interface Tab {
        /** The route the tab should use now. */
        fun route(): Route

        fun isOnScreen(): Boolean

        /** The address of the page in the tab's WebView, or null if it has no WebView. */
        fun pageUrl(): String?

        fun hasWebView(): Boolean

        fun load(url: String)

        fun reload()

        /** Connections a page opened on its old route would live on, so it starts again in a new WebView. */
        fun reloadInNewWebView()

        fun destroyWebView()

        fun createWebView()

        /**
         * @param uses whether the tab is meant to use the VPN
         * @param live whether the VPN is the route in force
         * @param regionName the region connected to, once it is
         */
        fun showRoute(uses: Boolean, live: Boolean, regionName: String?)
    }

    private var bound = Route.DIRECT
    private var job: Job? = null

    // Set where pages make their requests, which is not the main thread.
    @Volatile
    private var heldRequests = false

    @Volatile
    private var heldPage: String? = null

    // The address of the page this tab showed when it was put to sleep.
    private var asleepAt: String? = null
    private var asleep = false

    /** Call when the tab gets a WebView. */
    fun onWebViewCreated(shown: Boolean) {
        bound = tab.route()
        if (shown) vpn.use(bound)
    }

    /**
     * Call when the tab is shown. Asks for the tab's route. Requests made before the route is in force are held
     * by [allows] and made again once it is.
     */
    fun onTabShown() {
        val route = tab.route()
        vpn.use(route)
        when {
            asleep -> wake()
            route != bound && tab.hasWebView() -> tab.reloadInNewWebView()
        }
    }

    /** Call for every request the page makes, on any thread. False means the request must not be made yet. */
    fun allows(request: WebResourceRequest): Boolean {
        val hasRoute = vpn.liveRoute.value == tab.route()
        if (!hasRoute) {
            heldRequests = true
            if (request.isForMainFrame) heldPage = request.url?.toString()
        }
        return hasRoute
    }

    fun start(scope: CoroutineScope) {
        job?.cancel()
        job = scope.launch {
            combine(vpn.wantedRoute, vpn.liveRoute, vpn.state) { wanted, live, state -> Triple(wanted, live, state) }
                .collect { (wanted, live, state) -> onRouteChanged(wanted, live, state) }
        }
    }

    private fun onRouteChanged(wanted: Route, live: Route?, state: VpnState) {
        val route = tab.route()
        val on = live == Route.VPN
        tab.showRoute(uses = route == Route.VPN, live = on, regionName = (state as? VpnState.On)?.regionName?.takeIf { on })

        if (live == route && (heldRequests || heldPage != null)) {
            val page = heldPage
            heldRequests = false
            heldPage = null
            if (page != null) tab.load(page) else tab.reload()
        }
        // A tab left running on the other route could open connections the gate never sees, such as web sockets.
        if (wanted != route && !tab.isOnScreen() && tab.hasWebView()) sleep()
    }

    private fun sleep() {
        asleepAt = tab.pageUrl()
        asleep = true
        tab.destroyWebView()
    }

    private fun wake() {
        val page = asleepAt
        asleep = false
        asleepAt = null
        tab.createWebView()
        if (!page.isNullOrBlank() && page != "about:blank") tab.load(page)
    }
}
