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

import android.content.Context
import android.net.ConnectivityManager
import androidx.core.content.ContextCompat
import com.duckduckgo.app.browser.vpn.BrowserTunnel
import com.duckduckgo.common.utils.DispatcherProvider
import kotlinx.coroutines.withContext
import java.net.InetAddress
import javax.inject.Inject

/**
 * Where a page's site is on the network, as far as the browser can tell.
 *
 * @param addresses the site's addresses, the likeliest first
 * @param addressesAreExact true when [addresses] is the one address the page's connections were sent to. The
 * WebView does not say which address it used, so outside the browser's own tunnel this is a fresh lookup of
 * the site, which a page can differ from when a site has several addresses.
 * @param dnsServers the servers names are resolved with on this route
 * @param privateDns the name of the system's encrypted DNS server when it is in use; lookups then go there
 * and not to [dnsServers]
 */
data class ConnectionInfo(
    val host: String,
    val throughTunnel: Boolean,
    val addresses: List<String>,
    val addressesAreExact: Boolean,
    val dnsServers: List<String>,
    val privateDns: String?,
)

class ConnectionInfoReader @Inject constructor(
    private val context: Context,
    private val tunnel: BrowserTunnel,
    private val dispatchers: DispatcherProvider,
) {
    /** @param throughTunnel whether the tab's requests go through the browser's own VPN */
    suspend fun read(host: String, throughTunnel: Boolean): ConnectionInfo = withContext(dispatchers.io()) {
        if (throughTunnel) {
            // Names are resolved at the far end of the tunnel, so a lookup made here would say nothing about it.
            ConnectionInfo(host, true, listOfNotNull(tunnel.contactedAddress(host)), true, tunnel.dnsServers, null)
        } else {
            val connectivity = ContextCompat.getSystemService(context, ConnectivityManager::class.java)
            val link = connectivity?.activeNetwork?.let { connectivity.getLinkProperties(it) }
            ConnectionInfo(
                host = host,
                throughTunnel = false,
                addresses = runCatching { InetAddress.getAllByName(host).mapNotNull { it.hostAddress } }.getOrDefault(emptyList()),
                addressesAreExact = false,
                dnsServers = link?.dnsServers.orEmpty().mapNotNull { it.hostAddress },
                privateDns = link?.takeIf { it.isPrivateDnsActive }?.let { it.privateDnsServerName ?: "" },
            )
        }
    }
}
