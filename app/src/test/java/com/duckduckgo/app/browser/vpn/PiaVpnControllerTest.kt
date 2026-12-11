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

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.duckduckgo.common.test.CoroutineTestRule
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.any
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.doThrow
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyNoInteractions
import org.mockito.kotlin.whenever
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.URI

@RunWith(AndroidJUnit4::class)
class PiaVpnControllerTest {

    @get:Rule
    val coroutineRule = CoroutineTestRule()

    private val ordinarySelector = ProxySelector.getDefault()
    private val tunnel = FakeTunnel()
    private val account = FakeAccount()
    private val server = PiaServer("203.0.113.5", "Server-1")
    private val api: PiaApi = mock {
        on { regions() } doReturn listOf(PiaRegion("uk", "UK London", "GB", listOf(server)), PiaRegion("nl", "Netherlands", "NL", listOf(server)))
    }
    private val testee = PiaVpnController(tunnel, account, api, coroutineRule.testDispatcherProvider, coroutineRule.testScope)

    @After
    fun restoreProxySelector() {
        ProxySelector.setDefault(ordinarySelector)
    }

    @Test
    fun whenNoTabHasAskedForTheVpnThenTheBrowserIsOnTheDirectRoute() = runTest {
        assertEquals(Route.DIRECT, testee.liveRoute.value)
        assertEquals(VpnState.Off, testee.state.value)
        assertNull(tunnel.proxy)
    }

    @Test
    fun whenAVpnTabIsShownWithAWorkingLoginThenTheBrowserGoesThroughTheTunnel() = runTest {
        account.saveLogin("p1234567", "secret")
        account.regionId = "nl"
        whenever(api.signIn("p1234567", "secret")).doReturn("token")
        whenever(api.tunnelConfig(eq(server), eq("token"), any(), any())).doReturn("config")

        testee.use(Route.VPN)

        assertEquals(VpnState.On("Netherlands"), testee.state.value)
        assertEquals(Route.VPN, testee.liveRoute.value)
        assertEquals("config", tunnel.config)
        assertEquals(FakeTunnel.TUNNEL, tunnel.proxy)
        assertEquals("token", account.token)
    }

    @Test
    fun whenAVpnTabIsShownWithoutALoginThenTheBrowserHasNoRoute() = runTest {
        testee.use(Route.VPN)

        assertEquals(VpnState.Failed(VpnFailure.NO_LOGIN), testee.state.value)
        assertNull(testee.liveRoute.value)
        assertEquals(FakeTunnel.NOWHERE, tunnel.proxy)
    }

    @Test
    fun whenTheProviderRejectsTheLoginThenTheBrowserHasNoRoute() = runTest {
        account.saveLogin("p1234567", "wrong")
        whenever(api.signIn(any(), any())).doThrow(PiaLoginRejected())

        testee.use(Route.VPN)

        assertEquals(VpnState.Failed(VpnFailure.LOGIN_REJECTED), testee.state.value)
        assertNull(testee.liveRoute.value)
        assertEquals(FakeTunnel.NOWHERE, tunnel.proxy)
    }

    @Test
    fun whenTheProviderCannotBeReachedThenTheBrowserHasNoRoute() = runTest {
        account.saveLogin("p1234567", "secret")
        whenever(api.regions()).doThrow(RuntimeException(IOException("offline")))

        testee.use(Route.VPN)

        assertEquals(VpnState.Failed(VpnFailure.UNREACHABLE), testee.state.value)
        assertNull(testee.liveRoute.value)
    }

    @Test
    fun whenADirectTabIsShownAfterAVpnTabThenTheRouteIsDirectAndTheTunnelStaysUp() = runTest {
        connectSuccessfully()
        testee.use(Route.VPN)

        testee.use(Route.DIRECT)

        assertEquals(Route.DIRECT, testee.liveRoute.value)
        assertNull(tunnel.proxy)
        assertTrue(tunnel.isRunning)
        assertEquals(VpnState.On("UK London"), testee.state.value)
    }

    @Test
    fun whenAVpnTabIsShownAgainThenTheRunningTunnelIsReused() = runTest {
        connectSuccessfully()
        testee.use(Route.VPN)
        testee.use(Route.DIRECT)

        testee.use(Route.VPN)

        assertEquals(Route.VPN, testee.liveRoute.value)
        assertEquals(1, tunnel.starts)
    }

    @Test
    fun whenTheRouteIsBeingChangedThenThereIsNoLiveRouteUntilItIsApplied() = runTest {
        connectSuccessfully()
        testee.use(Route.VPN)
        tunnel.applyAtOnce = false

        testee.use(Route.DIRECT)
        assertNull(testee.liveRoute.value)

        tunnel.applyPending()
        assertEquals(Route.DIRECT, testee.liveRoute.value)
    }

    @Test
    fun whenASavedTokenStillWorksThenThePasswordIsNotSentAgain() = runTest {
        account.saveLogin("p1234567", "secret")
        account.token = "saved"
        whenever(api.tunnelConfig(eq(server), eq("saved"), any(), any())).doReturn("config")

        testee.use(Route.VPN)

        assertEquals("config", tunnel.config)
        verify(api, never()).signIn(any(), any())
    }

    @Test
    fun whenASavedTokenIsRefusedThenANewOneIsFetchedOnce() = runTest {
        account.saveLogin("p1234567", "secret")
        account.token = "stale"
        whenever(api.tunnelConfig(eq(server), eq("stale"), any(), any())).doThrow(PiaLoginRejected())
        whenever(api.signIn("p1234567", "secret")).doReturn("fresh")
        whenever(api.tunnelConfig(eq(server), eq("fresh"), any(), any())).doReturn("config")

        testee.use(Route.VPN)

        assertEquals("config", tunnel.config)
        assertEquals("fresh", account.token)
    }

