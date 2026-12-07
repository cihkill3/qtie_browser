package com.orbit.browser.ui.filters

import com.orbit.browser.ui.filters.FilterUiLogic.UrlCheck
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FilterUiLogicTest {
    @Test fun urlChecks() {
        assertEquals(UrlCheck.EMPTY, FilterUiLogic.checkUserUrl("  "))
        assertEquals(UrlCheck.OK, FilterUiLogic.checkUserUrl("https://example.com/list.txt"))
        assertEquals(UrlCheck.NOT_HTTPS, FilterUiLogic.checkUserUrl("http://example.com/list.txt"))
        assertEquals(UrlCheck.INVALID, FilterUiLogic.checkUserUrl("not a url"))
        assertEquals(UrlCheck.EXECUTABLE, FilterUiLogic.checkUserUrl("https://example.com/x.JS"))
        assertEquals(UrlCheck.EXECUTABLE, FilterUiLogic.checkUserUrl("https://example.com/lib.so"))
    }

    @Test fun hoursRange() {
        assertEquals(6, FilterUiLogic.hoursFromProgress(-5))
        assertEquals(168, FilterUiLogic.hoursFromProgress(500))
        assertEquals(18, FilterUiLogic.progressFromHours(24))
    }

    @Test fun count() {
        assertEquals("-", FilterUiLogic.formatCount(null))
        assertEquals("999", FilterUiLogic.formatCount(999))
        assertEquals("3.2k", FilterUiLogic.formatCount(3200))
        assertEquals("45k", FilterUiLogic.formatCount(45_000))
    }

    @Test fun ago() {
        assertNull(FilterUiLogic.ago(0, 1000))
        assertEquals(0 to 0, FilterUiLogic.ago(1000, 2000))
        assertEquals(5 to 1, FilterUiLogic.ago(1, 5 * 60_000L + 1))
        assertEquals(2 to 2, FilterUiLogic.ago(1, 2 * 3_600_000L + 1))
        assertEquals(3 to 3, FilterUiLogic.ago(1, 3 * 86_400_000L + 1))
    }

    @Test fun customIdStable() {
        assertEquals(FilterUiLogic.customId("https://a/b"), FilterUiLogic.customId("https://a/b"))
    }
}
