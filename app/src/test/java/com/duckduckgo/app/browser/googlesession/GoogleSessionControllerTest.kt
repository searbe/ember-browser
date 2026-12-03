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

import android.webkit.CookieManager
import androidx.core.net.toUri
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.duckduckgo.browsermode.api.BrowserMode
import com.duckduckgo.common.test.api.InMemorySharedPreferences
import com.duckduckgo.cookies.api.CookieManagerProvider
import com.duckduckgo.data.store.api.SharedPreferencesProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock

@RunWith(AndroidJUnit4::class)
class GoogleSessionControllerTest {

    private val preferences = InMemorySharedPreferences()
    private val provider: SharedPreferencesProvider = mock {
        on { getEncryptedSharedPreferences(any(), any()) } doReturn null
        on { getSharedPreferences(any(), any(), anyOrNull()) } doReturn preferences
    }
    private val vault = RealGoogleSessionVault(provider)
    private val sharedStore: CookieManager = mock()
    private val sandboxStore: CookieManager = mock()
    private val cookieManagers = object : CookieManagerProvider {
        override fun forMode(mode: BrowserMode): CookieManager? = sharedStore

        override fun forProfile(profileName: String): CookieManager? = if (profileName == SANDBOX) sandboxStore else null
    }
    private val cookies = FakeGoogleCookies()
    private val sessions = RealGoogleSessions(vault, cookies, cookieManagers)
    private val testee = GoogleSessionController(sessions, cookies).apply { attach(profile = null, available = true) }

    @Test
    fun whenNothingAsksForGoogleThenTheButtonIsHidden() = runTest {
        testee.onMainFrameNavigation("https://example.com/")

        assertEquals(GoogleSessionState.HIDDEN, testee.state.first())
    }

    @Test
    fun whenTheTabIsOnGooglesSignInPageThenConnectingIsOffered() = runTest {
        testee.onMainFrameNavigation("https://accounts.google.com/o/oauth2/v2/auth?client_id=x")

        assertEquals(GoogleSessionState.AVAILABLE, testee.state.first())
    }

    @Test
    fun whenAPageLoadsGooglesSignInButtonThenConnectingIsOffered() = runTest {
        testee.onMainFrameNavigation("https://shop.example.com/login")
        testee.onResourceRequested("https://accounts.google.com/gsi/client".toUri())

        assertEquals(GoogleSessionState.AVAILABLE, testee.state.first())
    }

    @Test
    fun whenAPageLoadsOtherGoogleResourcesThenNothingIsOffered() = runTest {
        testee.onMainFrameNavigation("https://shop.example.com/")
        testee.onResourceRequested("https://www.google.com/recaptcha/api.js".toUri())
        testee.onResourceRequested("https://fonts.googleapis.com/css".toUri())

        assertEquals(GoogleSessionState.HIDDEN, testee.state.first())
    }

    @Test
    fun whenTheTabMovesToAnotherSiteThenTheOfferGoesAway() = runTest {
        testee.onMainFrameNavigation("https://accounts.google.com/signin")
        testee.onMainFrameNavigation("https://example.com/")

        assertEquals(GoogleSessionState.HIDDEN, testee.state.first())
    }

    @Test
    fun whenThereIsNoSavedSessionThenConnectingRestoresNothingButMarksTheStoreConnected() = runTest {
        assertTrue(testee.connect())

        assertTrue(cookies.restored.isEmpty())
        assertEquals(GoogleSessionState.CONNECTED, testee.state.first())
    }

    @Test
    fun whenConnectedThenTheButtonStaysOnEverySite() = runTest {
        testee.connect()
        testee.onMainFrameNavigation("https://example.com/")

        assertEquals(GoogleSessionState.CONNECTED, testee.state.first())
    }

    @Test
    fun whenDisconnectingASignedInSessionThenItIsSavedAndEveryGoogleCookieIsRemoved() = runTest {
        testee.connect()
        cookies.inStore[sharedStore] = listOf(SESSION_COOKIE, OTHER_COOKIE)

        testee.disconnect(forget = false)

        assertEquals(listOf(SESSION_COOKIE, OTHER_COOKIE), vault.load())
        assertTrue(cookies.inStore[sharedStore].orEmpty().isEmpty())
        assertEquals(GoogleSessionState.HIDDEN, testee.state.first())
    }

