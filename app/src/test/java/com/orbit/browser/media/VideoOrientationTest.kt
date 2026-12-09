package com.orbit.browser.media

import android.content.pm.ActivityInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoOrientationTest {
    @Test fun sizeToOrientation() {
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE, VideoOrientation.orientationFor(1920 to 1080))
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT, VideoOrientation.orientationFor(1080 to 1920))
        // 정사각형(차이 5% 이하)은 바꾸지 않는다 (W33)
        assertNull(VideoOrientation.orientationFor(720 to 720))
        assertNull(VideoOrientation.orientationFor(1080 to 1040))
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE, VideoOrientation.orientationFor(1080 to 1000))
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT, VideoOrientation.orientationFor(1000 to 1080))
        assertNull(VideoOrientation.orientationFor(null))
        assertEquals(1920 to 1080, VideoOrientation.parseSize("\"1920x1080\""))
        assertNull(VideoOrientation.parseSize("\"\""))
        assertNull(VideoOrientation.parseSize("0x0"))
    }

    @Test fun frameMessages() {
        // 프레임이 알린 영상 크기
        assertEquals(VideoOrientation.Msg(false, ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE), VideoOrientation.parseMessage("s:1280x720"))
        assertEquals(VideoOrientation.Msg(false, ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT), VideoOrientation.parseMessage("s:720x1280"))
        // 정사각형: 크기는 안 것이다(페이지의 요청을 따르지 않게), 방향은 없음
        assertEquals(VideoOrientation.Msg(false, null), VideoOrientation.parseMessage("s:720x720"))
        assertNull(VideoOrientation.parseMessage("s:0x0"))
        // 페이지의 screen.orientation.lock()
        assertEquals(VideoOrientation.Msg(true, ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE), VideoOrientation.parseMessage("l:landscape"))
        assertEquals(VideoOrientation.Msg(true, ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE), VideoOrientation.parseMessage("l:landscape-primary"))
        assertEquals(VideoOrientation.Msg(true, ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT), VideoOrientation.parseMessage("l:Portrait"))
        assertNull(VideoOrientation.parseMessage("l:any"))
        assertNull(VideoOrientation.parseMessage("l:natural"))
        assertNull(VideoOrientation.parseMessage("x"))
        assertNull(VideoOrientation.parseMessage(null))
    }

    @Test fun sizeBeforePageLockAndUserFirst() {
        val land = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        val port = ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        // 세로 영상인데 페이지가 landscape를 청함(영상 모양과 상관없이 가로를 청하는 플레이어) → 세로
        assertEquals(port, VideoOrientation.choose(null, true, port, land))
        assertEquals(land, VideoOrientation.choose(null, true, land, port))
        // 크기를 모를 때만 페이지의 요청을 따른다
        assertEquals(land, VideoOrientation.choose(null, false, null, land))
        // 정사각형: 페이지가 청해도 지금 방향 그대로
        assertNull(VideoOrientation.choose(null, true, null, land))
        // 아무것도 모르면 그대로
        assertNull(VideoOrientation.choose(null, false, null, null))
        // 회전 버튼으로 고른 방향이 가장 먼저다
        assertEquals(land, VideoOrientation.choose(land, true, port, port))
        assertEquals(port, VideoOrientation.choose(port, true, land, land))
        assertEquals(port, VideoOrientation.choose(port, false, null, null))
    }

    @Test fun scriptReportsFromInnerFrames() {
        val s = VideoOrientation.SCRIPT
        assertTrue(s.contains("OrbitVo.postMessage"))
        // 전체화면 요소가 프레임이면 그 안쪽 문서가 알린다
        assertTrue(s.contains("tag === 'IFRAME'"))
        assertTrue(s.contains("shadowRoot"))
        assertTrue(s.contains("fullscreenchange"))
    }
}
