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

import android.annotation.SuppressLint
import com.duckduckgo.browsermode.api.BrowserMode
import com.duckduckgo.common.test.CoroutineTestRule
import com.duckduckgo.downloads.api.DownloadFailReason
import com.duckduckgo.downloads.api.FileDownloader
import com.duckduckgo.downloads.api.model.DownloadItem
import com.duckduckgo.downloads.impl.feature.FileDownloadFeature
import com.duckduckgo.downloads.store.DownloadStatus
import com.duckduckgo.feature.toggles.api.FakeFeatureToggleFactory
import com.duckduckgo.feature.toggles.api.Toggle
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.ArgumentMatchers.anyString
import org.mockito.kotlin.*
import retrofit2.Call
import retrofit2.Response
import java.io.File

@SuppressLint("DenyListedApi")
class UrlFileDownloaderTest {
    @get:Rule
    @Suppress("unused")
    val coroutineRule = CoroutineTestRule()

    private val downloadFileService: DownloadFileService = mock()
    private val call: Call<ResponseBody> = mock()
    private val resumeCall: Call<ResponseBody> = mock()

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private lateinit var realFileDownloadManager: RealUrlFileDownloadCallManager

    private lateinit var urlFileDownloader: UrlFileDownloader

    private val fileDownloadFeature = FakeFeatureToggleFactory.create(FileDownloadFeature::class.java)

    @Before
    fun setup() {
        realFileDownloadManager = RealUrlFileDownloadCallManager()
        whenever(downloadFileService.downloadFile(anyOrNull(), anyOrNull(), anyString())).thenReturn(call)
        whenever(downloadFileService.resumeFile(anyOrNull(), anyOrNull(), anyString(), anyOrNull(), anyString())).thenReturn(resumeCall)

        urlFileDownloader = UrlFileDownloader(
            downloadFileService,
            realFileDownloadManager,
            FakeCookieManagerWrapper(),
            fileDownloadFeature = fileDownloadFeature,
            downloadRouting = NoDownloadRouting(),
        )
    }

    @Test
    fun whenDownloadFileSuccessfulThenCallOnStartInProgressAndSuccessCallbacks() = runTest {
        val pendingFileDownload = buildPendingDownload("https://example.com/file.txt")
        val filename = "file.txt"
        val downloadCallback = mock<DownloadCallback>()

        whenever(call.execute()).thenReturn(Response.success("success".toResponseBody()))

        urlFileDownloader.downloadFile(pendingFileDownload, filename, downloadCallback)

        verify(downloadCallback).onStart(any())
        verify(downloadCallback).onProgress(any(), eq(filename), eq(100), any(), any())
        verify(downloadCallback).onSuccess(any(), eq("success".length.toLong()), eq(File(pendingFileDownload.directory, filename)), anyOrNull())
    }

    @Test
    fun whenDownloadFileFailedAsCancelledThenCallOnCancelCallback() = runTest {
        val pendingFileDownload = buildPendingDownload("https://example.com/file.txt")
        val filename = "file.txt"
        val downloadCallback = mock<DownloadCallback>()

        whenever(call.isCanceled).thenReturn(true)
        whenever(call.execute()).thenReturn(Response.success("success".toResponseBody()))
        // this is hacky, but it is to throw while writing file, which will cause response success but on error path
        whenever(downloadCallback.onProgress(any(), any(), any(), any(), any())).thenThrow(IllegalStateException("hacky throw"))

        urlFileDownloader.downloadFile(pendingFileDownload, filename, downloadCallback)

        verify(downloadCallback).onStart(any())
        verify(downloadCallback).onProgress(any(), any(), any(), any(), any())
        verify(downloadCallback, never()).onSuccess(any(), any(), any(), anyOrNull())
        verify(downloadCallback, never()).onError(any(), any(), any())

        verify(downloadCallback).onCancel(any())
    }

    @Test
    fun whenDownloadFileFailedAsWriteErrorThenCallOnCancelCallback() = runTest {
        val pendingFileDownload = buildPendingDownload("https://example.com/file.txt")
        val filename = "file.txt"
        val downloadCallback = mock<DownloadCallback>()

        whenever(call.isCanceled).thenReturn(false)
        whenever(call.execute()).thenReturn(Response.success("success".toResponseBody()))
        // this is hacky, but it is to throw while writing file, which will cause response success but on error path
        whenever(downloadCallback.onProgress(any(), any(), any(), any(), any())).thenThrow(IllegalStateException("hacky throw"))

        urlFileDownloader.downloadFile(pendingFileDownload, filename, downloadCallback)

        verify(downloadCallback).onStart(any())
        verify(downloadCallback).onProgress(any(), any(), any(), any(), any())
        verify(downloadCallback, never()).onSuccess(any(), any(), any(), anyOrNull())
        verify(downloadCallback, never()).onCancel(any())

        verify(downloadCallback).onError(any(), any(), eq(DownloadFailReason.Other))
    }

