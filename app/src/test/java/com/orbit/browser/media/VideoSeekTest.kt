package com.orbit.browser.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoSeekTest {
    @Test fun formatsTimes() {
        assertEquals("0:00", VideoSeek.formatTime(0.0))
        assertEquals("12:05", VideoSeek.formatTime(725.2))
        assertEquals("1:02:05", VideoSeek.formatTime(3725.0))
        assertEquals("+0:37", VideoSeek.formatDelta(37.0))
        assertEquals("−1:02", VideoSeek.formatDelta(-62.0))
        assertEquals("", VideoSeek.formatDelta(0.3))   // 시작점 근처 = 취소
    }

    @Test fun seekTextAddsChevronWhenFast() {
        val f = { a: String, b: String, c: String -> "$a ($b / $c)" }
        assertEquals("+0:37 (12:05 / 45:10)", VideoSeek.seekText(VideoSeek.Ui(true, 37.0, 725.0, 2710.0), "Cancel", f))
        assertEquals("+0:37 (12:05 / 45:10) »", VideoSeek.seekText(VideoSeek.Ui(true, 37.0, 725.0, 2710.0, fast = true), "Cancel", f))
        assertEquals("Cancel (0:30 / 2:00)", VideoSeek.seekText(VideoSeek.Ui(true, 0.0, 30.0, 120.0), "Cancel", f))
        assertEquals(true, VideoSeek.parse("{\"t\":\"move\",\"d\":5,\"at\":35,\"dur\":120,\"f\":1}")?.fast)
        assertEquals(false, VideoSeek.parse("{\"t\":\"move\",\"d\":5,\"at\":35,\"dur\":120}")?.fast)
    }

    @Test fun scriptCarriesSettingsAndDropsOddHosts() {
        val s = VideoSeek.script(2f, listOf("*.youtube.com", "a.example", "bad\"host"))
        assertTrue(s.contains("SENS = 2.0"))
        assertTrue(s.contains("[\"youtube.com\",\"a.example\"]"))
        assertFalse(s.contains("bad"))
        assertFalse(s.contains("%"))
        assertTrue(s.contains("document.fullscreenElement"))   // D-29: 전체화면 전용
        assertTrue(s.contains("h * 0.18, 48"))                   // 위·아래 컨트롤 띠
        assertTrue(s.contains("SEEK = true, RATE = true"))
        assertTrue(s.contains("STEP = 40"))
        assertTrue(s.contains("GMIN = 0.05, V1 = 150.0, V2 = 1500.0, GCAP = 3.0"))
        val tuned = VideoSeek.script(1f, emptyList(), params = SeekCurve.Params(0.1, 200.0, 2000.0, 2.0))
        assertTrue(tuned.contains("GMIN = 0.1, V1 = 200.0, V2 = 2000.0, GCAP = 2.0"))
        assertTrue(VideoSeek.script(1f, emptyList(), seek = false, rate = true).contains("SEEK = false, RATE = true"))
    }

    @Test fun rateMessagesAndFormat() {
        assertEquals("1.5x", VideoSeek.formatRate(1.5))
        assertEquals("0.25x", VideoSeek.formatRate(0.25))
        assertEquals("2x", VideoSeek.formatRate(2.0))
        assertEquals(VideoSeek.Ui(true, rate = 1.75), VideoSeek.parse("{\"t\":\"rate\",\"r\":1.75}"))
        assertEquals(VideoSeek.Ui(false, linger = true), VideoSeek.parse("{\"t\":\"rateEnd\"}"))
        assertEquals(null, VideoSeek.parse("{\"t\":\"rate\",\"r\":99}"))
    }

    @Test fun zoomMessagesAndFormat() {
        assertEquals("150%", VideoSeek.formatZoom(1.5))
        assertEquals("100%", VideoSeek.formatZoom(1.0))
        assertEquals(VideoSeek.Ui(true, zoom = 2.25), VideoSeek.parse("{\"t\":\"zoom\",\"z\":2.25}"))
        assertEquals(VideoSeek.Ui(false, linger = true), VideoSeek.parse("{\"t\":\"zoomEnd\"}"))
        // 범위 밖 배율은 받지 않는다(1 미만, 최대 초과)
        assertEquals(null, VideoSeek.parse("{\"t\":\"zoom\",\"z\":0.5}"))
        assertEquals(null, VideoSeek.parse("{\"t\":\"zoom\",\"z\":50}"))
        val on = VideoSeek.script(1f, emptyList())
        assertTrue(on.contains("ZOOM = true, ZMAX = 5.0"))
        assertFalse(on.contains("%"))
        assertTrue(VideoSeek.script(1f, emptyList(), zoom = false).contains("ZOOM = false"))
    }
}
