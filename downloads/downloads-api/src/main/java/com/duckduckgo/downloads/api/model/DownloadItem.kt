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

package com.duckduckgo.downloads.api.model

/** Public data class for a downloaded file. */
data class DownloadItem(
    val downloadId: Long,
    val downloadStatus: Int,
    val fileName: String,
    val contentLength: Long,
    val createdAt: String,
    val filePath: String,
    /** Source of the download. Null for downloads that can't be resumed, e.g. data URIs. */
    val url: String? = null,
    /** Size the server announced for the whole file, or 0 when it didn't send one. */
    val totalBytes: Long = 0,
    val mimeType: String? = null,
    val userAgent: String? = null,
    val browserMode: String? = null,
    val cookieProfile: String? = null,
    /** ETag or Last-Modified of the first response, sent as If-Range so a resumed download never mixes two versions of a file. */
    val resumeValidator: String? = null,
    /** Failed attempts in a row since the download last got further than it had before. */
    val retryCount: Int = 0,
    /** Wall-clock time in milliseconds of the first of those failures, 0 when there are none. */
    val firstFailureAt: Long = 0,
    /** Most bytes the file held at any of those failures. Only bytes beyond this count as progress. */
    val retryHighWaterBytes: Long = 0,
)
