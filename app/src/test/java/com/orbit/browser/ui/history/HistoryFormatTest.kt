package com.orbit.browser.ui.history

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

class HistoryFormatTest {
    private val tz = TimeZone.getTimeZone("Asia/Seoul")
    private val ko = Locale.KOREAN
    private val en = Locale.US

    private fun ms(y: Int, m: Int, d: Int, h: Int = 12, min: Int = 0): Long =
        Calendar.getInstance(tz).apply { clear(); set(y, m - 1, d, h, min) }.timeInMillis

    private val now = ms(2026, 11, 28, 15, 5)

    private fun d(t: Long, l: Locale) = HistoryFormat.date(t, now, l, "TODAY", "YEST", tz)

    @Test fun today() = assertEquals("TODAY", d(ms(2026, 11, 28, 0, 1), ko))
    @Test fun yesterday() = assertEquals("YEST", d(ms(2026, 11, 27, 23, 59), en))
    @Test fun thisYearKo() = assertEquals("3월 5일", d(ms(2026, 3, 5), ko))
    @Test fun thisYearEn() = assertEquals("Mar 5", d(ms(2026, 3, 5), en))
    @Test fun lastYearKo() = assertEquals("2025. 12. 31.", d(ms(2025, 12, 31), ko))
    @Test fun lastYearEn() = assertEquals("12/31/25", d(ms(2025, 12, 31), en))
    @Test fun yesterdayAcrossYear() =
        assertEquals("YEST", HistoryFormat.date(ms(2025, 12, 31), ms(2026, 1, 1), ko, "TODAY", "YEST", tz))
    @Test fun zeroIsEmpty() {
        assertEquals("", d(0L, ko))
        assertEquals("", HistoryFormat.time(0L, ko, tz))
    }
    @Test fun timeKo() {
        val s = HistoryFormat.time(ms(2026, 11, 28, 15, 5), ko, tz)
        assertTrue(s, s.contains("3:05"))
    }
    @Test fun timeEn() {
        val s = HistoryFormat.time(ms(2026, 11, 28, 15, 5), en, tz)
        assertTrue(s, s.contains("3:05"))
    }
}
