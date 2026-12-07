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

package com.duckduckgo.app.browser.downloads

import android.content.Context
import android.text.TextUtils
import android.text.format.Formatter
import android.widget.TextView
import androidx.core.widget.TextViewCompat
import com.duckduckgo.common.ui.view.toPx
import com.google.android.material.snackbar.Snackbar

/** The name of a download and, on a second line, its size where that is known. */
fun downloadStartedText(context: Context, fileName: String, bytes: Long): String {
    val size = bytes.takeIf { it > 0 }?.let { Formatter.formatShortFileSize(context, it) }
    return if (size != null) "$fileName\n$size" else fileName
}

/** Lays the message out as a download: an icon, then up to two lines with a long name shortened in the middle. */
fun Snackbar.asDownloadMessage(description: String): Snackbar = apply {
    messageView()?.apply {
        maxLines = 2
        ellipsize = TextUtils.TruncateAt.MIDDLE
        setCompoundDrawablesRelativeWithIntrinsicBounds(com.duckduckgo.mobile.android.R.drawable.ic_downloads_24, 0, 0, 0)
        // The message's background follows the theme, so the icon takes the text's colour to stay visible.
        TextViewCompat.setCompoundDrawableTintList(this, textColors)
        compoundDrawablePadding = 12.toPx()
        contentDescription = description
    }
}

/** The button leads elsewhere, so tapping the message itself does [action]. */
fun Snackbar.onMessageTapped(action: () -> Unit): Snackbar = apply {
    messageView()?.setOnClickListener {
        dismiss()
        action()
    }
}

private fun Snackbar.messageView(): TextView? = view.findViewById(com.google.android.material.R.id.snackbar_text)