    @Test
    fun whenDownloadFileFailedAsErrorThenCallOnErrorCallback() = runTest {
        val pendingFileDownload = buildPendingDownload("https://example.com/file.txt")
        val filename = "file.txt"
        val downloadCallback = mock<DownloadCallback>()

        whenever(call.execute()).thenReturn(Response.error(400, "error".toResponseBody()))

        urlFileDownloader.downloadFile(pendingFileDownload, filename, downloadCallback)

        verify(downloadCallback).onStart(any())
        verify(downloadCallback, never()).onProgress(any(), any(), any(), any(), any())
        verify(downloadCallback, never()).onSuccess(any(), any(), any(), anyOrNull())
        verify(downloadCallback, never()).onCancel(any())

        verify(downloadCallback).onError(any(), any(), any())
    }

    @Test
    fun whenDownloadFileSucceedsAsCancelledThenCallOnCancelCallback() = runTest {
        val pendingFileDownload = buildPendingDownload("https://example.com/file.txt")
        val filename = "file.txt"
        val downloadCallback = mock<DownloadCallback>()

        whenever(call.isCanceled).thenReturn(true)
        whenever(call.execute()).thenReturn(Response.success("success".toResponseBody()))
        // this is hacky, but it is to throw while writing file, which will cause response success but on error path
        whenever(downloadCallback.onProgress(any(), any(), any(), any(), any())).thenThrow(IllegalStateException("hacky throw"))

        urlFileDownloader.downloadFile(pendingFileDownload, filename, downloadCallback)

        verify(downloadCallback).onStart(any())
        verify(downloadCallback).onProgress(any(), any(), any(), any(), any())
        verify(downloadCallback, never()).onSuccess(any(), any(), any(), anyOrNull())

        verify(downloadCallback).onCancel(any())
        verify(downloadCallback, never()).onError(any(), any(), any())
    }

    @Test
    fun whenDownloadFileSucceedsAsFailedToWriteThenCallOnErrorCallback() = runTest {
        val pendingFileDownload = buildPendingDownload("https://example.com/file.txt")
        val filename = "file.txt"
        val downloadCallback = mock<DownloadCallback>()

        whenever(call.isCanceled).thenReturn(false)
        whenever(call.execute()).thenReturn(Response.success("success".toResponseBody()))
        // this is hacky, but it is to throw while writing file, which will cause response success but on error path
        whenever(downloadCallback.onProgress(any(), any(), any(), any(), any())).thenThrow(IllegalStateException("hacky throw"))

        urlFileDownloader.downloadFile(pendingFileDownload, filename, downloadCallback)

        verify(downloadCallback).onStart(any())
        verify(downloadCallback).onProgress(any(), any(), any(), any(), any())
        verify(downloadCallback, never()).onSuccess(any(), any(), any(), anyOrNull())

        verify(downloadCallback, never()).onCancel(any())
        verify(downloadCallback, never()).onError(eq(pendingFileDownload.url), any(), eq(DownloadFailReason.ConnectionRefused))
    }

    @Test
    fun whenFeatureFlagEnabledThenCookieHeaderOmittedForEmptyCookies() = runTest {
        fileDownloadFeature.omitEmptyCookieHeader().setRawStoredState(Toggle.State(enable = true))

        val pendingFileDownload = buildPendingDownload("https://example.com/file.txt")
        urlFileDownloader.downloadFile(pendingFileDownload, "file.txt", mock<DownloadCallback>())

        verify(downloadFileService).downloadFile(cookie = eq(null), userAgent = anyOrNull(), urlString = any())
    }

    @Test
    fun whenFeatureFlagDisabledThenCookieHeaderEmptyStringForEmptyCookies() = runTest {
        fileDownloadFeature.omitEmptyCookieHeader().setRawStoredState(Toggle.State(enable = false))

        val pendingFileDownload = buildPendingDownload("https://example.com/file.txt")
        urlFileDownloader.downloadFile(pendingFileDownload, "file.txt", mock<DownloadCallback>())

        verify(downloadFileService).downloadFile(cookie = eq(""), userAgent = anyOrNull(), urlString = any())
    }

