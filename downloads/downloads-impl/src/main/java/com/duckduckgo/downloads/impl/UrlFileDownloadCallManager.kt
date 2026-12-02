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

import com.duckduckgo.di.scopes.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import logcat.logcat
import okhttp3.ResponseBody
import retrofit2.Call
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject

interface UrlFileDownloadCallManager {
    /**
     * Reserves [downloadId] for one transfer. Only the caller that gets true may transfer; it must call [finish] when done.
     * This is what stops two workers writing the same file.
     */
    fun tryClaim(downloadId: Long): Boolean

    fun add(downloadId: Long, call: Call<ResponseBody>)

    /** Cancels the transfer of [downloadId], if one is running. */
    fun remove(downloadId: Long)

    /**
     * Stops the transfer of [downloadId] and keeps what was written so it can be resumed.
     * @return false when there is no transfer running for [downloadId].
     */
    fun pause(downloadId: Long): Boolean

    /** @return whether [pause] stopped the transfer of [downloadId]. Clears the request. */
    fun consumePauseRequest(downloadId: Long): Boolean

    /** @return whether [remove] stopped the transfer of [downloadId]. Clears the request. */
    fun consumeCancelRequest(downloadId: Long): Boolean

    /** Releases [downloadId] after its transfer ended, without cancelling anything. */
    fun finish(downloadId: Long)

    /** True from [tryClaim] until [finish]. */
    fun isActive(downloadId: Long): Boolean
}

@ContributesBinding(
    scope = AppScope::class,
    binding = binding<UrlFileDownloadCallManager>(),
)
@SingleIn(AppScope::class)
class RealUrlFileDownloadCallManager @Inject constructor() : UrlFileDownloadCallManager {

    private val claimed = ConcurrentHashMap.newKeySet<Long>()
    private val callsMap = ConcurrentHashMap<Long, Call<ResponseBody>>()
    private val pauseRequests = ConcurrentHashMap.newKeySet<Long>()
    private val cancelRequests = ConcurrentHashMap.newKeySet<Long>()

    override fun tryClaim(downloadId: Long): Boolean {
        if (!claimed.add(downloadId)) return false
        // A request aimed at the previous transfer of this id must not end the new one.
        pauseRequests.remove(downloadId)
        cancelRequests.remove(downloadId)
        return true
    }

    override fun add(downloadId: Long, call: Call<ResponseBody>) {
        logcat { "Adding download $downloadId" }
        claimed.add(downloadId)
        callsMap[downloadId] = call
    }

    override fun remove(downloadId: Long) {
        logcat { "Removing download $downloadId" }
        if (claimed.contains(downloadId)) cancelRequests.add(downloadId)
        callsMap.remove(downloadId)?.cancel()
    }

    override fun pause(downloadId: Long): Boolean {
        val call = callsMap[downloadId] ?: return false
        logcat { "Pausing download $downloadId" }
        pauseRequests.add(downloadId)
        call.cancel()
        return true
    }

    override fun consumePauseRequest(downloadId: Long): Boolean = pauseRequests.remove(downloadId)

    override fun consumeCancelRequest(downloadId: Long): Boolean = cancelRequests.remove(downloadId)

    override fun finish(downloadId: Long) {
        callsMap.remove(downloadId)
        claimed.remove(downloadId)
    }

    override fun isActive(downloadId: Long): Boolean = claimed.contains(downloadId)
}
