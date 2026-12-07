package com.orbit.browser.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 영상 재생 속도 유지 (명세 5.19, W23): 탭이 기억하는 값과 문서 시작 스크립트. */
class RateKeepTest {

    @Test fun 사이트별로_기억하고_최근_것이_뒤에_온다() {
        val m = LinkedHashMap<String, Double>()
        RateKeep.remember(m, "a.com", 1.5)
        RateKeep.remember(m, "b.com", 2.0)
        RateKeep.remember(m, "a.com", 1.0)       // 1배로 되돌린 것도 기억한다
        assertEquals(listOf("b.com", "a.com"), m.keys.toList())
        assertEquals(1.0, m["a.com"]!!, 0.0)
    }

    @Test fun 사이트_수_상한을_넘으면_오래된_것부터_버린다() {
        val m = LinkedHashMap<String, Double>()
        for (i in 0 until RateKeep.MAX_SITES + 3) RateKeep.remember(m, "s$i.com", 1.25)
        assertEquals(RateKeep.MAX_SITES, m.size)
        assertFalse("s0.com" in m)
        assertTrue("s" + (RateKeep.MAX_SITES + 2) + ".com" in m)
    }

    @Test fun 범위_밖_값과_빈_사이트는_버린다() {
        val m = LinkedHashMap<String, Double>()
        RateKeep.remember(m, "", 2.0)
        RateKeep.remember(m, "a.com", 0.0)
        RateKeep.remember(m, "a.com", 100.0)
        RateKeep.remember(m, "a.com", Double.NaN)
        assertTrue(m.isEmpty())
    }

    @Test fun 스크립트에_탭의_값이_들어간다() {
        val s = RateKeep.script(linkedMapOf("youtube.com" to 1.5, "10.0.2.2" to 2.0))
        assertTrue(s.contains("var MAP = {\"youtube.com\":1.5,\"10.0.2.2\":2.0}"))
        assertTrue(s.contains("OrbitRateKeep.postMessage"))
        assertTrue(s.contains("OrbitSeekUi.postMessage"))
        assertFalse(s.contains("%"))
    }

    @Test fun 스크립트에_넣을_수_없는_사이트_이름은_뺀다() {
        val s = RateKeep.script(linkedMapOf("a.com\":1};alert(1);//" to 2.0, "ok.com" to 1.25))
        assertTrue(s.contains("var MAP = {\"ok.com\":1.25}"))
        assertFalse(s.contains("alert"))
        assertTrue(RateKeep.script(emptyMap()).contains("var MAP = {}"))
    }
}
