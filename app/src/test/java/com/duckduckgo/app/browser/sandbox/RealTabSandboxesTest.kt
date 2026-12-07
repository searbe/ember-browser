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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.any
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.inOrder
import org.mockito.kotlin.mock

@RunWith(AndroidJUnit4::class)
class RealTabSandboxesTest {

    private val preferences = mutableMapOf<String, InMemorySharedPreferences>()
    private val provider: SharedPreferencesProvider = mock {
        on { getSharedPreferences(any(), any(), any()) } doAnswer { preferences.getOrPut(it.getArgument(0)) { InMemorySharedPreferences() } }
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
        val a = testee.assign("a")
        val b = testee.assign("b")

        assertEquals(a, testee.sandboxOf("a"))
        assertNotEquals(a, b)
    }

    @Test
    fun whenTabEntersAgainThenItGetsAFreshSandbox() {
        val first = testee.assign("a")
        testee.leave("a")
        val second = testee.assign("a")

        assertNotEquals(first, second)
    }

    @Test
    fun whenTabIsSandboxedThenANewInstanceStillKnows() {
        val sandbox = testee.assign("a")!!

        assertEquals(sandbox, RealTabSandboxes(provider, profiles, googleSessions).sandboxOf("a"))
    }

    @Test
    fun whenTabLeavesThenCleanUpRemovesItsSandbox() {
        val sandbox = testee.assign("a")!!
        profiles.existing += sandbox

        testee.leave("a")
        testee.cleanUp()

        assertEquals(listOf(sandbox), profiles.removed)
    }

    @Test
    fun whenASandboxIsRemovedThenAGoogleSessionInItIsSavedFirst() {
        val sandbox = testee.assign("a")!!
        profiles.existing += sandbox
        testee.leave("a")

        testee.cleanUp()

        val order = inOrder(googleSessions, profiles.calls)
        order.verify(googleSessions).beforeStoreCleared(sandbox)
        order.verify(profiles.calls).deleteOrWipe(sandbox)
    }

    @Test
    fun whenTabIsStillSandboxedThenCleanUpKeepsItsSandboxAndOtherProfiles() {
        val sandbox = testee.assign("a")!!
        profiles.existing += listOf(sandbox, "Default", "Fire")

        testee.cleanUp()

        assertTrue(profiles.removed.isEmpty())
    }

    @Test
    fun whenASandboxedTabOpensAChildThenTheChildSharesItsSandbox() {
        val sandbox = testee.assign("opener")!!

        testee.expectChildOf("opener")
        testee.adoptExpectedChild("child")

        assertEquals(sandbox, testee.sandboxOf("child"))
    }

    @Test
    fun whenChildSharesSandboxThenItIsRemovedOnlyAfterBothTabsLeave() {
        val sandbox = testee.assign("opener")!!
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
        testee.assign("opener")
        testee.expectChildOf("opener")
        testee.adoptExpectedChild("child")
        testee.adoptExpectedChild("unrelated")

        assertNull(testee.sandboxOf("unrelated"))
    }

    @Test
    fun whenAllTabsLeaveExceptKeptThenOnlyKeptStaySandboxed() {
        testee.assign("a")
        val kept = testee.assign("kept")

        testee.leaveAllExcept(setOf("kept"))

        assertNull(testee.sandboxOf("a"))
        assertEquals(kept, testee.sandboxOf("kept"))
    }

    @Test
    fun whenATabIsAssignedTwiceThenItKeepsItsStorage() {
        assertEquals(testee.assign("a"), testee.assign("a"))
    }

    @Test
    fun whenATabIsSharedThenItsOwnStorageBecomesTheSandbox() {
        val own = testee.assign("a")

        val sandbox = testee.share("a", "Work")

        assertEquals(SharedSandbox(own!!, "Work"), sandbox)
        assertEquals(sandbox, testee.sharedSandboxOf("a"))
        assertEquals(listOf(sandbox), testee.sharedSandboxes())
    }

    @Test
    fun whenATabJoinsASandboxThenItUsesTheSandboxsStorage() {
        val sandbox = testee.share("a", "Work")!!
        testee.assign("b")

        testee.join("b", sandbox)

        assertEquals(sandbox.profile, testee.sandboxOf("b"))
        assertEquals(sandbox, testee.sharedSandboxOf("b"))
    }

    @Test
    fun whenATabInASandboxOpensATabThenTheNewTabJoinsIt() {
        val sandbox = testee.share("a", "Work")!!

        testee.inherit(newTabId = "b", sourceTabId = "a")

        assertEquals(sandbox.profile, testee.assign("b"))
    }

    @Test
    fun whenATabWithItsOwnStorageOpensATabThenTheNewTabGetsItsOwn() {
        val own = testee.assign("a")

        testee.inherit(newTabId = "b", sourceTabId = "a")

        assertNotEquals(own, testee.assign("b"))
        assertNull(testee.sharedSandboxOf("b"))
    }

