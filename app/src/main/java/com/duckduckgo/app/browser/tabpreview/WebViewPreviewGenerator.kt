/*
 * Copyright (c) 2019 DuckDuckGo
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

import android.graphics.Bitmap
import android.graphics.Rect
import android.view.Window
import android.webkit.WebView
import androidx.core.graphics.createBitmap
import com.duckduckgo.app.browser.tabs.transition.copyPixels
import com.duckduckgo.mobile.android.R
import kotlin.math.roundToInt

interface WebViewPreviewGenerator {
    suspend fun generatePreview(webView: WebView, window: Window): Bitmap?
}

class FileBasedWebViewPreviewGenerator : WebViewPreviewGenerator {

    override suspend fun generatePreview(webView: WebView, window: Window): Bitmap? {
        if (!webView.isAttachedToWindow) return null
        val location = IntArray(2).also { webView.getLocationInWindow(it) }
        val onScreen = Rect(location[0], location[1], location[0] + webView.width, location[1] + webView.height)
        if (!onScreen.intersect(0, 0, window.decorView.width, window.decorView.height) || onScreen.isEmpty) return null

        val scaledHeight = webView.resources.getDimension(R.dimen.gridItemPreviewHeight)
        val scaledWidth = scaledHeight / onScreen.height() * onScreen.width()
        val preview = createBitmap(scaledWidth.roundToInt().coerceAtLeast(1), scaledHeight.roundToInt())
        return window.copyPixels(onScreen, preview, PREVIEW_COPY_TIMEOUT_MS)
    }
}

private const val PREVIEW_COPY_TIMEOUT_MS = 1_000L
