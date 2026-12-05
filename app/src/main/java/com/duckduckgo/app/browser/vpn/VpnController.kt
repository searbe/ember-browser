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

import androidx.lifecycle.LifecycleOwner
import com.duckduckgo.app.di.AppCoroutineScope
import com.duckduckgo.app.lifecycle.MainProcessLifecycleObserver
import com.duckduckgo.common.utils.DispatcherProvider
import com.duckduckgo.di.scopes.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import logcat.LogPriority.WARN
import logcat.logcat
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI
import java.util.Locale
import javax.inject.Inject

sealed interface VpnState {
    data object Off : VpnState

    data object Connecting : VpnState

    data class On(val regionName: String) : VpnState

    /** The browser stays cut off from the network in this state, until the VPN is turned off or connects. */
    data class Failed(val reason: VpnFailure) : VpnState
}

enum class VpnFailure { NO_LOGIN, LOGIN_REJECTED, NO_REGIONS, UNREACHABLE, TUNNEL }

/**
 * Puts the browser on the user's VPN and takes it off again. The VPN is the browser's alone: a WireGuard
 * tunnel inside the app, so the system's VPN slot stays with whatever holds it.
 *
 * Turning it on is remembered. While it is on the browser never uses the ordinary route: it is cut off from
 * the network from the moment the app starts until the tunnel is up.
 */
interface VpnController {
    val state: StateFlow<VpnState>

    fun isSupported(): Boolean

    fun turnOn()

    fun turnOff()

    /** Connects again, for example after the region changed. Does nothing while the VPN is off. */
    fun reconnect()
}

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class, binding = binding<VpnController>())
@ContributesIntoSet(scope = AppScope::class, binding = binding<MainProcessLifecycleObserver>())
class PiaVpnController @Inject constructor(
    private val tunnel: BrowserTunnel,
    private val account: VpnAccountStore,
    private val api: PiaApi,
    private val dispatchers: DispatcherProvider,
    @AppCoroutineScope private val appScope: CoroutineScope,
) : VpnController, MainProcessLifecycleObserver {

    private val _state = MutableStateFlow<VpnState>(VpnState.Off)
    override val state: StateFlow<VpnState> = _state.asStateFlow()

    private var connecting: Job? = null
    private var backgroundedAt = 0L

    init {
        routeAppRequestsThroughTunnel()
    }

    override fun isSupported(): Boolean = tunnel.isSupported() && account.canStore

    override fun turnOn() {
        account.enabled = true
        connect()
    }

    override fun turnOff() {
        account.enabled = false
        connecting?.cancel()
        appScope.launch(dispatchers.main()) {
            tunnel.takeDown()
            _state.value = VpnState.Off
        }
    }

    override fun reconnect() {
        if (account.enabled) connect()
    }

    override fun onCreate(owner: LifecycleOwner) {
        if (!account.enabled) return
        // Done here and now, before any page can start loading on the ordinary route.
        tunnel.block()
        connect()
    }

    override fun onStop(owner: LifecycleOwner) {
        backgroundedAt = System.currentTimeMillis()
    }

    // The provider forgets a tunnel that has been idle, and Android may have frozen the app meanwhile. A tunnel
    // costs one request to set up again, so after a while away it is simply replaced.
    override fun onStart(owner: LifecycleOwner) {
        if (!account.enabled || backgroundedAt == 0L) return
        val away = System.currentTimeMillis() - backgroundedAt
        if (_state.value !is VpnState.On || away > STALE_AFTER_MS) connect()
    }

    private fun connect() {
        connecting?.cancel()
        connecting = appScope.launch(dispatchers.main()) {
            _state.value = VpnState.Connecting
            // Nothing may use the ordinary route while the tunnel is being set up.
            tunnel.block()
            _state.value = runCatching { withContext(dispatchers.io()) { tunnelConfig() } }.fold(
                onSuccess = { (config, regionName) ->
                    if (tunnel.bringUp(config).isSuccess) VpnState.On(regionName) else VpnState.Failed(VpnFailure.TUNNEL)
                },
                onFailure = { failure ->
                    logcat(WARN) { "Could not set the VPN up: ${failure.message}" }
                    VpnState.Failed(
                        when (failure) {
                            is NoLogin -> VpnFailure.NO_LOGIN
                            is PiaLoginRejected -> VpnFailure.LOGIN_REJECTED
                            is NoRegions -> VpnFailure.NO_REGIONS
                            else -> VpnFailure.UNREACHABLE
                        },
                    )
                },
            )
        }
    }

    private fun tunnelConfig(): Pair<String, String> {
        val (username, password) = account.login() ?: throw NoLogin()
        val regions = api.regions()
        val region = regions.firstOrNull { it.id == account.regionId }
            ?: regions.firstOrNull { it.country.equals(Locale.getDefault().country, ignoreCase = true) }
            ?: regions.firstOrNull()
            ?: throw NoRegions()
        account.regionId = region.id
        account.regionName = region.name
        val server = region.servers.first()
        val (privateKey, publicKey) = tunnel.newKeyPair()

        val savedToken = account.token
        if (savedToken != null) {
            // A token can be withdrawn early, so one that is refused is replaced once.
            runCatching { api.tunnelConfig(server, savedToken, privateKey, publicKey) }
                .onSuccess { return it to region.name }
                .onFailure { if (it !is PiaLoginRejected) throw it }
        }
        val token = api.signIn(username, password)
        account.token = token
        return api.tunnelConfig(server, token, privateKey, publicKey) to region.name
    }

    /**
     * Pages reach the tunnel through the WebView's proxy setting. Everything else the app fetches, such as
     * downloads and site icons, goes through Java's networking, which asks this selector for its route.
     */
    private fun routeAppRequestsThroughTunnel() {
        val ordinary = ProxySelector.getDefault()
        ProxySelector.setDefault(
            object : ProxySelector() {
                override fun select(uri: URI?): List<Proxy> {
                    val proxy: InetSocketAddress = tunnel.proxy ?: return ordinary?.select(uri) ?: listOf(Proxy.NO_PROXY)
                    return listOf(Proxy(Proxy.Type.SOCKS, proxy))
                }

                override fun connectFailed(uri: URI?, address: SocketAddress?, failure: IOException?) {
                    if (tunnel.proxy == null) ordinary?.connectFailed(uri, address, failure)
                }
            },
        )
    }

    private class NoLogin : Exception("No VPN login is saved")

    private class NoRegions : Exception("The provider listed no regions")

    private companion object {
        const val STALE_AFTER_MS = 10L * 60 * 1000
    }
}
