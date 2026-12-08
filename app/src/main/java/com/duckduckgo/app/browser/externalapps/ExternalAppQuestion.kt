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

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.duckduckgo.app.browser.R
import com.duckduckgo.common.ui.view.dialog.DaxAlertDialog
import com.duckduckgo.common.ui.view.dialog.StackedAlertDialogBuilder

/**
 * What the user is told before the browser hands something to another app: what it is, which apps can open
 * it, and the ways to say no.
 *
 * @param address the link itself, or null if the request carries none
 * @param appNames the apps that can open it
 * @param webAddress a page that can be loaded in the tab in place of leaving, if there is one
 */
data class ExternalAppRequest(
    val address: String?,
    val appNames: List<String>,
    val webAddress: String?,
)

/** The page a tab can load in place of opening [intent] elsewhere: the link's fallback, or the link if it is a web address. */
fun webAddressFor(intent: Intent, fallbackUrl: String?): String? =
    fallbackUrl ?: intent.dataString?.takeIf { intent.scheme == "http" || intent.scheme == "https" }

fun askBeforeOpeningInApp(
    context: Context,
    request: ExternalAppRequest,
    onOpenInApp: () -> Unit,
    onOpenHere: (String) -> Unit,
): DaxAlertDialog {
    val choices = buildList<Pair<Int, () -> Unit>> {
        add((if (request.appNames.size == 1) R.string.externalAppOpenInApp else R.string.externalAppChooseApp) to onOpenInApp)
        request.webAddress?.let { add(R.string.externalAppOpenHere to { onOpenHere(it) }) }
        request.address?.let { add(R.string.externalAppCopyAddress to { copy(context, it) }) }
        add(R.string.cancel to {})
    }
    val apps = when (request.appNames.size) {
        0 -> context.getString(R.string.externalAppOpensInUnknown)
        1 -> context.getString(R.string.externalAppOpensInOne, request.appNames.first())
        else -> context.getString(R.string.externalAppOpensInSeveral, request.appNames.joinToString(", "))
    }
    return show(context, R.string.externalAppQuestionTitle, describe(context, request.address) + "\n\n" + apps, choices)
}

/** Shown when nothing on the device can open the link, so the user at least sees what it was. */
fun showNothingCanOpen(context: Context, address: String?): DaxAlertDialog {
    val choices = buildList<Pair<Int, () -> Unit>> {
        address?.let { add(R.string.externalAppCopyAddress to { copy(context, it) }) }
        add(R.string.externalAppClose to {})
    }
    return show(context, R.string.externalAppNothingOpensTitle, describe(context, address), choices)
}

private fun show(context: Context, title: Int, message: String, choices: List<Pair<Int, () -> Unit>>): DaxAlertDialog =
    StackedAlertDialogBuilder(context)
        .setTitle(title)
        .setMessage(message)
        .setStackedButtons(choices.map { it.first })
        .addEventListener(
            object : StackedAlertDialogBuilder.EventListener() {
                override fun onButtonClicked(position: Int) {
                    choices.getOrNull(position)?.second?.invoke()
                }
            },
        ).build()
        .also { it.show() }

private fun describe(context: Context, address: String?): String {
    if (address.isNullOrBlank()) return context.getString(R.string.externalAppKindUnknown)
    val kind = when (address.substringBefore(':').lowercase()) {
        "tel" -> R.string.externalAppKindPhone
        "mailto" -> R.string.externalAppKindEmail
        "sms", "smsto", "mms", "mmsto" -> R.string.externalAppKindMessage
        "geo" -> R.string.externalAppKindLocation
        "market" -> R.string.externalAppKindStore
        "http", "https" -> R.string.externalAppKindWeb
        else -> R.string.externalAppKindOther
    }
    val shown = if (address.length > MAX_ADDRESS_LENGTH) address.take(MAX_ADDRESS_LENGTH) + "…" else address
    return context.getString(kind) + "\n\n" + shown
}

private fun copy(context: Context, address: String) {
    ContextCompat.getSystemService(context, ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("", address))
}

// Long enough to recognise a link, short enough that the buttons stay on screen.
private const val MAX_ADDRESS_LENGTH = 300
