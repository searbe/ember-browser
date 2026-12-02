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

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.cash.turbine.test
import com.duckduckgo.app.statistics.pixels.Pixel
import com.duckduckgo.common.test.CoroutineTestRule
import com.duckduckgo.common.utils.plugins.PluginPoint
import com.duckduckgo.downloads.api.DownloadCommand.ShowDownloadFailedMessage
import com.duckduckgo.downloads.api.DownloadCommand.ShowDownloadStartedMessage
import com.duckduckgo.downloads.api.DownloadCommand.ShowDownloadSuccessMessage
import com.duckduckgo.downloads.api.DownloadFailReason
import com.duckduckgo.downloads.api.DownloadsRepository
import com.duckduckgo.downloads.api.FileDownloadCallbackPlugin
import com.duckduckgo.downloads.api.FileDownloadNotificationManager
import com.duckduckgo.downloads.api.model.DownloadItem
import com.duckduckgo.downloads.impl.pixels.DownloadsPixelName
import com.duckduckgo.downloads.store.DownloadStatus
import com.duckduckgo.downloads.store.DownloadStatus.FINISHED
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.*
import org.robolectric.annotation.Config
import java.io.File

@RunWith(AndroidJUnit4::class)
@Config(manifest = Config.NONE)
class FileDownloadCallbackTest {

    @get:Rule
    @Suppress("unused")
    val coroutineRule = CoroutineTestRule()

    private val mockDownloadsRepository: DownloadsRepository = mock()

    private val mockPixel: Pixel = mock()

    private val mockFileDownloadNotificationManager: FileDownloadNotificationManager = mock()

    private val mockMediaScanner: MediaScanner = mock()

    private val mockFailedDownloadRetryUrlStore: FailedDownloadRetryUrlStore = mock()

    private val mockFileDownloadCallbackPlugin: FileDownloadCallbackPlugin = mock()

    private val mockDownloadProgressTracker: DownloadProgressTracker = mock()

    private val mockRetryScheduler: DownloadRetryScheduler = mock()

    private lateinit var callback: FileDownloadCallback

    @Before
    fun before() {
        callback = FileDownloadCallback(
            fileDownloadNotificationManager = mockFileDownloadNotificationManager,
            downloadsRepository = mockDownloadsRepository,
            pixel = mockPixel,
            dispatchers = coroutineRule.testDispatcherProvider,
            appCoroutineScope = TestScope(),
            mediaScanner = mockMediaScanner,
            failedDownloadRetryUrlStore = mockFailedDownloadRetryUrlStore,
            fileDownloadCallbackPlugins = FakePluginPoint(listOf(mockFileDownloadCallbackPlugin)),
            downloadProgressTracker = mockDownloadProgressTracker,
            retryScheduler = mockRetryScheduler,
        )
    }

    @Test
    fun whenOnStartCalledThenPixelFiredAndItemInsertedAndDownloadStartedCommandSent() = runTest {
        val item = oneItem()

        callback.onStart(downloadItem = item)

        verify(mockPixel).fire(DownloadsPixelName.DOWNLOAD_REQUEST_STARTED)
        verify(mockDownloadsRepository).insert(downloadItem = item)
        verify(mockFileDownloadNotificationManager).showDownloadInProgressNotification(any(), eq(item.fileName), eq(0))
        callback.commands().test {
            val actualItem = awaitItem()
            assertTrue(actualItem is ShowDownloadStartedMessage)
            assertEquals(R.string.downloadsDownloadStartedMessage, actualItem.messageId)
            assertEquals(item.fileName, (actualItem as ShowDownloadStartedMessage).fileName)
        }
    }

