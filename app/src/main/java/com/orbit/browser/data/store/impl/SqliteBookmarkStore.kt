package com.orbit.browser.data.store.impl

import android.content.ContentValues
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import com.orbit.browser.data.BrowserDb
import com.orbit.browser.data.store.BookmarkNode
import com.orbit.browser.data.store.BookmarkStore
import java.util.UUID

class SqliteBookmarkStore(private val helper: BrowserDb) : BookmarkStore {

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

    private fun read(c: Cursor) = BookmarkNode(
        id = c.getString(0),
        parentId = c.getString(1),
        isFolder = c.getInt(2) != 0,
        title = c.getString(3).orEmpty(),
        url = c.getString(4),
        position = c.getInt(5),
        createdAt = c.getLong(6),
    )

    private fun query(d: SQLiteDatabase, where: String?, args: Array<String>?, order: String): List<BookmarkNode> {
        val out = ArrayList<BookmarkNode>()
        d.rawQuery(
            "SELECT id, parent_id, is_folder, title, url, position, created FROM bookmarks" +
                (if (where != null) " WHERE $where" else "") + " ORDER BY $order", args
        ).use { while (it.moveToNext()) out.add(read(it)) }
        return out
    }

    override fun children(parentId: String?): List<BookmarkNode> =
        if (parentId == null) query(db, "parent_id IS NULL", null, "position, created")
        else query(db, "parent_id = ?", arrayOf(parentId), "position, created")

    override fun all(): List<BookmarkNode> = query(db, null, null, "position, created")

    override fun get(id: String): BookmarkNode? =
        query(db, "id = ?", arrayOf(id), "id").firstOrNull()

    override fun path(id: String): List<BookmarkNode> {
        val out = ArrayList<BookmarkNode>()
        var cur: String? = id
        val seen = HashSet<String>()
        while (cur != null && seen.add(cur)) {
            val n = get(cur) ?: break
            out.add(n)
            cur = n.parentId
        }
        out.reverse()
        return out
    }

    override fun isBookmarked(url: String): Boolean = findByUrl(url) != null

    override fun findByUrl(url: String): BookmarkNode? =
        query(db, "url = ? AND is_folder = 0", arrayOf(url), "created DESC").firstOrNull()

    override fun addBookmark(parentId: String?, title: String, url: String): BookmarkNode =
        add(parentId, title, url, false)

    override fun addFolder(parentId: String?, title: String): BookmarkNode =
        add(parentId, title, null, true)

    private fun add(parentId: String?, title: String, url: String?, folder: Boolean): BookmarkNode = tx { d ->
        if (parentId != null) {
            val p = query(d, "id = ?", arrayOf(parentId), "id").firstOrNull()
            require(p != null && p.isFolder) { "parent is not a folder" }
        }
        val pos = d.rawQuery(
            "SELECT COALESCE(MAX(position) + 1, 0) FROM bookmarks WHERE " +
                if (parentId == null) "parent_id IS NULL" else "parent_id = ?",
            if (parentId == null) null else arrayOf(parentId)
        ).use { it.moveToFirst(); it.getInt(0) }
        val n = BookmarkNode(UUID.randomUUID().toString(), parentId, folder, title, url, pos, System.currentTimeMillis())
        insert(d, n)
        n
    }

    override fun update(id: String, title: String, url: String?): Boolean = tx { d ->
        val n = query(d, "id = ?", arrayOf(id), "id").firstOrNull() ?: return@tx false
        val cv = ContentValues().apply {
            put("title", title)
            if (!n.isFolder) put("url", url ?: n.url)
        }
        d.update("bookmarks", cv, "id = ?", arrayOf(id)) > 0
    }

    override fun move(id: String, newParentId: String?, position: Int): Boolean = tx { d ->
        val nodes = query(d, null, null, "position, created")
        val node = nodes.firstOrNull { it.id == id } ?: return@tx false
        if (newParentId != null) {
            val p = nodes.firstOrNull { it.id == newParentId } ?: return@tx false
            if (!p.isFolder) return@tx false
        }
        if (BookmarkRules.wouldCycle(nodes.associate { it.id to it.parentId }, id, newParentId)) return@tx false
        val oldSiblings = nodes.filter { it.parentId == node.parentId && it.id != id }.map { it.id }
        val newSiblings = nodes.filter { it.parentId == newParentId }.map { it.id }
        d.execSQL("UPDATE bookmarks SET parent_id = ? WHERE id = ?", arrayOf<Any?>(newParentId, id))
        if (node.parentId != newParentId) renumber(d, oldSiblings)
        renumber(d, BookmarkRules.insertAt(newSiblings, id, position))
        true
    }

    override fun reorder(parentId: String?, idsInOrder: List<String>) = tx { d ->
        val current = (if (parentId == null) query(d, "parent_id IS NULL", null, "position, created")
        else query(d, "parent_id = ?", arrayOf(parentId), "position, created")).map { it.id }
        renumber(d, BookmarkRules.reorderIds(current, idsInOrder))
    }

    override fun delete(id: String): Boolean = tx { d ->
        val nodes = query(d, null, null, "position, created")
        val node = nodes.firstOrNull { it.id == id } ?: return@tx false
        val ids = BookmarkRules.subtreeIds(nodes, id)
        for (x in ids) d.delete("bookmarks", "id = ?", arrayOf(x))
        renumber(d, nodes.filter { it.parentId == node.parentId && it.id !in ids }.map { it.id })
        true
    }

    override fun replaceAll(nodes: List<BookmarkNode>) {
        BookmarkRules.validate(nodes) // 트랜잭션 전에 검사: 실패하면 기존 데이터 그대로
        tx { d ->
            d.delete("bookmarks", null, null)
            for (n in nodes) insert(d, n)
        }
    }

    private fun renumber(d: SQLiteDatabase, ids: List<String>) {
        ids.forEachIndexed { i, x ->
            d.execSQL("UPDATE bookmarks SET position = ? WHERE id = ?", arrayOf<Any>(i, x))
        }
    }

    private fun insert(d: SQLiteDatabase, n: BookmarkNode) {
        d.insertOrThrow("bookmarks", null, ContentValues().apply {
            put("id", n.id)
            put("parent_id", n.parentId)
            put("is_folder", if (n.isFolder) 1 else 0)
            put("title", n.title)
            put("url", if (n.isFolder) null else n.url)
            put("position", n.position)
            put("created", n.createdAt)
        })
    }
}
