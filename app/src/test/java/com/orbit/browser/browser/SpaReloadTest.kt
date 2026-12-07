package com.orbit.browser.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpaReloadTest {
    @Test fun emptyWhenNoHosts() {
        assertEquals("", SpaReload.script(emptyList()))
        assertEquals("", SpaReload.script(listOf("bad\"host", "a b")))
    }

    @Test fun listsValidHostsOnly() {
        val s = SpaReload.script(listOf("M.YouTube.com", "bad\"x", "m.youtube.com"))
        assertTrue(s.contains("var H = [\"m.youtube.com\"];"))
        assertFalse(s.contains("bad"))
        assertTrue(s.contains("location.assign"))
        assertTrue(s.contains("window.top !== window"))
        // 전체화면 중에는 새로 불러오지 않는다 (W25-5)
        assertTrue(s.contains("document.fullscreenElement"))
    }
}
