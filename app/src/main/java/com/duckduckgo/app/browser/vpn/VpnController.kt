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

import android.os.Handler
import android.os.Looper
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

/** How a tab reaches the network. */
enum class Route { DIRECT, VPN }

sealed interface VpnState {
    data object Off : VpnState

    data object Connecting : VpnState

    data class On(val regionName: String) : VpnState

    data class Failed(val reason: VpnFailure) : VpnState
}

enum class VpnFailure { NO_LOGIN, LOGIN_REJECTED, NO_REGIONS, UNREACHABLE, TUNNEL }

/**
 * Decides which route the browser is on. Tabs in a sandbox that uses the VPN go through a WireGuard tunnel
 * inside the app; everything else goes direct. The tunnel is the browser's alone, so the system's VPN slot
 * stays with whatever holds it.
 *
 * The browser has one route at a time, because a WebView takes one proxy setting for the whole app. The route
 * follows the tab on screen. Between asking for a route and it being in force there is no route at all:
 * [liveRoute] is null, and tabs hold their requests until it names their route. A tab that wants the VPN
 * never falls back to the direct route.
 */
interface VpnController {
    /** The state of the tunnel. */
    val state: StateFlow<VpnState>

    /** The route the tab on screen asked for. */
    val wantedRoute: StateFlow<Route>

    /** The route new connections take right now, or null while there is none. */
    val liveRoute: StateFlow<Route?>

    fun isSupported(): Boolean

    fun hasLogin(): Boolean

    /** Call when a tab is shown, with the route it needs. */
    fun use(route: Route)

    /** Sets the tunnel up again, for example after the region or login changed. Does nothing unless the VPN is wanted. */
    fun reconnect()

    /** Takes the tunnel down, for example when the login is forgotten. Tabs that want the VPN stay cut off. */
    fun disconnect()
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

    private val _wantedRoute = MutableStateFlow(Route.DIRECT)
    override val wantedRoute: StateFlow<Route> = _wantedRoute.asStateFlow()

    private val _liveRoute = MutableStateFlow<Route?>(Route.DIRECT)
    override val liveRoute: StateFlow<Route?> = _liveRoute.asStateFlow()

    private var connecting: Job? = null
    private var backgroundedAt = 0L

    init {
        routeAppRequestsThroughTunnel()
    }

    override fun isSupported(): Boolean = tunnel.isSupported() && account.canStore

    override fun hasLogin(): Boolean = account.login() != null || account.config != null

    override fun use(route: Route) {
        if (_wantedRoute.value == route && _liveRoute.value == route) return
        _wantedRoute.value = route
        _liveRoute.value = null
        connecting?.cancel()
        when (route) {
            Route.DIRECT -> tunnel.routeDirect { onMain { if (_wantedRoute.value == Route.DIRECT) _liveRoute.value = Route.DIRECT } }
            Route.VPN -> {
                // Nothing may leave on the direct route while the tunnel is being checked or set up.
                tunnel.routeNowhere()
                if (_state.value is VpnState.On && tunnel.isRunning) enterTunnel() else connect()
            }
        }
    }

    override fun reconnect() {
        if (_wantedRoute.value != Route.VPN) {
            tunnel.stop()
            _state.value = VpnState.Off
            return
        }
        _liveRoute.value = null
        tunnel.routeNowhere()
        connect()
    }

    override fun disconnect() {
        connecting?.cancel()
        tunnel.stop()
        _state.value = VpnState.Off
        if (_wantedRoute.value == Route.VPN) {
            _liveRoute.value = null
            tunnel.routeNowhere()
        }
    }

    override fun onStop(owner: LifecycleOwner) {
        backgroundedAt = System.currentTimeMillis()
    }

    // The provider forgets a tunnel that has been idle, and Android may have frozen the app meanwhile. A tunnel
    // costs one request to set up again, so after a while away it is replaced.
    override fun onStart(owner: LifecycleOwner) {
        if (backgroundedAt == 0L || _state.value !is VpnState.On) return
        if (System.currentTimeMillis() - backgroundedAt > STALE_AFTER_MS) reconnect()
    }

    private fun enterTunnel() {
        tunnel.routeThroughTunnel { onMain { if (_wantedRoute.value == Route.VPN && tunnel.isRunning) _liveRoute.value = Route.VPN } }
    }

    private fun connect() {
        connecting?.cancel()
        connecting = appScope.launch(dispatchers.main()) {
            _state.value = VpnState.Connecting
            tunnel.stop()
            _state.value = runCatching { withContext(dispatchers.io()) { tunnelConfig() } }.fold(
                onSuccess = { (config, regionName) ->
                    if (tunnel.start(config).isSuccess) VpnState.On(regionName) else VpnState.Failed(VpnFailure.TUNNEL)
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
            if (_state.value is VpnState.On && _wantedRoute.value == Route.VPN) enterTunnel()
        }
    }

    private fun tunnelConfig(): Pair<String, String> {
        account.config?.let { return it to (WireGuardConfig.serverOf(it) ?: "WireGuard") }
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
     * downloads and site icons, goes through Java's networking, which asks this selector for its route. A
     * request that names its own route in [RequestRoute] gets that one; the rest follow the tab on screen.
     */
    private fun routeAppRequestsThroughTunnel() {
        val ordinary = ProxySelector.getDefault()
        ProxySelector.setDefault(
            object : ProxySelector() {
                override fun select(uri: URI?): List<Proxy> {
                    val proxy: InetSocketAddress = when (RequestRoute.current) {
                        // A request that belongs on the VPN fails while the tunnel is down. It never goes direct.
                        Route.VPN -> tunnel.tunnelProxy ?: NOWHERE
                        Route.DIRECT -> null
                        null -> tunnel.proxy
                    } ?: return ordinary?.select(uri) ?: listOf(Proxy.NO_PROXY)
                    return listOf(Proxy(Proxy.Type.SOCKS, proxy))
                }

                override fun connectFailed(uri: URI?, address: SocketAddress?, failure: IOException?) {
                    if (tunnel.proxy == null) ordinary?.connectFailed(uri, address, failure)
                }
            },
        )
    }

    // The WebView reports a route change on a thread of its choosing.
    private fun onMain(action: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) action() else mainHandler.post(action)
    }

    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

    private class NoLogin : Exception("No VPN login is saved")

    private class NoRegions : Exception("The provider listed no regions")

    private companion object {
        const val STALE_AFTER_MS = 10L * 60 * 1000

        // Nothing listens on this port, so a connection sent here fails at once.
        val NOWHERE = InetSocketAddress("127.0.0.1", 1)
    }
}
