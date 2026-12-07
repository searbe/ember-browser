/*
 * Copyright (c) 2019 DuckDuckGo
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

import com.duckduckgo.app.browser.sandbox.SharedSandbox

interface TabSwitcherListener {
    fun onNewTabRequested(fromOverflowMenu: Boolean)
    fun onTabSelected(tabId: String)
    fun onTabDeleted(position: Int, deletedBySwipe: Boolean)
    fun onTabPinToggled(tabId: String)

    /** The user asked for the tab's controls. [anchor] is the button the menu drops down from. */
    fun onTabMoreRequested(tab: TabSwitcherItem.Tab, anchor: android.view.View)

    fun onTabMoved(from: Int, to: Int)

    /** The tab at [from] was dropped onto the middle of the tab at [onto], which asks for the two to share a sandbox. */
    fun onTabDroppedOnTab(from: Int, onto: Int)

    fun onSandboxNewTabRequested(sandbox: SharedSandbox)

    fun onSandboxRenamed(sandbox: SharedSandbox, name: String)

    fun onSandboxDeleteRequested(sandbox: SharedSandbox)

    fun onSandboxCollapseToggled(sandbox: SharedSandbox)

    fun onSandboxVpnToggled(sandbox: SharedSandbox)

    /** The user put a finger on a sandbox's drag handle. [holder] is the sandbox's header. */
    fun onSandboxDragHandleTouched(holder: androidx.recyclerview.widget.RecyclerView.ViewHolder)
}
