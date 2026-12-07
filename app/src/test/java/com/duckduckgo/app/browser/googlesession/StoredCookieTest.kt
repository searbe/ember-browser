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

package com.duckduckgo.app.browser.googlesession

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class StoredCookieTest {

    @Test
    fun whenADomainCookieIsReadForTwoAddressesThenBothCopiesHaveTheSameIdentity() {
        val a = StoredCookie("https://accounts.google.com/", "SID=abc; Domain=.google.com; Path=/; Secure")
        val b = StoredCookie("https://www.google.com/", "SID=abc; domain=google.com; path=/; Secure")

        assertEquals(a.identity, b.identity)
    }

    @Test
    fun whenTwoHostOnlyCookiesShareANameThenTheyAreDifferentCookies() {
        val a = StoredCookie("https://accounts.google.com/", "__Host-GAPS=1; domain=accounts.google.com; path=/; secure; httponly")
        val b = StoredCookie("https://www.google.com/", "__Host-GAPS=1; domain=www.google.com; path=/; secure; httponly")

        assertNotEquals(a.identity, b.identity)
    }

    @Test
    fun whenCookieValueContainsEqualsSignsThenNameIsStillTheFirstPart() {
        assertEquals("SID", StoredCookie("https://google.com/", "SID=a=b==; Path=/").name)
    }

    @Test
    fun whenExpiringADomainCookieThenDomainPathAndSecureAreKept() {
        val cookie =
            StoredCookie("https://www.google.com/", "SID=abc; Domain=.google.com; Path=/; Expires=Wed, 01 Jan 2031 00:00:00 GMT; Secure; HttpOnly")

        assertEquals("SID=; Domain=.google.com; Path=/; Secure; Max-Age=0; Expires=Thu, 01 Jan 1970 00:00:00 GMT", cookie.expiredLine())
    }

    @Test
    fun whenTheStoreReportsAHostWithoutALeadingDotThenTheCookieIsWrittenBackWithNoDomain() {
        val cookie = StoredCookie("https://accounts.google.com/", "__Host-GAPS=1; domain=accounts.google.com; path=/; secure; httponly")

        assertEquals("__Host-GAPS=1; path=/; secure; httponly", cookie.settableLine())
        assertEquals("__Host-GAPS=; Path=/; Secure; Max-Age=0; Expires=Thu, 01 Jan 1970 00:00:00 GMT", cookie.expiredLine())
    }

    @Test
    fun whenTheStoreReportsADomainWithALeadingDotThenTheCookieIsWrittenBackUnchanged() {
        val cookie = StoredCookie("https://google.com/", "AEC=1; domain=.google.com; path=/; secure; httponly; samesite=lax")

        assertEquals(cookie.line, cookie.settableLine())
    }

    @Test
    fun whenExpiringAHostOnlyCookieThenNoDomainIsAddedAndPathDefaultsToRoot() {
        val cookie = StoredCookie("https://accounts.google.com/", "__Host-GAPS=1; Secure; HttpOnly")

        assertEquals("__Host-GAPS=; Path=/; Secure; Max-Age=0; Expires=Thu, 01 Jan 1970 00:00:00 GMT", cookie.expiredLine())
    }
}
