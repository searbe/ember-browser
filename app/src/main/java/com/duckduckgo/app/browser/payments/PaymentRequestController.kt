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

package com.duckduckgo.app.browser.payments

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.webkit.WebView
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.WebMessageCompat
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.duckduckgo.app.browser.R
import com.duckduckgo.app.browser.api.WebViewCapabilityChecker
import com.duckduckgo.app.browser.api.WebViewCapabilityChecker.WebViewCapability
import com.duckduckgo.browser.api.webviewcompat.WebViewCompatWrapper
import com.duckduckgo.common.utils.DispatcherProvider
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import javax.inject.Inject

enum class PaymentRequestState {
    /** The page has not tried to take a payment, or the WebView cannot do it. */
    HIDDEN,

    /** The page tried to take a payment and the API is off for this site. */
    AVAILABLE,

    /** The user turned the API on for this site. */
    ENABLED,
}

/**
 * Switches the Payment Request API on and off for one tab's WebView as it moves between sites, and notices when a
 * page that has it switched off tries to use it. All methods must be called on the main thread.
 */
class PaymentRequestController @Inject constructor(
    private val context: Context,
    private val sites: PaymentRequestSites,
    private val webViewCompatWrapper: WebViewCompatWrapper,
    private val webViewCapabilityChecker: WebViewCapabilityChecker,
    private val dispatchers: DispatcherProvider,
) {
    private val _state = MutableStateFlow(PaymentRequestState.HIDDEN)
    val state: StateFlow<PaymentRequestState> = _state.asStateFlow()

    private var currentUrl: String? = null
    private var currentHost: String? = null
    private var detected = false
    private var supported = false

    @SuppressLint("RequiresFeature", "AddDocumentStartJavaScriptUsage")
    suspend fun attach(webView: WebView) {
        supported = withContext(dispatchers.io()) {
            WebViewFeature.isFeatureSupported(WebViewFeature.PAYMENT_REQUEST) &&
                webViewCapabilityChecker.isSupported(WebViewCapability.WebMessageListener) &&
                webViewCapabilityChecker.isSupported(WebViewCapability.DocumentStartJavaScript)
        }
        if (!supported) return

        // Asking whether a card is enrolled needs no user gesture, so it would identify people who have one.
        WebSettingsCompat.setHasEnrolledInstrumentEnabled(webView.settings, false)

        val script = withContext(dispatchers.io()) {
            context.resources.openRawResource(R.raw.payment_request_detection).bufferedReader().use { it.readText() }
        }
        webViewCompatWrapper.addDocumentStartJavaScript(webView, script, setOf("*"))
        webViewCompatWrapper.addWebMessageListener(
            webView,
            JS_OBJECT_NAME,
            setOf("*"),
            object : WebViewCompat.WebMessageListener {
                override fun onPostMessage(
                    view: WebView,
                    message: WebMessageCompat,
                    sourceOrigin: Uri,
                    isMainFrame: Boolean,
                    replyProxy: JavaScriptReplyProxy,
                ) {
                    onPaymentAttempted()
                }
            },
        )
    }

    /**
     * Call before a main-frame load of [url] commits.
     *
     * @return true if the API has just been switched on for a page that may already be loading without it
     */
    @SuppressLint("RequiresFeature")
    fun onMainFrameNavigation(webView: WebView, url: String?): Boolean {
        if (!supported) return false
        val host = url?.let { Uri.parse(it).host }
        if (host != currentHost) detected = false
        currentUrl = url
        currentHost = host

        val enable = sites.isEnabledFor(url)
        val changed = WebSettingsCompat.getPaymentRequestEnabled(webView.settings) != enable
        if (changed) WebSettingsCompat.setPaymentRequestEnabled(webView.settings, enable)
        publish()
        return changed && enable
    }

    fun onPaymentAttempted() {
        detected = true
        publish()
    }

    /**
     * Turns the API on or off for the site being shown. The caller reloads the page.
     *
     * @return the new setting, or null if there is no site to change it for
     */
    @SuppressLint("RequiresFeature")
    fun toggle(webView: WebView): Boolean? {
        val url = currentUrl ?: return null
        if (!supported || !url.startsWith("https://")) return null
        val enable = !sites.isEnabledFor(url)
        sites.setEnabledFor(url, enable)
        WebSettingsCompat.setPaymentRequestEnabled(webView.settings, enable)
        detected = true
        publish()
        return enable
    }

    private fun publish() {
        _state.value = when {
            !supported -> PaymentRequestState.HIDDEN
            sites.isEnabledFor(currentUrl) -> PaymentRequestState.ENABLED
            detected && currentUrl?.startsWith("https://") == true -> PaymentRequestState.AVAILABLE
            else -> PaymentRequestState.HIDDEN
        }
    }

    companion object {
        private const val JS_OBJECT_NAME = "ddgPaymentRequestObj"

        fun isGooglePayScript(url: Uri): Boolean = url.host == "pay.google.com" && url.path?.startsWith("/gp/p/js/pay.js") == true
    }
}
