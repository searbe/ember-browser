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

import com.duckduckgo.app.browser.vpn.WireGuardConfig.Missing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WireGuardConfigTest {

    private val complete = """
        [Interface]
        # from the provider
        PrivateKey = cHJpdmF0ZQ==
        Address = 10.2.0.2/32, fd00::2/128
        DNS = 10.2.0.1

        [Peer]
        PublicKey = cHVibGlj
        AllowedIPs = 0.0.0.0/0
        Endpoint = vpn.example.net:51820
    """.trimIndent()

    @Test
    fun whenConfigHasEverythingThenNothingIsMissing() {
        assertNull(WireGuardConfig.missingFrom(complete))
    }

    @Test
    fun whenKeysAreWrittenInAnotherCaseThenTheyAreStillFound() {
        assertNull(WireGuardConfig.missingFrom(complete.replace("PrivateKey", "privatekey").replace("[Peer]", "[peer]")))
    }

    @Test
    fun whenAPartIsLeftOutThenItIsNamed() {
        assertEquals(Missing.INTERFACE_PRIVATE_KEY, WireGuardConfig.missingFrom(complete.replace("PrivateKey = cHJpdmF0ZQ==", "")))
        assertEquals(Missing.INTERFACE_ADDRESS, WireGuardConfig.missingFrom(complete.replace("Address = 10.2.0.2/32, fd00::2/128", "")))
        assertEquals(Missing.PEER_PUBLIC_KEY, WireGuardConfig.missingFrom(complete.replace("PublicKey = cHVibGlj", "")))
        assertEquals(Missing.PEER_ENDPOINT, WireGuardConfig.missingFrom(complete.replace("Endpoint = vpn.example.net:51820", "")))
    }

    @Test
    fun whenTextIsNotAConfigThenThePrivateKeyIsMissing() {
        assertEquals(Missing.INTERFACE_PRIVATE_KEY, WireGuardConfig.missingFrom("hello"))
    }

    @Test
    fun whenServerIsNamedThenItIsShownWithoutItsPort() {
        assertEquals("vpn.example.net", WireGuardConfig.serverOf(complete))
        assertEquals("2001:db8::1", WireGuardConfig.serverOf(complete.replace("vpn.example.net:51820", "[2001:db8::1]:51820")))
    }
}
