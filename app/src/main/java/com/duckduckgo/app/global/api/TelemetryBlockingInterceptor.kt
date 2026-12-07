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

package com.duckduckgo.app.global.api

import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody

/**
 * Ember reports nothing to DuckDuckGo. Usage events, crash reports and the install and retention pings are all
 * answered here without touching the network, so the many places that send them need no change.
 *
 * Downloads the browser depends on are let through: privacy rules, feature flags, in-app messages and search.
 */
class TelemetryBlockingInterceptor : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        return when {
            // Usage events and crash reports. Answered as delivered, so they are not queued to be sent again.
            request.url.host == REPORTING_HOST -> answer(request, HTTP_OK)
            // Install and retention pings. Answered as failed, so the app never holds a cohort to add to searches.
            request.url.host.endsWith(SEARCH_HOST) && request.url.encodedPath in PING_PATHS -> answer(request, HTTP_UNAVAILABLE)
            else -> chain.proceed(request)
        }
    }

    private fun answer(request: Request, code: Int): Response =
        Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message("Not sent")
            .body("".toResponseBody("text/plain".toMediaType()))
            .build()

    private companion object {
        const val REPORTING_HOST = "improving.duckduckgo.com"
        const val SEARCH_HOST = "duckduckgo.com"
        val PING_PATHS = setOf("/atb.js", "/exti/")
        const val HTTP_OK = 200
        const val HTTP_UNAVAILABLE = 503
    }
}
