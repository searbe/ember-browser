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

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.cash.turbine.test
import com.duckduckgo.common.test.CoroutineTestRule
import com.duckduckgo.common.utils.formatters.time.RealTimeDiffFormatter
import com.duckduckgo.common.utils.formatters.time.TimeDiffFormatter
import com.duckduckgo.downloads.api.DownloadsRepository
import com.duckduckgo.downloads.api.model.DownloadItem
import com.duckduckgo.downloads.impl.DownloadViewItem.Empty
import com.duckduckgo.downloads.impl.DownloadViewItem.Header
import com.duckduckgo.downloads.impl.DownloadViewItem.Item
import com.duckduckgo.downloads.impl.DownloadViewItem.NotifyMe
import com.duckduckgo.downloads.impl.DownloadsViewModel.Command.CancelDownload
import com.duckduckgo.downloads.impl.DownloadsViewModel.Command.DisplayMessage
import com.duckduckgo.downloads.impl.DownloadsViewModel.Command.DisplayUndoMessage
import com.duckduckgo.downloads.impl.DownloadsViewModel.Command.OpenFile
import com.duckduckgo.downloads.impl.DownloadsViewModel.Command.ShareFile
import com.duckduckgo.downloads.store.DownloadStatus
import com.duckduckgo.downloads.store.DownloadStatus.FAILED
import com.duckduckgo.downloads.store.DownloadStatus.FINISHED
import com.duckduckgo.downloads.store.DownloadStatus.PAUSED
import com.duckduckgo.downloads.store.DownloadStatus.STARTED
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyNoInteractions
import org.mockito.kotlin.whenever
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import com.duckduckgo.common.utils.R as CommonR

@RunWith(AndroidJUnit4::class)
@Config(manifest = Config.NONE)
class DownloadsViewModelTest {

    @get:Rule
    var coroutineRule = CoroutineTestRule()

    private val mockDownloadsRepository: DownloadsRepository = mock()

    private val mockNewDownloadState: InternalNewDownloadState = mock()

    private val context: Context = mock()

    private val mockDownloadController: DownloadController = mock()

    private val progressTracker = FakeDownloadProgressTracker()

    private val downloadsSettings = FakeDownloadsSettings()

    private val testee: DownloadsViewModel by lazy {
        val model =
            DownloadsViewModel(
                FakeTimeDiffFormatter(TODAY, RealTimeDiffFormatter(context)),
                mockDownloadsRepository,
                coroutineRule.testDispatcherProvider,
                mockNewDownloadState,
                mockDownloadController,
                progressTracker,
                downloadsSettings,
            )
        model
    }

    @Test
    fun whenNoDownloadsThenHasDownloadsFalse() = runTest {
        val list = emptyList<DownloadItem>()
        whenever(mockDownloadsRepository.getDownloadsAsFlow()).thenReturn(flowOf(list))
        testee.onItemVisibilityChanged(true)

        testee.viewState.test {
            assertFalse(awaitItem().hasDownloads)
        }
    }

    @Test
    fun whenAtLeastOneDownloadThenHasDownloadsTrue() = runTest {
        val list = listOf(oneItem())
        whenever(mockDownloadsRepository.getDownloadsAsFlow()).thenReturn(flowOf(list))
        testee.onItemVisibilityChanged(true)

        testee.viewState.test {
            assertTrue(awaitItem().hasDownloads)
        }
    }

    @Test
    fun whenNoDownloadsAndVisibilityChangedCalledWithValueFalseThenViewStateEmittedWithEmptyItem() = runTest {
        val visible = false
        val list = emptyList<DownloadItem>()
        whenever(mockDownloadsRepository.getDownloadsAsFlow()).thenReturn(flowOf(list))
        testee.onItemVisibilityChanged(visible)

        testee.viewState.test {
            val items = awaitItem().downloadItems
            assertEquals(1, items.size)
            assertTrue(items[0] is Empty)
        }
    }