    @Test
    fun whenFeatureFlagEnabledAndCookieNotNullThenCookieHeaderIncluded() = runTest {
        fileDownloadFeature.omitEmptyCookieHeader().setRawStoredState(Toggle.State(enable = true))

        val urlFileDownloader = UrlFileDownloader(
            downloadFileService,
            realFileDownloadManager,
            FakeCookieManagerWrapper("session=abc123; token=xyz"),
            fileDownloadFeature = fileDownloadFeature,
            downloadRouting = NoDownloadRouting(),
        )

        val pendingFileDownload = buildPendingDownload("https://example.com/file.txt")
        urlFileDownloader.downloadFile(pendingFileDownload, "file.txt", mock<DownloadCallback>())

        verify(downloadFileService).downloadFile(cookie = eq("session=abc123; token=xyz"), userAgent = anyOrNull(), urlString = any())
    }

    @Test
    fun whenFeatureFlagDisabledAndCookieNotNullThenCookieHeaderIncluded() = runTest {
        fileDownloadFeature.omitEmptyCookieHeader().setRawStoredState(Toggle.State(enable = false))

        val urlFileDownloader = UrlFileDownloader(
            downloadFileService,
            realFileDownloadManager,
            FakeCookieManagerWrapper("session=abc123; token=xyz"),
            fileDownloadFeature = fileDownloadFeature,
            downloadRouting = NoDownloadRouting(),
        )

        val pendingFileDownload = buildPendingDownload("https://example.com/file.txt")
        urlFileDownloader.downloadFile(pendingFileDownload, "file.txt", mock<DownloadCallback>())

        verify(downloadFileService).downloadFile(cookie = eq("session=abc123; token=xyz"), userAgent = anyOrNull(), urlString = any())
    }

    @Test
    fun whenPendingDownloadHasUserAgentThenDownloadRequestUsesIt() = runTest {
        val browserUserAgent = "Mozilla/5.0 (Linux; Android 10; K) Chrome/157.0.0.0 Mobile Safari/537.36"

        val pendingFileDownload = buildPendingDownload("https://example.com/file.txt", userAgent = browserUserAgent)
        urlFileDownloader.downloadFile(pendingFileDownload, "file.txt", mock<DownloadCallback>())

        verify(downloadFileService).downloadFile(cookie = anyOrNull(), userAgent = eq(browserUserAgent), urlString = any())
    }

    @Test
    fun whenPendingDownloadUserAgentHasNonAsciiCharactersThenDownloadRequestKeepsTheDefaultUserAgent() = runTest {
        val nonAsciiUserAgent = "Mozilla/5.0 (Linux; Android 12; 小米 Build/S1; wv) AppleWebKit/537.36 Chrome/157.0.0.0 Mobile Safari/537.36"

        val pendingFileDownload = buildPendingDownload("https://example.com/file.txt", userAgent = nonAsciiUserAgent)
        urlFileDownloader.downloadFile(pendingFileDownload, "file.txt", mock<DownloadCallback>())

        verify(downloadFileService).downloadFile(cookie = anyOrNull(), userAgent = eq(null), urlString = any())
    }

    @Test
    fun whenResumedAndServerSendsPartialContentThenRangeRequestedAndBytesAppended() = runTest {
        val file = temporaryFolder.newFile("file.txt").apply { writeText("hello ") }
        val downloadCallback = mock<DownloadCallback>()
        whenever(resumeCall.execute()).thenReturn(partialContent("world", from = 6, total = 11))

        urlFileDownloader.resumeDownload(unfinishedItem(file), downloadCallback)

        verify(downloadFileService).resumeFile(anyOrNull(), anyOrNull(), eq("bytes=6-"), eq(VALIDATOR), eq(URL))
        assertEquals("hello world", file.readText())
        verify(downloadCallback).onResume(any())
        verify(downloadCallback).onResponse(DOWNLOAD_ID, 11L, VALIDATOR)
        verify(downloadCallback).onProgress(DOWNLOAD_ID, "file.txt", 100, 11L, 11L)
        verify(downloadCallback).onSuccess(eq(DOWNLOAD_ID), eq(11L), eq(file), anyOrNull())
    }

