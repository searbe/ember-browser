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

package com.duckduckgo.app.browser.useragent

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.duckduckgo.common.test.api.InMemorySharedPreferences
import com.duckduckgo.data.store.api.SharedPreferencesProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.any
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock

@RunWith(AndroidJUnit4::class)
class TabUserAgentsTest {

    private val preferences = InMemorySharedPreferences()
    private val provider: SharedPreferencesProvider = mock {
        on { getSharedPreferences(any(), any(), any()) } doReturn preferences
    }
    private val testee = RealTabUserAgents(provider)

    @Test
    fun whenNothingSetThenTabHasNoOverride() {
        assertNull(testee.overrideFor("tab"))
    }

    @Test
    fun whenSetThenOnlyThatTabHasIt() {
        testee.setOverrideFor("tab", UserAgentOverride.FIREFOX_ANDROID)

        assertEquals(UserAgentOverride.FIREFOX_ANDROID, testee.overrideFor("tab"))
        assertNull(testee.overrideFor("other"))
    }

    @Test
    fun whenSetToNullThenTabGoesBackToDefault() {
        testee.setOverrideFor("tab", UserAgentOverride.SAFARI_MAC)
        testee.setOverrideFor("tab", null)

        assertNull(testee.overrideFor("tab"))
    }

    @Test
    fun whenSetThenANewInstanceReadsItBack() {
        testee.setOverrideFor("tab", UserAgentOverride.CHROME_DESKTOP)

        assertEquals(UserAgentOverride.CHROME_DESKTOP, RealTabUserAgents(provider).overrideFor("tab"))
    }

    @Test
    fun whenChromeChosenThenStringCarriesTheWebViewsChromeVersion() {
        val actual = UserAgentOverride.CHROME_DESKTOP.userAgentString(WEBVIEW_UA)

        assertTrue(actual.contains("Chrome/143.0.0.0"))
        assertTrue(actual.contains("Windows NT"))
        assertFalse(actual.contains("wv"))
    }

    @Test
    fun whenFirefoxOrSafariChosenThenStringDoesNotMentionChrome() {
        assertFalse(UserAgentOverride.FIREFOX_ANDROID.userAgentString(WEBVIEW_UA).contains("Chrome"))
        assertTrue(UserAgentOverride.FIREFOX_ANDROID.userAgentString(WEBVIEW_UA).contains("Firefox/"))
        assertFalse(UserAgentOverride.SAFARI_IPHONE.userAgentString(WEBVIEW_UA).contains("Chrome"))
        assertTrue(UserAgentOverride.SAFARI_IPHONE.userAgentString(WEBVIEW_UA).contains("iPhone"))
    }

    private companion object {
        const val WEBVIEW_UA =
            "Mozilla/5.0 (Linux; Android 16; Pixel 9 Build/AB1C; wv) AppleWebKit/537.36 (KHTML, like Gecko) " +
                "Version/4.0 Chrome/143.0.7499.34 Mobile Safari/537.36"
    }
}
