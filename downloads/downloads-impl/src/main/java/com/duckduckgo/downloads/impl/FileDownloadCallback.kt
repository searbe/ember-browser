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

import com.duckduckgo.app.di.AppCoroutineScope
import com.duckduckgo.app.statistics.pixels.Pixel
import com.duckduckgo.common.utils.DispatcherProvider
import com.duckduckgo.common.utils.plugins.PluginPoint
import com.duckduckgo.di.scopes.AppScope
import com.duckduckgo.downloads.api.*
import com.duckduckgo.downloads.api.DownloadCommand.ShowDownloadStartedMessage
import com.duckduckgo.downloads.api.DownloadCommand.ShowDownloadSuccessMessage
import com.duckduckgo.downloads.api.DownloadFailReason.*
import com.duckduckgo.downloads.api.model.DownloadItem
import com.duckduckgo.downloads.impl.R.string
import com.duckduckgo.downloads.impl.pixels.DownloadsPixelName
import com.duckduckgo.downloads.impl.pixels.DownloadsPixelName.DOWNLOAD_REQUEST_FAILED
import com.duckduckgo.downloads.impl.pixels.DownloadsPixelName.DOWNLOAD_REQUEST_STARTED
import com.duckduckgo.downloads.impl.pixels.DownloadsPixelName.DOWNLOAD_REQUEST_SUCCEEDED
import com.duckduckgo.downloads.store.DownloadStatus.FAILED
import com.duckduckgo.downloads.store.DownloadStatus.FINISHED
import com.duckduckgo.downloads.store.DownloadStatus.PAUSED
import com.duckduckgo.downloads.store.DownloadStatus.RETRYING
import com.duckduckgo.downloads.store.DownloadStatus.STARTED
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import logcat.asLog
import logcat.logcat
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject

interface DownloadCallback {
    /**
     * Called when a download started. Takes a [downloadItem] as parameter with all data related to the file that is downloaded.
     */
    fun onStart(downloadItem: DownloadItem)

    /**
     * Called during the download progress. Takes as parameters the [downloadId] and the [progress] of the download.
     */
    fun onProgress(downloadId: Long, filename: String, progress: Int, bytesDownloaded: Long, totalBytes: Long)

    /**
     * Called when a paused, failed or interrupted download starts transferring again.
     */
    fun onResume(downloadItem: DownloadItem)

    /**
     * Called when the server answered. [totalBytes] is the size of the whole file, 0 if unknown.
     * [resumeValidator] is what a later resume sends as If-Range.
     */
    fun onResponse(downloadId: Long, totalBytes: Long, resumeValidator: String?)

    /**
     * Called when the user paused the download. The bytes written so far stay on disk.
     */
    fun onPause(downloadId: Long)

    /**
     * Called when a download done using the DownloadManager finishes with success. Takes as parameters the [downloadId] and [contentLength]
     * provided by the DownloadManager.
     */
    fun onSuccess(downloadId: Long, contentLength: Long, file: File, mimeType: String?)

    /**
     * Called when a download done without using the DownloadManager finishes with success. Takes as parameters the [file]
     * downloaded and the [mimeType] associated with the download.
     */
    fun onSuccess(file: File, mimeType: String?)

    /**
     * Called when the download fails. Takes as optional parameter the [url] which started the download. Takes optional parameters download [url] and
     * [downloadId] and a mandatory parameter [reason] describing why the download has failed.
     */
    fun onError(url: String? = null, downloadId: Long? = null, reason: DownloadFailReason)

    /**
     * Called when the download is cancelled from the app or from the notification. Takes as mandatory parameter the [downloadId] provided by
     * the DownloadManager.
     */
    fun onCancel(downloadId: Long)
}

