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

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.core.content.ContextCompat
import com.duckduckgo.app.browser.R
import com.duckduckgo.common.ui.view.dialog.StackedAlertDialogBuilder

/** @param onSiteProtections opens what the address bar's icon used to open directly */
fun showConnectionInfo(context: Context, info: ConnectionInfo, onSiteProtections: () -> Unit) {
    val text = describe(context, info)
    val choices = listOf<Pair<Int, () -> Unit>>(
        R.string.connectionInfoSiteProtections to onSiteProtections,
        R.string.connectionInfoCopy to { copy(context, info.host + "\n\n" + text) },
        R.string.connectionInfoClose to {},
    )
    StackedAlertDialogBuilder(context)
        .setTitle(info.host)
        .setMessage(text)
        .setStackedButtons(choices.map { it.first })
        .addEventListener(
            object : StackedAlertDialogBuilder.EventListener() {
                override fun onButtonClicked(position: Int) {
                    choices.getOrNull(position)?.second?.invoke()
                }
            },
        ).show()
}

/** The two things shown about a connection: the string to use for the site's address, and the one for its DNS server. */
internal data class ConnectionText(val address: Int, val addressValue: String, val dns: Int, val dnsValue: String)

internal fun textFor(info: ConnectionInfo): ConnectionText {
    val servers = info.dnsServers.joinToString("\n")
    val (address, addressValue) = when {
        info.addresses.isEmpty() && info.throughTunnel -> R.string.connectionInfoAddressNoneYet to ""
        info.addresses.isEmpty() -> R.string.connectionInfoAddressUnknown to ""
        info.addressesAreExact -> R.string.connectionInfoAddressExact to info.addresses.first()
        else -> R.string.connectionInfoAddressLookup to info.addresses.joinToString("\n")
    }
    val (dns, dnsValue) = when {
        info.throughTunnel && servers.isEmpty() -> R.string.connectionInfoDnsTunnelUnknown to ""
        info.throughTunnel -> R.string.connectionInfoDnsTunnel to servers
        // With Private DNS the phone asks that server, whatever the network offered.
        !info.privateDns.isNullOrEmpty() -> R.string.connectionInfoDnsPrivate to info.privateDns
        info.privateDns != null -> R.string.connectionInfoDnsPrivateAutomatic to servers
        servers.isEmpty() -> R.string.connectionInfoDnsUnknown to ""
        else -> R.string.connectionInfoDns to servers
    }
    return ConnectionText(address, addressValue, dns, dnsValue)
}

private fun describe(context: Context, info: ConnectionInfo): String {
    val text = textFor(info)
    return context.getString(text.address, text.addressValue) + "\n\n" + context.getString(text.dns, text.dnsValue)
}

private fun copy(context: Context, text: String) {
    ContextCompat.getSystemService(context, ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("", text))
}
