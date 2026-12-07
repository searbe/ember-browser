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

import android.content.Context
import com.duckduckgo.app.browser.R
import com.duckduckgo.common.ui.view.dialog.RadioListAlertDialogBuilder

/**
 * Asks which browser the tab should say it is.
 *
 * @param current the tab's choice so far, or null if it has none
 * @param onChanged called with the new choice, or null for the default, only if it differs from [current]
 */
fun showTabUserAgentDialog(
    context: Context,
    current: UserAgentOverride?,
    onChanged: (UserAgentOverride?) -> Unit,
) {
    val choices = listOf(null) + UserAgentOverride.entries
    val labels = listOf(
        R.string.userAgentOptionDefault,
        R.string.userAgentOptionChromeAndroid,
        R.string.userAgentOptionFirefoxAndroid,
        R.string.userAgentOptionSafariIphone,
        R.string.userAgentOptionChromeDesktop,
        R.string.userAgentOptionFirefoxDesktop,
        R.string.userAgentOptionSafariMac,
    )
    RadioListAlertDialogBuilder(context)
        .setTitle(R.string.userAgentDialogTitle)
        .setMessage(R.string.userAgentDialogMessage)
        .setOptions(labels, choices.indexOf(current) + 1)
        .setPositiveButton(R.string.userAgentDialogSave)
        .setNegativeButton(R.string.cancel)
        .addEventListener(
            object : RadioListAlertDialogBuilder.EventListener() {
                override fun onPositiveButtonClicked(selectedItem: Int) {
                    val chosen = choices.getOrNull(selectedItem - 1)
                    if (chosen != current) onChanged(chosen)
                }
            },
        ).show()
}
