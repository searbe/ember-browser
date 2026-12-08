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

package com.duckduckgo.app.browser.externalapps

import android.content.Intent
import androidx.core.net.toUri
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ExternalAppQuestionTest {

    @Test
    fun whenLinkHasAFallbackPageThenThatPageCanBeOpenedHere() {
        val intent = Intent(Intent.ACTION_VIEW, "someapp://thing".toUri())

        assertEquals("https://example.com/", webAddressFor(intent, "https://example.com/"))
    }

    @Test
    fun whenLinkIsAWebAddressThenItCanBeOpenedHere() {
        val intent = Intent(Intent.ACTION_VIEW, "https://example.com/page".toUri())

        assertEquals("https://example.com/page", webAddressFor(intent, null))
    }

    @Test
    fun whenLinkIsMadeForAnAppAndHasNoFallbackThenNothingCanBeOpenedHere() {
        val intent = Intent(Intent.ACTION_VIEW, "tel:123".toUri())

        assertNull(webAddressFor(intent, null))
    }
}
