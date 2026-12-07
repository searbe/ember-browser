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

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.duckduckgo.codegen.annotations.ContributesViewModel
import com.duckduckgo.common.utils.DispatcherProvider
import com.duckduckgo.common.utils.formatters.time.TimeDiffFormatter
import com.duckduckgo.di.scopes.ActivityScope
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
import com.duckduckgo.downloads.impl.DownloadsViewModel.Command.ShareFiles
import com.duckduckgo.downloads.store.DownloadStatus
import kotlinx.coroutines.channels.BufferOverflow.DROP_OLDEST
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.time.LocalDateTime
import javax.inject.Inject

@ContributesViewModel(ActivityScope::class)
class DownloadsViewModel @Inject constructor(
    private val timeDiffFormatter: TimeDiffFormatter,
    private val downloadsRepository: DownloadsRepository,
    private val dispatcher: DispatcherProvider,
    private val newDownloadState: InternalNewDownloadState,
    private val downloadController: DownloadController,
    downloadProgressTracker: DownloadProgressTracker,
    private val downloadsSettings: DownloadsSettings,
) : ViewModel(), DownloadsItemListener {

    data class ViewState(
        val hasDownloads: Boolean = false,
        val downloadItems: List<DownloadViewItem> = emptyList(),
        val filteredItems: List<DownloadViewItem> = emptyList(),
        val sort: DownloadSort = DownloadSort.NEWEST,
        val typeFilter: DownloadTypeFilter = DownloadTypeFilter.ALL,
        val selectedCount: Int = 0,
        val canShareSelection: Boolean = false,
        val clearUnfinishedWithBrowsingData: Boolean = true,
    ) {
        val selectionMode: Boolean get() = selectedCount > 0
    }

    sealed class Command {
        data class DisplayMessage(@StringRes val messageId: Int, val arg: String = "") : Command()
        data class DisplayUndoMessage(@StringRes val messageId: Int, val arg: String = "", val items: List<DownloadItem> = emptyList()) : Command()
        data class DisplayUndoDeletedSeveral(val items: List<DownloadItem>) : Command()
        data class OpenFile(val item: DownloadItem) : Command()
        data class ShareFile(val item: DownloadItem) : Command()
        data class ShareFiles(val items: List<DownloadItem>) : Command()
        data class CancelDownload(val item: DownloadItem) : Command()
    }

    private data class StoredDownload(val item: DownloadItem, val bytesOnDisk: Long)

    private data class ListOptions(
        val showNotifyMe: Boolean,
        val query: String,
        val sort: DownloadSort,
        val typeFilter: DownloadTypeFilter,
        val selectedIds: Set<Long>,
    )

    private val command = Channel<Command>(1, DROP_OLDEST)

    private val downloads: Flow<List<StoredDownload>> = downloadsRepository.getDownloadsAsFlow().map { items ->
        items.map { StoredDownload(it, it.bytesOnDisk()) }
    }.flowOn(dispatcher.io())

    private val showNotifyMe = MutableStateFlow(true)
    private val filterText = MutableStateFlow("")
    private val sort = MutableStateFlow(DownloadSort.NEWEST)
    private val typeFilter = MutableStateFlow(DownloadTypeFilter.ALL)
    private val selectedIds = MutableStateFlow<Set<Long>>(emptySet())

    private val listOptions = combine(showNotifyMe, filterText, sort, typeFilter, selectedIds) { showNotifyMe, query, sort, typeFilter, selectedIds ->
        ListOptions(showNotifyMe, query, sort, typeFilter, selectedIds)
    }

    val viewState: StateFlow<ViewState> = combine(
        downloads,
        downloadProgressTracker.progress,
        listOptions,
        downloadsSettings.clearUnfinishedDownloadsWithBrowsingData,
    ) { downloads, progress, options, clearUnfinished ->
        // A selected download can disappear from under the selection, e.g. cancelled from its notification.
        val existingIds = downloads.mapTo(HashSet()) { it.item.downloadId }
        if (!existingIds.containsAll(options.selectedIds)) selectedIds.update { it intersect existingIds }

        val items = downloads.map { stored ->
            Item(
                downloadItem = stored.item,
                progress = progress[stored.item.downloadId].takeIf { stored.item.downloadStatus == DownloadStatus.STARTED },
                bytesOnDisk = stored.bytesOnDisk,
                selected = stored.item.downloadId in options.selectedIds,
            )
        }

        val grouped = items.groupedByDate()
        val downloadItemsList = if (options.showNotifyMe) listOf(NotifyMe).plus(grouped) else grouped

        val defaultView = options.query.isEmpty() && options.sort == DownloadSort.NEWEST && options.typeFilter == DownloadTypeFilter.ALL
        val filteredItemsList = if (defaultView) downloadItemsList else items.arranged(options)

        val selected = items.filter { it.selected }
        ViewState(
            hasDownloads = items.isNotEmpty(),
            downloadItems = downloadItemsList,
            filteredItems = filteredItemsList,
            sort = options.sort,
            typeFilter = options.typeFilter,
            selectedCount = selected.size,
            canShareSelection = selected.any { it.downloadItem.downloadStatus == DownloadStatus.FINISHED },
            clearUnfinishedWithBrowsingData = clearUnfinished,
        )
    }.flowOn(dispatcher.io()).stateIn(viewModelScope, SharingStarted.WhileSubscribed(), ViewState())

    fun commands(): Flow<Command> {
        return command.receiveAsFlow()
    }

    fun deleteAllDownloadedItems() {
        viewModelScope.launch(dispatcher.io()) {
            val itemsToDelete = downloadsRepository.getDownloads()
            if (itemsToDelete.isNotEmpty()) {
                downloadsRepository.deleteAll()
                itemsToDelete.stopRetrying()
                command.send(DisplayUndoMessage(messageId = R.string.downloadsAllFilesDeletedMessage, items = itemsToDelete))
            }
        }
    }

    fun delete(item: DownloadItem) {
        viewModelScope.launch(dispatcher.io()) {
            downloadsRepository.delete(item.downloadId)
            command.send(DisplayMessage(R.string.downloadsFileNotFoundErrorMessage))
        }
    }

    fun insert(items: List<DownloadItem>) {
        viewModelScope.launch(dispatcher.io()) {
            // Deleting a download that was transferring or retrying stopped it, so it comes back paused when it can be resumed.
            val restored = items.mapNotNull {
                when {
                    it.downloadStatus != DownloadStatus.STARTED && it.downloadStatus != DownloadStatus.RETRYING -> it
                    it.url != null -> it.copy(downloadStatus = DownloadStatus.PAUSED)
                    else -> null
                }
            }
            downloadsRepository.insertAll(restored)
        }
    }

    fun removeFromDiskAndFromDownloadManager(items: List<DownloadItem>) {
        items.forEach {
            File(it.filePath).delete()
        }
        // Remove all unfinished downloads from DownloadManager.
        items.filter { it.downloadStatus != DownloadStatus.FINISHED }.forEach { removeFromDownloadManager(it.downloadId) }
    }

    fun removeFromDownloadManager(downloadId: Long) {
        viewModelScope.launch(dispatcher.io()) {
            downloadsRepository.delete(downloadId)
        }
    }

    fun onQueryTextChange(newText: String) {
        viewModelScope.launch {
            filterText.emit(newText)
        }
    }

    fun onSortSelected(newSort: DownloadSort) {
        sort.value = newSort
    }

    fun onTypeFilterSelected(newFilter: DownloadTypeFilter) {
        typeFilter.value = newFilter
    }

    fun onClearUnfinishedWithBrowsingDataChanged(enabled: Boolean) {
        downloadsSettings.setClearUnfinishedDownloadsWithBrowsingData(enabled)
    }

    fun clearSelection() {
        selectedIds.value = emptySet()
    }

    fun deleteSelected() {
        viewModelScope.launch(dispatcher.io()) {
            val selected = selectedDownloads()
            if (selected.isEmpty()) return@launch
            downloadsRepository.delete(selected.map { it.downloadId })
            selected.stopRetrying()
            clearSelection()
            val message = if (selected.size == 1) {
                DisplayUndoMessage(messageId = R.string.downloadsFileDeletedMessage, arg = selected.first().fileName, items = selected)
            } else {
                Command.DisplayUndoDeletedSeveral(items = selected)
            }
            command.send(message)
        }
    }

    fun shareSelected() {
        viewModelScope.launch(dispatcher.io()) {
            val finished = selectedDownloads().filter { it.downloadStatus == DownloadStatus.FINISHED }
            if (finished.isEmpty()) return@launch
            clearSelection()
            command.send(ShareFiles(finished))
        }
    }

    fun syncDownloads() {
        viewModelScope.launch(dispatcher.io()) {
            val downloads = downloadsRepository.getDownloads()
            val staleDownloadIds = downloads
                .filter { it.downloadStatus == DownloadStatus.FINISHED && !File(it.filePath).exists() }
                .map { it.downloadId }
            if (staleDownloadIds.isNotEmpty()) {
                downloadsRepository.delete(staleDownloadIds)
            }
            newDownloadState.onNewDownloadAcknowledged()
        }
    }

    override fun onItemClicked(item: DownloadItem) {
        if (selectedIds.value.isNotEmpty()) {
            toggleSelection(item.downloadId)
            return
        }
        when (item.downloadStatus) {
            DownloadStatus.FINISHED -> viewModelScope.launch { command.send(OpenFile(item)) }
            DownloadStatus.PAUSED, DownloadStatus.FAILED, DownloadStatus.RETRYING -> onResumeItemClicked(item)
        }
    }

    override fun onItemLongClicked(item: DownloadItem) {
        toggleSelection(item.downloadId)
    }

    override fun onShareItemClicked(item: DownloadItem) {
        viewModelScope.launch { command.send(ShareFile(item)) }
    }

    override fun onDeleteItemClicked(item: DownloadItem) {
        viewModelScope.launch(dispatcher.io()) {
            downloadsRepository.delete(item.downloadId)
            command.send(DisplayUndoMessage(messageId = R.string.downloadsFileDeletedMessage, arg = item.fileName, items = listOf(item)))
        }
    }

    override fun onCancelItemClicked(item: DownloadItem) {
        viewModelScope.launch(dispatcher.io()) {
            // The menu may have been opened a while ago. A download that finished since is no longer one to cancel.
            val finishedSince = item.downloadStatus != DownloadStatus.FINISHED &&
                downloadsRepository.getDownloadItem(item.downloadId)?.downloadStatus == DownloadStatus.FINISHED
            if (finishedSince) return@launch

            downloadsRepository.delete(item.downloadId)
            // A transfer that is running removes its own file when it stops. A paused or failed one has nothing running to do that.
            if (item.downloadStatus != DownloadStatus.FINISHED) File(item.filePath).delete()
            downloadController.stopRetrying(item.downloadId)
            command.send(CancelDownload(item))
        }
    }

    override fun onPauseItemClicked(item: DownloadItem) {
        viewModelScope.launch(dispatcher.io()) {
            downloadController.pause(item.downloadId)
        }
    }

    override fun onResumeItemClicked(item: DownloadItem) {
        viewModelScope.launch(dispatcher.io()) {
            downloadController.resume(item.downloadId)
        }
    }

    override fun onItemVisibilityChanged(visible: Boolean) {
        viewModelScope.launch {
            showNotifyMe.emit(visible)
        }
    }

    private fun List<DownloadItem>.stopRetrying() {
        filter { it.downloadStatus != DownloadStatus.FINISHED }.forEach { downloadController.stopRetrying(it.downloadId) }
    }

    private fun toggleSelection(downloadId: Long) {
        selectedIds.update { if (downloadId in it) it - downloadId else it + downloadId }
    }

    private suspend fun selectedDownloads(): List<DownloadItem> {
        val ids = selectedIds.value
        return downloadsRepository.getDownloads().filter { it.downloadId in ids }
    }

    private fun DownloadItem.bytesOnDisk(): Long {
        val unfinished = downloadStatus == DownloadStatus.PAUSED || downloadStatus == DownloadStatus.FAILED ||
            downloadStatus == DownloadStatus.RETRYING
        return if (unfinished) File(filePath).length() else 0
    }

    private fun List<Item>.arranged(options: ListOptions): List<DownloadViewItem> {
        val visible = filter { options.typeFilter.matches(it.downloadItem) }
            .filter { it.downloadItem.fileName.lowercase().contains(options.query.lowercase()) }
        val arranged = when (options.sort) {
            DownloadSort.NEWEST -> visible.groupedByDate()
            DownloadSort.OLDEST -> visible.reversed().groupedByDate()
            DownloadSort.NAME -> visible.sortedBy { it.downloadItem.fileName.lowercase() }
            DownloadSort.LARGEST -> visible.sortedByDescending { maxOf(it.downloadItem.contentLength, it.downloadItem.totalBytes) }
        }
        return if (visible.isEmpty()) listOf(Empty) else arranged
    }

    private fun List<Item>.groupedByDate(): List<DownloadViewItem> {
        if (this.isEmpty()) return listOf(Empty)

        val itemViews = mutableListOf<DownloadViewItem>()
        var previousDate: String? = null

        this.forEach { item ->
            val thisDate = timeDiffFormatter.formatTimePassedInDaysWeeksMonthsYears(
                startLocalDateTime = LocalDateTime.parse(item.downloadItem.createdAt),
            )
            if (previousDate != thisDate) {
                itemViews.add(Header(thisDate))
                previousDate = thisDate
            }
            itemViews.add(item)
        }

        return itemViews
    }
}
