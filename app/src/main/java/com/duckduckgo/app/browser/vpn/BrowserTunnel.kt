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

package com.duckduckgo.app.browser.vpn

import android.annotation.SuppressLint
import android.content.Context
import androidx.lifecycle.LifecycleOwner
import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewFeature
import com.duckduckgo.app.lifecycle.MainProcessLifecycleObserver
import com.duckduckgo.di.scopes.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import logcat.LogPriority.WARN
import logcat.logcat
import tunnel.Tunnel
import java.io.File
import javax.inject.Inject

/**
 * Routes the browser's pages through a WireGuard tunnel the app carries itself, leaving the system's VPN slot
 * to whatever holds it. The tunnel is reached through a proxy on the loopback address, and every WebView in
 * the app is pointed at that proxy while the tunnel is up.
 *
 * If the tunnel stops working the proxy stays set, so pages fail to load: they do not fall back to the
 * ordinary route.
 */
interface BrowserTunnel {
    val isUp: Boolean

    /** @param config a WireGuard configuration in the usual wg-quick form */
    fun bringUp(config: String): Result<Unit>

    fun takeDown()
}

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class, binding = binding<BrowserTunnel>())
@ContributesIntoSet(scope = AppScope::class, binding = binding<MainProcessLifecycleObserver>())
@SuppressLint("RequiresFeature")
class WireGuardBrowserTunnel @Inject constructor(
    private val context: Context,
) : BrowserTunnel, MainProcessLifecycleObserver {

    override val isUp: Boolean get() = Tunnel.isRunning()

    override fun bringUp(config: String): Result<Unit> = runCatching {
        check(WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) { "This WebView cannot be given a proxy" }
        val proxy = Tunnel.start(config, "127.0.0.1:0")
        val proxyConfig = ProxyConfig.Builder().addProxyRule("socks://$proxy").build()
        ProxyController.getInstance().setProxyOverride(proxyConfig, { it.run() }, {})
    }.onFailure { logcat(WARN) { "Could not bring the browser tunnel up: ${it.message}" } }

    override fun takeDown() {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) {
            ProxyController.getInstance().clearProxyOverride({ it.run() }, {})
        }
        Tunnel.stop()
    }

    // There is no screen for this yet. A tunnel is brought up for the whole app if a configuration has been
    // placed in the app's files, which is how the route is tried out before sandboxes can choose one.
    override fun onCreate(owner: LifecycleOwner) {
        val trial = File(context.filesDir, TRIAL_CONFIG)
        if (trial.exists()) bringUp(trial.readText())
    }

    private companion object {
        const val TRIAL_CONFIG = "vpn-trial.conf"
    }
}
