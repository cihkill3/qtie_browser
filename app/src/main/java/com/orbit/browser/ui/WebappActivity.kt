package com.orbit.browser.ui

import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.widget.FrameLayout
import android.widget.Toast
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.orbit.browser.R
import com.orbit.browser.adblock.AdblockService
import com.orbit.browser.browser.CosmeticBridge
import com.orbit.browser.browser.download.Downloads
import com.orbit.browser.browser.OrbitChromeClient
import com.orbit.browser.browser.OrbitWebView
import com.orbit.browser.browser.OrbitWebViewClient
import com.orbit.browser.browser.Tab
import com.orbit.browser.browser.WebViewFactory
import com.orbit.browser.data.Prefs
import com.orbit.browser.util.UrlUtils

/**
 * «Sekme olarak uygulama» modu: masaüstü kısayolundan açılan, arayüzü olmayan
 * tam ekran WebView. Adres çubuğu, paneller ve durum çubuğu yok; sistem
 * çubukları yukarıdan kaydırmayla geçici görünür.
 */
class WebappActivity : ComponentActivity(), OrbitWebViewClient.Callbacks, OrbitChromeClient.Host {

    private lateinit var web: OrbitWebView
    private lateinit var fullscreenContainer: FrameLayout
    private lateinit var adblock: AdblockService
    private var adblockEnabled = false
    private var customView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null
    private lateinit var prefs: Prefs
    private lateinit var tab: Tab
    private lateinit var rootView: FrameLayout

    // 탭 화면과 같은 경로를 쓴다 (W20-8): 파일 올리기, 외부 앱 링크, 다운로드(확인창·blob·POST·일회용 주소)
    private val filePick = FilePick(this)
    private val external by lazy { ExternalLinks(this) { if (::web.isInitialized && !rendererGone) web.loadUrl(it) } }
    private val downloadFlow by lazy {
        DownloadFlow(this, object : DownloadFlow.Host {
            override val noticeRoot: View get() = rootView
            override fun openDownloads() {
                startActivity(Intent(this@WebappActivity, com.orbit.browser.ui.downloads.DownloadsActivity::class.java))
            }
        })
    }

    /** 영상 스와이프 탐색·재생 속도 표시. 탭 화면과 같은 것을 쓴다 (W20-6). */
    private val seekOverlay by lazy { VideoSeekOverlay(this) }
    /** 전체화면 영상 위의 회전 버튼 (W33). 탭 화면과 같다. */
    private val fsRotate by lazy { com.orbit.browser.media.FsRotateButton(this) { fullscreenContainer } }
    private var debugReceiver: android.content.BroadcastReceiver? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val target = intent.getStringExtra(EXTRA_URL)
            ?: intent.data?.toString()
        if (target.isNullOrBlank() || !UrlUtils.isHttp(target)) {
            finish()
            return
        }
        prefs = Prefs(this)
        adblock = AdblockService.get(this)
        adblockEnabled = prefs.adBlockEnabled
        adblock.start()

        val bridge = CosmeticBridge(adblock, prefs)
        web = WebViewFactory.create(this, prefs, bridge, false)
        bridge.attach(web)