    @Test
    fun whenNoDownloadsAndVisibilityChangedCalledWithValueTrueThenViewStateEmittedWithNotifyMeAndEmptyItems() = runTest {
        val visible = true
        val list = emptyList<DownloadItem>()
        whenever(mockDownloadsRepository.getDownloadsAsFlow()).thenReturn(flowOf(list))
        testee.onItemVisibilityChanged(visible)

        testee.viewState.test {
            val items = awaitItem().downloadItems
            assertEquals(2, items.size)
            assertTrue(items[0] is NotifyMe)
            assertTrue(items[1] is Empty)
        }
    }

    @Test
    fun whenOneDownloadAndVisibilityChangedCalledWithValueFalseThenViewStateEmittedWithHeaderAndOneItem() = runTest {
        val visible = false
        val list = listOf(oneItem())
        whenever(mockDownloadsRepository.getDownloadsAsFlow()).thenReturn(flowOf(list))
        testee.onItemVisibilityChanged(visible)

        testee.viewState.test {
            val items = awaitItem().downloadItems
            assertEquals(2, items.size)
            assertTrue(items[0] is Header)
            assertTrue(items[1] is Item)
            assertEquals(list[0].fileName, (items[1] as Item).downloadItem.fileName)
        }
    }

    @Test
    fun whenOneDownloadAndVisibilityChangedCalledWithValueTrueThenViewStateEmittedWithNotifyMeAndHeaderAndOneItem() = runTest {
        val visible = true
        val list = listOf(oneItem())
        whenever(mockDownloadsRepository.getDownloadsAsFlow()).thenReturn(flowOf(list))
        testee.onItemVisibilityChanged(visible)

        testee.viewState.test {
            val items = awaitItem().downloadItems
            assertEquals(3, items.size)
            assertTrue(items[0] is NotifyMe)
            assertTrue(items[1] is Header)
            assertTrue(items[2] is Item)
            assertEquals(list[0].fileName, (items[2] as Item).downloadItem.fileName)
        }
    }

    @Test
    fun whenMultipleDownloadsAndVisibilityChangedCalledWithValueFalseThenViewStateEmittedWithMultipleItemsAndHeaders() = runTest {
        val visible = false
        val formatter = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss")
        val today = LocalDateTime.parse(TODAY, formatter)
        val yesterday = today.minusDays(1)
        val sometimeDuringPastWeek = today.minusDays(6)
        val sometimeDuringPastMonth = today.minusDays(20)
        val sometimeBeforePastMonth = today.minusDays(40)
        val sometimeInThePreviousYear = today.minusDays(370)

        val downloadList = listOf(
            oneItem().copy(downloadId = 1L, createdAt = today.toString()),
            oneItem().copy(downloadId = 2L, createdAt = yesterday.toString()),
            oneItem().copy(downloadId = 3L, createdAt = sometimeDuringPastWeek.toString()),
            oneItem().copy(downloadId = 4L, createdAt = sometimeDuringPastMonth.toString()),
            oneItem().copy(downloadId = 5L, createdAt = sometimeBeforePastMonth.toString()),
            oneItem().copy(downloadId = 6L, createdAt = sometimeInThePreviousYear.toString()),
        )

        whenever(mockDownloadsRepository.getDownloadsAsFlow()).thenReturn(flowOf(downloadList))
        // we need this because we passed in a mock context to the RealTimeDiffFormatter
        whenever(context.getString(CommonR.string.common_Today)).thenReturn("Today")
        whenever(context.getString(CommonR.string.common_Yesterday)).thenReturn("Yesterday")
        whenever(context.getString(CommonR.string.common_PastWeek)).thenReturn("Past Week")
        whenever(context.getString(CommonR.string.common_PastMonth)).thenReturn("Past Month")
        testee.onItemVisibilityChanged(visible)

        testee.viewState.test {
            val items = awaitItem().downloadItems
            assertEquals(12, items.size)

            assertTrue(items[0] is Header)
            assertTrue((items[0] as Header).text == "Today")
            assertTrue(items[1] is Item)
            assertEquals(downloadList[0].downloadId, (items[1] as Item).downloadItem.downloadId)

            assertTrue(items[2] is Header)
            assertTrue((items[2] as Header).text == "Yesterday")
            assertTrue(items[3] is Item)
            assertEquals(downloadList[1].downloadId, (items[3] as Item).downloadItem.downloadId)

            assertTrue(items[4] is Header)
            assertTrue((items[4] as Header).text == "Past Week")
            assertTrue(items[5] is Item)
            assertEquals(downloadList[2].downloadId, (items[5] as Item).downloadItem.downloadId)

            assertTrue(items[6] is Header)
            assertTrue((items[6] as Header).text == "Past Month")
            assertTrue(items[7] is Item)
            assertEquals(downloadList[3].downloadId, (items[7] as Item).downloadItem.downloadId)

            assertTrue(items[8] is Header)
            assertTrue((items[8] as Header).text.lowercase() == sometimeBeforePastMonth.month.name.lowercase())
            assertTrue(items[9] is Item)
            assertEquals(downloadList[4].downloadId, (items[9] as Item).downloadItem.downloadId)

            assertTrue(items[10] is Header)
            assertTrue((items[10] as Header).text == sometimeInThePreviousYear.year.toString())
            assertTrue(items[11] is Item)
            assertEquals(downloadList[5].downloadId, (items[11] as Item).downloadItem.downloadId)
        }
    }

