package com.orbit.browser.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** W35 리뷰: 쿠키 지우기가 끝난 뒤에만, 한 번만 다음 일을 한다. */
class CompletionTest {
    @Test fun onceFiresOnlyOnce() {
        var n = 0
        val o = Once { n++ }
        assertFalse(o.fired); assertEquals(0, n)
        o.fire(); o.fire()   // 끝남 알림과 시간 제한이 겹쳐도
        assertTrue(o.fired); assertEquals(1, n)
    }

    @Test fun countdownWaitsForAll() {
        var n = 0
        val c = Countdown(3) { n++ }
        c.tick(); c.tick()
        assertEquals(0, n)   // 다 끝나기 전에는 부르지 않는다
        c.tick()
        assertEquals(1, n)
        c.tick()
        assertEquals(1, n)
    }

    @Test fun countdownOfNothingIsImmediate() {
        var n = 0
        Countdown(0) { n++ }
        assertEquals(1, n)
    }

    @Test fun expiringCookies() {
        val sets = SiteData.expiring(listOf(
            SiteData.Cookie(".example.com", "a", "/", true, 1),
            SiteData.Cookie("www.example.com", "b", "/x", false, 1),
            SiteData.Cookie("", "c", "/", false, 1),
        ))
        assertEquals(listOf(
            "https://example.com/" to "a=; Max-Age=0; Path=/; Domain=.example.com; Secure",
            "https://www.example.com/x" to "b=; Max-Age=0; Path=/x",
            "http://www.example.com/x" to "b=; Max-Age=0; Path=/x",
        ), sets)
    }

    @Test fun cookieSizeSqlToleratesNull() {
        // 값이 NULL이면 length()도 NULL이고 더하면 합 전체가 NULL이 된다: 세 항 모두 0으로 받는다
        val q = SiteData.COOKIE_SQL
        for (col in listOf("name", "value", "encrypted_value")) assertTrue(col, q.contains("coalesce(length($col), 0)"))
        assertFalse(Regex("(?<!coalesce\\()length\\(").containsMatchIn(q))
    }
}
