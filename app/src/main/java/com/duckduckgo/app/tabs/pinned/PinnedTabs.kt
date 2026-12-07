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

package com.duckduckgo.app.tabs.pinned

import android.content.SharedPreferences
import androidx.core.content.edit
import androidx.core.net.toUri
import com.duckduckgo.app.tabs.db.TabsDao
import com.duckduckgo.browsermode.api.RegularMode
import com.duckduckgo.data.store.api.SharedPreferencesProvider
import com.duckduckgo.di.scopes.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject

/**
 * Tabs the user has pinned. A pinned tab is never closed or deleted, by the user or by data clearing, until it is
 * unpinned, and the site it shows keeps its data the way a fireproofed site does.
 *
 * Only regular-mode tabs can be pinned: a Fire tab that outlives its session would defeat Fire mode.
 */
interface PinnedTabs {
    val pinnedTabIds: StateFlow<Set<String>>

    fun isPinned(tabId: String): Boolean

    fun setPinned(tabId: String, pinned: Boolean)

    /**
     * Hosts of the pages that pinned tabs currently show. Reads the tabs database, so call it off the main thread.
     */
    fun pinnedHosts(): List<String>
}

@ContributesBinding(AppScope::class)
@SingleIn(AppScope::class)
class RealPinnedTabs @Inject constructor(
    sharedPreferencesProvider: SharedPreferencesProvider,
    @RegularMode private val tabsDao: TabsDao,
) : PinnedTabs {

    private val preferences: SharedPreferences =
        sharedPreferencesProvider.getSharedPreferences(FILENAME, multiprocess = false)

    private val _pinnedTabIds = MutableStateFlow(preferences.getStringSet(KEY_PINNED, emptySet()).orEmpty().toSet())
    override val pinnedTabIds: StateFlow<Set<String>> = _pinnedTabIds.asStateFlow()

    override fun isPinned(tabId: String): Boolean = tabId in _pinnedTabIds.value

    @Synchronized
    override fun setPinned(tabId: String, pinned: Boolean) {
        val updated = if (pinned) _pinnedTabIds.value + tabId else _pinnedTabIds.value - tabId
        preferences.edit { putStringSet(KEY_PINNED, updated) }
        _pinnedTabIds.value = updated
    }

    override fun pinnedHosts(): List<String> =
        _pinnedTabIds.value
            .mapNotNull { tabsDao.tab(it)?.url?.toUri()?.host }
            .distinct()

    companion object {
        private const val FILENAME = "com.duckduckgo.app.tabs.pinned.prefs"
        private const val KEY_PINNED = "KEY_PINNED_TAB_IDS"
    }
}

/**
 * Used where pinning does not apply, so nothing is ever pinned.
 */
object NoPinnedTabs : PinnedTabs {
    override val pinnedTabIds: StateFlow<Set<String>> = MutableStateFlow(emptySet())

    override fun isPinned(tabId: String): Boolean = false

    override fun setPinned(tabId: String, pinned: Boolean) = Unit

    override fun pinnedHosts(): List<String> = emptyList()
}
