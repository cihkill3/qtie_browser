package com.orbit.browser.ui

import android.app.Activity
import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.CookieManager
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.updatePadding
import androidx.core.widget.doAfterTextChanged
import androidx.recyclerview.widget.LinearLayoutManager
import kotlin.math.max
import com.orbit.browser.R
import com.orbit.browser.adblock.AdblockService
import com.orbit.browser.browser.OrbitChromeClient
import com.orbit.browser.browser.DownloadPolicy
import com.orbit.browser.browser.download.Downloads
import com.orbit.browser.browser.download.PageDownloads
import com.orbit.browser.browser.FaviconStore
import com.orbit.browser.browser.IncognitoProfiles
import com.orbit.browser.browser.OrbitWebViewClient
import com.orbit.browser.browser.Tab
import com.orbit.browser.browser.TabManager
import com.orbit.browser.browser.WebViewFactory
import com.orbit.browser.data.BrowserDb
import com.orbit.browser.data.BrowsingData
import com.orbit.browser.data.Prefs
import com.orbit.browser.databinding.ActivityMainBinding
import com.orbit.browser.util.UrlUtils
import com.orbit.browser.browser.OrbitWebView
import com.orbit.browser.browser.HistorySync
import com.orbit.browser.browser.command.Command
import com.orbit.browser.browser.command.CommandSink
import com.orbit.browser.media.DarkControlsFix
import com.orbit.browser.media.VideoOrientation
import com.orbit.browser.ui.chrome.BarsController

