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

import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.duckduckgo.di.scopes.AppScope
import com.duckduckgo.downloads.api.DownloadsRepository
import com.duckduckgo.downloads.api.FileDownloadNotificationManager
import com.duckduckgo.downloads.store.DownloadStatus
import dev.zacsweers.metro.ContributesBinding
import logcat.logcat
import javax.inject.Inject

interface DownloadController {
    suspend fun pause(downloadId: Long)

    /** Continues a paused, failed or interrupted download now. Also what "retry" does. */
    suspend fun resume(downloadId: Long)

    /** For a download being removed: drops its pending automatic retry and the notification that goes with it. */
    fun stopRetrying(downloadId: Long)
}

@ContributesBinding(AppScope::class)
class RealDownloadController @Inject constructor(
    private val workManager: WorkManager,
    private val downloadsRepository: DownloadsRepository,
    private val urlFileDownloadCallManager: UrlFileDownloadCallManager,
    private val retryScheduler: DownloadRetryScheduler,
    private val fileDownloadNotificationManager: FileDownloadNotificationManager,
) : DownloadController {

    override suspend fun pause(downloadId: Long) {
        if (!urlFileDownloadCallManager.pause(downloadId)) {
            // Nothing is transferring: the worker hasn't picked the download up yet, or it is waiting for its next retry.
            val item = downloadsRepository.getDownloadItem(downloadId) ?: return
            if (item.downloadStatus == DownloadStatus.STARTED || item.downloadStatus == DownloadStatus.RETRYING) {
                stopRetrying(downloadId)
                retryScheduler.clearFailures(downloadId)
                downloadsRepository.updateStatus(downloadId, DownloadStatus.PAUSED)
            }
        }
    }

    override suspend fun resume(downloadId: Long) {
        if (urlFileDownloadCallManager.isActive(downloadId)) return
        val item = downloadsRepository.getDownloadItem(downloadId) ?: return
        if (item.downloadStatus == DownloadStatus.FINISHED || item.url == null) return

        logcat { "Enqueueing resume of download $downloadId" }
        retryScheduler.cancel(downloadId)
        retryScheduler.clearFailures(downloadId)
        downloadsRepository.updateStatus(downloadId, DownloadStatus.STARTED)
        val request = OneTimeWorkRequestBuilder<FileDownloadWorker>()
            .setInputData(Data.Builder().putLong(DOWNLOAD_ID, downloadId).putBoolean(IS_RESUME, true).build())
            .addTag(RealDownloadRetryScheduler.downloadWorkTag(item.browserMode))
            .build()
        workManager.enqueueUniqueWork(RealDownloadRetryScheduler.resumeWorkName(downloadId), ExistingWorkPolicy.REPLACE, request)
    }

    override fun stopRetrying(downloadId: Long) {
        retryScheduler.cancel(downloadId)
        fileDownloadNotificationManager.cancelDownloadFileNotification(downloadId)
    }
}
