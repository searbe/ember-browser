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
import com.duckduckgo.downloads.api.DownloadsRepository
import com.duckduckgo.downloads.api.model.DownloadItem
import com.duckduckgo.downloads.store.DownloadStatus
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyNoInteractions
import org.mockito.kotlin.whenever
import java.io.File

class DownloadsDataClearingPluginTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val downloadsRepository: DownloadsRepository = mock()
    private val settings = FakeDownloadsSettings(clearUnfinished = true)
    private val retryUrlStore: FailedDownloadRetryUrlStore = mock()
    private val downloadController: DownloadController = mock()
    private val workManager: WorkManager = mock()

    private val testee = DownloadsDataClearingPlugin(downloadsRepository, settings, retryUrlStore, downloadController, workManager)

    private lateinit var finished: DownloadItem
    private lateinit var paused: DownloadItem
    private lateinit var failedInFire: DownloadItem

    @Before
    fun before() = runTest {
        finished = item(1, DownloadStatus.FINISHED, BrowserMode.REGULAR)
        paused = item(2, DownloadStatus.PAUSED, BrowserMode.REGULAR)
        failedInFire = item(3, DownloadStatus.FAILED, BrowserMode.FIRE)
        whenever(downloadsRepository.getDownloads()).thenReturn(listOf(finished, paused, failedInFire))
    }

    @Test
    fun whenRegularUnfinishedDownloadsClearedThenTheyAndTheirFilesAreRemoved() = runTest {
        testee.onClearData(setOf(ClearableData.UnfinishedDownloads.AllForMode(BrowserMode.REGULAR)))

        verify(downloadsRepository).delete(listOf(2L))
        assertFalse(File(paused.filePath).exists())
        assertTrue(File(finished.filePath).exists())
        assertTrue(File(failedInFire.filePath).exists())
        verify(downloadController).stopRetrying(2L)
        verify(retryUrlStore).clear()
    }

    @Test
    fun whenFireBrowserDataClearedThenOnlyUnfinishedFireDownloadsAreRemoved() = runTest {
        testee.onClearData(setOf(ClearableData.BrowserData.AllForMode(BrowserMode.FIRE)))

        verify(downloadsRepository).delete(listOf(3L))
        assertFalse(File(failedInFire.filePath).exists())
        assertTrue(File(paused.filePath).exists())
        verify(retryUrlStore, never()).clear()
    }

    @Test
    fun whenAllBrowserDataClearedThenUnfinishedDownloadsOfEveryModeAreRemoved() = runTest {
        testee.onClearData(setOf(ClearableData.BrowserData.All))

        verify(downloadsRepository).delete(listOf(2L, 3L))
        assertTrue(File(finished.filePath).exists())
    }

    @Test
    fun whenSettingIsOffThenRegularDownloadsAreKept() = runTest {
        settings.setClearUnfinishedDownloadsWithBrowsingData(false)

        testee.onClearData(setOf(ClearableData.UnfinishedDownloads.AllForMode(BrowserMode.REGULAR)))

        verifyNoInteractions(downloadsRepository)
        verifyNoInteractions(retryUrlStore)
        verifyNoInteractions(workManager)
        assertTrue(File(paused.filePath).exists())
    }

    @Test
    fun whenSettingIsOffThenFireDownloadsAreStillRemovedWithFireData() = runTest {
        settings.setClearUnfinishedDownloadsWithBrowsingData(false)

        testee.onClearData(setOf(ClearableData.BrowserData.All))

        verify(downloadsRepository).delete(listOf(3L))
        assertFalse(File(failedInFire.filePath).exists())
        assertTrue(File(paused.filePath).exists())
        verify(retryUrlStore, never()).clear()
    }

    @Test
    fun whenAModeIsClearedThenItsQueuedDownloadWorkIsCancelledAndFinishedWorkPruned() = runTest {
        testee.onClearData(setOf(ClearableData.BrowserData.AllForMode(BrowserMode.FIRE)))

        verify(workManager).cancelAllWorkByTag(RealDownloadRetryScheduler.downloadWorkTag("FIRE"))
        verify(workManager, never()).cancelAllWorkByTag(RealDownloadRetryScheduler.downloadWorkTag("REGULAR"))
        verify(workManager).pruneWork()
    }

    @Test
    fun whenOnlyTabsOrASingleTabAreClearedThenNothingIsRemoved() = runTest {
        testee.onClearData(
            setOf(
                ClearableData.Tabs.All,
                ClearableData.BrowserData.SingleForMode("tab", BrowserMode.REGULAR),
                ClearableData.DuckChats.All,
            ),
        )

        verify(downloadsRepository, never()).delete(any<List<Long>>())
        assertTrue(File(paused.filePath).exists())
    }

    private fun item(id: Long, status: Int, mode: BrowserMode): DownloadItem {
        val file = temporaryFolder.newFile("file-$id.bin")
        return DownloadItem(
            downloadId = id,
            downloadStatus = status,
            fileName = file.name,
            contentLength = 0,
            createdAt = "2026-01-01T00:00:00",
            filePath = file.path,
            url = "https://example.com/$id".takeIf { status != DownloadStatus.FINISHED },
            browserMode = mode.name,
        )
    }
}
