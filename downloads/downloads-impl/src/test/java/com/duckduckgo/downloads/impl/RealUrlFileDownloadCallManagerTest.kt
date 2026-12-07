/*
 * Copyright (c) 2022 DuckDuckGo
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

package com.duckduckgo.downloads.impl

import okhttp3.ResponseBody
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyNoInteractions
import org.mockito.kotlin.verifyNoMoreInteractions
import retrofit2.Call

class RealUrlFileDownloadCallManagerTest {

    private val call: Call<ResponseBody> = mock()

    @Test
    fun whenRemovingNotAddedDownloadIdThenNoop() {
        RealUrlFileDownloadCallManager().remove(0L)

        verifyNoInteractions(call)
    }

    @Test
    fun whenRemovingAddedDownloadIdThenCancelDownloadAndRemove() {
        val downloadManager = RealUrlFileDownloadCallManager()
        downloadManager.add(0L, call)

        downloadManager.remove(0L)

        verify(call).cancel()

        downloadManager.remove(0L)
        verifyNoMoreInteractions(call)
    }

    @Test
    fun whenAddingDownloadIdTwiceThenOnlyLatestCallIsReplaced() {
        val secondCall: Call<ResponseBody> = mock()

        val downloadManager = RealUrlFileDownloadCallManager()
        downloadManager.add(0L, call)
        downloadManager.add(0L, secondCall)

        downloadManager.remove(0L)

        verifyNoInteractions(call)
        verify(secondCall).cancel()

        downloadManager.remove(0L)
        verifyNoInteractions(call)
        verifyNoMoreInteractions(secondCall)
    }

    @Test
    fun whenAnIdIsClaimedThenNobodyElseCanClaimItUntilItIsFinished() {
        val downloadManager = RealUrlFileDownloadCallManager()

        assertTrue(downloadManager.tryClaim(0L))
        assertFalse(downloadManager.tryClaim(0L))
        assertTrue(downloadManager.isActive(0L))

        downloadManager.finish(0L)

        assertFalse(downloadManager.isActive(0L))
        assertTrue(downloadManager.tryClaim(0L))
    }

    @Test
    fun whenATransferIsRemovedThenTheCancelCanBeConsumedOnce() {
        val downloadManager = RealUrlFileDownloadCallManager()
        downloadManager.tryClaim(0L)
        downloadManager.add(0L, call)

        downloadManager.remove(0L)

        verify(call).cancel()
        assertTrue(downloadManager.consumeCancelRequest(0L))
        assertFalse(downloadManager.consumeCancelRequest(0L))
    }

    @Test
    fun whenAnIdIsClaimedAgainThenRequestsAimedAtItsPreviousTransferAreDropped() {
        val downloadManager = RealUrlFileDownloadCallManager()
        downloadManager.tryClaim(0L)
        downloadManager.add(0L, call)
        downloadManager.pause(0L)
        downloadManager.remove(0L)
        downloadManager.finish(0L)

        downloadManager.tryClaim(0L)

        assertFalse(downloadManager.consumePauseRequest(0L))
        assertFalse(downloadManager.consumeCancelRequest(0L))
    }

    @Test
    fun whenPausingAnActiveDownloadThenCallCancelledAndPauseCanBeConsumedOnce() {
        val downloadManager = RealUrlFileDownloadCallManager()
        downloadManager.add(0L, call)

        assertTrue(downloadManager.pause(0L))

        verify(call).cancel()
        assertTrue(downloadManager.consumePauseRequest(0L))
        assertFalse(downloadManager.consumePauseRequest(0L))
    }

    @Test
    fun whenPausingADownloadThatIsNotActiveThenNothingHappens() {
        val downloadManager = RealUrlFileDownloadCallManager()

        assertFalse(downloadManager.pause(0L))
        assertFalse(downloadManager.consumePauseRequest(0L))
    }

    @Test
    fun whenDownloadFinishesThenItIsNoLongerActiveAndCallIsNotCancelled() {
        val downloadManager = RealUrlFileDownloadCallManager()
        downloadManager.add(0L, call)
        assertTrue(downloadManager.isActive(0L))

        downloadManager.finish(0L)

        assertFalse(downloadManager.isActive(0L))
        verifyNoInteractions(call)
    }
}
