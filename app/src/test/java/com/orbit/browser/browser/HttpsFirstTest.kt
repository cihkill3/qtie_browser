package com.orbit.browser.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HttpsFirstTest {
    @Test fun publicHttpSitesAreUpgraded() {
        assertTrue(HttpsFirst.eligible("http://example.com/"))
        assertTrue(HttpsFirst.eligible("http://www.example.co.kr/a?b=1#c"))
        assertTrue(HttpsFirst.eligible("HTTP://Example.com:80/x"))
        assertEquals("https://example.com/a?b=1#c", HttpsFirst.upgrade("http://example.com/a?b=1#c"))
        assertEquals("https://example.com/x", HttpsFirst.upgrade("http://example.com:80/x"))
        assertEquals("https://example.com", HttpsFirst.upgrade("http://example.com"))
    }

    @Test fun privateAndExplicitPortAddressesAreLeftAlone() {
        for (u in listOf(
            "https://example.com/", "http://localhost/", "http://router/", "http://192.168.0.1/", "http://10.0.2.2:19876/p/1",
            "http://example.com:8080/", "http://[::1]/", "http://nas.local/", "http://printer.lan/", "http://user@example.com/",
            "ftp://example.com/", "about:blank", "",
        )) assertFalse(u, HttpsFirst.eligible(u))
    }

    @Test fun hostIsLowercasedWithoutPort() {
        assertEquals("example.com", HttpsFirst.hostOf("http://Example.COM:80/a"))
        assertEquals("example.com", HttpsFirst.hostOf("https://u:p@example.com./"))
        assertEquals("", HttpsFirst.hostOf("about:blank"))
    }

    @Test fun sitesTheUserAllowedAreNotUpgraded() {
        HttpsFirst.resetSession()
        assertEquals("https://example.com/a", HttpsFirst.target("http://example.com/a") { false })
        assertNull(HttpsFirst.target("http://example.com/a") { it == "example.com" })
        assertNull(HttpsFirst.target("http://10.0.2.2:19876/a") { false })
        HttpsFirst.allowSession("example.com")
        assertNull(HttpsFirst.target("http://example.com/b") { false })
        HttpsFirst.resetSession()
        assertEquals("https://example.com/b", HttpsFirst.target("http://example.com/b") { false })
    }

    @Test fun warningPageEscapesTextAndCarriesNonce() {
        val h = HttpsFirst.warningHtml("<t>", "b & c", "http://example.com/?q=<x>", "Back", "Go", "N-1", false)
        assertTrue(h.contains("&lt;t&gt;") && h.contains("b &amp; c") && h.contains("q=&lt;x&gt;"))
        assertTrue(h.contains("https://httpsfirst.invalid/continue?n=N-1") && h.contains("https://httpsfirst.invalid/back"))
        assertFalse(h.contains("<t>"))
    }

    @Test fun sessionAllowCoversSubdomains() {
        // 허용한 사이트가 곧바로 하위 도메인으로 넘기는 경우(시크릿 탭은 저장하는 목록 없이 이번 실행의 허용만 쓴다)
        HttpsFirst.resetSession()
        HttpsFirst.allowSession("neverssl.example")
        assertNull(HttpsFirst.target("http://neverssl.example/") { false })
        assertNull(HttpsFirst.target("http://abc.neverssl.example/online") { false })
        assertEquals("https://notneverssl.example/", HttpsFirst.target("http://notneverssl.example/") { false })
        HttpsFirst.resetSession()
    }

    /** W35 리뷰: 경고 화면을 기다리는 동안 열리기 시작한 문서가 "다른 곳"인지. */
    @Test fun pendingWarningIsDroppedOnlyForOtherPages() {
        val failed = listOf("https://example.com/a", "https://www.example.com/a")
        // 실패한 주소 자신(그 오류 화면이 뜨는 것)과 WebView의 오류 문서는 다른 곳이 아니다
        assertFalse(HttpsFirst.leftForElsewhere("https://example.com/a", failed))
        assertFalse(HttpsFirst.leftForElsewhere("https://www.example.com/a/", failed))
        assertFalse(HttpsFirst.leftForElsewhere("https://example.com/a#top", failed))
        assertFalse(HttpsFirst.leftForElsewhere("chrome-error://chromewebdata/", failed))
        assertFalse(HttpsFirst.leftForElsewhere("data:text/html,chromewebdata", failed))
        // 그 밖의 문서가 열리기 시작하면 기다리던 경고 화면을 버린다
        assertTrue(HttpsFirst.leftForElsewhere("https://example.com/b", failed))
        assertTrue(HttpsFirst.leftForElsewhere("https://other.example/", failed))
        assertTrue(HttpsFirst.leftForElsewhere("about:blank", failed))
        assertTrue(HttpsFirst.leftForElsewhere("https://example.com/a", emptyList()))
        assertEquals(1500L, HttpsFirst.WARN_FALLBACK_MS)
    }
}