    @Test
    fun whenOnSuccessCalledForDownloadIdThenPixelFiredAndItemUpdatedAndDownloadSuccessCommandSent() = runTest {
        val item = oneItem()
        val updatedContentLength = 20L
        whenever(mockDownloadsRepository.getDownloadItem(item.downloadId)).thenReturn(item.copy(contentLength = updatedContentLength))

        val file: File = mock()
        callback.onSuccess(item.downloadId, updatedContentLength, file, "type")

        verify(mockPixel).fire(DownloadsPixelName.DOWNLOAD_REQUEST_SUCCEEDED)
        verify(mockMediaScanner).scan(file)
        verify(mockDownloadsRepository).update(
            downloadId = item.downloadId,
            downloadStatus = FINISHED,
            contentLength = updatedContentLength,
        )
        verify(mockFileDownloadNotificationManager).showDownloadFinishedNotification(item.downloadId, file, "type")
        callback.commands().test {
            val actualItem = awaitItem()
            assertTrue(actualItem is ShowDownloadSuccessMessage)
            assertEquals(R.string.downloadsDownloadFinishedMessage, actualItem.messageId)
            assertEquals(item.fileName, (actualItem as ShowDownloadSuccessMessage).fileName)
            assertEquals(item.filePath, actualItem.filePath)
        }
    }

    @Test
    fun whenOnSuccessCalledForFileThenPixelFiredAndItemUpdatedAndDownloadSuccessCommandSent() = runTest {
        val item = oneItem()
        val mimeType = "image/jpeg"
        val file = File(item.fileName)

        callback.onSuccess(file = file, mimeType = mimeType)

        verify(mockPixel).fire(DownloadsPixelName.DOWNLOAD_REQUEST_SUCCEEDED)
        verify(mockMediaScanner).scan(file)
        verify(mockDownloadsRepository).update(
            fileName = item.fileName,
            downloadStatus = FINISHED,
            contentLength = file.length(),
        )
        verify(mockFileDownloadNotificationManager).showDownloadFinishedNotification(0, file, mimeType)
        callback.commands().test {
            val actualItem = awaitItem()
            assertTrue(actualItem is ShowDownloadSuccessMessage)
            assertEquals(R.string.downloadsDownloadFinishedMessage, actualItem.messageId)
            assertEquals(item.fileName, (actualItem as ShowDownloadSuccessMessage).fileName)
            assertEquals(item.filePath, actualItem.filePath)
            assertEquals(mimeType, actualItem.mimeType)
        }
    }

    @Test
    fun whenOnErrorCalledForDownloadIdAndConnectionRefusedThenPixelFiredAndItemDeleted() = runTest {
        val downloadId = 1L
        val failReason = DownloadFailReason.ConnectionRefused

        callback.onError(downloadId = downloadId, reason = failReason)

        verify(mockPixel).fire(DownloadsPixelName.DOWNLOAD_REQUEST_FAILED)
        verify(mockDownloadsRepository).delete(
            downloadIdList = listOf(downloadId),
        )
    }

    @Test
    fun whenOnCancelCalledForDownloadIdAndNoItemInDbThenPixelFired() = runTest {
        val downloadId = 1L

        whenever(mockDownloadsRepository.getDownloadItem(downloadId)).thenReturn(null)

        callback.onCancel(downloadId = downloadId)

        verify(mockPixel).fire(DownloadsPixelName.DOWNLOAD_REQUEST_CANCELLED)
        verify(mockDownloadsRepository, never()).delete(listOf(downloadId))
    }

    @Test
    fun whenOnCancelCalledForDownloadIdAndExistingItemInDbThenPixelFired() = runTest {
        val downloadId = 1L
        whenever(mockDownloadsRepository.getDownloadItem(downloadId)).thenReturn(oneItem())

        callback.onCancel(downloadId = downloadId)

        verify(mockPixel).fire(DownloadsPixelName.DOWNLOAD_REQUEST_CANCELLED)
        verify(mockDownloadsRepository).delete(listOf(downloadId))
    }

    @Test
    fun whenOnErrorCalledForUrlAndConnectionRefusedThenPixelFiredAndDownloadFailedCommandSent() = runTest {
        val failReason = DownloadFailReason.ConnectionRefused

        callback.onError(url = "url", reason = failReason)

        verify(mockPixel).fire(DownloadsPixelName.DOWNLOAD_REQUEST_FAILED)
        verify(mockFileDownloadNotificationManager, never()).showDownloadFinishedNotification(any(), any(), anyOrNull())
        callback.commands().test {
            val actualItem = awaitItem()
            assertTrue(actualItem is ShowDownloadFailedMessage)
            assertEquals(R.string.downloadsErrorMessage, actualItem.messageId)
        }
    }

