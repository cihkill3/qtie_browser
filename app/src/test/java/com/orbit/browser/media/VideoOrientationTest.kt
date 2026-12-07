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
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE, VideoOrientation.orientationFor(720 to 720))
        assertNull(VideoOrientation.orientationFor(null))
        assertEquals(1920 to 1080, VideoOrientation.parseSize("\"1920x1080\""))
        assertNull(VideoOrientation.parseSize("\"\""))
        assertNull(VideoOrientation.parseSize("0x0"))
    }

    @Test fun frameMessages() {
        // 프레임이 알린 영상 크기
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE to false, VideoOrientation.parseMessage("s:1280x720"))
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT to false, VideoOrientation.parseMessage("s:720x1280"))
        assertNull(VideoOrientation.parseMessage("s:0x0"))
        // 페이지의 screen.orientation.lock()
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE to true, VideoOrientation.parseMessage("l:landscape"))
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE to true, VideoOrientation.parseMessage("l:landscape-primary"))
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT to true, VideoOrientation.parseMessage("l:Portrait"))
        assertNull(VideoOrientation.parseMessage("l:any"))
        assertNull(VideoOrientation.parseMessage("l:natural"))
        assertNull(VideoOrientation.parseMessage("x"))
        assertNull(VideoOrientation.parseMessage(null))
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
