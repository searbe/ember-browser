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
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.duckduckgo.app.browser.DuckDuckGoUrlDetectorImpl
import com.duckduckgo.app.browser.sandbox.SharedSandbox
import com.duckduckgo.app.browser.sandbox.TabSandboxes
import com.duckduckgo.app.tabs.model.TabEntity
import com.duckduckgo.common.test.CoroutineTestRule
import com.duckduckgo.history.api.HistoryEntry
import com.duckduckgo.history.impl.InternalNavigationHistory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.any
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import java.time.LocalDateTime

@RunWith(AndroidJUnit4::class)
class TabHistoryRulesTest {

    @get:Rule
    val coroutineRule = CoroutineTestRule()

    private val shared = FakeSharedHistory()
    private val store = TabHistoryStore(InstrumentationRegistry.getInstrumentation().targetContext)
    private val tabSandboxes = mutableMapOf<String, SharedSandbox>()
    private val sandboxes: TabSandboxes = mock {
        on { sharedSandboxOf(any()) } doAnswer { tabSandboxes[it.getArgument<String>(0)] }
        on { sharedSandboxes() } doAnswer { tabSandboxes.values.distinct() }
        on { changes } doReturn MutableStateFlow(0)
    }
    private val testee = TabHistoryRules(
        shared,
        store,
        sandboxes,
        DuckDuckGoUrlDetectorImpl(),
        { mock() },
        CoroutineScope(coroutineRule.testDispatcher),
        coroutineRule.testDispatcherProvider,
    )

    @Test
    fun whenTabClosesAndNoOtherTabIsOnTheSiteThenWhatItVisitedIsDeleted() = runTest {
        testee.saveToHistory("https://a.example/1", "one", "tab1")
        testee.saveToHistory("https://b.example/1", "other", "tab2")

        testee.tidy(listOf(TabEntity("tab2", url = "https://b.example/1")))

        assertEquals(listOf("https://b.example/1"), shared.urls())
    }

    @Test
    fun whenTabClosesAndAnotherTabIsOnTheSiteThenThatTabKeepsTheHistoryUntilItCloses() = runTest {
        testee.saveToHistory("https://a.example/1", "one", "tab1")
        testee.saveToHistory("https://www.a.example/2", "two", "tab1")

        testee.tidy(listOf(TabEntity("tab2", url = "https://a.example/other")))
        assertEquals(listOf("https://a.example/1", "https://www.a.example/2"), shared.urls())

        testee.tidy(emptyList())
        assertEquals(emptyList<String>(), shared.urls())
    }

    @Test
    fun whenTabClosesThenOnlyTheSitesNoOtherTabIsOnAreDeleted() = runTest {
        testee.saveToHistory("https://a.example/1", "one", "tab1")
        testee.saveToHistory("https://b.example/1", "two", "tab1")

        testee.tidy(listOf(TabEntity("tab2", url = "https://b.example/")))

        assertEquals(listOf("https://b.example/1"), shared.urls())
    }

    @Test
    fun whenTwoTabsVisitedAPageThenItStaysUntilBothHaveClosed() = runTest {
        testee.saveToHistory("https://a.example/1", "one", "tab1")
        testee.saveToHistory("https://a.example/1", "one", "tab2")

        testee.tidy(listOf(TabEntity("tab2", url = "https://elsewhere.example/")))
        assertEquals(listOf("https://a.example/1"), shared.urls())

        testee.tidy(emptyList())
        assertEquals(emptyList<String>(), shared.urls())
    }

    @Test
    fun whenTabIsOpenThenItsHistoryIsKept() = runTest {
        testee.saveToHistory("https://a.example/1", "one", "tab1")

        testee.tidy(listOf(TabEntity("tab1", url = "https://b.example/")))

        assertEquals(listOf("https://a.example/1"), shared.urls())
    }

    @Test
    fun whenTabIsInASandboxThenItsVisitsStayOutOfTheSharedHistory() = runTest {
        tabSandboxes["tab1"] = SharedSandbox("box", "Box")

        testee.saveToHistory("https://a.example/1", "one", "tab1")

        assertEquals(emptyList<String>(), shared.urls())
        assertEquals(listOf("https://a.example/1"), testee.historyVisibleTo("tab1").first().map { it.url.toString() })
        assertEquals(emptyList<String>(), testee.historyVisibleTo("tab2").first().map { it.url.toString() })
    }

    @Test
    fun whenTabIsInASandboxThenItAlsoSeesTheSharedHistory() = runTest {
        tabSandboxes["tab1"] = SharedSandbox("box", "Box")
        testee.saveToHistory("https://a.example/1", "one", "tab1")
        testee.saveToHistory("https://b.example/1", "two", "tab2")

        val visible = testee.historyVisibleTo("tab1").first().map { it.url.toString() }

        assertEquals(setOf("https://a.example/1", "https://b.example/1"), visible.toSet())
    }

