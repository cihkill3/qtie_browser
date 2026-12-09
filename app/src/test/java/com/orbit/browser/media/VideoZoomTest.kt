package com.orbit.browser.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoZoomTest {
    private val eps = 1e-6

    @Test
    fun scaleStaysBetweenOneAndMax() {
        assertEquals(1.0, VideoZoom.clampScale(0.4), eps)
        assertEquals(2.5, VideoZoom.clampScale(2.5), eps)
        assertEquals(VideoZoom.MAX, VideoZoom.clampScale(40.0), eps)
    }

    @Test
    fun panIsZeroWhilePictureFitsTheScreen() {
        // 가로 1000 화면 가운데(500)에 너비 600짜리 그림: 1.5배(900)까지는 화면보다 작아 움직이지 않는다
        assertEquals(0.0, VideoZoom.clampPan(120.0, 500.0, 600.0, 1000.0, 1.5), eps)
        assertEquals(0.0, VideoZoom.clampPan(-80.0, 500.0, 600.0, 1000.0, 1.0), eps)
    }

    @Test
    fun panStopsAtTheEdges() {
        // 2배면 너비 1200: 좌우로 100씩만 움직일 수 있다
        assertEquals(100.0, VideoZoom.clampPan(400.0, 500.0, 600.0, 1000.0, 2.0), eps)
        assertEquals(-100.0, VideoZoom.clampPan(-400.0, 500.0, 600.0, 1000.0, 2.0), eps)
        assertEquals(30.0, VideoZoom.clampPan(30.0, 500.0, 600.0, 1000.0, 2.0), eps)
    }

    @Test
    fun zoomKeepsThePointUnderTheFingers() {
        // 중심 500, 손가락 가운데 700: 2배가 되어도 그 아래 점(중심에서 +200)은 700에 보인다
        val (s, t) = VideoZoom.zoomAbout(1.0, 0.0, 500.0, 700.0, 2.0)
        assertEquals(2.0, s, eps)
        assertEquals(700.0, 500.0 + t + s * 200.0, eps)
        // 이어서 다시 1배로 모으면 이동은 0으로 돌아온다
        val (s2, t2) = VideoZoom.zoomAbout(s, t, 500.0, 700.0, 0.5)
        assertEquals(1.0, s2, eps)
        assertEquals(0.0, t2, eps)
    }

    @Test
    fun zoomNeverGoesBelowOne() {
        val (s, _) = VideoZoom.zoomAbout(1.2, 0.0, 500.0, 500.0, 0.3)
        assertEquals(1.0, s, eps)
        assertTrue(VideoZoom.zoomAbout(4.0, 0.0, 500.0, 500.0, 3.0).first <= VideoZoom.MAX)
    }

    @Test fun zoomGestureAlsoPans() {
        // 거리 그대로(ratio 1), 가운데가 100px 이동 → 배율 그대로 100px 이동
        val (s1, t1) = VideoZoom.zoomAt(2.0, 30.0, 500.0, 600.0, 700.0, 1.0)
        assertEquals(2.0, s1, 1e-9); assertEquals(130.0, t1, 1e-9)
        // 가운데 그대로면 zoomAbout과 같다
        assertEquals(VideoZoom.zoomAbout(1.0, 0.0, 500.0, 600.0, 2.0), VideoZoom.zoomAt(1.0, 0.0, 500.0, 600.0, 600.0, 2.0))
        // 벌리면서 옮기기: 시작 가운데 아래의 그림 점이 새 가운데에 보인다
        val (s2, t2) = VideoZoom.zoomAt(1.0, 0.0, 500.0, 600.0, 650.0, 2.0)
        assertEquals(2.0, s2, 1e-9); assertEquals(650.0, 500.0 + t2 + s2 * (600.0 - 500.0), 1e-9)
    }
}
