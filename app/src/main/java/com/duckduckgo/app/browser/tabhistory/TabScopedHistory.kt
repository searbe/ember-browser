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

package com.duckduckgo.app.browser.tabhistory

import androidx.core.net.toUri
import androidx.lifecycle.LifecycleOwner
import com.duckduckgo.app.browser.DuckDuckGoUrlDetector
import com.duckduckgo.app.browser.customtabs.CustomTabViewModel.Companion.CUSTOM_TAB_NAME_PREFIX
import com.duckduckgo.app.browser.sandbox.TabSandboxes
import com.duckduckgo.app.di.AppCoroutineScope
import com.duckduckgo.app.lifecycle.MainProcessLifecycleObserver
import com.duckduckgo.app.tabs.model.TabEntity
import com.duckduckgo.app.tabs.model.TabRepository
import com.duckduckgo.browsermode.api.BrowserMode
import com.duckduckgo.browsermode.api.BrowserModeDataProvider
import com.duckduckgo.common.utils.DispatcherProvider
import com.duckduckgo.common.utils.extensions.toTldPlusOneOrSelf
import com.duckduckgo.di.scopes.AppScope
import com.duckduckgo.history.api.HistoryEntry
import com.duckduckgo.history.api.NavigationHistory
import com.duckduckgo.history.impl.InternalNavigationHistory
import com.duckduckgo.history.impl.RealNavigationHistory
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.LocalDateTime
import javax.inject.Inject

/**
 * History that follows the tabs that made it.
 *
 * - A tab outside any sandbox writes to the shared history and is remembered as having contributed the page.
 *   When it closes, what it contributed on a site passes to another open tab on that site, and is deleted if
 *   there is none. So the shared history holds what the open tabs have visited.
 * - A tab in a shared sandbox writes to that sandbox's own history, which only tabs in the sandbox see, next to
 *   the shared history. It goes when the sandbox does.
 * - A page opened from another app leaves no history.
 *
 * It wraps DuckDuckGo's history, so nothing that writes history has to know about it.
 */
