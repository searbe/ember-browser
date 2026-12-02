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

import androidx.work.WorkManager
import com.duckduckgo.browsermode.api.BrowserMode
import com.duckduckgo.dataclearing.api.plugin.ClearableData
import com.duckduckgo.dataclearing.api.plugin.DataClearingPlugin
import com.duckduckgo.di.scopes.AppScope
import com.duckduckgo.downloads.api.DownloadsRepository
import com.duckduckgo.downloads.api.model.DownloadItem
import com.duckduckgo.downloads.store.DownloadStatus
import dev.zacsweers.metro.ContributesIntoSet
import logcat.logcat
import java.io.File
import javax.inject.Inject

/**
 * Removes unfinished downloads when browsing data is cleared, because they carry the address they were
 * downloading from. Finished downloads hold no address and are left alone.
 */
@ContributesIntoSet(AppScope::class)
class DownloadsDataClearingPlugin @Inject constructor(
    private val downloadsRepository: DownloadsRepository,
    private val downloadsSettings: DownloadsSettings,
    private val failedDownloadRetryUrlStore: FailedDownloadRetryUrlStore,
    private val downloadController: DownloadController,
    private val workManager: WorkManager,
) : DataClearingPlugin {

    override suspend fun onClearData(types: Set<ClearableData>) {
        val requested = types.flatMap { type ->
            when (type) {
                ClearableData.BrowserData.All -> BrowserMode.entries
                is ClearableData.BrowserData.AllForMode -> listOf(type.mode)
                is ClearableData.UnfinishedDownloads.AllForMode -> listOf(type.mode)
                else -> emptyList()
            }
        }.toSet()
        // The setting is about regular browsing. Nothing from a Fire session may outlive it.
        val keepRegular = !downloadsSettings.clearUnfinishedDownloadsWithBrowsingData.value
        val modes = if (keepRegular) requested - BrowserMode.REGULAR else requested
        if (modes.isEmpty()) return

        // Queued work first: a download still looking up its file details has no row yet, and would start after the clear.
        modes.forEach { workManager.cancelAllWorkByTag(RealDownloadRetryScheduler.downloadWorkTag(it.name)) }

        val unfinished = downloadsRepository.getDownloads().filter { it.downloadStatus != DownloadStatus.FINISHED && it.mode() in modes }
        logcat { "Removing ${unfinished.size} unfinished downloads with browsing data" }
        // Deleting the row also stops a transfer that is still running.
        downloadsRepository.delete(unfinished.map { it.downloadId })
        unfinished.forEach {
            File(it.filePath).delete()
            downloadController.stopRetrying(it.downloadId)
        }

        // Addresses kept for the Retry action of a failed download's notification don't record a mode.
        if (BrowserMode.REGULAR in modes) failedDownloadRetryUrlStore.clear()

        // WorkManager keeps the input of finished work for a while, and for a download that includes its address.
        workManager.pruneWork()
    }

    private fun DownloadItem.mode(): BrowserMode = BrowserMode.entries.firstOrNull { it.name == browserMode } ?: BrowserMode.REGULAR
}