    @Test
    fun whenDeleteAllCalledThenRepositoryDeleteAllCalledAndMessageCommandSent() = runTest {
        val itemsToDelete = listOf(oneItem())
        whenever(mockDownloadsRepository.getDownloads()).thenReturn(itemsToDelete)

        testee.deleteAllDownloadedItems()

        verify(mockDownloadsRepository).deleteAll()
        testee.commands().test {
            assertEquals(
                DisplayUndoMessage(messageId = R.string.downloadsAllFilesDeletedMessage, items = itemsToDelete),
                awaitItem(),
            )
        }
    }

    @Test
    fun whenDeleteCalledThenRepositoryDeleteCalledAndMessageCommandSent() = runTest {
        val item = oneItem()

        testee.delete(item)

        verify(mockDownloadsRepository).delete(item.downloadId)
        testee.commands().test {
            assertEquals(
                DisplayMessage(R.string.downloadsFileNotFoundErrorMessage),
                awaitItem(),
            )
        }
    }

    @Test
    fun whenInsertCalledThenRepositoryInsertAllCalled() = runTest {
        val firstItem = oneItem()
        val secondItem = otherItem()

        testee.insert(listOf(firstItem, secondItem))

        verify(mockDownloadsRepository).insertAll(listOf(firstItem, secondItem))
    }

    @Test
    fun whenOnQueryTextChangeThenViewStateEmittedWithTwoFilteredItems() = runTest {
        val list = listOf(oneItem(), otherItem())
        whenever(mockDownloadsRepository.getDownloadsAsFlow()).thenReturn(flowOf(list))
        testee.onItemVisibilityChanged(false)

        testee.onQueryTextChange("other")

        testee.viewState.test {
            val items = awaitItem()
            assertEquals(3, items.downloadItems.size)
            assertEquals(2, items.filteredItems.size)
            assertTrue(items.filteredItems[0] is Header)
            assertTrue(items.filteredItems[1] is Item)
            assertEquals(list[1].fileName, (items.filteredItems[1] as Item).downloadItem.fileName)
        }
    }

    @Test
    fun whenOnQueryTextChangeThenViewStateEmittedWithZeroFilteredItems() = runTest {
        val list = listOf(oneItem(), otherItem())
        whenever(mockDownloadsRepository.getDownloadsAsFlow()).thenReturn(flowOf(list))
        testee.onItemVisibilityChanged(false)

        testee.onQueryTextChange("text_that_does_not_exist_in_list")

        testee.viewState.test {
            val items = awaitItem()
            assertEquals(3, items.downloadItems.size)
            assertEquals(1, items.filteredItems.size)
            assertTrue(items.filteredItems[0] is Empty)
            // Search must stay available while filtering, even when the filter matches nothing.
            assertTrue(items.hasDownloads)
        }
    }

