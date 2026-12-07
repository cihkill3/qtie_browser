package com.orbit.browser.browser.download

import com.orbit.browser.browser.download.InterceptPolicy.Verdict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InterceptPolicyTest {

    @Test fun fileExtensionIsCandidate() {
        assertEquals("ext", InterceptPolicy.urlReason("/lms/upload/complaint/a1b2.pdf", ""))
        assertEquals("ext", InterceptPolicy.urlReason("/files/공문.HWP", ""))
        assertEquals("ext", InterceptPolicy.urlReason("/a/b.xlsx", "v=1"))
    }

    @Test fun downloadHintsInPathOrQuery() {
        assertEquals("hint", InterceptPolicy.urlReason("/common/fileDownload.do", "id=3"))
        assertEquals("hint", InterceptPolicy.urlReason("/board/FileDown.jsp", ""))
        assertEquals("hint", InterceptPolicy.urlReason("/cmm/fms/getFile.do", ""))
        assertEquals("hint", InterceptPolicy.urlReason("/bbs/attachFile", ""))
        assertEquals("hint", InterceptPolicy.urlReason("/stat/excelDown.do", ""))
        assertEquals("hint", InterceptPolicy.urlReason("/common/down.do", "f=1"))
        assertEquals("hint", InterceptPolicy.urlReason("/board.do", "method=download&no=5"))
        assertEquals("hint", InterceptPolicy.urlReason("/dlx/tok/download", "t=abc"))
    }

    @Test fun ordinaryPagesAreNotCandidates() {
        assertNull(InterceptPolicy.urlReason("/", ""))
        assertNull(InterceptPolicy.urlReason("/board/list.do", "page=2"))
        assertNull(InterceptPolicy.urlReason("/news/2026/11/30/article", ""))
        assertNull(InterceptPolicy.urlReason("/downtown/map", ""))
        assertNull(InterceptPolicy.urlReason("/dlx/file/auth", "n=authget"))
        assertNull(InterceptPolicy.urlReason("/dlx/once", "n=once"))
    }

    @Test fun pagesAndMediaAreNeverCandidates() {
        assertNull(InterceptPolicy.urlReason("/download/index.html", ""))
        assertNull(InterceptPolicy.urlReason("/attach/photo.jpg", ""))
        assertNull(InterceptPolicy.urlReason("/download/movie.mp4", ""))
        assertNull(InterceptPolicy.urlReason("/static/download.js", ""))
        assertTrue(InterceptPolicy.pageLike("/a/b.PNG"))
        assertFalse(InterceptPolicy.pageLike("/a/b.do"))
    }

    @Test fun attachmentIsDownload() {
        assertEquals(Verdict.DOWNLOAD, InterceptPolicy.classify("attachment; filename=\"a.html\"", "text/html"))
        assertEquals(Verdict.DOWNLOAD, InterceptPolicy.classify(" Attachment", null))
    }

    @Test fun unrenderableTypesAreDownloads() {
        assertEquals(Verdict.DOWNLOAD, InterceptPolicy.classify(null, "application/pdf"))
        assertEquals(Verdict.DOWNLOAD, InterceptPolicy.classify("inline; filename=\"a.pdf\"", "application/pdf"))
        assertEquals(Verdict.DOWNLOAD, InterceptPolicy.classify(null, "application/octet-stream"))
        assertEquals(Verdict.DOWNLOAD, InterceptPolicy.classify(null, "application/x-hwp"))
        assertEquals(Verdict.DOWNLOAD, InterceptPolicy.classify(null, "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
        assertEquals(Verdict.DOWNLOAD, InterceptPolicy.classify(null, "application/zip"))
        assertEquals(Verdict.DOWNLOAD, InterceptPolicy.classify(null, "text/csv; charset=utf-8"))
        assertEquals(Verdict.DOWNLOAD, InterceptPolicy.classify(null, "binary/octet-stream"))
    }

    @Test fun renderableTypesArePages() {
        assertEquals(Verdict.PAGE, InterceptPolicy.classify(null, "text/html; charset=EUC-KR"))
        assertEquals(Verdict.PAGE, InterceptPolicy.classify("inline", "text/html"))
        assertEquals(Verdict.PAGE, InterceptPolicy.classify(null, "text/plain"))
        assertEquals(Verdict.PAGE, InterceptPolicy.classify(null, "application/json"))
        assertEquals(Verdict.PAGE, InterceptPolicy.classify(null, "application/xhtml+xml"))
        assertEquals(Verdict.PAGE, InterceptPolicy.classify(null, "application/rss+xml"))
        assertEquals(Verdict.PAGE, InterceptPolicy.classify(null, "image/png"))
        assertEquals(Verdict.PAGE, InterceptPolicy.classify(null, "video/mp4"))
        // 형식을 모르면 WebView가 판정하게 둔다
        assertEquals(Verdict.PAGE, InterceptPolicy.classify(null, null))
        assertEquals(Verdict.PAGE, InterceptPolicy.classify(null, ""))
    }

    @Test fun contentTypeParts() {
        assertEquals("text/html", InterceptPolicy.mimeOf("Text/HTML; charset=euc-kr"))
        assertEquals("euc-kr", InterceptPolicy.charsetOf("text/html; charset=euc-kr"))
        assertEquals("UTF-8", InterceptPolicy.charsetOf("text/html;charset=\"UTF-8\""))
        assertNull(InterceptPolicy.charsetOf("text/html"))
        assertNull(InterceptPolicy.charsetOf(null))
    }

    @Test fun learnKeyIgnoresQueryNumbersAndIds() {
        assertEquals("a.example.com/dlx/once/file", InterceptPolicy.learnKey("A.example.com", "/dlx/once/file"))
        assertEquals(InterceptPolicy.learnKey("h", "/files/1234/get"), InterceptPolicy.learnKey("h", "/files/98/get"))
        assertEquals(
            InterceptPolicy.learnKey("h", "/f/0a1b2c3d4e5f60718293a4b5c6d7e8f9/doc.PDF"),
            InterceptPolicy.learnKey("h", "/f/ffeeddccbbaa00112233445566778899/doc.pdf"),
        )
        assertFalse(InterceptPolicy.learnKey("h", "/a/view") == InterceptPolicy.learnKey("h", "/a/list"))
    }

    @Test fun sameSiteUsesRegistrableDomain() {
        assertTrue(InterceptPolicy.sameSite("www.example.co.kr", "file.example.co.kr"))
        assertTrue(InterceptPolicy.sameSite("m.example.com", "cdn.example.com"))
        assertFalse(InterceptPolicy.sameSite("a.co.kr", "b.co.kr"))
        assertFalse(InterceptPolicy.sameSite("example.com", "example.org"))
        assertTrue(InterceptPolicy.sameSite("10.0.2.2", "10.0.2.2"))
        assertFalse(InterceptPolicy.sameSite("10.0.2.2", "10.0.2.3"))
        assertFalse(InterceptPolicy.sameSite("", "example.com"))
    }

    @Test fun redirectDocumentEscapesTheAddress() {
        val h = InterceptPolicy.redirectHtml("https://e.com/a?x=1&y=\"</script><b>")
        assertTrue(h, h.contains("location.replace(\"https://e.com/a?x=1\\u0026y=\\\"\\u003c/script\\u003e\\u003cb\\u003e\")"))
        assertFalse(h.substringAfter("location.replace(").substringBefore("</script>").contains("<"))
        assertTrue(h, h.contains("content=\"0;url=https://e.com/a?x=1&amp;y=&quot;&lt;/script&gt;&lt;b&gt;\""))
    }

    @Test fun garbledHeaderIsDetected() {
        assertTrue(InterceptPolicy.garbled("attachment; filename=\"" + 0xFFFD.toChar() + 0xFFFD.toChar() + ".hwp\""))
        assertFalse(InterceptPolicy.garbled("attachment; filename=\"한글.hwp\""))
        assertFalse(InterceptPolicy.garbled(null))
    }
}
