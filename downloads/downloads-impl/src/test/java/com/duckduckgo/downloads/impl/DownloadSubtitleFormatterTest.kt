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

import android.content.Context
import com.duckduckgo.common.utils.formatters.data.DataSizeFormatter
import com.duckduckgo.downloads.api.model.DownloadItem
import com.duckduckgo.downloads.impl.DownloadViewItem.Item
import com.duckduckgo.downloads.store.DownloadStatus
import org.junit.Assert.assertEquals
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.anyVararg
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.mock
import java.text.NumberFormat
import java.util.Locale

class DownloadSubtitleFormatterTest {

    // Unit tests in this module run without the module's resources, so the context answers with the English copy.
    private val strings = mapOf(
        R.string.downloadsStateInProgress to "In progress…",
        R.string.downloadsStatePaused to "Paused",
        R.string.downloadsStateFailed to "Failed",
        R.string.downloadsStateRetrying to "Waiting to retry",
        R.string.downloadsProgressOfTotal to "%1\$s of %2\$s",
        R.string.downloadsSpeed to "%1\$s/s",
        R.string.downloadsTimeLeftSeconds to "%1\$d s left",
        R.string.downloadsTimeLeftMinutes to "%1\$d min left",
        R.string.downloadsTimeLeftHours to "%1\$d h %2\$d min left",
    )
    private val context: Context = mock {
        on { getString(any()) } doAnswer { strings.getValue(it.getArgument(0)) }
        on { getString(any(), anyVararg()) } doAnswer {
            String.format(Locale.US, strings.getValue(it.getArgument(0)), *it.arguments.drop(1).toTypedArray())
        }
    }
    private val testee = DownloadSubtitleFormatter(DataSizeFormatter(NumberFormat.getNumberInstance(Locale.US).also { it.maximumFractionDigits = 1 }))

    @Test
    fun whenFinishedThenFileSizeShown() {
        assertEquals("1.5 MB", testee.format(context, Item(download(DownloadStatus.FINISHED, contentLength = 1_500_000))))
    }

    @Test
    fun whenTransferringWithKnownSizeAndSpeedThenAmountSpeedAndTimeLeftShown() {
        val item = Item(download(DownloadStatus.STARTED), progress = DownloadProgress(2_000_000, 10_000_000, 1_000_000))

        assertEquals("2 MB of 10 MB · 1 MB/s · 8 s left", testee.format(context, item))
    }

    @Test
    fun whenTimeLeftIsMinutesOrHoursThenItIsShownInThoseUnits() {
        val minutes = Item(download(DownloadStatus.STARTED), progress = DownloadProgress(0, 300_000, 1_000))
        val hours = Item(download(DownloadStatus.STARTED), progress = DownloadProgress(0, 9_000_000, 1_000))

        assertEquals("0 bytes of 300 KB · 1 KB/s · 5 min left", testee.format(context, minutes))
        assertEquals("0 bytes of 9 MB · 1 KB/s · 2 h 30 min left", testee.format(context, hours))
    }

    @Test
    fun whenTransferringWithUnknownSizeThenOnlyBytesAndSpeedShown() {
        val item = Item(download(DownloadStatus.STARTED), progress = DownloadProgress(2_000_000, 0, 500_000))

        assertEquals("2 MB · 500 KB/s", testee.format(context, item))
    }

    @Test
    fun whenTransferringWithoutProgressYetThenInProgressShown() {
        assertEquals("In progress…", testee.format(context, Item(download(DownloadStatus.STARTED))))
        assertEquals("In progress…", testee.format(context, Item(download(DownloadStatus.STARTED), progress = DownloadProgress(0, 0, 0))))
    }

    @Test
    fun whenPausedThenStateAndAmountOnDiskShown() {
        val item = Item(download(DownloadStatus.PAUSED, totalBytes = 10_000_000), bytesOnDisk = 4_000_000)

        assertEquals("Paused · 4 MB of 10 MB", testee.format(context, item))
    }

    @Test
    fun whenWaitingToRetryThenStateAndAmountOnDiskShown() {
        val item = Item(download(DownloadStatus.RETRYING, totalBytes = 10_000_000), bytesOnDisk = 4_000_000)

        assertEquals("Waiting to retry · 4 MB of 10 MB", testee.format(context, item))
    }

    @Test
    fun whenFailedBeforeAnythingWasWrittenThenOnlyStateShown() {
        assertEquals("Failed", testee.format(context, Item(download(DownloadStatus.FAILED))))
    }

    private fun download(status: Int, contentLength: Long = 0, totalBytes: Long = 0) = DownloadItem(
        downloadId = 1L,
        downloadStatus = status,
        fileName = "file.bin",
        contentLength = contentLength,
        createdAt = "2026-01-01T00:00:00",
        filePath = "/file.bin",
        totalBytes = totalBytes,
    )
}
