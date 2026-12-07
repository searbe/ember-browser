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

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.duckduckgo.app.browser.R
import com.duckduckgo.app.browser.databinding.ActivityVpnSettingsBinding
import com.duckduckgo.codegen.annotations.InjectWith
import com.duckduckgo.common.ui.DuckDuckGoActivity
import com.duckduckgo.common.ui.view.dialog.RadioListAlertDialogBuilder
import com.duckduckgo.common.ui.view.listitem.OneLineListItem
import com.duckduckgo.common.ui.viewbinding.viewBinding
import com.duckduckgo.common.utils.DispatcherProvider
import com.duckduckgo.di.scopes.ActivityScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

/**
 * Where the browser's own VPN is set up: the provider login, kept encrypted on the device, the region, and
 * the switch that puts the browser on it.
 */
@InjectWith(ActivityScope::class)
class VpnSettingsActivity : DuckDuckGoActivity() {

    @Inject
    lateinit var controller: VpnController

    @Inject
    lateinit var account: VpnAccountStore

    @Inject
    lateinit var api: PiaApi

    @Inject
    lateinit var dispatchers: DispatcherProvider

    @Inject
    lateinit var customTabApps: CustomTabApps

    private val binding: ActivityVpnSettingsBinding by viewBinding()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(binding.root)
        setupToolbar(binding.includeToolbar.toolbar)

        // Marked for the system's autofill, so a password manager can fill them.
        binding.username.setAutofillHints(View.AUTOFILL_HINT_USERNAME)
        binding.password.setAutofillHints(View.AUTOFILL_HINT_PASSWORD)

        binding.saveLogin.setOnClickListener { saveLogin() }
        binding.saveConfig.setOnClickListener { saveConfig() }
        binding.forgetLogin.setOnClickListener {
            controller.disconnect()
            account.forgetLogin()
            renderAccount()
        }
        binding.region.setClickListener { chooseRegion() }

        renderAccount()
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) { controller.state.collect(::renderState) }
        }
    }

    private fun saveLogin() {
        val username = binding.username.text.trim()
        val password = binding.password.text
        if (username.isEmpty() || password.isEmpty()) return
        account.saveLogin(username, password)
        binding.password.text = ""
        renderAccount()
        controller.reconnect()
    }

    private fun saveConfig() {
        val config = binding.config.text.trim()
        if (config.isEmpty()) return
        val missing = WireGuardConfig.missingFrom(config)
        binding.configProblem.isVisible = missing != null
        if (missing != null) {
            binding.configProblem.text = getString(
                when (missing) {
                    WireGuardConfig.Missing.INTERFACE_PRIVATE_KEY -> R.string.vpnConfigMissingPrivateKey
                    WireGuardConfig.Missing.INTERFACE_ADDRESS -> R.string.vpnConfigMissingAddress
                    WireGuardConfig.Missing.PEER_PUBLIC_KEY -> R.string.vpnConfigMissingPublicKey
                    WireGuardConfig.Missing.PEER_ENDPOINT -> R.string.vpnConfigMissingEndpoint
                },
            )
            return
        }
        account.saveConfig(config)
        binding.config.text = ""
        renderAccount()
        controller.reconnect()
    }

    private fun renderAccount() {
        val supported = controller.isSupported()
        val config = account.config
        val username = account.username ?: config?.let { WireGuardConfig.serverOf(it) ?: getString(R.string.vpnConfigName) }
        binding.unsupported.isVisible = !supported
        binding.loginForm.isVisible = supported && username == null
        binding.signedIn.isVisible = supported && username != null
        binding.signedInAs.text = getString(if (config != null) R.string.vpnUsingConfig else R.string.vpnSignedInAs, username.orEmpty())
        binding.region.isVisible = config == null
        binding.forgetLogin.setText(if (config != null) R.string.vpnForgetConfig else R.string.vpnForgetLogin)
        binding.region.setSecondaryText(account.regionName ?: getString(R.string.vpnRegionAutomatic))
        renderApps()
        renderState(controller.state.value)
    }

    /**
     * One switch for each app that has opened a page in a custom tab. Pages opened from an app that is switched on
     * go through the VPN.
     */
    private fun renderApps() {
        val apps = customTabApps.seen()
        binding.appsSection.isVisible = controller.isSupported() && controller.hasLogin()
        binding.noApps.isVisible = apps.isEmpty()
        binding.apps.removeAllViews()
        apps.forEach { packageName ->
            val row = OneLineListItem(this)
            row.setPrimaryText(appName(packageName))
            row.showSwitch()
            row.quietlySetIsChecked(customTabApps.usesVpn(packageName)) { _, checked -> customTabApps.setUsesVpn(packageName, checked) }
            binding.apps.addView(row)
        }
    }

    // Android only tells an app the names of the other apps it is allowed to see, so some stay as package names.
    private fun appName(packageName: String): String =
        runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(packageName, 0)).toString() }.getOrDefault(packageName)

    private fun renderState(state: VpnState) {
        binding.status.text = when (state) {
            VpnState.Off -> getString(R.string.vpnStatusOff)
            VpnState.Connecting -> getString(R.string.vpnStatusConnecting)
            is VpnState.On -> getString(R.string.vpnStatusOn, state.regionName)
            is VpnState.Failed -> getString(
                when (state.reason) {
                    VpnFailure.NO_LOGIN -> R.string.vpnFailedNoLogin
                    VpnFailure.LOGIN_REJECTED -> R.string.vpnFailedLoginRejected
                    VpnFailure.NO_REGIONS, VpnFailure.UNREACHABLE -> R.string.vpnFailedUnreachable
                    VpnFailure.TUNNEL -> R.string.vpnFailedTunnel
                },
            )
        }
        if (state is VpnState.On && account.config == null) binding.region.setSecondaryText(state.regionName)
    }

    private fun chooseRegion() {
        lifecycleScope.launch {
            val regions = runCatching { withContext(dispatchers.io()) { api.regions() } }.getOrNull()
            if (regions.isNullOrEmpty()) {
                binding.status.text = getString(R.string.vpnFailedUnreachable)
                return@launch
            }
            val current = regions.indexOfFirst { it.id == account.regionId }
            @Suppress("DEPRECATION")
            RadioListAlertDialogBuilder(this@VpnSettingsActivity)
                .setTitle(R.string.vpnRegionTitle)
                .setOptions(regions.map { it.name }, if (current >= 0) current + 1 else null)
                .setPositiveButton(R.string.vpnRegionConfirm)
                .setNegativeButton(R.string.cancel)
                .addEventListener(
                    object : RadioListAlertDialogBuilder.EventListener() {
                        override fun onPositiveButtonClicked(selectedItem: Int) {
                            val chosen = regions.getOrNull(selectedItem - 1) ?: return
                            account.regionId = chosen.id
                            account.regionName = chosen.name
                            binding.region.setSecondaryText(chosen.name)
                            controller.reconnect()
                        }
                    },
                ).show()
        }
    }

    companion object {
        fun intent(context: Context): Intent = Intent(context, VpnSettingsActivity::class.java)
    }
}
