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
import com.duckduckgo.di.scopes.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject

data class DownloadProgress(
    val bytesDownloaded: Long,
    /** 0 when the server didn't announce a size. */
    val totalBytes: Long,
    /** 0 until there are two samples to measure between. */
    val bytesPerSecond: Long,
) {
    val secondsLeft: Long?
        get() = if (totalBytes > bytesDownloaded && bytesPerSecond > 0) (totalBytes - bytesDownloaded) / bytesPerSecond else null
}

/** Held in memory only: a transfer that is not running has no entry. */
interface DownloadProgressTracker {
    val progress: StateFlow<Map<Long, DownloadProgress>>

    fun update(downloadId: Long, bytesDownloaded: Long, totalBytes: Long)

    fun clear(downloadId: Long)
}

@ContributesBinding(AppScope::class)
@SingleIn(AppScope::class)
class RealDownloadProgressTracker @Inject constructor(
    private val currentTimeProvider: CurrentTimeProvider,
) : DownloadProgressTracker {

    private val _progress = MutableStateFlow<Map<Long, DownloadProgress>>(emptyMap())
    override val progress: StateFlow<Map<Long, DownloadProgress>> = _progress.asStateFlow()

    private val samples = ConcurrentHashMap<Long, Sample>()

    override fun update(downloadId: Long, bytesDownloaded: Long, totalBytes: Long) {
        val now = currentTimeProvider.elapsedRealtime()
        val previous = samples[downloadId]
        val sample = when {
            previous == null -> Sample(now, bytesDownloaded, 0)
            now - previous.timeMillis < SAMPLE_INTERVAL_MILLIS -> previous
            else -> {
                val measured = (bytesDownloaded - previous.bytes).coerceAtLeast(0) * 1000 / (now - previous.timeMillis)
                // Smoothed so the speed and time left don't jump around between samples.
                val speed = if (previous.bytesPerSecond == 0L) measured else (previous.bytesPerSecond * 6 + measured * 4) / 10
                Sample(now, bytesDownloaded, speed)
            }
        }
        samples[downloadId] = sample
        _progress.update { it + (downloadId to DownloadProgress(bytesDownloaded, totalBytes, sample.bytesPerSecond)) }
    }

    override fun clear(downloadId: Long) {
        samples.remove(downloadId)
        _progress.update { it - downloadId }
    }

    private data class Sample(val timeMillis: Long, val bytes: Long, val bytesPerSecond: Long)

    companion object {
        private const val SAMPLE_INTERVAL_MILLIS = 1000L
    }
}
