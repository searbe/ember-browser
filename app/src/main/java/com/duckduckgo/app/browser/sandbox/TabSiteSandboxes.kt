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

package com.duckduckgo.app.browser.sandbox

import androidx.core.net.toUri
import com.duckduckgo.common.utils.extensions.toTldPlusOneOrSelf

/**
 * A fireproofed site keeps its data in a sandbox of its own, and a tab that opens the site moves into it. A
 * tab the user put in a sandbox of their choosing stays there.
 *
 * @return the sandbox the tab has to move to before loading [url], or null if it can load it where it is
 */
fun TabSandboxes.siteSandboxToSwitchTo(tabId: String, url: String): SharedSandbox? {
    if (!isSupported()) return null
    val target = siteOf(url)?.let { siteSandboxOf(it) } ?: return null
    val current = sharedSandboxOf(tabId) ?: return target
    return target.takeIf { current.fireproofed && current.profile != target.profile }
}

/**
 * A fireproofed site's sandbox is kept for a long time, so only that site belongs in it. A link from it to
 * another site opens in a new tab with storage of its own, and the tab on the fireproofed site stays as it is.
 */
fun TabSandboxes.leavesFireproofedSandbox(tabId: String, url: String): Boolean {
    val current = sharedSandboxOf(tabId)?.takeIf { it.fireproofed } ?: return false
    val site = siteOf(url) ?: return false
    return siteSandboxOf(site)?.profile != current.profile
}

private fun siteOf(url: String): String? {
    val uri = url.toUri()
    if (uri.scheme != "https" && uri.scheme != "http") return null
    return uri.host?.toTldPlusOneOrSelf()
}
