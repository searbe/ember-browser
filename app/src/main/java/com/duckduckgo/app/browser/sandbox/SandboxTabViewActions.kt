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

import android.content.Context
import com.duckduckgo.app.browser.R
import com.duckduckgo.app.fire.fireproofwebsite.data.FireproofWebsiteRepository
import com.duckduckgo.app.tabs.ui.TabSwitcherItem
import com.duckduckgo.common.ui.view.button.ButtonType.DESTRUCTIVE
import com.duckduckgo.common.ui.view.dialog.TextAlertDialogBuilder
import com.duckduckgo.common.utils.DispatcherProvider
import com.duckduckgo.common.utils.extensions.toTldPlusOneOrSelf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What the tab view does to sandboxes: the questions it asks, and the rules for dragging tabs between them. */
class SandboxTabViewActions(
    private val context: Context,
    private val sandboxes: TabSandboxes,
    private val fireproofWebsiteRepository: FireproofWebsiteRepository,
    private val dispatchers: DispatcherProvider,
    private val scope: CoroutineScope,
) {
    fun confirmDelete(sandbox: SharedSandbox) {
        TextAlertDialogBuilder(context)
            .setTitle(context.getString(R.string.sandboxDeleteDialogTitle, sandbox.name))
            .setMessage(if (sandbox.fireproofed) R.string.sandboxDeleteFireproofedDialogMessage else R.string.sandboxDeleteDialogMessage)
            .setPositiveButton(R.string.sandboxDeleteDialogConfirm, DESTRUCTIVE)
            .setNegativeButton(R.string.cancel)
            .addEventListener(
                object : TextAlertDialogBuilder.EventListener() {
                    override fun onPositiveButtonClicked() {
                        delete(sandbox)
                    }
                },
            ).show()
    }

    // A fireproofed site's sandbox would come straight back, so its fireproofing goes with it.
    private fun delete(sandbox: SharedSandbox) {
        scope.launch {
            if (sandbox.fireproofed) {
                withContext(dispatchers.io()) {
                    fireproofWebsiteRepository.fireproofWebsitesSync()
                        .filter { it.domain.toTldPlusOneOrSelf() == sandbox.name }
                        .forEach { fireproofWebsiteRepository.removeFireproofWebsite(it) }
                }
            }
            sandboxes.deleteSharedSandbox(sandbox)
        }
    }

    /**
     * Dropping a tab onto the middle of another puts the two in one sandbox: the target's, or a new one made from
     * the target's storage. The dragged tab has to reload on that storage, so the user is asked first.
     */
    fun confirmJoin(dragged: TabSwitcherItem?, target: TabSwitcherItem?) {
        if (dragged !is TabSwitcherItem.Tab || target !is TabSwitcherItem.Tab) return
        val existing = sandboxes.sharedSandboxOf(target.id)
        val newName = sandboxes.nextNameFor(target.tabEntity.url)
        TextAlertDialogBuilder(context)
            .setTitle(
                if (existing != null) {
                    context.getString(R.string.sandboxJoinDialogTitle, existing.name)
                } else {
                    context.getString(R.string.sandboxCreateDialogTitle)
                },
            )
            .setMessage(
                if (existing != null) {
                    context.getString(R.string.sandboxJoinDialogMessage)
                } else {
                    context.getString(R.string.sandboxCreateDialogMessage, newName)
                },
            )
            .setPositiveButton(R.string.sandboxJoinDialogConfirm)
            .setNegativeButton(R.string.cancel)
            .addEventListener(
                object : TextAlertDialogBuilder.EventListener() {
                    override fun onPositiveButtonClicked() {
                        val sandbox = existing ?: sandboxes.share(target.id, newName) ?: return
                        sandboxes.join(dragged.id, sandbox)
                    }
                },
            ).show()
    }

    fun canJoin(dragged: TabSwitcherItem?, target: TabSwitcherItem?): Boolean {
        if (dragged !is TabSwitcherItem.Tab || target !is TabSwitcherItem.Tab || !sandboxes.isSupported()) return false
        val targetSandbox = sandboxes.sharedSandboxOf(target.id)
        return targetSandbox == null || targetSandbox != sandboxes.sharedSandboxOf(dragged.id)
    }

    /** Tabs change places within their own section, and sandboxes with each other. Null for anything that stays put. */
    fun sectionOf(item: TabSwitcherItem?): String? =
        when (item) {
            is TabSwitcherItem.Tab -> sandboxes.sharedSandboxOf(item.id)?.profile ?: ""
            is TabSwitcherItem.SandboxHeader -> "sandboxes"
            else -> null
        }

    fun toggleCollapsed(sandbox: SharedSandbox) {
        sandboxes.setCollapsed(sandbox, !sandboxes.isCollapsed(sandbox))
    }
}
