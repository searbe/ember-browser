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

package com.duckduckgo.downloads.store

import android.content.Context
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DownloadsDatabaseMigrationTest {

    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private var db: DownloadsDatabase? = null

    @After
    fun after() {
        db?.close()
        context.deleteDatabase(DB_NAME)
    }

    @Test
    fun whenMigratingFromVersion1ThenExistingDownloadsAreKeptAndNewColumnsAreEmpty() = runTest {
        context.openOrCreateDatabase(DB_NAME, Context.MODE_PRIVATE, null).use {
            it.execSQL(
                "CREATE TABLE IF NOT EXISTS `downloads` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `downloadId` INTEGER NOT NULL, " +
                    "`downloadStatus` INTEGER NOT NULL, `fileName` TEXT NOT NULL, `contentLength` INTEGER NOT NULL, " +
                    "`filePath` TEXT NOT NULL, `createdAt` TEXT NOT NULL)",
            )
            it.execSQL(
                "INSERT INTO downloads (downloadId, downloadStatus, fileName, contentLength, filePath, createdAt) " +
                    "VALUES (10, 1, 'file.jpg', 100, '/file.jpg', '2022-02-21T10:56:22')",
            )
            it.version = 1
        }

        val migrated = Room.databaseBuilder(context, DownloadsDatabase::class.java, DB_NAME)
            .addMigrations(*ALL_MIGRATIONS.toTypedArray())
            .allowMainThreadQueries()
            .build()
            .also { db = it }

        val download = migrated.downloadsDao().getDownloads().single()
        assertEquals(10L, download.downloadId)
        assertEquals(DownloadStatus.FINISHED, download.downloadStatus)
        assertEquals("file.jpg", download.fileName)
        assertEquals(100L, download.contentLength)
        assertNull(download.url)
        assertEquals(0L, download.totalBytes)
        assertNull(download.resumeValidator)
        assertEquals(0, download.retryCount)
        assertEquals(0L, download.firstFailureAt)
        assertEquals(0L, download.retryHighWaterBytes)
    }

    @Test
    fun whenMigratingFromVersion2ThenAnUnfinishedDownloadKeepsItsAddressAndGetsEmptyRetryState() = runTest {
        context.openOrCreateDatabase(DB_NAME, Context.MODE_PRIVATE, null).use {
            it.execSQL(
                "CREATE TABLE IF NOT EXISTS `downloads` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `downloadId` INTEGER NOT NULL, " +
                    "`downloadStatus` INTEGER NOT NULL, `fileName` TEXT NOT NULL, `contentLength` INTEGER NOT NULL, " +
                    "`filePath` TEXT NOT NULL, `createdAt` TEXT NOT NULL, `url` TEXT, `totalBytes` INTEGER NOT NULL DEFAULT 0, " +
                    "`mimeType` TEXT, `userAgent` TEXT, `browserMode` TEXT, `resumeValidator` TEXT)",
            )
            it.execSQL(
                "INSERT INTO downloads (downloadId, downloadStatus, fileName, contentLength, filePath, createdAt, url, totalBytes, " +
                    "resumeValidator) VALUES (10, 2, 'file.zip', 0, '/file.zip', '2026-02-21T10:56:22', 'https://example.com/file.zip', 500, 'etag')",
            )
            it.version = 2
        }

        val migrated = Room.databaseBuilder(context, DownloadsDatabase::class.java, DB_NAME)
            .addMigrations(*ALL_MIGRATIONS.toTypedArray())
            .allowMainThreadQueries()
            .build()
            .also { db = it }

        val download = migrated.downloadsDao().getDownloads().single()
        assertEquals(DownloadStatus.PAUSED, download.downloadStatus)
        assertEquals("https://example.com/file.zip", download.url)
        assertEquals(500L, download.totalBytes)
        assertEquals("etag", download.resumeValidator)
        assertEquals(0, download.retryCount)
        assertEquals(0L, download.firstFailureAt)
        assertEquals(0L, download.retryHighWaterBytes)
        assertNull(download.cookieProfile)
    }

    companion object {
        private const val DB_NAME = "downloads-migration-test.db"
    }
}
