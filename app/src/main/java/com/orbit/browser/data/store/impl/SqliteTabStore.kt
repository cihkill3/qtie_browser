package com.orbit.browser.data.store.impl

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import com.orbit.browser.data.BrowserDb
import com.orbit.browser.data.store.NavEntry
import com.orbit.browser.data.store.ReplayPolicy
import com.orbit.browser.data.store.SessionRecord
import com.orbit.browser.data.store.TabKind
import com.orbit.browser.data.store.TabRecord
import com.orbit.browser.data.store.TabStore

class SqliteTabStore(private val helper: BrowserDb) : TabStore {

    private val db: SQLiteDatabase get() = helper.writableDatabase

    private inline fun <T> tx(block: (SQLiteDatabase) -> T): T {
        val d = db
        d.beginTransaction()
        try {
            val r = block(d)
            d.setTransactionSuccessful()
            return r
        } finally {
            d.endTransaction()
        }
    }

    override fun loadSession(): SessionRecord? {
        val d = db
        var version = 0
        var selected: String? = null
        var savedAt = 0L
        val found = d.rawQuery(
            "SELECT schema_version, selected_tab_id, saved_at FROM session WHERE id = 1", null
        ).use { c ->
            if (!c.moveToFirst()) false else {
                version = c.getInt(0); selected = c.getString(1); savedAt = c.getLong(2); true
            }
        }
        if (!found) return null

        val entries = HashMap<String, MutableList<NavEntry>>()
        d.rawQuery(
            "SELECT tab_id, id, url, title, replay_policy FROM nav_entries ORDER BY tab_id, position",
            null
        ).use { c ->
            while (c.moveToNext()) {
                val policy = runCatching { ReplayPolicy.valueOf(c.getString(4)) }
                    .getOrDefault(ReplayPolicy.SAFE_GET)
                entries.getOrPut(c.getString(0)) { ArrayList() }
                    .add(NavEntry(c.getString(1), c.getString(2), c.getString(3).orEmpty(), policy))
            }
        }
        val tabs = ArrayList<TabRecord>()
        d.rawQuery(
            "SELECT id, position, kind, current_index, last_access_at FROM tabs ORDER BY position",
            null
        ).use { c ->
            while (c.moveToNext()) {
                // 잘못된 탭 하나는 건너뛰고 나머지는 살린다 (7.4).
                val kind = runCatching { TabKind.valueOf(c.getString(2)) }.getOrNull() ?: continue
                val id = c.getString(0)
                val list = entries[id].orEmpty()
                val idx = if (list.isEmpty()) 0 else c.getInt(3).coerceIn(0, list.size - 1)
                tabs.add(TabRecord(id, c.getInt(1), kind, list, idx, c.getLong(4)))
            }
        }
        return SessionRecord(version, selected, savedAt, tabs)
    }

    override fun saveSession(session: SessionRecord) = tx { d ->
        d.delete("nav_entries", null, null)
        d.delete("tabs", null, null)
        session.tabs.forEachIndexed { i, t -> insertTab(d, t, i) }
        writeSession(d, session.schemaVersion, session.selectedTabId, session.savedAt)
    }

    override fun upsertTab(tab: TabRecord) = tx { d ->
        val existing = d.rawQuery("SELECT position FROM tabs WHERE id = ?", arrayOf(tab.id))
            .use { if (it.moveToFirst()) it.getInt(0) else null }
        val pos = existing ?: d.rawQuery("SELECT COALESCE(MAX(position) + 1, 0) FROM tabs", null)
            .use { it.moveToFirst(); it.getInt(0) }
        deleteTab(d, tab.id)
        insertTab(d, tab, pos)
        ensureSession(d)
    }

    override fun removeTab(tabId: String) = tx { d ->
        deleteTab(d, tabId)
        d.execSQL("UPDATE session SET selected_tab_id = NULL WHERE selected_tab_id = ?", arrayOf<Any>(tabId))
    }

    override fun reorderTabs(tabIdsInOrder: List<String>) = tx { d ->
        tabIdsInOrder.forEachIndexed { i, id ->
            d.execSQL("UPDATE tabs SET position = ? WHERE id = ?", arrayOf<Any>(i, id))
        }
    }

    override fun setSelectedTab(tabId: String?) = tx { d ->
        ensureSession(d)
        d.execSQL(
            "UPDATE session SET selected_tab_id = ?, saved_at = ? WHERE id = 1",
            arrayOf<Any?>(tabId, System.currentTimeMillis())
        )
    }

    override fun clear(): Unit = tx { d ->
        d.delete("nav_entries", null, null)
        d.delete("tabs", null, null)
        d.delete("session", null, null); Unit
    }

    private fun deleteTab(d: SQLiteDatabase, id: String) {
        d.delete("nav_entries", "tab_id = ?", arrayOf(id))
        d.delete("tabs", "id = ?", arrayOf(id))
    }

    private fun insertTab(d: SQLiteDatabase, t: TabRecord, position: Int) {
        d.insertOrThrow("tabs", null, ContentValues().apply {
            put("id", t.id)
            put("position", position)
            put("kind", t.kind.name)
            put("current_index", t.currentIndex)
            put("last_access_at", t.lastAccessAt)
        })
        t.entries.forEachIndexed { i, e ->
            d.insertOrThrow("nav_entries", null, ContentValues().apply {
                put("id", e.id)
                put("tab_id", t.id)
                put("position", i)
                put("url", e.url)
                put("title", e.title)
                put("replay_policy", e.replayPolicy.name)
            })
        }
    }

    private fun writeSession(d: SQLiteDatabase, version: Int, selected: String?, savedAt: Long) {
        d.insertWithOnConflict("session", null, ContentValues().apply {
            put("id", 1)
            put("schema_version", version)
            put("selected_tab_id", selected)
            put("saved_at", savedAt)
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    private fun ensureSession(d: SQLiteDatabase) {
        val has = d.rawQuery("SELECT 1 FROM session WHERE id = 1", null).use { it.moveToFirst() }
        if (!has) writeSession(d, SCHEMA_VERSION, null, System.currentTimeMillis())
    }

    companion object {
        const val SCHEMA_VERSION = 1
    }
}
