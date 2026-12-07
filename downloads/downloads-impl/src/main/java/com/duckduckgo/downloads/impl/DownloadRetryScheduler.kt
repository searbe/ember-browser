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
import com.duckduckgo.common.utils.CurrentTimeProvider
import com.duckduckgo.di.scopes.AppScope
import com.duckduckgo.downloads.api.DownloadsRepository
import com.duckduckgo.downloads.api.model.DownloadItem
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import logcat.logcat
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.inject.Inject

sealed class RetryDecision {
    /** Another attempt is scheduled. [attempt] counts from 0 within the current run of failures. */
    data class Scheduled(val attempt: Int, val delaySeconds: Long) : RetryDecision()

    /** The download got no further for too long, so it is left as failed. */
    data object GaveUp : RetryDecision()
}

/**
 * Retries a failed download on its own, less and less often, and gives up when it has got no further for a long time.
 *
 * The count of failures and the time of the first one are kept on the download's row, so the limit still holds when
 * the process is restarted between attempts. Only bytes beyond what the file held at an earlier failure count as
 * progress: a server that makes every attempt start from zero would otherwise be retried for ever.
 */
interface DownloadRetryScheduler {
    suspend fun onFailure(item: DownloadItem): RetryDecision

    /** Call when a transfer of [item] starts, so progress can be judged without reading the database per chunk. */
    fun onTransferStart(item: DownloadItem)

    /** @return true once, when [bytesDownloaded] passes what the file held at the last failure. Follow with [clearFailures]. */
    fun isNewProgress(downloadId: Long, bytesDownloaded: Long): Boolean

    suspend fun clearFailures(downloadId: Long)

    /** Drops any pending attempt for [downloadId]. */
    fun cancel(downloadId: Long)
}

@ContributesBinding(AppScope::class)
@SingleIn(AppScope::class)
class RealDownloadRetryScheduler @Inject constructor(
    private val workManager: WorkManager,
    private val downloadsRepository: DownloadsRepository,
    private val currentTimeProvider: CurrentTimeProvider,
) : DownloadRetryScheduler {

    private val highWaterBytes = ConcurrentHashMap<Long, Long>()

    override suspend fun onFailure(item: DownloadItem): RetryDecision {
        val downloadId = item.downloadId
        val now = currentTimeProvider.currentTimeMillis()
        val firstFailureAt = item.firstFailureAt.takeIf { it > 0 } ?: now

        if (item.retryCount > 0 && now - firstFailureAt >= GIVE_UP_AFTER_MILLIS) {
            logcat { "Giving up on download $downloadId after ${item.retryCount} failed attempts" }
            highWaterBytes.remove(downloadId)
            downloadsRepository.updateRetryState(downloadId, retryCount = 0, firstFailureAt = 0, retryHighWaterBytes = 0)
            return RetryDecision.GaveUp
        }

        val highWater = maxOf(item.retryHighWaterBytes, File(item.filePath).length())
        highWaterBytes[downloadId] = highWater
        downloadsRepository.updateRetryState(downloadId, item.retryCount + 1, firstFailureAt, highWater)

        val delaySeconds = delaySeconds(item.retryCount)
        logcat { "Retrying download $downloadId in $delaySeconds s" }
        // No network constraint: attempts keep failing while offline, which is what lets the time limit run out.
        val request = OneTimeWorkRequestBuilder<FileDownloadWorker>()
            .setInputData(
                Data.Builder().putLong(DOWNLOAD_ID, downloadId).putBoolean(IS_RESUME, true).putBoolean(IS_AUTO_RETRY, true).build(),
            )
            .setInitialDelay(delaySeconds, TimeUnit.SECONDS)
            .addTag(downloadWorkTag(item.browserMode))
            .build()
        workManager.enqueueUniqueWork(resumeWorkName(downloadId), ExistingWorkPolicy.REPLACE, request)
        return RetryDecision.Scheduled(attempt = item.retryCount, delaySeconds = delaySeconds)
    }

    override fun onTransferStart(item: DownloadItem) {
        if (item.retryCount > 0) {
            highWaterBytes[item.downloadId] = item.retryHighWaterBytes
        } else {
            highWaterBytes.remove(item.downloadId)
        }
    }

    override fun isNewProgress(downloadId: Long, bytesDownloaded: Long): Boolean {
        val highWater = highWaterBytes[downloadId] ?: return false
        if (bytesDownloaded <= highWater) return false
        return highWaterBytes.remove(downloadId) != null
    }

    override suspend fun clearFailures(downloadId: Long) {
        highWaterBytes.remove(downloadId)
        downloadsRepository.updateRetryState(downloadId, retryCount = 0, firstFailureAt = 0, retryHighWaterBytes = 0)
    }

    override fun cancel(downloadId: Long) {
        highWaterBytes.remove(downloadId)
        workManager.cancelUniqueWork(resumeWorkName(downloadId))
    }

    companion object {
        const val GIVE_UP_AFTER_MILLIS = 2 * 60 * 60 * 1000L
        private const val FIRST_DELAY_SECONDS = 5L
        private const val MAX_DELAY_SECONDS = 240L

        fun delaySeconds(failures: Int): Long = (FIRST_DELAY_SECONDS shl failures.coerceIn(0, 10)).coerceAtMost(MAX_DELAY_SECONDS)

        /** One name per download, so a manual resume and a scheduled retry can never both be queued. */
        fun resumeWorkName(downloadId: Long) = "download-resume-$downloadId"

        /** On every piece of download work, so clearing a mode's data can cancel what is queued for it. */
        fun downloadWorkTag(browserMode: String?) = "download-mode-${browserMode ?: "REGULAR"}"
    }
}
