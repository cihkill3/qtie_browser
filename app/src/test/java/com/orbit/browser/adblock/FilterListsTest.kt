package com.orbit.browser.adblock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FilterListsTest {
    @Test fun everyCatalogListHasDisplayName() {
        val ids = FilterLists.CATALOG.map { it.id }.toSet()
        val shown = FilterLists.DISPLAY.map { it.id }.toSet()
        assertEquals(ids, shown)
        assertEquals(FilterLists.DISPLAY.size, shown.size)
    }

    @Test fun orderedGroupsAreContiguous() {
        val groups = FilterLists.ordered.map { FilterLists.group(it) }
        val seen = mutableListOf<String>()
        for (g in groups) if (seen.lastOrNull() != g) { assertFalse("묶음이 흩어짐: $g", g in seen); seen.add(g) }
    }

    @Test fun defaultOnListsForNewInstalls() {
        // W26: 새 설치에서 켜지는 목록. uBlock filters 계열 3개·QTie(D-05), 터키어·러시아어 3개는 꺼져 있다
        assertEquals(
            setOf("ubo-badware", "ubo-unbreak", "easylist", "easyprivacy", "peter-lowe", "adguard-mobile", "list-kr"),
            FilterLists.defaultIds
        )
    }

    @Test fun qtieExtraIsOffByDefault() {
        val q = FilterLists.byId("qtie-mobile-extra")!!
        assertFalse(q.defaultOn)
        assertEquals("APP_APPROVED", q.trust)
        assertEquals("https://raw.githubusercontent.com/cihkill3/qtie-filters/main/mobile-extra.txt", q.url)
    }

    @Test fun renamedListIdsMoveToCurrentOnes() {
        // W28: Qrbit → QTie. 예전 id는 카탈로그에 없고, 저장된 선택·백업의 예전 id는 새 id로 옮긴다
        assertEquals(null, FilterLists.byId("qrbit-mobile-extra"))
        assertEquals("qtie-mobile-extra", FilterLists.currentId("qrbit-mobile-extra"))
        assertEquals("easylist", FilterLists.currentId("easylist"))
        assertEquals(
            setOf("easylist", "qtie-mobile-extra"),
            FilterLists.currentIds(listOf("easylist", "qrbit-mobile-extra", "qtie-mobile-extra"))
        )
        for ((old, new) in FilterLists.RENAMED_IDS) {
            assertEquals(null, FilterLists.byId(old)); assertTrue(FilterLists.byId(new) != null)
        }
    }
}