    @Test
    fun whenResumedAndServerIgnoresRangeThenFileWrittenFromTheStart() = runTest {
        val file = temporaryFolder.newFile("file.txt").apply { writeText("stale ") }
        val downloadCallback = mock<DownloadCallback>()
        whenever(resumeCall.execute()).thenReturn(Response.success("whole file".toResponseBody()))

        urlFileDownloader.resumeDownload(unfinishedItem(file), downloadCallback)

        assertEquals("whole file", file.readText())
        verify(downloadCallback).onSuccess(eq(DOWNLOAD_ID), eq(10L), eq(file), anyOrNull())
    }

    @Test
    fun whenResumedAndRangeNotSatisfiableThenDownloadRestartsWithoutRange() = runTest {
        val file = temporaryFolder.newFile("file.txt").apply { writeText("stale ") }
        val downloadCallback = mock<DownloadCallback>()
        whenever(resumeCall.execute()).thenReturn(Response.error(416, "".toResponseBody()))
        whenever(call.execute()).thenReturn(Response.success("whole file".toResponseBody()))

        urlFileDownloader.resumeDownload(unfinishedItem(file), downloadCallback)

        assertEquals("whole file", file.readText())
        verify(downloadCallback).onSuccess(eq(DOWNLOAD_ID), eq(10L), eq(file), anyOrNull())
        verify(downloadCallback, never()).onError(anyOrNull(), anyOrNull(), any())
    }

    @Test
    fun whenResumedWithNothingOnDiskThenPlainDownloadRequested() = runTest {
        val file = File(temporaryFolder.root, "file.txt")
        val downloadCallback = mock<DownloadCallback>()
        whenever(call.execute()).thenReturn(Response.success("whole file".toResponseBody()))

        urlFileDownloader.resumeDownload(unfinishedItem(file), downloadCallback)

        verify(downloadFileService, never()).resumeFile(anyOrNull(), anyOrNull(), any(), anyOrNull(), any())
        assertEquals("whole file", file.readText())
    }

    @Test
    fun whenItemHasNoUrlThenResumeFails() = runTest {
        val file = temporaryFolder.newFile("file.txt")
        val downloadCallback = mock<DownloadCallback>()

        urlFileDownloader.resumeDownload(unfinishedItem(file).copy(url = null), downloadCallback)

        verify(downloadCallback).onError(anyOrNull(), eq(DOWNLOAD_ID), eq(DownloadFailReason.Other))
        verifyNoInteractions(downloadFileService)
    }

    @Test
    fun whenPausedWhileTransferringThenOnPauseCalledAndBytesKept() = runTest {
        val pendingFileDownload = buildPendingDownload(URL)
        val downloadCallback = mock<DownloadCallback>()
        whenever(call.execute()).thenReturn(Response.success("partial".toResponseBody()))
        whenever(downloadCallback.onProgress(any(), any(), any(), any(), any())).then {
            realFileDownloadManager.pause(DOWNLOAD_ID)
            throw IllegalStateException("connection closed by pause")
        }

        urlFileDownloader.downloadFile(pendingFileDownload, "file.txt", downloadCallback, DOWNLOAD_ID)

        verify(downloadCallback).onPause(DOWNLOAD_ID)
        verify(downloadCallback, never()).onCancel(any())
        verify(downloadCallback, never()).onError(anyOrNull(), anyOrNull(), any())
        assertEquals("partial", File(temporaryFolder.root, "file.txt").readText())
        assertFalse(realFileDownloadManager.isActive(DOWNLOAD_ID))
    }

    @Test
    fun whenTransferFailsThenBytesWrittenSoFarAreKeptForResume() = runTest {
        val pendingFileDownload = buildPendingDownload(URL)
        val downloadCallback = mock<DownloadCallback>()
        whenever(call.execute()).thenReturn(Response.success("partial".toResponseBody()))
        whenever(downloadCallback.onProgress(any(), any(), any(), any(), any())).thenThrow(IllegalStateException("connection dropped"))

        urlFileDownloader.downloadFile(pendingFileDownload, "file.txt", downloadCallback, DOWNLOAD_ID)

        verify(downloadCallback).onError(eq(URL), eq(DOWNLOAD_ID), any())
        assertEquals("partial", File(temporaryFolder.root, "file.txt").readText())
    }

