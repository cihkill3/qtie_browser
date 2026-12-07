package com.orbit.browser.browser.command

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 단위 시험 설정 확인용 예제 + 명령 ID 계약 (명세 5.6). */
class CommandTest {
    @Test fun idsAreUniqueAndStable() {
        val ids = Command.entries.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        Command.entries.forEach { assertEquals(it.name, it.id) }
    }

    @Test fun modNumbersMapBothWays() {
        assertEquals(Command.BACK, Command.fromModNumber(1))
        assertEquals(Command.FAST_BACK, Command.fromModNumber(31))
        assertEquals(Command.ADD_TO_LOCAL, Command.fromModNumber(101))
        // 넣지 않는 Mod 명령 (5.6)
        listOf(10, 13, 14, 19).forEach { assertNull(Command.fromModNumber(it)) }
    }

    @Test fun defaultMainRow() {
        assertEquals(listOf("PREVIOUS_TAB", "NEXT_TAB", "BACK", "FORWARD", "TAB_LIST", "FIND_IN_PAGE", "CLOSE_TAB", "SETTINGS"),
            Command.DEFAULT_MAIN_ROW.map { it.id })
        assertTrue(Command.DEFAULT_MAIN_ROW.size <= Command.MAX_PER_ROW)
        assertNull(Command.fromId("NOPE"))
    }
}
