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
 * A WireGuard tunnel the app carries itself, leaving the system's VPN slot to whatever holds it, and the
 * switch that decides whether the browser's traffic goes into it.
 *
 * The tunnel is reached through a proxy on the loopback address. A WebView takes one proxy setting for the
 * whole app, so the browser as a whole is on one route at a time: through the tunnel, direct, or nowhere.
 * A change of route only affects connections made after it has been applied, which is what the callbacks
 * report.
 */
interface BrowserTunnel {
    fun isSupported(): Boolean

    val isRunning: Boolean

    /** Where the app's own requests have to be sent on the current route, or null on the direct route. */
    val proxy: InetSocketAddress?

    /** Where a request is sent to go through the tunnel, whatever the current route, or null if the tunnel is down. */
    val tunnelProxy: InetSocketAddress?

    /** The DNS servers the tunnel resolves names with, at its far end. Empty while it is down. */
    val dnsServers: List<String>

    /** The address the tunnel last reached [host] at, or null if nothing has gone to it since the tunnel came up. */
    fun contactedAddress(host: String): String?

    /** @param config a WireGuard configuration in the usual wg-quick form */
    fun start(config: String): Result<Unit>

    fun stop()

    /** Sends the browser through the tunnel, or nowhere if the tunnel is not running. */
    @MainThread
    fun routeThroughTunnel(onApplied: () -> Unit)

    /** Cuts the browser off from the network. */
    @MainThread
    fun routeNowhere(onApplied: () -> Unit = {})

    @MainThread
    fun routeDirect(onApplied: () -> Unit)

    /** @return a new key pair as private to public, both in base64 */
    fun newKeyPair(): Pair<String, String>
}

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
@SuppressLint("RequiresFeature")
class WireGuardBrowserTunnel @Inject constructor() : BrowserTunnel {

    @Volatile
    private var tunnelAddress: InetSocketAddress? = null

    @Volatile
    override var proxy: InetSocketAddress? = null
        private set

    override fun isSupported(): Boolean = WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)

    override val isRunning: Boolean get() = tunnelAddress != null && Tunnel.isRunning()

    override val tunnelProxy: InetSocketAddress? get() = tunnelAddress.takeIf { isRunning }

    override val dnsServers: List<String> get() = Tunnel.dnsServers().split(',').filter { it.isNotBlank() }

    override fun contactedAddress(host: String): String? = Tunnel.contactedAddress(host).takeIf { it.isNotBlank() }

    override fun start(config: String): Result<Unit> = runCatching {
        check(isSupported()) { "This WebView cannot be given a proxy" }
        val address = Tunnel.start(config, "127.0.0.1:0")
        tunnelAddress = InetSocketAddress("127.0.0.1", address.substringAfterLast(':').toInt())
    }.onFailure {
        tunnelAddress = null
        logcat(WARN) { "Could not bring the browser tunnel up: ${it.message}" }
    }

    override fun stop() {
        tunnelAddress = null
        Tunnel.stop()
    }

    override fun routeThroughTunnel(onApplied: () -> Unit) {
        val address = tunnelAddress.takeIf { isRunning }
        if (address == null) routeNowhere() else route(address, onApplied)
    }

    override fun routeNowhere(onApplied: () -> Unit) = route(REFUSING_PROXY, onApplied)

    override fun routeDirect(onApplied: () -> Unit) {
        proxy = null
        if (isSupported()) ProxyController.getInstance().clearProxyOverride({ it.run() }, onApplied) else onApplied()
    }

    override fun newKeyPair(): Pair<String, String> = Tunnel.generateKeyPair().let { it.substringBefore('\n') to it.substringAfter('\n') }

    private fun route(address: InetSocketAddress, onApplied: () -> Unit) {
        proxy = address
        if (!isSupported()) return
        val proxyConfig = ProxyConfig.Builder().addProxyRule("socks://${address.hostString}:${address.port}").build()
        ProxyController.getInstance().setProxyOverride(proxyConfig, { it.run() }, onApplied)
    }

    private companion object {
        // Nothing listens on this port, so a connection sent here fails at once.
        val REFUSING_PROXY = InetSocketAddress("127.0.0.1", 1)
    }
}
