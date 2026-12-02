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

package com.duckduckgo.app.browser.tabpreview

import android.app.Activity
import android.os.Looper
import android.view.ViewGroup
import android.webkit.WebView
import android.widget.FrameLayout
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf

@RunWith(AndroidJUnit4::class)
class FileBasedWebViewPreviewGeneratorTest {

    private val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
    private val generator = FileBasedWebViewPreviewGenerator()

    @Test
    fun whenWebViewIsNotAttachedThenNoPreview() = runTest {
        assertNull(generator.generatePreview(WebView(activity), activity.window))
    }

    @Test
    fun whenWebViewIsOutsideTheWindowThenNoPreview() = runTest {
        val webView = showWebView(width = 400, height = 800)
        webView.translationX = 10_000f
        assertTrue(webView.isAttachedToWindow && webView.isLaidOut)

        assertNull(generator.generatePreview(webView, activity.window))
    }

    @Test
    fun whenWebViewHasNoHeightThenNoPreview() = runTest {
        val webView = showWebView(width = 400, height = 0)

        assertNull(generator.generatePreview(webView, activity.window))
    }

    private fun showWebView(width: Int, height: Int): WebView {
        val webView = WebView(activity)
        val root = FrameLayout(activity).apply { addView(webView, FrameLayout.LayoutParams(width, height)) }
        activity.setContentView(root, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        shadowOf(Looper.getMainLooper()).idle()
        return webView
    }
}