open class TabHistoryRules(
    private val shared: InternalNavigationHistory,
    private val store: TabHistoryStore,
    private val sandboxes: TabSandboxes,
    private val searchUrls: DuckDuckGoUrlDetector,
    private val tabs: () -> TabRepository,
    private val appScope: CoroutineScope,
    private val dispatchers: DispatcherProvider,
) : InternalNavigationHistory by shared, MainProcessLifecycleObserver {

    private val tidying = Mutex()

    override suspend fun saveToHistory(url: String, title: String?, tabId: String) {
        if (tabId.startsWith(CUSTOM_TAB_NAME_PREFIX)) return
        if (!shared.isHistoryFeatureAvailable() || !shared.isHistoryUserEnabled()) return
        val sandbox = sandboxes.sharedSandboxOf(tabId)
        if (sandbox == null) {
            shared.saveToHistory(url, title, tabId)
            withContext(dispatchers.io()) { store.addContribution(tabId, url, siteOf(url)) }
        } else {
            withContext(dispatchers.io()) { store.addSandboxVisits(sandbox.profile, url, title.orEmpty(), listOf(LocalDateTime.now())) }
        }
    }

    override suspend fun clearHistory() {
        shared.clearHistory()
        withContext(dispatchers.io()) { store.forgetAllContributions() }
    }

    override suspend fun removeHistoryEntryByUrl(url: String) {
        shared.removeHistoryEntryByUrl(url)
        withContext(dispatchers.io()) { store.forgetUrl(url) }
    }

    override suspend fun removeHistoryForTab(tabId: String) {
        shared.removeHistoryForTab(tabId)
        withContext(dispatchers.io()) { store.forgetTab(tabId) }
    }

    /** The history a tab may draw on: the shared one and, for a tab in a sandbox, that sandbox's own. */
    fun historyVisibleTo(tabId: String?): Flow<List<HistoryEntry>> =
        combine(shared.getHistory(), store.sandboxChanges, sandboxes.changes) { sharedHistory, _, _ ->
            val sandbox = tabId?.let { sandboxes.sharedSandboxOf(it) } ?: return@combine sharedHistory
            if (!shared.isHistoryFeatureAvailable() || !shared.isHistoryUserEnabled()) return@combine sharedHistory
            val own = store.sandboxHistory(sandbox.profile).map { it.toHistoryEntry() }
            val ownUrls = own.map { it.url }.toSet()
            own + sharedHistory.filter { it.url !in ownUrls }
        }.flowOn(dispatchers.io())

    @OptIn(FlowPreview::class)
    override fun onCreate(owner: LifecycleOwner) {
        appScope.launch(dispatchers.main()) {
            val repository = tabs()
            combine(
                repository.flowTabs,
                repository.flowDeletableTabs.onStart { emit(emptyList()) },
                sandboxes.changes,
            ) { open, closing, _ -> open + closing }
                .debounce(SETTLE_MILLIS)
                .collect { tidy(it) }
        }
    }

    /**
     * Brings the history in line with the tabs and sandboxes there are now.
     *
     * @param openTabs every tab that is open or can still be brought back
     */
    suspend fun tidy(openTabs: List<TabEntity>) = withContext(dispatchers.io()) {
        tidying.withLock {
            removeOldHistoryOnce()
            val openIds = openTabs.map { it.tabId }.toSet()
            store.tabsWithContributions().forEach { tabId ->
                val sandbox = sandboxes.sharedSandboxOf(tabId)
                when {
                    tabId !in openIds -> passOnOrDelete(tabId, openTabs)
                    sandbox != null -> moveToSandbox(tabId, sandbox.profile)
                }
            }
            val sandboxesNow = sandboxes.sharedSandboxes().map { it.profile }.toSet()
            (store.sandboxesWithHistory() - sandboxesNow).forEach { store.deleteSandboxHistory(it) }
        }
    }

    // History saved before tabs were remembered as contributing belongs to no tab, so nothing would ever delete it.
    private suspend fun removeOldHistoryOnce() {
        if (store.oldHistoryRemoved || !shared.isHistoryFeatureAvailable() || !shared.isHistoryUserEnabled()) return
        shared.getHistory().first().map { it.url.toString() }.filterNot { store.isContributed(it) }.forEach { shared.removeHistoryEntryByUrl(it) }
        store.oldHistoryRemoved = true
    }

    private suspend fun passOnOrDelete(closedTabId: String, openTabs: List<TabEntity>) {
        // A tab in a sandbox keeps its history elsewhere, so it cannot look after shared history.
        val heirs = openTabs.filter { it.tabId != closedTabId && sandboxes.sharedSandboxOf(it.tabId) == null }
        store.contributionsOf(closedTabId).forEach { (site, urls) ->
            val heir = heirs.firstOrNull { it.url != null && siteOf(it.url.orEmpty()) == site }
            if (heir != null) {
                store.passOn(closedTabId, heir.tabId, site)
            } else {
                urls.forEach { dropContribution(closedTabId, it) }
            }
        }
    }

    // A tab that joins a sandbox takes what it visited with it.
    private suspend fun moveToSandbox(tabId: String, sandbox: String) {
        val entries = shared.getHistory().first().associateBy { it.url.toString() }
        store.contributionsOf(tabId).values.flatten().forEach { url ->
            entries[url]?.let { store.addSandboxVisits(sandbox, url, it.title, it.visits) }
            dropContribution(tabId, url)
        }
    }

    private suspend fun dropContribution(tabId: String, url: String) {
        store.forget(tabId, url)
        if (!store.isContributed(url)) shared.removeHistoryEntryByUrl(url)
    }

    private fun SandboxVisit.toHistoryEntry(): HistoryEntry {
        val query = if (searchUrls.isDuckDuckGoQueryUrl(url)) searchUrls.extractQuery(url) else null
        return if (query != null) {
            HistoryEntry.VisitedSERP(url.toUri(), title, query, visits)
        } else {
            HistoryEntry.VisitedPage(url.toUri(), title, visits)
        }
    }

    private fun siteOf(url: String): String = url.toUri().host?.toTldPlusOneOrSelf().orEmpty()

    private companion object {
        // Closing a tab and moving it between sandboxes each change several things in quick succession.
        const val SETTLE_MILLIS = 1000L
    }
}

/** [TabHistoryRules] around DuckDuckGo's history, taking its place wherever history is asked for. */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class, binding = binding<NavigationHistory>(), replaces = [RealNavigationHistory::class])
@ContributesBinding(AppScope::class, binding = binding<InternalNavigationHistory>())
@ContributesIntoSet(AppScope::class, binding = binding<MainProcessLifecycleObserver>())
class TabScopedHistory @Inject constructor(
    shared: RealNavigationHistory,
    store: TabHistoryStore,
    sandboxes: TabSandboxes,
    searchUrls: DuckDuckGoUrlDetector,
    tabRepositories: BrowserModeDataProvider<TabRepository>,
    @AppCoroutineScope appScope: CoroutineScope,
    dispatchers: DispatcherProvider,
) : TabHistoryRules(shared, store, sandboxes, searchUrls, { tabRepositories.forMode(BrowserMode.REGULAR) }, appScope, dispatchers)

/** The history the tab selected in [tabs] may draw on. */
@OptIn(ExperimentalCoroutinesApi::class)
fun NavigationHistory.visibleToSelectedTab(tabs: TabRepository): Flow<List<HistoryEntry>> {
    val scoped = this as? TabHistoryRules ?: return getHistory()
    return tabs.flowSelectedTab.flatMapLatest { scoped.historyVisibleTo(it?.tabId) }
}