    @Test
    fun whenASavedSessionExistsThenConnectingPutsItBack() = runTest {
        vault.save(listOf(SESSION_COOKIE))

        testee.connect()

        assertEquals(listOf(SESSION_COOKIE), cookies.inStore[sharedStore])
    }

    @Test
    fun whenTheUserSignedOutOfGoogleWhileConnectedThenTheEarlierSessionIsKept() = runTest {
        vault.save(listOf(SESSION_COOKIE))
        testee.connect()
        cookies.inStore[sharedStore] = listOf(OTHER_COOKIE)

        testee.disconnect(forget = false)

        assertEquals(listOf(SESSION_COOKIE), vault.load())
        assertTrue(cookies.inStore[sharedStore].orEmpty().isEmpty())
    }

    @Test
    fun whenDisconnectingAndForgettingThenNoSessionIsSaved() = runTest {
        testee.connect()
        cookies.inStore[sharedStore] = listOf(SESSION_COOKIE)

        testee.disconnect(forget = true)

        assertFalse(vault.hasSession())
        assertTrue(cookies.inStore[sharedStore].orEmpty().isEmpty())
    }

    @Test
    fun whenTheTabIsSandboxedThenOnlyTheSandboxsStoreIsConnected() = runTest {
        vault.save(listOf(SESSION_COOKIE))
        val sandboxed = GoogleSessionController(sessions, cookies).apply { attach(profile = SANDBOX, available = true) }

        sandboxed.connect()

        assertEquals(listOf(SESSION_COOKIE), cookies.inStore[sandboxStore])
        assertTrue(cookies.inStore[sharedStore].orEmpty().isEmpty())
        assertEquals(GoogleSessionState.CONNECTED, sandboxed.state.first())
        assertEquals(GoogleSessionState.HIDDEN, testee.state.first())
    }

    @Test
    fun whenTheTabsStoreCannotBeReachedThenConnectingFails() = runTest {
        val gone = GoogleSessionController(sessions, cookies).apply { attach(profile = "sandbox-gone", available = true) }

        assertFalse(gone.connect())
        assertEquals(GoogleSessionState.HIDDEN, gone.state.first())
    }

    @Test
    fun whenNotAvailableForTheTabThenNothingIsEverOffered() = runTest {
        val fireTab = GoogleSessionController(sessions, cookies).apply { attach(profile = null, available = false) }
        vault.setConnected(GoogleSessionVault.DEFAULT_STORE, true)
        fireTab.onMainFrameNavigation("https://accounts.google.com/signin")

        assertEquals(GoogleSessionState.HIDDEN, fireTab.state.first())
    }

    @Test
    fun whenCookieReadingIsUnsupportedThenNothingIsOffered() = runTest {
        cookies.supported = false
        val unsupported = GoogleSessionController(sessions, cookies).apply { attach(profile = null, available = true) }
        unsupported.onMainFrameNavigation("https://accounts.google.com/signin")

        assertEquals(GoogleSessionState.HIDDEN, unsupported.state.first())
    }

    @Test
    fun whenAConnectedTabInAnotherStoreIsShownThenTheSessionMovesThereWithItsLatestCookies() = runTest {
        vault.save(listOf(SESSION_COOKIE))
        val sandboxed = GoogleSessionController(sessions, cookies).apply { attach(profile = SANDBOX, available = true) }
        testee.connect()
        sandboxed.connect()
        cookies.inStore[sandboxStore] = listOf(ROTATED_COOKIE)

        testee.onTabShown()

        assertEquals(listOf(ROTATED_COOKIE), vault.load())
        assertEquals(listOf(ROTATED_COOKIE), cookies.inStore[sharedStore])
        assertTrue(cookies.inStore[sandboxStore].orEmpty().isEmpty())
        assertEquals(GoogleSessionState.CONNECTED, sandboxed.state.first())
        assertEquals(GoogleSessionState.CONNECTED, testee.state.first())
    }

    @Test
    fun whenATabThatIsNotConnectedIsShownThenTheSessionStaysWhereItIs() = runTest {
        vault.save(listOf(SESSION_COOKIE))
        val sandboxed = GoogleSessionController(sessions, cookies).apply { attach(profile = SANDBOX, available = true) }
        sandboxed.connect()

        testee.onTabShown()

        assertEquals(listOf(SESSION_COOKIE), cookies.inStore[sandboxStore])
        assertTrue(cookies.inStore[sharedStore].orEmpty().isEmpty())
    }

