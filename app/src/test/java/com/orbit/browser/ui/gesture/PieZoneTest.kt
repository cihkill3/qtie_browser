package com.orbit.browser.ui.gesture

import com.orbit.browser.ui.gesture.PieZone.Side
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PieZoneTest {
    private val d = 2f
    private val w = 1000f
    private val h = 2000f
    private val c = PieZone.Config(true, false, true, 40, 65, 20, true)   // 오른쪽만, 800~1300px, 폭 40px

    @Test fun insideRight() = assertEquals(Side.RIGHT, PieZone.inZone(980f, 1000f, w, h, d, c))
    @Test fun edgeWidthBoundaryIncluded() = assertEquals(Side.RIGHT, PieZone.inZone(960f, 1000f, w, h, d, c))
    @Test fun justPastEdgeWidth() = assertNull(PieZone.inZone(959f, 1000f, w, h, d, c))
    @Test fun zoneTopBoundaryIncluded() = assertEquals(Side.RIGHT, PieZone.inZone(990f, 800f, w, h, d, c))
    @Test fun aboveZone() = assertNull(PieZone.inZone(990f, 799f, w, h, d, c))
    @Test fun zoneBottomBoundaryIncluded() = assertEquals(Side.RIGHT, PieZone.inZone(990f, 1300f, w, h, d, c))
    @Test fun belowZone() = assertNull(PieZone.inZone(990f, 1301f, w, h, d, c))
    @Test fun heightTwentyPercentOut() = assertNull(PieZone.inZone(990f, 400f, w, h, d, c))
    @Test fun leftOffByDefault() = assertNull(PieZone.inZone(10f, 1000f, w, h, d, c))
    @Test fun leftOn() = assertEquals(Side.LEFT, PieZone.inZone(10f, 1000f, w, h, d, c.copy(left = true)))
    @Test fun masterOff() = assertNull(PieZone.inZone(990f, 1000f, w, h, d, c.copy(on = false)))

    @Test fun normalizeClamps() {
        assertEquals(25 to 30, PieZone.normalize(10, 20))
        assertEquals(70 to 75, PieZone.normalize(90, 99))
        assertEquals(50 to 55, PieZone.normalize(50, 52))
        assertEquals(40 to 65, PieZone.normalize(40, 65))
    }

    @Test fun centerKeepsTouchWhenRoomy() {
        val g = PieZone.pieCenter(500f, 0f, 1000f, 300f, 240f)
        assertEquals(500f, g.cy, 0f); assertEquals(300f, g.radius, 0f)
    }
    @Test fun centerPushedFromTop() {
        val g = PieZone.pieCenter(100f, 0f, 1000f, 300f, 240f)
        assertEquals(300f, g.cy, 0f); assertEquals(300f, g.radius, 0f)
    }
    @Test fun centerPushedFromBottom() {
        val g = PieZone.pieCenter(990f, 0f, 1000f, 300f, 240f)
        assertEquals(700f, g.cy, 0f)
    }
    @Test fun radiusShrinksToMin() {
        val g = PieZone.pieCenter(100f, 0f, 520f, 300f, 240f)   // 높이 520 -> 반지름 260
        assertEquals(260f, g.radius, 0f); assertEquals(260f, g.cy, 0f)
    }
    @Test fun radiusNotBelowMinThenCentered() {
        val g = PieZone.pieCenter(100f, 0f, 400f, 300f, 240f)
        assertEquals(240f, g.radius, 0f); assertEquals(200f, g.cy, 0f)
    }

    @Test fun exclusionShortZoneKept() {
        val r = PieZone.exclusionRect(Side.RIGHT, 1000, 2000, c, d)!!      // 500px = 250dp > 200dp
        assertEquals(400, r.height); assertEquals(960, r.l); assertEquals(1000, r.r)
    }
    @Test fun exclusionCappedAt200dpCentered() {
        val r = PieZone.exclusionRect(Side.RIGHT, 1000, 2000, c, d)!!
        assertEquals(1050 - 200, r.t)
        assertTrue(r.height / d <= 200f)
    }
    @Test fun exclusionSmallZoneUntouched() {
        val r = PieZone.exclusionRect(Side.RIGHT, 1000, 2000, c.copy(start = 40, end = 45), d)!!
        assertEquals(100, r.height)
    }
    @Test fun exclusionOffSideIsNull() {
        assertNull(PieZone.exclusionRect(Side.LEFT, 1000, 2000, c, d))
        assertNull(PieZone.exclusionRect(Side.RIGHT, 1000, 2000, c.copy(on = false), d))
    }
    @Test fun exclusionLeftStartsAtZero() {
        val r = PieZone.exclusionRect(Side.LEFT, 1000, 2000, c.copy(left = true), d)!!
        assertEquals(0, r.l); assertEquals(40, r.r)
    }

    @Test fun draggedInward() {
        assertTrue(PieZone.draggedInward(Side.RIGHT, -30f, 5f, 20f))
        assertTrue(PieZone.draggedInward(Side.LEFT, 30f, -5f, 20f))
        assertTrue(!PieZone.draggedInward(Side.RIGHT, 30f, 0f, 20f))
        assertTrue(!PieZone.draggedInward(Side.RIGHT, -30f, 60f, 20f))
    }

    @Test fun halfCircleStartsAvoidEnds() {
        assertEquals(95f, PieZone.startDeg(Side.RIGHT), 0f)
        assertEquals(275f, PieZone.startDeg(Side.LEFT), 0f)
    }
}