    @Test
    fun whenDownloadStartsThenItemCarriesWhatAResumeNeeds() = runTest {
        val pendingFileDownload = buildPendingDownload(URL, mimeType = "text/plain", userAgent = "agent")
        val downloadCallback = mock<DownloadCallback>()
        whenever(call.execute()).thenReturn(Response.success("content".toResponseBody()))

        urlFileDownloader.downloadFile(pendingFileDownload, "file.txt", downloadCallback, DOWNLOAD_ID)

        val item = argumentCaptor<DownloadItem>().apply { verify(downloadCallback).onStart(capture()) }.firstValue
        assertEquals(DOWNLOAD_ID, item.downloadId)
        assertEquals(URL, item.url)
        assertEquals("text/plain", item.mimeType)
        assertEquals("agent", item.userAgent)
        assertEquals(BrowserMode.REGULAR.name, item.browserMode)
    }

    @Test
    fun whenNoValidatorWasStoredThenResumeStartsFromZeroWithoutARange() = runTest {
        val file = temporaryFolder.newFile("file.txt").apply { writeText("unverifiable ") }
        val downloadCallback = mock<DownloadCallback>()
        whenever(call.execute()).thenReturn(Response.success("whole file".toResponseBody()))

        urlFileDownloader.resumeDownload(unfinishedItem(file).copy(resumeValidator = null), downloadCallback)

        verify(downloadFileService, never()).resumeFile(anyOrNull(), anyOrNull(), any(), anyOrNull(), any())
        assertEquals("whole file", file.readText())
    }

    @Test
    fun whenPartialContentStartsSomewhereElseThanAskedThenDownloadRestartsFromZero() = runTest {
        val file = temporaryFolder.newFile("file.txt").apply { writeText("hello ") }
        val downloadCallback = mock<DownloadCallback>()
        whenever(resumeCall.execute()).thenReturn(partialContent("world", from = 0, total = 11))
        whenever(call.execute()).thenReturn(Response.success("whole file".toResponseBody()))

        urlFileDownloader.resumeDownload(unfinishedItem(file), downloadCallback)

        assertEquals("whole file", file.readText())
        verify(downloadCallback).onSuccess(eq(DOWNLOAD_ID), eq(10L), eq(file), anyOrNull())
    }

    @Test
    fun whenRangeNotSatisfiableBecauseTheFileIsAlreadyCompleteThenItSucceedsWithoutDownloadingAgain() = runTest {
        val file = temporaryFolder.newFile("file.txt").apply { writeText("complete") }
        val downloadCallback = mock<DownloadCallback>()
        whenever(resumeCall.execute()).thenReturn(Response.error("".toResponseBody(), rawResponse(416, "Content-Range" to "bytes */8")))

        urlFileDownloader.resumeDownload(unfinishedItem(file), downloadCallback)

        verify(downloadFileService, never()).downloadFile(anyOrNull(), anyOrNull(), any())
        assertEquals("complete", file.readText())
        verify(downloadCallback).onSuccess(eq(DOWNLOAD_ID), eq(8L), eq(file), anyOrNull())
    }

    @Test
    fun whenAWebPageComesBackInsteadOfTheRestOfTheFileThenTheBytesOnDiskAreKept() = runTest {
        val file = temporaryFolder.newFile("file.txt").apply { writeText("hello ") }
        val downloadCallback = mock<DownloadCallback>()
        whenever(resumeCall.execute()).thenReturn(Response.success("<html>Sign in</html>".toResponseBody("text/html".toMediaType())))

        urlFileDownloader.resumeDownload(unfinishedItem(file), downloadCallback)

        assertEquals("hello ", file.readText())
        verify(downloadCallback).onError(eq(URL), eq(DOWNLOAD_ID), eq(DownloadFailReason.ServerRejected))
        verify(downloadCallback, never()).onSuccess(any(), any(), any(), anyOrNull())
    }

    @Test
    fun whenServerRefusesThenFailureIsFinalAndWhenServerIsBrokenItCanBeRetried() = runTest {
        val refused = mock<DownloadCallback>()
        whenever(call.execute()).thenReturn(Response.error(404, "".toResponseBody()))
        urlFileDownloader.downloadFile(buildPendingDownload(URL), "a.txt", refused, 1L)
        verify(refused).onError(any(), eq(1L), eq(DownloadFailReason.ServerRejected))

        val broken = mock<DownloadCallback>()
        whenever(call.execute()).thenReturn(Response.error(503, "".toResponseBody()))
        urlFileDownloader.downloadFile(buildPendingDownload(URL), "b.txt", broken, 2L)
        verify(broken).onError(any(), eq(2L), eq(DownloadFailReason.ConnectionRefused))

        val throttled = mock<DownloadCallback>()
        whenever(call.execute()).thenReturn(Response.error(429, "".toResponseBody()))
        urlFileDownloader.downloadFile(buildPendingDownload(URL), "c.txt", throttled, 3L)
        verify(throttled).onError(any(), eq(3L), eq(DownloadFailReason.ConnectionRefused))
    }

