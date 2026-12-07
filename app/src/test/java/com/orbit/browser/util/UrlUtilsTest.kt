package com.orbit.browser.util

import org.junit.Assert.assertEquals
import org.junit.Test

/** 표시용 주소: 한글 등 %XX 글자는 풀고, 뜻이 바뀔 수 있는 것은 그대로 둔다. */
class UrlUtilsTest {

    @Test fun decodesKoreanPath() {
        assertEquals(
            "ko.wikipedia.org/wiki/대한민국",
            UrlUtils.forDisplay("https://ko.wikipedia.org/wiki/%EB%8C%80%ED%95%9C%EB%AF%BC%EA%B5%AD")
        )
    }

    @Test fun keepsAsciiEscapes() {
        assertEquals("example.com/a%20b%2Fc%3Fd", UrlUtils.forDisplay("https://www.example.com/a%20b%2Fc%3Fd/"))
        assertEquals("example.com/q=%ED%95%9C%20%EA%B8%80".replace("%ED%95%9C", "한").replace("%EA%B8%80", "글"),
            UrlUtils.forDisplay("https://example.com/q=%ED%95%9C%20%EA%B8%80"))
    }

    @Test fun keepsMalformedAndTruncated() {
        assertEquals("example.com/%EB%8C", UrlUtils.forDisplay("https://example.com/%EB%8C"))
        assertEquals("example.com/100%", UrlUtils.forDisplay("https://example.com/100%"))
        assertEquals("example.com/%zz%E", UrlUtils.forDisplay("https://example.com/%zz%E"))
        assertEquals("example.com/%C0%AF", UrlUtils.forDisplay("https://example.com/%C0%AF"))
    }

    @Test fun keepsInvisibleAndDirectionControls() {
        // U+202E (오른쪽→왼쪽 강제), U+200B (폭 없는 공백), U+3000 (전각 공백)
        assertEquals("example.com/%E2%80%AEgnp.exe", UrlUtils.forDisplay("https://example.com/%E2%80%AEgnp.exe"))
        assertEquals("example.com/a%E2%80%8Bb", UrlUtils.forDisplay("https://example.com/a%E2%80%8Bb"))
        assertEquals("example.com/a%E3%80%80b", UrlUtils.forDisplay("https://example.com/a%E3%80%80b"))
    }

    @Test fun plainUrlsUnchanged() {
        assertEquals("example.com", UrlUtils.forDisplay("https://www.example.com/"))
        assertEquals("", UrlUtils.forDisplay(null))
    }
}
