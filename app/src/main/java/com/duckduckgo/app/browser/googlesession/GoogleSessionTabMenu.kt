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

import com.duckduckgo.app.browser.R
import com.duckduckgo.app.tabs.ui.TabMenu

/** @param profile the WebView profile of a tab that has its own cookie store, or null for the shared one */
fun TabMenu.addGoogleSession(sessions: GoogleSessions, profile: String?) {
    val store = profile ?: GoogleSessionVault.DEFAULT_STORE
    if (sessions.isConnected()) {
        add(R.string.tabMenuGoogleDisconnect, R.drawable.ic_account_solid_24) { sessions.disconnect(store, forget = false) }
    } else if (sessions.hasSavedSession()) {
        add(R.string.tabMenuGoogleConnect, R.drawable.ic_account_24) { sessions.connect(store) }
    }
}
