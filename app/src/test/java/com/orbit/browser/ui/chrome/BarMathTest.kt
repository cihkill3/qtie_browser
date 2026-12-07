package com.orbit.browser.ui.chrome

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BarMathTest {
    @Test fun dirConfirmsAfterThreshold() {
        var s = BarMath.Dir(0f, 0)
        s = BarMath.accumulateDir(s, 3f, 10f); assertEquals(0, s.dir)
        s = BarMath.accumulateDir(s, 8f, 10f); assertEquals(1, s.dir)
    }

    @Test fun dirReversalNeedsThreshold() {
        var s = BarMath.Dir(0f, 0)
        s = BarMath.accumulateDir(s, 20f, 10f)
        s = BarMath.accumulateDir(s, -4f, 10f); assertEquals(1, s.dir)
        s = BarMath.accumulateDir(s, -8f, 10f); assertEquals(-1, s.dir)
    }

    @Test fun establishedDirNeedsBiggerReversal() {
        // W16: 위로 밀어 숨김이 정해진 뒤 손을 떼며 15px 흔들려도 방향이 뒤집히지 않는다.
        var s = BarMath.Dir(0f, 0)
        s = BarMath.accumulateDir(s, 300f, 10f, 60f); assertEquals(1, s.dir)
        s = BarMath.accumulateDir(s, -15f, 10f, 60f); assertEquals(1, s.dir)
        s = BarMath.accumulateDir(s, -50f, 10f, 60f); assertEquals(-1, s.dir)
        // 방향이 없을 때는 작은 한계
        var t = BarMath.Dir(0f, 0)
        t = BarMath.accumulateDir(t, -12f, 10f, 60f); assertEquals(-1, t.dir)
    }

    @Test fun clampOffset() {
        assertEquals(50f, BarMath.clampOffset(40f, 30f, 50f), 0f)
        assertEquals(0f, BarMath.clampOffset(10f, -30f, 50f), 0f)
        assertEquals(0f, BarMath.clampOffset(0f, 5f, 0f), 0f)
    }

    @Test fun settleTarget() {
        assertEquals(50f, BarMath.settleTarget(1, 5f, 50f), 0f)
        assertEquals(0f, BarMath.settleTarget(-1, 45f, 50f), 0f)
        assertEquals(50f, BarMath.settleTarget(0, 30f, 50f), 0f)
        assertEquals(0f, BarMath.settleTarget(0, 20f, 50f), 0f)
        assertEquals(0f, BarMath.settleTarget(1, 0f, 0f), 0f)
    }

    @Test fun shortPage() {
        assertTrue(BarMath.isShortPage(1000, 900, 150))
        assertFalse(BarMath.isShortPage(2000, 900, 150))
    }

    @Test fun trackingNeedsWebScrollAndVertical() {
        assertFalse(BarMath.shouldStartTracking(0f, 50f, 8f, false))
        assertFalse(BarMath.shouldStartTracking(60f, 20f, 8f, true))
        assertFalse(BarMath.shouldStartTracking(0f, 5f, 8f, true))
        assertTrue(BarMath.shouldStartTracking(2f, -20f, 8f, true))
        // W13: 맨 위에서 아래로 끌기는 WebView 스크롤 없이도 시작, 위로 끌기는 아님
        assertTrue(BarMath.shouldStartTracking(0f, 30f, 8f, false, pullDownAtTop = true))
        assertFalse(BarMath.shouldStartTracking(0f, -30f, 8f, false, pullDownAtTop = true))
        assertFalse(BarMath.shouldStartTracking(0f, 30f, 8f, false, pullDownAtTop = false))
        // W25-3: 스크롤할 것이 없는 문서는 스크롤을 기다리지 않고 위·아래 모두 따라간다
        assertTrue(BarMath.shouldStartTracking(0f, -30f, 8f, false, pullDownAtTop = false, free = true))
        assertTrue(BarMath.shouldStartTracking(0f, 30f, 8f, false, pullDownAtTop = false, free = true))
        assertFalse(BarMath.shouldStartTracking(40f, -30f, 8f, false, pullDownAtTop = false, free = true))
        assertFalse(BarMath.shouldStartTracking(0f, -5f, 8f, false, pullDownAtTop = false, free = true))
    }
}