    @Test
    fun whenItemClickedThenOpenFileCommandSent() = runTest {
        val item = oneItem()

        testee.onItemClicked(item)

        testee.commands().test {
            assertEquals(
                OpenFile(item),
                awaitItem(),
            )
        }
    }

    @Test
    fun whenItemShareClickedThenShareFileCommandSent() = runTest {
        val item = oneItem()

        testee.onShareItemClicked(item)

        testee.commands().test {
            assertEquals(
                ShareFile(item),
                awaitItem(),
            )
        }
    }

    @Test
    fun whenDeleteItemClickedThenItemDeletedAndMessageCommandSent() = runTest {
        val item = oneItem()

        testee.onDeleteItemClicked(item)

        verify(mockDownloadsRepository).delete(item.downloadId)
        testee.commands().test {
            assertEquals(
                DisplayUndoMessage(
                    messageId = R.string.downloadsFileDeletedMessage,
                    arg = item.fileName,
                    items = listOf(item),
                ),
                awaitItem(),
            )
        }
    }

    @Test
    fun whenCancelItemClickedThenItemDeletedAndCancelDownloadCommandSent() = runTest {
        val item = oneItem()

        testee.onCancelItemClicked(item)

        verify(mockDownloadsRepository).delete(item.downloadId)
        testee.commands().test {
            assertEquals(
                CancelDownload(item),
                awaitItem(),
            )
        }
    }

    @Test
    fun whenRemoveFromDownloadManagerThenRemoveIt() = runTest {
        val downloadId = 1L

        testee.removeFromDownloadManager(downloadId)

        verify(mockDownloadsRepository).delete(downloadId)
    }

    @Test
    fun whenSyncDownloadsThenStaleFinishedDownloadsAreRemoved() = runTest {
        val existingFile = File.createTempFile("existing", ".jpg")
        existingFile.deleteOnExit()
        val staleItem = oneItem().copy(downloadId = 1L, filePath = "/non/existent/path/file.jpg")
        val existingItem = oneItem().copy(downloadId = 2L, filePath = existingFile.absolutePath)
        whenever(mockDownloadsRepository.getDownloads()).thenReturn(listOf(staleItem, existingItem))
        whenever(mockDownloadsRepository.getDownloadsAsFlow()).thenReturn(flowOf(listOf(existingItem)))

        testee.syncDownloads()

        verify(mockDownloadsRepository).delete(listOf(1L))
    }

    @Test
    fun whenSyncDownloadsThenInProgressDownloadsAreNotRemoved() = runTest {
        val inProgressItem = oneItem().copy(downloadId = 1L, downloadStatus = STARTED, filePath = "/non/existent/path/file.jpg")
        whenever(mockDownloadsRepository.getDownloads()).thenReturn(listOf(inProgressItem))
        whenever(mockDownloadsRepository.getDownloadsAsFlow()).thenReturn(flowOf(listOf(inProgressItem)))

        testee.syncDownloads()

        verify(mockDownloadsRepository, never()).delete(listOf(1L))
    }

    @Test
    fun whenSyncDownloadsThenDownloadsScreenViewedIsCalled() = runTest {
        whenever(mockDownloadsRepository.getDownloads()).thenReturn(emptyList())
        whenever(mockDownloadsRepository.getDownloadsAsFlow()).thenReturn(flowOf(emptyList()))

        testee.syncDownloads()

        verify(mockNewDownloadState).onNewDownloadAcknowledged()
    }

