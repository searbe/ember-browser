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

/** A WireGuard configuration as providers hand it out, in the wg-quick form. */
object WireGuardConfig {

    /** What a config must have for the tunnel to be able to start with it. */
    enum class Missing { INTERFACE_PRIVATE_KEY, INTERFACE_ADDRESS, PEER_PUBLIC_KEY, PEER_ENDPOINT }

    /** @return what [text] lacks, or null if it has everything the tunnel needs */
    fun missingFrom(text: String): Missing? {
        val values = values(text)
        return when {
            values["interface.privatekey"].isNullOrBlank() -> Missing.INTERFACE_PRIVATE_KEY
            values["interface.address"].isNullOrBlank() -> Missing.INTERFACE_ADDRESS
            values["peer.publickey"].isNullOrBlank() -> Missing.PEER_PUBLIC_KEY
            values["peer.endpoint"].isNullOrBlank() -> Missing.PEER_ENDPOINT
            else -> null
        }
    }

    /** The server the config connects to, without its port, to show which config is in use. */
    fun serverOf(text: String): String? = values(text)["peer.endpoint"]?.substringBeforeLast(':')?.trim('[', ']')?.takeIf { it.isNotBlank() }

    private fun values(text: String): Map<String, String> {
        val values = mutableMapOf<String, String>()
        var section = ""
        text.lineSequence().map { it.substringBefore('#').trim() }.filter { it.isNotEmpty() }.forEach { line ->
            if (line.startsWith("[") && line.endsWith("]")) {
                section = line.trim('[', ']').trim().lowercase()
            } else if ('=' in line) {
                values.putIfAbsent("$section.${line.substringBefore('=').trim().lowercase()}", line.substringAfter('=').trim())
            }
        }
        return values
    }
}
