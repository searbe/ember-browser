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

import com.duckduckgo.downloads.api.model.DownloadItem

sealed class DownloadViewItem {
    data object Empty : DownloadViewItem()
    data object NotifyMe : DownloadViewItem()
    data class Header(val text: String) : DownloadViewItem()
    data class Item(
        val downloadItem: DownloadItem,
        /** Live byte counts and speed. Only set while the download is transferring. */
        val progress: DownloadProgress? = null,
        /** Size of the partial file of a paused or failed download. */
        val bytesOnDisk: Long = 0,
        val selected: Boolean = false,
    ) : DownloadViewItem()
}
