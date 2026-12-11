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

package com.duckduckgo.app.browser.connectioninfo

import com.duckduckgo.app.browser.R
import org.junit.Assert.assertEquals
import org.junit.Test

class ConnectionInfoDialogTest {

    @Test
    fun whenTheTabIsOnTheVpnThenTheAddressIsGivenAsTheOneReached() {
        val text = textFor(ConnectionInfo("example.com", true, listOf("203.0.113.7"), true, listOf("10.0.0.243"), null))

        assertEquals(ConnectionText(R.string.connectionInfoAddressExact, "203.0.113.7", R.string.connectionInfoDnsTunnel, "10.0.0.243"), text)
    }

    @Test
    fun whenTheTabIsNotOnTheVpnThenTheAddressesAreGivenAsALookup() {
        val text = textFor(ConnectionInfo("example.com", false, listOf("203.0.113.7", "203.0.113.8"), false, listOf("192.168.1.1"), null))

        assertEquals(
            ConnectionText(R.string.connectionInfoAddressLookup, "203.0.113.7\n203.0.113.8", R.string.connectionInfoDns, "192.168.1.1"),
            text,
        )
    }

    @Test
    fun whenPrivateDnsIsInUseThenItIsNamedInPlaceOfTheNetworksServers() {
        val text = textFor(ConnectionInfo("example.com", false, listOf("203.0.113.7"), false, listOf("192.168.1.1"), "dns.example"))

        assertEquals(R.string.connectionInfoDnsPrivate, text.dns)
        assertEquals("dns.example", text.dnsValue)
    }

    @Test
    fun whenPrivateDnsIsAutomaticThenTheNetworksServersAreNamed() {
        val text = textFor(ConnectionInfo("example.com", false, listOf("203.0.113.7"), false, listOf("192.168.1.1"), ""))

        assertEquals(R.string.connectionInfoDnsPrivateAutomatic, text.dns)
        assertEquals("192.168.1.1", text.dnsValue)
    }

    @Test
    fun whenNothingHasGoneThroughTheVpnThenThatIsSaid() {
        val text = textFor(ConnectionInfo("example.com", true, emptyList(), true, emptyList(), null))

        assertEquals(R.string.connectionInfoAddressNoneYet, text.address)
        assertEquals(R.string.connectionInfoDnsTunnelUnknown, text.dns)
    }

    @Test
    fun whenTheLookupFailsThenThatIsSaid() {
        val text = textFor(ConnectionInfo("example.com", false, emptyList(), false, emptyList(), null))

        assertEquals(R.string.connectionInfoAddressUnknown, text.address)
        assertEquals(R.string.connectionInfoDnsUnknown, text.dns)
    }
}
