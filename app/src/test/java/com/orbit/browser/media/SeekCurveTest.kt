package com.orbit.browser.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SeekCurveTest {
    private val p = SeekCurve.Params()

    @Test fun gainByVelocity() {
        val gm = 2.0
        assertEquals(0.05, SeekCurve.gain(0.0, gm, p), 1e-9)
        assertEquals(0.05, SeekCurve.gain(150.0, gm, p), 1e-9)
        assertEquals(gm, SeekCurve.gain(1500.0, gm, p), 1e-9)
        assertEquals(gm, SeekCurve.gain(9000.0, gm, p), 1e-9)
        var prev = 0.0
        for (v in 0..2000 step 50) { val g = SeekCurve.gain(v.toDouble(), gm, p); assertTrue(g >= prev); prev = g }
        val mid = SeekCurve.gain(825.0, gm, p)
        assertEquals((0.05 + gm) / 2, mid, 1e-9)   // smoothstep 중간
    }

    @Test fun gMaxBounds() {
        assertEquals(0.3, SeekCurve.gMax(30.0, 360.0, 1.0, p), 1e-9)       // 하한
        assertEquals(3.0, SeekCurve.gMax(7200.0, 360.0, 1.0, p), 1e-9)     // 상한
        assertEquals(600.0 / 288, SeekCurve.gMax(600.0, 360.0, 1.0, p), 1e-9)
        assertEquals(1.5, SeekCurve.gMax(7200.0, 360.0, 0.5, p), 1e-9)     // 감도는 상한 뒤에 곱한다
        assertEquals(6.0, SeekCurve.gMax(7200.0, 360.0, 2.0, p), 1e-9)
        assertEquals(0.4, SeekCurve.gMax(30.0, 360.0, 0.5, p.copy(gMin = 0.4)), 1e-9)   // g_min보다 작아지면 g_min
    }

    @Test fun paramsClamp() {
        val c = SeekCurve.Params(9.0, 1.0, 10.0, 99.0).clamped()
        assertEquals(0.5, c.gMin, 0.0); assertEquals(50.0, c.v1, 0.0); assertEquals(600.0, c.v2, 0.0); assertEquals(10.0, c.gMaxCap, 0.0)
    }

    @Test fun emaMovesTowardInstant() {
        assertEquals(0.0, SeekCurve.ema(0.0, 100.0, 0.0), 0.0)
        val one = SeekCurve.ema(0.0, 100.0, SeekCurve.TAU_MS)
        assertEquals(100 * (1 - Math.exp(-1.0)), one, 1e-9)
    }

    /** 일정 속도(vPxS)로 distPx를 끈다. 16ms 간격. */
    private fun drag(dur: Double, distPx: Double, vPxS: Double, t0: Double = 0.0, w: Double = 360.0): Double {
        val gm = SeekCurve.gMax(dur, w, 1.0, p)
        val tr = SeekCurve.Tracker(100.0, dur, t0, gm, p, v0 = vPxS)
        val dt = 16.0; val step = vPxS * dt / 1000
        var x = 100.0; var t = 0.0; var last = 0.0
        // 속도가 이미 붙은 상태에서 시작한다(탐색이 정해지기 전 움직임)
        while (x < 100.0 + SeekCurve.CANCEL_PX + distPx) { x += step; t += dt; last = tr.move(x, t) }
        return last
    }

    @Test fun expectedExamples() {
        assertEquals(5.0, drag(600.0, 100.0, 100.0), 5.0 * 0.15)
        assertEquals(173.0, drag(600.0, 300.0, 600.0), 173.0 * 0.15)
        assertEquals(244.0, drag(3600.0, 300.0, 600.0), 244.0 * 0.15)
        assertEquals(600.0, drag(600.0, 300.0, 2000.0, t0 = 0.0), 600.0 * 0.15)       // 영상 끝까지
        assertEquals(900.0, drag(3600.0, 300.0, 2000.0), 900.0 * 0.15)
    }

    @Test fun returningToStartCancels() {
        val tr = SeekCurve.Tracker(100.0, 600.0, 30.0, 2.0, p)
        var t = 0.0
        for (x in 130..300 step 10) { t += 16; tr.move(x.toDouble(), t) }
        assertTrue(tr.acc > 5)
        for (x in 290 downTo 110 step 10) { t += 16; tr.move(x.toDouble(), t) }
        t += 16
        assertEquals(0.0, tr.move(110.0, t), 0.0)   // 시작점 24px 안
        assertEquals(0.0, tr.move(100.0, t + 16), 0.0)
    }

    @Test fun leftSwipeGoesBackAndClampsAtStart() {
        val tr = SeekCurve.Tracker(300.0, 600.0, 10.0, 2.0, p)
        var t = 0.0; var r = 0.0
        for (x in 270 downTo 0 step 15) { t += 8; r = tr.move(x.toDouble(), t) }
        assertEquals(-10.0, r, 1e-9)   // 0초 밑으로는 못 간다
    }
}
