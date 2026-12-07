package com.orbit.browser.ui.gesture

import com.orbit.browser.ui.gesture.GestureLogic.Swipe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GestureLogicTest {

    @Test fun swipeLeftIsNext() = assertEquals(Swipe.NEXT, GestureLogic.classifySwipe(-100f, 10f, 20f))
    @Test fun swipeRightIsPrevious() = assertEquals(Swipe.PREVIOUS, GestureLogic.classifySwipe(100f, -20f, 20f))
    @Test fun shortIsNone() = assertEquals(Swipe.NONE, GestureLogic.classifySwipe(15f, 0f, 20f))
    @Test fun verticalIsNone() = assertEquals(Swipe.NONE, GestureLogic.classifySwipe(60f, 50f, 20f))
    @Test fun exactlyTwiceIsSwipe() = assertEquals(Swipe.NEXT, GestureLogic.classifySwipe(-80f, 40f, 20f))

    // 왼쪽 손잡이: start 0, sweep 100, 칸 4개 => 25도씩
    private fun slot(dx: Float, dy: Float) = GestureLogic.pieSlot(dx, dy, 4, 0f, 100f, 20f, 100f)

    @Test fun pieRightIsFirst() = assertEquals(0, slot(60f, -5f))
    @Test fun pieUpIsLast() = assertEquals(3, slot(2f, -60f))
    @Test fun pieMiddle() = assertEquals(1, slot(45f, -45f))
    @Test fun pieBelowIsNone() = assertEquals(-1, slot(50f, 30f))
    @Test fun pieInsideInnerIsNone() = assertEquals(-1, slot(5f, -5f))
    @Test fun pieOutsideOuterIsNone() = assertEquals(-1, slot(150f, -10f))
    @Test fun pieBeyondSweepIsNone() = assertEquals(-1, slot(-60f, -5f))
    @Test fun pieEmptyIsNone() = assertEquals(-1, GestureLogic.pieSlot(50f, -5f, 0, 0f, 100f, 20f, 100f))

    private fun pts(vararg p: Float): List<Pair<Float, Float>> = p.toList().chunked(2).map { it[0] to it[1] }

    @Test fun dirRight() = assertEquals("R", GestureLogic.directions(pts(0f, 0f, 20f, 2f, 50f, 3f, 90f, 5f), 32f))
    @Test fun dirDownRight() = assertEquals("DR", GestureLogic.directions(pts(0f, 0f, 2f, 40f, 5f, 80f, 50f, 82f, 100f, 85f), 32f))
    @Test fun dirTooShortIsEmpty() = assertEquals("", GestureLogic.directions(pts(0f, 0f, 10f, 5f, 20f, 8f), 32f))
    @Test fun dirMergesSame() = assertEquals("L", GestureLogic.directions(pts(100f, 0f, 60f, 0f, 20f, 0f, -20f, 0f), 32f))
    @Test fun dirMaxThree() = assertEquals("RDL", GestureLogic.directions(
        pts(0f, 0f, 40f, 0f, 40f, 40f, 0f, 40f, 0f, 0f), 32f))
    @Test fun dirSinglePoint() = assertEquals("", GestureLogic.directions(pts(1f, 1f), 32f))

    @Test fun validGesture() {
        assertTrue(GestureLogic.isValidGesture("DR"))
        assertFalse(GestureLogic.isValidGesture(""))
        assertFalse(GestureLogic.isValidGesture("UDLR"))
        assertFalse(GestureLogic.isValidGesture("X"))
    }
}
