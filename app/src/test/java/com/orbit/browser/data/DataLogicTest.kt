package com.orbit.browser.data

import com.orbit.browser.data.store.BookmarkNode
import com.orbit.browser.data.store.impl.BookmarkRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class DataLogicTest {
    @Test fun windowSmall() {
        assertEquals(HistoryWindow.Range(0, 5, 3), HistoryWindow.range(5, 3))
    }

    @Test fun windowMiddleOf25() {
        assertEquals(HistoryWindow.Range(0, 20, 12), HistoryWindow.range(25, 12))
        assertEquals(HistoryWindow.Range(5, 25, 19), HistoryWindow.range(25, 24))
        assertEquals(HistoryWindow.Range(0, 20, 19), HistoryWindow.range(25, 19))
        assertEquals(HistoryWindow.Range(1, 21, 19), HistoryWindow.range(25, 20))
    }

    @Test fun windowBoundaries() {
        assertEquals(HistoryWindow.Range(0, 20, 0), HistoryWindow.range(20, 0))
        assertEquals(HistoryWindow.Range(0, 20, 19), HistoryWindow.range(20, 19))
        assertEquals(HistoryWindow.Range(0, 1, 0), HistoryWindow.range(1, 0))
        assertEquals(HistoryWindow.Range(0, 0, 0), HistoryWindow.range(0, 0))
        val w = HistoryWindow.window((0 until 25).toList(), 24)
        assertEquals(20, w.entries.size)
        assertEquals(24, w.entries[w.currentIndex])
    }

    @Test fun pushNewDropsForward() {
        val w = HistoryWindow.pushNew(listOf("a", "b", "c", "d"), 1, "x")
        assertEquals(listOf("a", "b", "x"), w.entries)
        assertEquals(2, w.currentIndex)
        val full = HistoryWindow.pushNew((0 until 20).map { "p$it" }, 19, "n")
        assertEquals(20, full.entries.size)
        assertEquals("n", full.entries[full.currentIndex])
        assertEquals("p1", full.entries[0])
        assertEquals(listOf("n"), HistoryWindow.pushNew(emptyList<String>(), 0, "n").entries)
    }

    private fun f(id: String, p: String?) = BookmarkNode(id, p, true, id, null, 0)
    private fun b(id: String, p: String?) = BookmarkNode(id, p, false, id, "http://$id", 0)

    @Test fun cycleDetection() {
        val parents = mapOf<String, String?>("a" to null, "b" to "a", "c" to "b")
        assertTrue(BookmarkRules.wouldCycle(parents, "a", "c"))
        assertTrue(BookmarkRules.wouldCycle(parents, "a", "a"))
        assertTrue(BookmarkRules.wouldCycle(parents, "b", "c"))
        assertFalse(BookmarkRules.wouldCycle(parents, "c", "a"))
        assertFalse(BookmarkRules.wouldCycle(parents, "c", null))
    }

    @Test fun validateRejectsBad() {
        BookmarkRules.validate(listOf(f("a", null), b("x", "a")))
        assertThrows(IllegalArgumentException::class.java) {
            BookmarkRules.validate(listOf(f("a", "b"), f("b", "a")))
        }
        assertThrows(IllegalArgumentException::class.java) {
            BookmarkRules.validate(listOf(b("x", "nope")))
        }
        assertThrows(IllegalArgumentException::class.java) {
            BookmarkRules.validate(listOf(b("p", null), b("x", "p")))
        }
    }

    @Test fun subtreeAndOrdering() {
        val nodes = listOf(f("a", null), f("b", "a"), b("c", "b"), b("d", null))
        assertEquals(setOf("a", "b", "c"), BookmarkRules.subtreeIds(nodes, "a"))
        assertEquals(listOf("x", "n", "y"), BookmarkRules.insertAt(listOf("x", "y"), "n", 1))
        assertEquals(listOf("y", "x", "z"), BookmarkRules.reorderIds(listOf("x", "y", "z"), listOf("y", "x", "q")))
    }
}