    @Test
    fun whenTheLoginIsForgottenWhileAVpnTabIsShownThenTheBrowserHasNoRoute() = runTest {
        connectSuccessfully()
        testee.use(Route.VPN)

        testee.disconnect()

        assertEquals(VpnState.Off, testee.state.value)
        assertNull(testee.liveRoute.value)
        assertFalse(tunnel.isRunning)
        assertEquals(FakeTunnel.NOWHERE, tunnel.proxy)
    }

    @Test
    fun whenTheVpnRouteIsLiveThenTheAppsOwnRequestsAreSentToTheTunnel() = runTest {
        connectSuccessfully()
        val uri = URI("https://example.com/")

        testee.use(Route.VPN)
        assertEquals(listOf(Proxy(Proxy.Type.SOCKS, FakeTunnel.TUNNEL)), ProxySelector.getDefault().select(uri))

        testee.use(Route.DIRECT)
        assertEquals(ordinarySelector.select(uri), ProxySelector.getDefault().select(uri))
    }

    @Test
    fun whenAConfigWasPastedThenItIsUsedAndTheProviderIsNotAsked() = runTest {
        val config = "[Interface]\nPrivateKey = a\nAddress = 10.0.0.2/32\n[Peer]\nPublicKey = b\nEndpoint = vpn.example.net:51820"
        account.saveConfig(config)

        testee.use(Route.VPN)

        assertEquals(VpnState.On("vpn.example.net"), testee.state.value)
        assertEquals(config, tunnel.config)
        assertEquals(Route.VPN, testee.liveRoute.value)
        verifyNoInteractions(api)
    }

    @Test
    fun whenARequestBelongsOnTheVpnThenItGoesThroughTheTunnelWhileADirectTabIsShown() = runTest {
        connectSuccessfully()
        val uri = URI("https://example.com/")
        testee.use(Route.VPN)
        testee.use(Route.DIRECT)

        val selected = RequestRoute.on(Route.VPN) { ProxySelector.getDefault().select(uri) }

        assertEquals(listOf(Proxy(Proxy.Type.SOCKS, FakeTunnel.TUNNEL)), selected)
    }

    @Test
    fun whenARequestBelongsOnTheVpnAndTheTunnelIsDownThenItGoesNowhere() = runTest {
        val uri = URI("https://example.com/")

        val selected = RequestRoute.on(Route.VPN) { ProxySelector.getDefault().select(uri) }

        assertEquals(listOf(Proxy(Proxy.Type.SOCKS, FakeTunnel.NOWHERE)), selected)
    }

    @Test
    fun whenARequestBelongsOnTheDirectRouteThenItGoesDirectWhileAVpnTabIsShown() = runTest {
        connectSuccessfully()
        val uri = URI("https://example.com/")
        testee.use(Route.VPN)

        val selected = RequestRoute.on(Route.DIRECT) { ProxySelector.getDefault().select(uri) }

        assertEquals(ordinarySelector.select(uri), selected)
    }

    private fun connectSuccessfully() {
        account.saveLogin("p1234567", "secret")
        account.regionId = "uk"
        whenever(api.signIn(any(), any())).doReturn("token")
        whenever(api.tunnelConfig(any(), any(), any(), any())).doReturn("config")
    }

    private class FakeTunnel : BrowserTunnel {
        var config: String? = null
        var starts = 0
        var applyAtOnce = true
        private var pending: (() -> Unit)? = null
        override var isRunning = false
        override var proxy: InetSocketAddress? = null
        override val tunnelProxy: InetSocketAddress? get() = TUNNEL.takeIf { isRunning }
        override val dnsServers: List<String> = emptyList()

        override fun contactedAddress(host: String): String? = null

        override fun isSupported() = true

        override fun start(config: String): Result<Unit> {
            this.config = config
            starts++
            isRunning = true
            return Result.success(Unit)
        }

        override fun stop() {
            isRunning = false
        }

        override fun routeThroughTunnel(onApplied: () -> Unit) {
            if (!isRunning) return routeNowhere()
            proxy = TUNNEL
            applied(onApplied)
        }

        override fun routeNowhere(onApplied: () -> Unit) {
            proxy = NOWHERE
            applied(onApplied)
        }

        override fun routeDirect(onApplied: () -> Unit) {
            proxy = null
            applied(onApplied)
        }

        fun applyPending() {
            pending?.invoke()
            pending = null
        }

        private fun applied(onApplied: () -> Unit) {
            if (applyAtOnce) onApplied() else pending = onApplied
        }

        override fun newKeyPair() = "private" to "public"

        companion object {
            val TUNNEL = InetSocketAddress("127.0.0.1", 40000)
            val NOWHERE = InetSocketAddress("127.0.0.1", 1)
        }
    }

    private class FakeAccount : VpnAccountStore {
        private var saved: Pair<String, String>? = null
        override val canStore = true
        override val username get() = saved?.first
        override var token: String? = null
        override var regionId: String? = null
        override var regionName: String? = null

        override fun login() = saved

        override fun saveLogin(username: String, password: String) {
            saved = username to password
        }

        override fun forgetLogin() {
            saved = null
            token = null
            config = null
        }

        override var config: String? = null

        override fun saveConfig(config: String) {
            this.config = config
            saved = null
        }
    }
}
