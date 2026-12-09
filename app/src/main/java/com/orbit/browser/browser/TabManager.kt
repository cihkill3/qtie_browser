package com.orbit.browser.browser

import android.content.Context
import android.os.Bundle
import android.view.ViewGroup
import android.webkit.WebView
import android.widget.FrameLayout
import com.orbit.browser.adblock.AdblockService
import com.orbit.browser.data.Prefs

/**
 * Sekmeler ve — asıl önemlisi — canlı WebView sayısı.
 *
 * Her WebView kendi oluşturucu (renderer) belleğini tutar; 1 GB RAM'li bir
 * cihazda birkaç tanesi bile sistemi takas etmeye zorlar. Bu yüzden yalnızca
 * [Prefs.liveTabLimit] kadar sekme canlı kalır, geri kalanı durumu diske
 * değil belleğe serileştirilip yok edilir ve seçildiğinde canlandırılır.
 */
class TabManager(
    private val context: Context,
    private val container: FrameLayout,
    private val prefs: Prefs,
    private val adblock: AdblockService,
    private val clientCallbacks: OrbitWebViewClient.Callbacks,
    private val chromeHost: OrbitChromeClient.Host,
    private val onDownload: (tab: Tab, url: String, userAgent: String?, contentDisposition: String?, mimeType: String?, size: Long) -> Unit
) {

    private val _tabs = ArrayList<Tab>()
    val tabs: List<Tab> get() = _tabs

    /** En son kullanılan canlı sekmeler; baştaki en yenidir. */
    private val liveOrder = ArrayList<Tab>()

    private var nextId = 1L

    var current: Tab? = null
        private set

    val size: Int get() = _tabs.size

    /**
     * 선택 탭이 다른 탭으로 바뀌기 직전(앞 탭의 WebView가 아직 붙어 있을 때). 영상 전체화면을 닫는 데 쓴다 (W22):
     * 전체화면인 채로 탭이 바뀌면 전체화면 층이 새 탭의 페이지를 가린다.
     */
    var onBeforeSwitch: (() -> Unit)? = null

    /** [parent]: 이 탭을 연 탭(사용자가 탭 화면에서 연 새 탭·링크). 복원한 탭과 다른 앱이 보낸 링크는 null. */
    fun newTab(url: String?, incognito: Boolean = false, select: Boolean = true, parent: Tab? = null): Tab {
        val tab = Tab(nextId++, incognito)
        tab.parent = parent
        tab.pendingUrl = url
        tab.isHome = url == null || url == Prefs.HOME_URL
        // 새 탭은 선택 탭 오른쪽 (명세 5.1)
        _tabs.add(insertIndex(), tab)
        if (select) select(tab)
        return tab
    }

    /**
     * `window.open` için hazır WebView'li sekme: transport'a canlı bir görünüm
     * verilmezse açılan pencere boş bir sekmeye düşer. WebView bu yüzden
     * hemen kurulur.
     *
     * Eskiden bu sekme [liveOrder]'a hiç girmiyordu: ne [Prefs.liveTabLimit]
     * ne de [trimMemory] ona ulaşabiliyordu. Her açılır pencere, sekme elle
     * kapatılana kadar kendi oluşturucusuyla arka planda canlı kalıyor ve
     * süreç belleği OOM'a kadar büyüyordu. Artık listenin en sonuna (ilk
     * uyutulacak yere) eklenir.
     *
     * Burada seçilmez ve sınır uygulanmaz: açan WebView, transport mesajı
     * işlenene kadar canlı kalmalı, yoksa açılır pencere içeriğini alamaz.
     * Seçimi o mesajdan sonra çağıran yapar.
     */
    fun newWebTab(): Tab? {
        val tab = Tab(nextId++, current?.incognito == true)
        try {
            // Hiçbir şey yüklenmez: Chromium daha önce gezinmiş bir WebView'i
            // açılır pencere olarak reddedip uygulamayı çökertiyor
            // ("New WebView for popup window must not have been previously
            // navigated"). İçeriği açan sayfa verecek.
            wake(tab, load = false)
        } catch (_: Throwable) {
            return null
        }
        tab.opener = current
        tab.parent = current
        _tabs.add(insertIndex(), tab)
        liveOrder.add(tab)
        return tab
    }

    private fun insertIndex(): Int {
        val i = current?.let { _tabs.indexOf(it) } ?: -1
        return if (i < 0) _tabs.size else i + 1
    }

    fun select(tab: Tab) {
        if (current === tab && (tab.isLive || idleHome(tab))) return
        if (current != null && current !== tab) onBeforeSwitch?.invoke()
        current?.let { detachView(it) }
        current = tab

        // Başlangıç ekranı yerel bir görünüm. WebView'i burada kurmak, soğuk
        // açılışta WebView sağlayıcısının yüklenmesini (zayıf cihazda birkaç
        // yüz milisaniye, üstelik ana iş parçacığında) ilk kareden önce
        // yapmak demekti. Adres girilene kadar beklenir.
        if (idleHome(tab)) {
            touch(tab)
            // detachView가 모든 WebView의 타이머를 멈췄다(전역). 로컬 페이지로 오면 다시 켤 WebView가 없어
            // 백그라운드 재생 탭까지 멈춘 채였다 (FIX P2-9). 살아 있는 아무 WebView로 다시 켠다.
            liveOrder.firstNotNullOfOrNull { it.webView }?.resumeTimers()
            return
        }

        val fresh = tab.webView == null
        val web = wake(tab)
        container.addView(web, 0)
        web.onResume()
        web.resumeTimers()
        touch(tab)
        // 뒤에 있는 동안 데스크톱 모드가 바뀐 탭 (W31). 방금 새로 만든 WebView는 이미 새 설정으로 불러온다.
        if (tab.reloadOnShow) {
            tab.reloadOnShow = false
            if (!fresh && !tab.isHome) web.reload()
        }
    }

    /** Henüz gerçek bir adres yüklenmemiş başlangıç sekmesi. */
    private fun idleHome(tab: Tab): Boolean =
        tab.isHome && tab.savedState == null &&
            (tab.pendingUrl == null || tab.pendingUrl == Prefs.HOME_URL)

    fun close(tab: Tab) {
        val index = _tabs.indexOf(tab)
        if (index < 0) return
        _tabs.remove(tab)
        liveOrder.remove(tab)
        for (t in _tabs) {
            if (t.opener === tab) t.opener = null
            // 닫힌 탭이 연 탭들은 그 위 탭을 잇는다 (A가 B를, B가 C를 열고 B를 닫았으면 C를 닫을 때 A로)
            if (t.parent === tab) t.parent = tab.parent
        }

        // Önce geçerli sekmeyi değiştir, sonra WebView'i yok et: WebView
        // yok edildiğinde odak başka bir görünüme taşınır ve odak
        // dinleyicileri (adres çubuğu dahil) o anda eski sekmeyi okumasın.
        if (current === tab) {
            onBeforeSwitch?.invoke()
            current = null
            // 선택 탭을 닫으면 그 탭을 연 탭, 없으면 오른쪽, 없으면 왼쪽. 마지막 탭이면 로컬 페이지 탭 (명세 5.1, W25-4)
            val next = _tabs.getOrNull(TabOrder.afterClose(index, _tabs.size, tab.parent?.let { _tabs.indexOf(it) } ?: -1))
            if (next != null) select(next) else newTab(Prefs.HOME_URL, false)
        }

        val lastIncognito = tab.incognito && _tabs.none { it.incognito }
        tab.webView?.let {
            (it.parent as? ViewGroup)?.removeView(it)
            // Gizli profilin HTTP önbelleği profil başına tutulur ve
            // `LOAD_NO_CACHE`e rağmen yazılıyor; çerez/depolama gibi oturum
            // bitince silinsin. Profilin son WebView'i üzerinden temizlenir.
            if (lastIncognito) it.clearCache(true)
            WebViewFactory.destroy(it)
        }
        release(tab)
        tab.savedState = null
        tab.opener = null
        tab.parent = null
        // 마지막 시크릿 탭이 휴면 중이었다면 위에서 캐시를 못 지웠다: 같은 프로필의 임시 WebView로 지운다 (리뷰 11)
        if (lastIncognito && tab.webView == null) {
            try {
                val w = android.webkit.WebView(context)
                if (IncognitoProfiles.attach(w) != null) w.clearCache(true)
                w.destroy()
            } catch (_: Throwable) { }
        }
        // Son gizli sekme de kapandı: gizli oturumun verisi silinir, sonraki
        // gizli sekme boş bir profille başlar.
        if (lastIncognito) IncognitoProfiles.endSession()
    }

    fun closeAll() {
        for (t in ArrayList(_tabs)) {
            t.webView?.let { WebViewFactory.destroy(it) }
            release(t)
            t.savedState = null
        }
        _tabs.clear()
        liveOrder.clear()
        current = null
        IncognitoProfiles.endSession()
    }

    /** Sekmeyi görünümden ayırır ama listede tutar. */
    private fun detachView(tab: Tab) {
        val web = tab.webView ?: return
        web.onPause()
        web.pauseTimers()
        (web.parent as? ViewGroup)?.removeView(web)
    }

    private fun wake(tab: Tab, load: Boolean = true): WebView {
        tab.webView?.let { return it }

        // Köprü sekmeye özel: genel kozmetik CSS'i eşzamansız hesaplanıp
        // *doğru* WebView'e geri itiliyor.
        val bridge = CosmeticBridge(adblock, prefs)
        val web = try {
            WebViewFactory.create(context, prefs, bridge, tab.incognito)
        } catch (e: IncognitoUnavailableException) {
            // 시크릿 분리를 못 하면 이 탭은 열지 않는다 (FIX P1-3). 호출 흐름을 깨지 않도록 네트워크가 막힌
            // 빈 WebView를 돌려주고, 다음 차례에 탭을 닫고 알린다. 쿠키·저장소는 쓰지 않는다.
            val dead = OrbitWebView(context).apply {
                settings.javaScriptEnabled = false
                settings.blockNetworkLoads = true
                settings.domStorageEnabled = false
            }
            tab.webView = dead
            container.post { onIncognitoUnavailable?.invoke(tab) }
            return dead
        }
        bridge.attach(web)
        tab.bridge = bridge
        web.webViewClient = OrbitWebViewClient(context, tab, adblock, prefs, clientCallbacks)
        web.webChromeClient = OrbitChromeClient(tab, chromeHost)
        web.setDownloadListener { url, ua, disposition, mime, size ->
            // 사용자가 시작하지 않은 프레임의 다운로드(첫 화면의 PDF iframe 등)는 묻지 않고 막아 둔다 (W32)
            if (tab.autoDl.isAuto(url, android.os.SystemClock.elapsedRealtime())) {
                val file = com.orbit.browser.browser.download.AutoDownloads.Blocked(
                    url, DownloadPolicy.fileName(url, disposition, mime), mime, size, disposition, ua,
                )
                if (clientCallbacks.onAutoDownload(tab, file)) return@setDownloadListener
            }
            onDownload(tab, url, ua, disposition, mime, size)
        }
        com.orbit.browser.browser.download.PageDownloads.of(web)?.onOpenFile = { u -> clientCallbacks.onBlockedFileTapped(tab, u) }
        // Sekme uyandığında masaüstü tercihi korunmalı.
        // 데스크톱 모드는 전체 설정이다 (W31): 새 탭·깨어난 탭도 같은 상태로.
        tab.desktopMode = prefs.desktopGlobal
        if (tab.desktopMode) WebViewFactory.applyDesktopMode(web, true)
        web.onUserTap = {
            tab.autoDl.onUserTap(android.os.SystemClock.elapsedRealtime())
            SoundGate.onTap(tab.sound, web, prefs)
        }
        com.orbit.browser.media.RateKeep.attach(web, tab.rates) { tab.pageUrl }
        com.orbit.browser.media.PosKeep.attach(web, tab.pos, remember = !tab.incognito)
        // 이미 열려 있던 탭의 WebView를 새로 만드는 것(휴면에서 깨움, 렌더러 종료 뒤, 탭 복원)은 사용자의 이동이 아니다:
        // 다시 불러온 문서에서 보던 영상 위치로 돌아간다 (W24)
        tab.pos.markAuto(tab.pendingUrl ?: tab.pageUrl)
        tab.webView = web

        val state = tab.savedState
        val restored = state != null && web.restoreState(state) != null
        if (!restored && load) {
            val url = tab.pendingUrl ?: tab.pageUrl.takeIf { it.isNotEmpty() } ?: prefs.homePage
            // Başlangıç ekranı yerel bir görünüm; WebView boş belge tutar.
            web.loadUrl(HttpsFirstNav.begin(tab, web, prefs, if (url == Prefs.HOME_URL) BLANK else url), extraHeaders())
        }
        // Bekleyen adres burada temizlenmez: `loadUrl` eşzamansız çalışır,
        // `onPageStarted` yolda ve `pageUrl` hâlâ boş. Adres çubuğunu
        // ("yeni sekme açıldı ama üstte hâlâ eski URL görünüyor" hatası)
        // yönlendirme anında güncel tutmak için bekleyen URL, gerçek gezinme
        // başlayınca `OrbitWebViewClient.onPageStarted` içinde sıfırlanır;
        // durum geri yüklendiyse zaten anlamsız olduğu için hemen düşer.
        if (restored) tab.pendingUrl = null
        return web
    }

    /** Sekmeyi canlı listede en öne alır ve sınırı aşanları uyutur. */
    private fun touch(tab: Tab) {
        liveOrder.remove(tab)
        liveOrder.add(0, tab)
        val limit = prefs.liveTabLimit.coerceAtLeast(1)
        // Önde bir açılır pencere varsa açanı da canlı kalır: sınır en
        // fazla bir WebView aşılır.
        val opener = current?.opener
        while (liveOrder.size > limit) {
            // Korunan sekmeler uyutulamaz ama listeden de düşmemeli: düşerse
            // canlı WebView'leri bir daha ne sınıra ne [trimMemory]'ye takılır.
            // 현재 탭, 열린 창의 부모, 재생 중인 탭, 파일 선택 중인 탭은 휴면시키지 않는다 (명세 7.1)
            val victim = liveOrder.lastOrNull { canSleep(it) } ?: break
            liveOrder.remove(victim)
            hibernate(victim)
        }
    }

    /**
     * 살아 있는 WebView를 모두 다시 만든다 (W4: 웹 다크 모드 전환). WebView의 다크 판정은 만들 때의
     * 테마 문맥을 따르므로, 상태를 저장해 휴면시킨 뒤 현재 탭을 다시 깨운다. 기록·스크롤은 saveState로 유지.
     */
    fun recreateLive() {
        val cur = current
        // 재생 중·파일 선택 중인 탭은 지금 다시 만들지 않는다(다음에 깨어날 때 반영) (FIX P2-9)
        for (t in ArrayList(liveOrder)) {
            if (t === cur || canSleep(t)) { liveOrder.remove(t); hibernate(t) }
        }
        if (cur != null) select(cur)
    }

    /**
     * 휴면시켜도 되는 탭인가 — 휴면 공통 정책 (FIX P2-9, 명세 7.1). 현재 탭, 열린 창의 부모,
     * 파일 선택·권한 요청 중인 탭, 소리를 내는 탭은 휴면·재생성하지 않는다.
     */
    private fun canSleep(tab: Tab): Boolean =
        tab !== current && tab !== current?.opener && !tab.holdAlive &&
            tab.webView?.let { w -> com.orbit.browser.media.MediaPlaybackTracker.isPlaying(w) } != true

    /** 저장된 WebView 상태를 잃은 탭: 앱 기록의 현재 위치에서 다시 시작하도록 맞춘다 (W7 리뷰 10). */
    private fun resetToAppHistory(tab: Tab) {
        tab.stackBase = tab.historyIndex
        tab.virtualAfter = tab.history.drop(tab.historyIndex + 1)
        tab.lastStackSize = 0
    }

    /** Durumu belleğe alıp WebView'i yok eder; oluşturucu belleği geri gelir. */
    private fun hibernate(tab: Tab) {
        val web = tab.webView ?: return
        val bundle = Bundle()
        web.saveState(bundle)
        tab.savedState = bundle
        release(tab)
        WebViewFactory.destroy(web)
    }

    /** WebView'e bağlı her şeyi bırakır; sırada bekleyen sorgular boşa düşer. */
    private fun release(tab: Tab) {
        tab.bridge?.detach()
        tab.bridge = null
        tab.webView = null
    }

    /**
     * Sistem bellek baskısı bildirdiğinde geçerli sekme dışındaki her şey uyur.
     *
     * [critical] ise uyuyan sekmelerin geri/ileri geçmişi (WebView durum
     * paketi) de atılır; sekme yalnızca adresini korur ve seçildiğinde o
     * adresi yeniden yükler. Sekme sayısında üst sınır yok; her biri birkaç
     * yüz KB'lık paket tutabildiği için kritik baskıda bu Java yığını da
     * geri verilir.
     */
    fun trimMemory(critical: Boolean = false) {
        for (tab in ArrayList(liveOrder)) {
            if (canSleep(tab)) {
                liveOrder.remove(tab)
                hibernate(tab)
            }
        }
        if (critical) {
            for (tab in _tabs) {
                if (tab === current || tab.webView != null || tab.savedState == null) continue
                tab.savedState = null
                resetToAppHistory(tab)
                if (!tab.isHome && tab.pendingUrl == null) {
                    tab.pendingUrl = tab.pageUrl.takeIf { it.isNotEmpty() }
                }
            }
        }
    }

    /**
     * Sekmenin oluşturucusu öldü: WebView'i bırakılır, sekme listede kalır ve
     * adresini korur. Seçildiğinde (ya da geçerli sekmeyse hemen, çağıran
     * [select] ile) yeni bir WebView'de yeniden yüklenir. Ölü süreçten durum
     * paketi alınamadığı için geri/ileri geçmişi kaybolur.
     *
     * @return sekme geçerli sekmeyse true
     */
    fun onRendererGone(tab: Tab): Boolean {
        val web = tab.webView ?: return false
        liveOrder.remove(tab)
        release(tab)
        WebViewFactory.destroyDead(web)
        tab.savedState = null
        resetToAppHistory(tab)
        if (!tab.isHome && tab.pendingUrl == null) {
            tab.pendingUrl = tab.pageUrl.takeIf { it.isNotEmpty() }
        }
        return tab === current
    }

    /**
     * 화면이 가려졌다: 현재 페이지와 타이머를 쉬게 한다. 뒤에서 스크립트·애니메이션·네트워크 확인이 CPU와 배터리를 쓰지 않는다.
     * 재생 중이어도 같다 — Play판에는 백그라운드 재생이 없다 (명세 5.8, D-24).
     */
    fun pauseForBackground() {
        val web = current?.webView ?: return
        web.onPause()
        // pauseTimers는 프로세스 전체에 걸린다: 웹앱 창이 앞에 떠 있으면 그 창의 페이지까지 멈춘다 (W20-6).
        // 탭 화면에서 바로 웹앱 창으로 넘어가면 웹앱 창이 먼저 켜지고 탭 화면의 onStop이 뒤에 온다.
        if (WebWindows.foreground <= 0) web.pauseTimers()
        pausedInBackground = true
    }

    /**
     * Ön plana dönüldü. `pauseTimers` süreç genelidir: yalnızca bu sınıfın
     * duraklatmasını değil, web uygulaması penceresinin (`WebappActivity`)
     * kendi `onPause`'unda yaptığı duraklatmayı da geri alır. O pencereden
     * dönünce sekmenin zamanlayıcıları donuk kalıyordu.
     */
    fun resumeFromBackground() {
        val web = current?.webView
        if (pausedInBackground) web?.onResume()
        pausedInBackground = false
        web?.resumeTimers()
    }

    private var pausedInBackground = false

    fun extraHeaders(): Map<String, String> {
        val dnt = if (prefs.doNotTrack) mapOf("DNT" to "1", "Sec-GPC" to "1") else emptyMap()
        // 데이터 절약의 Save-Data (W30): 앱이 직접 여는 요청에만 붙는다
        return dnt + DataSaver.headers(prefs)
    }

    /** 시크릿 분리 실패로 탭을 열 수 없을 때 (MainActivity가 닫고 알림). */
    var onIncognitoUnavailable: ((Tab) -> Unit)? = null

    fun loadInCurrent(url: String) {
        // 탭이 없으면 새 탭이 그 주소를 연다. 예전에는 여기서 한 번 더 loadUrl 해 같은 주소를 두 번 열었다 (W7 리뷰 2).
        val tab = current ?: run { newTab(url); return }
        val leavingHome = tab.isHome && url != Prefs.HOME_URL
        if (leavingHome) tab.openedFromHome = true
        tab.isHome = url == Prefs.HOME_URL
        val target = if (tab.isHome) BLANK else url
        if (tab.isHome) tab.pageUrl = ""
        val web = tab.webView
        if (web != null) {
            web.loadUrl(HttpsFirstNav.begin(tab, web, prefs, target), extraHeaders())
        } else {
            tab.pendingUrl = url
            select(tab)
        }
    }

    private companion object {
        const val BLANK = "about:blank"
    }

    fun updateTheme() {
        // 설정 화면에서 웹 다크 모드를 바꾸고 돌아왔다 (W34): 다크 판정은 WebView를 만들 때의 문맥을 따르므로, 어긋난
        // WebView는 상태를 저장해 휴면시키고 현재 탭은 바로 다시 깨운다(메뉴의 전환 명령은 recreateLive가 같은 일을 한다).
        // 재생 중·파일 선택 중인 뒤쪽 탭은 두었다가 다음에 깨어날 때 반영한다 — 그동안 바탕색은 밝게 둔다(applyBaseBackground).
        val cur = current
        var again = false
        for (t in ArrayList(_tabs)) {
            val w = t.webView ?: continue
            if (!WebViewFactory.darkStale(w, prefs, context)) continue
            if (t === cur || canSleep(t)) {
                liveOrder.remove(t)
                hibernate(t)
                if (t === cur) again = true
            }
        }
        if (again && cur != null) select(cur)
        for (tab in _tabs) {
            tab.webView?.let {
                WebViewFactory.applyTheme(it, prefs)
                // Karartma ayarı ya da tema değişmiş olabilir; taban rengi de
                // yeniden hesaplanır (aksi hâlde eski renk sayfanın altında kalır).
                WebViewFactory.applyBaseBackground(it, prefs, blank = tab.isHome)
            }
        }
    }

    fun saveSession() {
        if (!prefs.restoreTabs) {
            prefs.savedSession = ""
            return
        }
        val nonIncognitoTabs = _tabs.filter { !it.incognito }
        if (nonIncognitoTabs.isEmpty()) {
            prefs.savedSession = ""
            return
        }
        try {
            val array = org.json.JSONArray()
            var selectedIndex = 0
            for ((index, tab) in nonIncognitoTabs.withIndex()) {
                if (tab === current) selectedIndex = index
                val obj = org.json.JSONObject()
                val url = tab.displayUrl()
                obj.put("url", if (tab.isHome) Prefs.HOME_URL else url)
                obj.put("title", tab.title)
                array.put(obj)
            }
            val root = org.json.JSONObject()
            root.put("selectedIndex", selectedIndex)
            root.put("tabs", array)
            prefs.savedSession = root.toString()
        } catch (_: Exception) {}
    }

    fun restoreSession(): Boolean {
        if (!prefs.restoreTabs) return false
        val sessionStr = prefs.savedSession
        if (sessionStr.isEmpty()) return false

        return try {
            val root = org.json.JSONObject(sessionStr)
            val selectedIndex = root.optInt("selectedIndex", 0)
            val array = root.optJSONArray("tabs") ?: return false
            if (array.length() == 0) return false

            var selectedTab: Tab? = null
            for (i in 0 until array.length()) {
                val obj = array.getJSONObject(i)
                val url = obj.optString("url", Prefs.HOME_URL)
                val isSelected = i == selectedIndex
                val tab = newTab(url, select = false)
                tab.title = obj.optString("title", "")
                if (isSelected) selectedTab = tab
            }

            val target = selectedTab ?: _tabs.firstOrNull()
            if (target != null) {
                select(target)
            }
            true
        } catch (_: Exception) {
            false
        }
    }
}

/** 탭 화면 말고 앞에 떠 있는 우리 WebView 창(웹앱 창)의 수 (W20-6). 메인 스레드에서만 바꾼다. */
object WebWindows {
    var foreground = 0
}
