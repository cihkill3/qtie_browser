package com.orbit.browser.data

import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.webkit.WebView

/**
 * 인터넷 사용 기록 삭제 (명세 8.4, W34). 항목을 골라 지운다. 앱에 실제로 있는 것만 항목으로 둔다:
 * 검색어 기록은 따로 저장하지 않고(방문 기록에서 추천), 양식 자동 완성·비밀번호는 앱이 저장하지 않는다.
 */
object BrowsingData {

    enum class Item(val key: String) {
        /** 방문 기록(주소·제목·시각)과, 방문에서 배워 둔 다운로드 주소. 기간을 고를 수 있다. */
        HISTORY("history"),
        /** 쿠키와 사이트 저장소(localStorage·IndexedDB 등). 로그인이 풀린다. 기간 없이 전부. */
        COOKIES("cookies"),
        /** WebView의 HTTP 캐시와 앱 캐시 폴더. 기간 없이 전부. */
        CACHE("cache"),
        /** 다운로드 목록의 끝난 항목. 받은 파일은 그대로 둔다. 기간을 고를 수 있다. */
        DOWNLOADS("downloads"),
        /** 열린 탭(모두 닫고 로컬 페이지 탭 하나)과 저장해 둔 탭 복원 정보. */
        TABS("tabs"),
        /** 사이트별로 정해 둔 것: 팝업 허용 사이트, HTTP로 여는 사이트, 광고 차단 예외 사이트, 사이트별 최적화·새로 불러오기 설정. */
        SITE("site");

        companion object {
            fun parse(text: String): Set<Item> = text.split(',').mapNotNull { k -> values().firstOrNull { it.key == k.trim() } }.toSet()
            fun format(items: Set<Item>): String = values().filter { it in items }.joinToString(",") { it.key }
        }
    }

    /** "지금 삭제" 창에서 처음 체크돼 있는 것. */
    val DEFAULT_NOW: Set<Item> = setOf(Item.HISTORY, Item.CACHE)

    /** "종료 시 데이터 삭제"의 기본 항목: W34 전의 동작(기록·쿠키·사이트 데이터·캐시)과 같다. */
    val DEFAULT_EXIT: Set<Item> = setOf(Item.HISTORY, Item.COOKIES, Item.CACHE)

    /** 설정 화면에서 "열린 탭"을 지웠다: 탭 화면이 돌아올 때(onResume) 한 번 가져가 탭을 닫는다. */
    @Volatile private var closeTabsPending = false
    fun takeCloseTabs(): Boolean = closeTabsPending.also { closeTabsPending = false }

    /**
     * [items]를 지운다. [since]가 0보다 크면 방문 기록·다운로드 기록은 그 시각(ms) 뒤의 것만 지운다(나머지 항목은 늘 전부).
     * 메인 스레드에서 부른다(캐시를 지우려고 WebView를 잠깐 만든다).
     */
    fun clear(context: Context, items: Set<Item>, since: Long = 0L) {
        val app = context.applicationContext
        if (Item.HISTORY in items) {
            BrowserDb.get(app).clearHistory(since)
            // 기억해 둔 다운로드 주소(W20-5)도 방문 흔적이다. 시각이 없어 기간과 관계없이 지운다(다시 배운다)
            com.orbit.browser.browser.download.DownloadIntercept.clearLearned(app)
        }
        if (Item.COOKIES in items) {
            // 지우기가 끝난 뒤에 저장 파일에 쓴다 (W35 리뷰). 바로 쓰는 것도 남긴다: 종료 시 삭제는 곧 프로세스가 끝날 수 있다
            val cm = CookieManager.getInstance()
            CookieClear.all(cm)
            try { cm.flush() } catch (_: Throwable) { }
            WebStorage.getInstance().deleteAllData()
        }
        if (Item.CACHE in items) {
            // HTTP 캐시는 WebView를 통해서만 제대로 비운다(앱 전체 캐시가 지워진다). 그 밖의 캐시 폴더 파일도 지운다
            try {
                val w = WebView(app)
                w.clearCache(true)
                w.destroy()
            } catch (_: Throwable) { }
            app.cacheDir.listFiles()?.forEach { it.deleteRecursively() }
        }
        if (Item.DOWNLOADS in items) com.orbit.browser.browser.download.Downloads.store(app).clearFinished(since)
        if (Item.TABS in items) {
            Prefs(app).savedSession = ""
            closeTabsPending = true
        }
        if (Item.SITE in items) {
            val p = Prefs(app)
            p.popupAllow = emptyList()
            p.httpAllow = emptyList()
            p.clearAllowlist()
            p.siteOverrides = emptyMap()
            com.orbit.browser.browser.HttpsFirst.resetSession()
        }
    }
}
