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

import com.duckduckgo.common.test.CoroutineTestRule
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.doThrow
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.URI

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
    fun whenTurnedOnWithAWorkingLoginThenTheBrowserIsPutOnTheTunnel() = runTest {
        account.saveLogin("p1234567", "secret")
        account.regionId = "nl"
        whenever(api.signIn("p1234567", "secret")).doReturn("token")
        whenever(api.tunnelConfig(eq(server), eq("token"), any(), any())).doReturn("config")

        testee.turnOn()

        assertEquals(VpnState.On("Netherlands"), testee.state.value)
        assertEquals("config", tunnel.config)
        assertTrue(account.enabled)
        assertEquals("token", account.token)
    }

    @Test
    fun whenTurnedOnWithoutALoginThenTheBrowserStaysCutOff() = runTest {
        testee.turnOn()

        assertEquals(VpnState.Failed(VpnFailure.NO_LOGIN), testee.state.value)
        assertTrue(tunnel.blocked)
        assertNull(tunnel.config)
    }

    @Test
    fun whenTheProviderRejectsTheLoginThenTheBrowserStaysCutOff() = runTest {
        account.saveLogin("p1234567", "wrong")
        whenever(api.signIn(any(), any())).doThrow(PiaLoginRejected())

        testee.turnOn()

        assertEquals(VpnState.Failed(VpnFailure.LOGIN_REJECTED), testee.state.value)
        assertTrue(tunnel.blocked)
    }

    @Test
    fun whenTheProviderCannotBeReachedThenTheBrowserStaysCutOff() = runTest {
        account.saveLogin("p1234567", "secret")
        whenever(api.regions()).doThrow(RuntimeException(IOException("offline")))

        testee.turnOn()

        assertEquals(VpnState.Failed(VpnFailure.UNREACHABLE), testee.state.value)
        assertTrue(tunnel.blocked)
    }

    @Test
    fun whenASavedTokenStillWorksThenThePasswordIsNotSentAgain() = runTest {
        account.saveLogin("p1234567", "secret")
        account.token = "saved"
        whenever(api.tunnelConfig(eq(server), eq("saved"), any(), any())).doReturn("config")

        testee.turnOn()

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

        testee.turnOn()

        assertEquals("config", tunnel.config)
        assertEquals("fresh", account.token)
    }

    @Test
    fun whenNoRegionWasChosenThenOneIsPickedAndRemembered() = runTest {
        account.saveLogin("p1234567", "secret")
        whenever(api.signIn(any(), any())).doReturn("token")
        whenever(api.tunnelConfig(any(), any(), any(), any())).doReturn("config")

        testee.turnOn()

        assertTrue(account.regionId in setOf("uk", "nl"))
        assertEquals(account.regionName, (testee.state.value as VpnState.On).regionName)
    }

    @Test
    fun whenTurnedOffThenTheBrowserIsBackOnTheOrdinaryRouteAndStaysOff() = runTest {
        account.saveLogin("p1234567", "secret")
        whenever(api.signIn(any(), any())).doReturn("token")
        whenever(api.tunnelConfig(any(), any(), any(), any())).doReturn("config")
        testee.turnOn()

        testee.turnOff()

        assertEquals(VpnState.Off, testee.state.value)
        assertNull(tunnel.proxy)
        assertFalse(account.enabled)
    }

    @Test
    fun whenTheVpnIsOnThenTheAppsOwnRequestsAreSentToTheTunnel() = runTest {
        account.saveLogin("p1234567", "secret")
        whenever(api.signIn(any(), any())).doReturn("token")
        whenever(api.tunnelConfig(any(), any(), any(), any())).doReturn("config")
        val uri = URI("https://example.com/")

        testee.turnOn()
        assertEquals(listOf(Proxy(Proxy.Type.SOCKS, FakeTunnel.TUNNEL)), ProxySelector.getDefault().select(uri))

        testee.turnOff()
        assertEquals(ordinarySelector.select(uri), ProxySelector.getDefault().select(uri))
    }

    @Test
    fun whenTheAppStartsWithTheVpnOnThenTheBrowserIsCutOffAtOnceAndReconnects() = runTest {
        account.saveLogin("p1234567", "secret")
        account.enabled = true
        whenever(api.signIn(any(), any())).doReturn("token")
        whenever(api.tunnelConfig(any(), any(), any(), any())).doReturn("config")

        testee.onCreate(mock())

        assertTrue(tunnel.wasBlockedFirst)
        assertEquals(VpnState.On("UK London"), testee.state.value)
    }

    private class FakeTunnel : BrowserTunnel {
        var blocked = false
        var wasBlockedFirst = false
        var config: String? = null
        override var proxy: InetSocketAddress? = null

        override fun isSupported() = true

        override fun block() {
            if (config == null) wasBlockedFirst = true
            blocked = true
            proxy = InetSocketAddress("127.0.0.1", 1)
        }

        override fun bringUp(config: String): Result<Unit> {
            this.config = config
            blocked = false
            proxy = TUNNEL
            return Result.success(Unit)
        }

        override fun takeDown() {
            blocked = false
            proxy = null
        }

        override fun newKeyPair() = "private" to "public"

        companion object {
            val TUNNEL = InetSocketAddress("127.0.0.1", 40000)
        }
    }

    private class FakeAccount : VpnAccountStore {
        private var saved: Pair<String, String>? = null
        override val canStore = true
        override val username get() = saved?.first
        override var token: String? = null
        override var regionId: String? = null
        override var regionName: String? = null
        override var enabled = false

        override fun login() = saved

        override fun saveLogin(username: String, password: String) {
            saved = username to password
        }

        override fun forgetLogin() {
            saved = null
            token = null
            enabled = false
        }
    }
}
