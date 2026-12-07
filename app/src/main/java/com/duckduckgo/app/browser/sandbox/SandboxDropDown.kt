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

package com.duckduckgo.app.browser.sandbox

import android.view.View
import android.widget.PopupMenu
import com.duckduckgo.app.browser.R

/**
 * The choices for a tab in a sandbox, as a drop-down under the address bar. Other sandboxes are not offered
 * here: tabs are opened in those from the tab view.
 *
 * @param onNewTab given when the user asked for a new tab; then only the two kinds of new tab are offered
 * @param onRemove given when the tab can be taken out of the sandbox from here
 */
fun showSandboxDropDown(
    anchor: View,
    sandbox: SharedSandbox,
    onNewTabInSandbox: () -> Unit,
    onNewTab: (() -> Unit)? = null,
    onRemove: (() -> Unit)? = null,
) {
    PopupMenu(anchor.context, anchor).apply {
        if (onNewTab != null) menu.add(R.string.newTabMenuItem).setOnMenuItemClickListener { onNewTab().let { true } }
        menu.add(anchor.context.getString(R.string.sandboxNewTabInSandbox, sandbox.name)).setOnMenuItemClickListener {
            onNewTabInSandbox().let { true }
        }
        if (onRemove != null) menu.add(R.string.sandboxMenuRemove).setOnMenuItemClickListener { onRemove().let { true } }
    }.show()
}
