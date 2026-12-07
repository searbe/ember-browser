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

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.duckduckgo.app.statistics.pixels.Pixel
import com.duckduckgo.common.test.CoroutineTestRule
import com.duckduckgo.common.utils.CurrentTimeProvider
import com.duckduckgo.downloads.api.DownloadsRepository
import com.duckduckgo.downloads.api.FileDownloadNotificationManager
import com.duckduckgo.downloads.api.FileDownloader
import com.duckduckgo.downloads.api.model.DownloadItem
import com.duckduckgo.downloads.store.DownloadStatus
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.mockito.kotlin.any
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import java.io.File
import java.time.LocalDateTime

@RunWith(AndroidJUnit4::class)
class FileDownloadNotificationActionReceiverTest {

    @get:Rule
    var coroutineRule = CoroutineTestRule()

    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val mockFileDownloader: FileDownloader = mock()
    private val mockFileDownloadNotificationManager: FileDownloadNotificationManager = mock()
    private val mockDownloadsRepository: DownloadsRepository = mock()
    private val mockPixel: Pixel = mock()
    private val mockFailedDownloadRetryUrlStore: FailedDownloadRetryUrlStore = mock()
    private val mockNewDownloadState: InternalNewDownloadState = mock()
    private val mockCurrentTimeProvider: CurrentTimeProvider = mock {
        on { localDateTimeNow() } doReturn LocalDateTime.parse("2026-06-20T12:00:00")
    }

    @get:Rule
    val temporaryFolder = TemporaryFolder()
    private val mockDownloadController: DownloadController = mock()
    private val mockUrlFileDownloadCallManager: UrlFileDownloadCallManager = mock()

    private val testee =
        FileDownloadNotificationActionReceiver(
            context = context,
            fileDownloader = mockFileDownloader,
            fileDownloadNotificationManager = mockFileDownloadNotificationManager,
            downloadsRepository = mockDownloadsRepository,
            coroutineScope = coroutineRule.testScope,
            dispatcherProvider = coroutineRule.testDispatcherProvider,
            pixel = mockPixel,
            failedDownloadRetryUrlStore = mockFailedDownloadRetryUrlStore,
            newDownloadState = mockNewDownloadState,
            downloadController = mockDownloadController,
            urlFileDownloadCallManager = mockUrlFileDownloadCallManager,
            currentTimeProvider = mockCurrentTimeProvider,
        )

    @Test
    fun whenDownloadSeenIntentReceivedThenNewDownloadIsAcknowledged() = runTest {
        testee.onReceive(context, FileDownloadNotificationActionReceiver.downloadSeenIntent(context, DOWNLOAD_ID))

        verify(mockNewDownloadState).onNewDownloadAcknowledged()
    }

    @Test
    fun whenDismissIntentReceivedThenNewDownloadIsNotAcknowledged() = runTest {
        testee.onReceive(context, FileDownloadNotificationActionReceiver.dismissDownloadIntent(context, DOWNLOAD_ID))

        verify(mockNewDownloadState, never()).onNewDownloadAcknowledged()
    }

    @Test
    fun whenProcessStartsThenATransferCutOffByItsDeathIsShownAsPaused() = runTest {
        val interrupted = unfinished(1, DownloadStatus.STARTED)
        whenever(mockDownloadsRepository.getDownloads()).thenReturn(listOf(interrupted))

        testee.onCreate(mock())

        verify(mockDownloadsRepository).updateStatus(1L, DownloadStatus.PAUSED)
        verify(mockFileDownloadNotificationManager).cancelDownloadFileNotification(1L)
    }

    @Test
    fun whenProcessStartsThenATransferThatIsRunningIsLeftAlone() = runTest {
        val running = unfinished(1, DownloadStatus.STARTED)
        whenever(mockDownloadsRepository.getDownloads()).thenReturn(listOf(running))
        whenever(mockUrlFileDownloadCallManager.isActive(1L)).thenReturn(true)

        testee.onCreate(mock())

        verify(mockDownloadsRepository, never()).updateStatus(any(), any())
    }