    @Test
    fun whenASandboxIsChosenForTheNextTabThenOnlyThatTabJoinsIt() {
        val sandbox = testee.share("a", "Work")!!

        testee.openNextTabIn(sandbox)
        testee.claimChosenSandbox("b")
        testee.claimChosenSandbox("c")

        assertEquals(sandbox.profile, testee.sandboxOf("b"))
        assertNull(testee.sandboxOf("c"))
    }

    @Test
    fun whenEveryTabOfASandboxClosesThenItsDataIsKept() {
        val sandbox = testee.share("a", "Work")!!
        profiles.existing += sandbox.profile

        testee.leave("a")
        testee.cleanUp()

        assertTrue(profiles.removed.isEmpty())
        assertEquals(listOf(sandbox), testee.sharedSandboxes())
    }

    @Test
    fun whenATabIsRemovedFromASandboxThenItGetsNewStorageAndTheSandboxStays() {
        val sandbox = testee.share("a", "Work")!!

        testee.makePrivate("a")

        assertNotEquals(sandbox.profile, testee.sandboxOf("a"))
        assertNull(testee.sharedSandboxOf("a"))
        assertEquals(listOf(sandbox), testee.sharedSandboxes())
    }

    @Test
    fun whenASandboxIsDeletedThenItsDataGoesAndItsTabsGetNewStorage() {
        val sandbox = testee.share("a", "Work")!!
        profiles.existing += sandbox.profile

        testee.deleteSharedSandbox(sandbox)
        testee.cleanUp()

        assertEquals(listOf(sandbox.profile), profiles.removed)
        assertTrue(testee.sharedSandboxes().isEmpty())
        assertNotEquals(sandbox.profile, testee.assign("a"))
    }

    @Test
    fun whenAllTabsLeaveThenOnlySandboxesWithAKeptTabStay() {
        val kept = testee.share("kept", "Pinned")!!
        testee.share("a", "Other")

        testee.leaveAllExcept(setOf("kept"))

        assertEquals(listOf(kept), testee.sharedSandboxes())
    }

    @Test
    fun whenSandboxesAreMadeThenTheyAreListedOldestFirst() {
        testee.share("a", "Zebra")
        testee.share("b", "Apple")

        assertEquals(listOf("Zebra", "Apple"), testee.sharedSandboxes().map { it.name })
    }

    @Test
    fun whenASiteIsFireproofedThenItGetsASandboxNamedAfterIt() {
        testee.syncSiteSandboxes(setOf("example.com"))

        assertEquals("example.com", testee.siteSandboxOf("example.com")?.name)
        assertEquals(listOf("example.com"), testee.sharedSandboxes().map { it.name })
    }

    @Test
    fun whenASiteIsFireproofedFromTheTabShowingItThenTheTabsStorageBecomesItsSandbox() {
        val own = testee.assign("a")
        testee.syncSiteSandboxes(setOf("example.com"))

        testee.adoptTabForSite("a", "example.com")

        assertEquals(own, testee.siteSandboxOf("example.com")?.profile)
        assertEquals(1, testee.sharedSandboxes().size)
    }

    @Test
    fun whenASiteIsNoLongerFireproofedThenItsSandboxGoesButItsTabsKeepTheirStorage() {
        testee.adoptTabForSite("a", "example.com")
        val profile = testee.sandboxOf("a")
        profiles.existing += profile!!

        testee.syncSiteSandboxes(emptySet())
        testee.cleanUp()

        assertNull(testee.siteSandboxOf("example.com"))
        assertTrue(testee.sharedSandboxes().isEmpty())
        assertEquals(profile, testee.sandboxOf("a"))
        assertTrue(profiles.removed.isEmpty())
    }

    @Test
    fun whenAllTabsLeaveThenSiteSandboxesStay() {
        testee.syncSiteSandboxes(setOf("example.com"))
        testee.share("a", "Other")

        testee.leaveAllExcept(emptySet())

        assertEquals(listOf("example.com"), testee.sharedSandboxes().map { it.name })
    }

    @Test
    fun whenASiteIsFireproofedInsideAUserSandboxThenThatSandboxKeepsItsName() {
        val work = testee.share("a", "Work")!!

        testee.adoptTabForSite("a", "example.com")

        assertEquals(work, testee.siteSandboxOf("example.com"))
    }

    @Test
    fun whenASandboxIsNamedAfterASiteThenTheFirstFreeNumberIsUsed() {
        assertEquals("Amazon 1", testee.nextNameFor("https://www.amazon.co.uk/basket"))
        testee.share("a", "Amazon 1")
        testee.share("b", "Amazon 3")

        assertEquals("Amazon 2", testee.nextNameFor("https://smile.amazon.co.uk/"))
        assertEquals("Sandbox 1", testee.nextNameFor(null))
    }

