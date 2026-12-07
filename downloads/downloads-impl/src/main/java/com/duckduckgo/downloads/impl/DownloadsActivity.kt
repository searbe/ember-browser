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
import android.content.Intent
import android.os.Bundle
import android.view.Menu
import android.view.MenuItem
import androidx.annotation.StringRes
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle.State.STARTED
import androidx.lifecycle.flowWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.SimpleItemAnimator
import com.duckduckgo.browser.api.pdf.PdfViewerAvailability
import com.duckduckgo.browser.api.ui.BrowserScreens.PdfViewerActivityParams
import com.duckduckgo.browser.api.ui.BrowserScreens.PdfViewerSource
import com.duckduckgo.browsermode.api.BrowserMode
import com.duckduckgo.codegen.annotations.ContributeToActivityStarter
import com.duckduckgo.codegen.annotations.InjectWith
import com.duckduckgo.common.ui.DuckDuckGoActivity
import com.duckduckgo.common.ui.view.SearchBar
import com.duckduckgo.common.ui.view.dialog.RadioListAlertDialogBuilder
import com.duckduckgo.common.ui.view.gone
import com.duckduckgo.common.ui.view.hideKeyboard
import com.duckduckgo.common.ui.view.show
import com.duckduckgo.common.ui.view.showKeyboard
import com.duckduckgo.common.ui.viewbinding.viewBinding
import com.duckduckgo.common.utils.edgetoedge.EdgeToEdgeHandler
import com.duckduckgo.di.scopes.ActivityScope
import com.duckduckgo.downloads.api.DownloadsFileActions
import com.duckduckgo.downloads.api.DownloadsScreens.DownloadsScreenNoParams
import com.duckduckgo.downloads.api.model.DownloadItem
import com.duckduckgo.downloads.impl.DownloadsViewModel.Command
import com.duckduckgo.downloads.impl.DownloadsViewModel.Command.CancelDownload
import com.duckduckgo.downloads.impl.DownloadsViewModel.Command.DisplayMessage
import com.duckduckgo.downloads.impl.DownloadsViewModel.Command.DisplayUndoMessage
import com.duckduckgo.downloads.impl.DownloadsViewModel.Command.OpenFile
import com.duckduckgo.downloads.impl.DownloadsViewModel.Command.ShareFile
import com.duckduckgo.downloads.impl.DownloadsViewModel.Command.ShareFiles
import com.duckduckgo.downloads.impl.DownloadsViewModel.ViewState
import com.duckduckgo.downloads.impl.databinding.ActivityDownloadsBinding
import com.duckduckgo.navigation.api.GlobalActivityStarter
import com.duckduckgo.settings.api.IncognitoKeyboard
import com.google.android.material.snackbar.BaseTransientBottomBar
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.io.File
import javax.inject.Inject

@InjectWith(ActivityScope::class)
@ContributeToActivityStarter(DownloadsScreenNoParams::class)
class DownloadsActivity : DuckDuckGoActivity() {

    private val viewModel: DownloadsViewModel by bindViewModel()
    private val binding: ActivityDownloadsBinding by viewBinding()

    @Inject
    lateinit var downloadsAdapter: DownloadsAdapter

    @Inject
    lateinit var downloadsFileActions: DownloadsFileActions

    @Inject
    lateinit var pdfViewerAvailability: PdfViewerAvailability

    @Inject
    lateinit var globalActivityStarter: GlobalActivityStarter

    @Inject
    lateinit var edgeToEdgeHandler: EdgeToEdgeHandler

    @Inject
    lateinit var incognitoKeyboard: IncognitoKeyboard

    @Inject
    lateinit var browserMode: BrowserMode

    private val toolbar
        get() = binding.toolbar

    private val searchBar
        get() = binding.searchBar

    private var searchMenuItem: MenuItem? = null
    private var deleteAllMenuItem: MenuItem? = null
    private var sortMenuItem: MenuItem? = null
    private var filterMenuItem: MenuItem? = null
    private var clearUnfinishedMenuItem: MenuItem? = null
    private var shareSelectedMenuItem: MenuItem? = null
    private var deleteSelectedMenuItem: MenuItem? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableTransparentEdgeToEdge()
        setContentView(binding.root)
        setupToolbar(toolbar)
        searchBar.bindIncognitoKeyboard { incognitoKeyboard.shouldRequestIncognitoKeyboard(browserMode) }
        setupRecyclerView()
        configureEdgeToEdgeInsets()

        lifecycleScope.launch {
            viewModel.viewState
                .flowWithLifecycle(lifecycle, STARTED)
                .collectLatest { render(it) }
        }

