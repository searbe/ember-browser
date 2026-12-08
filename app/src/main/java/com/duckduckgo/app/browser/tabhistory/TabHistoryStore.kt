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

package com.duckduckgo.app.browser.tabhistory

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.duckduckgo.di.scopes.AppScope
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.time.LocalDateTime
import javax.inject.Inject

/** A page in a sandbox's own history. */
data class SandboxVisit(
    val url: String,
    val title: String,
    val visits: List<LocalDateTime>,
)

/**
 * Two things the shared history does not hold: which tab put which page there, and the history of each
 * sandbox, which stays out of the shared history altogether.
 *
 * Every call reads or writes the database, so none belongs on the main thread.
 */
@SingleIn(AppScope::class)
class TabHistoryStore @Inject constructor(
    context: Context,
) {
    private val helper = object : SQLiteOpenHelper(context, DATABASE, null, 1) {
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL("CREATE TABLE contributions (tabId TEXT NOT NULL, url TEXT NOT NULL, site TEXT NOT NULL, PRIMARY KEY (tabId, url))")
            db.execSQL("CREATE INDEX contributions_url ON contributions (url)")
            db.execSQL(
                "CREATE TABLE sandbox_history (sandbox TEXT NOT NULL, url TEXT NOT NULL, title TEXT NOT NULL, visits TEXT NOT NULL, " +
                    "PRIMARY KEY (sandbox, url))",
            )
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

        override fun onOpen(db: SQLiteDatabase) {
            db.execSQL("CREATE TABLE IF NOT EXISTS done (what TEXT NOT NULL PRIMARY KEY)")
        }
    }

    private val db get() = helper.writableDatabase

    private val _sandboxChanges = MutableStateFlow(0)

    /** Changes whenever any sandbox's history does. */
    val sandboxChanges: StateFlow<Int> = _sandboxChanges

    fun addContribution(tabId: String, url: String, site: String) {
        db.insertWithOnConflict("contributions", null, contribution(tabId, url, site), SQLiteDatabase.CONFLICT_IGNORE)
    }

    fun tabsWithContributions(): Set<String> = strings("SELECT DISTINCT tabId FROM contributions").toSet()

    /** The pages [tabId] put in the shared history, by the site they are on. */
    fun contributionsOf(tabId: String): Map<String, List<String>> {
        val bySite = mutableMapOf<String, MutableList<String>>()
        db.rawQuery("SELECT site, url FROM contributions WHERE tabId = ?", arrayOf(tabId)).use {
            while (it.moveToNext()) bySite.getOrPut(it.getString(0)) { mutableListOf() }.add(it.getString(1))
        }
        return bySite
    }

    fun isContributed(url: String): Boolean = strings("SELECT 1 FROM contributions WHERE url = ? LIMIT 1", url).isNotEmpty()

    /** Hands what [fromTabId] contributed on [site] to [toTabId]. */
    fun passOn(fromTabId: String, toTabId: String, site: String) {
        db.execSQL("UPDATE OR IGNORE contributions SET tabId = ? WHERE tabId = ? AND site = ?", arrayOf(toTabId, fromTabId, site))
        db.delete("contributions", "tabId = ? AND site = ?", arrayOf(fromTabId, site))
    }

    fun forget(tabId: String, url: String) {
        db.delete("contributions", "tabId = ? AND url = ?", arrayOf(tabId, url))
    }

    fun forgetTab(tabId: String) {
        db.delete("contributions", "tabId = ?", arrayOf(tabId))
    }

    fun forgetUrl(url: String) {
        db.delete("contributions", "url = ?", arrayOf(url))
    }

    fun forgetAllContributions() {
        db.delete("contributions", null, null)
    }

    /** True once the history from before tabs were remembered as contributing has been dealt with. */
    var oldHistoryRemoved: Boolean
        get() = strings("SELECT 1 FROM done WHERE what = ?", OLD_HISTORY).isNotEmpty()
        set(value) {
            if (value) db.execSQL("INSERT OR IGNORE INTO done (what) VALUES (?)", arrayOf(OLD_HISTORY)) else db.delete("done", null, null)
        }

    fun addSandboxVisits(sandbox: String, url: String, title: String, visits: List<LocalDateTime>) {
        val known = sandboxHistory(sandbox).firstOrNull { it.url == url }
        val values = ContentValues().apply {
            put("sandbox", sandbox)
            put("url", url)
            put("title", title.ifBlank { known?.title.orEmpty() })
            put("visits", (known?.visits.orEmpty() + visits).distinct().takeLast(MAX_VISITS).joinToString(SEPARATOR))
        }
        db.insertWithOnConflict("sandbox_history", null, values, SQLiteDatabase.CONFLICT_REPLACE)
        _sandboxChanges.value += 1
    }

    fun sandboxHistory(sandbox: String): List<SandboxVisit> {
        val pages = mutableListOf<SandboxVisit>()
        db.rawQuery("SELECT url, title, visits FROM sandbox_history WHERE sandbox = ?", arrayOf(sandbox)).use {
            while (it.moveToNext()) {
                val visits = it.getString(2).split(SEPARATOR).mapNotNull { time -> runCatching { LocalDateTime.parse(time) }.getOrNull() }
                pages.add(SandboxVisit(it.getString(0), it.getString(1), visits))
            }
        }
        return pages
    }

    fun sandboxesWithHistory(): Set<String> = strings("SELECT DISTINCT sandbox FROM sandbox_history").toSet()

    fun deleteSandboxHistory(sandbox: String) {
        db.delete("sandbox_history", "sandbox = ?", arrayOf(sandbox))
        _sandboxChanges.value += 1
    }

    private fun contribution(tabId: String, url: String, site: String) = ContentValues().apply {
        put("tabId", tabId)
        put("url", url)
        put("site", site)
    }

    private fun strings(query: String, vararg args: String): List<String> {
        val found = mutableListOf<String>()
        db.rawQuery(query, args).use { while (it.moveToNext()) found.add(it.getString(0)) }
        return found
    }

    private companion object {
        const val DATABASE = "ember_tab_history.db"
        const val SEPARATOR = ","
        const val OLD_HISTORY = "old history removed"

        // Enough to rank a page by how often and how lately it was visited.
        const val MAX_VISITS = 50
    }
}