    @Test
    fun whenSortedByNameThenItemsAreAlphabeticalWithoutDateHeaders() = runTest {
        whenever(mockDownloadsRepository.getDownloadsAsFlow()).thenReturn(flowOf(listOf(item(1, "zebra.pdf"), item(2, "apple.pdf"))))

        testee.onSortSelected(DownloadSort.NAME)

        testee.viewState.test {
            val state = awaitItem()
            assertEquals(DownloadSort.NAME, state.sort)
            assertEquals(listOf("apple.pdf", "zebra.pdf"), state.filteredItems.map { (it as Item).downloadItem.fileName })
        }
    }

    @Test
    fun whenSortedByLargestThenBiggestFileIsFirst() = runTest {
        val list = listOf(item(1, "small.pdf", contentLength = 10), item(2, "big.pdf", contentLength = 500))
        whenever(mockDownloadsRepository.getDownloadsAsFlow()).thenReturn(flowOf(list))

        testee.onSortSelected(DownloadSort.LARGEST)

        testee.viewState.test {
            assertEquals(listOf("big.pdf", "small.pdf"), awaitItem().filteredItems.map { (it as Item).downloadItem.fileName })
        }
    }

    @Test
    fun whenSortedOldestFirstThenOrderIsReversedAndHeadersKept() = runTest {
        val list = listOf(item(1, "new.pdf", createdAt = "2022-02-21T10:56:22"), item(2, "old.pdf", createdAt = "2022-02-20T10:56:22"))
        whenever(mockDownloadsRepository.getDownloadsAsFlow()).thenReturn(flowOf(list))

        testee.onSortSelected(DownloadSort.OLDEST)

        testee.viewState.test {
            val items = awaitItem().filteredItems
            assertEquals(listOf("old.pdf", "new.pdf"), items.filterIsInstance<Item>().map { it.downloadItem.fileName })
            assertTrue(items.first() is Header)
        }
    }

    @Test
    fun whenTypeFilterSelectedThenOnlyThatTypeIsListed() = runTest {
        val list = listOf(item(1, "photo.JPG"), item(2, "song.mp3"), item(3, "report.pdf"), item(4, "archive.zip"))
        whenever(mockDownloadsRepository.getDownloadsAsFlow()).thenReturn(flowOf(list))

        testee.onTypeFilterSelected(DownloadTypeFilter.IMAGES)

        testee.viewState.test {
            val state = awaitItem()
            assertEquals(listOf("photo.JPG"), state.filteredItems.filterIsInstance<Item>().map { it.downloadItem.fileName })
            assertTrue(state.hasDownloads)
        }
    }

    @Test
    fun whenTypeFilterMatchesNothingThenEmptyItemShown() = runTest {
        whenever(mockDownloadsRepository.getDownloadsAsFlow()).thenReturn(flowOf(listOf(item(1, "report.pdf"))))

        testee.onTypeFilterSelected(DownloadTypeFilter.VIDEO)

        testee.viewState.test {
            assertEquals(listOf(Empty), awaitItem().filteredItems)
        }
    }

    @Test
    fun whenItemLongClickedThenItIsSelectedAndClickingAnotherAddsItToTheSelection() = runTest {
        val first = item(1, "a.pdf")
        val second = item(2, "b.pdf")
        whenever(mockDownloadsRepository.getDownloadsAsFlow()).thenReturn(flowOf(listOf(first, second)))

        testee.onItemLongClicked(first)
        testee.onItemClicked(second)

        testee.viewState.test {
            val state = awaitItem()
            assertEquals(2, state.selectedCount)
            assertTrue(state.selectionMode)
            assertTrue(state.canShareSelection)
            assertTrue(state.filteredItems.filterIsInstance<Item>().all { it.selected })
        }
    }

    @Test
    fun whenSelectedItemClickedAgainThenItIsDeselected() = runTest {
        val first = item(1, "a.pdf")
        whenever(mockDownloadsRepository.getDownloadsAsFlow()).thenReturn(flowOf(listOf(first)))

        testee.viewState.test {
            awaitItem()
            testee.onItemLongClicked(first)
            assertTrue(awaitItem().selectionMode)

            testee.onItemClicked(first)
            assertFalse(awaitItem().selectionMode)
        }
    }

