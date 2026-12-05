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

import android.annotation.SuppressLint
import androidx.annotation.MainThread
import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewFeature
import com.duckduckgo.di.scopes.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import logcat.LogPriority.WARN
import logcat.logcat
import tunnel.Tunnel
import java.net.InetSocketAddress
import javax.inject.Inject

/**
 * Routes the browser through a WireGuard tunnel the app carries itself, leaving the system's VPN slot to
 * whatever holds it. The tunnel is reached through a proxy on the loopback address. Every WebView is pointed
 * at that proxy, and [proxy] tells the rest of the app where to send its own requests.
 *
 * While the browser is meant to be on the tunnel it never has an ordinary route: before the tunnel is up, and
 * if it cannot be brought up, the proxy is one that refuses every connection, so pages fail to load.
 */
interface BrowserTunnel {
    fun isSupported(): Boolean

    /** Where requests have to be sent while the browser is on the tunnel, or null while it is not. */
    val proxy: InetSocketAddress?

    /** Cuts the browser off from the network until [bringUp] succeeds or [takeDown] is called. */
    @MainThread
    fun block()

    /** @param config a WireGuard configuration in the usual wg-quick form */
    @MainThread
    fun bringUp(config: String): Result<Unit>

    /** Puts the browser back on the ordinary route. */
    @MainThread
    fun takeDown()

    /** @return a new key pair as private to public, both in base64 */
    fun newKeyPair(): Pair<String, String>
}

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
@SuppressLint("RequiresFeature")
class WireGuardBrowserTunnel @Inject constructor() : BrowserTunnel {

    @Volatile
    override var proxy: InetSocketAddress? = null
        private set

    override fun isSupported(): Boolean = WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)

    override fun block() {
        Tunnel.stop()
        route(REFUSING_PROXY)
    }

    override fun bringUp(config: String): Result<Unit> = runCatching {
        check(isSupported()) { "This WebView cannot be given a proxy" }
        val address = Tunnel.start(config, "127.0.0.1:0")
        route(InetSocketAddress("127.0.0.1", address.substringAfterLast(':').toInt()))
    }.onFailure {
        logcat(WARN) { "Could not bring the browser tunnel up: ${it.message}" }
        block()
    }

    override fun takeDown() {
        proxy = null
        if (isSupported()) ProxyController.getInstance().clearProxyOverride({ it.run() }, {})
        Tunnel.stop()
    }

    override fun newKeyPair(): Pair<String, String> = Tunnel.generateKeyPair().let { it.substringBefore('\n') to it.substringAfter('\n') }

    private fun route(address: InetSocketAddress) {
        proxy = address
        if (!isSupported()) return
        val proxyConfig = ProxyConfig.Builder().addProxyRule("socks://${address.hostString}:${address.port}").build()
        ProxyController.getInstance().setProxyOverride(proxyConfig, { it.run() }, {})
    }

    private companion object {
        // Nothing listens on this port, so a connection sent here fails at once.
        val REFUSING_PROXY = InetSocketAddress("127.0.0.1", 1)
    }
}
