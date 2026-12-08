package com.orbit.browser.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DataSaverTest {
    @Test fun emptyWhenAllOff() {
        assertEquals("", DataSaver.script(DataSaver.Opts()))
    }

    @Test fun flagsFollowOptions() {
        val s = DataSaver.script(DataSaver.Opts(noAutoplay = true, saveData = true))
        assertTrue(s.contains("var A = 1, Q = 0, L = 0, P = 0, S = 1;"))
        assertFalse(s.contains("%"))
        val all = DataSaver.script(DataSaver.Opts(true, true, true, true, true))
        assertTrue(all.contains("var A = 1, Q = 1, L = 1, P = 1, S = 1;"))
        // 자동 재생: 사용자가 누른 뒤의 재생만 통과시킨다
        assertTrue(all.contains("NotAllowedError"))
        assertTrue(all.contains("userActivation"))
        // link 는 rel 의 prefetch·prerender 만 뺀다. rel=preload 는 페이지가 곧 쓰는 자원이라 건드리지 않는다
        assertTrue(all.contains("^(prefetch|prerender)" + '$'))
        assertFalse(all.contains("modulepreload"))
    }
}
