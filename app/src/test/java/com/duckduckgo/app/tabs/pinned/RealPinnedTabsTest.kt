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

package com.duckduckgo.app.tabs.pinned

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.duckduckgo.app.tabs.db.TabsDao
import com.duckduckgo.app.tabs.model.TabEntity
import com.duckduckgo.common.test.api.InMemorySharedPreferences
import com.duckduckgo.data.store.api.SharedPreferencesProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.any
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

@RunWith(AndroidJUnit4::class)
class RealPinnedTabsTest {

    private val preferences = InMemorySharedPreferences()
    private val provider: SharedPreferencesProvider = mock {
        on { getSharedPreferences(any(), any(), any()) } doReturn preferences
    }
    private val tabsDao: TabsDao = mock()
    private val testee = RealPinnedTabs(provider, tabsDao)

    @Test
    fun whenTabPinnedThenItIsPinnedAndPublished() {
        testee.setPinned("a", true)

        assertTrue(testee.isPinned("a"))
        assertFalse(testee.isPinned("b"))
        assertEquals(setOf("a"), testee.pinnedTabIds.value)
    }

    @Test
    fun whenTabUnpinnedThenItIsNoLongerPinned() {
        testee.setPinned("a", true)
        testee.setPinned("a", false)

        assertFalse(testee.isPinned("a"))
    }

    @Test
    fun whenTabPinnedThenANewInstanceStillHasIt() {
        testee.setPinned("a", true)

        assertTrue(RealPinnedTabs(provider, tabsDao).isPinned("a"))
    }

    @Test
    fun whenTabsPinnedThenTheirHostsAreReturnedOnce() {
        whenever(tabsDao.tab("a")).thenReturn(TabEntity(tabId = "a", url = "https://example.com/one"))
        whenever(tabsDao.tab("b")).thenReturn(TabEntity(tabId = "b", url = "https://example.com/two"))
        whenever(tabsDao.tab("gone")).thenReturn(null)
        testee.setPinned("a", true)
        testee.setPinned("b", true)
        testee.setPinned("gone", true)

        assertEquals(listOf("example.com"), testee.pinnedHosts())
    }
}