    @Test
    fun whenASandboxIsRenamedThenItKeepsItsPlaceAndData() {
        val first = testee.share("a", "Amazon 1")!!
        testee.share("b", "Other 1")

        testee.rename(first, "Shopping")

        assertEquals(listOf("Shopping", "Other 1"), testee.sharedSandboxes().map { it.name })
        assertEquals(first.profile, testee.sharedSandboxOf("a")?.profile)
    }

    @Test
    fun whenASiteSandboxIsRenamedThenItKeepsTheSitesName() {
        testee.syncSiteSandboxes(setOf("example.com"))

        testee.rename(testee.siteSandboxOf("example.com")!!, "Mine")

        assertEquals("example.com", testee.siteSandboxOf("example.com")?.name)
        assertTrue(testee.siteSandboxOf("example.com")!!.fireproofed)
    }

    @Test
    fun whenSandboxesChangeThenTheChangeCounterMoves() {
        val before = testee.changes.value

        testee.share("a", "Work")

        assertNotEquals(before, testee.changes.value)
    }

    @Test
    fun whenTwoSandboxesChangePlacesThenTheyAreListedInTheNewOrder() {
        val first = testee.share("a", "First")!!
        val second = testee.share("b", "Second")!!

        testee.swapOrder(first, second)

        assertEquals(listOf("Second", "First"), testee.sharedSandboxes().map { it.name })
    }

    @Test
    fun whenASandboxIsCollapsedThenItStaysCollapsedUntilExpandedOrDeleted() {
        val sandbox = testee.share("a", "Work")!!

        testee.setCollapsed(sandbox, true)
        assertTrue(testee.isCollapsed(sandbox))

        testee.deleteSharedSandbox(sandbox)
        assertFalse(testee.isCollapsed(sandbox))
    }

    @Test
    fun whenANumericAddressNamesASandboxThenTheWholeAddressIsUsed() {
        assertEquals("10.0.2.2 1", testee.nextNameFor("http://10.0.2.2:8767/"))
    }

    @Test
    fun whenATabHasGoneMissingTwiceThenItsStorageIsDeleted() {
        val closed = testee.assign("closed")!!
        testee.assign("open")
        profiles.existing += closed

        testee.forgetClosedTabs(setOf("open"))
        assertEquals(closed, testee.sandboxOf("closed"))

        testee.forgetClosedTabs(setOf("open"))
        testee.cleanUp()

        assertNull(testee.sandboxOf("closed"))
        assertEquals(listOf(closed), profiles.removed)
    }

    @Test
    fun whenATabIsMissingOnceBecauseItIsStillBeingCreatedThenItKeepsItsStorage() {
        val sandbox = testee.share("a", "Work")!!
        testee.inherit(newTabId = "new", sourceTabId = "a")

        testee.forgetClosedTabs(setOf("a"))
        testee.forgetClosedTabs(setOf("a", "new"))
        testee.forgetClosedTabs(setOf("a", "new"))

        assertEquals(sandbox.profile, testee.sandboxOf("new"))
    }

    @Test
    fun whenClosedTabsAreForgottenThenSharedSandboxesStay() {
        val sandbox = testee.share("a", "Work")!!

        testee.forgetClosedTabs(emptySet())
        testee.forgetClosedTabs(emptySet())

        assertEquals(listOf(sandbox), testee.sharedSandboxes())
    }

    @Test
    fun whenASandboxIsPutOnTheVpnThenItStaysOnItUntilTakenOffOrDeleted() {
        val sandbox = testee.share("a", "Work")!!
        assertFalse(testee.usesVpn(sandbox))

        testee.setUsesVpn(sandbox, true)
        assertTrue(testee.usesVpn(sandbox))

        testee.deleteSharedSandbox(sandbox)
        assertFalse(testee.usesVpn(sandbox))
    }

    @Test
    fun whenACustomTabClosesThenItsStorageIsDeleted() {
        val storage = testee.assign("CustomTab-1")!!
        profiles.existing += storage

        testee.leave("CustomTab-1")
        testee.cleanUp()

        assertEquals(listOf(storage), profiles.removed)
    }

    @Test
    fun whenClosedTabsAreForgottenThenAnOpenCustomTabKeepsItsStorage() {
        val storage = testee.assign("CustomTab-1")

        testee.forgetClosedTabs(emptySet())
        testee.forgetClosedTabs(emptySet())

        assertEquals(storage, testee.sandboxOf("CustomTab-1"))
    }

    @Test
    fun whenTheAppStartsThenCustomTabsLeftFromBeforeAreForgotten() {
        val storage = testee.assign("CustomTab-1")!!
        testee.assign("tab")
        profiles.existing += storage

        val restarted = RealTabSandboxes(provider, profiles, googleSessions)
        restarted.cleanUp()

        assertNull(restarted.sandboxOf("CustomTab-1"))
        assertEquals(listOf(storage), profiles.removed)
        assertTrue(restarted.sandboxOf("tab") != null)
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
