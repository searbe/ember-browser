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

package com.duckduckgo.app.browser.payments

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.duckduckgo.common.test.api.InMemorySharedPreferences
import com.duckduckgo.data.store.api.SharedPreferencesProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.any
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock

@RunWith(AndroidJUnit4::class)
class RealPaymentRequestSitesTest {

    private val preferences = InMemorySharedPreferences()
    private val provider: SharedPreferencesProvider = mock {
        on { getSharedPreferences(any(), any(), any()) } doReturn preferences
    }
    private val testee = RealPaymentRequestSites(provider)

    @Test
    fun whenNothingEnabledThenNoSiteIsEnabled() {
        assertFalse(testee.isEnabledFor("https://shop.example.com/checkout"))
        assertFalse(testee.isEnabledFor(null))
    }

    @Test
    fun whenEnabledThenWholeSiteIsEnabledButOtherSitesAreNot() {
        testee.setEnabledFor("https://shop.example.com/checkout", true)

        assertTrue(testee.isEnabledFor("https://shop.example.com/basket"))
        assertTrue(testee.isEnabledFor("https://www.example.com/"))
        assertFalse(testee.isEnabledFor("https://example.org/"))
    }

    @Test
    fun whenSiteIsNotHttpsThenItCannotBeEnabled() {
        testee.setEnabledFor("http://shop.example.com/", true)

        assertFalse(testee.isEnabledFor("http://shop.example.com/"))
        assertFalse(testee.isEnabledFor("https://shop.example.com/"))
    }

    @Test
    fun whenDisabledThenSiteIsNoLongerEnabled() {
        testee.setEnabledFor("https://example.com/", true)
        testee.setEnabledFor("https://example.com/", false)

        assertFalse(testee.isEnabledFor("https://example.com/"))
    }

    @Test
    fun whenEnabledThenChoiceIsReadBackByANewInstance() {
        testee.setEnabledFor("https://example.com/", true)

        assertTrue(RealPaymentRequestSites(provider).isEnabledFor("https://example.com/"))
    }

    @Test
    fun whenDomainsClearedThenOnlyThoseSitesAreForgotten() {
        testee.setEnabledFor("https://example.com/", true)
        testee.setEnabledFor("https://example.org/", true)

        testee.clear(setOf("www.example.com"))

        assertFalse(testee.isEnabledFor("https://example.com/"))
        assertTrue(testee.isEnabledFor("https://example.org/"))
    }

    @Test
    fun whenAllClearedExceptKeptDomainsThenOnlyKeptSitesRemain() {
        testee.setEnabledFor("https://example.com/", true)
        testee.setEnabledFor("https://example.org/", true)

        testee.clearAllExcept(setOf("login.example.org"))

        assertFalse(testee.isEnabledFor("https://example.com/"))
        assertTrue(testee.isEnabledFor("https://example.org/"))
    }
}
