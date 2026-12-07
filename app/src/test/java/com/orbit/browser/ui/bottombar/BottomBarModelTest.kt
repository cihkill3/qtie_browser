package com.orbit.browser.ui.bottombar

import com.orbit.browser.browser.command.Command
import org.junit.Assert.*
import org.junit.Test

class BottomBarModelTest {
    // 기본 줄이 바뀌어도(W26) 시험이 흔들리지 않게 여섯 개짜리 줄을 직접 준다
    private fun model() = BottomBarModel(
        listOf(Command.BACK, Command.FORWARD, Command.NEW_TAB, Command.RELOAD, Command.TAB_LIST, Command.SETTINGS), emptyList()
    )

    @Test fun addRespectsMaxAndDuplicates() {
        val m = model()
        assertFalse(m.add(Command.BACK, false))
        assertTrue(m.add(Command.HOME, false))
        assertTrue(m.add(Command.SHARE, false))
        assertEquals(8, m.main.size)
        assertFalse(m.add(Command.PRINT, false))
        assertTrue(m.add(Command.PRINT, true))
    }

    @Test fun switchRowCommandRejected() {
        assertFalse(model().add(Command.SWITCH_BAR_ROW, true))
        assertFalse(model().available().contains(Command.SWITCH_BAR_ROW))
    }

    @Test fun moveAndRemove() {
        val m = model()
        m.move(0, 2, false)
        assertEquals(Command.NEW_TAB, m.main[1])
        assertEquals(Command.BACK, m.main[2])
        m.removeAt(0, false)
        assertEquals(5, m.main.size)
    }

    @Test fun emptyMainCannotSave() {
        val m = model()
        repeat(6) { m.removeAt(0, false) }
        assertFalse(m.canSave())
        m.reset()
        assertTrue(m.canSave())
        assertTrue(m.sub.isEmpty())
        // 기본값 복원 = 배포판 기본 줄 (W26)
        assertEquals(Command.DEFAULT_MAIN_ROW, m.main.toList())
    }
}
