package com.orbit.browser.ui.gesture

import com.orbit.browser.ui.gesture.TapDrag.Companion.CANCEL
import com.orbit.browser.ui.gesture.TapDrag.Companion.DOWN
import com.orbit.browser.ui.gesture.TapDrag.Companion.MOVE
import com.orbit.browser.ui.gesture.TapDrag.Companion.POINTER_DOWN
import com.orbit.browser.ui.gesture.TapDrag.Companion.UP
import com.orbit.browser.ui.gesture.TapDrag.Out
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TapDragTest {
    private fun d() = TapDrag(intervalMs = 300, nearPx = 80f, movePx = 50f, slopPx = 20f)
    private fun tap(g: TapDrag, x: Float, y: Float, t: Long) {
        assertEquals(Out.PASS, g.on(DOWN, x, y, t, true)); assertEquals(Out.PASS, g.on(UP, x, y, t + 80, true))
    }

    @Test fun tapThenDragDraws() {
        val g = d(); tap(g, 500f, 800f, 0)
        assertEquals(Out.HOLD, g.on(DOWN, 510f, 805f, 200, true))
        assertEquals(Out.HOLD, g.on(MOVE, 530f, 805f, 220, true))
        assertEquals(Out.START, g.on(MOVE, 600f, 805f, 240, true))
        assertEquals(Out.MOVE, g.on(MOVE, 700f, 805f, 260, true))
        assertEquals(Out.END, g.on(UP, 700f, 805f, 300, true))
    }

    @Test fun doubleTapWithoutMoveGoesToPage() {
        val g = d(); tap(g, 500f, 800f, 0)
        assertEquals(Out.HOLD, g.on(DOWN, 505f, 800f, 180, true))
        assertEquals(Out.REPLAY, g.on(UP, 505f, 800f, 250, true))
    }

    @Test fun tooLateOrFarIsNormalTouch() {
        val g = d(); tap(g, 500f, 800f, 0)
        assertEquals(Out.PASS, g.on(DOWN, 500f, 800f, 500, true))       // 간격 초과
        g.on(UP, 500f, 800f, 560, true)
        assertEquals(Out.PASS, g.on(DOWN, 800f, 800f, 700, true))       // 멀리
    }

    @Test fun linkTapCancels() {
        val g = d(); tap(g, 500f, 800f, 0)
        g.cancelSequence()
        assertEquals(Out.PASS, g.on(DOWN, 500f, 800f, 150, true))
    }

    @Test fun dragFirstIsNotATap() {
        val g = d()
        g.on(DOWN, 500f, 800f, 0, true); g.on(MOVE, 500f, 900f, 40, true); g.on(UP, 500f, 900f, 90, true)
        assertEquals(Out.PASS, g.on(DOWN, 500f, 900f, 150, true))
    }

    @Test fun secondFingerReleasesHoldForPinch() {
        val g = d(); tap(g, 500f, 800f, 0)
        assertEquals(Out.HOLD, g.on(DOWN, 500f, 800f, 150, true))
        assertEquals(Out.REPLAY, g.on(POINTER_DOWN, 500f, 800f, 170, true))
        assertEquals(Out.PASS, g.on(MOVE, 520f, 800f, 190, true))
    }

    @Test fun secondFingerWhileDrawingAborts() {
        val g = d(); tap(g, 500f, 800f, 0)
        g.on(DOWN, 500f, 800f, 150, true); assertEquals(Out.START, g.on(MOVE, 600f, 800f, 170, true))
        assertEquals(Out.ABORT, g.on(POINTER_DOWN, 600f, 800f, 190, true))
        assertEquals(Out.HOLD, g.on(MOVE, 620f, 800f, 200, true))
        assertEquals(Out.HOLD, g.on(UP, 620f, 800f, 220, true))
    }

    @Test fun holdingStillReleasesToPage() {
        val g = d(); tap(g, 500f, 800f, 0)
        g.on(DOWN, 500f, 800f, 150, true)
        assertFalse(g.onTimeout(300))
        assertTrue(g.onTimeout(150 + TapDrag.HOLD_MS))
        assertEquals(Out.PASS, g.on(MOVE, 505f, 800f, 700, true))
    }

    @Test fun disabledPassesEverything() {
        val g = d(); g.on(DOWN, 500f, 800f, 0, false); g.on(UP, 500f, 800f, 80, false)
        assertEquals(Out.PASS, g.on(DOWN, 500f, 800f, 150, false))
        assertEquals(Out.PASS, g.on(CANCEL, 500f, 800f, 160, false))
    }
}
