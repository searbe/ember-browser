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

import androidx.annotation.WorkerThread
import com.duckduckgo.browsermode.api.BrowserMode
import com.duckduckgo.common.utils.extensions.takeIfValidHeaderValue
import com.duckduckgo.common.utils.formatters.time.DatabaseDateFormatter
import com.duckduckgo.downloads.api.DownloadFailReason
import com.duckduckgo.downloads.api.DownloadFailReason.ConnectionRefused
import com.duckduckgo.downloads.api.DownloadFailReason.Other
import com.duckduckgo.downloads.api.DownloadFailReason.ServerRejected
import com.duckduckgo.downloads.api.FileDownloader
import com.duckduckgo.downloads.api.model.DownloadItem
import com.duckduckgo.downloads.impl.feature.FileDownloadFeature
import com.duckduckgo.downloads.store.DownloadStatus.STARTED
import logcat.asLog
import logcat.logcat
import okhttp3.Headers
import okhttp3.ResponseBody
import okio.Buffer
import okio.sink
import java.io.File
import javax.inject.Inject
import kotlin.math.exp
import kotlin.math.floor
import kotlin.random.Random

class UrlFileDownloader @Inject constructor(
    private val downloadFileService: DownloadFileService,
    private val urlFileDownloadCallManager: UrlFileDownloadCallManager,
    private val cookieManagerWrapper: CookieManagerWrapper,
    private val fileDownloadFeature: FileDownloadFeature,
    private val downloadRouting: DownloadRouting,
) {

    @WorkerThread
    fun downloadFile(
        pendingFileDownload: FileDownloader.PendingFileDownload,
        fileName: String,
        downloadCallback: DownloadCallback,
        downloadId: Long = Random.nextLong(),
    ) {
        val url = pendingFileDownload.url
        val directory = pendingFileDownload.directory
        val item = DownloadItem(
            downloadId = downloadId,
            downloadStatus = STARTED,
            fileName = fileName,
            contentLength = 0,
            filePath = directory.path + File.separatorChar + fileName,
            createdAt = DatabaseDateFormatter.timestamp(),
            url = url,
            mimeType = pendingFileDownload.mimeType,
            userAgent = pendingFileDownload.userAgent,
            browserMode = pendingFileDownload.browserMode.name,
            cookieProfile = pendingFileDownload.cookieProfile,
        )

        if (!urlFileDownloadCallManager.tryClaim(downloadId)) return
        try {
            // The file exists from the start, so its name is taken even if the first byte never arrives.
            // Without it a second download could be given the same name and both would write one file.
            runCatching { File(item.filePath).createIfMissing() }

            logcat { "Starting download $fileName / $url" }
            downloadCallback.onStart(item)
            transfer(item, offset = 0, downloadCallback = downloadCallback)
        } finally {
            urlFileDownloadCallManager.finish(downloadId)
        }
    }

    /**
     * Continues a paused, failed or interrupted download from the bytes already on disk.
     * Starts again from zero when the server doesn't honour the range request or the file changed.
     */
    @WorkerThread
    fun resumeDownload(
        item: DownloadItem,
        downloadCallback: DownloadCallback,
    ) {
        if (!urlFileDownloadCallManager.tryClaim(item.downloadId)) return
        try {
            if (item.url == null) {
                downloadCallback.onError(downloadId = item.downloadId, reason = Other)
                return
            }
            val file = File(item.filePath)
            // Without something to check the server's copy against, the bytes on disk can't be trusted to match it.
            val offset = if (file.exists() && item.resumeValidator != null) file.length() else 0

            logcat { "Resuming download ${item.fileName} from byte $offset" }
            downloadCallback.onResume(item)
            transfer(item, offset = offset, downloadCallback = downloadCallback)
        } finally {
            urlFileDownloadCallManager.finish(item.downloadId)
        }
    }

    private fun transfer(
        item: DownloadItem,
        offset: Long,
        downloadCallback: DownloadCallback,
        allowRestart: Boolean = true,
    ) {
        val url = item.url ?: return
        val downloadId = item.downloadId
        val fileName = item.fileName
        val file = File(item.filePath)
        val browserMode = item.browserMode?.let { name -> BrowserMode.entries.firstOrNull { it.name == name } } ?: BrowserMode.REGULAR
        val cookie = cookieManagerWrapper.getCookie(url, browserMode, item.cookieProfile).handleNull()
        val userAgent = item.userAgent?.takeIfValidHeaderValue()

        val call = if (offset > 0) {
            downloadFileService.resumeFile(
                urlString = url,
                cookie = cookie,
                userAgent = userAgent,
                range = "bytes=$offset-",
                ifRange = item.resumeValidator?.takeIfValidHeaderValue(),
            )
        } else {
            downloadFileService.downloadFile(urlString = url, cookie = cookie, userAgent = userAgent)
        }
        urlFileDownloadCallManager.add(downloadId, call)

        val outcome = runCatching {
            val response = downloadRouting.forDownloadFrom(item.cookieProfile) { call.execute() }
            val body = response.body()
            val resuming = offset > 0
            when {
                response.isSuccessful && body != null -> when {
                    resuming && response.code() == HTTP_PARTIAL_CONTENT && response.headers().rangeStart() != offset -> Outcome.Restart

                    // A page where the file should be, e.g. a login form after the session expired. Writing it
                    // would throw away the bytes on disk and leave a "finished" file that isn't the download.
                    resuming && response.code() != HTTP_PARTIAL_CONTENT && body.isUnexpectedPage(item) -> Outcome.Failed(ServerRejected)

                    else -> {
                        val startAt = if (resuming && response.code() == HTTP_PARTIAL_CONTENT) offset else 0
                        // body.contentLength() is -1 when the server sends no length, e.g. an image from DDG search behind a redirect
                        val totalBytes = body.contentLength().takeIf { it > 0 }?.let { it + startAt } ?: 0
                        val validator = response.headers().resumeValidator() ?: item.resumeValidator.takeIf { startAt > 0 }
                        downloadCallback.onResponse(downloadId, totalBytes, validator)
                        if (writeStreamingResponseBodyToDisk(downloadId, fileName, file, body, startAt, totalBytes, downloadCallback)) {
                            Outcome.Success
                        } else {
                            Outcome.Failed(Other)
                        }
                    }
                }

                response.code() == HTTP_RANGE_NOT_SATISFIABLE && resuming -> when {
                    // The whole file was already on disk, e.g. the process died before that was recorded.
                    response.headers().unsatisfiedRangeTotal() == offset -> Outcome.Success
                    allowRestart -> Outcome.Restart
                    else -> Outcome.Failed(ConnectionRefused)
                }

                else -> {
                    logcat { "Failed to download $fileName / ${response.code()}" }
                    Outcome.Failed(if (response.code().isRefusal()) ServerRejected else ConnectionRefused)
                }
            }
        }.getOrElse {
            logcat { "Failed to download $fileName: ${it.asLog()}" }
            Outcome.Failed(ConnectionRefused)
        }

        val cancelRequested = urlFileDownloadCallManager.consumeCancelRequest(downloadId)
        val pauseRequested = urlFileDownloadCallManager.consumePauseRequest(downloadId)

        val stopRequested = cancelRequested || pauseRequested
        when (if (outcome == Outcome.Restart && stopRequested) Outcome.Failed(Other) else outcome) {
            Outcome.Success -> downloadCallback.onSuccess(downloadId, file.length(), file, item.mimeType)

            Outcome.Restart -> {
                logcat { "Server's range doesn't match what is on disk for $fileName, starting again" }
                transfer(item.copy(resumeValidator = null), offset = 0, downloadCallback = downloadCallback, allowRestart = false)
            }

            is Outcome.Failed -> when {
                // Cancel wins over a pause that came just before it, or the partial file would be left with no row.
                cancelRequested || (call.isCanceled && !pauseRequested) -> {
                    logcat { "Download $fileName cancelled" }
                    downloadCallback.onCancel(downloadId)
                    file.delete()
                }

                pauseRequested -> {
                    logcat { "Download $fileName paused" }
                    downloadCallback.onPause(downloadId)
                }

                else -> {
                    // The bytes written so far stay on disk so the download can be resumed.
                    logcat { "Download $fileName failed" }
                    downloadCallback.onError(url = url, downloadId = downloadId, reason = (outcome as Outcome.Failed).reason)
                }
            }
        }
    }

    private fun writeStreamingResponseBodyToDisk(
        downloadId: Long,
        fileName: String,
        file: File,
        body: ResponseBody,
        startAt: Long,
        totalBytes: Long,
        downloadCallback: DownloadCallback,
    ): Boolean {
        logcat { "Writing streaming response body to disk $fileName" }

        val calculateProgress: (Long) -> Int = if (totalBytes > 0) {
            // Calculate real progress when content length is known
            { bytesWritten -> (bytesWritten * 100 / totalBytes).toInt().coerceAtMost(100) }
        } else {
            // Calculate fake progress when content length is not known
            var progressSteps = 0.0
            { floor(calculateFakeProgress(progressSteps) * 100.0).toInt().also { progressSteps += 0.0001 } }
        }

        file.createIfMissing()
        val sink = file.sink(append = startAt > 0)
        val source = body.source()
        var totalWritten = startAt
        val buffer = Buffer()
        val success = try {
            var progress = 0
            var lastProgressAt = 0L
            while (!source.exhausted()) {
                val didRead = source.read(buffer, READ_SIZE_BYTES)
                totalWritten += didRead
                sink.write(buffer, didRead)
                val newProgress = calculateProgress(totalWritten)
                val now = System.nanoTime()
                // Byte counts are reported on a timer as well, so speed stays current on a large file where 1% takes a while.
                if (newProgress != progress || now - lastProgressAt >= PROGRESS_INTERVAL_NANOS) {
                    progress = newProgress
                    lastProgressAt = now
                    downloadCallback.onProgress(downloadId, fileName, progress, totalWritten, totalBytes)
                }
            }
            true
        } catch (t: Throwable) {
            logcat { "Failed to write to disk $fileName: ${t.asLog()}" }
            false
        } finally {
            runCatching { source.close() }
            runCatching { sink.close() }
        }

        return success
    }

    /**
     * An If-Range validator has to be a strong one. A weak ETag would make the server ignore the range
     * and send the whole file again, so Last-Modified is used in that case.
     */
    private fun Headers.resumeValidator(): String? {
        val etag = this["ETag"]?.takeIf { !it.startsWith("W/") }
        return etag ?: this["Last-Modified"]
    }

    /** First byte of a "Content-Range: bytes 500-999/1000" header, or null when there is none. */
    private fun Headers.rangeStart(): Long? = CONTENT_RANGE.find(this["Content-Range"].orEmpty())?.groupValues?.get(1)?.toLongOrNull()

    // Size of the file from the Content-Range header of a 416 answer, which reads "bytes" then star, slash and the size.
    private fun Headers.unsatisfiedRangeTotal(): Long? =
        UNSATISFIED_RANGE.find(this["Content-Range"].orEmpty())?.groupValues?.get(1)?.toLongOrNull()

    private fun ResponseBody.isUnexpectedPage(item: DownloadItem): Boolean {
        val isPage = contentType()?.subtype?.equals("html", ignoreCase = true) == true
        val expectsPage = item.mimeType?.contains("html", ignoreCase = true) == true ||
            item.fileName.endsWith(".html", ignoreCase = true) || item.fileName.endsWith(".htm", ignoreCase = true)
        return isPage && !expectsPage
    }

    private fun Int.isRefusal(): Boolean = this in 400..499 && this != HTTP_REQUEST_TIMEOUT && this != HTTP_TOO_MANY_REQUESTS

    private fun File.createIfMissing() {
        parentFile?.let { if (!it.exists()) it.mkdirs() }
        if (!exists()) createNewFile()
    }

    private fun String?.handleNull(): String? {
        if (this != null) return this

        // if there are no cookies, we omit sending the cookie header when ff is enabled
        return if (fileDownloadFeature.omitEmptyCookieHeader().isEnabled()) {
            null
        } else {
            "" // legacy behavior, we send an empty cookie header
        }
    }

    /**
     * This method calculates fake progress that will be used in cases where the file content length is not known.
     * The fake progress curve follows 1-Math.exp(-step)
     */
    private fun calculateFakeProgress(step: Double): Double {
        return(1 - exp(-step))
    }

    private sealed class Outcome {
        data object Success : Outcome()
        data object Restart : Outcome()
        data class Failed(val reason: DownloadFailReason) : Outcome()
    }

    companion object {
        const val READ_SIZE_BYTES = 1024L * 100
        private const val PROGRESS_INTERVAL_NANOS = 500_000_000L
        private const val HTTP_PARTIAL_CONTENT = 206
        private const val HTTP_RANGE_NOT_SATISFIABLE = 416
        private const val HTTP_REQUEST_TIMEOUT = 408
        private const val HTTP_TOO_MANY_REQUESTS = 429
        private val CONTENT_RANGE = Regex("""bytes\s+(\d+)-""")
        private val UNSATISFIED_RANGE = Regex("""bytes\s+\*/(\d+)""")
    }
}
