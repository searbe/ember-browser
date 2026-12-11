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

import android.content.Context
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import androidx.core.net.toUri
import com.duckduckgo.app.browser.AddressDisplayFormatter
import com.duckduckgo.app.browser.RealAddressDisplayFormatter
import com.duckduckgo.common.ui.view.getColorFromAttr
import com.duckduckgo.common.utils.baseHost
import com.duckduckgo.di.scopes.ActivityScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import javax.inject.Inject

/**
 * The short form of an address shows the site and the page's path, not the site alone, so two pages of one
 * site can be told apart. The query and fragment stay hidden.
 */
@SingleIn(ActivityScope::class)
@ContributesBinding(ActivityScope::class, replaces = [RealAddressDisplayFormatter::class])
class PathAddressDisplayFormatter @Inject constructor(
    private val siteOnly: RealAddressDisplayFormatter,
) : AddressDisplayFormatter {
    override fun getShortUrl(url: String?): String {
        val site = siteOnly.getShortUrl(url)
        val uri = url?.toUri() ?: return site
        // Anything but a plain site name is a special label, such as Duck Player's.
        if (site != uri.baseHost) return site
        return site + uri.encodedPath.orEmpty().takeIf { it != "/" }.orEmpty()
    }
}

/**
 * [text] with the path in the secondary text colour, when it reads as the short form of an address: a site
 * name, then a path. Anything else, such as a search or a whole address with its scheme, is returned as it is.
 */
fun withPathDimmed(context: Context, text: String): CharSequence {
    val pathStart = text.indexOf('/')
    val site = text.substringBefore('/')
    if (pathStart <= 0 || '.' !in site || text.any { it.isWhitespace() } || ':' in site) return text
    return SpannableString(text).apply {
        val grey = context.getColorFromAttr(com.duckduckgo.mobile.android.R.attr.daxColorSecondaryText)
        setSpan(ForegroundColorSpan(grey), pathStart, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }
}