    @Test
    fun whenConnectingASecondStoreThenTheFirstGivesUpItsCookies() = runTest {
        val sandboxed = GoogleSessionController(sessions, cookies).apply { attach(profile = SANDBOX, available = true) }
        testee.connect()
        cookies.inStore[sharedStore] = listOf(SESSION_COOKIE)

        sandboxed.connect()

        assertEquals(listOf(SESSION_COOKIE), cookies.inStore[sandboxStore])
        assertTrue(cookies.inStore[sharedStore].orEmpty().isEmpty())
    }

    @Test
    fun whenAConnectedStoreIsAboutToBeClearedThenTheSessionIsSavedAndTheStoreDisconnected() = runTest {
        testee.connect()
        cookies.inStore[sharedStore] = listOf(ROTATED_COOKIE)

        sessions.beforeStoreCleared(GoogleSessionVault.DEFAULT_STORE)

        assertEquals(listOf(ROTATED_COOKIE), vault.load())
        assertTrue(cookies.inStore[sharedStore].orEmpty().isEmpty())
        assertEquals(GoogleSessionState.HIDDEN, testee.state.first())
    }

    @Test
    fun whenAStoreThatIsNotConnectedIsClearedThenItsGoogleCookiesAreNotSaved() = runTest {
        cookies.inStore[sharedStore] = listOf(SESSION_COOKIE)

        sessions.beforeStoreCleared(GoogleSessionVault.DEFAULT_STORE)

        assertFalse(vault.hasSession())
        assertEquals(listOf(SESSION_COOKIE), cookies.inStore[sharedStore])
    }

    @Test
    fun whenTheAppGoesToTheBackgroundThenTheSessionIsSavedAndStaysConnected() = runTest {
        testee.connect()
        cookies.inStore[sharedStore] = listOf(ROTATED_COOKIE)

        sessions.onStop(mock())

        assertEquals(listOf(ROTATED_COOKIE), vault.load())
        assertEquals(listOf(ROTATED_COOKIE), cookies.inStore[sharedStore])
        assertEquals(GoogleSessionState.CONNECTED, testee.state.first())
    }

    @Test
    fun whenForgettingFromAStoreThatDoesNotHoldTheSessionThenItIsRemovedEverywhere() = runTest {
        val sandboxed = GoogleSessionController(sessions, cookies).apply { attach(profile = SANDBOX, available = true) }
        testee.connect()
        sandboxed.connect()
        cookies.inStore[sandboxStore] = listOf(SESSION_COOKIE)

        testee.disconnect(forget = true)

        assertFalse(vault.hasSession())
        assertTrue(cookies.inStore[sandboxStore].orEmpty().isEmpty())
        assertEquals(GoogleSessionState.HIDDEN, sandboxed.state.first())
    }

    private class FakeGoogleCookies : GoogleCookies {
        var supported = true
        val inStore = mutableMapOf<CookieManager, List<StoredCookie>>()
        val restored = mutableListOf<StoredCookie>()

        override fun isSupported() = supported
        override fun capture(cookieManager: CookieManager): List<StoredCookie> = inStore[cookieManager].orEmpty()
        override fun restore(cookieManager: CookieManager, cookies: List<StoredCookie>) {
            restored += cookies
            inStore[cookieManager] = inStore[cookieManager].orEmpty().filter { old -> cookies.none { it.identity == old.identity } } + cookies
        }

        override fun deleteAll(cookieManager: CookieManager) {
            inStore[cookieManager] = emptyList()
        }
    }

    private companion object {
        const val SANDBOX = "sandbox-a"
        val SESSION_COOKIE = StoredCookie("https://accounts.google.com/", "SID=abc; Domain=.google.com; Path=/; Secure; HttpOnly")
        val ROTATED_COOKIE = StoredCookie("https://accounts.google.com/", "SID=def; Domain=.google.com; Path=/; Secure; HttpOnly")
        val OTHER_COOKIE = StoredCookie("https://www.google.com/", "NID=xyz; Domain=.google.com; Path=/; Secure; HttpOnly")
    }
}
