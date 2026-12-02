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
import com.duckduckgo.downloads.impl.DownloadViewItem.Item
import com.duckduckgo.downloads.store.DownloadStatus
import javax.inject.Inject

class DownloadSubtitleFormatter @Inject constructor(
    private val dataSizeFormatter: DataSizeFormatter,
) {

    fun format(context: Context, item: Item): String {
        val download = item.downloadItem
        return when (download.downloadStatus) {
            DownloadStatus.FINISHED -> dataSizeFormatter.format(download.contentLength)

            DownloadStatus.PAUSED -> join(
                context.getString(R.string.downloadsStatePaused),
                amount(context, item.bytesOnDisk, download.totalBytes),
            )

            DownloadStatus.RETRYING -> join(
                context.getString(R.string.downloadsStateRetrying),
                amount(context, item.bytesOnDisk, download.totalBytes),
            )

            DownloadStatus.FAILED -> join(
                context.getString(R.string.downloadsStateFailed),
                amount(context, item.bytesOnDisk, download.totalBytes),
            )

            else -> item.progress?.let { progress ->
                join(
                    amount(context, progress.bytesDownloaded, progress.totalBytes),
                    progress.bytesPerSecond.takeIf { it > 0 }?.let { context.getString(R.string.downloadsSpeed, dataSizeFormatter.format(it)) },
                    progress.secondsLeft?.let { timeLeft(context, it) },
                )
            }?.takeIf { it.isNotEmpty() } ?: context.getString(R.string.downloadsStateInProgress)
        }
    }

    private fun amount(context: Context, bytes: Long, totalBytes: Long): String? = when {
        totalBytes > 0 -> context.getString(R.string.downloadsProgressOfTotal, dataSizeFormatter.format(bytes), dataSizeFormatter.format(totalBytes))
        bytes > 0 -> dataSizeFormatter.format(bytes)
        else -> null
    }

    private fun timeLeft(context: Context, seconds: Long): String = when {
        seconds < SECONDS_PER_MINUTE -> context.getString(R.string.downloadsTimeLeftSeconds, seconds.coerceAtLeast(1))
        seconds < SECONDS_PER_HOUR -> context.getString(R.string.downloadsTimeLeftMinutes, seconds / SECONDS_PER_MINUTE)
        else -> context.getString(
            R.string.downloadsTimeLeftHours,
            seconds / SECONDS_PER_HOUR,
            (seconds % SECONDS_PER_HOUR) / SECONDS_PER_MINUTE,
        )
    }

    private fun join(vararg parts: String?): String = parts.filterNotNull().joinToString(separator = " · ")

    companion object {
        private const val SECONDS_PER_MINUTE = 60L
        private const val SECONDS_PER_HOUR = 3600L
    }
}