    @Test
    fun whenDeleteSelectedThenSelectedItemsDeletedWithUndoAndSelectionCleared() = runTest {
        val first = item(1, "a.pdf")
        val second = item(2, "b.pdf")
        val third = item(3, "c.pdf")
        whenever(mockDownloadsRepository.getDownloadsAsFlow()).thenReturn(flowOf(listOf(first, second, third)))
        whenever(mockDownloadsRepository.getDownloads()).thenReturn(listOf(first, second, third))
        testee.onItemLongClicked(first)
        testee.onItemLongClicked(third)

        testee.deleteSelected()

        verify(mockDownloadsRepository).delete(listOf(1L, 3L))
        testee.commands().test {
            assertEquals(
                DownloadsViewModel.Command.DisplayUndoDeletedSeveral(items = listOf(first, third)),
                awaitItem(),
            )
        }
        testee.viewState.test {
            assertEquals(0, awaitItem().selectedCount)
        }
    }

    @Test
    fun whenShareSelectedThenOnlyFinishedFilesAreShared() = runTest {
        val finished = item(1, "a.pdf")
        val paused = item(2, "b.pdf", status = PAUSED)
        whenever(mockDownloadsRepository.getDownloadsAsFlow()).thenReturn(flowOf(listOf(finished, paused)))
        whenever(mockDownloadsRepository.getDownloads()).thenReturn(listOf(finished, paused))
        testee.onItemLongClicked(finished)
        testee.onItemLongClicked(paused)

        testee.shareSelected()

        testee.commands().test {
            assertEquals(DownloadsViewModel.Command.ShareFiles(listOf(finished)), awaitItem())
        }
    }

    @Test
    fun whenPausedItemClickedThenDownloadResumed() = runTest {
        testee.onItemClicked(item(1, "a.pdf", status = PAUSED))

        verify(mockDownloadController).resume(1L)
    }

    @Test
    fun whenFailedItemClickedThenDownloadResumed() = runTest {
        testee.onItemClicked(item(1, "a.pdf", status = FAILED))

        verify(mockDownloadController).resume(1L)
    }

    @Test
    fun whenItemWaitingToRetryIsClickedThenItRetriesNow() = runTest {
        testee.onItemClicked(item(1, "a.pdf", status = DownloadStatus.RETRYING))

        verify(mockDownloadController).resume(1L)
    }

    @Test
    fun whenCancellingADownloadThenItsPendingRetryIsDropped() = runTest {
        testee.onCancelItemClicked(item(1, "a.pdf", status = DownloadStatus.RETRYING).copy(filePath = "/nonexistent/a.pdf"))

        verify(mockDownloadController).stopRetrying(1L)
    }

    @Test
    fun whenUndoRestoresADownloadThatWasWaitingToRetryThenItComesBackPaused() = runTest {
        val retrying = item(1, "a.pdf", status = DownloadStatus.RETRYING).copy(url = "https://example.com/a.pdf")

        testee.insert(listOf(retrying))

        verify(mockDownloadsRepository).insertAll(listOf(retrying.copy(downloadStatus = PAUSED)))
    }

    @Test
    fun whenInProgressItemClickedThenNothingHappens() = runTest {
        testee.onItemClicked(item(1, "a.pdf", status = STARTED))

        verifyNoInteractions(mockDownloadController)
        testee.commands().test { expectNoEvents() }
    }

    @Test
    fun whenPauseClickedThenDownloadPaused() = runTest {
        testee.onPauseItemClicked(item(1, "a.pdf", status = STARTED))

        verify(mockDownloadController).pause(1L)
    }