    @Test
    fun whenOnErrorCalledForNoDownloadIdAndUnsupportedUrlThenPixelFiredAndNotificationSentAndDownloadFailedCommandSent() = runTest {
        callback.onError(url = "url", reason = DownloadFailReason.UnsupportedUrlType)

        verify(mockPixel).fire(DownloadsPixelName.DOWNLOAD_REQUEST_FAILED)
        verify(mockFileDownloadNotificationManager).showDownloadFailedNotification(any(), eq("url"))
        callback.commands().test {
            val actualItem = awaitItem()
            assertTrue(actualItem is ShowDownloadFailedMessage)
            assertEquals(R.string.downloadsDownloadGenericErrorMessage, actualItem.messageId)
        }
    }

    @Test
    fun whenOnProgressCalledThenNotificationUpdated() = runTest {
        val downloadId = 1L
        val filename = "file.jpg"
        val progress = 50

        callback.onProgress(downloadId, filename, progress, 50, 100)

        verify(mockFileDownloadNotificationManager).showDownloadInProgressNotification(downloadId, filename, progress)
    }

    @Test
    fun whenOnErrorCalledWithUrlThenRetryUrlSavedToStore() = runTest {
        val downloadId = 1L
        val url = "https://example.com/file.txt"

        callback.onError(url = url, downloadId = downloadId, reason = DownloadFailReason.ConnectionRefused)

        verify(mockFailedDownloadRetryUrlStore).saveRetryUrl(downloadId, url)
    }

    @Test
    fun whenOnErrorCalledWithoutUrlThenRetryUrlNotSavedToStore() = runTest {
        callback.onError(downloadId = 1L, reason = DownloadFailReason.ConnectionRefused)

        verifyNoInteractions(mockFailedDownloadRetryUrlStore)
    }

    @Test
    fun whenOnErrorCalledWithDataUriParseExceptionThenGenericErrorMessageSent() = runTest {
        callback.onError(url = "data:image/png;base64,abc", reason = DownloadFailReason.DataUriParseException)

        verify(mockFileDownloadNotificationManager).showDownloadFailedNotification(any(), eq("data:image/png;base64,abc"))
        callback.commands().test {
            val actualItem = awaitItem()
            assertTrue(actualItem is ShowDownloadFailedMessage)
            assertEquals(R.string.downloadsDownloadGenericErrorMessage, actualItem.messageId)
        }
    }

    @Test
    fun whenOnErrorCalledWithoutDownloadIdThenRepositoryDeleteNotCalled() = runTest {
        callback.onError(url = "url", reason = DownloadFailReason.Other)

        verify(mockDownloadsRepository, never()).delete(any<List<Long>>())
    }

    @Test
    fun whenOnErrorCalledWithDownloadIdAndUrlThenBothDeleteAndRetrySaveHappen() = runTest {
        val downloadId = 1L
        val url = "https://example.com/file.txt"

        callback.onError(url = url, downloadId = downloadId, reason = DownloadFailReason.Other)

        verify(mockFailedDownloadRetryUrlStore).saveRetryUrl(downloadId, url)
        verify(mockDownloadsRepository).delete(downloadIdList = listOf(downloadId))
    }

    @Test
    fun whenOnCancelCalledThenNotificationCancelled() = runTest {
        val downloadId = 1L
        whenever(mockDownloadsRepository.getDownloadItem(downloadId)).thenReturn(null)

        callback.onCancel(downloadId = downloadId)

        verify(mockFileDownloadNotificationManager).cancelDownloadFileNotification(downloadId)
    }

    @Test
    fun whenOnSuccessCalledForDownloadIdThenPluginsNotified() = runTest {
        val item = oneItem()
        whenever(mockDownloadsRepository.getDownloadItem(item.downloadId)).thenReturn(item)

        val file: File = mock()
        callback.onSuccess(item.downloadId, 20L, file, "type")

        verify(mockFileDownloadCallbackPlugin).onFileDownloaded()
    }

