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

package com.duckduckgo.app.browser.addressbar

import android.text.Spanned
import android.text.style.ForegroundColorSpan
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.duckduckgo.adblocking.api.duckplayer.DuckPlayer
import com.duckduckgo.app.browser.RealAddressDisplayFormatter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.mock

@RunWith(AndroidJUnit4::class)
class PathAddressDisplayFormatterTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val duckPlayer: DuckPlayer = mock()
    private val testee = PathAddressDisplayFormatter(RealAddressDisplayFormatter(context, duckPlayer))

    @Test
    fun whenPageHasAPathThenItIsShownAfterTheSite() {
        assertEquals("example.com/a/b", testee.getShortUrl("https://www.example.com/a/b?q=1#top"))
    }

    @Test
    fun whenPageIsTheSitesFrontPageThenOnlyTheSiteIsShown() {
        assertEquals("example.com", testee.getShortUrl("https://www.example.com/"))
        assertEquals("example.com", testee.getShortUrl("https://example.com"))
    }

    @Test
    fun whenThereIsNoAddressThenNothingIsShown() {
        assertEquals("", testee.getShortUrl(null))
    }

    @Test
    fun whenTextIsASiteAndPathThenOnlyThePathIsDimmed() {
        val shown = withPathDimmed(context, "example.com/a/b") as Spanned
        val span = shown.getSpans(0, shown.length, ForegroundColorSpan::class.java).single()

        assertEquals("example.com".length, shown.getSpanStart(span))
        assertEquals(shown.length, shown.getSpanEnd(span))
    }

    @Test
    fun whenTextIsNotAShortAddressThenItIsLeftAlone() {
        listOf("example.com", "how to a/b test", "https://example.com/a", "a/b", "").forEach {
            assertFalse(it, withPathDimmed(context, it) is Spanned)
        }
    }
}
