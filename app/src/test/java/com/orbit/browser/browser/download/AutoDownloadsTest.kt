package com.orbit.browser.browser.download

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoDownloadsTest {
    private val pdf = "https://a.example/front/attach/preview/1"

    private fun file(url: String, name: String = "a.pdf", mime: String? = "application/pdf") =
        AutoDownloads.Blocked(url, name, mime, 1000, null, null)

    @Test fun frameWithoutGestureIsAuto() {
        val a = AutoDownloads()
        a.onDocument()
        a.onFrameRequest(pdf, gesture = false, now = 1_000)
        assertTrue(a.isAuto(pdf, 1_500))
        assertTrue("주소의 # 뒤는 보지 않는다", a.isAuto("$pdf#page=2", 1_500))
    }

    @Test fun frameWithGestureAsks() {
        val a = AutoDownloads()
        a.onFrameRequest(pdf, gesture = true, now = 1_000)
        assertFalse(a.isAuto(pdf, 1_500))
    }

    @Test fun recentTapMeansUser() {
        // 버튼을 누르면 스크립트가 숨은 iframe으로 받는 방식: 요청에 사용자 동작이 안 붙어 와도 방금 눌렀으면 묻는다
        val a = AutoDownloads()
        a.onUserTap(10_000)
        a.onFrameRequest(pdf, gesture = false, now = 12_000)
        assertFalse(a.isAuto(pdf, 12_500))
        // 누른 지 오래됐으면 자동
        a.onFrameRequest(pdf, gesture = false, now = 10_000 + AutoDownloads.TAP_MS + 1)
        assertTrue(a.isAuto(pdf, 10_000 + AutoDownloads.TAP_MS + 500))
    }

    @Test fun tapOnPreviousDocumentDoesNotCount() {
        // 링크를 눌러 온 페이지가 열리자마자 띄운 iframe: 그 누름은 이전 문서의 것이다
        val a = AutoDownloads()
        a.onUserTap(1_000)
        a.onDocument()
        a.onFrameRequest(pdf, gesture = false, now = 1_800)
        assertTrue(a.isAuto(pdf, 2_000))
    }

    @Test fun mainFrameAndOtherSchemesAsk() {
        val a = AutoDownloads()
        a.onMainRequest("https://a.example/file.zip", 1_000)
        assertFalse(a.isAuto("https://a.example/file.zip", 1_200))
        assertFalse(a.isAuto("blob:https://a.example/123", 1_200))
        assertFalse(a.isAuto("data:text/plain,hi", 1_200))
    }

    @Test fun unknownUrlAfterAutoFrameIsAuto() {
        // 프레임 요청이 리다이렉트되어 다른 주소에서 다운로드가 시작됐다
        val a = AutoDownloads()
        a.onDocument()
        a.onFrameRequest("https://a.example/go/1", gesture = false, now = 1_000)
        assertTrue(a.isAuto("https://cdn.example/x.pdf", 2_000))
        assertFalse("너무 늦으면 묻는다", a.isAuto("https://cdn.example/x.pdf", 1_000 + AutoDownloads.UNKNOWN_MS + 1))
    }

    @Test fun unknownUrlAsksWhenUserActed() {
        val a = AutoDownloads()
        a.onDocument()
        a.onFrameRequest("https://a.example/ad", gesture = false, now = 1_000)
        // 방금 눌렀다(download 속성 링크 등)
        a.onUserTap(3_000)
        assertFalse(a.isAuto("https://a.example/get/1", 3_200))
        // 메인 프레임 이동이 걸려 있다(주소창·링크로 간 주소가 리다이렉트되어 파일로 끝남)
        val b = AutoDownloads()
        b.onDocument()
        b.onFrameRequest("https://a.example/ad", gesture = false, now = 1_000)
        b.onMainRequest("https://a.example/redir", 2_000)
        assertFalse(b.isAuto("https://cdn.example/file.zip", 2_500))
    }

    @Test fun noFramesMeansAsk() {
        val a = AutoDownloads()
        a.onDocument()
        assertFalse(a.isAuto("https://a.example/x.pdf", 1_000))
    }

    @Test fun blockedListDedupesAndClears() {
        val a = AutoDownloads()
        assertTrue(a.add(file(pdf)))
        assertFalse(a.add(file("$pdf#x")))
        assertTrue(a.add(file("https://a.example/2", "b.zip", "application/zip")))
        assertEquals(2, a.blocked.size)
        assertTrue(a.blocked[0].isPdf)
        assertFalse(a.blocked[1].isPdf)
        assertEquals("a.pdf", a.find("$pdf#y")?.name)
        a.dismissed = true
        assertTrue(a.add(file("https://a.example/3")))
        assertFalse("새로 막힌 것이 생기면 알림 줄이 다시 보인다", a.dismissed)
        a.onDocument()
        assertTrue(a.blocked.isEmpty())
    }

    @Test fun pdfByNameWhenMimeIsGeneric() {
        assertTrue(file("https://a.example/1", "문서.PDF", "application/octet-stream").isPdf)
        assertFalse(file("https://a.example/1", "문서.hwp", null).isPdf)
    }
}