class MainActivity : AppCompatActivity(),
    OrbitWebViewClient.Callbacks,
    OrbitChromeClient.Host,
    CommandSink {

    /** 상단 묶음·하단바를 손가락을 따라 움직인다 (명세 5.4). */
    private lateinit var bars: BarsController
    private val commandListeners = ArrayList<() -> Unit>()
    /** BROWSER_FULLSCREEN 명령으로 시스템 바를 숨긴 상태. */
    private var browserFullscreen = false
    /** 터치가 상단 묶음·하단바에서 시작했으면 바 제어기에 넘기지 않는다. */
    private var touchInChrome = false
    /** 파일 선택 중인 탭 (휴면 제외). */
    private var fileTab: Tab? = null
    /** 마지막으로 세션을 저장했을 때의 탭 수 (열기·닫기 감지). */
    private var persistedSig: String? = null

    /**
     * 저장된 세션을 다 읽어 화면에 만든 뒤에만 true (W11). 그 전에 저장하면(onPause, 탭 수 변화)
     * 아직 빈 탭 목록으로 DB 세션을 덮어써 크래시·재시작 뒤 탭이 모두 사라졌다.
     */
    private var sessionLoaded = false

    private lateinit var binding: ActivityMainBinding
    private lateinit var prefs: Prefs
    private lateinit var adblock: AdblockService
    private lateinit var db: BrowserDb
    private lateinit var tabs: TabManager
    private lateinit var suggestions: EntryAdapter

    /** Tablet sekme şeridi; telefonda ve alt çubuklu düzende null kalır. */
    private var tabStrip: TabStrip? = null

    /** 마지막으로 적용한 바 설정 (자동 숨김·하단 고정·하단바 표시). */
    private var lastBarKey: String? = null

    /** 위쪽 찾기 바 (W4-FIND). */
    private lateinit var findBar: com.orbit.browser.ui.find.FindBar
    private lateinit var fileNotice: FileNotice

    /** 인수 시험 자동화 통로 (debug 빌드만, VERIFY). */
    private val debugHook = DebugHook(
        run = { c -> execute(c) },
        select = { id -> tabs.tabs.firstOrNull { it.id == id }?.let { tabs.select(it); refreshChromeNow(); true } ?: false },
        state = { debugState() },
        close = { id -> tabs.tabs.firstOrNull { it.id == id }?.let { tabs.close(it); refreshChromeNow(); true } ?: false },
        load = { url -> tabs.loadInCurrent(url); refreshChromeNow(); true },
        extra = { k, v -> debugExtra(k, v) },
    )

    private fun debugProtect(v: String, log: (String) -> Unit): String? {
        val pc = com.orbit.browser.protect.ProtectController
        val parts = v.split(':', limit = 3)
        fun cfg(m: String, n: String?) = com.orbit.browser.protect.ProtectProxy.Config(
            com.orbit.browser.protect.ProtectProxy.Mode.valueOf(m.uppercase()), n?.toIntOrNull() ?: 0)
        return when (parts[0]) {
            "off" -> { pc.apply(this, com.orbit.browser.protect.ProtectController.State(false, false, emptyList(), cfg("auto", null))) { log("applied " + pc.lastApply) }; null }
            "all" -> { pc.apply(this, com.orbit.browser.protect.ProtectController.State(true, true, emptyList(), cfg(parts[1], parts.getOrNull(2)))) { log("applied " + pc.lastApply) }; null }
            "sites" -> { pc.apply(this, com.orbit.browser.protect.ProtectController.State(true, false, parts[2].split(','), cfg(parts[1], null))) { log("applied " + pc.lastApply) }; null }
            "prefs" -> { pc.applyPrefs(this, prefs) { updateProtectButton(); log("applied " + pc.lastApply) }; null }
            "hosts" -> { prefs.protectHosts = com.orbit.browser.protect.ProtectHosts.parse(v.substringAfter("hosts:")); "ok" }
            "bar" -> { prefs.addressBarItems = v.substringAfter("bar:").split(','); applyAddressBar(); applyTopSize(); "ok " + prefs.addressBarItems }
            "status" -> {
                val p = pc.proxyOrNull()
                "apply=" + pc.lastApply + " running=" + (p?.running == true) + " authFail=" + (p?.authFailures ?: 0) +
                    " reverse=" + pc.perSiteSupported + " recent=" + (p?.recent?.let { synchronized(it) { it.toList() } } ?: emptyList<String>())
            }
            "test" -> {
                val url = v.substringAfter("test:")
                Thread {
                    val d = com.orbit.browser.protect.ProtectTest.direct(url)
                    val p = pc.proxyOrNull()
                    val q = p?.let { com.orbit.browser.protect.ProtectTest.viaProxy(it, url) }
                    log("direct=" + d + " protected=" + q)
                }.start(); null
            }
            else -> "?"
        }
    }

    /** 검증용 (debug 통로): 설정·백업·필터 갱신 등. 비동기 작업은 직접 기록하고 null. */
    private fun debugExtra(k: String, v: String): String? {
        val log = { s: String -> android.util.Log.i(DebugHook.TAG, "$k $s") }
        return when (k) {
            "pref" -> DebugHook.setPref(prefs, v)
            // 자동 백업 사본 (W35, AutoBackupMirror): refresh = 지금 맞춤, forget = 복원 직후 상태 흉내(북마크·로컬 페이지 항목을 비우고
            // "이 설치가 썼다" 표시를 지움 — 다음 실행에서 사본을 가져와야 한다)
            "mirror" -> {
                val m = com.orbit.browser.backup.AutoBackupMirror
                db.runIo({
                    try {
                        when (v) {
                            "refresh" -> m.refresh(applicationContext, prefs, db)
                            "forget" -> {
                                db.bookmarkStore.replaceAll(emptyList()); db.localItemStore.replaceAll(emptyList())
                                prefs.mirrorOwned = false
                                "forgot"
                            }
                            "disown" -> { prefs.mirrorOwned = false; "disowned" }
                            else -> "exists=" + m.file(applicationContext).isFile
                        }
                    } catch (t: Throwable) { "err " + t.javaClass.simpleName + " " + t.message }
                }) { s -> log(s) }
                null
            }
            // W34 시험: 데이터 요금이 붙는 연결인 것처럼(1) / 아닌 것처럼(0) / 실제 상태로(빈 값)
            "dsmetered" -> { com.orbit.browser.browser.DataSaver.debugMetered = when (v) { "1" -> true; "0" -> false; else -> null }; "metered=" + com.orbit.browser.browser.DataSaver.meteredNow() }
            // W31 시험: "앞부분|바꿀 앞부분" (비우면 해제). 이번 실행의 http 허용도 지운다
            // W35 시험: 오류 화면 바꿔 넣기를 끄고 마지막 수단(새로 열기)만 그 시간(ms) 뒤에. 0이면 해제
            "hffallback" -> { com.orbit.browser.browser.HttpsFirstNav.debugFallbackOnlyMs = v.toLongOrNull() ?: 0L; "ok" }
            "hfmap" -> {
                com.orbit.browser.browser.HttpsFirst.debugMap = if (v.contains('|')) v.substringBefore('|') to v.substringAfter('|') else null
                com.orbit.browser.browser.HttpsFirst.resetSession(); "ok"
            }
            "rules" -> { prefs.customRules = v.replace("\\n", "\n"); adblock.rebuild(); "ok" }
            "allow" -> {
                val host = v.removePrefix("-")
                tabs.current?.let { setSiteException(it, host, !v.startsWith("-")) } ?: prefs.setAllowlisted(host, !v.startsWith("-"))
                "ok"
            }
            "update" -> { adblock.refresh { ok -> log("done=$ok") }; null }
            "blocks" -> "${adblock.engine.isValid()} " + adblock.engine.blocks(v, "https://example.com/", "script", "GET")
            "webapp" -> {
                startActivity(Intent(this, WebappActivity::class.java).putExtra(WebappActivity.EXTRA_URL, v)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_DOCUMENT or Intent.FLAG_ACTIVITY_MULTIPLE_TASK))
                "ok"
            }
            // W11 시험: 메인 스레드에서 잡히지 않는 예외 (크래시 기록·세션 복원 확인)
            "blockedlist" -> tabs.current?.recentBlocked?.joinToString(" | ").orEmpty()
            // W16 사전 시험: off | all:MODE[:n] | sites:MODE:host,host | status | test:url
            "protect" -> debugProtect(v) { s -> log(s); Unit }
            // 명세 5.15: "host=1" 켜기, "host=0" 끄기 → 열린 탭에 바로 적용
            "spa" -> {
                prefs.setSpaReload(v.substringBefore('='), v.substringAfter('=') == "1")
                tabs.tabs.forEach { t -> t.webView?.let { com.orbit.browser.browser.SpaReload.apply(it, prefs) } }
                "hosts=" + prefs.spaReloadHosts()
            }
            // W20: clear(목록·파일 지우기) | list(기록 요약) | refresh(시스템 다운로드 상태 읽기)
            "dl" -> when (v) {
                "clear" -> {
                    for (r in Downloads.store(this).list()) Downloads.remove(this, r, withFile = true)
                    com.orbit.browser.browser.download.DownloadIntercept.clearLearned(this); "ok"
                }
                // W20-5: 앱이 먼저 보낸 요청 수(tried/file/page/fallback)와 기억한 주소
                "stats" -> com.orbit.browser.browser.download.DownloadIntercept.stats()
                "list" -> "n=" + Downloads.store(this).list().size + " " + Downloads.store(this).list().joinToString(" | ") {
                    it.status.name + ":" + it.kind.name + ":" + it.name + ":" + it.received + "/" + it.total + ":" + (it.reason ?: "")
                }
                "refresh" -> { Downloads.refreshAsync(this); "ok" }
                else -> "?"
            }
            // W20-7: 현재 탭에서 JS 실행(base64) → 결과를 기록. gesture: 이 탭의 "재생에 사용자 동작 필요" 설정을 직접 바꾼다.
            "js" -> {
                val code = String(android.util.Base64.decode(v, android.util.Base64.DEFAULT))
                tabs.current?.webView?.evaluateJavascript(code) { r -> log((r ?: "null").take(3500)) }
                null
            }
            "gesture" -> { tabs.current?.webView?.settings?.mediaPlaybackRequiresUserGesture = v == "1"; "ok " + tabs.current?.webView?.settings?.mediaPlaybackRequiresUserGesture }
            "crash" -> { binding.root.post { throw IllegalStateException("debug crash: $v") }; "ok" }
            "lists" -> { prefs.enabledLists = v.split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet(); adblock.rebuild(); "ok" }
            "scriptlets" -> {
                val s = adblock.engine.scriptlets(v)
                val names = Regex("""function ([A-Za-z0-9_]+)\(""").findAll(s).map { it.groupValues[1] }.distinct().take(40).toList()
                "len=${s.length} fns=$names calls=${com.orbit.browser.adblock.ScriptletInfo.summary(s)} tail=${s.takeLast(160).replace('\n', ' ')}"
            }
            "cosmetic" -> {
                val r = adblock.engine.cosmetic(v)
                "css=${r?.css?.length} promoted=${r?.css?.contains("promoted")} proc=${r?.proceduralJson?.length} generichide=${r?.genericHide}"
            }
            "textzoom" -> "web=${tabs.current?.webView?.settings?.textZoom} pref=${prefs.textZoom} fontScale=${resources.configuration.fontScale}"
            "inspect" -> {
                val f = java.io.File(filesDir, v)
                val svc = com.orbit.browser.backup.BackupService.create(this, prefs, db.localItemStore, db.bookmarkStore, "debug")
                db.runIo({
                    try {
                        val p = svc.inspectText(f.readText())
                        val d = p.data
                        "ok cats=${p.categories.map { it.name }.sorted()} settings=${d.settings} local=${d.localItems?.size} " +
                            "bookmarks=${d.bookmarks?.size} unsupported=${p.unsupported}"
                    } catch (t: Throwable) { "err ${t.javaClass.simpleName} ${t.message}" }
                }) { s -> log(s) }
                null
            }
            "backup", "restore" -> {
                val f = java.io.File(filesDir, v)
                val svc = com.orbit.browser.backup.BackupService.create(this, prefs, db.localItemStore, db.bookmarkStore, "debug")
                db.runIo({
                    try {
                        if (k == "backup") { f.writeText(svc.exportToString()); "ok ${f.length()}" }
                        else {
                            val p = svc.inspectText(f.readText())
                            val r = svc.apply(p, com.orbit.browser.backup.BackupCategory.entries.toSet())
                            "ok ${r.applied.map { it.name }.sorted()}"
                        }
                    } catch (t: Throwable) { "err ${t.javaClass.simpleName} ${t.message}" }
                }) { s -> log(s) }
                null
            }
            else -> null
        }
    }

    /**
     * Sayfa yükleniyor mu. Eskiden ilerleme çubuğunun görünürlüğünden
     * okunuyordu; çubuk kaldırılınca durum burada tutuluyor (yenile/durdur
     * düğmesi ve "geri" ile yüklemeyi iptal etme bunu kullanır).
     */
    private var isLoading = false

    private var customView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null

    /** Tam ekrana girilirken kaydedilen sayfa kaydırma konumu. */
    private var fullscreenScrollY = 0

    /** Bir kare içinde birden çok tazeleme isteği tek çağrıya iner. */
    private var chromePending = false

    /** Başlangıç ekranı görünürken kısayolların yeniden sorgulanmasını engeller. */
    private var homeShown = false

    /** Adres çubuğunun en son hangi sekmeyi yansıttığı. Sekme değişince
     *  odak hâlâ EditText'te olsa bile URL çubuğu zorla güncellenir —
     *  aksi hâlde (Samsung TouchWiz gibi WebView'ın odağı kabul etmediği
     *  yerleşkelerde) yeni sekmede eski adres asılı kalır. */
    private var urlBarTabId: Long = -1L

    /** Adres çubuğu önerileri eşzamansız gelir; eskimiş sonuçlar atılır. */
    private var suggestToken = 0

    /** Öneri sorgusu tuş vuruşu başına değil, kısa bir duraksamadan sonra atılır. */
    private val suggestRunnable = Runnable { requestSuggestions() }

    /** Yenile/durdur düğmesinde en son hangi ikon çizildi; aynıysa dokunulmaz. */
    private var appliedReloadLoading: Boolean? = null

    /** Arama ipucunun hangi motor için üretildiği; motor değişmedikçe metin yeniden kurulmaz. */
    private var hintEngineUrl: String? = null
    private var hintText: String = ""

    /** 파일 올리기는 웹앱 창과 같은 경로([FilePick])를 쓴다 (W20-8). */
    private val filePick = FilePick(this) {
        fileTab?.holdAlive = false
        fileTab = null
    }

    private val pickUrl = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            result.data?.getStringExtra(ListActivity.EXTRA_URL)?.let { load(it) }
        }
    }

    private var appliedNightMode = -1
    /** 전체화면 영상이 끝난 시각(uptime). 같은 뒤로가기가 기록 뒤로까지 가지 않게 한다. */
    private var customHiddenAt = 0L

    /** 화면이 지금 보이는가 (onStart ~ onStop). */
    private var foreground = false

    /**
     * 앱 전체가 가려져 소리를 멈춘 뒤 불린다([com.orbit.browser.util.AppVisibility]): 재생 중이라 onStop에서 쉬게 하지 않은
     * 현재 페이지를 쉬게 한다. Play판에는 백그라운드 재생이 없다 (명세 5.8, D-24).
     */
    private val appHidden = Runnable {
        if (!foreground && !isFinishing && !isDestroyed && ::tabs.isInitialized) tabs.pauseForBackground()
    }

    /** 영상 스와이프 탐색·재생 속도 표시(명세 5.14, 5.17). 웹앱 창과 같은 것을 쓴다 (W20-6). */
    private val seekOverlay by lazy { VideoSeekOverlay(this) }
    /** 전체화면 영상 위의 회전 버튼 (W33). */
    private val fsRotate by lazy { com.orbit.browser.media.FsRotateButton(this) { binding.fullscreenContainer } }

    /** Стартовый экран показывает «Loading filters…», пока движок не собран;
     * listener поднимает перерисовку, когда состояние меняется (READY → «Total…»). */
    private val engineListener: (AdblockService.State) -> Unit = { refreshChrome() }

    // ------------------------------------------------------------------ yaşam döngüsü

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        appliedNightMode = resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK
        // 주소창은 위쪽 배치 하나(명세 3.2). 위치 선택 설정은 없앴다.
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setupSystemBars()
        // Pencere arka planı çizimini kaldır: üstteki düzenler tüm ekranı
        // kapladığından 1 GB RAM/zayıf GPU'lu cihazlarda overdraw engellenir.
        window.setBackgroundDrawable(null)

        prefs = Prefs(this)
        adblock = AdblockService.get(this)
        adblock.addListener(engineListener)
        db = BrowserDb.get(this)

        tabs = TabManager(
            context = this,
            container = binding.webContainer,
            prefs = prefs,
            adblock = adblock,
            clientCallbacks = this,
            chromeHost = this,
            onDownload = ::startDownload
        )
        // 영상 전체화면인 채로 탭이 바뀌면(외부 앱이 보낸 링크, 팝업 탭, 탭 닫힘) 전체화면 층이 새 페이지를 가린다 (W22)
        tabs.onBeforeSwitch = { if (customView != null) onHideCustomView() }
        com.orbit.browser.media.PosKeep.onChange = posChanged
        FilePick.sweep(applicationContext)

        setupUrlBar()
        setupNavBar()
        setupTabStrip()
        setupHome()
        setupBackHandling()
        fileNotice = FileNotice(this, findViewById(R.id.file_notice), object : FileNotice.Host {
            override val currentTab: Tab? get() = tabs.current
            override fun download(tab: Tab, file: com.orbit.browser.browser.download.AutoDownloads.Blocked) =
                startDownload(tab, file.url, file.userAgent, file.contentDisposition, file.mime, file.size)
        })
        findBar = com.orbit.browser.ui.find.FindBar(findViewById(R.id.find_bar))
        findBar.onVisibilityChanged = { showing ->
            // 찾는 동안 바 자동 숨김을 멈춘다 (명세 5.4)
            if (::bars.isInitialized) { bars.setSuspended(showing); if (showing) bars.show("find-bar", true) }
        }
        setupBottomBar()
        setupBarsController()

        // 외부 링크로 시작해도 지난 세션을 먼저 복원하고, 그 뒤 링크를 새 탭으로 연다 (W7 리뷰 1: 예전에는
        // 링크 탭 하나로 세션을 덮어써 탭이 모두 사라졌다). 재생성(savedInstanceState)이면 intent를 다시 쓰지 않는다.
        pendingStartUrl = if (savedInstanceState == null) startUrl(intent) else null
        setIntent(Intent(Intent.ACTION_MAIN))
        restoreStoredSession()
        // 예전 바로가기(pinnedShortcuts)를 로컬 페이지 항목으로 한 번 옮긴다 (HOME, 5.7)
        // 새 설치의 로컬 페이지 기본 항목(W26)도 여기서 한 번 넣는다. 이미 항목이 있으면 넣지 않는다.
        val seed = if (prefs.seedLocalPending) com.orbit.browser.ui.home.HomeSeed.items.map { getString(it.first) to it.second } else emptyList()
        db.runIo({
            var n = com.orbit.browser.ui.home.LocalItemMigration.run(prefs, db.localItemStore)
            if (seed.isNotEmpty()) {
                if (db.localItemStore.all().isEmpty()) { for ((title, url) in seed) db.localItemStore.add(title, url); n += seed.size }
                prefs.seedLocalPending = false
            }
            n
        }) { moved ->
            if (moved > 0) { homeShown = false; refreshChrome() }
        }
        // 새 설치의 첫 실행: 사용법 안내를 한 번 보인다 (W26)
        if (prefs.guidePending && savedInstanceState == null) {
            binding.root.post {
                if (isFinishing || isDestroyed || !prefs.guidePending) return@post
                prefs.guidePending = false
                GuideDialog.show(this)
            }
        }
        refreshChrome()
        warmUpWebView()
        com.orbit.browser.util.AppVisibility.addOnHidden(appHidden)
        debugHook.register(this)
        Downloads.store(this).addListener(downloadListener)
        com.orbit.browser.ui.LongPressMenu.host = longPressHost
        tabs.onIncognitoUnavailable = { tab ->
            if (tab in tabs.tabs) { tabs.close(tab); if (tabs.size == 0) tabs.newTab(Prefs.HOME_URL) }
            refreshChromeNow()
            AlertDialog.Builder(this).setMessage(R.string.incognito_unavailable).setPositiveButton(android.R.string.ok, null).show()
        }
    }

    /** 링크·이미지 길게 누르기 메뉴의 연결점 (W17-LPMENU). */
    private val longPressHost = object : com.orbit.browser.ui.LongPressMenu.Host {
        override val activity: android.app.Activity get() = this@MainActivity
        private fun tabOf(web: android.webkit.WebView) = tabs.tabs.firstOrNull { it.webView === web }
        override fun isIncognito(web: android.webkit.WebView) = tabOf(web)?.incognito == true
        override fun pageHost(web: android.webkit.WebView) = UrlUtils.host(tabOf(web)?.pageUrl.orEmpty())
        override fun openTab(url: String, incognito: Boolean, background: Boolean) {
            if (incognito && !incognitoAllowed()) return
            val ok = checkedUrl(url, com.orbit.browser.util.UrlPolicy.Source.LINK) ?: return
            tabs.newTab(ok, incognito, select = !background, parent = tabs.current)
            refreshChromeNow()
        }
        override fun saveImage(url: String) = startDownload(tabs.current, url, null, null, null, -1)
        override fun openExternal(url: String) {
            try {
                startActivity(Intent.createChooser(Intent(Intent.ACTION_VIEW, Uri.parse(url)), null))
            } catch (_: ActivityNotFoundException) { toast(getString(R.string.no_app_for_link)) }
        }
        override fun share(url: String) = shareUrl(url, null)
        override fun copy(text: String) {
            val cm = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
            cm.setPrimaryClip(android.content.ClipData.newPlainText("URL", text))
            com.orbit.browser.ui.LongPressMenu.lastCopied = text
            toast(getString(R.string.lp_copied))
        }
        override fun searchEngine() = prefs.searchEngine
        override fun setBarsSuspended(suspended: Boolean) {
            if (::bars.isInitialized) bars.setSuspended(suspended)
        }
        override fun addBlockRule(rule: String) {
            adblock.addCustomRule(rule)
            toast(getString(R.string.lp_rule_added))
        }
    }

    private fun debugState(): org.json.JSONObject {
        val o = org.json.JSONObject()
        o.put("current", tabs.current?.id ?: -1)
        o.put("fullscreen", customView != null)
        // W26: 배포판 기본값 시험용
        o.put("guide", GuideDialog.showing)
        o.put("suggestOnline", lastSuggestOnline ?: org.json.JSONObject.NULL)
        o.put("prefs", org.json.JSONObject()
            .put("bottomBarFixed", prefs.bottomBarFixed).put("bottomSizeLevel", prefs.bottomSizeLevel).put("topSizeLevel", prefs.topSizeLevel)
            .put("gestures", prefs.gestures).put("swipeTabs", prefs.swipeTabs)
            .put("pie", prefs.pieControl).put("pieLeft", prefs.pieLeft).put("pieRight", prefs.pieRight)
            .put("pieZone", "" + prefs.pieZoneStart + "-" + prefs.pieZoneEnd).put("pieActions", prefs.pieActions.joinToString(","))
            .put("forceZoom", prefs.forceZoom).put("showMostVisited", prefs.showMostVisited).put("localColumns", prefs.localColumns)
            .put("turbo", "" + prefs.turboContentVis + "," + prefs.turboNoAnim + "," + prefs.turboLibCache)
            .put("theme", prefs.theme).put("lists", prefs.enabledLists.sorted().joinToString(","))
            .put("guidePending", prefs.guidePending).put("seedLocalPending", prefs.seedLocalPending))
        o.put("requested", requestedOrientation)
        o.put("landscape", resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE)
        o.put("fsRotate", fsRotate.debug())
        o.put("dsActive", com.orbit.browser.browser.DataSaver.active(prefs))
        o.put("dsMetered", com.orbit.browser.browser.DataSaver.meteredNow())
        o.put("mirror", com.orbit.browser.backup.AutoBackupMirror.file(applicationContext).let { f ->
            org.json.JSONObject().put("exists", f.isFile).put("size", if (f.isFile) f.length() else 0L).put("owned", prefs.mirrorOwned)
                .put("bookmarks", try { db.bookmarkStore.all().size } catch (t: Throwable) { -1 })
                .put("local", try { db.localItemStore.all().size } catch (t: Throwable) { -1 })
        })
        o.put("historyCount", try { db.readableDatabase.rawQuery("SELECT COUNT(*) FROM history", null).use { c -> if (c.moveToFirst()) c.getInt(0) else -1 } } catch (t: Throwable) { -1 })
        o.put("downloadCount", try { Downloads.store(this).list().size } catch (t: Throwable) { -1 })
        // W17: 길게 누르기 메뉴 시험용
        o.put("customRules", prefs.customRules)
        o.put("lpCopied", com.orbit.browser.ui.LongPressMenu.lastCopied)
        o.put("lpItems", DebugHook.arr(com.orbit.browser.ui.LongPressMenu.lastItems))
        // W16: 주소창 줄 순서(보이는 항목의 설명)와 보호 연결 상태
        o.put("addressBar", DebugHook.arr((0 until binding.bottomBar.childCount).map { i ->
            val v = binding.bottomBar.getChildAt(i)
            if (v === binding.urlBar) "URL" else v.contentDescription?.toString().orEmpty()
        }))
        o.put("protect", org.json.JSONObject()
            .put("enabled", com.orbit.browser.protect.ProtectController.enabled)
            .put("current", com.orbit.browser.protect.ProtectController.isProtected(currentHost()))
            .put("button", protectButton?.isSelected == true)
            .put("apply", com.orbit.browser.protect.ProtectController.lastApply))
        o.put("tabs", DebugHook.arr(tabs.tabs.map { t ->
            org.json.JSONObject()
                .put("id", t.id).put("url", t.displayUrl()).put("title", t.title)
                .put("live", t.isLive).put("incognito", t.incognito).put("home", t.isHome).put("parent", t.parent?.id ?: -1)
                .put("hIndex", t.historyIndex).put("stackBase", t.stackBase)
                .put("history", DebugHook.arr(t.history.map { it.url }))
                .put("policy", DebugHook.arr(t.history.map { it.replayPolicy.name }))
                .put("canBack", t.webView?.canGoBack() == true)
                .put("canFwd", t.webView?.canGoForward() == true)
        }))
        tabStrip?.debugState()?.let { (ids, sel) ->
            o.put("strip", DebugHook.arr(ids)).put("stripSelected", sel ?: -1)
        }
        o.put("top", org.json.JSONObject().put("h", binding.topChrome.height).put("ty", binding.topChrome.translationY.toDouble()))
        o.put("bottom", org.json.JSONObject().put("h", binding.bottomBarView.height).put("ty", binding.bottomBarView.translationY.toDouble()))
        o.put("main", DebugHook.arr(prefs.bottomMainActions)).put("sub", DebugHook.arr(prefs.bottomSubActions))
        o.put("enabled", DebugHook.arr(com.orbit.browser.browser.command.Command.entries.filter { isEnabled(it) }.map { it.id }))
        o.put("loading", isLoading)
        if (::fileNotice.isInitialized) o.put("fileNotice", fileNotice.debugState(tabs.current))
        o.put("progressBar", org.json.JSONObject().put("vis", binding.pageProgress.visibility).put("p", binding.pageProgress.progress)
            .put("ty", binding.pageProgress.translationY.toDouble()).put("h", binding.pageProgress.height).put("tabProgress", tabs.current?.progress ?: -1))
        val wc = IntArray(2).also { binding.webContainer.getLocationOnScreen(it) }
        o.put("web", org.json.JSONObject().put("y", wc[1]).put("h", binding.webContainer.height)
            .put("padTop", binding.webContainer.paddingTop).put("padBottom", binding.webContainer.paddingBottom))
        val tc = IntArray(2).also { binding.topChrome.getLocationOnScreen(it) }
        val bc = IntArray(2).also { binding.bottomBarView.getLocationOnScreen(it) }
        o.put("topY", tc[1]).put("bottomY", bc[1]).put("screenH", binding.root.height)
        o.put("local", DebugHook.arr(db.localItemStore.all().map { it.title + "|" + it.url }))
        o.put("bookmarks", db.bookmarkStore.all().size)
        return o
    }

    /**
     * WebView sağlayıcısını ilk kareden sonra, boştayken yükler.
     *
     * Başlangıç ekranında artık WebView kurulmuyor; bu, uygulamanın açılışını
     * hızlandırıyor ama sağlayıcının yüklenme maliyetini ilk gezinmeye
     * erteliyor olurdu. `CookieManager.getInstance()` görünüm ve oluşturucu
     * kurmadan yalnızca sağlayıcıyı ayağa kaldırır — pahalı olan kısım budur.
     */
    private fun warmUpWebView() {
        // Önceki çalıştırmalardan kalan gizli profiller, bu süreçte henüz
        // yüklenmemişken silinir (yüklendikten sonra silinemiyorlar).
        binding.root.postDelayed({
            if (!isFinishing) IncognitoProfiles.purgeStale()
        }, WARM_UP_DELAY_MS)
        binding.root.postDelayed({
            if (isFinishing || tabs.current?.isLive == true) return@postDelayed
            try {
                CookieManager.getInstance()
            } catch (_: Throwable) {
                // WebView yoksa ilk gezinmede zaten hata verilecek.
            }
        }, WARM_UP_DELAY_MS)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        startUrl(intent).also { setIntent(Intent(Intent.ACTION_MAIN)) }?.let { url ->
            // Yeni sekmeye geçmeden önce adres çubuğunu temizle: bazı OEM
            // yerleşkelerinde (Samsung TouchWiz gibi) WebView yüklenirken
            // odak EditText'e otomatik atlıyor ve odaklıyken adres güncellemesi
            // yapılamıyor — sonucunda yeni sekmede eski URL görünüyordu.
            hideKeyboard()
            hideSuggestions()
            // 영상 전체화면 중에 온 링크(예: 잠금 화면 카메라의 QR): 전체화면을 닫아야 새 페이지가 보인다 (W22)
            if (customView != null) onHideCustomView()
            tabs.newTab(url)
            refreshChromeNow()
        }
    }

    /** 시작 intent의 주소. 세션 복원이 끝난 뒤 새 탭으로 연다. */
    private var pendingStartUrl: String? = null

    /** 세션 복원이 끝났는가. 끝난 뒤에 준비된 파일은 바로 새 탭으로 연다. */
    private var startReady = false

    private fun openPendingStartUrl() {
        startReady = true
        val url = pendingStartUrl ?: return
        pendingStartUrl = null
        tabs.newTab(url)
        refreshChromeNow()
    }

    /**
     * 다른 앱이 건넨 파일을 연다 (W29). 받은 주소의 읽기 권한은 이 Activity에 주어진 것이라 바로 캐시로 복사하고
     * ([com.orbit.browser.browser.OpenedFiles]), 사본의 주소를 보통 탭으로 연다. 시크릿 탭으로 열지 않는다: 파일마다 출처가 달라
     * 저장소가 섞이지 않고, 방문 기록에는 남기지 않는다.
     */
    private fun openIncomingFile(intent: Intent) {
        val uri = intent.data ?: return
        val type = intent.type
        val app = applicationContext
        Thread {
            val r = com.orbit.browser.browser.OpenedFiles.import(app, uri, type)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                when (r) {
                    is com.orbit.browser.browser.OpenedFiles.Result.Ok ->
                        if (startReady) {
                            hideKeyboard()
                            hideSuggestions()
                            if (customView != null) onHideCustomView()
                            tabs.newTab(r.url)
                            refreshChromeNow()
                        } else pendingStartUrl = r.url
                    com.orbit.browser.browser.OpenedFiles.Result.TooBig -> toast(getString(R.string.open_file_too_big))
                    com.orbit.browser.browser.OpenedFiles.Result.Unsupported -> toast(getString(R.string.open_file_unsupported))
                    com.orbit.browser.browser.OpenedFiles.Result.Failed -> toast(getString(R.string.open_file_failed))
                }
            }
        }.start()
    }

    /** Paylaşılan metin, açılan bağlantı veya arama sorgusu. 주소 검증(FIX P1-2)을 통과한 것만. */
    private fun startUrl(intent: Intent?): String? {
        if (intent == null) return null
        // 다른 앱이 건넨 파일(이메일 첨부 HTML 등, W29): 복사가 끝나면 따로 연다
        if (intent.action == Intent.ACTION_VIEW) {
            when (intent.data?.scheme?.lowercase()) {
                "content" -> { openIncomingFile(intent); return null }
                "file" -> { toast(getString(R.string.open_file_unsupported)); return null }
            }
        }
        val (raw, source) = when (intent.action) {
            Intent.ACTION_VIEW -> intent.dataString to com.orbit.browser.util.UrlPolicy.Source.EXTERNAL_INTENT
            Intent.ACTION_WEB_SEARCH -> intent.getStringExtra("query")
                ?.let { UrlUtils.normalizeOrSearch(it, prefs.searchEngine) } to com.orbit.browser.util.UrlPolicy.Source.SHARED
            Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)
                ?.let { UrlUtils.normalizeOrSearch(it, prefs.searchEngine) } to com.orbit.browser.util.UrlPolicy.Source.SHARED
            else -> null to com.orbit.browser.util.UrlPolicy.Source.LINK
        }
        if (raw.isNullOrBlank()) return null
        return checkedUrl(raw, source)
    }

    /** 주소 검증 공통 규칙 (FIX P1-2). 허용이면 주소, 내부 홈이면 HOME_URL, 거부면 null(안내). */
    private fun checkedUrl(url: String, source: com.orbit.browser.util.UrlPolicy.Source): String? =
        when (val d = com.orbit.browser.util.UrlPolicy.check(url, source)) {
            is com.orbit.browser.util.UrlPolicy.Decision.Allow -> d.url
            is com.orbit.browser.util.UrlPolicy.Decision.Home -> Prefs.HOME_URL
            is com.orbit.browser.util.UrlPolicy.Decision.Reject -> {
                android.util.Log.w("MainActivity", "주소 거부 (${source}): ${d.reason}")
                toast(getString(R.string.url_rejected))
                null
            }
        }

    /**
     * 시스템 다크 모드 전환: Activity가 uiMode 변경을 직접 받으므로(재생성 없음) 여기서 다시 만든다.
     * 예전에는 onResume에서만 확인해 앞에 떠 있는 동안 바꾸면 반영되지 않았다.
     */
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        // 앱 테마를 밝게/어둡게로 고정했으면 시스템 다크 모드와 상관없다. newConfig는 시스템 값이라
        // 고정 테마와 늘 달라, 방향만 바뀌어도(전체화면 영상 종료) 다시 만들어 페이지를 새로 불러왔다(W17).
        if (prefs.theme != 0) return
        val night = newConfig.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK
        if (appliedNightMode != -1 && appliedNightMode != night && customView == null) {
            if (com.orbit.browser.BuildConfig.DEBUG) android.util.Log.d("OrbitBack", "recreate night=$night applied=$appliedNightMode")
            appliedNightMode = night
            recreate()
        }
    }

    override fun onResume() {
        super.onResume()
        // 설정에서 바꾼 하단바 구성·크기, 탭 줄 표시를 바로 반영한다.
        if (::bars.isInitialized) {
            binding.bottomBarView.reload()
            updateContentMargins()
            if (prefs.showTabStrip && tabStrip == null) setupTabStrip()
            if (!prefs.showTabStrip && tabStrip != null) {
                binding.tabStrip.visibility = View.GONE
                tabStrip = null
            }
        }
        applyAddressBar()
        applyProtectIfChanged()
        applyTopSize()
        if (::bars.isInitialized) {
            binding.webRefresh.isEnabled = prefs.pullToRefresh
            // 하단바 표시 설정 (W7 리뷰 6)과, 설정에서 자동 숨김·고정을 바꾸고 돌아왔을 때 숨은 채 남지 않게 (리뷰 8)
            binding.bottomSwipe.visibility = if (prefs.showBottomBar) View.VISIBLE else View.GONE
            // 바 설정이 바뀌었을 때만 다시 보인다 (북마크·기록 화면에서 돌아올 때는 상태 유지, W8)
            val barKey = "${prefs.topAutoHide}|${prefs.bottomBarFixed}|${prefs.showBottomBar}"
            if (lastBarKey != null && lastBarKey != barKey) bars.show("bar-settings-changed", false)
            lastBarKey = barKey
            updateContentMargins()
        }
        applyGesturePrefs()
        binding.homeView.applyTheme()
        // 시작할 때 차단이 꺼져 있어 엔진을 안 띄웠다면, 설정에서 켜고 돌아왔을 때 띄운다 (리뷰 15)
        if (prefs.adBlockEnabled && adblock.state == com.orbit.browser.adblock.AdblockService.State.IDLE) adblock.start()
        val currentNightMode = resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK
        if (appliedNightMode != -1 && appliedNightMode != currentNightMode) {
            appliedNightMode = currentNightMode
            recreate()
            return
        }
        setupSystemBars()
        // Tam ekran video sırasında uygulamadan çıkıp dönüldüyse sistem
        // çubukları geri gelmiş olabilir; yeniden gizle.
        if (customView != null) hideSystemBars()
        tabs.updateTheme()
        // Ayarlardan dönülmüş olabilir: kozmetik ve performans çalışma zamanı
        // canlı görünüme eklenir ya da kaldırılır.
        // 설정의 사용 기록 삭제에서 "열린 탭"을 지웠다 (W34): 모두 닫고 로컬 페이지 탭 하나만 남긴다
        if (BrowsingData.takeCloseTabs()) {
            val keep = tabs.newTab(Prefs.HOME_URL, false)
            for (t in ArrayList(tabs.tabs)) if (t !== keep) tabs.close(t)
        }
        var needsReload = false
        tabs.tabs.forEach { tab ->
            tab.webView?.let {
                if (WebViewFactory.applyLiveSettings(it, prefs, tab.incognito)) needsReload = true
                WebViewFactory.applyCosmeticRuntime(this, it, prefs)
                WebViewFactory.applyPerfRuntime(this, it, prefs)
                WebViewFactory.applyA11y(it, prefs)
                com.orbit.browser.media.VideoSeek.apply(it, prefs)
                com.orbit.browser.browser.SpaReload.apply(it, prefs)
                com.orbit.browser.browser.DataSaver.apply(it, prefs)
            }
        }
        if (tabs.current?.isHome == true) binding.homeView.refresh(db)
        // JavaScript 설정은 이미 열린 페이지에 새로고침해야 반영된다: 알린다 (FIX P2-7)
        if (needsReload) toast(getString(R.string.settings_need_reload))
        refreshChromeNow()
    }

    override fun onPause() {
        super.onPause()
        persistSession()
        adblock.flushCounters()
    }

    override fun onStop() {
        super.onStop()
        // 화면이 가려졌다: 현재 페이지와 타이머를 쉬게 한다.
        // onPause가 아니라 onStop에서 한다: 대화상자·권한 창 같은 짧은 포커스 잃기에는 멈추지 않는다.
        //
        // 어디서든(탭, 웹앱 창) 재생 중이면 여기서는 두고 본다: 앱 안의 다른 화면(설정 등)에 가려졌거나 전체화면 진입·종료의
        // 짧은 onStop일 수 있다. 타이머 멈춤은 프로세스 전체에 걸려, 먼저 걸면 소리를 멈추는 메시지가 페이지에 닿지 않는다.
        // 앱 전체가 가려진 것이면 AppVisibility가 소리를 멈춘 뒤 appHidden으로 쉬게 한다(Play판에는 백그라운드 재생이 없다, D-24).
        foreground = false
        if (isFinishing || isChangingConfigurations) return
        if (!com.orbit.browser.media.MediaPlaybackTracker.anyPlaying) tabs.pauseForBackground()
    }

    override fun onStart() {
        super.onStart()
        foreground = true
        seekOverlay.attach()
        if (::tabs.isInitialized) tabs.resumeFromBackground()
    }

    override fun onDestroy() {
        seekOverlay.detach()
        debugHook.unregister(this)
        Downloads.store(this).removeListener(downloadListener)
        downloadFlow.close()
        if (::fileNotice.isInitialized) fileNotice.close()
        if (com.orbit.browser.ui.LongPressMenu.host === longPressHost) com.orbit.browser.ui.LongPressMenu.host = null
        VideoOrientation.restore(this)
        com.orbit.browser.util.AppVisibility.removeOnHidden(appHidden)
        adblock.removeListener(engineListener)
        if (com.orbit.browser.media.PosKeep.onChange === posChanged) com.orbit.browser.media.PosKeep.onChange = null
        // 종료 시 데이터 삭제 (W34): 설정에서 고른 항목만 지운다
        if (prefs.clearOnExit && isFinishing) {
            BrowsingData.clear(this, BrowsingData.Item.parse(prefs.clearExitItems))
            BrowsingData.takeCloseTabs()   // 탭은 바로 아래에서 닫힌다
        }
        tabs.closeAll()
        super.onDestroy()
    }

    private fun setupSystemBars() {
        val isNight = (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES
        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            window.attributes.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        val controller = androidx.core.view.WindowCompat.getInsetsController(window, window.decorView)
        controller.isAppearanceLightStatusBars = !isNight
        controller.isAppearanceLightNavigationBars = !isNight

        // The page area sits below the status bar / camera cutout; the bottom
        // omnibox bar sits above the navigation bar and the keyboard.
        // Tam ekran (video) sırasında sistem çubuklarının gizlenmesi insetleri
        // sıfırlar; o an layout'u değiştirirsek WebView yeniden düzenlenir ve
        // sayfa en üste atlar — bu yüzden tam ekranda padding dondurulur.
        val bottomSidePadding = resources.getDimensionPixelSize(R.dimen.bottom_bar_side_padding)
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
            if (customView == null) {
                val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
                val cutout = insets.getInsets(WindowInsetsCompat.Type.displayCutout())
                val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
                val top = max(systemBars.top, cutout.top)
                val bottom = max(systemBars.bottom, max(cutout.bottom, ime.bottom))
                // Üst çubuklu düzen (klasik): adres çubuğu durum çubuğunun
                // altına oturur; alt navigasyon/klavye boşluğu tüm kökten
                // uygulanır ki webContainer klavye açılınca daralsın.
                binding.browserRoot.setPadding(
                    systemBars.left,
                    top,
                    systemBars.right,
                    bottom
                )
                if (::bars.isInitialized) bars.onImeVisible(ime.bottom > 0, ime.bottom)
                imeShown = ime.bottom > 0
            }
            insets
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // Sistem bellek istediğinde arka plan sekmeleri hemen uyutulur;
        // kritik baskıda uyuyanların geçmiş paketleri de atılır.
        val critical = level >= TRIM_MEMORY_COMPLETE || level == TRIM_MEMORY_RUNNING_CRITICAL
        if (level >= TRIM_MEMORY_RUNNING_LOW) tabs.trimMemory(critical)
        // Favicon önbelleği (1–4 MB) diskten yeniden doldurulabilir.
        if (level >= TRIM_MEMORY_RUNNING_LOW) FaviconStore.trimMemory()
        // Süreç öldürülmenin eşiğindeyse istek kararı önbelleği de bırakılır;
        // içerik sonraki sayfada zaten yeniden dolar.
        if (level >= TRIM_MEMORY_COMPLETE || level == TRIM_MEMORY_RUNNING_CRITICAL) {
            adblock.decisions.clear()
        }
        if (level >= TRIM_MEMORY_RUNNING_LOW) adblock.releaseFreeMemory()
    }

    // ---------------------------------------------------------------------- arayüz

    private var isProgrammaticTextChange = false

    private fun setupUrlBar() {
        suggestions = EntryAdapter { entry ->
            load(entry.url)
            hideKeyboard()
            hideSuggestions()
        }
        binding.suggestions.layoutManager = LinearLayoutManager(this)
        binding.suggestions.adapter = suggestions

        binding.urlBar.setOnEditorActionListener { v, actionId, event ->
            if (actionId == EditorInfo.IME_ACTION_GO ||
                event?.keyCode == KeyEvent.KEYCODE_ENTER
            ) {
                load(UrlUtils.normalizeOrSearch(v.text.toString(), prefs.searchEngine))
                hideKeyboard()
                hideSuggestions()
                true
            } else false
        }

        binding.urlBar.setOnFocusChangeListener { _, hasFocus ->
            if (hasFocus) {
                isProgrammaticTextChange = true
                val focusedTab = tabs.current
                // Başlangıç ekranında eski sekmenin URL'si asla doldurulmaz;
                // odak yarışı kapanan sekmeyi okusa bile metin boş kalır.
                // Henüz onPageStarted ateşlemedi ama yeni sekme yönlendirme
                // için açıldıysa `displayUrl()` bekleyen adresi verir —
                // odak alındığında eski sekmenin URL'si düşmesin.
                binding.urlBar.setText(
                    if (focusedTab != null && !focusedTab.isHome) focusedTab.displayUrl() else ""
                )
                binding.urlBar.selectAll()
                isProgrammaticTextChange = false
            } else {
                hideSuggestions()
                refreshChrome()
            }
        }

        binding.urlBar.doAfterTextChanged { text ->
            if (!binding.urlBar.hasFocus() || isProgrammaticTextChange) return@doAfterTextChanged
            val query = text?.toString().orEmpty()
            val currentUrl = tabs.current?.pageUrl.orEmpty()
            binding.urlBar.removeCallbacks(suggestRunnable)
            if (query.length < 2 || query == currentUrl) {
                hideSuggestions()
            } else {
                // Her tuş vuruşunda veritabanı + ağ sorgusu yerine kısa bir
                // duraksama beklenir; hızlı yazarken ara sorgular hiç doğmaz.
                ++suggestToken
                binding.urlBar.postDelayed(suggestRunnable, SUGGEST_DEBOUNCE_MS)
            }
        }

    }

    /** 마지막 추천 요청이 추천 서버까지 갔는가 (시험용). */
    private var lastSuggestOnline: Boolean? = null

    private fun requestSuggestions() {
        if (!binding.urlBar.hasFocus() || isFinishing) return
        val query = binding.urlBar.text?.toString().orEmpty()
        if (query.length < 2) return
        val token = ++suggestToken
        // 시크릿 탭에서는 입력 중인 글자를 추천 서버로 보내지 않는다 (W27)
        val showOnline = prefs.searchSuggestions && tabs.current?.incognito != true
        lastSuggestOnline = showOnline
        val engineUrl = prefs.searchEngine
        db.suggestWithOnlineAsync(query, showOnline, engineUrl) { items ->
            if (token != suggestToken || !binding.urlBar.hasFocus()) return@suggestWithOnlineAsync
            suggestions.submit(items)
            binding.suggestions.visibility =
                if (items.isEmpty()) View.GONE else View.VISIBLE
        }
    }

    private fun setupNavBar() {
        // 주소창: 사이트 상태(보안·차단) │ 입력 │ 메뉴 (명세 5.1)
        binding.siteStatus.setOnClickListener { showShieldDialog() }
        binding.bookmarkButton.setOnClickListener { toggleBookmark() }
        binding.bookmarkButton.setOnLongClickListener { execute(com.orbit.browser.browser.command.Command.BOOKMARKS) }
        binding.bookmarksListButton.setOnClickListener { execute(com.orbit.browser.browser.command.Command.BOOKMARKS) }
        binding.navMenu.setOnClickListener { showMenu() }
        applyAddressBar()
    }

    // --------------------------------------------- 주소창 줄 버튼 구성 · 보호 연결 (W16)

    private var protectButton: android.widget.ImageButton? = null
    private val extraBarButtons = HashMap<String, android.widget.ImageButton>()
    private var appliedAddressBar: List<String>? = null

    private fun barButton(desc: String, icon: Int, onClick: () -> Unit) = android.widget.ImageButton(this).apply {
        val tv = android.util.TypedValue()
        theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, tv, true)
        setBackgroundResource(tv.resourceId)
        contentDescription = desc
        scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
        if (icon != 0) setImageResource(icon)
        imageTintList = android.content.res.ColorStateList.valueOf(
            com.google.android.material.color.MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurface))
        val size = resources.getDimensionPixelSize(R.dimen.nav_button_size)
        layoutParams = android.widget.LinearLayout.LayoutParams(size, size)
        setOnClickListener { onClick() }
    }

    /** 설정의 주소창 줄 구성대로 버튼을 놓는다. 목록에 없는 버튼은 줄에서 뺀다. */
    private fun applyAddressBar() {
        val items = prefs.addressBarItems
        if (items == appliedAddressBar) return
        appliedAddressBar = items
        val row = binding.bottomBar
        row.removeAllViews()
        val M = com.orbit.browser.ui.chrome.AddressBarModel
        for (id in items) {
            val v: View = when (id) {
                M.URL -> binding.urlBar
                M.SHIELD -> binding.siteStatus
                M.BOOKMARK -> binding.bookmarkButton
                com.orbit.browser.browser.command.Command.BOOKMARKS.id -> binding.bookmarksListButton
                com.orbit.browser.browser.command.Command.MENU.id -> binding.navMenu
                M.PROTECT -> protectButton ?: barButton(getString(R.string.protect_title), R.drawable.ic_protect) { showProtectSheet() }
                    .also { protectButton = it }
                else -> {
                    val c = com.orbit.browser.browser.command.Command.fromId(id) ?: continue
                    extraBarButtons.getOrPut(id) {
                        barButton(getString(com.orbit.browser.ui.bottombar.CommandUi.label(c)),
                            com.orbit.browser.ui.bottombar.CommandUi.icon(this, c)) { execute(c) }
                    }
                }
            }
            (v.parent as? android.view.ViewGroup)?.removeView(v)
            row.addView(v)
        }
        updateProtectButton()
    }

    private fun currentHost(): String = tabs.current?.let { UrlUtils.host(it.displayUrl()) }.orEmpty()

    /** 보호 연결 버튼과 진행 막대 색: 이 사이트가 보호 연결이면 강조색, 켜져 있지만 해당 없음이면 기본, 꺼짐이면 흐리게. */
    private fun updateProtectButton() {
        val host = if (tabs.current?.isHome == true) "" else currentHost()
        val on = com.orbit.browser.protect.ProtectController.isProtected(host)
        protectButton?.let { b ->
            val attr = if (on) androidx.appcompat.R.attr.colorPrimary else com.google.android.material.R.attr.colorOnSurface
            b.imageTintList = android.content.res.ColorStateList.valueOf(com.google.android.material.color.MaterialColors.getColor(b, attr))
            b.alpha = if (on || prefs.protectScope != 0) 1f else 0.45f
            b.isSelected = on
        }
        val p = binding.pageProgress
        p.setIndicatorColor(com.google.android.material.color.MaterialColors.getColor(p,
            if (on) com.google.android.material.R.attr.colorTertiary else androidx.appcompat.R.attr.colorPrimary))
    }

    private fun showProtectSheet() {
        val tab = tabs.current
        val url = tab?.takeIf { !it.isHome }?.displayUrl().orEmpty()
        com.orbit.browser.ui.ProtectSheet(this, prefs, if (UrlUtils.isHttp(url)) UrlUtils.host(url) else "", url) {
            updateProtectButton()
            // 바뀐 연결 설정이 지금 페이지에 바로 보이게 다시 불러온다.
            if (UrlUtils.isHttp(url)) tabs.current?.webView?.reload()
        }.show()
    }

    private var appliedProtectKey: String? = null

    /** 보호 연결 설정이 바뀌었으면(설정 화면·백업 복원) 다시 적용. 처음에는 OrbitApp이 이미 적용했다. */
    private fun applyProtectIfChanged() {
        val key = listOf(prefs.protectScope, prefs.protectHosts, prefs.protectMode, prefs.protectDohEndpoint(), prefs.protectUpstream).toString()
        if (appliedProtectKey != null && appliedProtectKey != key) {
            com.orbit.browser.protect.ProtectController.applyPrefs(this, prefs) { updateProtectButton() }
        }
        appliedProtectKey = key
    }

    /**
     * Tablette (kısa kenar >= 600dp, adres çubuğu üstte) Samsung Internet
     * gibi adres çubuğunun üstünde sekme şeridi gösterilir. Sekmeler
     * düğmesi yerinde kalır: çok sekmede tam liste ve gizli sekme oradan.
     */
    private fun setupTabStrip() {
        // 휴대폰에서도 탭 줄을 쓴다. 폭 조건 대신 showTabStrip 설정 (명세 5.1).
        if (!prefs.showTabStrip) return
        val top = binding
        top.tabStrip.visibility = View.VISIBLE

        tabStrip = TabStrip(
            strip = top.tabStrip,
            list = top.tabStripList,
            newButton = top.tabStripNew,
            onSelect = { tab ->
                hideKeyboard()
                hideSuggestions()
                tabs.select(tab)
                refreshChromeNow()
            },
            onClose = { tab ->
                tabs.close(tab)
                refreshChromeNow()
            }
        )
        top.tabStripNew.setOnClickListener { openNewTab(incognito = false) }
        top.tabStripNew.setOnLongClickListener {
            openNewTab(incognito = true)
            toast(getString(R.string.incognito_tab))
            true
        }
    }

    /** 시크릿 탭을 열 수 있는가 (FIX P1-3: 저장소 분리를 보장 못 하면 열지 않는다). */
    private fun incognitoAllowed(): Boolean {
        if (com.orbit.browser.browser.IncognitoProfiles.supported) return true
        AlertDialog.Builder(this).setMessage(R.string.incognito_unavailable).setPositiveButton(android.R.string.ok, null).show()
        return false
    }

    private fun openNewTab(incognito: Boolean) {
        if (incognito && !incognitoAllowed()) return
        hideKeyboard()
        hideSuggestions()
        tabs.newTab(Prefs.HOME_URL, incognito, parent = tabs.current)
        refreshChromeNow()
    }

    private fun setupHome() {
        binding.homeView.onShortcutClick = { url -> load(url) }
        binding.homeView.onShortcutLongClick = { entry, pinned -> showShortcutOptions(entry, pinned) }
        binding.homeView.onAddShortcut = { showShortcutEditor(null) }
        binding.homeView.onSearchBoxClick = {
            binding.urlBar.requestFocus()
            val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
            imm.showSoftInput(binding.urlBar, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    private var exitDialog: AlertDialog? = null

    /**
     * 앱 안에서 하는 종료(종료 명령, 뒤로가기로 닫기). 앱이 직접 받고 있는 다운로드는 앱이 끝나면 이어받을 수 없어서
     * 먼저 묻고, 그래도 끝내면 중단하고 받던 조각을 지운다 (명세 5.10, W20-9).
     */
    private fun requestExit(persist: Boolean) {
        val running = Downloads.appRunning(this)
        if (running.isEmpty()) {
            if (persist) persistSession()
            finish()
            return
        }
        if (exitDialog?.isShowing == true) return
        val names = running.take(3).joinToString("\n") { "• " + it.name + if (it.percent >= 0) " (${it.percent}%)" else "" } +
            if (running.size > 3) "\n…" else ""
        exitDialog = AlertDialog.Builder(this)
            .setTitle(R.string.dl_exit_title)
            .setMessage(getString(R.string.dl_exit_message, running.size, names))
            .setPositiveButton(R.string.dl_exit_stay, null)
            .setNegativeButton(R.string.dl_exit_quit) { _, _ ->
                Downloads.cancelAppRunning(this)
                if (persist) persistSession()
                finish()
            }
            .show()
    }

    private fun setupBackHandling() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                // 명세 5.5: 한 번에 하나만. 로딩 중지 단계는 없다(하단바의 새로고침/중지로).
                if (com.orbit.browser.BuildConfig.DEBUG) android.util.Log.d("OrbitBack", "back custom=${customView != null} sinceHide=${android.os.SystemClock.uptimeMillis() - customHiddenAt}")
                when {
                    customView != null -> onHideCustomView()
                    ::findBar.isInitialized && findBar.isShowing -> findBar.hide()
                    browserFullscreen -> setBrowserFullscreen(false)
                    binding.suggestions.visibility == View.VISIBLE || binding.urlBar.hasFocus() -> {
                        hideSuggestions()
                        hideKeyboard()
                        refreshChromeNow()
                    }
                    !navigateBack() -> requestExit(persist = false)
                }
            }
        })
    }

    /**
     * 뒤로가기 4~6단계 (명세 5.5). 기록 뒤로 → (backClosesTab) 탭 닫기, 마지막 웹 탭이면 로컬 페이지로.
     * @return 아무것도 할 수 없으면(마지막 로컬 탭) false
     */
    private fun navigateBack(): Boolean {
        val tab = tabs.current ?: return false
        val web = tab.webView
        if (web != null && !tab.isHome && web.canGoBack()) {
            // 뒤쪽 항목이 로컬 페이지의 빈 문서(about:blank)면 로컬 페이지 화면으로 보인다 (W5)
            val list = web.copyBackForwardList()
            val prev = list.getItemAtIndex(list.currentIndex - 1)?.url
            com.orbit.browser.browser.HttpsFirstNav.cancelPending(tab)   // 기다리던 경고 화면이 앞 페이지를 덮지 않게 (W35 리뷰)
            web.goBack()
            if (prev == "about:blank") {
                tab.isHome = true
                tab.pageUrl = ""
                refreshChromeNow()
            }
            return true
        }
        // 재시작 뒤: WebView 스택에 없으면 앱 기록의 가상 항목으로 (7.3)
        if (!tab.isHome) {
            val v = HistorySync.virtualBack(tab)
            if (v >= 0) return goVirtual(tab, v)
        }
        // 로컬 페이지에서 링크로 나온 탭: 웹 기록이 더 없으면 닫지 않고 로컬 페이지로 (W5 사용자 요청)
        if (!tab.isHome && tab.openedFromHome) {
            tab.openedFromHome = false
            load(Prefs.HOME_URL)
            return true
        }
        if (tab.isHome && tabs.size <= 1) return false
        if (prefs.backClosesTab || tab.isHome) {
            closeTabCommand(tab)
            return true
        }
        // 기록이 없고 탭 닫기를 끈 경우: 로컬 페이지로 바꾼다.
        load(Prefs.HOME_URL)
        return true
    }

    /** 선택 탭을 닫는다. 마지막 탭이면 로컬 페이지 탭 하나를 만든다 (명세 5.1). */
    private fun closeTabCommand(tab: Tab) {
        hideKeyboard()
        hideSuggestions()
        tabs.close(tab)
        if (tabs.size == 0) tabs.newTab(Prefs.HOME_URL)
        refreshChromeNow()
    }

    private fun hideSuggestions() {
        suggestToken++
        binding.urlBar.removeCallbacks(suggestRunnable)
        if (binding.suggestions.visibility != View.GONE) {
            binding.suggestions.visibility = View.GONE
        }
    }

    private fun hideKeyboard() {
        val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(binding.urlBar.windowToken, 0)
        releaseUrlBarFocus()
    }

    /**
     * Adres çubuğundaki odağı bırakır. Yalnız `clearFocus()` yetmiyor: çubuk
     * penceredeki tek odaklanabilir görünüm olabildiği için sistem odağı anında
     * ona geri veriyor ve imleç yanıp sönmeye devam ediyordu. Odak, sayfa
     * alanına (odaklanabilir yapılmış `webContainer`) taşınıyor.
     */
    private fun releaseUrlBarFocus() {
        if (!binding.urlBar.hasFocus()) return
        binding.urlBar.clearFocus()
        binding.webContainer.requestFocus()
    }

    fun load(url: String, source: com.orbit.browser.util.UrlPolicy.Source = com.orbit.browser.util.UrlPolicy.Source.LINK) {
        if (url.isBlank()) return
        val url = checkedUrl(url, source) ?: return
        hideSuggestions()
        hideKeyboard()
        tabs.loadInCurrent(url)
        refreshChromeNow()
    }

    /**
     * Arayüz tazelemesini bir kareye toplar.
     */
    private fun refreshChrome() {
        if (chromePending) return
        chromePending = true
        binding.root.post {
            chromePending = false
            if (!isFinishing) refreshChromeNow()
        }
    }

    /** Adres satırı, gezinme düğmeleri ve başlangıç ekranını eşitler. */
    private fun refreshChromeNow() {
        updateProtectButton()
        val tab = tabs.current
        val home = tab?.isHome == true
        updateSearchHint()
        updateBookmarkButton()
        // 로딩 표시는 현재 탭 기준으로 다시 계산 (W7 리뷰 5: 탭 전환 뒤 새로고침/중지 아이콘이 틀렸다)
        val loadingNow = tab != null && !home && tab.progress in 1..99
        if (loadingNow != isLoading) { isLoading = loadingNow; updateReloadIcon() }
        updateProgress(tab)
        if (::fileNotice.isInitialized) fileNotice.update(tab)

        // Sekme değişti mi? URL çubuğunun içeriği o an odaklı olsa bile
        // yeni sekmenin adresine zorla senkronlanır.
        val tabId = tab?.id ?: -1L
        val tabChanged = tabId != urlBarTabId
        urlBarTabId = tabId

        // Sekme değiştiyse adres çubuğu düzenleme kipinde kalmaz: imleç ve
        // klavye kapanır, metin yeni sekmenin adresine döner.
        if (tabChanged) {
            hideSuggestions()
            releaseUrlBarFocus()
            if (::findBar.isInitialized && findBar.isShowing) findBar.hide()
        }

        if (home) {
            // 로컬 페이지는 바가 보이는 상태로 연다 (명세 5.4). 숨긴 채 뒤로 돌아오면 바를 되살릴 방법이 없었다 (W8 부작용)
            if (::bars.isInitialized && bars.hidden) bars.show("local-page", false)
            if (binding.homeView.visibility != View.VISIBLE) {
                binding.homeView.visibility = View.VISIBLE
                // Sekme kapanınca odak urlBar'a kaçmasın; adres çubuğu boş
                // ve odaksız kalır.
                binding.homeView.requestFocus()
            }
            if (!homeShown) {
                homeShown = true
                binding.homeView.refresh(db)
            }
            binding.homeView.setStatus(engineStatusLine())
            val shouldClear = !binding.urlBar.hasFocus() || tabChanged
            if (shouldClear && binding.urlBar.text.isNotEmpty()) {
                isProgrammaticTextChange = true
                binding.urlBar.setText("")
                isProgrammaticTextChange = false
            }
        } else {
            homeShown = false
            if (binding.homeView.visibility != View.GONE) {
                binding.homeView.visibility = View.GONE
            }
            if (!binding.urlBar.hasFocus() || tabChanged) {
                val displayUrl = UrlUtils.forDisplay(tab?.displayUrl())
                if (binding.urlBar.text.toString() != displayUrl) {
                    isProgrammaticTextChange = true
                    binding.urlBar.setText(displayUrl)
                    isProgrammaticTextChange = false
                }
            }
        }

        tabStrip?.update(tabs.tabs, tab)
        hookScroll(tab)
        if (tabChanged && ::bars.isInitialized) bars.show("tab-changed", animate = false)
        // 탭 열기·닫기·이동·선택이 바뀌면 바로 저장 (W11: 순서 바뀜도 포함)
        val sig = tabs.tabs.joinToString(",") { it.storeId }
        if (tabChanged || sig != persistedSig) {
            tab?.lastAccessAt = System.currentTimeMillis()
            if (sessionLoaded) persistedSig = sig
            persistSession()
        }
        updateSiteStatus(tab)
        updateReloadIcon()
        notifyCommands()
    }

    /** 사이트 상태 아이콘: 차단 꺼짐/사이트 예외면 방패 끔, 그 외 방패 (명세 5.1). */
    private fun updateSiteStatus(tab: Tab?) {
        val host = UrlUtils.host(tab?.displayUrl())
        val off = !prefs.adBlockEnabled || (host.isNotEmpty() && prefs.isAllowlisted(host))
        val insecure = tab?.pageUrl?.startsWith("http://") == true
        binding.siteStatus.setImageResource(
            when {
                insecure -> R.drawable.ic_warning
                off -> R.drawable.ic_shield_off
                else -> R.drawable.ic_shield
            }
        )
    }

    /** Yükleme sırasında düğme "durdur" (X), boştayken "yenile" ikonu gösterir. */
    private fun updateReloadIcon() {
        val loading = isLoading
        // `setImageResource` her çağrıda çizilebiliri yeniden çözer ve
        // görünümü geçersiz kılar; ilerleme geri çağrısı sayfa başına
        // onlarca kez geldiği için yalnızca durum değişince uygulanır.
        if (appliedReloadLoading == loading) return
        appliedReloadLoading = loading
        binding.bottomBarView.setLoading(loading)
        notifyCommands()
    }

    private fun updateSearchHint() {
        val engineUrl = prefs.searchEngine
        if (engineUrl != hintEngineUrl) {
            hintEngineUrl = engineUrl
            hintText = getString(R.string.search_or_type_url, prefs.getSearchEngineName())
        }
        val hint = hintText
        if (binding.urlBar.hint != hint) {
            binding.urlBar.hint = hint
        }
        binding.homeView.setSearchHint(hint)
    }

    private fun engineStatusLine(): String = when (adblock.state) {
        AdblockService.State.READY ->
            getString(R.string.blocked_total, adblock.blockedTotal.toString())
        AdblockService.State.LOADING -> getString(R.string.engine_loading)
        AdblockService.State.FAILED -> getString(R.string.engine_failed)
        AdblockService.State.IDLE -> ""
    }

    // ------------------------------------------------------------------ kalkan

    private fun showShieldDialog() {
        val tab = tabs.current ?: return
        val host = UrlUtils.host(tab.displayUrl())
        val displayHost = host.ifEmpty { getString(R.string.app_name) }
        val isAllowlisted = if (host.isNotEmpty()) prefs.isAllowlisted(host) else false

        ShieldSheet(
            context = this,
            host = displayHost,
            blockedOnPage = tab.blockedOnPage,
            blockedTotal = adblock.blockedTotal,
            isProtectionActive = !isAllowlisted,
            diagnostics = shieldDiagnostics(tab),
            blockedList = tab.recentBlocked.toList(),
            spaReload = if (host.isNotEmpty() && UrlUtils.isHttp(tab.displayUrl())) host in prefs.spaReloadHosts() else null,
            onToggleSpaReload = { on ->
                prefs.setSpaReload(host, on)
                tabs.tabs.forEach { t -> t.webView?.let { com.orbit.browser.browser.SpaReload.apply(it, prefs) } }
                // 지금 문서에도 바로 적용되게 다시 불러온다.
                tabs.current?.webView?.reload()
            },
            onToggleProtection = { active ->
                if (host.isNotEmpty()) setSiteException(tab, host, allowed = !active)
            }
        ).show()
    }

    /**
     * 사이트 예외(차단 끔) 전환 후 새로고침.
     * Blink 메모리 캐시는 새로고침 때 하위 리소스를 shouldInterceptRequest 없이 다시 쓴다:
     * 차단했던 빈 응답(또는 허용했던 광고 스크립트)이 그대로 남는다. 그래서 메모리 캐시를 비운다 (AT-13).
     */
    private fun setSiteException(tab: Tab, host: String, allowed: Boolean) {
        prefs.setAllowlisted(host, allowed)
        tab.allowlisted = allowed
        refreshChrome()
        tab.webView?.let { it.clearCache(false); it.reload() }
    }

    // -------------------------------------------------------------------- menü

    /** 고정 메뉴 (명세 5.9, MENU). 항목은 명령이고 실행은 CommandSink. */
    private fun showMenu() {
        // 켜고 끄는 항목은 메뉴를 열 때마다 실제 상태를 체크 표시로 보인다 (W4 사용자 요청)
        MenuSheet(this).showCommands(this, binding.navMenu) { c ->
            when (c) {
                com.orbit.browser.browser.command.Command.TOGGLE_DARK_WEB -> prefs.forceDarkWeb
                com.orbit.browser.browser.command.Command.DESKTOP_SITE -> prefs.desktopGlobal
                else -> false
            }
        }
    }

    /**
     * Masaüstü kısayolu: kimlik = host, ikon = favicon (yoksa uygulama ikonu).
     * Aynı host için tekrar eklenirse mevcut kısayol güncellenir.
     */
    private fun addToHomeScreen() {
        val tab = tabs.current ?: return
        val pageUrl = tab.pageUrl
        val host = UrlUtils.host(pageUrl)
        if (host.isEmpty() || !UrlUtils.isHttp(pageUrl)) return

        // Yedek ikon @drawable/ic_app_logo — mipmap/ic_launcher adaptive-icon
        // olduğu için Samsung TouchWiz (Android 6) launcher'ında pinlerken
        // hata veriyor.
        val icon = FaviconStore.load(this, host)
            ?.let { IconCompat.createWithBitmap(it) }
            ?: IconCompat.createWithResource(this, R.drawable.ic_app_logo)

        val label = tab.title.ifBlank { host }
        val shortcut = ShortcutInfoCompat.Builder(this, host)
            .setShortLabel(label)
            .setIcon(icon)
            .setIntent(
                Intent(this, WebappActivity::class.java)
                    .setAction(Intent.ACTION_VIEW)
                    .setData(android.net.Uri.parse(pageUrl))
                    .putExtra(WebappActivity.EXTRA_URL, pageUrl)
            )
            .build()

        // Всегда системный диалог подтверждения: так «Add» гарантированно
        // даёт иконку, а состояние кеша не может разойтись со столом
        // (например, после ручного удаления ярлыка). Повторное «Add»
        // снова спрашивает — подтвердил дважды = две иконки.
        val ok = ShortcutManagerCompat.requestPinShortcut(this, shortcut, null)
        toast(if (ok) getString(R.string.shortcut_added) else getString(R.string.shortcut_failed))
    }

    private fun openList(mode: String) {
        pickUrl.launch(
            Intent(this, ListActivity::class.java).putExtra(ListActivity.EXTRA_MODE, mode)
        )
    }

    /**
     * Geçerli sayfayı sistem yazdırma diyalogu üzerinden yazdırır ya da
     * PDF'e kaydeder. WebView'in kendi çıkardığı `PrintDocumentAdapter`
     * sayfa düzenini korur — herhangi bir HTML dönüşümüne gerek yok.
     * `PRINT_SERVICE` sağlanmayan cihazlarda (kimi ROM'lar) hata mesajı
     * gösterilir.
     */
    private fun printPage(web: android.webkit.WebView, title: String?, url: String) {
        val manager = getSystemService(PRINT_SERVICE) as? android.print.PrintManager
        if (manager == null) {
            toast(getString(R.string.print_failed))
            return
        }
        val docName = getString(
            R.string.print_job_title,
            getString(R.string.app_name),
            title?.takeIf { it.isNotBlank() } ?: UrlUtils.forDisplay(url)
        )
        try {
            val adapter = web.createPrintDocumentAdapter(docName)
            manager.print(
                docName,
                adapter,
                android.print.PrintAttributes.Builder().build()
            )
        } catch (t: Throwable) {
            toast(t.message ?: getString(R.string.print_failed))
        }
    }

    private fun shareUrl(url: String, title: String?) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, url)
            putExtra(Intent.EXTRA_SUBJECT, title.orEmpty())
        }
        startActivity(Intent.createChooser(intent, getString(R.string.share)))
    }

    // ---------------------------------------------------- başlangıç kısayolları

    /**
     * Kısayola uzun basınca çıkan seçenekler. Elle eklenen bir kısayol
     * düzenlenip silinebilir; geçmişten türeyen kısayol yalnızca ızgaradan
     * gizlenir — geçmiş kaydına dokunulmaz.
     */
    private fun showShortcutOptions(entry: BrowserDb.Entry, pinned: Boolean) {
        val label = entry.title.ifBlank { UrlUtils.forDisplay(entry.url) }
        if (!pinned) {
            AlertDialog.Builder(this)
                .setTitle(label)
                .setMessage(R.string.shortcut_remove_confirm)
                .setPositiveButton(R.string.shortcut_remove) { _, _ -> hideShortcut(entry) }
                .setNegativeButton(R.string.cancel, null)
                .show()
            return
        }
        val options = arrayOf(
            getString(R.string.shortcut_edit),
            getString(R.string.shortcut_remove)
        )
        AlertDialog.Builder(this)
            .setTitle(label)
            .setItems(options) { _, which ->
                if (which == 0) {
                    showShortcutEditor(entry)
                } else {
                    prefs.pinnedShortcuts = prefs.pinnedShortcuts.filterNot { it.url == entry.url }
                    binding.homeView.refresh(db)
                }
            }
            .show()
    }

    /** Geçmişten türeyen kısayolu gizler: site bir daha ızgarada belirmez. */
    private fun hideShortcut(entry: BrowserDb.Entry) {
        val host = UrlUtils.host(entry.url)
        if (host.isEmpty()) return
        prefs.hiddenShortcutHosts = prefs.hiddenShortcutHosts + host
        binding.homeView.refresh(db)
    }

    /**
     * Kısayol ekleme/düzenleme penceresi. [existing] verilirse aynı kayıt
     * yerinde güncellenir, yoksa listenin sonuna eklenir.
     */
    private fun showShortcutEditor(existing: BrowserDb.Entry?) {
        val density = resources.displayMetrics.density
        val pad = (20 * density).toInt()
        val nameInput = android.widget.EditText(this).apply {
            hint = getString(R.string.shortcut_name_hint)
            setSingleLine()
            setText(existing?.title.orEmpty())
        }
        val urlInput = android.widget.EditText(this).apply {
            hint = getString(R.string.shortcut_url_hint)
            setSingleLine()
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_VARIATION_URI
            setText(existing?.url.orEmpty())
        }
        val form = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, 0)
            addView(nameInput)
            addView(urlInput)
        }
        AlertDialog.Builder(this)
            .setTitle(if (existing == null) R.string.shortcut_add_title else R.string.shortcut_edit)
            .setView(form)
            .setPositiveButton(R.string.save) { _, _ ->
                saveShortcut(existing, nameInput.text.toString(), urlInput.text.toString())
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun saveShortcut(existing: BrowserDb.Entry?, name: String, address: String) {
        val raw = address.trim()
        if (raw.isEmpty()) return
        // Şema yazılmadıysa https varsayılır; ardından adresin gerçekten bir
        // ana bilgisayarı olduğu doğrulanır.
        val url = if (raw.contains("://")) raw else "https://$raw"
        if (UrlUtils.host(url).isEmpty()) {
            toast(getString(R.string.shortcut_url_invalid))
            return
        }
        val title = name.trim().ifEmpty { UrlUtils.forDisplay(url).substringBefore('/') }
        val item = BrowserDb.Entry(url, title)
        val list = prefs.pinnedShortcuts.toMutableList()
        val index = if (existing == null) -1 else list.indexOfFirst { it.url == existing.url }
        if (index >= 0) {
            list[index] = item
        } else {
            // Aynı adres iki kutucuk olarak durmasın.
            list.removeAll { it.url == url }
            list.add(item)
        }
        prefs.pinnedShortcuts = list
        binding.homeView.refresh(db)
    }


    // ------------------------------------------------------------------ sekmeler

    private fun showTabs() {
        TabsSheet(
            context = this,
            tabs = { tabs.tabs },
            current = { tabs.current },
            onSelect = { tab ->
                hideKeyboard()
                hideSuggestions()
                tabs.select(tab)
                refreshChromeNow()
            },
            onClose = { tab ->
                // Sekme kapandığında adres çubuğu anında (bir sonraki kareyi
                // beklemeden) yeni geçerli sekmeye eşitlenir; eski URL
                // kalmaz. TabManager.close önce geçerli sekmeyi değiştirip
                // sonra WebView'i yok eder — odak yarışı kalmaz.
                tabs.close(tab)
                refreshChromeNow()
            },
            onNew = { incognito ->
                if (incognito && !incognitoAllowed()) return@TabsSheet
                hideKeyboard()
                hideSuggestions()
                tabs.newTab(Prefs.HOME_URL, incognito, parent = tabs.current)
                refreshChromeNow()
            }
        ).show()
    }

    // ------------------------------------------------- 하단바·바 제어기·명령 (INTEG, 명세 5.4·5.6)

    private fun setupBottomBar() {
        binding.bottomBarView.bind(this, prefs)
    }

    private fun setupBarsController() {
        bars = BarsController(binding.topChrome, binding.bottomSwipe, binding.webRefresh, prefs)
        bars.onMoved = { placeProgress() }
        bars.canScrollUp = { tabs.current?.webView?.canScrollVertically(-1) ?: false }
        bars.canScrollDoc = { tabs.current?.webView?.let { it.canScrollVertically(1) || it.canScrollVertically(-1) } ?: false }
        // 스크롤할 수 있는 길이: 문서 높이 - 화면에 보이는 웹 영역 높이 (W25-3)
        bars.scrollRoom = { tabs.current?.webView?.let { (it.contentHeight * resources.displayMetrics.density).toInt() - it.height } ?: 0 }
        bars.blockFree = { actionModeOn }
        if (com.orbit.browser.BuildConfig.DEBUG || com.orbit.browser.BuildConfig.WEB_DEBUG) bars.log = { android.util.Log.d("OrbitBars", it) }
        binding.topChrome.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> placeProgress() }
        setupPullToRefresh()
        setupGestures()
        val relayout = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> updateContentMargins() }
        binding.topChrome.addOnLayoutChangeListener(relayout)
        binding.bottomBarView.addOnLayoutChangeListener(relayout)
    }

    /**
     * 콘텐츠는 상단 묶음 아래에서 시작한다. 상단이 숨을 수 있으면 아래 여백을 그만큼 음수로 해서
     * 상단이 숨었을 때 화면 끝까지 차게 한다. 하단바가 고정이면 하단바 높이만큼 비운다.
     * 높이가 바뀔 때만 다시 잰다(바가 움직일 때는 translationY만 바뀐다).
     */
    /**
     * 상단 크기 단계와 큰 터치 영역 (명세 5.3). 설정에서 돌아올 때(onResume)마다 불러 재시작 없이 반영한다.
     * 주소창 줄 높이 = 단계의 주소창 높이(큰 터치 영역이면 최소 48dp), 입력 칸은 줄보다 8dp 작게.
     */
    private fun applyTopSize() {
        val S = com.orbit.browser.ui.chrome.Sizes
        val t = S.top(prefs.topSizeLevel)
        val large = prefs.largeTouchTargets
        val d = resources.displayMetrics.density
        fun px(dp: Int) = S.dpToPx(dp, d)
        val rowH = px(S.touchTarget(t.addressHeightDp, large))
        binding.bottomBar.layoutParams = binding.bottomBar.layoutParams.also { it.height = rowH }
        binding.urlBar.layoutParams = binding.urlBar.layoutParams.also { it.height = maxOf(px(24), px(t.addressHeightDp) - px(8)) }
        // 주소창 줄 높이가 dp라 글자도 dp (시스템 글꼴 배율로 잘리지 않게). 웹 글자 크기는 설정의 '글자 크기'.
        binding.urlBar.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, t.addressTextSp.toFloat())
        val cell = px(S.touchTarget(t.addressIconDp, large))
        val pad = (px(t.addressIconDp) * 9) / 40
        val row = binding.bottomBar
        for (b in (0 until row.childCount).map { row.getChildAt(it) }.filterIsInstance<android.widget.ImageButton>()) {
            b.layoutParams = b.layoutParams.also { it.width = cell; it.height = cell }
            b.setPadding(pad, pad, pad, pad)
        }
        tabStrip?.applySize(t, large)
        binding.topChrome.post { if (::bars.isInitialized) updateContentMargins() }
    }

    /** 방패 시트의 진단 줄 (W12): 규칙이 실제로 들어갔는지 사용자가 볼 수 있게. */
    private fun shieldDiagnostics(tab: Tab): String? {
        val url = tab.displayUrl()
        // W30: 고급 설정의 "보호 패널에 진단 줄 표시"를 켰을 때만
        if (!prefs.shieldDiag || !UrlUtils.isHttp(url) || !prefs.adBlockEnabled) return null
        val src = runCatching { adblock.engine.scriptlets(url) }.getOrDefault("")
        val calls = com.orbit.browser.adblock.ScriptletInfo.summary(src)
        val userLines = prefs.customRules.lineSequence().map { it.trim() }
            .count { it.isNotEmpty() && !it.startsWith("!") && !it.startsWith("[") }
        return getString(R.string.shield_diag_scriptlets, calls.ifEmpty { getString(R.string.shield_diag_none) }) +
            "\n" + getString(R.string.shield_diag_user_rules, userLines)
    }

    // ------------------------------------------------- 로딩 진행 막대 (W9)

    /**
     * 진행 막대 위치: 위쪽 바의 아래 경계(바가 움직인 만큼 따라감). 바가 완전히 숨으면 바의 원래 윗변,
     * 즉 상태 표시줄 바로 아래에 멈춘다. 바를 다시 보이게 하지 않는다.
     */
    private fun placeProgress() {
        val top = binding.topChrome
        val p = binding.pageProgress
        // 화면 좌표로 계산한다(상태 표시줄 여백 등 부모 기준이 달라도 맞게).
        val topLoc = IntArray(2).also { top.getLocationOnScreen(it) }      // translationY 반영됨
        val parentLoc = IntArray(2).also { (p.parent as View).getLocationOnScreen(it) }
        val restTop = topLoc[1] - top.translationY                           // 바가 다 보일 때의 윗변 = 상태 표시줄 바로 아래
        val bottom = (topLoc[1] + top.height).toFloat().coerceAtLeast(restTop)
        // 부모 안쪽 여백(상태 표시줄 등)으로 막대의 기본 자리(p.top)가 이미 내려가 있으니 그만큼 뺀다
        p.translationY = bottom - parentLoc[1] - p.top - p.height / 2f
    }

    private fun updateProgress(tab: Tab?) {
        val p = binding.pageProgress
        val loading = tab != null && !tab.isHome && tab.progress in 0..99 && isLoading
        if (loading) {
            if (p.visibility != View.VISIBLE) { p.setProgressCompat(0, false); p.visibility = View.VISIBLE }
            p.setProgressCompat(tab!!.progress.coerceAtLeast(5), true)
            placeProgress()
        } else if (p.visibility == View.VISIBLE) {
            p.setProgressCompat(100, true)
            p.postDelayed({ if (!isLoading) p.visibility = View.INVISIBLE }, 250)
        }
    }

    // ------------------------------------------------- 제스처 (W4-GESTURE)

    private var pie: com.orbit.browser.ui.gesture.PieControlView? = null
    private var gestureOverlay: com.orbit.browser.ui.gesture.GestureOverlay? = null

    /**
     * 주소창 줄·하단바 가로 밀기 = 이전/다음 탭, 파이 컨트롤, 가장자리 그리기 제스처.
     * 두 겹침 뷰는 웹 영역(상단 바 아래 ~ 하단바 위)에만 놓는다: 파이가 하단바 버튼을 가리지 않게.
     */
    private fun setupGestures() {
        com.orbit.browser.ui.gesture.SwipeTabs(this) { prefs.swipeTabs && !binding.urlBar.hasFocus() }.attach(binding.addressSwipe)
        com.orbit.browser.ui.gesture.SwipeTabs(this) { prefs.swipeTabs }.attach(binding.bottomSwipe)
        val g = com.orbit.browser.ui.gesture.GestureOverlay(this, this, { prefs.gestureMap }, { prefs.gestureVisible }, { prefs.gestureStart == 1 }, { prefs.gestureHaptics })
        val p = com.orbit.browser.ui.gesture.PieControlView(this, this, {
            com.orbit.browser.ui.gesture.PieZone.Config(prefs.pieControl, prefs.pieLeft, prefs.pieRight,
                prefs.pieZoneStart, prefs.pieZoneEnd, prefs.pieEdgeDp, prefs.pieZoneVisible)
        }, { customView != null }, { prefs.pieActions }, { prefs.gestureHaptics })
        val idx = binding.browserRoot.indexOfChild(binding.webRefresh) + 1
        val mp = android.view.ViewGroup.LayoutParams.MATCH_PARENT
        binding.browserRoot.addView(g, idx, android.widget.FrameLayout.LayoutParams(mp, mp))
        binding.browserRoot.addView(p, idx + 1, android.widget.FrameLayout.LayoutParams(mp, mp))
        gestureOverlay = g
        pie = p
        applyGesturePrefs()
    }

    private fun applyGesturePrefs() {
        gestureOverlay?.setActive(prefs.gestures)
        val s = prefs.gestureSens; val d = resources.displayMetrics.density
        tapDrag.intervalMs = com.orbit.browser.ui.gesture.TapDrag.INTERVAL_MS[s]
        tapDrag.nearPx = com.orbit.browser.ui.gesture.TapDrag.NEAR_DP[s] * d
        tapDrag.movePx = com.orbit.browser.ui.gesture.TapDrag.MOVE_DP[s] * d
        tapDrag.slopPx = 12 * d
        pie?.refresh()
    }

    /** 주소창 왼쪽 북마크 (W4): 현재 페이지 추가/해제. */
    private fun toggleBookmark() {
        val tab = tabs.current ?: return
        val url = tab.pageUrl
        if (tab.isHome || !UrlUtils.isHttp(url) || tab.incognito) return
        val title = tab.title
        db.runIo({
            if (db.isBookmarked(url)) { db.removeBookmark(url); false } else { db.addBookmark(url, title); true }
        }) { added ->
            toast(getString(if (added) R.string.bookmark_added else R.string.bookmark_removed))
            bookmarkStateUrl = url
            bookmarkStateMarked = added
            updateBookmarkButton()
        }
    }

    /** 마지막으로 조회한 북마크 상태 (주소 → 북마크 여부). 화면 갱신 중 메인 스레드 DB 조회를 피한다 (FIX P2-12). */
    private var bookmarkStateUrl: String? = null
    private var bookmarkStateMarked = false

    private fun updateBookmarkButton() {
        val tab = tabs.current
        val url = tab?.pageUrl.orEmpty()
        val usable = tab != null && !tab.isHome && !tab.incognito && UrlUtils.isHttp(url)
        val marked = usable && bookmarkStateUrl == url && bookmarkStateMarked
        binding.bookmarkButton.setImageResource(if (marked) R.drawable.ic_bookmark_filled else R.drawable.ic_bookmark)
        binding.bookmarkButton.alpha = if (usable) 1f else 0.38f
        binding.bookmarkButton.isSelected = marked
        if (usable && bookmarkStateUrl != url) {
            db.runIo({ db.isBookmarked(url) }) { m ->
                bookmarkStateUrl = url
                bookmarkStateMarked = m
                if (tabs.current?.pageUrl == url) updateBookmarkButton()
            }
        }
    }

    /**
     * 당겨서 새로고침 (W4). 페이지 맨 위에서 실제로 위쪽 overscroll이 났을 때만 시작한다:
     * 안쪽 스크롤 영역(채팅·지도·YouTube 목록 등)을 위로 올리다 새로고침되는 것을 막는다.
     * 스크롤할 것이 없는 짧은 페이지는 맨 위에서 바로 허용.
     */
    private fun setupPullToRefresh() {
        val r = binding.webRefresh
        r.setColorSchemeColors(com.google.android.material.color.MaterialColors.getColor(r, androidx.appcompat.R.attr.colorPrimary))
        r.setProgressBackgroundColorSchemeColor(
            com.google.android.material.color.MaterialColors.getColor(r, com.google.android.material.R.attr.colorSurfaceContainerHigh)
        )
        r.setOnChildScrollUpCallback { _, _ ->
            val tab = tabs.current
            val web = tab?.webView
            if (!prefs.pullToRefresh || browserFullscreen || customView != null || tab == null || tab.isHome || web == null) return@setOnChildScrollUpCallback true
            if (web.scrollY > 0 || web.canScrollVertically(-1)) return@setOnChildScrollUpCallback true
            // 맨 위에서 당길 때. 안쪽 스크롤 영역이 있는 페이지(위로 올리다 새로고침되는 오작동)를 줄이려고
            // 웹 영역 위쪽 절반에서 시작한 당김만 받는다. WebView가 overscroll을 알려 주면 위치와 상관없이 받는다.
            val pulled = android.os.SystemClock.uptimeMillis() - web.topOverscrollAt < PULL_OVERSCROLL_WINDOW_MS
            !(pulled || pullStartY in 0f..(web.height / 2f))
        }
        r.setOnRefreshListener {
            tabs.current?.webView?.reload()
            r.postDelayed({ r.isRefreshing = false }, 800)
        }
        r.isEnabled = prefs.pullToRefresh
    }

    private fun updateContentMargins() {
        val topH = binding.topChrome.height
        val botH = if (prefs.showBottomBar) binding.bottomBarView.height else 0
        val lp = binding.webRefresh.layoutParams as android.widget.FrameLayout.LayoutParams
        val wantTop = topH
        val wantBottom = (if (prefs.bottomBarFixed) botH else 0) - (if (prefs.topAutoHide) topH else 0)
        for (v in listOfNotNull(gestureOverlay, pie)) {
            val glp = v.layoutParams as android.widget.FrameLayout.LayoutParams
            val b = if (prefs.showBottomBar) botH else 0
            if (glp.topMargin != topH || glp.bottomMargin != b) { glp.topMargin = topH; glp.bottomMargin = b; v.layoutParams = glp }
        }
        // 웹 영역(=홈 화면)의 아래쪽이 하단바 뒤로 들어가는 만큼 홈 스크롤에 여백을 준다.
        binding.homeView.setBottomInset(if (prefs.showBottomBar) maxOf(0, botH - wantBottom) else maxOf(0, -wantBottom))
        if (lp.topMargin != wantTop || lp.bottomMargin != wantBottom) {
            lp.topMargin = wantTop
            lp.bottomMargin = wantBottom
            binding.webRefresh.layoutParams = lp
        }
    }

    /** 당겨서 새로고침 판정용: 이번 터치가 웹 영역에서 시작한 높이(px, 웹 영역 기준). 밖이면 -1. */
    private var pullStartY = -1f

    // ---------------------------------------- 탭하고 바로 스와이프 (명세 5.7, D-30)
    private val tapDrag = com.orbit.browser.ui.gesture.TapDrag()
    private var heldDown: android.view.MotionEvent? = null
    private var imeShown = false
    private var actionModeOn = false
    private val tapDragTimeout = Runnable {
        if (tapDrag.onTimeout(android.os.SystemClock.uptimeMillis())) replayHeld()
    }

    override fun onActionModeStarted(mode: android.view.ActionMode?) { super.onActionModeStarted(mode); actionModeOn = true; tapDrag.cancelSequence() }
    override fun onActionModeFinished(mode: android.view.ActionMode?) { super.onActionModeFinished(mode); actionModeOn = false }

    /** 영상 전체화면·글자 선택·키보드·로컬 페이지에서는 끈다. 웹 영역(겹침 뷰 안)에서 시작한 터치만. */
    private fun tapDragEnabled(ev: android.view.MotionEvent): Boolean {
        if (!prefs.gestures || prefs.gestureStart != 0 || customView != null || imeShown || actionModeOn) return false
        val tab = tabs.current ?: return false
        if (tab.isHome || tab.webView == null) return false
        val o = gestureOverlay ?: return false
        return isInside(o, ev)
    }

    private fun replayHeld() {
        val d = heldDown ?: return
        heldDown = null
        dispatchNormal(d)
        d.recycle()
    }

    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        val a = ev.actionMasked
        // 전체화면 영상: 화면을 건드리면 회전 버튼을 잠깐 보인다 (W33)
        if (a == android.view.MotionEvent.ACTION_DOWN && customView != null) fsRotate.poke()
        val enabled = a == android.view.MotionEvent.ACTION_DOWN && tapDragEnabled(ev)
        if (enabled) {
            // 첫 탭이 링크·입력칸·전화번호 위였으면 이번 흐름은 제스처가 아니다.
            val t = tabs.current?.webView?.hitTestResult?.type
            if (t == android.webkit.WebView.HitTestResult.SRC_ANCHOR_TYPE || t == android.webkit.WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE ||
                t == android.webkit.WebView.HitTestResult.EDIT_TEXT_TYPE || t == android.webkit.WebView.HitTestResult.PHONE_TYPE ||
                t == android.webkit.WebView.HitTestResult.EMAIL_TYPE || t == android.webkit.WebView.HitTestResult.GEO_TYPE) tapDrag.cancelSequence()
        }
        val o = gestureOverlay
        return when (tapDrag.on(a, ev.rawX, ev.rawY, ev.eventTime, enabled)) {
            com.orbit.browser.ui.gesture.TapDrag.Out.PASS -> dispatchNormal(ev)
            com.orbit.browser.ui.gesture.TapDrag.Out.HOLD -> {
                if (a == android.view.MotionEvent.ACTION_DOWN) {
                    heldDown?.recycle(); heldDown = android.view.MotionEvent.obtain(ev)
                    binding.root.removeCallbacks(tapDragTimeout)
                    binding.root.postDelayed(tapDragTimeout, com.orbit.browser.ui.gesture.TapDrag.HOLD_MS)
                }
                true
            }
            com.orbit.browser.ui.gesture.TapDrag.Out.REPLAY -> {
                binding.root.removeCallbacks(tapDragTimeout)
                replayHeld()
                dispatchNormal(ev)
            }
            com.orbit.browser.ui.gesture.TapDrag.Out.START -> {
                binding.root.removeCallbacks(tapDragTimeout)
                heldDown?.recycle(); heldDown = null
                o?.begin(tapDrag.heldX, tapDrag.heldY, ev.rawX, ev.rawY); true
            }
            com.orbit.browser.ui.gesture.TapDrag.Out.MOVE -> { o?.move(ev.rawX, ev.rawY); true }
            com.orbit.browser.ui.gesture.TapDrag.Out.END -> { o?.end(ev.rawX, ev.rawY); true }
            com.orbit.browser.ui.gesture.TapDrag.Out.ABORT -> { o?.abort(); true }
        }
    }

    /** 마지막 손가락 DOWN 시각(uptime). 전체화면 종료 뒤 스크롤 복원을 사용자 조작에서 멈추는 데 쓴다. */
    private var lastTouchDownAt = 0L

    private fun dispatchNormal(ev: android.view.MotionEvent): Boolean {
        if (ev.actionMasked == android.view.MotionEvent.ACTION_DOWN) {
            lastTouchDownAt = ev.eventTime
            val loc = IntArray(2).also { binding.webRefresh.getLocationOnScreen(it) }
            val y = ev.rawY - loc[1]
            pullStartY = if (y >= 0 && y <= binding.webRefresh.height) y else -1f
        }
        if (::bars.isInitialized && customView == null && !browserFullscreen) {
            if (ev.actionMasked == android.view.MotionEvent.ACTION_DOWN) {
                touchInChrome = isInside(binding.topChrome, ev) || isInside(binding.bottomBarView, ev) ||
                    tabs.current?.isHome == true
            }
            if (!touchInChrome) bars.onWebTouch(ev)
            else if (ev.actionMasked == android.view.MotionEvent.ACTION_DOWN) bars.onChromeTouch()
        }
        return super.dispatchTouchEvent(ev)
    }

    private fun isInside(v: View, ev: android.view.MotionEvent): Boolean {
        if (v.visibility != View.VISIBLE) return false
        val loc = IntArray(2)
        v.getLocationOnScreen(loc)
        val x = ev.rawX
        val y = ev.rawY
        return x >= loc[0] && x < loc[0] + v.width && y >= loc[1] && y < loc[1] + v.height
    }

    /** 현재 탭 WebView의 스크롤을 바 제어기에 잇는다. */
    private fun hookScroll(tab: Tab?) {
        val web = tab?.webView as? OrbitWebView ?: return
        web.onScrollListener = { dy, y ->
            if (::bars.isInitialized && tabs.current === tab) {
                val contentPx = (web.contentHeight * resources.displayMetrics.density).toInt()
                bars.onWebScroll(dy, y, contentPx, web.height)
            }
        }
    }

    private fun setBrowserFullscreen(on: Boolean) {
        if (browserFullscreen == on) return
        browserFullscreen = on
        if (on) hideSystemBars() else showSystemBars()
        if (::bars.isInitialized) {
            bars.setSuspended(on)
            bars.show("browser-fullscreen", animate = false)
        }
        notifyCommands()
    }

    private fun notifyCommands() {
        for (l in commandListeners) l()
    }

    override fun addListener(l: () -> Unit) {
        commandListeners.add(l)
    }

    private fun hasPage(tab: Tab? = tabs.current): Boolean =
        tab != null && !tab.isHome && UrlUtils.isHttp(tab.pageUrl)

    override fun isEnabled(c: Command): Boolean {
        val tab = tabs.current
        val web = tab?.webView
        val index = tab?.let { tabs.tabs.indexOf(it) } ?: -1
        return when (c) {
            // 마지막 로컬 탭에서는 뒤로 비활성 (명세 5.5)
            Command.BACK -> tab != null && !(tab.isHome && tabs.size <= 1)
            Command.FORWARD -> web?.canGoForward() == true || (tab != null && HistorySync.virtualForward(tab) >= 0)
            Command.FAST_BACK -> web?.canGoBack() == true
            Command.PREVIOUS_TAB -> index > 0
            Command.NEXT_TAB -> index >= 0 && index < tabs.size - 1
            Command.CLOSE_OTHER_TABS -> tabs.size > 1
            Command.RELOAD -> tab != null && !tab.isHome
            Command.FIND_IN_PAGE, Command.SCROLL_TOP, Command.SCROLL_BOTTOM,
            Command.PAGE_UP, Command.PAGE_DOWN, Command.PRINT, Command.CAPTURE_VIEWPORT -> web != null && hasPage(tab)
            Command.DESKTOP_SITE -> true
            Command.SHARE, Command.PIN_SHORTCUT, Command.OPEN_EXTERNALLY, Command.COPY_URL,
            Command.ADD_TO_LOCAL, Command.ADD_BOOKMARK, Command.SITE_SETTINGS -> hasPage(tab)
            Command.SWITCH_BAR_ROW -> binding.bottomBarView.hasSubRow
            Command.GESTURE_DRAW -> prefs.gestures && web != null && hasPage(tab)
            else -> true
        }
    }

    override fun execute(c: Command): Boolean {
        if (!isEnabled(c)) return false
        val tab = tabs.current
        val web = tab?.webView
        val url = tab?.pageUrl.orEmpty()
        when (c) {
            Command.BACK -> return navigateBack()
            Command.FORWARD -> {
                if (web?.canGoForward() == true) { tab?.let { com.orbit.browser.browser.HttpsFirstNav.cancelPending(it) }; web.goForward() }
                else tab?.let { t -> HistorySync.virtualForward(t).takeIf { it >= 0 }?.let { goVirtual(t, it) } } ?: return false
            }
            Command.FAST_BACK -> {
                // 최대 3단계 앞 기록으로 (명세 5.6)
                val w = web ?: return false
                var steps = 0
                while (steps < 3 && w.canGoBackOrForward(-(steps + 1))) steps++
                if (steps == 0) return false
                tab?.let { com.orbit.browser.browser.HttpsFirstNav.cancelPending(it) }
                w.goBackOrForward(-steps)
            }
            Command.NEW_TAB -> openNewTab(incognito = false)
            Command.NEW_PRIVATE_TAB -> openNewTab(incognito = true)
            Command.CLOSE_TAB -> tab?.let { closeTabCommand(it) } ?: return false
            Command.RELOAD -> {
                val w = web
                if (w == null) {
                    // 렌더러가 죽은 탭: 다시 만든다.
                    tab?.let { tabs.select(it) }
                } else if (isLoading) {
                    w.stopLoading()
                    isLoading = false
                } else {
                    w.reload()
                }
                refreshChromeNow()
            }
            Command.BOOKMARKS -> openList(ListActivity.MODE_BOOKMARKS)
            Command.HISTORY -> openList(ListActivity.MODE_HISTORY)
            Command.TOGGLE_DARK_WEB -> {
                // 임시 연결 (W4-DARK에서 다듬는다): 웹 다크 모드 전환 후 현재 탭에 바로 반영
                prefs.forceDarkWeb = !prefs.forceDarkWeb
                // WebView의 다크 판정은 만들 때 정해진다: 살아 있는 탭의 WebView를 다시 만든다.
                tabs.recreateLive()
                binding.homeView.applyTheme()   // 로컬 페이지도 같은 다크 판정 (W6)
                refreshChromeNow()
            }
            Command.DOWNLOADS -> openDownloads()   // 앱 안 다운로드 목록 (W20-2). 폴더는 목록 화면의 메뉴에서 연다
            Command.TAB_LIST -> showTabs()
            Command.GESTURE_DRAW -> gestureOverlay?.arm() ?: return false
            Command.BROWSER_FULLSCREEN -> setBrowserFullscreen(!browserFullscreen)
            Command.FIND_IN_PAGE -> tabs.current?.webView?.let { findBar.attach(it); findBar.show() } ?: return false
            Command.SETTINGS -> startActivity(Intent(this, SettingsActivity::class.java))
            Command.MENU -> showMenu()
            Command.FOCUS_ADDRESS -> {
                if (::bars.isInitialized) bars.show("focus-address", animate = true)
                binding.urlBar.requestFocus()
                val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
                imm.showSoftInput(binding.urlBar, InputMethodManager.SHOW_IMPLICIT)
            }
            Command.EXIT -> requestExit(persist = true)
            Command.PREVIOUS_TAB, Command.NEXT_TAB -> {
                val i = tabs.tabs.indexOf(tab) + if (c == Command.NEXT_TAB) 1 else -1
                val target = tabs.tabs.getOrNull(i) ?: return false
                hideKeyboard()
                hideSuggestions()
                tabs.select(target)
                refreshChromeNow()
            }
            Command.CAPTURE_VIEWPORT -> return web?.let { captureViewport(it) } ?: false
            Command.SCROLL_TOP -> web?.pageUp(true)
            Command.SCROLL_BOTTOM -> web?.pageDown(true)
            Command.PAGE_UP, Command.PAGE_DOWN -> {
                // 보이는 높이의 90% (명세 5.6)
                val w = web ?: return false
                val step = (w.height * 0.9f).toInt()
                val dy = if (c == Command.PAGE_UP) -step else step
                val maxY = (w.contentHeight * resources.displayMetrics.density).toInt() - w.height
                w.scrollTo(w.scrollX, (w.scrollY + dy).coerceIn(0, maxOf(0, maxY)))
            }
            Command.HOME -> load(prefs.homePage, com.orbit.browser.util.UrlPolicy.Source.HOME_PAGE)
            Command.SHARE -> shareUrl(url, tab?.title)
            Command.PIN_SHORTCUT -> addToHomeScreen()
            Command.OPEN_EXTERNALLY -> {
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
                try {
                    startActivity(Intent.createChooser(intent, getString(com.orbit.browser.ui.bottombar.CommandUi.label(c))))
                } catch (_: ActivityNotFoundException) {
                    return false
                }
            }
            Command.COPY_URL -> {
                val cm = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                cm.setPrimaryClip(android.content.ClipData.newPlainText("URL", url))
            }
            Command.CLOSE_OTHER_TABS -> {
                AlertDialog.Builder(this)
                    .setMessage(com.orbit.browser.ui.bottombar.CommandUi.label(c))
                    .setPositiveButton(android.R.string.ok) { _, _ ->
                        val keep = tabs.current
                        for (t in ArrayList(tabs.tabs)) if (t !== keep) tabs.close(t)
                        refreshChromeNow()
                    }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
            }
            Command.ADD_TO_LOCAL -> {
                val title = tab?.title.orEmpty().ifBlank { UrlUtils.host(url) }
                // 같은 주소는 다시 넣지 않는다 (HOME의 중복 거부와 같게, AT-06)
                // HOME과 같은 규칙(중복 키·최대 개수·주소 길이)으로 검사한다 (W7 리뷰 9)
                db.runIo({
                    val now = db.localItemStore.all()
                    when (val c = com.orbit.browser.ui.home.HomeRules.check(now, title, url)) {
                        com.orbit.browser.ui.home.HomeRules.Check.Ok -> { db.localItemStore.add(title, url); null }
                        is com.orbit.browser.ui.home.HomeRules.Check.Duplicate -> getString(R.string.home_duplicate, title)
                        else -> getString(R.string.url_rejected)
                    }
                }) { err ->
                    toast(err ?: getString(R.string.bar_cmd_add_to_local))
                }
            }
            Command.ADD_BOOKMARK -> {
                // DB는 작업 스레드에서 (W21 M-8: 메인 스레드에서 읽고 썼다)
                val title = tab?.title
                db.runIo({ if (!db.isBookmarked(url)) db.addBookmark(url, title) }) {
                    toast(getString(R.string.bookmark_added))
                    bookmarkStateUrl = null
                    updateBookmarkButton()
                }
            }
            // 데스크톱 모드 (W31): 탭 하나가 아니라 전체. 다시 누를 때까지 모든 탭과 새로 여는 페이지에 적용한다.
            Command.DESKTOP_SITE -> {
                val on = !prefs.desktopGlobal
                prefs.desktopGlobal = on
                for (t in tabs.tabs) {
                    t.desktopMode = on
                    val w = t.webView ?: continue
                    // 보이는 탭만 바로 다시 불러온다. 나머지는 User-Agent만 바꿔 두고, 그 탭을 보일 때 다시 불러온다.
                    if (t === tab && !t.isHome) WebViewFactory.setDesktopMode(w, on)
                    else { WebViewFactory.applyDesktopMode(w, on); t.reloadOnShow = !t.isHome }
                }
                toast(getString(if (on) R.string.desktop_on else R.string.desktop_off))
            }
            Command.SITE_SETTINGS -> showShieldDialog()
            Command.PRINT -> web?.let { printPage(it, tab.title, url) }
            Command.SWITCH_BAR_ROW -> binding.bottomBarView.toggleRow()
        }
        notifyCommands()
        return true
    }

    /** 보이는 화면을 PNG로 저장 (MediaStore). 실패하면 false (명세 5.6: 성공으로 표시하지 않는다). */
    private fun captureViewport(web: android.webkit.WebView): Boolean {
        if (web.width <= 0 || web.height <= 0) return false
        return try {
            val bmp = Bitmap.createBitmap(web.width, web.height, Bitmap.Config.ARGB_8888)
            web.draw(android.graphics.Canvas(bmp))
            val name = "capture_" + System.currentTimeMillis() + ".png"
            val values = android.content.ContentValues().apply {
                put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, name)
                put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/png")
                put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, android.os.Environment.DIRECTORY_PICTURES)
                put(android.provider.MediaStore.Images.Media.IS_PENDING, 1)
            }
            val uri = contentResolver.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: return false
            val ok = contentResolver.openOutputStream(uri)?.use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) } == true
            bmp.recycle()
            if (!ok) {
                contentResolver.delete(uri, null, null)
                return false
            }
            values.clear()
            values.put(android.provider.MediaStore.Images.Media.IS_PENDING, 0)
            contentResolver.update(uri, values, null, null)
            toast(name)
            true
        } catch (t: Throwable) {
            false
        }
    }

    // ------------------------------------------------- WebViewClient geri çağrıları

    // ------------------------------------------------- 앱 기록·세션 저장 (명세 7.3, D-06)

    override fun onHistoryUpdated(tab: Tab) {
        val web = tab.webView ?: return
        if (HistorySync.sync(tab, web)) persistTab(tab)
        // SPA 이동(pushState)도 페이지가 바뀐 것: 그 전 관성 스크롤로 바를 보이지 않는다 (W13)
        if (tab === tabs.current && ::bars.isInitialized) bars.onNavigation()
        notifyCommands()
    }

    /** 시크릿이 아닌 탭 하나를 저장한다 (작업 스레드). */
    private fun persistTab(tab: Tab) {
        // 탭 복원을 끄면 세션을 저장하지 않는다 (FIX P2-6)
        if (tab.incognito || !prefs.restoreTabs || !sessionLoaded) return
        val record = recordOf(tab, tabs.tabs.filter { !it.incognito }.indexOf(tab))
        db.runIo { db.tabStore.upsertTab(record) }
        writeSnapshot()
    }

    private fun recordOf(tab: Tab, position: Int): com.orbit.browser.data.store.TabRecord {
        val home = tab.isHome || tab.history.isEmpty()
        return com.orbit.browser.data.store.TabRecord(
            id = tab.storeId,
            position = position,
            kind = if (home) com.orbit.browser.data.store.TabKind.HOME else com.orbit.browser.data.store.TabKind.WEB,
            entries = if (home) emptyList() else tab.history,
            currentIndex = if (home) 0 else tab.historyIndex,
            lastAccessAt = tab.lastAccessAt,
        )
    }

    /** 탭 목록·순서·선택 전체를 한 번에 저장한다 (탭 열기·닫기·선택, 화면을 떠날 때). */
    private fun persistSession() {
        if (!sessionLoaded || !prefs.restoreTabs) return
        val session = currentSession()
        db.runIo { db.tabStore.saveSession(session) }
        writeSnapshot(session)
        writeMediaPos()
    }

    /** 탭마다 보던 영상 위치(명세 5.20, W24)를 파일에 적는다: 앱이 뒤에서 종료된 뒤 탭을 복원할 때 쓴다. 시크릿 탭은 적지 않는다. */
    private fun writeMediaPos() {
        posWritePending = false
        if (!sessionLoaded || !prefs.restoreTabs) return
        val snap = tabs.tabs.filter { !it.incognito && it.pos.map.isNotEmpty() }.associate { it.storeId to LinkedHashMap(it.pos.map) }
        val dir = filesDir
        db.runIo { com.orbit.browser.media.PosKeep.write(dir, snap) }
    }

    private var posWritePending = false
    /** 재생 중에는 위치가 몇 초마다 바뀐다: 15초에 한 번만 적는다(화면을 떠날 때는 바로 적는다). */
    private val posChanged: () -> Unit = {
        if (!posWritePending && !isFinishing) {
            posWritePending = true
            binding.root.postDelayed({ if (posWritePending && !isFinishing) writeMediaPos() }, 15_000)
        }
    }
    /** 저장돼 있던 재생 위치(탭 저장 id → 주소별 위치). 세션을 읽을 때 함께 읽는다. */
    @Volatile private var storedPos: Map<String, Map<String, com.orbit.browser.media.PosKeep.Pos>> = emptyMap()

    /** 예비 사본(files/session_snapshot.json)을 원자적으로 쓴다 (W11). */
    private fun writeSnapshot(session: com.orbit.browser.data.store.SessionRecord = currentSession()) {
        val dir = filesDir
        db.runIo { com.orbit.browser.data.store.SessionSnapshot.write(dir, session) }
    }

    private fun currentSession(): com.orbit.browser.data.store.SessionRecord {
        val normal = tabs.tabs.filter { !it.incognito }
        val records = normal.mapIndexed { i, t -> recordOf(t, i) }
        val selected = tabs.current?.takeIf { !it.incognito }?.storeId
        return com.orbit.browser.data.store.SessionRecord(
            schemaVersion = 1, selectedTabId = selected,
            savedAt = System.currentTimeMillis(), tabs = records,
        )
    }

    /**
     * 저장된 세션으로 탭을 만든다. 각 탭은 현재 주소만 열고(선택할 때 불러옴) 앞뒤는 가상 항목 (7.3).
     * 저장소가 비어 있으면 예전 형식(Prefs)을 한 번 읽는다.
     */
    private fun restoreStoredSession() {
        // 탭 복원을 끄면 DB 세션도 쓰지 않는다 (FIX P2-6). 지난 세션은 지운다.
        if (!prefs.restoreTabs) {
            val dir = filesDir
            db.runIo { db.tabStore.clear(); com.orbit.browser.data.store.SessionSnapshot.delete(dir); com.orbit.browser.media.PosKeep.delete(dir) }
            sessionLoaded = true
            if (tabs.size == 0 && pendingStartUrl == null) tabs.newTab(Prefs.HOME_URL)
            openPendingStartUrl()
            refreshChromeNow()
            return
        }
        val dir = filesDir
        db.runIo({
            // DB를 못 읽거나 세션 행이 없으면 예비 사본으로 (W11)
            val fromDb = runCatching { db.tabStore.loadSession() }
            val snap = com.orbit.browser.data.store.SessionSnapshot.read(dir)
            storedPos = com.orbit.browser.media.PosKeep.read(dir)
            val chosen = com.orbit.browser.data.store.SessionSnapshot.choose(fromDb.getOrNull(), fromDb.isFailure, snap)
            // DB도 사본도 못 읽었으면 저장하지 않는다(남은 데이터를 덮어쓰지 않게)
            Pair(chosen, fromDb.isSuccess || snap != null)
        }, { (session, ok) ->
            onStoredSession(session)
            sessionLoaded = ok
            persistSession()
            openPendingStartUrl()
        }, { _ ->
            // 세션을 못 읽어도 빈 화면으로 남지 않게 로컬 탭 하나로 시작 (FIX P1-5). DB 파일은 건드리지 않는다.
            if (!isFinishing && tabs.size == 0 && pendingStartUrl == null) {
                tabs.newTab(Prefs.HOME_URL)
            }
            openPendingStartUrl()
            refreshChromeNow()
        })
    }

    private fun onStoredSession(session: com.orbit.browser.data.store.SessionRecord?) {
        run {
            if (isFinishing) return
            // 복원 전에 이미 열린 탭(외부 링크 등)이 있어도 저장된 탭을 버리지 않는다 (W11). 선택은 그 탭 유지.
            val existing = tabs.current
            val records = session?.tabs.orEmpty()
            if (records.isEmpty()) {
                if (existing != null) { refreshChromeNow(); return }
                // 외부 링크로 처음 연 경우에는 빈 홈 탭을 하나 더 만들지 않는다
                if (!tabs.restoreSession() && pendingStartUrl == null) tabs.newTab(Prefs.HOME_URL)
                refreshChromeNow()
                return
            }
            var selected: Tab? = null
            for (r in records) {
                val cur = r.entries.getOrNull(r.currentIndex)
                val url = if (r.kind == com.orbit.browser.data.store.TabKind.HOME || cur == null) Prefs.HOME_URL
                    else checkedUrl(cur.url, com.orbit.browser.util.UrlPolicy.Source.RESTORED) ?: Prefs.HOME_URL
                val t = tabs.newTab(url, select = false)
                t.storeId = r.id
                storedPos[r.id]?.let { t.pos.map.putAll(it) }
                t.lastAccessAt = r.lastAccessAt
                if (cur != null) {
                    t.history = r.entries
                    t.historyIndex = r.currentIndex
                    t.stackBase = r.currentIndex
                    t.virtualAfter = r.entries.drop(r.currentIndex + 1)
                    t.title = cur.title
                }
                if (r.id == session?.selectedTabId) selected = t
            }
            tabs.select(existing ?: selected ?: tabs.tabs.first())
            refreshChromeNow()
        }
    }

    /** 가상 항목으로 이동 (7.3 재시작 후 2번). POST로 연 항목은 묻는다(4번). */
    private fun goVirtual(tab: Tab, index: Int): Boolean {
        val entry = tab.history.getOrNull(index) ?: return false
        val go = {
            tab.pendingVirtual = index
            load(entry.url)
        }
        if (entry.replayPolicy == com.orbit.browser.data.store.ReplayPolicy.REQUIRES_USER_ACTION) {
            AlertDialog.Builder(this)
                .setMessage(UrlUtils.forDisplay(entry.url))
                .setPositiveButton(android.R.string.ok) { _, _ -> go() }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        } else {
            go()
        }
        return true
    }

    override fun onPageUrlChanged(tab: Tab, url: String) {
        // Şerit arka plandaki sekmelerin adresini de gösterir.
        if (tab !== tabs.current && tabStrip == null) return
        runOnUiThread { refreshChrome() }
    }

    override fun onPageStarted(tab: Tab) {
        if (tab !== tabs.current) return
        if (::bars.isInitialized) bars.onNavigation()
        tapDrag.cancelSequence()
        isLoading = true
        updateProgress(tab)
        refreshChrome()
    }

    override fun onPageFinished(tab: Tab) {
        if (prefs.saveHistory && !tab.incognito && UrlUtils.isHttp(tab.pageUrl) &&
            !com.orbit.browser.browser.OpenedFiles.isOpenedFile(tab.pageUrl)) {
            db.recordVisit(tab.pageUrl, tab.title)
        }
        if (tab !== tabs.current) return
        isLoading = false
        updateProgress(tab)
        // (W13) 로딩이 끝난 뒤 '스크롤할 수 없는 문서'면 바를 보이던 것은 뺐다: 내용이 늦게 채워지는 페이지와
        // 안쪽 스크롤 상자만 있는 SPA에서 페이지 이동 때마다 바가 나타났다. 대신 그런 문서에서는 아래로 끌면 언제든 바가 나온다.
        // 다크 모드에서 영상 컨트롤(위치바)이 안 보이는 문제 보정 (MEDIA, 명세 5.8)
        tab.webView?.evaluateJavascript(DarkControlsFix.scriptFor(prefs.forceDarkWeb && isNightMode()), null)
        // 막아 둔 파일의 자리 표시: 페이지가 다 그려진 뒤 한 번 더 (W32)
        if (::fileNotice.isInitialized) fileNotice.place(tab)
        refreshChrome()
    }

    private fun isNightMode(): Boolean =
        (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES

    override fun onBlockedCountChanged(tab: Tab) {
        // Arka plan iş parçacığından gelir; sayaç kalkan penceresinde okunur.
    }

    /** 외부 앱 링크는 웹앱 창과 같은 경로([ExternalLinks])를 쓴다 (W20-8). */
    private val external by lazy { ExternalLinks(this) { load(it) } }

    override fun onExternalIntent(uri: Uri): Boolean = external.open(uri)

    override fun onExternalIntentWithoutGesture(tab: Tab, uri: Uri): Boolean {
        // 앞에 보이는 탭이 아니면 묻지도 열지도 않는다 (뒤 탭·복구 중인 탭이 앱을 띄우지 않게).
        if (tab !== tabs.current || !foreground || isFinishing || external.prompting) return true
        external.ask(tab.pageUrl, uri)
        return true
    }

    override fun onMainFrameSslError(tab: Tab, url: String) {
        if (tab !== tabs.current) return
        isLoading = false
        refreshChrome()
        Toast.makeText(
            this,
            getString(R.string.ssl_error, UrlUtils.host(url)) +
                if (android.os.Build.VERSION.SDK_INT < 25) "\n" + getString(R.string.ssl_error_old_android) else "",
            Toast.LENGTH_LONG
        ).show()
    }

    /** Aynı sekmenin oluşturucusu art arda ölürse sayfa döngüye girmesin diye. */
    private var lastRendererGoneTab = -1L
    private var lastRendererGoneAt = 0L

    override fun onRendererGone(tab: Tab, view: android.webkit.WebView) {
        // Tüm WebView'ler aynı oluşturucuyu paylaşır; her biri için ayrı geri
        // çağrı gelir. Geçerli olmayanlar seçilince yeniden yüklenir.
        val wasCurrent = tabs.onRendererGone(tab)
        if (!wasCurrent) {
            refreshChrome()
            return
        }
        isLoading = false
        val now = android.os.SystemClock.elapsedRealtime()
        val looping = tab.id == lastRendererGoneTab && now - lastRendererGoneAt < RENDERER_RETRY_WINDOW_MS
        lastRendererGoneTab = tab.id
        lastRendererGoneAt = now
        if (looping) {
            // İkinci kez kısa sürede öldü: sayfa boş kalır, yenile düğmesi
            // yeniden dener.
            toast(getString(R.string.page_crashed))
        } else {
            binding.webContainer.post {
                if (isFinishing || tab !== tabs.current) return@post
                tabs.select(tab)
                refreshChromeNow()
            }
            toast(getString(R.string.page_crashed_reloaded))
        }
        refreshChromeNow()
    }

    // ------------------------------------------------- WebChromeClient geri çağrıları

    override fun onProgress(tab: Tab, progress: Int) {
        if (tab !== tabs.current || tab.isHome) return
        val loading = progress in 1..99
        if (loading != isLoading) {
            isLoading = loading
            updateReloadIcon()
        }
        updateProgress(tab)
    }

    override fun onTitle(tab: Tab, title: String) {
        if (tab === tabs.current || tabStrip != null) refreshChrome()
    }

    override fun onIcon(tab: Tab, icon: Bitmap?) {
        if (icon == null) return
        val host = UrlUtils.host(tab.pageUrl)
        // 시크릿 탭의 파비콘은 디스크에 남기지 않는다 (W7 리뷰 3)
        if (host.isNotEmpty() && !tab.incognito) FaviconStore.save(this, host, icon)
        tabStrip?.onIcon(tab, icon)
    }

    override fun onNewWindow(url: String?): Boolean {
        if (url.isNullOrEmpty()) return false
        val src = tabs.current?.pageUrl.orEmpty()
        val page = if (UrlUtils.isHttp(src)) src else "https://local.invalid/"
        if (prefs.adBlockEnabled && adblock.engine.blocks(url, page, "popup")) {
            Toast.makeText(this, R.string.popup_blocked, Toast.LENGTH_SHORT).show()
            return true
        }
        // Aynı gerekçe onNewIntent'teki gibi: odak yeni sekmeye geçmeden önce
        // temizlenmezse eski sekmenin URL'si çubukta kalıyor.
        hideKeyboard()
        hideSuggestions()
        val ok = checkedUrl(url, com.orbit.browser.util.UrlPolicy.Source.LINK) ?: return true
        tabs.newTab(ok, tabs.current?.incognito == true, select = true, parent = tabs.current)
        refreshChromeNow()
        return true
    }

    override fun onCreateNewTab(): Tab? {
        // Сразу с готовым WebView: transport из window.open должен получить
        // живой view, иначе открывается пустой таб с главной.
        val newTab = tabs.newWebTab()
        if (newTab != null) refreshChromeNow()
        return newTab
    }

    override fun onNewTabReady(tab: Tab) {
        // `sendToTarget` açılır pencereyi açana bağlayan mesajı ana kuyruğa
        // koydu. Seçim o mesajdan sonra çalışsın diye o da kuyruğa girer:
        // önce seçilseydi canlı sekme sınırı açanı hemen uyutur, açılır
        // pencere de içeriğini alamadan boş kalırdı.
        binding.webContainer.post {
            if (isFinishing || tab !in tabs.tabs) return@post
            hideKeyboard()
            hideSuggestions()
            tabs.select(tab)
            refreshChromeNow()
        }
    }

    override fun onCloseTab(tab: Tab) {
        // Kendi geri çağrısının içindeki WebView'i yok etmemek için bir tur sonra.
        binding.webContainer.post {
            if (isFinishing || tab !in tabs.tabs) return@post
            tabs.close(tab)
            refreshChromeNow()
        }
    }

    override fun onShowCustomView(view: View, callback: WebChromeClient.CustomViewCallback) {
        if (customView != null) {
            callback.onCustomViewHidden()
            return
        }
        customView = view
        customViewCallback = callback
        if (com.orbit.browser.BuildConfig.DEBUG) android.util.Log.d("OrbitBack", "showCustomView")
        // WebView ana düzende bağlı kalır; tam ekran kabı opaktır ve üzerini
        // örter. Kaydırma konumu, sayfa olası bir yeniden düzenlenmeye karşı
        // sürekli izlenen lastScrollY'den alınır.
        fullscreenScrollY = tabs.current?.webView?.lastScrollY
            ?: tabs.current?.webView?.scrollY ?: 0
        binding.fullscreenContainer.addView(view)
        binding.fullscreenContainer.visibility = View.VISIBLE
        fsRotate.attach()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        hideSystemBars()
        // 영상 크기를 읽어 가로·세로를 정한다 (MEDIA, 명세 5.8)
        tabs.current?.webView?.let { VideoOrientation.decide(it, this) { customView != null } }
    }

    override fun onHideCustomView() {
        val view = customView ?: return
        customHiddenAt = android.os.SystemClock.uptimeMillis()
        if (com.orbit.browser.BuildConfig.DEBUG) android.util.Log.d("OrbitBack", "hideCustomView")
        fsRotate.detach()
        binding.fullscreenContainer.removeView(view)
        binding.fullscreenContainer.visibility = View.GONE
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (!browserFullscreen) showSystemBars()
        VideoOrientation.restore(this)
        customView = null
        customViewCallback?.onCustomViewHidden()
        customViewCallback = null
        // Sayfa olası geç yeniden düzenlenmelere karşı konumu birkaç kez geri
        // koyar; araya kullanıcı kaydırması girmesin diye yalnızca konum
        // hâlâ beklenenden farklıysa uygulanır.
        val savedY = fullscreenScrollY
        val web = tabs.current?.webView
        if (savedY > 0 && web != null) {
            // 방향 복원(가로 → 세로) 뒤 다시 배치가 늦게 끝나는 기기가 있어 3초 동안 150ms마다 본다(W17).
            // 그 사이 사용자가 화면을 만지면 멈춘다.
            val hiddenAt = customHiddenAt
            val check = object : Runnable {
                override fun run() {
                    if (customView != null || lastTouchDownAt > hiddenAt || fullscreenScrollY != savedY) return
                    if (web.scrollY != savedY) web.scrollTo(0, savedY)
                    // 전체화면을 빠져나온 직후 WebView가 기억한 scrollY와 문서의 실제 스크롤이 어긋나는 일이 있다
                    // (뷰는 savedY라 scrollTo가 아무것도 안 함, 문서는 맨 위). 문서 쪽을 직접 맞춘다.
                    web.evaluateJavascript("(function(y){if(document.fullscreenElement)return;if(Math.abs(scrollY-y)>2)scrollTo(0,y)})($savedY/devicePixelRatio)", null)
                    if (android.os.SystemClock.uptimeMillis() - hiddenAt < 3000) binding.webContainer.postDelayed(this, 150)
                }
            }
            binding.webContainer.postDelayed(check, 60)
        }
    }

    override fun onFileChooser(
        callback: ValueCallback<Array<Uri>>,
        params: WebChromeClient.FileChooserParams
    ): Boolean {
        fileTab?.holdAlive = false
        fileTab = tabs.current?.also { it.holdAlive = true }
        return filePick.show(callback, params)
    }

    // ------------------------------------------------------------------- indirme

    /**
     * 다운로드 (FIX P2-8): 파일명·출처·크기 확인 → 탭의 쿠키·Referer와 함께 등록 → 결과 안내.
     * 시크릿 탭은 그 세션 프로필의 쿠키를 쓴다.
     */
    private val downloadFlow by lazy {
        DownloadFlow(this, object : DownloadFlow.Host {
            override val noticeRoot: View get() = binding.root
            override fun closeBlankPopup(tab: Tab) = this@MainActivity.closeBlankPopup(tab)
            override fun openDownloads() = this@MainActivity.openDownloads()
        })
    }

    /** 확인창부터 저장·알림까지는 웹앱 창과 같은 경로([DownloadFlow])를 쓴다 (W20-8). */
    private fun startDownload(
        source: Tab?,
        url: String,
        userAgent: String?,
        contentDisposition: String?,
        mimeType: String?,
        size: Long,
        held: com.orbit.browser.browser.download.HeldDownload? = null,
    ) {
        downloadFlow.start(source ?: tabs.current, url, userAgent, contentDisposition, mimeType, size, held)
    }

    private val downloadListener get() = downloadFlow.listener

    private fun openDownloads() {
        startActivity(Intent(this, com.orbit.browser.ui.downloads.DownloadsActivity::class.java))
    }

    override val interceptsDownloads: Boolean get() = true

    override fun onHeldDownload(tab: Tab, held: com.orbit.browser.browser.download.HeldDownload) {
        if (isFinishing || isDestroyed || tab !in tabs.tabs) { held.cancel(); return }
        startDownload(tab, held.finalUrl, held.userAgent, null, held.mime, held.total, held)
    }

    /** 사용자 동작 없이 페이지(iframe 등)가 받으려던 파일: 묻지 않고 막고 알림 줄로 알린다 (W32). */
    override fun onAutoDownload(tab: Tab, file: com.orbit.browser.browser.download.AutoDownloads.Blocked): Boolean {
        if (isFinishing || isDestroyed || tab !in tabs.tabs || !::fileNotice.isInitialized) return false
        return fileNotice.onBlocked(tab, file)
    }

    override fun onBlockedFileTapped(tab: Tab, url: String) {
        if (!isFinishing && tab in tabs.tabs && ::fileNotice.isInitialized) fileNotice.onTapped(tab, url)
    }

    override fun onFileNavigation(tab: Tab, url: String) {
        // 새 창 탭은 아직 선택되기 전일 수 있다(선택은 한 박자 뒤). 그 탭이 낸 요청이면 받는다.
        if (isFinishing || tab !in tabs.tabs || (tab !== tabs.current && !tab.isBlankPopup)) return
        startDownload(tab, url, null, null, null, -1)
    }

    /** 아무 페이지도 열지 못하고 끝난 새 창 탭을 닫고 연 탭으로 돌아간다 (W20-1). */
    private fun closeBlankPopup(tab: Tab) {
        val back = tab.opener
        // 자기 콜백 안에서 WebView를 없애지 않게 한 박자 뒤
        binding.webContainer.post {
            if (isFinishing || tab !in tabs.tabs) return@post
            if (back != null && back in tabs.tabs && tabs.current === tab) tabs.select(back)
            tabs.close(tab)
            if (tabs.size == 0) tabs.newTab(Prefs.HOME_URL)
            refreshChromeNow()
        }
    }

    override fun onBlankPopupDone(tab: Tab) {
        if (tab.isBlankPopup) closeBlankPopup(tab)
    }

    override fun onPopupAdBlocked(tab: Tab) {
        Toast.makeText(this, R.string.popup_blocked, Toast.LENGTH_SHORT).show()
        closeBlankPopup(tab)
    }

    /** 사용자 입력 없이 열려던 새 창: 열지 않고 알린다. "열기"를 누르면 그 주소를 새 탭으로 연다. */
    override fun onPopupBlocked(tab: Tab, url: String) {
        if (isFinishing || tab !== tabs.current || !UrlUtils.isHttp(url)) return
        val page = tab.pageUrl.takeIf { UrlUtils.isHttp(it) } ?: "https://local.invalid/"
        if (prefs.adBlockEnabled && adblock.engine.blocks(url, page, "popup")) return
        val bar = com.google.android.material.snackbar.Snackbar.make(
            binding.root, getString(R.string.popup_blocked_from, UrlUtils.host(url).ifEmpty { url.take(60) }), 8000
        )
        val open = fun() {
            if (isFinishing || tab !in tabs.tabs) return
            val ok = checkedUrl(url, com.orbit.browser.util.UrlPolicy.Source.LINK) ?: return
            val t = tabs.newTab(ok, tab.incognito, select = true, parent = tab)
            t.opener = tab
            t.popupOpenerUrl = tab.pageUrl
            refreshChromeNow()
        }
        bar.setAction(R.string.popup_open) { open() }
        // "이 사이트 허용" (W31): 연 쪽 사이트를 허용 목록에 넣고 막힌 창을 연다. 시크릿 탭에서는 보이지 않는다(방문 흔적이 설정에 남는다).
        val site = com.orbit.browser.protect.ProtectHosts.normalize(UrlUtils.host(tab.pageUrl))
        val actionBtn = bar.view.findViewById<android.widget.Button>(com.google.android.material.R.id.snackbar_action)
        val row = actionBtn?.parent as? android.widget.LinearLayout
        if (site != null && !tab.incognito && row != null) {
            val allow = com.google.android.material.button.MaterialButton(
                actionBtn.context, null, com.google.android.material.R.attr.snackbarButtonStyle
            ).apply {
                setText(R.string.popup_allow_site)
                setTextColor(actionBtn.textColors)
                setOnClickListener {
                    prefs.popupAllow = (prefs.popupAllow + site).distinct()
                    bar.dismiss()
                    toast(getString(R.string.popup_allowed_site, site))
                    open()
                }
            }
            row.addView(allow, row.indexOfChild(actionBtn))
        }
        bar.show()
    }

    override fun popupAllowedFor(tab: Tab): Boolean = prefs.popupAllowedOn(tab.pageUrl)

    /** HTTPS 우선 경고 화면의 "뒤로": 돌아갈 기록이 없으면 평소의 뒤로 가기(탭 닫기·홈)와 같다. */
    override fun onHttpsFirstBack(tab: Tab) {
        if (!isFinishing && tab === tabs.current) navigateBack()
    }

    private fun hideSystemBars() {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    }

    private fun showSystemBars() {
        WindowCompat.getInsetsController(window, window.decorView)
            .show(WindowInsetsCompat.Type.systemBars())
    }

    private fun toast(text: String) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
    }

    private companion object {
        /** İlk kare çizildikten sonra WebView sağlayıcısının önden yüklenmesi. */
        const val WARM_UP_DELAY_MS = 400L

        /** Bu süre içinde aynı sekmenin oluşturucusu yine ölürse otomatik yeniden yükleme yapılmaz. */
        const val RENDERER_RETRY_WINDOW_MS = 10_000L

        /** 맨 위 overscroll 뒤 이 시간 안에 당기면 새로고침으로 본다. */
        const val PULL_OVERSCROLL_WINDOW_MS = 400L

        /** Adres çubuğu önerileri için yazma duraksaması. */
        const val SUGGEST_DEBOUNCE_MS = 150L

        const val ID_NEW_TAB = 1
        const val ID_NEW_INCOGNITO = 2
        const val ID_BOOKMARK = 3
        const val ID_BOOKMARKS = 4
        const val ID_HISTORY = 5
        const val ID_FIND = 6
        const val ID_DESKTOP = 7
        const val ID_SHARE = 8
        const val ID_SETTINGS = 9
        const val ID_EXIT = 10
        const val ID_SHIELD = 12
        const val ID_ADD_HOME = 13
        const val ID_PRINT = 14
        const val ID_SWITCH_ROW = 15
    }
}
