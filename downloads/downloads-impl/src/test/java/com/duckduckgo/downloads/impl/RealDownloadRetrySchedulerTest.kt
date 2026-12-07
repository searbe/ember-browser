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

import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequest
import androidx.work.WorkManager
import com.duckduckgo.common.utils.CurrentTimeProvider
import com.duckduckgo.downloads.api.DownloadsRepository
import com.duckduckgo.downloads.api.model.DownloadItem
import com.duckduckgo.downloads.store.DownloadStatus
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.kotlin.any
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import java.io.File
import java.time.LocalDateTime

class RealDownloadRetrySchedulerTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val workManager: WorkManager = mock()
    private val downloadsRepository: DownloadsRepository = mock()
    private val time = FakeTime()
    private val testee = RealDownloadRetryScheduler(workManager, downloadsRepository, time)

    private lateinit var file: File

    // Stands in for the row: what the scheduler writes is what it is handed at the next failure.
    private lateinit var row: DownloadItem

    @Before
    fun before() = runTest {
        file = temporaryFolder.newFile("file.bin")
        row = DownloadItem(
            downloadId = ID,
            downloadStatus = DownloadStatus.STARTED,
            fileName = file.name,
            contentLength = 0,
            createdAt = "2026-01-01T00:00:00",
            filePath = file.path,
            url = "https://example.com/file.bin",
            browserMode = "FIRE",
        )
        whenever(downloadsRepository.updateRetryState(eq(ID), any(), any(), any())).then {
            row = row.copy(retryCount = it.getArgument(1), firstFailureAt = it.getArgument(2), retryHighWaterBytes = it.getArgument(3))
            Unit
        }
    }

    @Test
    fun whenFailuresRepeatThenDelaysDoubleUntilTheySettleAtFourMinutes() = runTest {
        val delays = (1..9).map { (testee.onFailure(row) as RetryDecision.Scheduled).delaySeconds }

        assertEquals(listOf(5L, 10L, 20L, 40L, 80L, 160L, 240L, 240L, 240L), delays)
    }

    @Test
    fun whenFailureHappensThenADelayedAutoRetryIsEnqueuedUnderTheDownloadsOwnNameAndModeTag() = runTest {
        testee.onFailure(row)
        testee.onFailure(row)

        val requests = argumentCaptor<OneTimeWorkRequest>().apply {
            verify(workManager, times(2))
                .enqueueUniqueWork(eq(RealDownloadRetryScheduler.resumeWorkName(ID)), eq(ExistingWorkPolicy.REPLACE), capture())
        }.allValues
        assertEquals(listOf(5_000L, 10_000L), requests.map { it.workSpec.initialDelay })
        val input = requests.first().workSpec.input
        assertEquals(ID, input.getLong(DOWNLOAD_ID, 0))
        assertTrue(input.getBoolean(IS_RESUME, false))
        assertTrue(input.getBoolean(IS_AUTO_RETRY, false))
        assertTrue(RealDownloadRetryScheduler.downloadWorkTag("FIRE") in requests.first().tags)
    }

    @Test
    fun whenFailureHappensThenCountFirstFailureTimeAndBytesOnDiskAreStoredOnTheRow() = runTest {
        file.writeBytes(ByteArray(300))

        testee.onFailure(row)
        time.now += 1_000
        testee.onFailure(row)

        assertEquals(2, row.retryCount)
        assertEquals(FakeTime.START, row.firstFailureAt)
        assertEquals(300L, row.retryHighWaterBytes)
    }

    @Test
    fun whenNothingNewArrivesForTwoHoursThenItGivesUpAndForgetsTheFailures() = runTest {
        testee.onFailure(row)
        time.now += RealDownloadRetryScheduler.GIVE_UP_AFTER_MILLIS - 1
        assertTrue(testee.onFailure(row) is RetryDecision.Scheduled)

        time.now += 1

        assertEquals(RetryDecision.GaveUp, testee.onFailure(row))
        assertEquals(0, row.retryCount)
        assertEquals(0L, row.firstFailureAt)
        verify(workManager, times(2)).enqueueUniqueWork(any(), any(), any<OneTimeWorkRequest>())
    }

    @Test
    fun whenTheProcessRestartsBetweenAttemptsThenTheLimitStillCountsFromTheFirstFailure() = runTest {
        testee.onFailure(row)
        time.now += RealDownloadRetryScheduler.GIVE_UP_AFTER_MILLIS

        val afterRestart = RealDownloadRetryScheduler(workManager, downloadsRepository, time)

        assertEquals(RetryDecision.GaveUp, afterRestart.onFailure(row))
    }

    @Test
    fun whenBytesPassWhatTheFileHeldAtTheFailureThenThatIsNewProgressOnce() = runTest {
        file.writeBytes(ByteArray(300))
        testee.onFailure(row)

        assertFalse(testee.isNewProgress(ID, 100))
        assertFalse(testee.isNewProgress(ID, 300))
        assertTrue(testee.isNewProgress(ID, 301))
        assertFalse(testee.isNewProgress(ID, 400))
    }

    @Test
    fun whenAServerMakesEveryAttemptStartFromZeroThenRedownloadedBytesAreNotProgressAndItStillGivesUp() = runTest {
        file.writeBytes(ByteArray(300))
        testee.onFailure(row)
        repeat(20) {
            time.now += 60_000
            testee.onTransferStart(row)
            assertFalse(testee.isNewProgress(ID, 300))
            testee.onFailure(row)
        }

        time.now += RealDownloadRetryScheduler.GIVE_UP_AFTER_MILLIS

        assertEquals(RetryDecision.GaveUp, testee.onFailure(row))
    }

    @Test
    fun whenATransferStartsAfterARestartThenProgressIsJudgedAgainstTheStoredMark() = runTest {
        val failedBefore = row.copy(retryCount = 3, firstFailureAt = 5, retryHighWaterBytes = 300)
        val afterRestart = RealDownloadRetryScheduler(workManager, downloadsRepository, time)

        afterRestart.onTransferStart(failedBefore)

        assertFalse(afterRestart.isNewProgress(ID, 300))
        assertTrue(afterRestart.isNewProgress(ID, 301))
    }

    @Test
    fun whenADownloadHasNoFailuresThenItsProgressNeedsNoReset() = runTest {
        testee.onTransferStart(row)

        assertFalse(testee.isNewProgress(ID, 1_000))
    }

    @Test
    fun whenFailuresAreClearedThenTheNextFailureStartsTheScheduleAgain() = runTest {
        repeat(5) { testee.onFailure(row) }

        testee.clearFailures(ID)

        assertEquals(RetryDecision.Scheduled(attempt = 0, delaySeconds = 5), testee.onFailure(row))
    }

    @Test
    fun whenCancelledThenPendingWorkIsCancelled() = runTest {
        testee.onFailure(row)

        testee.cancel(ID)

        verify(workManager).cancelUniqueWork(RealDownloadRetryScheduler.resumeWorkName(ID))
        assertFalse(testee.isNewProgress(ID, Long.MAX_VALUE))
    }

    private class FakeTime(var now: Long = START) : CurrentTimeProvider {
        override fun elapsedRealtime(): Long = now
        override fun currentTimeMillis(): Long = now
        override fun localDateTimeNow(): LocalDateTime = LocalDateTime.MIN

        companion object {
            const val START = 1_000_000L
        }
    }

    companion object {
        private const val ID = 5L
    }
}
