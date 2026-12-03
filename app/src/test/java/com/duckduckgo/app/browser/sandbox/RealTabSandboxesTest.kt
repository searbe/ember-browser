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

package com.duckduckgo.app.browser.sandbox

import android.webkit.WebView
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.duckduckgo.app.browser.googlesession.GoogleSessions
import com.duckduckgo.common.test.api.InMemorySharedPreferences
import com.duckduckgo.data.store.api.SharedPreferencesProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.any
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.inOrder
import org.mockito.kotlin.mock

@RunWith(AndroidJUnit4::class)
class RealTabSandboxesTest {

    private val preferences = InMemorySharedPreferences()
    private val provider: SharedPreferencesProvider = mock {
        on { getSharedPreferences(any(), any(), any()) } doReturn preferences
    }
    private val profiles = FakeProfiles()
    private val googleSessions: GoogleSessions = mock()
    private val testee = RealTabSandboxes(provider, profiles, googleSessions)

    @Test
    fun whenTabNeverEnteredThenItHasNoSandbox() {
        assertNull(testee.sandboxOf("tab"))
    }

    @Test
    fun whenTabEntersThenItGetsItsOwnSandbox() {
        val a = testee.enter("a")
        val b = testee.enter("b")

        assertEquals(a, testee.sandboxOf("a"))
        assertNotEquals(a, b)
    }

    @Test
    fun whenTabEntersAgainThenItGetsAFreshSandbox() {
        val first = testee.enter("a")
        testee.leave("a")
        val second = testee.enter("a")

        assertNotEquals(first, second)
    }

    @Test
    fun whenTabIsSandboxedThenANewInstanceStillKnows() {
        val sandbox = testee.enter("a")

        assertEquals(sandbox, RealTabSandboxes(provider, profiles, googleSessions).sandboxOf("a"))
    }

    @Test
    fun whenTabLeavesThenCleanUpRemovesItsSandbox() {
        val sandbox = testee.enter("a")
        profiles.existing += sandbox

        testee.leave("a")
        testee.cleanUp()

        assertEquals(listOf(sandbox), profiles.removed)
    }

    @Test
    fun whenASandboxIsRemovedThenAGoogleSessionInItIsSavedFirst() {
        val sandbox = testee.enter("a")
        profiles.existing += sandbox
        testee.leave("a")

        testee.cleanUp()

        val order = inOrder(googleSessions, profiles.calls)
        order.verify(googleSessions).beforeStoreCleared(sandbox)
        order.verify(profiles.calls).deleteOrWipe(sandbox)
    }

    @Test
    fun whenTabIsStillSandboxedThenCleanUpKeepsItsSandboxAndOtherProfiles() {
        val sandbox = testee.enter("a")
        profiles.existing += listOf(sandbox, "Default", "Fire")

        testee.cleanUp()

        assertTrue(profiles.removed.isEmpty())
    }

    @Test
    fun whenASandboxedTabOpensAChildThenTheChildSharesItsSandbox() {
        val sandbox = testee.enter("opener")

        testee.expectChildOf("opener")
        testee.adoptExpectedChild("child")

        assertEquals(sandbox, testee.sandboxOf("child"))
    }

    @Test
    fun whenChildSharesSandboxThenItIsRemovedOnlyAfterBothTabsLeave() {
        val sandbox = testee.enter("opener")
        profiles.existing += sandbox
        testee.expectChildOf("opener")
        testee.adoptExpectedChild("child")

        testee.leave("opener")
        testee.cleanUp()
        assertTrue(profiles.removed.isEmpty())

        testee.leave("child")
        testee.cleanUp()
        assertEquals(listOf(sandbox), profiles.removed)
    }

    @Test
    fun whenAnUnsandboxedTabOpensAChildThenTheChildIsNotSandboxed() {
        testee.expectChildOf("opener")
        testee.adoptExpectedChild("child")

        assertNull(testee.sandboxOf("child"))
    }

    @Test
    fun whenAnExpectedChildWasAdoptedThenTheNextTabIsNotAdopted() {
        testee.enter("opener")
        testee.expectChildOf("opener")
        testee.adoptExpectedChild("child")
        testee.adoptExpectedChild("unrelated")

        assertNull(testee.sandboxOf("unrelated"))
    }

    @Test
    fun whenAllTabsLeaveExceptKeptThenOnlyKeptStaySandboxed() {
        testee.enter("a")
        val kept = testee.enter("kept")

        testee.leaveAllExcept(setOf("kept"))

        assertNull(testee.sandboxOf("a"))
        assertEquals(kept, testee.sandboxOf("kept"))
    }

    @Test
    fun whenProfilesAreNotSupportedThenBindFailsAndCleanUpDoesNothing() {
        profiles.supported = false
        profiles.existing += "sandbox-orphan"

        assertTrue(testee.bind(mock<WebView>(), "sandbox-x").isFailure)
        testee.cleanUp()

        assertTrue(profiles.removed.isEmpty())
    }

    private class FakeProfiles : SandboxProfiles {
        var supported = true
        val existing = mutableListOf<String>()
        val removed = mutableListOf<String>()
        val calls: SandboxProfiles = mock()

        override fun isSupported() = supported
        override fun names(): List<String> = existing
        override fun bind(webView: WebView, profileName: String) = Unit
        override fun deleteOrWipe(profileName: String) {
            removed += profileName
            calls.deleteOrWipe(profileName)
        }
    }
}
