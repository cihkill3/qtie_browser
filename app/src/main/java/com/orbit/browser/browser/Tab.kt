package com.orbit.browser.browser

import android.os.Bundle
import android.webkit.WebView
import java.util.concurrent.atomic.AtomicInteger

/**
 * Bir sekme. Düşük bellekli cihazlarda aynı anda yalnızca birkaç [webView]
 * canlı tutulur; geri kalanı [savedState] içinde saklanır ve gerektiğinde
 * yeniden canlandırılır.
 */
class Tab(val id: Long, val incognito: Boolean) {

    var webView: OrbitWebView? = null
    var savedState: Bundle? = null

    /** Bu sekmenin WebView'ine bağlı kozmetik köprüsü; WebView ile birlikte doğar ve ölür. */
    var bridge: CosmeticBridge? = null

    /**
     * Bu sekmeyi `window.open` ile açan sekme. Bu sekme önündeyken açan
     * uyutulmaz; yoksa `window.opener` kopar (OAuth açılır pencereleri
     * sonucu ona `postMessage` ile döndürür).
     */
    var opener: Tab? = null

    /**
     * 이 탭을 연 탭(새 탭 버튼, 링크를 새 탭으로, 새 창). 선택된 이 탭을 닫으면 그 탭으로 돌아간다 (W25-4, 명세 5.1).
     * [opener]와 달리 휴면·새 창 판정에는 쓰지 않는다. 저장하지 않으므로 앱을 다시 켜면 없다.
     */
    var parent: Tab? = null

    /**
     * 새 창으로 막 만들어져 첫 메인 프레임 요청을 기다리는 중 (W20-1). 첫 요청에서 광고 팝업 규칙을 확인한다.
     * 요청 가로채기 스레드에서 읽고 지운다.
     */
    @Volatile
    var popupPending: Boolean = false

    /** 이 탭을 새 창으로 연 페이지의 주소. 팝업 규칙 판정과 다운로드 Referer에 쓴다. */
    @Volatile
    var popupOpenerUrl: String = ""

    /** 아직 아무 페이지도 열지 못한 새 창 탭인가 (다운로드·외부 앱으로 끝났으면 닫는다). */
    val isBlankPopup: Boolean get() = opener != null && pageUrl.isEmpty() && !isHome

    /** Henüz WebView oluşturulmadan yüklenmesi istenen adres. */
    var pendingUrl: String? = null

    /** Arka plan iş parçacığından okunur (istek filtreleme). */
    @Volatile
    var pageUrl: String = ""

    @Volatile
    var allowlisted: Boolean = false

    /**
     * 가장 최근 메인 프레임 요청 주소 (요청 가로채기 스레드에서 씀). onPageStarted가 [pageUrl]을 채우기 전에
     * 하위 요청이 오면 이것으로 판정한다 (W5: 새 탭 첫 페이지의 광고 요청이 그냥 통과하던 경쟁).
     */
    @Volatile
    var mainFrameUrl: String = ""

    /** 사용자 동작 없이 페이지가 일으킨 다운로드 판정과 막아 둔 파일 (W32). */
    val autoDl = com.orbit.browser.browser.download.AutoDownloads()

    /**
     * 이 탭에서 사용자가 바꾼 영상 재생 속도(사이트 → 속도, 명세 5.19 W23). 탭을 닫으면 없어지고 저장하지 않는다.
     * 메인 스레드에서만 쓴다.
     */
    val rates = LinkedHashMap<String, Double>()

    /** 이 탭에서 보던 영상의 재생 위치(명세 5.20 W24). 페이지를 다시 불러온 뒤 이어 보는 데 쓴다. 메인 스레드에서만 쓴다. */
    val pos = com.orbit.browser.media.PosKeep.State()

    /** 소리 있는 자동 재생 허용 판정 (W20-7). 메인 스레드에서만 쓴다. */
    val sound = SoundGate()

    var title: String = ""
    var progress: Int = 100
    var desktopMode: Boolean = false

    /** HTTPS 우선 모드 (W31): 시도 중인 올리기와 마지막으로 띄운 경고 화면. */
    var httpsTry: HttpsFirst.Try? = null
    @Volatile var httpsWarn: HttpsFirst.Warn? = null
    /** 오류 화면 자리에 넣으려고 기다리는 경고 화면 주소. */
    var httpsWarnPending: String? = null
    /** 그 대기를 만든, 열지 못한 주소들(올려 본 https 주소와 실제로 실패한 주소)과 남은 타이머 (W35). */
    var httpsWarnFailed: List<String> = emptyList()
    var httpsWarnTimers: List<Runnable> = emptyList()