    @Test
    fun whenProcessStartsThenAnUnfinishedDownloadWhoseFileIsGoneIsRemoved() = runTest {
        val orphan = unfinished(1, DownloadStatus.PAUSED, createFile = false)
        val intact = unfinished(2, DownloadStatus.PAUSED)
        whenever(mockDownloadsRepository.getDownloads()).thenReturn(listOf(orphan, intact))

        testee.onCreate(mock())

        verify(mockDownloadsRepository).delete(listOf(1L))
        verify(mockDownloadController).stopRetrying(1L)
        verify(mockDownloadController, never()).stopRetrying(2L)
    }

    @Test
    fun whenProcessStartsThenADownloadLeftUnfinishedForOverAWeekGivesUpItsAddress() = runTest {
        val old = unfinished(1, DownloadStatus.PAUSED, createdAt = "2026-06-12T12:00:00")
        val recent = unfinished(2, DownloadStatus.FAILED, createdAt = "2026-06-14T12:00:00")
        val oldButRetrying = unfinished(3, DownloadStatus.RETRYING, createdAt = "2026-06-01T12:00:00")
        whenever(mockDownloadsRepository.getDownloads()).thenReturn(listOf(old, recent, oldButRetrying))

        testee.onCreate(mock())

        verify(mockDownloadsRepository).clearResumeData(1L)
        verify(mockDownloadsRepository).updateStatus(1L, DownloadStatus.FAILED)
        verify(mockDownloadsRepository, never()).clearResumeData(2L)
        verify(mockDownloadsRepository, never()).clearResumeData(3L)
    }

    @Test
    fun whenProcessStartsThenFinishedDownloadsAreNotTouched() = runTest {
        val finished = unfinished(1, DownloadStatus.FINISHED, createFile = false, createdAt = "2020-01-01T12:00:00").copy(url = null)
        whenever(mockDownloadsRepository.getDownloads()).thenReturn(listOf(finished))

        testee.onCreate(mock())

        verify(mockDownloadsRepository, never()).delete(listOf(1L))
        verify(mockDownloadsRepository, never()).clearResumeData(any())
        verify(mockDownloadsRepository, never()).updateStatus(any(), any())
    }

    @Test
    fun whenCancelIsTappedOnADownloadWaitingToRetryThenItsPartialFileAndRetryGo() = runTest {
        val waiting = unfinished(DOWNLOAD_ID, DownloadStatus.RETRYING)
        whenever(mockDownloadsRepository.getDownloadItem(DOWNLOAD_ID)).thenReturn(waiting)

        testee.onReceive(context, FileDownloadNotificationActionReceiver.cancelDownloadIntent(context, DOWNLOAD_ID))

        verify(mockDownloadsRepository).delete(DOWNLOAD_ID)
        verify(mockDownloadController).stopRetrying(DOWNLOAD_ID)
        assertFalse(File(waiting.filePath).exists())
    }

    @Test
    fun whenPauseIsTappedThenTheDownloadIsPaused() = runTest {
        testee.onReceive(context, FileDownloadNotificationActionReceiver.pauseDownloadIntent(context, DOWNLOAD_ID))

        verify(mockDownloadController).pause(DOWNLOAD_ID)
    }

    @Test
    fun whenRetryIsTappedForADownloadInTheListThenItResumesInsteadOfStartingOver() = runTest {
        whenever(mockDownloadsRepository.getDownloadItem(DOWNLOAD_ID)).thenReturn(unfinished(DOWNLOAD_ID, DownloadStatus.FAILED))

        testee.onReceive(context, FileDownloadNotificationActionReceiver.retryDownloadIntent(context, DOWNLOAD_ID))

        verify(mockDownloadController).resume(DOWNLOAD_ID)
        verify(mockFileDownloader, never()).enqueueDownload(any())
    }

    private fun unfinished(
        id: Long,
        status: Int,
        createFile: Boolean = true,
        createdAt: String = "2026-06-20T11:00:00",
    ): DownloadItem {
        val file = File(temporaryFolder.root, "file-$id.bin")
        if (createFile) file.createNewFile()
        return DownloadItem(
            downloadId = id,
            downloadStatus = status,
            fileName = file.name,
            contentLength = 0,
            createdAt = createdAt,
            filePath = file.path,
            url = "https://example.com/$id",
        )
    }

    companion object {
        private const val DOWNLOAD_ID = 1L
    }
}
