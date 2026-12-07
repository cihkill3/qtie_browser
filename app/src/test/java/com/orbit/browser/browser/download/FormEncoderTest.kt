package com.orbit.browser.browser.download

import com.orbit.browser.browser.DownloadPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FormEncoderTest {
    @Test fun utf8() {
        assertEquals("token=abc123&k=%ED%95%9C%EA%B8%80+%EA%B0%92", FormEncoder.encode(listOf("token" to "abc123", "k" to "한글 값"), "UTF-8"))
    }

    @Test fun eucKrDocumentUsesItsOwnCharset() {
        // "한글"의 EUC-KR 바이트: C7 D1 B1 DB
        assertEquals("k=%C7%D1%B1%DB", FormEncoder.encode(listOf("k" to "한글"), "EUC-KR"))
    }

    @Test fun unencodableBecomesNumericReference() {
        // EUC-KR에 없는 글자(이모지 U+1F600)는 &#코드; 를 인코딩한 것
        val emoji = String(Character.toChars(0x1F600))
        assertEquals("k=%26%23128512%3B", FormEncoder.encode(listOf("k" to emoji), "EUC-KR"))
    }

    @Test fun reservedAndNewlines() {
        assertEquals("a%26b=1%3D2%2B3&n=x%0D%0Ay&s=*-._", FormEncoder.encode(listOf("a&b" to "1=2+3", "n" to "x\ny", "s" to "*-._"), null))
    }

    @Test fun unknownCharsetFallsBackToUtf8() {
        assertEquals("k=%ED%95%9C", FormEncoder.encode(listOf("k" to "한"), "no-such-charset"))
    }

    @Test fun errorPageDetection() {
        assertTrue(DownloadPolicy.looksLikeErrorPage("report.pdf", "application/pdf", "text/html; charset=utf-8"))
        assertTrue(DownloadPolicy.looksLikeErrorPage("report.pdf", null, "text/html"))
        assertTrue(DownloadPolicy.looksLikeErrorPage("download", "application/zip", "text/html"))
        assertFalse(DownloadPolicy.looksLikeErrorPage("page.html", "text/html", "text/html"))
        assertFalse(DownloadPolicy.looksLikeErrorPage("download.do", null, "text/html"))
        assertFalse(DownloadPolicy.looksLikeErrorPage("report.pdf", "application/pdf", "application/pdf"))
        assertFalse(DownloadPolicy.looksLikeErrorPage("report.pdf", "application/pdf", null))
    }

    @Test fun dataUrl() {
        val d = DownloadPolicy.parseDataUrl("data:text/plain;charset=utf-8;base64,aGk=")!!
        assertEquals("text/plain", d.mime); assertTrue(d.base64); assertEquals("aGk=", d.payload)
        val p = DownloadPolicy.parseDataUrl("data:,hello%20x")!!
        assertEquals("text/plain", p.mime); assertFalse(p.base64); assertEquals("hello%20x", p.payload)
        assertNull(DownloadPolicy.parseDataUrl("data:text/plain"))
        assertNull(DownloadPolicy.parseDataUrl("blob:http://x/1"))
    }

    @Test fun cleanName() {
        assertEquals("dlx-blob-한글.txt", DownloadPolicy.cleanName("dlx-blob-한글.txt", "text/plain"))
        assertEquals("download.pdf", DownloadPolicy.cleanName("", "application/pdf"))
        assertEquals("passwd", DownloadPolicy.cleanName("../../etc/passwd", null))
        assertEquals("report.pdf", DownloadPolicy.cleanName("report", "application/pdf; x=1"))
    }
}
