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

package com.duckduckgo.downloads.impl

import android.content.SharedPreferences
import androidx.core.content.edit
import com.duckduckgo.data.store.api.SharedPreferencesProvider
import com.duckduckgo.di.scopes.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject

interface DownloadsSettings {
    /**
     * An unfinished download keeps its web address so it can be resumed. When this is on, clearing browsing data
     * removes unfinished downloads together with that address. When off, they survive and stay resumable.
     */
    val clearUnfinishedDownloadsWithBrowsingData: StateFlow<Boolean>

    fun setClearUnfinishedDownloadsWithBrowsingData(enabled: Boolean)
}

@ContributesBinding(AppScope::class)
@SingleIn(AppScope::class)
class RealDownloadsSettings @Inject constructor(
    sharedPreferencesProvider: SharedPreferencesProvider,
) : DownloadsSettings {

    private val preferences: SharedPreferences =
        sharedPreferencesProvider.getSharedPreferences(FILENAME, multiprocess = false)

    private val _clearUnfinished = MutableStateFlow(preferences.getBoolean(KEY_CLEAR_UNFINISHED, true))
    override val clearUnfinishedDownloadsWithBrowsingData: StateFlow<Boolean> = _clearUnfinished.asStateFlow()

    override fun setClearUnfinishedDownloadsWithBrowsingData(enabled: Boolean) {
        preferences.edit { putBoolean(KEY_CLEAR_UNFINISHED, enabled) }
        _clearUnfinished.value = enabled
    }

    companion object {
        private const val FILENAME = "com.duckduckgo.downloads.settings.prefs"
        private const val KEY_CLEAR_UNFINISHED = "KEY_CLEAR_UNFINISHED_WITH_BROWSING_DATA"
    }
}
