package com.orbit.browser.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 보던 영상의 재생 위치 유지 (명세 5.20, W24): 탭이 기억하는 값과 파일 형식. */
class PosKeepTest {

    private val now = 1_800_000_000_000L

    @Test fun 위치를_주소별로_기억한다() {
        val s = PosKeep.State()
        assertTrue(PosKeep.save(s, "https://a.com/watch?v=1#t", 40.0, 600.0, now))
        assertEquals(40.0, PosKeep.find(s, "https://a.com/watch?v=1", now)!!.t, 0.0)
        assertTrue(PosKeep.save(s, "https://a.com/watch?v=1", 55.5, 600.0, now))
        assertEquals(55.5, PosKeep.find(s, "https://a.com/watch?v=1#x", now)!!.t, 0.0)
        assertEquals(1, s.map.size)
    }

    @Test fun 처음과_끝_근처는_기억을_지운다() {
        val s = PosKeep.State()
        PosKeep.save(s, "https://a.com/v", 100.0, 600.0, now)
        assertTrue(PosKeep.save(s, "https://a.com/v", 2.0, 600.0, now))      // 처음으로 되감음
        assertNull(PosKeep.find(s, "https://a.com/v", now))
        PosKeep.save(s, "https://a.com/v", 100.0, 600.0, now)
        assertTrue(PosKeep.save(s, "https://a.com/v", 597.0, 600.0, now))    // 끝까지 봄
        assertNull(PosKeep.find(s, "https://a.com/v", now))
        assertFalse(PosKeep.save(s, "https://a.com/v", 1.0, 600.0, now))     // 지울 것도 없다
    }

    @Test fun 짧은_영상과_이상한_값은_받지_않는다() {
        val s = PosKeep.State()
        assertFalse(PosKeep.save(s, "https://a.com/v", 20.0, 30.0, now))
        assertFalse(PosKeep.save(s, "https://a.com/v", Double.NaN, 600.0, now))
        assertFalse(PosKeep.save(s, "https://a.com/v", 20.0, Double.POSITIVE_INFINITY, now))
        assertFalse(PosKeep.save(s, "https://a.com/v", 700.0, 600.0, now))
        assertFalse(PosKeep.save(s, "", 20.0, 600.0, now))
        assertTrue(s.map.isEmpty())
    }

    @Test fun 주소_수_상한() {
        val s = PosKeep.State()
        for (i in 0 until PosKeep.MAX_URLS + 2) PosKeep.save(s, "https://a.com/v$i", 50.0, 600.0, now)
        assertEquals(PosKeep.MAX_URLS, s.map.size)
        assertNull(s.map["https://a.com/v0"])
    }

    @Test fun 쿼리가_덧붙은_주소는_같은_영상으로_본다() {
        val s = PosKeep.State()
        PosKeep.save(s, "https://a.com/watch?v=1", 30.0, 600.0, now)
        PosKeep.save(s, "https://a.com/watch?v=1&pp=x", 90.0, 600.0, now)    // 사이트가 재생 중에 쿼리를 덧붙였다
        assertEquals(1, s.map.size)                                           // 같은 영상의 예전 꼴은 치운다
        assertEquals(90.0, PosKeep.find(s, "https://a.com/watch?v=1&pp=x", now)!!.t, 0.0)
        assertEquals(90.0, PosKeep.find(s, "https://a.com/watch?v=1", now)!!.t, 0.0)
        // 값이 다른 항목이 있으면 다른 영상
        assertNull(PosKeep.find(s, "https://a.com/watch?v=2", now))
        assertNull(PosKeep.find(s, "https://a.com/watch?v=2&pp=x", now))
        assertNull(PosKeep.find(s, "https://a.com/other?v=1", now))
        assertNull(PosKeep.find(s, "https://b.com/watch?v=1", now))
        // 끝까지 보면 덧붙은 꼴로 적은 기억도 지운다
        assertTrue(PosKeep.save(s, "https://a.com/watch?v=1", 598.0, 600.0, now))
        assertTrue(s.map.isEmpty())
    }

    @Test fun 같은_페이지의_다른_주소_꼴() {
        assertTrue(PosKeep.related("https://a.com/p", "https://a.com/p?utm=1"))
        assertTrue(PosKeep.related("https://a.com/w?v=1&t=2", "https://a.com/w?t=2&v=1&x=3"))
        assertFalse(PosKeep.related("https://a.com/w?v=1", "https://a.com/w?v=2"))
        assertFalse(PosKeep.related("https://a.com/w?v=1", "https://a.com/x?v=1"))
    }

    @Test fun 오래된_기억은_쓰지_않는다() {
        val s = PosKeep.State()
        PosKeep.save(s, "https://a.com/v", 50.0, 600.0, now)
        assertNotNull(PosKeep.find(s, "https://a.com/v", now + PosKeep.EXPIRE_MS - 1))
        assertNull(PosKeep.find(s, "https://a.com/v", now + PosKeep.EXPIRE_MS + 1))
    }

    @Test fun 앱이_스스로_다시_연_문서_표시() {
        val s = PosKeep.State()
        s.markAuto("https://a.com/watch?v=1", 1000)          // 기억이 없으면 표시하지 않는다
        assertFalse(PosKeep.isAuto(s, "https://a.com/watch?v=1", 1500))
        PosKeep.save(s, "https://a.com/watch?v=1", 50.0, 600.0, now)
        s.markAuto("https://a.com/watch?v=1#frag", 1000)
        assertTrue(PosKeep.isAuto(s, "https://a.com/watch?v=1", 1500))
        assertTrue(PosKeep.isAuto(s, "https://a.com/watch?v=1&pp=x", 1500))
        assertFalse(PosKeep.isAuto(s, "https://a.com/other", 1500))
        assertFalse(PosKeep.isAuto(s, "https://a.com/watch?v=1", 1000 + PosKeep.AUTO_WINDOW_MS + 1))
    }

    @Test fun 파일_형식_왕복() {
        val tabs = mapOf(
            "tab-1" to linkedMapOf("https://a.com/watch?v=1" to PosKeep.Pos(40.5, 600.0, now), "https://a.com/v2" to PosKeep.Pos(70.0, 120.0, now)),
            "tab-2" to emptyMap(),
        )
        val back = PosKeep.decode(PosKeep.encode(tabs), now + 1000)
        assertEquals(setOf("tab-1"), back.keys)
        assertEquals(40.5, back["tab-1"]!!["https://a.com/watch?v=1"]!!.t, 0.0)
        assertEquals(120.0, back["tab-1"]!!["https://a.com/v2"]!!.d, 0.0)
        // 기한이 지난 것, 깨진 내용
        assertTrue(PosKeep.decode(PosKeep.encode(tabs), now + PosKeep.EXPIRE_MS + 1).isEmpty())
        assertTrue(PosKeep.decode("{not json", now).isEmpty())
        assertTrue(PosKeep.decode("{\"tabs\":{\"x\":[{\"u\":\"\",\"t\":1,\"d\":2}]}}", now).isEmpty())
    }
}