        fullscreenContainer = FrameLayout(this).apply {
            visibility = View.GONE
            setBackgroundColor(android.graphics.Color.BLACK)
        }
        val root = FrameLayout(this).apply {
            addView(web, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            ))
            addView(fullscreenContainer, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            ))
        }
        setContentView(root)
        rootView = root

        // 다운로드 흐름·폼 값 묻기가 탭의 WebView를 찾는다
        tab = Tab(-1L, false).apply { pageUrl = target; webView = web }
        web.webViewClient = OrbitWebViewClient(this, tab, adblock, prefs, this)
        web.webChromeClient = OrbitChromeClient(tab, this)
        web.onUserTap = { com.orbit.browser.browser.SoundGate.onTap(tab.sound, web, prefs) }
        com.orbit.browser.media.RateKeep.attach(web, tab.rates) { tab.pageUrl }
        com.orbit.browser.media.PosKeep.attach(web, tab.pos, remember = false)
        web.setDownloadListener { url, ua, disposition, mime, size ->
            if (!isFinishing) downloadFlow.start(tab, url, ua, disposition, mime, size)
        }
        WebViewFactory.applyTheme(web, prefs)
        web.loadUrl(target)

        WindowCompat.setDecorFitsSystemWindows(window, false)
        hideSystemBars()
        registerDebug()
        com.orbit.browser.util.AppVisibility.addOnHidden(appHidden)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (customView != null) {
                    hideCustomView()
                } else if (web.canGoBack()) {
                    web.goBack()
                } else {
                    finish()
                }
            }
        })
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val target = intent.getStringExtra(EXTRA_URL)
            ?: intent.data?.toString()
        if (!target.isNullOrBlank() && UrlUtils.isHttp(target) && ::web.isInitialized) {
            // 영상 전체화면 중에 새 주소가 오면 전체화면을 닫고 연다 (W22)
            if (customView != null) hideCustomView()
            web.loadUrl(target)
        }
    }

    override fun onStop() {
        shown = false
        if (countedForeground) { countedForeground = false; com.orbit.browser.browser.WebWindows.foreground-- }
        if (::rootView.isInitialized) Downloads.store(this).removeListener(downloadFlow.listener)
        super.onStop()
    }

    private var countedForeground = false

    override fun onStart() {
        super.onStart()
        shown = true
        // 이 창이 떠 있는 동안 탭 화면이 프로세스 전체 타이머를 멈추지 않게 한다
        if (!countedForeground) { countedForeground = true; com.orbit.browser.browser.WebWindows.foreground++ }
        // 탐색·속도 표시는 앞에 있는 화면의 창에 그린다 (W20-6: 탭 화면 창에만 그려져 웹앱 창에서는 보이지 않았다)
        seekOverlay.attach()
        if (::rootView.isInitialized) Downloads.store(this).addListener(downloadFlow.listener)
    }

    override fun onResume() {
        super.onResume()
        if (rendererGone || !::web.isInitialized) return
        web.onResume()
        web.resumeTimers()
        // 설정에서 돌아왔을 수 있다: 영상 제스처 설정을 다시 맞춘다
        com.orbit.browser.media.VideoSeek.apply(web, prefs)
        if (customView != null) hideAllBars() else hideSystemBars()
    }

    override fun onPause() {
        // `pauseTimers` süreç geneli: ana tarayıcının sekmelerini de durdurur.
        // MainActivity ön plana dönünce `resumeTimers` ile geri alır.
        // 어디서든 재생 중이면 여기서는 두고 본다(탭 화면으로 넘어간 것일 수 있고, 타이머를 먼저 멈추면 소리를 멈추는 메시지가
        // 페이지에 닿지 않는다). 앱 전체가 가려진 것이면 AppVisibility가 소리를 멈춘 뒤 appHidden으로 쉬게 한다.
        // Play판에는 백그라운드 재생이 없다 (명세 5.8·5.11, D-24).
        if (!com.orbit.browser.media.MediaPlaybackTracker.anyPlaying) pausePage()
        super.onPause()
    }

    private fun pausePage() {
        if (::web.isInitialized && !rendererGone) {
            web.onPause()
            web.pauseTimers()
        }
    }

    /** onStart ~ onStop 사이. */
    private var shown = false

    /** 앱 전체가 가려져 소리를 멈춘 뒤 불린다: 재생 중이라 onPause에서 쉬게 하지 않은 페이지를 쉬게 한다. */
    private val appHidden = Runnable { if (!shown && !isFinishing && !isDestroyed) pausePage() }

    override fun onDestroy() {
        com.orbit.browser.util.AppVisibility.removeOnHidden(appHidden)
        // Ortak yol: ses gözcüsü kaydı ve JS köprüsü de görünümle birlikte bırakılır.
        if (::web.isInitialized) {
            if (rendererGone) WebViewFactory.destroyDead(web) else WebViewFactory.destroy(web)
        }
        // Tam ekrandayken kapanırsa sayfanın geri çağrısı da tamamlanır.
        customViewCallback?.onCustomViewHidden()
        customViewCallback = null
        customView = null
        seekOverlay.detach()
        if (::rootView.isInitialized) downloadFlow.close()
        com.orbit.browser.media.VideoOrientation.restore(this)
        debugReceiver?.let { try { unregisterReceiver(it) } catch (_: Throwable) { } }
        debugReceiver = null
        super.onDestroy()
    }

    companion object {
        const val EXTRA_URL = "url"
    }

    private fun hideSystemBars() {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        // Прячем только статусбар: со скрытой навигационной полосой SystemUI
        // «съедал» первый свайп с края, из-за чего жест «назад» не работал
        // с первого раза. Видимая навигация отдаёт жест сразу.
        controller.hide(WindowInsetsCompat.Type.statusBars())
    }

    /** 영상 전체화면: 시스템 바를 모두 숨긴다(탭 화면과 같게). */
    private fun hideAllBars() {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    }

    /** 검증용 (debug 빌드): --es wa state | load:<주소> | finish → logcat "OrbitDbg: wa …". */
    private fun registerDebug() {
        if (!com.orbit.browser.BuildConfig.DEBUG || debugReceiver != null) return
        val r = object : android.content.BroadcastReceiver() {
            override fun onReceive(c: android.content.Context, i: Intent) {
                val v = i.getStringExtra("wa") ?: return
                val out = try {
                    when {
                        v == "state" -> org.json.JSONObject()
                            .put("title", web.title.orEmpty()).put("url", web.url.orEmpty()).put("fullscreen", customView != null)
                            .put("requested", requestedOrientation)
                            .put("landscape", resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE)
                            .put("seekShown", seekOverlay.visible).put("seekText", seekOverlay.text).put("fsRotate", fsRotate.debug()).toString()
                        v.startsWith("load:") -> { web.loadUrl(v.substring(5)); "ok" }
                        v == "finish" -> { finish(); "ok" }
                        else -> "?"
                    }
                } catch (t: Throwable) { "error " + t.message }
                android.util.Log.i(DebugHook.TAG, "wa $out")
            }
        }
        androidx.core.content.ContextCompat.registerReceiver(
            this, r, android.content.IntentFilter(packageName + ".DEBUG"), androidx.core.content.ContextCompat.RECEIVER_EXPORTED
        )
        debugReceiver = r
    }

    private fun hideCustomView() {
        val view = customView ?: return
        fsRotate.detach()
        fullscreenContainer.removeView(view)
        fullscreenContainer.visibility = View.GONE
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.getInsetsController(window, window.decorView).show(WindowInsetsCompat.Type.navigationBars())
        hideSystemBars()
        // 전체화면에 들어가며 바꾼 화면 방향을 되돌린다 (명세 5.8)
        com.orbit.browser.media.VideoOrientation.restore(this)
        customView = null
        customViewCallback?.onCustomViewHidden()
        customViewCallback = null
    }

    // -------------------------------------------------- OrbitWebViewClient.Callbacks

    override fun onPageUrlChanged(tab: Tab, url: String) = Unit
    override fun onPageStarted(tab: Tab) = Unit
    override fun onPageFinished(tab: Tab) = Unit
    override fun onBlockedCountChanged(tab: Tab) = Unit
    override fun onExternalIntent(uri: Uri): Boolean = external.open(uri)

    override fun onExternalIntentWithoutGesture(tab: Tab, uri: Uri): Boolean {
        // 앞에 보이지 않으면 묻지도 열지도 않는다
        if (isFinishing || external.prompting || !lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) return true
        external.ask(tab.pageUrl, uri)
        return true
    }

    override val interceptsDownloads: Boolean get() = true

    override fun onHeldDownload(tab: Tab, held: com.orbit.browser.browser.download.HeldDownload) {
        if (isFinishing || isDestroyed) { held.cancel(); return }
        downloadFlow.start(tab, held.finalUrl, held.userAgent, null, held.mime, held.total, held)
    }

    override fun onFileNavigation(tab: Tab, url: String) {
        if (isFinishing) return
        downloadFlow.start(tab, url, null, null, null, -1)
    }

    /** Oluşturucu öldü; görünüm yalnızca yok edilebilir. */
    private var rendererGone = false

    override fun onRendererGone(tab: Tab, view: WebView) {
        if (rendererGone) return
        rendererGone = true
        // Pencere baştan kurulur: onCreate aynı adresi yeni bir WebView'de açar.
        recreate()
    }

    // -------------------------------------------------------- OrbitChromeClient.Host

    override fun onProgress(tab: Tab, progress: Int) = Unit
    override fun onTitle(tab: Tab, title: String) = Unit
    override fun onIcon(tab: Tab, icon: android.graphics.Bitmap?) = Unit

    override fun onNewWindow(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        if (adblockEnabled && adblock.engine.blocks(url, web.url.orEmpty(), "popup")) {
            Toast.makeText(this, R.string.popup_blocked, Toast.LENGTH_SHORT).show()
            return true
        }
        if (UrlUtils.isHttp(url)) {
            web.loadUrl(url)
            return true
        }
        return false
    }

    override fun onCreateNewTab(): Tab? = null
    override fun popupAllowedFor(tab: Tab): Boolean = prefs.popupAllowedOn(tab.pageUrl)
    override fun onNewTabReady(tab: Tab) = Unit
    override fun onCloseTab(tab: Tab) = Unit

    override fun onShowCustomView(view: View, callback: WebChromeClient.CustomViewCallback) {
        if (customView != null) {
            callback.onCustomViewHidden()
            return
        }
        customView = view
        customViewCallback = callback
        fullscreenContainer.addView(view)
        fullscreenContainer.visibility = View.VISIBLE
        fsRotate.attach()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        hideAllBars()
        // 영상 크기를 읽어 가로·세로를 정한다 (명세 5.8). 탭 화면과 같은 경로 (W20-6: 웹앱 창에서는 빠져 있었다)
        com.orbit.browser.media.VideoOrientation.decide(web, this) { customView != null }
    }

    override fun onHideCustomView() {
        hideCustomView()
    }

    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        // 전체화면 영상: 화면을 건드리면 회전 버튼을 잠깐 보인다 (W33)
        if (ev.actionMasked == android.view.MotionEvent.ACTION_DOWN && customView != null) fsRotate.poke()
        return super.dispatchTouchEvent(ev)
    }

    override fun onFileChooser(
        callback: ValueCallback<Array<Uri>>,
        params: WebChromeClient.FileChooserParams
    ): Boolean = filePick.show(callback, params)
}
