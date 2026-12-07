package com.orbit.browser.data.store.impl

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import com.orbit.browser.data.BrowserDb
import com.orbit.browser.data.store.LocalItem
import com.orbit.browser.data.store.LocalItemStore
import java.util.UUID

class SqliteLocalItemStore(private val helper: BrowserDb) : LocalItemStore {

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

    override fun all(): List<LocalItem> {
        val out = ArrayList<LocalItem>()
        db.rawQuery("SELECT id, title, url, position FROM local_items ORDER BY position", null).use { c ->
            while (c.moveToNext()) {
                out.add(LocalItem(c.getString(0), c.getString(1).orEmpty(), c.getString(2), c.getInt(3)))
            }
        }
        return out
    }

    override fun add(title: String, url: String): LocalItem = tx { d ->
        val pos = d.rawQuery("SELECT COALESCE(MAX(position) + 1, 0) FROM local_items", null)
            .use { it.moveToFirst(); it.getInt(0) }
        val item = LocalItem(UUID.randomUUID().toString(), title, url, pos)
        insert(d, item)
        item
    }

    override fun update(id: String, title: String, url: String): Boolean = tx { d ->
        d.update("local_items", ContentValues().apply {
            put("title", title)
            put("url", url)
        }, "id = ?", arrayOf(id)) > 0
    }

    override fun remove(id: String): Boolean = tx { d ->
        d.delete("local_items", "id = ?", arrayOf(id)) > 0
    }

    override fun reorder(idsInOrder: List<String>) = tx { d ->
        val current = ArrayList<String>()
        d.rawQuery("SELECT id FROM local_items ORDER BY position", null).use {
            while (it.moveToNext()) current.add(it.getString(0))
        }
        BookmarkRules.reorderIds(current, idsInOrder).forEachIndexed { i, id ->
            d.execSQL("UPDATE local_items SET position = ? WHERE id = ?", arrayOf<Any>(i, id))
        }
    }

    override fun replaceAll(items: List<LocalItem>) = tx { d ->
        d.delete("local_items", null, null)
        items.forEachIndexed { i, item -> insert(d, item.copy(position = i)) }
    }

    private fun insert(d: SQLiteDatabase, item: LocalItem) {
        d.insertOrThrow("local_items", null, ContentValues().apply {
            put("id", item.id)
            put("title", item.title)
            put("url", item.url)
            put("position", item.position)
        })
    }
}