    @Test
    fun whenADownloadFailsBeforeItsFirstByteThenItsFileNameIsStillTaken() = runTest {
        val downloadCallback = mock<DownloadCallback>()
        whenever(call.execute()).thenThrow(IllegalStateException("offline"))

        urlFileDownloader.downloadFile(buildPendingDownload(URL), "file.txt", downloadCallback, DOWNLOAD_ID)

        assertTrue(File(temporaryFolder.root, "file.txt").exists())
        verify(downloadCallback).onError(eq(URL), eq(DOWNLOAD_ID), any())
    }

    @Test
    fun whenADownloadIsAlreadyTransferringThenASecondResumeOfItDoesNothing() = runTest {
        val file = temporaryFolder.newFile("file.txt").apply { writeText("hello ") }
        val downloadCallback = mock<DownloadCallback>()
        realFileDownloadManager.tryClaim(DOWNLOAD_ID)

        urlFileDownloader.resumeDownload(unfinishedItem(file), downloadCallback)

        verifyNoInteractions(downloadCallback)
        verifyNoInteractions(downloadFileService)
        assertTrue(realFileDownloadManager.isActive(DOWNLOAD_ID))
    }

    @Test
    fun whenCancelFollowsPauseOnTheSameTransferThenCancelWinsAndThePartialFileIsRemoved() = runTest {
        val downloadCallback = mock<DownloadCallback>()
        whenever(call.execute()).thenReturn(Response.success("partial".toResponseBody()))
        whenever(downloadCallback.onProgress(any(), any(), any(), any(), any())).then {
            realFileDownloadManager.pause(DOWNLOAD_ID)
            realFileDownloadManager.remove(DOWNLOAD_ID)
            throw IllegalStateException("connection closed")
        }

        urlFileDownloader.downloadFile(buildPendingDownload(URL), "file.txt", downloadCallback, DOWNLOAD_ID)

        verify(downloadCallback).onCancel(DOWNLOAD_ID)
        verify(downloadCallback, never()).onPause(any())
        assertFalse(File(temporaryFolder.root, "file.txt").exists())
    }

    @Test
    fun whenATransferEndsThenItsIdIsFreeForTheNextOne() = runTest {
        whenever(call.execute()).thenReturn(Response.success("content".toResponseBody()))

        urlFileDownloader.downloadFile(buildPendingDownload(URL), "file.txt", mock(), DOWNLOAD_ID)

        assertFalse(realFileDownloadManager.isActive(DOWNLOAD_ID))
    }

    private fun partialContent(body: String, from: Long, total: Long): Response<ResponseBody> =
        Response.success(body.toResponseBody(), rawResponse(206, "Content-Range" to "bytes $from-${total - 1}/$total"))

    private fun rawResponse(code: Int, header: Pair<String, String>): okhttp3.Response =
        okhttp3.Response.Builder()
            .code(code)
            .message("test")
            .protocol(Protocol.HTTP_1_1)
            .request(Request.Builder().url(URL).build())
            .header(header.first, header.second)
            .build()

    private fun unfinishedItem(file: File) = DownloadItem(
        downloadId = DOWNLOAD_ID,
        downloadStatus = DownloadStatus.PAUSED,
        fileName = file.name,
        contentLength = 0,
        createdAt = "2026-01-01T00:00:00",
        filePath = file.path,
        url = URL,
        resumeValidator = VALIDATOR,
    )

    private fun buildPendingDownload(
        url: String,
        contentDisposition: String? = null,
        mimeType: String? = null,
        userAgent: String? = null,
    ): FileDownloader.PendingFileDownload {
        return FileDownloader.PendingFileDownload(
            url = url,
            contentDisposition = contentDisposition,
            mimeType = mimeType,
            subfolder = "folder",
            directory = temporaryFolder.root,
            browserMode = BrowserMode.REGULAR,
            userAgent = userAgent,
        )
    }

    companion object {
        private const val DOWNLOAD_ID = 7L
        private const val URL = "https://example.com/file.txt"
        private const val VALIDATOR = "\"abc\""
    }

    private class FakeCookieManagerWrapper(private val cookie: String? = null) : CookieManagerWrapper {
        override fun getCookie(url: String, browserMode: BrowserMode, cookieProfile: String?): String? {
            return cookie
        }
    }
}
