package com.orbit.browser.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadPolicyTest {
    @Test fun fileNeedsMainFrameAndGesture() {
        val u = "https://a.com/x/app.apk?v=1"
        assertTrue(DownloadPolicy.interceptNavigation(u, true, true))
        assertFalse(DownloadPolicy.interceptNavigation(u, false, true))
        assertFalse(DownloadPolicy.interceptNavigation(u, true, false))
    }

    @Test fun mediaNeverIntercepted() {
        for (e in listOf("mp4", "webm", "mp3", "ogg", "wav", "m4a", "flac"))
            assertFalse(DownloadPolicy.interceptNavigation("https://a.com/v.$e", true, true))
    }

    @Test fun otherUrlsNotIntercepted() {
        assertFalse(DownloadPolicy.interceptNavigation("https://a.com/page", true, true))
        assertFalse(DownloadPolicy.interceptNavigation("https://a.com/a.html", true, true))
        assertTrue(DownloadPolicy.interceptNavigation("https://a.com/A.PDF", true, true))
    }

    @Test fun fileNameFromUrlKeepsDots() {
        assertEquals("AuroraStore-4.8.4.apk", DownloadPolicy.fileName("https://a.com/AuroraStore-4.8.4.apk?x=1", null, null))
    }

    @Test fun fileNameFromDisposition() {
        assertEquals("r.pdf", DownloadPolicy.fileName("https://a.com/d", "attachment; filename=\"r.pdf\"", null))
        assertEquals("한글.zip", DownloadPolicy.fileName("https://a.com/d", "attachment; filename*=UTF-8''%ED%95%9C%EA%B8%80.zip", null))
    }

    @Test fun fileNameStripsPathChars() {
        assertEquals("passwd", DownloadPolicy.fileName("https://a.com/d", "attachment; filename=\"../../etc/passwd\"", null))
        assertEquals("ab.txt", DownloadPolicy.fileName("https://a.com/d", "attachment; filename=\"a<b>.txt\"", null))
        assertEquals("download", DownloadPolicy.fileName("https://a.com/", null, null))
    }

    @Test fun fileNameLimited() {
        val n = DownloadPolicy.fileName("https://a.com/" + "a".repeat(300) + ".zip", null, null)
        assertTrue(n.length <= 100)
        assertTrue(n.endsWith(".zip"))
    }

    @Test fun fileNavigationInterceptOnlyForFilesWithGesture() {
        // blob:/data:는 이제 페이지 안에서 받아 저장한다(W20-1). 주소 가로채기는 파일 확장자 + 사용자 조작일 때만.
        assertTrue(DownloadPolicy.interceptNavigation("https://a.com/x.zip", true, true))
        assertFalse(DownloadPolicy.interceptNavigation("https://a.com/x.zip", true, false))
        assertFalse(DownloadPolicy.interceptNavigation("https://a.com/x.mp4", true, true))
        assertFalse(DownloadPolicy.interceptNavigation("blob:https://a.com/uuid", true, true))
    }

    // ------------------------------------------------ W25-7 한글 파일 이름

    private val korean = "한글 파일 이름.hwp"
    private fun pct(cs: String) = korean.toByteArray(java.nio.charset.Charset.forName(cs)).joinToString("") { "%%%02X".format(it.toInt() and 0xFF) }

    @Test fun koreanNamePercentEncoded() {
        assertEquals(korean, DownloadPolicy.fileName("https://a.com/d", "attachment; filename=\"" + pct("UTF-8") + "\"", null))
        assertEquals(korean, DownloadPolicy.fileName("https://a.com/d", "attachment; filename=" + pct("EUC-KR"), null))
        assertEquals("a b.pdf", DownloadPolicy.fileName("https://a.com/d", "attachment; filename=a%20b.pdf", null))
    }

    @Test fun koreanNameRfc5987() {
        assertEquals(korean, DownloadPolicy.fileName("https://a.com/d", "attachment; filename=\"fallback.hwp\"; filename*=UTF-8''" + pct("UTF-8"), null))
        assertEquals(korean, DownloadPolicy.fileName("https://a.com/d", "attachment; filename*=EUC-KR''" + pct("EUC-KR"), null))
        assertEquals(korean, DownloadPolicy.fileName("https://a.com/d", "attachment; filename*=utf-8'ko'" + pct("UTF-8") + "; filename=\"x.hwp\"", null))
    }

    @Test fun koreanNameRfc2047() {
        val b64 = java.util.Base64.getEncoder().encodeToString(korean.toByteArray(Charsets.UTF_8))
        assertEquals(korean, DownloadPolicy.fileName("https://a.com/d", "attachment; filename=\"=?UTF-8?B?" + b64 + "?=\"", null))
        val b64k = java.util.Base64.getEncoder().encodeToString(korean.toByteArray(java.nio.charset.Charset.forName("EUC-KR")))
        assertEquals(korean, DownloadPolicy.fileName("https://a.com/d", "attachment; filename==?EUC-KR?B?" + b64k + "?=", null))
        assertEquals("a b.txt", DownloadPolicy.fileName("https://a.com/d", "attachment; filename=\"=?UTF-8?Q?a_b=2Etxt?=\"", null))
    }

    @Test fun koreanNameAsHeaderBytes() {
        // 페이지의 fetch가 준 머리: 바이트가 한 글자씩 들어 있다
        val euckr = String(korean.toByteArray(java.nio.charset.Charset.forName("EUC-KR")), Charsets.ISO_8859_1)
        val utf8 = String(korean.toByteArray(Charsets.UTF_8), Charsets.ISO_8859_1)
        assertEquals(korean, DownloadPolicy.fileName("https://a.com/d", "attachment; filename=\"" + euckr + "\"", null, latin1 = true))
        assertEquals(korean, DownloadPolicy.fileName("https://a.com/d", "attachment; filename=" + utf8, null, latin1 = true))
        // 이미 맞게 읽힌 문자열은 건드리지 않는다
        assertEquals(korean, DownloadPolicy.fileName("https://a.com/d", "attachment; filename=\"" + korean + "\"", null))
        assertEquals("café.pdf", DownloadPolicy.fileName("https://a.com/d", "attachment; filename=\"café.pdf\"", null))
        assertEquals("café.pdf", DownloadPolicy.fileName("https://a.com/d", "attachment; filename=\"café.pdf\"", null, latin1 = true))
    }

    @Test fun garbledNameKeepsOnlyExtension() {
        val bad = "" + 0xFFFD.toChar() + 0x0471.toChar() + 0xFFFD.toChar() + " " + 0xFFFD.toChar() + ".hwp"
        assertTrue(DownloadPolicy.garbled(bad))
        assertFalse(DownloadPolicy.garbled(korean))
        assertEquals("download.hwp", DownloadPolicy.fileName("https://a.com/down.do", "attachment; filename=\"" + bad + "\"", null))
        assertEquals("download.pdf", DownloadPolicy.fileName("https://a.com/down.do", "attachment; filename=" + 0xFFFD.toChar(), "application/pdf"))
    }

    @Test fun koreanNameFromUrl() {
        assertEquals(korean, DownloadPolicy.fileName("https://a.com/f/" + pct("UTF-8") + "?x=1", null, null))
        assertEquals(korean, DownloadPolicy.fileName("https://a.com/f/" + pct("EUC-KR"), "", null))
        assertEquals("a+b.zip", DownloadPolicy.fileName("https://a.com/a+b.zip", null, null))
    }

    @Test fun dispositionOddShapes() {
        assertEquals("file.txt", DownloadPolicy.fileName("https://a.com/d", "attachment; filename=\"C:\\dir\\file.txt\"", null))
        assertEquals("a;b.txt", DownloadPolicy.fileName("https://a.com/d", "attachment; filename=\"a;b.txt\"; size=3", null))
        assertEquals("x.txt", DownloadPolicy.fileName("https://a.com/d", "filename=x.txt", null))
        assertEquals("q\"r.txt".replace("\"", ""), DownloadPolicy.fileName("https://a.com/d", "attachment; filename=\"q\\\"r.txt\"", null))
        assertEquals("100%.pdf", DownloadPolicy.fileName("https://a.com/d", "attachment; filename=\"100%.pdf\"", null))
        assertEquals("d", DownloadPolicy.fileName("https://a.com/d", "attachment", null))
        assertEquals("d", DownloadPolicy.fileName("https://a.com/d", "inline; filename=\"\"", null))
    }
}
