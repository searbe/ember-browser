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

package com.duckduckgo.downloads.impl

import com.duckduckgo.common.utils.CurrentTimeProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class RealDownloadProgressTrackerTest {

    private val time = FakeTime()
    private val testee = RealDownloadProgressTracker(time)

    @Test
    fun whenFirstUpdateThenBytesReportedAndSpeedUnknown() {
        testee.update(1L, bytesDownloaded = 100, totalBytes = 1000)

        val progress = testee.progress.value.getValue(1L)
        assertEquals(DownloadProgress(bytesDownloaded = 100, totalBytes = 1000, bytesPerSecond = 0), progress)
        assertNull(progress.secondsLeft)
    }

    @Test
    fun whenASecondPassesThenSpeedAndTimeLeftMeasured() {
        testee.update(1L, bytesDownloaded = 0, totalBytes = 10_000)
        time.now += 2_000
        testee.update(1L, bytesDownloaded = 4_000, totalBytes = 10_000)

        val progress = testee.progress.value.getValue(1L)
        assertEquals(2_000L, progress.bytesPerSecond)
        assertEquals(3L, progress.secondsLeft)
    }

    @Test
    fun whenUpdatesArriveFasterThanTheSampleIntervalThenBytesUpdateAndSpeedHolds() {
        testee.update(1L, bytesDownloaded = 0, totalBytes = 10_000)
        time.now += 1_000
        testee.update(1L, bytesDownloaded = 1_000, totalBytes = 10_000)
        time.now += 100
        testee.update(1L, bytesDownloaded = 9_000, totalBytes = 10_000)

        val progress = testee.progress.value.getValue(1L)
        assertEquals(9_000L, progress.bytesDownloaded)
        assertEquals(1_000L, progress.bytesPerSecond)
    }

    @Test
    fun whenResumedPartWayThenSpeedCountsOnlyNewBytes() {
        testee.update(1L, bytesDownloaded = 500_000, totalBytes = 1_000_000)
        time.now += 1_000
        testee.update(1L, bytesDownloaded = 501_000, totalBytes = 1_000_000)

        assertEquals(1_000L, testee.progress.value.getValue(1L).bytesPerSecond)
    }

    @Test
    fun whenSizeUnknownThenNoTimeLeft() {
        testee.update(1L, bytesDownloaded = 0, totalBytes = 0)
        time.now += 1_000
        testee.update(1L, bytesDownloaded = 1_000, totalBytes = 0)

        assertNull(testee.progress.value.getValue(1L).secondsLeft)
    }

    @Test
    fun whenClearedThenDownloadNoLongerReported() {
        testee.update(1L, bytesDownloaded = 100, totalBytes = 1000)
        testee.update(2L, bytesDownloaded = 100, totalBytes = 1000)

        testee.clear(1L)

        assertTrue(1L !in testee.progress.value)
        assertTrue(2L in testee.progress.value)
    }

    private class FakeTime(var now: Long = 10_000) : CurrentTimeProvider {
        override fun elapsedRealtime(): Long = now
        override fun currentTimeMillis(): Long = now
        override fun localDateTimeNow(): LocalDateTime = LocalDateTime.MIN
    }
}
