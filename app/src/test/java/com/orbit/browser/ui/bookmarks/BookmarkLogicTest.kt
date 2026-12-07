package com.orbit.browser.ui.bookmarks

import com.orbit.browser.data.store.BookmarkNode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BookmarkLogicTest {
    private fun f(id: String, p: String?, pos: Int = 0) = BookmarkNode(id, p, true, id, null, pos)
    private fun b(id: String, p: String?) = BookmarkNode(id, p, false, id, "https://x/$id", 0)

    private val all = listOf(f("a", null), f("b", "a"), f("c", "b"), f("d", null, 1), b("k", "c"))

    @Test fun subtreeIncludesDescendants() {
        assertEquals(setOf("a", "b", "c", "k"), BookmarkLogic.subtreeIds(all, "a"))
    }

    @Test fun folderCannotMoveIntoOwnSubtree() {
        val ids = BookmarkLogic.moveTargets(all, "a", "Root").map { it.id }
        assertFalse("b" in ids || "c" in ids || "a" in ids)
        assertTrue("d" in ids)
    }

    @Test fun bookmarkTargetsExcludeCurrentParent() {
        val ids = BookmarkLogic.moveTargets(all, "k", "Root").map { it.id }
        assertFalse("c" in ids)
        assertTrue(null in ids && "a" in ids)
    }

    @Test fun breadcrumbAndReorder() {
        assertEquals("Root > a > b", BookmarkLogic.breadcrumb(listOf(all[0], all[1]), "Root"))
        assertEquals(listOf("y", "z", "x"), BookmarkLogic.reordered(listOf("x", "y", "z"), 0, 2))
    }

    @Test fun foldersFirstKeepsOrder() {
        val r = BookmarkLogic.foldersFirst(listOf(b("k", null), f("a", null), f("d", null)))
        assertEquals(listOf("a", "d", "k"), r.map { it.id })
    }

    @Test fun dropZoneMiddleIsInto() {
        assertEquals(BookmarkLogic.DropZone.INTO, BookmarkLogic.dropZone(150f, 100f, 100f))
        assertEquals(BookmarkLogic.DropZone.INTO, BookmarkLogic.dropZone(125f, 100f, 100f))
        assertEquals(BookmarkLogic.DropZone.INTO, BookmarkLogic.dropZone(175f, 100f, 100f))
    }

    @Test fun dropZoneEdgesReorder() {
        assertEquals(BookmarkLogic.DropZone.REORDER, BookmarkLogic.dropZone(110f, 100f, 100f))
        assertEquals(BookmarkLogic.DropZone.REORDER, BookmarkLogic.dropZone(190f, 100f, 100f))
        assertEquals(BookmarkLogic.DropZone.REORDER, BookmarkLogic.dropZone(50f, 100f, 100f))
        assertEquals(BookmarkLogic.DropZone.REORDER, BookmarkLogic.dropZone(150f, 100f, 0f))
    }

    @Test fun canDropIntoRules() {
        val a = all.first { it.id == "a" }
        val c = all.first { it.id == "c" }
        val d = all.first { it.id == "d" }
        val k = all.first { it.id == "k" }
        assertFalse(BookmarkLogic.canDropInto(all, "a", a))
        assertFalse(BookmarkLogic.canDropInto(all, "a", c))
        assertFalse(BookmarkLogic.canDropInto(all, "d", k))
        assertTrue(BookmarkLogic.canDropInto(all, "a", d))
        assertTrue(BookmarkLogic.canDropInto(all, "k", d))
    }
}
