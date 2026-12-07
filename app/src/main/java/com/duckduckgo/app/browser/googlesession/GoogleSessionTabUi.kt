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

package com.duckduckgo.app.browser.googlesession

import android.view.View
import com.duckduckgo.app.browser.R
import com.duckduckgo.common.ui.view.dialog.StackedAlertDialogBuilder
import com.duckduckgo.common.ui.view.dialog.TextAlertDialogBuilder
import com.duckduckgo.common.ui.view.makeSnackbarWithNoBottomInset
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * What a tab shows for the Google session: the address bar button's state, and the questions asked when it is
 * pressed.
 *
 * @param root the view messages are shown over
 * @param showState shows the state on the address bar button
 * @param reloadPage loads the tab's page again, after its cookies changed
 */
class GoogleSessionTabUi(
    private val root: View,
    private val controller: GoogleSessionController,
    private val showState: (GoogleSessionState) -> Unit,
    private val reloadPage: () -> Unit,
) {
    private var state = GoogleSessionState.HIDDEN
    private var job: Job? = null

    fun start(scope: CoroutineScope) {
        job = scope.launch {
            controller.state.collect {
                state = it
                showState(it)
            }
        }
    }

    fun stop() {
        job?.cancel()
    }

    fun onButtonPressed() {
        when (state) {
            GoogleSessionState.HIDDEN -> Unit
            GoogleSessionState.CONNECTED -> confirmDisconnect()
            GoogleSessionState.AVAILABLE -> if (controller.hasSavedSession()) connect() else confirmFirstConnection()
        }
    }

    private fun confirmFirstConnection() {
        TextAlertDialogBuilder(root.context)
            .setTitle(R.string.googleSessionFirstTimeTitle)
            .setMessage(R.string.googleSessionFirstTimeMessage)
            .setPositiveButton(R.string.googleSessionFirstTimeConfirm)
            .setNegativeButton(R.string.cancel)
            .addEventListener(
                object : TextAlertDialogBuilder.EventListener() {
                    override fun onPositiveButtonClicked() {
                        connect()
                    }
                },
            ).show()
    }

    private fun connect() {
        val connected = controller.connect()
        showMessage(if (connected) R.string.googleSessionConnectedMessage else R.string.googleSessionConnectFailedMessage)
        if (connected) reloadPage()
    }

    private fun confirmDisconnect() {
        StackedAlertDialogBuilder(root.context)
            .setTitle(R.string.googleSessionDisconnectTitle)
            .setMessage(R.string.googleSessionDisconnectMessage)
            .setStackedButtons(listOf(R.string.googleSessionDisconnectAndSave, R.string.googleSessionDisconnectAndForget, R.string.cancel))
            .addEventListener(
                object : StackedAlertDialogBuilder.EventListener() {
                    override fun onButtonClicked(position: Int) {
                        if (position > 1) return
                        controller.disconnect(forget = position == 1)
                        showMessage(R.string.googleSessionDisconnectedMessage)
                        reloadPage()
                    }
                },
            ).show()
    }

    private fun showMessage(message: Int) {
        root.makeSnackbarWithNoBottomInset(root.context.getString(message), Snackbar.LENGTH_LONG).show()
    }
}