    @Test
    fun whenASandboxedTabClosesThenTheSandboxKeepsItsHistory() = runTest {
        tabSandboxes["tab1"] = SharedSandbox("box", "Box")
        tabSandboxes["tab2"] = SharedSandbox("box", "Box")
        testee.saveToHistory("https://a.example/1", "one", "tab1")

        testee.tidy(listOf(TabEntity("tab2")))

        assertEquals(listOf("https://a.example/1"), testee.historyVisibleTo("tab2").first().map { it.url.toString() })
    }

    @Test
    fun whenTabJoinsASandboxThenItsVisitsMoveThere() = runTest {
        testee.saveToHistory("https://a.example/1", "one", "tab1")
        tabSandboxes["tab1"] = SharedSandbox("box", "Box")

        testee.tidy(listOf(TabEntity("tab1", url = "https://a.example/1")))

        assertEquals(emptyList<String>(), shared.urls())
        assertEquals(listOf("one"), testee.historyVisibleTo("tab1").first().map { it.title })
    }

    @Test
    fun whenSandboxIsDeletedThenItsHistoryGoes() = runTest {
        tabSandboxes["tab1"] = SharedSandbox("box", "Box")
        testee.saveToHistory("https://a.example/1", "one", "tab1")
        tabSandboxes.clear()

        testee.tidy(listOf(TabEntity("tab1")))
        tabSandboxes["tab1"] = SharedSandbox("box", "Box")

        assertEquals(emptyList<String>(), testee.historyVisibleTo("tab1").first().map { it.url.toString() })
    }

    @Test
    fun whenHistoryWasSavedBeforeTabsWereRememberedThenItIsRemovedOnce() = runTest {
        shared.saveToHistory("https://old.example/", "old", "tab0")
        testee.saveToHistory("https://a.example/1", "one", "tab1")

        testee.tidy(listOf(TabEntity("tab1", url = "https://a.example/1")))
        assertEquals(listOf("https://a.example/1"), shared.urls())

        shared.saveToHistory("https://later.example/", "later", "tab0")
        testee.tidy(listOf(TabEntity("tab1", url = "https://a.example/1")))
        assertEquals(listOf("https://a.example/1", "https://later.example/"), shared.urls())
    }

    @Test
    fun whenPageIsOpenedFromAnotherAppThenNothingIsSaved() = runTest {
        testee.saveToHistory("https://a.example/1", "one", "CustomTab-1")

        assertEquals(emptyList<String>(), shared.urls())
    }

    @Test
    fun whenHistoryIsOffThenASandboxSavesNothing() = runTest {
        shared.enabled = false
        tabSandboxes["tab1"] = SharedSandbox("box", "Box")

        testee.saveToHistory("https://a.example/1", "one", "tab1")
        shared.enabled = true

        assertEquals(emptyList<String>(), testee.historyVisibleTo("tab1").first().map { it.url.toString() })
    }

    @Test
    fun whenHistoryIsClearedThenClosingATabDeletesNothingMore() = runTest {
        testee.tidy(emptyList())
        testee.saveToHistory("https://a.example/1", "one", "tab1")
        testee.clearHistory()
        shared.saveToHistory("https://a.example/1", "kept", "tab9")

        testee.tidy(emptyList())

        assertEquals(listOf("https://a.example/1"), shared.urls())
    }

    private class FakeSharedHistory : InternalNavigationHistory {
        var enabled = true
        private val entries = MutableStateFlow<List<HistoryEntry>>(emptyList())

        fun urls() = entries.value.map { it.url.toString() }

        override suspend fun saveToHistory(url: String, title: String?, tabId: String) {
            entries.value = entries.value.filter { it.url.toString() != url } +
                HistoryEntry.VisitedPage(url.toUri(), title.orEmpty(), listOf(LocalDateTime.now()))
        }

        override fun getHistory(): Flow<List<HistoryEntry>> = entries

        override suspend fun clearHistory() {
            entries.value = emptyList()
        }

        override suspend fun removeHistoryEntryByUrl(url: String) {
            entries.value = entries.value.filter { it.url.toString() != url }
        }

        override suspend fun removeHistoryEntryByQuery(query: String) = Unit

        override suspend fun isHistoryUserEnabled(): Boolean = enabled

        override suspend fun setHistoryUserEnabled(value: Boolean) {
            enabled = value
        }

        override fun isHistoryFeatureAvailable(): Boolean = true

        override suspend fun hasHistory(): Boolean = entries.value.isNotEmpty()

        override suspend fun removeHistoryForTab(tabId: String) = Unit

        override suspend fun clearOldEntries() = Unit
    }
}
