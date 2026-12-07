package com.orbit.browser.adblock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdatePolicyTest {
    private val hour = 3_600_000L

    @Test fun retryDelaysAre1h6h24h() {
        assertEquals(1 * hour, UpdatePolicy.retryDelayMs(0))
        assertEquals(6 * hour, UpdatePolicy.retryDelayMs(1))
        assertEquals(24 * hour, UpdatePolicy.retryDelayMs(2))
        assertEquals(24 * hour, UpdatePolicy.retryDelayMs(9))
    }

    @Test fun clampHours() {
        assertEquals(6, UpdatePolicy.clampHours(1))
        assertEquals(168, UpdatePolicy.clampHours(500))
        assertEquals(24, UpdatePolicy.clampHours(24))
    }

    @Test fun htmlIsSuspicious() {
        assertEquals("html", UpdatePolicy.suspicion("<!DOCTYPE html>\n<html>", 500, -1))
        assertEquals("html", UpdatePolicy.suspicion("  \n<html><body>503", 500, -1))
        assertNull(UpdatePolicy.suspicion("[Adblock Plus 2.0]\n! Title", 500, -1))
    }

    @Test fun zeroRulesIsSuspicious() {
        assertEquals("zero-rules", UpdatePolicy.suspicion("! only comments", 0, 1000))
    }

    @Test fun sharpDropIsSuspicious() {
        assertEquals("sharp-drop", UpdatePolicy.suspicion("x", 400, 1000))
        assertNull(UpdatePolicy.suspicion("x", 600, 1000))
        // 이전 값이 작거나 없으면 급감 판정 안 함
        assertNull(UpdatePolicy.suspicion("x", 10, 50))
        assertNull(UpdatePolicy.suspicion("x", 10, -1))
    }

    @Test fun ruleLineCounting() {
        assertFalse(UpdatePolicy.isRuleLine("! comment"))
        assertFalse(UpdatePolicy.isRuleLine("[Adblock Plus 2.0]"))
        assertFalse(UpdatePolicy.isRuleLine("   "))
        assertFalse(UpdatePolicy.isRuleLine("# hosts comment"))
        assertTrue(UpdatePolicy.isRuleLine("||ads.example.com^"))
        assertTrue(UpdatePolicy.isRuleLine("##.banner"))
        assertTrue(UpdatePolicy.isRuleLine("example.com#@#.ad"))
    }

    @Test fun dueAfterInterval() {
        assertFalse(UpdatePolicy.isDue(0, 23 * hour, 24))
        assertTrue(UpdatePolicy.isDue(0, 25 * hour, 24))
        // 주기는 6시간 아래로 내려가지 않는다
        assertFalse(UpdatePolicy.isDue(0, 5 * hour, 1))
    }

    @Test fun statusDerivation() {
        val now = 100 * hour
        fun st(u: Boolean = false, r: Boolean = true, f: Boolean = false, e: Boolean = false, last: Long = now) =
            UpdatePolicy.status(u, r, f, e, last, now, 24)
        assertEquals(UpdateStatus.UPDATING, st(u = true))
        assertEquals(UpdateStatus.NOT_READY, st(r = false))
        assertEquals(UpdateStatus.ERROR, st(r = false, f = true))
        assertEquals(UpdateStatus.READY, st())
        assertEquals(UpdateStatus.STALE, st(e = true))
        assertEquals(UpdateStatus.STALE, st(last = now - 30 * hour))
    }
}
