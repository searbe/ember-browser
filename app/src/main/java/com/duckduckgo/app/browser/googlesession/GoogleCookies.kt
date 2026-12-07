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

import android.annotation.SuppressLint
import android.webkit.CookieManager
import androidx.core.net.toUri
import androidx.webkit.CookieManagerCompat
import androidx.webkit.WebViewFeature
import com.duckduckgo.di.scopes.AppScope
import dev.zacsweers.metro.ContributesBinding
import javax.inject.Inject

/**
 * One cookie as the cookie store reports it: the address it was read for, and the cookie with its attributes
 * in the form a `Set-Cookie` header uses. Putting [line] back for [url] recreates the cookie.
 */
data class StoredCookie(val url: String, val line: String) {
    val name: String get() = line.substringBefore('=').trim()

    private val attributes: List<String> get() = line.split(';').drop(1).map { it.trim() }.filter { it.isNotEmpty() }

    private fun attribute(key: String): String? =
        attributes.firstOrNull { it.startsWith("$key=", ignoreCase = true) }?.substringAfter('=')

    private val isSecure: Boolean get() = attributes.any { it.equals("Secure", ignoreCase = true) }

    /** The same cookie is reported for every address it applies to, so this tells copies apart from cookies. */
    val identity: String
        get() = listOf(name, attribute("Domain")?.trimStart('.')?.lowercase() ?: "host:${url.toUri().host}", attribute("Path") ?: "/")
            .joinToString("|")

    /**
     * The cookie store reports a domain for every cookie. A leading dot marks a cookie that was set for a whole
     * domain; without one the cookie belongs to that exact host, and it has to be written back with no Domain
     * attribute at all. `__Host-` cookies are refused otherwise.
     */
    private val sharedDomain: String? get() = attribute("Domain")?.takeIf { it.startsWith(".") }

    /** The line to give the cookie store to recreate this cookie for [url]. */
    fun settableLine(): String =
        if (sharedDomain != null) {
            line
        } else {
            line.split(';').filterNot { it.trim().startsWith("Domain=", ignoreCase = true) }.joinToString(";")
        }

    /** A cookie line that makes the store drop this cookie. Domain, path and Secure must match the original. */
    fun expiredLine(): String = buildList {
        add("$name=")
        sharedDomain?.let { add("Domain=$it") }
        add("Path=${attribute("Path") ?: "/"}")
        if (isSecure) add("Secure")
        add("Max-Age=0")
        add("Expires=Thu, 01 Jan 1970 00:00:00 GMT")
    }.joinToString("; ")
}

/**
 * Reads, writes and removes Google's cookies in one cookie store.
 */
interface GoogleCookies {
    /** Whether this device's WebView can report cookies together with their attributes. */
    fun isSupported(): Boolean

    fun capture(cookieManager: CookieManager): List<StoredCookie>

    fun restore(cookieManager: CookieManager, cookies: List<StoredCookie>)

    fun deleteAll(cookieManager: CookieManager)
}

@ContributesBinding(AppScope::class)
@SuppressLint("RequiresFeature")
class RealGoogleCookies @Inject constructor() : GoogleCookies {

    override fun isSupported(): Boolean = WebViewFeature.isFeatureSupported(WebViewFeature.GET_COOKIE_INFO)

    override fun capture(cookieManager: CookieManager): List<StoredCookie> =
        GoogleDomains.urls
            .flatMap { url -> CookieManagerCompat.getCookieInfo(cookieManager, url).map { StoredCookie(url, it) } }
            .distinctBy { it.identity }

    override fun restore(cookieManager: CookieManager, cookies: List<StoredCookie>) {
        cookies.forEach { cookieManager.setCookie(it.url, it.settableLine()) }
        cookieManager.flush()
    }

    override fun deleteAll(cookieManager: CookieManager) {
        capture(cookieManager).forEach { cookieManager.setCookie(it.url, it.expiredLine()) }
        cookieManager.flush()
    }
}

/**
 * The addresses whose cookies make up a Google session. Signing in to Google also signs the browser in to
 * YouTube and to Google's country sites, so their cookies are saved and removed together with google.com's.
 */
object GoogleDomains {
    const val ACCOUNTS_HOST = "accounts.google.com"

    private val googleHosts = listOf(
        "google.com", "www.google.com", "accounts.google.com", "myaccount.google.com", "mail.google.com", "apis.google.com",
        "ogs.google.com", "play.google.com", "drive.google.com", "docs.google.com", "calendar.google.com", "photos.google.com",
        "contacts.google.com", "meet.google.com", "chat.google.com", "maps.google.com", "news.google.com", "gemini.google.com",
        "pay.google.com", "payments.google.com", "notifications.google.com", "passwords.google.com", "one.google.com",
    )

    private val youtubeHosts = listOf("youtube.com", "www.youtube.com", "m.youtube.com", "accounts.youtube.com", "music.youtube.com")

    private val countrySites = listOf(
        "co.uk", "ie", "de", "fr", "es", "it", "nl", "be", "pt", "ch", "at", "se", "no", "dk", "fi", "pl", "cz", "gr", "ro", "hu",
        "com.au", "co.nz", "ca", "com.br", "com.mx", "com.ar", "cl", "co.in", "co.jp", "co.kr", "com.sg", "com.hk", "com.tw",
        "co.za", "com.tr", "ru", "com.ua", "co.il", "ae", "com.sa", "com.eg", "co.id", "com.my", "com.ph", "co.th", "com.vn",
    ).map { "www.google.$it" }

    val urls: List<String> = (googleHosts + youtubeHosts + countrySites).map { "https://$it/" }

    /** Names of the cookies that only exist while an account is signed in. */
    val sessionCookieNames = setOf("SID", "__Secure-1PSID", "__Secure-3PSID", "LSID", "__Host-1PLSID", "__Host-3PLSID")
}