@ContributesBinding(
    scope = AppScope::class,
    binding = binding<DownloadCallback>(),
)
@ContributesBinding(
    scope = AppScope::class,
    binding = binding<DownloadStateListener>(),
)
@SingleIn(AppScope::class)
class FileDownloadCallback @Inject constructor(
    private val fileDownloadNotificationManager: FileDownloadNotificationManager,
    private val downloadsRepository: DownloadsRepository,
    private val pixel: Pixel,
    private val dispatchers: DispatcherProvider,
    @AppCoroutineScope private val appCoroutineScope: CoroutineScope,
    private val mediaScanner: MediaScanner,
    private val failedDownloadRetryUrlStore: FailedDownloadRetryUrlStore,
    private val fileDownloadCallbackPlugins: PluginPoint<FileDownloadCallbackPlugin>,
    private val downloadProgressTracker: DownloadProgressTracker,
    private val retryScheduler: DownloadRetryScheduler,
) : DownloadCallback, DownloadStateListener {

    // Callbacks for one download arrive in order on the worker thread. Their database work goes through one queue
    // so it keeps that order, and a failure can never be written before the row it belongs to.
    private val databaseWork = Channel<suspend () -> Unit>(Channel.UNLIMITED)

    init {
        appCoroutineScope.launch(dispatchers.io()) {
            for (work in databaseWork) {
                try {
                    work()
                } catch (e: Exception) {
                    // Stop only when this scope is cancelled. A cancellation raised inside one piece of work
                    // must not end the queue, or no later state would ever be written.
                    currentCoroutineContext().ensureActive()
                    logcat { "Download state update failed: ${e.asLog()}" }
                }
            }
        }
    }

    private val notifiedProgress = ConcurrentHashMap<Long, Int>()

    private fun inOrder(work: suspend () -> Unit) {
        databaseWork.trySend(work)
    }

    private val command = Channel<DownloadCommand>(1, BufferOverflow.DROP_OLDEST)

    override fun onStart(downloadItem: DownloadItem) {
        logcat { "Download started for file ${downloadItem.fileName}" }
        pixel.fire(DOWNLOAD_REQUEST_STARTED)
        val downloadStartedMessage = ShowDownloadStartedMessage(
            messageId = string.downloadsDownloadStartedMessage,
            fileName = downloadItem.fileName,
            contentLength = downloadItem.contentLength,
        )
        fileDownloadNotificationManager.showDownloadInProgressNotification(downloadItem.downloadId, downloadItem.fileName)
        inOrder {
            command.send(downloadStartedMessage)
            downloadsRepository.insert(downloadItem)
        }
    }

    override fun onProgress(downloadId: Long, filename: String, progress: Int, bytesDownloaded: Long, totalBytes: Long) {
        downloadProgressTracker.update(downloadId, bytesDownloaded, totalBytes)
        if (retryScheduler.isNewProgress(downloadId, bytesDownloaded)) {
            inOrder { retryScheduler.clearFailures(downloadId) }
        }
        // Byte counts arrive on a timer as well as per percent. The notification only shows the percent, and posting
        // it more often than it changes can run into the system's limit on notification updates.
        if (notifiedProgress.put(downloadId, progress) != progress) {
            fileDownloadNotificationManager.showDownloadInProgressNotification(downloadId, filename, progress)
        }
    }

    override fun onResume(downloadItem: DownloadItem) {
        logcat { "Download resumed for file ${downloadItem.fileName}" }
        retryScheduler.onTransferStart(downloadItem)
        notifiedProgress.remove(downloadItem.downloadId)
        fileDownloadNotificationManager.showDownloadInProgressNotification(downloadItem.downloadId, downloadItem.fileName)
        inOrder {
            downloadsRepository.updateStatus(downloadItem.downloadId, STARTED)
        }
    }

    override fun onResponse(downloadId: Long, totalBytes: Long, resumeValidator: String?) {
        inOrder {
            downloadsRepository.updateResumeInfo(downloadId, totalBytes, resumeValidator)
        }
    }

    override fun onPause(downloadId: Long) {
        logcat { "Download paused for id $downloadId" }
        retryScheduler.cancel(downloadId)
        notifiedProgress.remove(downloadId)
        downloadProgressTracker.clear(downloadId)
        fileDownloadNotificationManager.cancelDownloadFileNotification(downloadId)
        inOrder {
            retryScheduler.clearFailures(downloadId)
            downloadsRepository.updateStatus(downloadId, PAUSED)
        }
    }

    override fun onSuccess(downloadId: Long, contentLength: Long, file: File, mimeType: String?) {
        logcat { "Download succeeded for file ${file.name} / $mimeType / $contentLength" }
        pixel.fire(DOWNLOAD_REQUEST_SUCCEEDED)
        downloadProgressTracker.clear(downloadId)
        retryScheduler.cancel(downloadId)
        notifiedProgress.remove(downloadId)
        fileDownloadNotificationManager.showDownloadFinishedNotification(
            downloadId = downloadId,
            file = file,
            mimeType = mimeType,
        )
        inOrder {
            downloadsRepository.update(downloadId = downloadId, downloadStatus = FINISHED, contentLength = contentLength)
            mediaScanner.scan(file)
            downloadsRepository.getDownloadItem(downloadId)?.let {
                command.send(
                    ShowDownloadSuccessMessage(
                        messageId = string.downloadsDownloadFinishedMessage,
                        fileName = it.fileName,
                        filePath = it.filePath,
                    ),
                )
            }
            fileDownloadCallbackPlugins.getPlugins().forEach { it.onFileDownloaded() }
        }
    }

    override fun onSuccess(file: File, mimeType: String?) {
        logcat { "Download succeeded for file with name ${file.name} / $mimeType" }
        pixel.fire(DOWNLOAD_REQUEST_SUCCEEDED)
        fileDownloadNotificationManager.showDownloadFinishedNotification(
            downloadId = 0,
            file = file,
            mimeType = mimeType,
        )
        inOrder {
            downloadsRepository.update(fileName = file.name, downloadStatus = FINISHED, contentLength = file.length())
            mediaScanner.scan(file)
            command.send(
                ShowDownloadSuccessMessage(
                    messageId = string.downloadsDownloadFinishedMessage,
                    fileName = file.name,
                    filePath = file.absolutePath,
                    mimeType = mimeType,
                ),
            )
            fileDownloadCallbackPlugins.getPlugins().forEach { it.onFileDownloaded() }
        }
    }

    override fun onError(url: String?, downloadId: Long?, reason: DownloadFailReason) {
        logcat { "Failed to download file (id = $downloadId) and reason $reason." }
        downloadId?.let {
            downloadProgressTracker.clear(it)
            notifiedProgress.remove(it)
        }
        handleFailedDownload(downloadId = downloadId, url = url, reason = reason)
    }

    override fun onCancel(downloadId: Long) {
        // This is a cancelled download either from the app or from the notification.
        // If the database doesn't contain a record for that downloadId it means the download was cancelled by the user from the
        // application. A cancel pixel is sent as it was the user's decision to cancel the started download.
        // If there is a record in the database it will be removed as the download was cancelled from the notification and a cancel pixel sent.
        inOrder {
            val item = downloadsRepository.getDownloadItem(downloadId)
            if (item == null) {
                logcat { "Cancelled download file with downloadId $downloadId from the app." }
            } else {
                logcat { "Cancelled to download file with downloadId $downloadId from the notification." }
                downloadsRepository.delete(listOf(downloadId))
            }
            pixel.fire(DownloadsPixelName.DOWNLOAD_REQUEST_CANCELLED)
        }
        downloadProgressTracker.clear(downloadId)
        retryScheduler.cancel(downloadId)
        notifiedProgress.remove(downloadId)
        fileDownloadNotificationManager.cancelDownloadFileNotification(downloadId)
    }

    override fun commands(): Flow<DownloadCommand> {
        return command.receiveAsFlow()
    }

    private fun handleFailedDownload(downloadId: Long?, url: String?, reason: DownloadFailReason) {
        val messageId = when (reason) {
            ConnectionRefused -> R.string.downloadsErrorMessage
            Other, UnsupportedUrlType, DataUriParseException, ServerRejected -> R.string.downloadsDownloadGenericErrorMessage
        }
        val downloadFailedMessage = DownloadCommand.ShowDownloadFailedMessage(messageId = messageId)
        inOrder {
            val item = downloadId?.let { downloadsRepository.getDownloadItem(it) }
            when {
                downloadId == null || item?.url == null -> {
                    downloadId?.let { downloadsRepository.delete(listOf(it)) }
                    url?.let { failedDownloadRetryUrlStore.saveRetryUrl(downloadId ?: 0, it) }
                    reportFailure(downloadId ?: 0, url, downloadFailedMessage)
                }

                // The user paused while this failure was on its way here. Their pause stands.
                item.downloadStatus == PAUSED -> Unit

                reason == ServerRejected -> giveUp(item, url, downloadFailedMessage)

                else -> when (val decision = retryScheduler.onFailure(item)) {
                    is RetryDecision.Scheduled -> {
                        downloadsRepository.updateStatus(downloadId, RETRYING)
                        fileDownloadNotificationManager.showDownloadRetryingNotification(downloadId, item.fileName)
                        // One failure report per run of failures; the notification covers the attempts after it.
                        if (decision.attempt == 0) {
                            pixel.fire(DOWNLOAD_REQUEST_FAILED)
                            command.send(downloadFailedMessage)
                        }
                    }

                    RetryDecision.GaveUp -> giveUp(item, url, downloadFailedMessage)
                }
            }
        }
    }

    private suspend fun giveUp(item: DownloadItem, url: String?, message: DownloadCommand) {
        retryScheduler.clearFailures(item.downloadId)
        downloadsRepository.updateStatus(item.downloadId, FAILED)
        reportFailure(item.downloadId, url, message)
    }

    private suspend fun reportFailure(downloadId: Long, url: String?, message: DownloadCommand) {
        pixel.fire(DOWNLOAD_REQUEST_FAILED)
        fileDownloadNotificationManager.showDownloadFailedNotification(downloadId, url)
        command.send(message)
    }
}