        lifecycleScope.launch {
            viewModel.commands()
                .flowWithLifecycle(lifecycle, STARTED)
                .collectLatest { processCommands(it) }
        }
    }

    private fun configureEdgeToEdgeInsets() {
        edgeToEdgeHandler.applyHorizontalSystemBarInsets(binding.root)
        edgeToEdgeHandler.applyStatusBarInsets(binding.appBarLayout)
        edgeToEdgeHandler.applyScrollableNavigationBarInsets(binding.downloadsContentView)
    }

    override fun onResume() {
        super.onResume()
        viewModel.syncDownloads()
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.downloads_activity_menu, menu)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            android.R.id.home -> if (viewModel.viewState.value.selectionMode) {
                viewModel.clearSelection()
                return true
            }
            R.id.downloads_delete_all -> viewModel.deleteAllDownloadedItems()
            R.id.downloads_sort -> showSortDialog()
            R.id.downloads_filter -> showFilterDialog()
            R.id.downloads_clear_unfinished -> viewModel.onClearUnfinishedWithBrowsingDataChanged(!item.isChecked)
            R.id.downloads_share_selected -> viewModel.shareSelected()
            R.id.downloads_delete_selected -> viewModel.deleteSelected()
        }
        return super.onOptionsItemSelected(item)
    }

    override fun onPrepareOptionsMenu(menu: Menu): Boolean {
        searchMenuItem = menu.findItem(R.id.action_search)
        deleteAllMenuItem = menu.findItem(R.id.downloads_delete_all)
        sortMenuItem = menu.findItem(R.id.downloads_sort)
        filterMenuItem = menu.findItem(R.id.downloads_filter)
        clearUnfinishedMenuItem = menu.findItem(R.id.downloads_clear_unfinished)
        shareSelectedMenuItem = menu.findItem(R.id.downloads_share_selected)
        deleteSelectedMenuItem = menu.findItem(R.id.downloads_delete_selected)
        renderToolbar(viewModel.viewState.value)
        initializeSearchBar()
        return super.onPrepareOptionsMenu(menu)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (viewModel.viewState.value.selectionMode) {
            viewModel.clearSelection()
        } else if (searchBar.isVisible) {
            hideSearchBar()
        } else {
            super.onBackPressed()
        }
    }

    private fun processCommands(command: Command) {
        when (command) {
            is OpenFile -> showOpen(command)
            is ShareFile -> showShare(command)
            is ShareFiles -> downloadsFileActions.shareFiles(this@DownloadsActivity, command.items.map { File(it.filePath) })
            is DisplayMessage -> showSnackbar(command.messageId, command.arg)
            is DisplayUndoMessage -> showUndo(getString(command.messageId, command.arg), command.items)
            is Command.DisplayUndoDeletedSeveral -> showUndo(
                resources.getQuantityString(R.plurals.downloadsSelectedDeletedMessage, command.items.size, command.items.size),
                command.items,
            )
            is CancelDownload -> cancelDownload(command)
        }
    }

    private fun showOpen(command: OpenFile) {
        val file = File(command.item.filePath)
        if (!file.exists()) {
            viewModel.delete(command.item)
            return
        }

        if (command.item.fileName.endsWith(".pdf", ignoreCase = true) && pdfViewerAvailability.isAvailable()) {
            val cachedFileUri = downloadsFileActions.getShareableUri(this@DownloadsActivity, file)
            globalActivityStarter.start(
                this,
                PdfViewerActivityParams(cachedFileUri.toString(), command.item.fileName, PdfViewerSource.DOWNLOADS),
            )
            return
        }

        val result = downloadsFileActions.openFile(this@DownloadsActivity, file)
        if (!result) {
            showSnackbar(R.string.downloadsCannotOpenFileErrorMessage)
        }
    }

    private fun showShare(command: ShareFile) {
        downloadsFileActions.shareFile(this@DownloadsActivity, File(command.item.filePath))
    }

    private fun showUndo(message: String, items: List<DownloadItem>) {
        Snackbar.make(
            binding.root,
            message,
            Snackbar.LENGTH_LONG,
        ).setAction(R.string.downloadsUndoActionName) {
            // noop, handled in onDismissed callback
        }.addCallback(
            object : Snackbar.Callback() {
                override fun onDismissed(
                    transientBottomBar: Snackbar?,
                    event: Int,
                ) {
                    when (event) {
                        // handle the UNDO action here as we only have one
                        BaseTransientBottomBar.BaseCallback.DISMISS_EVENT_ACTION -> viewModel.insert(items)
                        BaseTransientBottomBar.BaseCallback.DISMISS_EVENT_SWIPE,
                        BaseTransientBottomBar.BaseCallback.DISMISS_EVENT_MANUAL,
                        BaseTransientBottomBar.BaseCallback.DISMISS_EVENT_TIMEOUT,
                        // Another message replaced this one, so Undo is gone and the files have to go too.
                        BaseTransientBottomBar.BaseCallback.DISMISS_EVENT_CONSECUTIVE,
                        -> handleDeleteAll(items)
                    }
                }
            },
        ).show()
    }

    private fun handleDeleteAll(items: List<DownloadItem>) {
        viewModel.removeFromDiskAndFromDownloadManager(items)
    }

    private fun cancelDownload(command: CancelDownload) {
        viewModel.removeFromDownloadManager(command.item.downloadId)
    }

    private fun showSnackbar(@StringRes messageId: Int, arg: String = "") {
        Snackbar.make(binding.root, getString(messageId, arg), Snackbar.LENGTH_LONG).show()
    }

    private fun render(viewState: ViewState) {
        downloadsAdapter.updateData(viewState.filteredItems)
        renderToolbar(viewState)
    }

    private fun renderToolbar(viewState: ViewState) {
        val selecting = viewState.selectionMode
        // The selection's title and actions live in the toolbar, which the search bar covers.
        if (selecting && searchBar.isVisible) hideSearchBar()
        val browsing = viewState.hasDownloads && !selecting
        searchMenuItem?.isVisible = browsing
        // Delete All removes every download, so it is only offered while every download is in view.
        deleteAllMenuItem?.isVisible = browsing && viewState.typeFilter == DownloadTypeFilter.ALL
        sortMenuItem?.isVisible = browsing
        filterMenuItem?.isVisible = browsing
        clearUnfinishedMenuItem?.isVisible = !selecting
        clearUnfinishedMenuItem?.isChecked = viewState.clearUnfinishedWithBrowsingData
        shareSelectedMenuItem?.isVisible = selecting && viewState.canShareSelection
        deleteSelectedMenuItem?.isVisible = selecting
        supportActionBar?.title = if (selecting) {
            resources.getQuantityString(R.plurals.downloadsSelectedCount, viewState.selectedCount, viewState.selectedCount)
        } else {
            getString(R.string.downloadsActivityTitle)
        }
    }

    private fun showSortDialog() {
        showOptionsDialog(
            title = R.string.downloadsMenuSort,
            options = listOf(
                R.string.downloadsSortNewest,
                R.string.downloadsSortOldest,
                R.string.downloadsSortName,
                R.string.downloadsSortLargest,
            ),
            selected = viewModel.viewState.value.sort.ordinal,
        ) { viewModel.onSortSelected(DownloadSort.entries[it]) }
    }

    private fun showFilterDialog() {
        showOptionsDialog(
            title = R.string.downloadsMenuFilter,
            options = listOf(
                R.string.downloadsFilterAll,
                R.string.downloadsFilterImages,
                R.string.downloadsFilterVideo,
                R.string.downloadsFilterAudio,
                R.string.downloadsFilterDocuments,
                R.string.downloadsFilterOther,
            ),
            selected = viewModel.viewState.value.typeFilter.ordinal,
        ) { viewModel.onTypeFilterSelected(DownloadTypeFilter.entries[it]) }
    }

    private fun showOptionsDialog(
        @StringRes title: Int,
        options: List<Int>,
        selected: Int,
        onSelected: (Int) -> Unit,
    ) {
        // The dialog numbers its options from 1.
        RadioListAlertDialogBuilder(this)
            .setTitle(title)
            .setOptions(options, selected + 1)
            .setPositiveButton(R.string.downloadsDialogApply)
            .setNegativeButton(R.string.downloadsCancel)
            .setCancelable(true)
            .addEventListener(
                object : RadioListAlertDialogBuilder.EventListener() {
                    override fun onPositiveButtonClicked(selectedItem: Int) {
                        onSelected(selectedItem - 1)
                    }
                },
            )
            .show()
    }

    private fun setupRecyclerView() {
        downloadsAdapter.setListener(viewModel)
        binding.downloadsContentView.layoutManager = LinearLayoutManager(this)
        binding.downloadsContentView.adapter = downloadsAdapter
        // Rows update about twice a second while downloading; the default cross-fade would make them flicker.
        (binding.downloadsContentView.itemAnimator as? SimpleItemAnimator)?.supportsChangeAnimations = false
    }

    private fun initializeSearchBar() {
        searchMenuItem?.setOnMenuItemClickListener {
            showSearchBar()
            return@setOnMenuItemClickListener true
        }

        searchBar.onAction {
            when (it) {
                is SearchBar.Action.PerformUpAction -> hideSearchBar()
                is SearchBar.Action.PerformSearch -> viewModel.onQueryTextChange(it.searchText)
            }
        }
    }

    private fun showSearchBar() {
        toolbar.gone()
        searchBar.handle(SearchBar.Event.ShowSearchBar)
        searchBar.showKeyboard()
    }

    private fun hideSearchBar() {
        toolbar.show()
        searchBar.handle(SearchBar.Event.DismissSearchBar)
        searchBar.hideKeyboard()
    }

    companion object {
        fun intent(context: Context): Intent = Intent(context, DownloadsActivity::class.java)
    }
}
