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

package com.duckduckgo.app.tabs.ui

import android.os.Build
import android.view.View
import android.widget.PopupMenu
import com.duckduckgo.app.browser.R
import com.duckduckgo.app.browser.payments.PaymentRequestSites
import com.duckduckgo.app.browser.sandbox.SharedSandbox
import com.duckduckgo.app.browser.sandbox.TabSandboxes
import com.duckduckgo.mobile.android.R as CommonR

/**
 * Every control a tab has, in one drop-down on its card in the tab view, so nothing has to be found in the
 * address bar first. Each feature adds its own entries.
 */
class TabMenu(anchor: View) {
    val context = anchor.context
    private val popup = PopupMenu(context, anchor)

    fun add(title: String, icon: Int, action: () -> Unit) {
        popup.menu.add(title).setIcon(icon).setOnMenuItemClickListener { action().let { true } }
    }

    fun add(title: Int, icon: Int, action: () -> Unit) = add(context.getString(title), icon, action)

    fun show() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) popup.setForceShowIcon(true)
        popup.show()
    }
}

fun TabMenu.addPin(pinned: Boolean, onToggled: () -> Unit) {
    add(if (pinned) R.string.tabUnpinContentDescription else R.string.tabPinContentDescription, R.drawable.ic_pin_16, onToggled)
}

fun TabMenu.addSandbox(sandboxes: TabSandboxes, tab: TabSwitcherItem.Tab, onNewTabIn: (SharedSandbox) -> Unit) {
    if (!sandboxes.isSupported()) return
    val sandbox = sandboxes.sharedSandboxOf(tab.id)
    if (sandbox == null) {
        add(R.string.sandboxMenuAdd, R.drawable.ic_sandbox_24) { sandboxes.share(tab.id, sandboxes.nextNameFor(tab.tabEntity.url)) }
    } else {
        add(context.getString(R.string.sandboxNewTabInSandbox, sandbox.name), CommonR.drawable.ic_add_24) { onNewTabIn(sandbox) }
        add(R.string.sandboxMenuRemove, R.drawable.ic_sandbox_24) { sandboxes.makePrivate(tab.id) }
    }
}

fun TabMenu.addPayments(sites: PaymentRequestSites, url: String?) {
    if (url == null || !url.startsWith("https://")) return
    val allowed = sites.isEnabledFor(url)
    add(if (allowed) R.string.tabMenuPaymentsDisallow else R.string.tabMenuPaymentsAllow, R.drawable.ic_pay_24) {
        sites.setEnabledFor(url, !allowed)
    }
}

fun TabMenu.addClose(onClose: () -> Unit) {
    add(R.string.tabMenuClose, CommonR.drawable.ic_close_24, onClose)
}