    @Test
    fun whenOnSuccessCalledForFileThenPluginsNotified() = runTest {
        val item = oneItem()
        val file = File(item.fileName)

        callback.onSuccess(file = file, mimeType = "image/jpeg")

        verify(mockFileDownloadCallbackPlugin).onFileDownloaded()
    }

    @Test
    fun whenResumableDownloadFailsThenItWaitsForARetryWithANotification() = runTest {
        givenResumableDownload()
        whenever(mockRetryScheduler.onFailure(any())).thenReturn(RetryDecision.Scheduled(attempt = 0, delaySeconds = 5))

        callback.onError(url = RESUMABLE_URL, downloadId = RESUMABLE_ID, reason = DownloadFailReason.ConnectionRefused)

        verify(mockDownloadsRepository).updateStatus(RESUMABLE_ID, DownloadStatus.RETRYING)
        verify(mockFileDownloadNotificationManager).showDownloadRetryingNotification(RESUMABLE_ID, "file.txt")
        verify(mockFileDownloadNotificationManager, never()).showDownloadFailedNotification(any(), anyOrNull())
        verify(mockDownloadsRepository, never()).delete(any<List<Long>>())
        verify(mockFailedDownloadRetryUrlStore, never()).saveRetryUrl(any(), any())
        verify(mockDownloadProgressTracker).clear(RESUMABLE_ID)
        callback.commands().test { assertTrue(awaitItem() is ShowDownloadFailedMessage) }
    }

    @Test
    fun whenALaterRetryFailsThenNoFurtherMessageIsShown() = runTest {
        givenResumableDownload()
        whenever(mockRetryScheduler.onFailure(any())).thenReturn(RetryDecision.Scheduled(attempt = 3, delaySeconds = 40))

        callback.onError(url = RESUMABLE_URL, downloadId = RESUMABLE_ID, reason = DownloadFailReason.ConnectionRefused)

        verify(mockFileDownloadNotificationManager).showDownloadRetryingNotification(RESUMABLE_ID, "file.txt")
        callback.commands().test { expectNoEvents() }
    }

    @Test
    fun whenRetriesGiveUpThenDownloadIsMarkedFailedWithTheFailedNotification() = runTest {
        givenResumableDownload()
        whenever(mockRetryScheduler.onFailure(any())).thenReturn(RetryDecision.GaveUp)

        callback.onError(url = RESUMABLE_URL, downloadId = RESUMABLE_ID, reason = DownloadFailReason.ConnectionRefused)

        verify(mockDownloadsRepository).updateStatus(RESUMABLE_ID, DownloadStatus.FAILED)
        verify(mockFileDownloadNotificationManager).showDownloadFailedNotification(RESUMABLE_ID, RESUMABLE_URL)
        verify(mockFileDownloadNotificationManager, never()).showDownloadRetryingNotification(any(), any())
    }

    @Test
    fun whenDownloadGetsFurtherThanBeforeThenItsFailuresAreForgotten() = runTest {
        whenever(mockRetryScheduler.isNewProgress(1L, 50L)).thenReturn(true)

        callback.onProgress(1L, "file.jpg", 50, 50L, 100L)

        verify(mockRetryScheduler).clearFailures(1L)
    }

    @Test
    fun whenRedownloadedBytesArriveThenFailuresAreKept() = runTest {
        whenever(mockRetryScheduler.isNewProgress(1L, 50L)).thenReturn(false)

        callback.onProgress(1L, "file.jpg", 50, 50L, 100L)

        verify(mockRetryScheduler, never()).clearFailures(any())
    }

    @Test
    fun whenProgressArrivesWithoutAChangeInPercentThenTheNotificationIsNotPostedAgain() = runTest {
        callback.onProgress(1L, "file.jpg", 50, 50L, 100L)
        callback.onProgress(1L, "file.jpg", 50, 50L, 100L)
        callback.onProgress(1L, "file.jpg", 51, 51L, 100L)

        verify(mockFileDownloadNotificationManager, times(1)).showDownloadInProgressNotification(1L, "file.jpg", 50)
        verify(mockFileDownloadNotificationManager, times(1)).showDownloadInProgressNotification(1L, "file.jpg", 51)
        verify(mockDownloadProgressTracker, times(3)).update(eq(1L), any(), any())
    }