    @Test
    fun whenDownloadIsTransferringThenItsItemCarriesLiveProgress() = runTest {
        val running = item(1, "a.pdf", status = STARTED)
        val finished = item(2, "b.pdf")
        whenever(mockDownloadsRepository.getDownloadsAsFlow()).thenReturn(flowOf(listOf(running, finished)))
        progressTracker.update(1L, bytesDownloaded = 40, totalBytes = 100)
        progressTracker.update(2L, bytesDownloaded = 40, totalBytes = 100)

        testee.viewState.test {
            val items = awaitItem().filteredItems.filterIsInstance<Item>()
            assertEquals(DownloadProgress(40, 100, 0), items.first { it.downloadItem.downloadId == 1L }.progress)
            assertEquals(null, items.first { it.downloadItem.downloadId == 2L }.progress)
        }
    }

    @Test
    fun whenUndoRestoresADownloadThatWasTransferringThenItComesBackPaused() = runTest {
        val running = item(1, "a.pdf", status = STARTED).copy(url = "https://example.com/a.pdf")
        val runningWithoutAddress = item(2, "b.pdf", status = STARTED)
        val finished = item(3, "c.pdf")

        testee.insert(listOf(running, runningWithoutAddress, finished))

        verify(mockDownloadsRepository).insertAll(listOf(running.copy(downloadStatus = PAUSED), finished))
    }

    @Test
    fun whenCancellingAPausedDownloadThenItsPartialFileIsDeleted() = runTest {
        val partial = File.createTempFile("partial", ".pdf").apply { deleteOnExit() }
        val paused = item(1, partial.name, status = PAUSED).copy(filePath = partial.path)

        testee.onCancelItemClicked(paused)

        verify(mockDownloadsRepository).delete(1L)
        assertFalse(partial.exists())
    }

    @Test
    fun whenClearUnfinishedSettingChangedThenItIsStoredAndShown() = runTest {
        whenever(mockDownloadsRepository.getDownloadsAsFlow()).thenReturn(flowOf(emptyList()))

        testee.onClearUnfinishedWithBrowsingDataChanged(false)

        assertFalse(downloadsSettings.clearUnfinishedDownloadsWithBrowsingData.value)
        testee.viewState.test {
            assertFalse(awaitItem().clearUnfinishedWithBrowsingData)
        }
    }

