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
import com.duckduckgo.app.browser.R
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.InetAddress
import java.net.Proxy
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

data class PiaRegion(val id: String, val name: String, val country: String, val servers: List<PiaServer>)

/** @param commonName the name the server's certificate carries, which is not a name DNS knows */
data class PiaServer(val ip: String, val commonName: String)

class PiaLoginRejected : RuntimeException("Private Internet Access did not accept the username and password")

/**
 * The three calls Private Internet Access publishes for setting up a WireGuard tunnel by hand: sign in for a
 * token, list the regions, and register a public key with a server, which answers with the rest of the
 * tunnel's settings. They are made on the ordinary route, never through a tunnel.
 */
class PiaApi @Inject constructor(
    private val context: Context,
) {
    private val client = OkHttpClient.Builder().proxy(Proxy.NO_PROXY).callTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS).build()

    /** @return a token that stands in for the login for about a day */
    fun signIn(username: String, password: String): String {
        val form = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("username", username)
            .addFormDataPart("password", password)
            .build()
        client.newCall(Request.Builder().url(TOKEN_URL).post(form).build()).execute().use { response ->
            val token = runCatching { JSONObject(response.body?.string().orEmpty()).optString("token") }.getOrDefault("")
            if (token.isEmpty()) {
                if (response.code in 400..499) throw PiaLoginRejected()
                error("Signing in failed with HTTP ${response.code}")
            }
            return token
        }
    }

    fun regions(): List<PiaRegion> {
        client.newCall(Request.Builder().url(REGIONS_URL).build()).execute().use { response ->
            check(response.isSuccessful) { "Listing regions failed with HTTP ${response.code}" }
            // The list is one line of JSON followed by a signature.
            val json = JSONObject(response.body?.string().orEmpty().lineSequence().first())
            val regions = json.getJSONArray("regions")
            return (0 until regions.length()).map { regions.getJSONObject(it) }
                .filterNot { it.optBoolean("offline") }
                .mapNotNull { region ->
                    val wireGuard = region.optJSONObject("servers")?.optJSONArray("wg") ?: return@mapNotNull null
                    val servers = (0 until wireGuard.length()).map {
                        wireGuard.getJSONObject(
                            it,
                        )
                    }.map { PiaServer(it.getString("ip"), it.getString("cn")) }
                    if (servers.isEmpty()) return@mapNotNull null
                    PiaRegion(region.getString("id"), region.getString("name"), region.optString("country"), servers)
                }
                .sortedBy { it.name }
        }
    }

    /**
     * Registers [publicKey] with [server] and builds the tunnel's configuration from its answer.
     *
     * @throws PiaLoginRejected if the server no longer accepts [token]
     */
    fun tunnelConfig(server: PiaServer, token: String, privateKey: String, publicKey: String): String {
        val url = HttpUrl.Builder().scheme("https").host(server.commonName).port(WIREGUARD_API_PORT).addPathSegment("addKey")
            .addQueryParameter("pt", token)
            .addQueryParameter("pubkey", publicKey)
            .build()
        clientFor(server).newCall(Request.Builder().url(url).build()).execute().use { response ->
            val answer = runCatching { JSONObject(response.body?.string().orEmpty()) }.getOrNull()
            if (answer?.optString("status") != "OK") {
                if (response.code == HTTP_UNAUTHORIZED) throw PiaLoginRejected()
                error("The server did not accept the key: HTTP ${response.code}")
            }
            val dns = answer.optJSONArray("dns_servers")?.optString(0).orEmpty()
            return buildString {
                appendLine("[Interface]")
                appendLine("PrivateKey = $privateKey")
                appendLine("Address = ${answer.getString("peer_ip")}")
                if (dns.isNotEmpty()) appendLine("DNS = $dns")
                appendLine()
                appendLine("[Peer]")
                appendLine("PublicKey = ${answer.getString("server_key")}")
                appendLine("Endpoint = ${server.ip}:${answer.getInt("server_port")}")
                appendLine("AllowedIPs = 0.0.0.0/0")
                appendLine("PersistentKeepalive = 25")
            }
        }
    }

    /**
     * A server is reached by its address but proves who it is with a certificate for [PiaServer.commonName],
     * signed by the provider's own authority and no public one. So that authority is the only one trusted
     * here, and the name is checked against the certificate by hand.
     */
    private fun clientFor(server: PiaServer): OkHttpClient {
        val authority = context.resources.openRawResource(R.raw.pia_ca).use { CertificateFactory.getInstance("X.509").generateCertificate(it) }
        val trusted = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null, null)
            setCertificateEntry("pia", authority)
        }
        val trustManagers = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(trusted) }.trustManagers
        val trustManager = trustManagers.first { it is X509TrustManager } as X509TrustManager
        val sslContext = SSLContext.getInstance("TLS").apply { init(null, arrayOf(trustManager), null) }
        val certificateIsFor = HostnameVerifier { host, session ->
            val certificate = session.peerCertificates.firstOrNull() as? X509Certificate ?: return@HostnameVerifier false
            val commonName = Regex("CN=([^,]+)").find(certificate.subjectX500Principal.name)?.groupValues?.get(1)
            val alternatives = certificate.subjectAlternativeNames.orEmpty().mapNotNull { it.getOrNull(1) as? String }
            (alternatives + listOfNotNull(commonName)).any { it.equals(host, ignoreCase = true) }
        }
        return client.newBuilder()
            .sslSocketFactory(sslContext.socketFactory, trustManager)
            .hostnameVerifier(certificateIsFor)
            .dns(object : Dns {
                override fun lookup(hostname: String): List<InetAddress> = listOf(InetAddress.getByName(server.ip))
            })
            .build()
    }

    private companion object {
        const val TOKEN_URL = "https://www.privateinternetaccess.com/api/client/v2/token"
        const val REGIONS_URL = "https://serverlist.piaservers.net/vpninfo/servers/v6"
        const val WIREGUARD_API_PORT = 1337
        const val HTTP_UNAUTHORIZED = 401
        const val TIMEOUT_SECONDS = 20L
    }
}
