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

import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequest
import androidx.work.WorkManager
import com.duckduckgo.downloads.api.DownloadsRepository
import com.duckduckgo.downloads.api.FileDownloadNotificationManager
import com.duckduckgo.downloads.api.model.DownloadItem
import com.duckduckgo.downloads.store.DownloadStatus
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

class RealDownloadControllerTest {

    private val workManager: WorkManager = mock()
    private val downloadsRepository: DownloadsRepository = mock()
    private val callManager: UrlFileDownloadCallManager = mock()

    private val retryScheduler: DownloadRetryScheduler = mock()
    private val notificationManager: FileDownloadNotificationManager = mock()

    private val testee = RealDownloadController(workManager, downloadsRepository, callManager, retryScheduler, notificationManager)

    @Test
    fun whenPausingARunningTransferThenTheTransferIsStoppedAndItReportsThePause() = runTest {
        whenever(callManager.pause(ID)).thenReturn(true)

        testee.pause(ID)

        verify(downloadsRepository, never()).updateStatus(any(), any())
    }

    @Test
    fun whenPausingADownloadThatIsNotTransferringYetThenItIsMarkedPaused() = runTest {
        whenever(callManager.pause(ID)).thenReturn(false)
        whenever(downloadsRepository.getDownloadItem(ID)).thenReturn(item(DownloadStatus.STARTED))

        testee.pause(ID)

        verify(downloadsRepository).updateStatus(ID, DownloadStatus.PAUSED)
    }

    @Test
    fun whenPausingADownloadThatIsWaitingToRetryThenTheRetryAndItsNotificationAreDropped() = runTest {
        whenever(callManager.pause(ID)).thenReturn(false)
        whenever(downloadsRepository.getDownloadItem(ID)).thenReturn(item(DownloadStatus.RETRYING))

        testee.pause(ID)

        verify(retryScheduler).cancel(ID)
        verify(retryScheduler).clearFailures(ID)
        verify(notificationManager).cancelDownloadFileNotification(ID)
        verify(downloadsRepository).updateStatus(ID, DownloadStatus.PAUSED)
    }

    @Test
    fun whenResumingADownloadThatIsWaitingToRetryThenThePendingRetryIsDroppedAndItStartsNow() = runTest {
        whenever(downloadsRepository.getDownloadItem(ID)).thenReturn(item(DownloadStatus.RETRYING))

        testee.resume(ID)

        verify(retryScheduler).cancel(ID)
        verify(retryScheduler).clearFailures(ID)
        verify(downloadsRepository).updateStatus(ID, DownloadStatus.STARTED)
        verify(workManager).enqueueUniqueWork(any(), any(), any<OneTimeWorkRequest>())
    }

    @Test
    fun whenPausingAFinishedDownloadThenNothingChanges() = runTest {
        whenever(callManager.pause(ID)).thenReturn(false)
        whenever(downloadsRepository.getDownloadItem(ID)).thenReturn(item(DownloadStatus.FINISHED))

        testee.pause(ID)

        verify(downloadsRepository, never()).updateStatus(any(), any())
    }

    @Test
    fun whenResumingAPausedDownloadThenItIsMarkedStartedAndWorkEnqueuedForItsId() = runTest {
        whenever(downloadsRepository.getDownloadItem(ID)).thenReturn(item(DownloadStatus.PAUSED))

        testee.resume(ID)

        verify(downloadsRepository).updateStatus(ID, DownloadStatus.STARTED)
        val request = argumentCaptor<OneTimeWorkRequest>().apply {
            verify(workManager).enqueueUniqueWork(eq(RealDownloadRetryScheduler.resumeWorkName(ID)), eq(ExistingWorkPolicy.REPLACE), capture())
        }.firstValue
        assertEquals(ID, request.workSpec.input.getLong(DOWNLOAD_ID, 0))
        assertTrue(request.workSpec.input.getBoolean(IS_RESUME, false))
    }

    @Test
    fun whenResumingAFailedDownloadThenWorkEnqueued() = runTest {
        whenever(downloadsRepository.getDownloadItem(ID)).thenReturn(item(DownloadStatus.FAILED))

        testee.resume(ID)

        verify(workManager).enqueueUniqueWork(any(), any(), any<OneTimeWorkRequest>())
    }

    @Test
    fun whenResumingADownloadThatIsAlreadyTransferringThenNothingEnqueued() = runTest {
        whenever(callManager.isActive(ID)).thenReturn(true)
        whenever(downloadsRepository.getDownloadItem(ID)).thenReturn(item(DownloadStatus.STARTED))

        testee.resume(ID)

        verify(workManager, never()).enqueueUniqueWork(any(), any(), any<OneTimeWorkRequest>())
    }

    @Test
    fun whenResumingADownloadWithoutUrlThenNothingEnqueued() = runTest {
        whenever(downloadsRepository.getDownloadItem(ID)).thenReturn(item(DownloadStatus.FAILED).copy(url = null))

        testee.resume(ID)

        verify(workManager, never()).enqueueUniqueWork(any(), any(), any<OneTimeWorkRequest>())
    }

    @Test
    fun whenResumingAFinishedDownloadThenNothingEnqueued() = runTest {
        whenever(downloadsRepository.getDownloadItem(ID)).thenReturn(item(DownloadStatus.FINISHED))

        testee.resume(ID)

        verify(workManager, never()).enqueueUniqueWork(any(), any(), any<OneTimeWorkRequest>())
    }

    private fun item(status: Int) = DownloadItem(
        downloadId = ID,
        downloadStatus = status,
        fileName = "file.txt",
        contentLength = 0,
        createdAt = "2026-01-01T00:00:00",
        filePath = "/file.txt",
        url = "https://example.com/file.txt",
    )

    companion object {
        private const val ID = 5L
    }
}
