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
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify

class TelemetryBlockingInterceptorTest {

    private val testee = TelemetryBlockingInterceptor()

    @Test
    fun whenAUsageEventIsSentThenItIsAnsweredAsDeliveredWithoutTheNetwork() {
        val chain = chainFor("https://improving.duckduckgo.com/t/m_app_launch_android_phone?appVersion=5.0")

        val response = testee.intercept(chain)

        assertTrue(response.isSuccessful)
        verify(chain, never()).proceed(any())
    }

    @Test
    fun whenAGroupedEventIsSentThenItIsAnsweredWithoutTheNetwork() {
        val chain = chainFor("https://improving.duckduckgo.com/e")

        testee.intercept(chain)

        verify(chain, never()).proceed(any())
    }

    @Test
    fun whenAnInstallOrRetentionPingIsSentThenItFailsWithoutTheNetwork() {
        listOf("https://duckduckgo.com/atb.js?at=app_use", "https://duckduckgo.com/exti/?atb=v1").forEach { url ->
            val chain = chainFor(url)

            val response = testee.intercept(chain)

            assertFalse(response.isSuccessful)
            verify(chain, never()).proceed(any())
        }
    }

    @Test
    fun whenASearchOrConfigDownloadIsRequestedThenItGoesToTheNetwork() {
        listOf(
            "https://duckduckgo.com/?q=ember",
            "https://duckduckgo.com/ac/?q=emb",
            "https://staticcdn.duckduckgo.com/trackerblocking/config/v4/android-config.json",
            "https://staticcdn.duckduckgo.com/remotemessaging/config/v1/android-config.json",
        ).forEach { url ->
            val chain = chainFor(url)

            val response = testee.intercept(chain)

            assertEquals(NETWORK_CODE, response.code)
            verify(chain).proceed(any())
        }
    }

    private fun chainFor(url: String): Interceptor.Chain {
        val request = Request.Builder().url(url).build()
        return mock {
            on { request() } doReturn request
            on { proceed(any()) } doAnswer {
                Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(NETWORK_CODE).message("From the network").build()
            }
        }
    }

    private companion object {
        const val NETWORK_CODE = 204
    }
}