    @Test
    fun whenTheServerRefusesThenTheDownloadFailsWithoutRetrying() = runTest {
        givenResumableDownload()

        callback.onError(url = RESUMABLE_URL, downloadId = RESUMABLE_ID, reason = DownloadFailReason.ServerRejected)

        verify(mockDownloadsRepository).updateStatus(RESUMABLE_ID, DownloadStatus.FAILED)
        verify(mockRetryScheduler, never()).onFailure(any())
        verify(mockFileDownloadNotificationManager).showDownloadFailedNotification(RESUMABLE_ID, RESUMABLE_URL)
    }

    @Test
    fun whenAFailureArrivesForADownloadTheUserJustPausedThenThePauseStands() = runTest {
        givenResumableDownload(status = DownloadStatus.PAUSED)

        callback.onError(url = RESUMABLE_URL, downloadId = RESUMABLE_ID, reason = DownloadFailReason.ConnectionRefused)

        verify(mockRetryScheduler, never()).onFailure(any())
        verify(mockDownloadsRepository, never()).updateStatus(any(), any())
        verify(mockFileDownloadNotificationManager, never()).showDownloadRetryingNotification(any(), any())
    }

    @Test
    fun whenLaterRetriesFailThenTheFailurePixelIsNotFiredAgain() = runTest {
        givenResumableDownload()
        whenever(mockRetryScheduler.onFailure(any())).thenReturn(RetryDecision.Scheduled(attempt = 2, delaySeconds = 20))

        callback.onError(url = RESUMABLE_URL, downloadId = RESUMABLE_ID, reason = DownloadFailReason.ConnectionRefused)

        verify(mockPixel, never()).fire(DownloadsPixelName.DOWNLOAD_REQUEST_FAILED)
    }

    private suspend fun givenResumableDownload(status: Int = DownloadStatus.STARTED) {
        whenever(mockDownloadsRepository.getDownloadItem(RESUMABLE_ID)).thenReturn(
            DownloadItem(
                downloadId = RESUMABLE_ID,
                downloadStatus = status,
                fileName = "file.txt",
                contentLength = 0,
                createdAt = "2026-01-01T00:00:00",
                filePath = "/file.txt",
                url = RESUMABLE_URL,
            ),
        )
    }

    @Test
    fun whenOnPauseCalledThenItemMarkedPausedAndNotificationRemoved() = runTest {
        callback.onPause(1L)

        verify(mockDownloadsRepository).updateStatus(1L, DownloadStatus.PAUSED)
        verify(mockFileDownloadNotificationManager).cancelDownloadFileNotification(1L)
        verify(mockDownloadProgressTracker).clear(1L)
    }

    @Test
    fun whenOnResponseCalledThenSizeAndValidatorStored() = runTest {
        callback.onResponse(1L, 500L, "etag")

        verify(mockDownloadsRepository).updateResumeInfo(1L, 500L, "etag")
    }

    @Test
    fun whenOnProgressCalledThenByteCountsTracked() = runTest {
        callback.onProgress(1L, "file.jpg", 50, 50L, 100L)

        verify(mockDownloadProgressTracker).update(1L, 50L, 100L)
    }

    companion object {
        private const val RESUMABLE_ID = 1L
        private const val RESUMABLE_URL = "https://example.com/file.txt"
    }

    private fun oneItem() =
        DownloadItem(
            downloadId = 10L,
            downloadStatus = FINISHED,
            fileName = "file.jpg",
            contentLength = 100L,
            createdAt = "2022-02-21T10:56:22",
            filePath = File("file.jpg").absolutePath,
        )
}

private class FakePluginPoint<T>(private val plugins: List<T>) : PluginPoint<T> {
    override fun getPlugins(): Collection<T> = plugins
}