    /** 보이지 않는 동안 데스크톱 모드가 바뀌었다 (W31): 다음에 이 탭을 보일 때 한 번 다시 불러온다. */
    var reloadOnShow: Boolean = false

    /** Başlangıç ekranı gösteriliyor; WebView boş bir belge tutar. */
    var isHome: Boolean = false

    /**
     * 로컬 페이지에서 링크로 나간 탭 (W5). 웹 기록으로 더 뒤로 갈 곳이 없으면 뒤로가기가
     * 탭을 닫지 않고 로컬 페이지로 돌아간다. 로컬 페이지에서 한 번 더 뒤로가면 닫힌다.
     */
    var openedFromHome: Boolean = false

    private val blocked = AtomicInteger(0)

    var blockedOnPage: Int
        get() = blocked.get()
        set(value) { blocked.set(value); if (value == 0) recentBlocked.clear() }

    fun countBlocked(): Int = blocked.incrementAndGet()

    /** 이 페이지에서 막은 요청 (최근 80개, "시각 종류 주소"). 방패 시트 진단용 (W12). */
    val recentBlocked = java.util.concurrent.ConcurrentLinkedDeque<String>()

    fun noteBlocked(type: String, url: String) {
        val t = java.text.SimpleDateFormat("HH:mm:ss.SSS", java.util.Locale.US).format(java.util.Date())
        recentBlocked.addFirst("$t $type $url")
        while (recentBlocked.size > 80) recentBlocked.pollLast()
    }

    val isLive: Boolean get() = webView != null

    // ------------------------------------------------ 앱 기록 (명세 7.3, D-06 주소 목록 방식)

    /** 저장소의 탭 id (UUID). 시크릿 탭은 저장하지 않는다. */
    var storeId: String = java.util.UUID.randomUUID().toString()

    /** 앱 기록 창 (최대 20개)과 그 안의 현재 위치. */
    var history: List<com.orbit.browser.data.store.NavEntry> = emptyList()
    var historyIndex: Int = 0

    /** WebView 스택의 첫 항목이 [history]의 몇 번째인가. 음수면 스택 앞부분이 창 밖으로 밀렸다. */
    var stackBase: Int = 0

    /** WebView 스택 뒤에 이어지는 가상 항목(재시작 후 앞으로 갈 곳). 새 링크로 이동하면 버린다. */
    var virtualAfter: List<com.orbit.browser.data.store.NavEntry> = emptyList()

    /** 가상 항목으로 이동 중이면 그 [history] 위치, 아니면 -1. */
    var pendingVirtual: Int = -1

    /** 마지막으로 본 WebView 스택 길이 (새 이동 판별용). */
    var lastStackSize: Int = 0

    var lastAccessAt: Long = 0L

    /** POST로 연 메인 프레임 주소 (7.3: REQUIRES_USER_ACTION 표시용). 요청 가로채기 스레드에서 쓴다. */
    private val postedUrls = LinkedHashSet<String>()

    /** 메인 프레임 요청마다 호출. POST면 기억하고, 같은 주소를 GET으로 다시 열면 지운다. */
    fun noteMainFrameRequest(url: String, method: String?) = synchronized(postedUrls) {
        if (method.equals("POST", ignoreCase = true)) {
            postedUrls.remove(url)
            postedUrls.add(url)
            if (postedUrls.size > MAX_POSTED) postedUrls.remove(postedUrls.first())
        } else {
            postedUrls.remove(url)
        }
    }

    fun wasPosted(url: String): Boolean = synchronized(postedUrls) { url in postedUrls }

    /** 최근에 POST로 요청한 주소(모든 프레임, 주소 → 시각). 다운로드 응답이 POST의 것인지 판정한다 (W20-1). */
    private val recentPosts = LinkedHashMap<String, Long>()

    fun notePost(url: String) = synchronized(recentPosts) {
        val u = url.substringBefore('#')
        recentPosts.remove(u)
        recentPosts[u] = android.os.SystemClock.elapsedRealtime()
        while (recentPosts.size > 16) recentPosts.remove(recentPosts.keys.first())
    }

    fun postedRecently(url: String): Boolean = synchronized(recentPosts) {
        val t = recentPosts[url.substringBefore('#')] ?: return false
        android.os.SystemClock.elapsedRealtime() - t < 120_000
    }

    /** 파일 선택·권한 요청 중: 휴면시키지 않는다 (명세 7.1). */
    var holdAlive: Boolean = false

    /** Görüntülenecek adres: canlı WebView yoksa saklanan bilgi kullanılır. */
    fun displayUrl(): String = pendingUrl ?: pageUrl

    private companion object {
        const val MAX_POSTED = 32
    }
}