    @Test
    fun whenASelectedDownloadDisappearsThenItLeavesTheSelection() = runTest {
        val first = item(1, "a.pdf")
        val second = item(2, "b.pdf")
        val downloads = MutableStateFlow(listOf(first, second))
        whenever(mockDownloadsRepository.getDownloadsAsFlow()).thenReturn(downloads)

        testee.viewState.test {
            awaitItem()
            testee.onItemLongClicked(first)
            assertEquals(1, awaitItem().selectedCount)

            downloads.value = listOf(second)
            assertEquals(0, expectMostRecentItem().selectedCount)

            // Nothing is selected any more, so a tap opens the file instead of selecting it.
            testee.onItemClicked(second)
            testee.commands().test { assertEquals(OpenFile(second), awaitItem()) }
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun whenDeletingASelectionThenLeftoverNotificationsOfUnfinishedDownloadsAreRemoved() = runTest {
        val failed = item(1, "a.pdf", status = FAILED)
        val finished = item(2, "b.pdf")
        whenever(mockDownloadsRepository.getDownloadsAsFlow()).thenReturn(flowOf(listOf(failed, finished)))
        whenever(mockDownloadsRepository.getDownloads()).thenReturn(listOf(failed, finished))
        testee.onItemLongClicked(failed)
        testee.onItemLongClicked(finished)

        testee.deleteSelected()

        verify(mockDownloadController).stopRetrying(1L)
        verify(mockDownloadController, never()).stopRetrying(2L)
    }

    @Test
    fun whenOneDownloadIsSelectedAndDeletedThenTheMessageNamesIt() = runTest {
        val only = item(1, "a.pdf")
        whenever(mockDownloadsRepository.getDownloadsAsFlow()).thenReturn(flowOf(listOf(only)))
        whenever(mockDownloadsRepository.getDownloads()).thenReturn(listOf(only))
        testee.onItemLongClicked(only)

        testee.deleteSelected()

        testee.commands().test {
            assertEquals(DisplayUndoMessage(messageId = R.string.downloadsFileDeletedMessage, arg = "a.pdf", items = listOf(only)), awaitItem())
        }
    }

    @Test
    fun whenCancelIsTappedOnADownloadThatFinishedMeanwhileThenTheFileIsKept() = runTest {
        val file = File.createTempFile("done", ".pdf").apply { deleteOnExit() }
        val seenByMenu = item(1, file.name, status = STARTED).copy(filePath = file.path)
        whenever(mockDownloadsRepository.getDownloadItem(1L)).thenReturn(seenByMenu.copy(downloadStatus = FINISHED))

        testee.onCancelItemClicked(seenByMenu)

        verify(mockDownloadsRepository, never()).delete(1L)
        assertTrue(file.exists())
    }

    @Test
    fun whenFileTypesAreClassifiedThenEachFilterMatchesItsOwnFilesOnly() {
        val files = listOf("a.PNG", "b.mkv", "c.flac", "d.docx", "e.apk", "noextension")
        fun matching(filter: DownloadTypeFilter) = files.filter { filter.matches(item(1, it)) }

        assertEquals(files, matching(DownloadTypeFilter.ALL))
        assertEquals(listOf("a.PNG"), matching(DownloadTypeFilter.IMAGES))
        assertEquals(listOf("b.mkv"), matching(DownloadTypeFilter.VIDEO))
        assertEquals(listOf("c.flac"), matching(DownloadTypeFilter.AUDIO))
        assertEquals(listOf("d.docx"), matching(DownloadTypeFilter.DOCUMENTS))
        assertEquals(listOf("e.apk", "noextension"), matching(DownloadTypeFilter.OTHER))
    }

    private fun item(
        id: Long,
        fileName: String,
        status: Int = FINISHED,
        contentLength: Long = 100L,
        createdAt: String = "2022-02-21T10:56:22",
    ) = DownloadItem(
        downloadId = id,
        downloadStatus = status,
        fileName = fileName,
        contentLength = contentLength,
        createdAt = createdAt,
        filePath = "/no-such-folder/$fileName",
    )

    private fun oneItem() =
        DownloadItem(
            downloadId = 10L,
            downloadStatus = FINISHED,
            fileName = "file.jpg",
            contentLength = 100L,
            createdAt = "2022-02-21T10:56:22",
            filePath = "/",
        )

    private fun otherItem() =
        DownloadItem(
            downloadId = 20L,
            downloadStatus = FINISHED,
            fileName = "other-file.jpg",
            contentLength = 120L,
            createdAt = "2022-02-21T10:56:22",
            filePath = "/",
        )

    companion object {
        private const val TODAY = "2022-11-02T13:00:00"
    }
}

private class FakeTimeDiffFormatter(
    today: String,
    private val realTimeDiffFormatter: RealTimeDiffFormatter,
) : TimeDiffFormatter by realTimeDiffFormatter {
    private val formatter = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss")
    private val formattedToday = LocalDateTime.parse(today, formatter)

    override fun formatTimePassed(endLocalDateTime: LocalDateTime, startLocalDateTime: LocalDateTime): String {
        return realTimeDiffFormatter.formatTimePassed(
            endLocalDateTime = formattedToday,
            startLocalDateTime = startLocalDateTime,
        )
    }

    override fun formatTimePassedInDays(endLocalDateTime: LocalDateTime, startLocalDateTime: LocalDateTime): String {
        return realTimeDiffFormatter.formatTimePassedInDays(
            endLocalDateTime = formattedToday,
            startLocalDateTime = startLocalDateTime,
        )
    }

    override fun formatTimePassedInDaysWeeksMonthsYears(endLocalDateTime: LocalDateTime, startLocalDateTime: LocalDateTime): String {
        return realTimeDiffFormatter.formatTimePassedInDaysWeeksMonthsYears(
            endLocalDateTime = formattedToday,
            startLocalDateTime = startLocalDateTime,
        )
    }
}
