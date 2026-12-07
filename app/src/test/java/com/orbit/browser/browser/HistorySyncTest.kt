package com.orbit.browser.browser

import com.orbit.browser.data.store.NavEntry
import org.junit.Assert.assertEquals
import org.junit.Test

class HistorySyncTest {
    private fun e(u: String) = NavEntry(u, "https://$u/", u)
    private fun urls(l: List<NavEntry>) = l.map { it.id }

    @Test fun restoredTabKeepsVirtualEntriesAroundSingleStackItem() {
        val h = listOf(e("a"), e("b"), e("c"), e("d"))
        // 재시작 후 c만 연 상태: 스택 [c], 앞 a,b 가상, 뒤 d 가상
        val s = HistorySync.merge(h, 2, listOf(e("d")), listOf(e("c")), 0, grew = false)
        assertEquals(listOf("a", "b", "c", "d"), urls(s.history))
        assertEquals(2, s.index)
        assertEquals(2, s.stackBase)
        assertEquals(listOf("d"), urls(s.virtualAfter))
    }

    @Test fun newLinkDropsVirtualForward() {
        val h = listOf(e("a"), e("b"), e("c"), e("d"))
        val s = HistorySync.merge(h, 2, listOf(e("d")), listOf(e("c"), e("x")), 1, grew = true)
        assertEquals(listOf("a", "b", "c", "x"), urls(s.history))
        assertEquals(3, s.index)
        assertEquals(emptyList<String>(), urls(s.virtualAfter))
    }

    @Test fun windowKeepsTwentyAroundCurrent() {
        val stack = (0 until 30).map { e("p$it") }
        val s = HistorySync.merge(emptyList(), 0, emptyList(), stack, 29, grew = true)
        assertEquals(20, s.history.size)
        assertEquals("p10", s.history.first().id)
        assertEquals(19, s.index)
        assertEquals(-10, s.stackBase)
    }
}
