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

import com.duckduckgo.downloads.api.model.DownloadItem

enum class DownloadSort {
    NEWEST,
    OLDEST,
    NAME,
    LARGEST,
}

enum class DownloadTypeFilter {
    ALL,
    IMAGES,
    VIDEO,
    AUDIO,
    DOCUMENTS,
    OTHER,
}

enum class DownloadFileType(private val extensions: Set<String>) {
    IMAGE(setOf("jpg", "jpeg", "png", "gif", "webp", "bmp", "svg", "heic", "heif", "avif", "tif", "tiff", "ico")),
    VIDEO(setOf("mp4", "mkv", "webm", "mov", "avi", "m4v", "3gp", "mpeg", "mpg", "flv", "wmv")),
    AUDIO(setOf("mp3", "m4a", "wav", "ogg", "oga", "flac", "aac", "opus", "wma")),
    DOCUMENT(
        setOf("pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "rtf", "odt", "ods", "odp", "csv", "epub", "md", "html", "htm"),
    ),
    OTHER(emptySet()),
    ;

    companion object {
        fun of(fileName: String): DownloadFileType {
            val extension = fileName.substringAfterLast('.', missingDelimiterValue = "").lowercase()
            return entries.firstOrNull { extension in it.extensions } ?: OTHER
        }
    }
}

fun DownloadTypeFilter.matches(item: DownloadItem): Boolean {
    val type = DownloadFileType.of(item.fileName)
    return when (this) {
        DownloadTypeFilter.ALL -> true
        DownloadTypeFilter.IMAGES -> type == DownloadFileType.IMAGE
        DownloadTypeFilter.VIDEO -> type == DownloadFileType.VIDEO
        DownloadTypeFilter.AUDIO -> type == DownloadFileType.AUDIO
        DownloadTypeFilter.DOCUMENTS -> type == DownloadFileType.DOCUMENT
        DownloadTypeFilter.OTHER -> type == DownloadFileType.OTHER
    }
}
