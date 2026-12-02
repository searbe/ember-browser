/*
 * Copyright (c) 2022 DuckDuckGo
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

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Environment
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.LifecycleOwner
import com.duckduckgo.app.di.AppCoroutineScope
import com.duckduckgo.app.lifecycle.MainProcessLifecycleObserver
import com.duckduckgo.app.statistics.pixels.Pixel
import com.duckduckgo.browsermode.api.BrowserMode
import com.duckduckgo.common.utils.CurrentTimeProvider
import com.duckduckgo.common.utils.DispatcherProvider
import com.duckduckgo.common.utils.extensions.registerNotExportedReceiver
import com.duckduckgo.di.scopes.AppScope
import com.duckduckgo.downloads.api.*
import com.duckduckgo.downloads.api.FileDownloader.PendingFileDownload
import com.duckduckgo.downloads.impl.pixels.DownloadsPixelName.DOWNLOAD_REQUEST_CANCELLED_BY_USER
import com.duckduckgo.downloads.impl.pixels.DownloadsPixelName.DOWNLOAD_REQUEST_RETRIED
import com.duckduckgo.downloads.store.DownloadStatus.FAILED
import com.duckduckgo.downloads.store.DownloadStatus.FINISHED
import com.duckduckgo.downloads.store.DownloadStatus.PAUSED
import com.duckduckgo.downloads.store.DownloadStatus.STARTED
import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import logcat.logcat
import java.io.File
import java.time.LocalDateTime
import javax.inject.Inject

@ContributesIntoSet(
    scope = AppScope::class,
    binding = binding<MainProcessLifecycleObserver>(),
)
@SingleIn(AppScope::class)
class FileDownloadNotificationActionReceiver @Inject constructor(
    private val context: Context,
    private val fileDownloader: FileDownloader,
    private val fileDownloadNotificationManager: FileDownloadNotificationManager,
    private val downloadsRepository: DownloadsRepository,
    @AppCoroutineScope private val coroutineScope: CoroutineScope,
    private val dispatcherProvider: DispatcherProvider,
    private val pixel: Pixel,
    private val failedDownloadRetryUrlStore: FailedDownloadRetryUrlStore,
    private val newDownloadState: InternalNewDownloadState,
    private val downloadController: DownloadController,
    private val urlFileDownloadCallManager: UrlFileDownloadCallManager,
    private val currentTimeProvider: CurrentTimeProvider,
) : BroadcastReceiver(), MainProcessLifecycleObserver {

    override fun onCreate(owner: LifecycleOwner) {
        super.onCreate(owner)
        logcat { "Registering file download notification action receiver" }
        context.registerNotExportedReceiver(this, IntentFilter(INTENT_DOWNLOADS_NOTIFICATION_ACTION))

        // When the app process is killed and restarted, this onCreate method is called and we take the opportunity
        // to clean up the pending downloads that were in progress and will be no longer downloading.
        coroutineScope.launch(dispatcherProvider.io()) {
            purgePendingDownloads()
        }
    }

    override fun onDestroy(owner: LifecycleOwner) {
        super.onDestroy(owner)
        context.unregisterReceiver(this)
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != INTENT_DOWNLOADS_NOTIFICATION_ACTION) return

        val downloadId = intent.getLongExtra(DOWNLOAD_ID_EXTRA, -1)
        if (downloadId == -1L) return

        if (shouldDismissNotification(intent)) fileDownloadNotificationManager.cancelDownloadFileNotification(downloadId)

        if (isCancelIntent(intent)) {
            logcat { "Received cancel download intent for download id $downloadId" }
            pixel.fire(DOWNLOAD_REQUEST_CANCELLED_BY_USER)

            coroutineScope.launch(dispatcherProvider.io()) {
                val item = downloadsRepository.getDownloadItem(downloadId)
                val transferring = urlFileDownloadCallManager.isActive(downloadId)
                downloadsRepository.delete(downloadId)
                downloadController.stopRetrying(downloadId)
                // A running transfer removes its own file when it stops. One waiting for a retry has nothing running to do that.
                if (item != null && !transferring && item.downloadStatus != FINISHED) File(item.filePath).delete()
            }
        } else if (isPauseIntent(intent)) {
            logcat { "Received pause download intent for download id $downloadId" }
            coroutineScope.launch(dispatcherProvider.io()) {
                downloadController.pause(downloadId)
            }
        } else if (isRetryIntent(intent)) {
            logcat { "Received retry download intent for download id $downloadId" }
            pixel.fire(DOWNLOAD_REQUEST_RETRIED)

            coroutineScope.launch(dispatcherProvider.io()) {
                if (downloadsRepository.getDownloadItem(downloadId)?.url != null) {
                    downloadController.resume(downloadId)
                    return@launch
                }
                val url = failedDownloadRetryUrlStore.getRetryUrl(downloadId) ?: return@launch
                failedDownloadRetryUrlStore.removeRetryUrl(downloadId)
                val pendingDownload = PendingFileDownload(
                    url = url,
                    subfolder = Environment.DIRECTORY_DOWNLOADS,
                    // an app-level action with no live browsing session uses the Regular mode jar
                    browserMode = BrowserMode.REGULAR,
                )
                logcat { "Retrying download for $url" }
                downloadsRepository.delete(downloadId)
                fileDownloader.enqueueDownload(pendingDownload)
            }
        } else if (isDismissIntent(intent)) {
            logcat { "Received dismiss download intent for download id $downloadId" }
            coroutineScope.launch(dispatcherProvider.io()) {
                failedDownloadRetryUrlStore.removeRetryUrl(downloadId)
            }
        } else if (isDownloadSeenIntent(intent)) {
            newDownloadState.onNewDownloadAcknowledged()
        }
    }

    private suspend fun purgePendingDownloads() {
        val hasActiveDownloadNotifications = NotificationManagerCompat.from(context)
            .activeNotifications
            .any { it.notification.channelId in downloadNotificationChannelIds }

        if (!hasActiveDownloadNotifications) {
            failedDownloadRetryUrlStore.clear()
        }

        val downloads = downloadsRepository.getDownloads()

        // The process died while these were transferring. Ones that can be resumed stay in the list as paused,
        // with their bytes on disk; the rest can't continue and are removed.
        val interrupted = downloads.filter { it.downloadStatus == STARTED && !urlFileDownloadCallManager.isActive(it.downloadId) }
        interrupted.forEach { fileDownloadNotificationManager.cancelDownloadFileNotification(it.downloadId) }
        val (resumable, lost) = interrupted.partition { it.url != null }
        resumable.forEach { downloadsRepository.updateStatus(it.downloadId, PAUSED) }
        downloadsRepository.delete(lost.map { it.downloadId })

        val unfinished = downloads.filter {
            it.downloadStatus != FINISHED && it.url != null && !urlFileDownloadCallManager.isActive(it.downloadId)
        }

        // Every unfinished download made on this device has a file from its first moment. A row without one was
        // copied here by a device transfer, or its file was removed outside the app: either way it can go.
        val (present, orphaned) = unfinished.partition { File(it.filePath).exists() }
        orphaned.forEach { downloadController.stopRetrying(it.downloadId) }
        downloadsRepository.delete(orphaned.map { it.downloadId })

        // An address is kept only to resume. A download nobody came back to gives its address up.
        val cutOff = currentTimeProvider.localDateTimeNow().minusDays(KEEP_RESUME_DATA_DAYS)
        present
            .filter { it.downloadStatus == PAUSED || it.downloadStatus == FAILED }
            .filter { runCatching { LocalDateTime.parse(it.createdAt).isBefore(cutOff) }.getOrDefault(false) }
            .forEach {
                downloadsRepository.clearResumeData(it.downloadId)
                downloadsRepository.updateStatus(it.downloadId, FAILED)
            }
    }

    companion object {
        private val downloadNotificationChannelIds = setOf(
            FileDownloadNotificationChannelType.FILE_DOWNLOADING.id,
            FileDownloadNotificationChannelType.FILE_DOWNLOADED.id,
        )
        private const val KEEP_RESUME_DATA_DAYS = 7L
        private const val INTENT_DOWNLOADS_NOTIFICATION_ACTION = "com.duckduckgo.downloads.notification.action"
        private const val CTA = "CTA"
        private const val EXTRA_CANCEL = "EXTRA_CANCEL"
        private const val EXTRA_RETRY = "EXTRA_RETRY"
        private const val EXTRA_PAUSE = "EXTRA_PAUSE"
        private const val EXTRA_DISMISS = "EXTRA_DISMISS"
        private const val EXTRA_DOWNLOAD_SEEN = "EXTRA_DOWNLOAD_SEEN"
        private const val DISMISS_NOTIFICATION_EXTRA = "DISMISS_NOTIFICATION_EXTRA"
        private const val DOWNLOAD_ID_EXTRA = "downloadId"

        fun cancelDownloadIntent(context: Context, downloadId: Long): Intent {
            return Intent(INTENT_DOWNLOADS_NOTIFICATION_ACTION).apply {
                setPackage(context.packageName)
                putExtra(DOWNLOAD_ID_EXTRA, downloadId)
                putExtra(CTA, EXTRA_CANCEL)
            }
        }

        fun pauseDownloadIntent(context: Context, downloadId: Long): Intent {
            return Intent(INTENT_DOWNLOADS_NOTIFICATION_ACTION).apply {
                setPackage(context.packageName)
                putExtra(DOWNLOAD_ID_EXTRA, downloadId)
                putExtra(CTA, EXTRA_PAUSE)
            }
        }

        fun retryDownloadIntent(context: Context, downloadId: Long): Intent {
            return Intent(INTENT_DOWNLOADS_NOTIFICATION_ACTION).apply {
                setPackage(context.packageName)
                putExtra(DOWNLOAD_ID_EXTRA, downloadId)
                putExtra(CTA, EXTRA_RETRY)
                // we only need to manually dismiss the notification in download retries. This is because
                // the new retry will have a different download id
                putExtra(DISMISS_NOTIFICATION_EXTRA, true)
            }
        }

        /** Retry for the "retrying" notification. The download's next notification reuses its id, so nothing is dismissed here. */
        fun retryNowIntent(context: Context, downloadId: Long): Intent {
            return Intent(INTENT_DOWNLOADS_NOTIFICATION_ACTION).apply {
                setPackage(context.packageName)
                putExtra(DOWNLOAD_ID_EXTRA, downloadId)
                putExtra(CTA, EXTRA_RETRY)
            }
        }

        fun dismissDownloadIntent(context: Context, downloadId: Long): Intent {
            return Intent(INTENT_DOWNLOADS_NOTIFICATION_ACTION).apply {
                setPackage(context.packageName)
                putExtra(DOWNLOAD_ID_EXTRA, downloadId)
                putExtra(CTA, EXTRA_DISMISS)
            }
        }

        fun downloadSeenIntent(context: Context, downloadId: Long): Intent {
            return Intent(INTENT_DOWNLOADS_NOTIFICATION_ACTION).apply {
                setPackage(context.packageName)
                putExtra(DOWNLOAD_ID_EXTRA, downloadId)
                putExtra(CTA, EXTRA_DOWNLOAD_SEEN)
            }
        }

        private fun isCancelIntent(intent: Intent): Boolean {
            return intent.getStringExtra(CTA) == EXTRA_CANCEL
        }

        private fun isPauseIntent(intent: Intent): Boolean {
            return intent.getStringExtra(CTA) == EXTRA_PAUSE
        }

        private fun isRetryIntent(intent: Intent): Boolean {
            return intent.getStringExtra(CTA) == EXTRA_RETRY
        }

        private fun isDismissIntent(intent: Intent): Boolean {
            return intent.getStringExtra(CTA) == EXTRA_DISMISS
        }

        private fun isDownloadSeenIntent(intent: Intent): Boolean {
            return intent.getStringExtra(CTA) == EXTRA_DOWNLOAD_SEEN
        }

        private fun shouldDismissNotification(intent: Intent): Boolean {
            return intent.getBooleanExtra(DISMISS_NOTIFICATION_EXTRA, false)
        }
    }
}
