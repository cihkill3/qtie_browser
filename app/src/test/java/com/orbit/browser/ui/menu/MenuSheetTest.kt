package com.orbit.browser.ui.menu

import com.orbit.browser.browser.command.Command
import com.orbit.browser.ui.MenuSheet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MenuSheetTest {
    @Test fun noDuplicates() {
        assertEquals(MenuSheet.FIXED_COMMANDS.size, MenuSheet.FIXED_COMMANDS.toSet().size)
    }

    @Test fun startsWithNewTabEndsWithExit() {
        // W4: 맨 위는 웹 다크 모드 전환, 그다음 새 탭
        assertEquals(Command.TOGGLE_DARK_WEB, MenuSheet.FIXED_COMMANDS.first())
        assertEquals(Command.NEW_TAB, MenuSheet.FIXED_COMMANDS[1])
        assertEquals(Command.EXIT, MenuSheet.FIXED_COMMANDS.last())
        assertTrue(Command.SWITCH_BAR_ROW in MenuSheet.FIXED_COMMANDS)
    }
}
