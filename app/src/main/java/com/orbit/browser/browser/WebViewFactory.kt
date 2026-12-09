package com.orbit.browser.browser

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.util.Log
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.webkit.WebSettingsCompat
import androidx.webkit.ScriptHandler
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.orbit.browser.BuildConfig
import com.orbit.browser.R
import com.orbit.browser.adblock.AdblockService
import com.orbit.browser.adblock.ScriptletBridge
import com.orbit.browser.data.Prefs
import com.orbit.browser.media.MediaPlaybackTracker

/**
 * WebView kurulumu — ayarların çoğu 1 GB RAM'li bir cihazda akıcı kalmak
 * için seçildi.
 */
/** 시크릿 탭의 저장소 분리를 보장할 수 없음 (WebView 다중 프로필 미지원 또는 연결 실패). */
class IncognitoUnavailableException : IllegalStateException("incognito profile isolation unavailable")

object WebViewFactory {

    /**
     * `WebViewFeature.isFeatureSupported` her çağrıda sağlayıcının özellik
     * listesini tarar. Sonuç süreç ömrü boyunca değişmediği için bir kez
     * hesaplanır; WebView kurulumu ve her gezinme (medya gözcüsü) bu
     * yoldan geçer.
     */
    object Features {
        val documentStartScript: Boolean by lazy {
            WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
        }
        val webMessageListener: Boolean by lazy {
            WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)
        }
        val algorithmicDarkening: Boolean by lazy {
            WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)
        }
        val forceDark: Boolean by lazy {
            WebViewFeature.isFeatureSupported(WebViewFeature.FORCE_DARK)
        }
        val safeBrowsing: Boolean by lazy {
            WebViewFeature.isFeatureSupported(WebViewFeature.SAFE_BROWSING_ENABLE)
        }
    }

    /** Belge başı performans betiği ve onu üreten kaynak metin; değişmediyse yeniden eklenmez. */
    private class PerfScript(val source: String, val handler: ScriptHandler)

    /** Masaüstü görünümü için kullanılan güncel Chrome istemci kimliği. */
    const val DESKTOP_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/152.0.0.0 Safari/537.36"

    private var cosmeticScript: String? = null

    @SuppressLint("SetJavaScriptEnabled", "AddJavascriptInterface")
    fun create(context: Context, prefs: Prefs, bridge: CosmeticBridge, incognito: Boolean): OrbitWebView {
        // 웹 다크 모드가 켜져 있으면 앱이 라이트 테마여도 WebView는 다크 문맥으로 만든다 (W4, 위 스타일 설명).
        val webContext = if (prefs.forceDarkWeb && !isNight(context)) WebDarkContext(context) else context
        val web = OrbitWebView(webContext)
        // Profil, WebView'e başka hiçbir şey yapılmadan önce bağlanmalı.
        val incognitoCookies = if (incognito) IncognitoProfiles.attach(web) else null
        val isolated = incognitoCookies != null
        // 시크릿인데 별도 프로필을 못 붙였으면 일반 프로필(쿠키·저장소 공유)로 계속하지 않는다 (FIX P1-3).
        if (incognito && !isolated) {
            try { web.destroy() } catch (_: Throwable) { }
            throw IncognitoUnavailableException()
        }
        web.layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        )
        web.isScrollbarFadingEnabled = true
        // Görünüm `about:blank` ile doğuyor; taban rengi de ona göre.
        applyBaseBackground(web, prefs, blank = true)
        // Yazılım katmanı zayıf GPU'larda kaydırmayı yavaşlatır; donanım açık kalır.
        web.overScrollMode = WebView.OVER_SCROLL_IF_CONTENT_SCROLLS

        val s = web.settings
        s.javaScriptEnabled = prefs.javaScriptEnabled
        s.domStorageEnabled = true
        s.loadsImagesAutomatically = !prefs.blockImages
        s.blockNetworkImage = prefs.blockImages
        s.useWideViewPort = true
        s.loadWithOverviewMode = true
        s.builtInZoomControls = true
        s.displayZoomControls = false
        s.setSupportZoom(true)
        s.setSupportMultipleWindows(true)
        // 새 창 허용은 OrbitChromeClient.onCreateWindow가 판정한다(PopupPolicy). 여기서 막으면 WebView가 조용히
        // 버려서 막힌 팝업을 사용자에게 알릴 수 없다 (W20-1).
        s.javaScriptCanOpenWindowsAutomatically = true
        s.mediaPlaybackRequiresUserGesture = true
        s.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        s.setGeolocationEnabled(false)
        s.saveFormData = false
        s.cacheMode = if (incognito) WebSettings.LOAD_NO_CACHE else WebSettings.LOAD_DEFAULT

        applyTheme(web, prefs)
        applySafeBrowsing(s, prefs)
        applyA11y(web, prefs)
        applyCosmeticRuntime(context, web, prefs)
        applyPerfRuntime(context, web, prefs)

        // iframe마다 자기 주소의 요소 숨김을 받는 프레임별 통로 (G1 후속).
        // 옛 통로(모든 프레임의 스크립트가 부를 수 있는 JavascriptInterface)는 그 통로를 못 넣었을 때만 넣는다 (W21 H-5).
        if (!bridge.install(web)) web.addJavascriptInterface(bridge, "OrbitCosmetic")
        // scriptlet 문서 시작 주입: 별도 무작위 이름 통로 (명세 10.2).
        ScriptletBridge.attach(web, prefs, AdblockService.get(context))
        // Arka planda süreci canlı tutan bildirim yalnızca gerçekten ses
        // çalınırken çıksın diye sayfanın oynatma durumu izlenir.
        MediaPlaybackTracker.attach(web)
        com.orbit.browser.media.VideoOrientation.attach(web)
        com.orbit.browser.media.VideoSeek.apply(web, prefs)
        SpaReload.apply(web, prefs)
        DataSaver.apply(web, prefs)
        // POST·blob 다운로드를 페이지 안에서 받아 넘기는 통로 (W20-1)
        com.orbit.browser.browser.download.PageDownloads.attach(web)
        // 링크·이미지 길게 누르기 메뉴 (W17-LPMENU)
        com.orbit.browser.ui.LongPressMenu.attach(web)

        (incognitoCookies ?: CookieManager.getInstance()).apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(web, !prefs.blockThirdPartyCookies)
        }

        if (BuildConfig.DEBUG || BuildConfig.WEB_DEBUG) WebView.setWebContentsDebuggingEnabled(true)
        return web
    }

    /**
     * 만들 때 정한 개인정보·이미지 설정을 살아 있는 WebView에 다시 적용한다 (FIX P2-7).
     * @return 페이지를 새로 불러와야 완전히 반영되는 값(JavaScript)이 바뀌었으면 true
     */
    fun applyLiveSettings(web: WebView, prefs: Prefs, incognito: Boolean): Boolean {
        val s = web.settings
        val jsChanged = s.javaScriptEnabled != prefs.javaScriptEnabled
        s.javaScriptEnabled = prefs.javaScriptEnabled
        s.loadsImagesAutomatically = !prefs.blockImages
        s.blockNetworkImage = prefs.blockImages
        applySafeBrowsing(s, prefs)
        val cm = if (incognito) IncognitoProfiles.sessionCookies() else CookieManager.getInstance()
        try { cm?.setAcceptThirdPartyCookies(web, !prefs.blockThirdPartyCookies) } catch (_: Throwable) { }
        return jsChanged
    }

    /**
     * WebView'in taban rengi: sayfa kendi arka planını boyamadığı her yerde
     * (gövdede `background` tanımlı değilse, resim yüklenene kadar, sayfa
     * sonundaki boşlukta) görünen renk.
     *
     * Eskiden koyu temada koşulsuz lacivert veriliyordu; sayfayı karartan
     * bir şey olmadığı için siteler kendi **siyah metnini** o lacivertin
     * üzerine çiziyor ve yazı okunmaz oluyordu (LinkedIn, forumlar…).
     * Bu yüzden koyu taban yalnızca iki durumda kullanılır:
     *
     * - [blank]: başlangıç ekranının taşıyıcısı olan `about:blank` — burada
     *   sayfa içeriği yok, beyaz flaşı önlemek gerekir;
     * - "Web sayfalarını koyu yap" açıkken — o zaman metin de karartılır.
     *
     * Diğer her durumda taban, tarayıcıların ortak davranışı olan beyazdır.
     */
    fun applyBaseBackground(web: WebView, prefs: Prefs, blank: Boolean) {
        val context = web.context
        val night = (context.resources.configuration.uiMode and
            android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        val color = when {
            blank -> androidx.core.content.ContextCompat.getColor(
                context,
                if (night) R.color.m3_surface_dark else R.color.m3_surface_light
            )
            // 어두운 바탕은 이 WebView가 실제로 페이지를 어둡게 바꿀 때만 쓴다 (W34). 라이트 문맥으로 만든 WebView는
            // 다크 변환이 걸리지 않아, 배경을 칠하지 않은 페이지의 검은 글씨가 어두운 바탕 위에 그려져 안 보였다.
            prefs.forceDarkWeb && isDarkContext(context) -> androidx.core.content.ContextCompat.getColor(
                context, R.color.m3_surface_dark
            )
            else -> android.graphics.Color.WHITE
        }
        web.setBackgroundColor(color)
    }

    /** 웹 다크 모드용 문맥: 앱이 라이트 테마여도 WebView가 다크로 판정하게 한다(isLightTheme = false). */
    private class WebDarkContext(base: Context) : android.view.ContextThemeWrapper(base, R.style.ThemeOverlay_Orbit_WebDark)

    /** 이 문맥으로 만든 WebView가 다크로 판정하는가. */
    private fun isDarkContext(context: Context): Boolean = context is WebDarkContext || isNight(context)

    /**
     * WebView를 만든 뒤에 웹 다크 모드 설정이 바뀌어, 만들 때의 문맥이 지금 설정과 어긋났는가 (W34).
     * WebView의 다크 판정(알고리즘 다크, prefers-color-scheme)은 만들 때의 테마 문맥을 따르고 뒤에 바꿀 수 없다:
     * 어긋난 WebView는 다시 만들어야 한다([TabManager.updateTheme]).
     */
    fun darkStale(web: WebView, prefs: Prefs, base: Context): Boolean =
        isDarkContext(web.context) != (prefs.forceDarkWeb || isNight(base))

    private fun isNight(context: Context): Boolean =
        (context.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES

    fun applyTheme(web: WebView, prefs: Prefs) {
        val forceDark = prefs.forceDarkWeb
        if (Features.algorithmicDarkening) {
            WebSettingsCompat.setAlgorithmicDarkeningAllowed(web.settings, forceDark)
        } else if (Features.forceDark) {
            @Suppress("DEPRECATION")
            WebSettingsCompat.setForceDark(
                web.settings,
                if (forceDark) WebSettingsCompat.FORCE_DARK_ON else WebSettingsCompat.FORCE_DARK_OFF
            )
        }
    }

    /**
     * Safe Browsing her gezinmeye bir denetim turu ekler; zayıf cihazlarda
     * bu, adres girildikten sonraki ilk baytın gecikmesinde hissedilir.
     * Varsayılan açık kalır, isteyen Ayarlar > Gizlilik'ten kapatabilir.
     */
    private fun applySafeBrowsing(s: WebSettings, prefs: Prefs) {
        if (Features.safeBrowsing) {
            WebSettingsCompat.setSafeBrowsingEnabled(s, prefs.safeBrowsing)
        }
    }

    /** 접근성 (W4-A11Y): 글자 크기·최소 글꼴, 강제 확대 스크립트 등록/해제. 설정에서 돌아올 때도 부른다. */
    fun applyA11y(web: WebView, prefs: Prefs) {
        A11y.apply(web, prefs)
        if (!Features.documentStartScript) return
        val existing = web.getTag(R.id.orbit_zoom_script) as? ScriptHandler
        if (prefs.forceZoom == (existing != null)) return
        if (existing != null) {
            try { existing.remove() } catch (_: Throwable) { }
            web.setTag(R.id.orbit_zoom_script, null)
        } else {
            try {
                web.setTag(R.id.orbit_zoom_script, WebViewCompat.addDocumentStartJavaScript(web, A11y.forceZoomScript(), setOf("*")))
            } catch (t: Throwable) {
                Log.w(TAG, "강제 확대 스크립트를 넣지 못함: ${t.message}")
            }
        }
    }

    /**
     * Kozmetik çalışma zamanını sayfa betiklerinden *önce* çalıştırır.
     *
     * Betik 16 KB ve `"*"` kalıbıyla kayıtlı olduğu için **her belgede, her
     * iframe dahil** ayrıştırılıp çalıştırılıyordu — kozmetik filtreleme
     * kapalıyken bile. Kapalıyken hiçbir işe yaramayan bu maliyet artık
     * ödenmiyor; ayar değişince [applyCosmeticRuntime] yeniden çağrılarak
     * betik canlı görünüme eklenir ya da kaldırılır.
     */
    fun applyCosmeticRuntime(context: Context, web: WebView, prefs: Prefs) {
        if (!Features.documentStartScript) return
        val wanted = prefs.adBlockEnabled && prefs.cosmeticFiltering
        val existing = web.getTag(R.id.orbit_cosmetic_script) as? ScriptHandler

        if (!wanted) {
            if (existing != null) {
                try {
                    existing.remove()
                } catch (t: Throwable) {
                    Log.w(TAG, "Belge başı betiği kaldırılamadı: ${t.message}")
                }
                web.setTag(R.id.orbit_cosmetic_script, null)
            }
            return
        }
        if (existing != null) return

        val script = loadScript(context) ?: return
        try {
            val handler = WebViewCompat.addDocumentStartJavaScript(web, script, setOf("*"))
            web.setTag(R.id.orbit_cosmetic_script, handler)
        } catch (t: Throwable) {
            Log.w(TAG, "Belge başı betiği eklenemedi: ${t.message}")
        }
    }

    /**
     * Приоритет WebView-рендерера (API 29+): активное окно реже вытесняется
     * системой на слабых устройствах.
     */
    private fun applyRendererPriority(web: WebView, prefs: Prefs) {
        if (!prefs.optimizations) return
        if (Build.VERSION.SDK_INT >= 29) {
            try {
                web.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false)
            } catch (_: Throwable) {
            }
        }
    }

    /**
     * Оптимизация производительности, применяемая к новым документам через
     * document-start-скрипт: базовый пакет (lazy-картинки + async-декод) и
     * турбо-пакет (content-visibility, отключение анимаций, GPU-облегчение).
     * Турбо-части пропускаются на хостах из исключений.
     */
    fun applyPerfRuntime(context: Context, web: WebView, prefs: Prefs) {
        applyRendererPriority(web, prefs)
        if (!Features.documentStartScript) return
        val wanted = prefs.optimizations || prefs.gpuEase ||
            (prefs.turboPack && (prefs.turboContentVis || prefs.turboNoAnim || prefs.turboLibCache)) ||
            prefs.siteOverrides.isNotEmpty()
        val existing = web.getTag(R.id.orbit_perf_script) as? PerfScript

        if (!wanted) {
            if (existing != null) {
                try {
                    existing.handler.remove()
                } catch (t: Throwable) {
                    Log.w(TAG, "Бетік оптимизации не удалось снять: ${t.message}")
                }
                web.setTag(R.id.orbit_perf_script, null)
            }
            return
        }

        // Ayarlardan her dönüşte (onResume) çağrılır. Betik metni aynı
        // kaldıysa oluşturucuya gidip betiği söküp yeniden kaydetmek boşa
        // IPC demek; yalnızca içerik değiştiğinde yenilenir.
        val script = buildPerfScript(prefs)
        if (existing != null && existing.source == script) return
        try {
            existing?.handler?.remove()
        } catch (_: Throwable) {
        }
        web.setTag(R.id.orbit_perf_script, null)

        if (script.isEmpty()) return
        try {
            val handler = WebViewCompat.addDocumentStartJavaScript(web, script, setOf("*"))
            web.setTag(R.id.orbit_perf_script, PerfScript(script, handler))
        } catch (t: Throwable) {
            Log.w(TAG, "Бетік оптимизации не удалось добавить: ${t.message}")
        }
        if (BuildConfig.DEBUG) {
            Log.i(
                TAG,
                "perf: глобально{base=${prefs.optimizations},cv=${prefs.turboPack && prefs.turboContentVis}," +
                    "anim=${prefs.turboPack && prefs.turboNoAnim},gpu=${prefs.gpuEase}," +
                    "lib=${prefs.turboPack && prefs.turboLibCache}} профили=${prefs.siteOverrides}"
            )
        }
    }

    private fun buildPerfScript(prefs: Prefs): String {
        val sb = StringBuilder()
        sb.append("(function(){")
        sb.append("var G={base:").append(prefs.optimizations)
            .append(",cv:").append(prefs.turboPack && prefs.turboContentVis)
            .append(",anim:").append(prefs.turboPack && prefs.turboNoAnim)
            .append(",gpu:").append(prefs.gpuEase)
            .append(",lib:").append(prefs.turboPack && prefs.turboLibCache).append("};")
        sb.append("var O=[")
        prefs.siteOverrides.forEach { (h, f) ->
            sb.append("{h:\"").append(h).append("\",f:{")
            sb.append(f.map { (k, b) -> "\"$k\":" + b }.joinToString(","))
            sb.append("}},")
        }
        sb.append("];")
        sb.append("var hn=location.hostname;var ov=null;")
        sb.append("for(var i=0;i<O.length;i++){if(O[i].h===hn){ov=O[i].f;break;}}")
        sb.append("function get(k){return ov&&(k in ov)?ov[k]:G[k];}")
        sb.append("if(get('base')){")
        sb.append(LAZY_SCRIPT)
        sb.append(VIEWPORT_SCRIPT)
        sb.append("}")
        sb.append("if(get('cv')){")
        sb.append(CONTENT_VIS_SCRIPT)
        sb.append("}")
        sb.append("if(get('anim')){")
        sb.append(NO_ANIM_SCRIPT)
        sb.append("}")
        sb.append("if(get('gpu')){")
        sb.append(GPU_SCRIPT)
        sb.append("}")
        sb.append("})();")
        return sb.toString()
    }

    fun loadScript(context: Context): String? {
        cosmeticScript?.let { return it }
        return try {
            context.assets.open(SCRIPT_ASSET).bufferedReader().use { it.readText() }
                .replace("__ORBIT_CHANNEL__", CosmeticBridge.CHANNEL)
                .also { cosmeticScript = it }
        } catch (t: Throwable) {
            Log.e(TAG, "Kozmetik betik okunamadı", t)
            null
        }
    }

    /** Yeniden yükleme yapmadan masaüstü/mobil kimliğini uygular. */
    fun applyDesktopMode(web: WebView, desktop: Boolean) {
        val s = web.settings
        s.userAgentString = if (desktop) DESKTOP_UA else null
        s.useWideViewPort = true
        s.loadWithOverviewMode = true
    }

    fun setDesktopMode(web: WebView, desktop: Boolean) {
        applyDesktopMode(web, desktop)
        web.reload()
    }

    /**
     * Sekme arka plana alınırken çağrılır; render belleğini serbest bırakır.
     *
     * Eskiden burada `about:blank` yükleniyordu. Bu, hemen ardından
     * yok edilecek bir görünümde tam bir gezinme başlatmak demek — sekme
     * değiştirmede boşa giden onlarca milisaniye. `destroy()` zaten sesi
     * durdurup oluşturucuyu kapatıyor.
     */
    /**
     * Oluşturucusu ölmüş görünümü bırakır. Belgeye göre böyle bir WebView'de
     * hiyerarşiden çıkarma ve `destroy` dışında hiçbir şey çağrılmamalı.
     */
    fun destroyDead(web: WebView) {
        MediaPlaybackTracker.detach(web)
        (web.parent as? ViewGroup)?.removeView(web)
        web.destroy()
    }

    fun destroy(web: WebView) {
        web.stopLoading()
        web.onPause()
        web.removeJavascriptInterface("OrbitCosmetic")
        try { WebViewCompat.removeWebMessageListener(web, CosmeticBridge.CHANNEL) } catch (_: Throwable) { }
        ScriptletBridge.detach(web)
        com.orbit.browser.browser.download.PageDownloads.detach(web)
        MediaPlaybackTracker.detach(web)
        (web.parent as? ViewGroup)?.removeView(web)
        web.destroy()
    }

    private const val SCRIPT_ASSET = "orbit_cosmetic.js"
    private const val TAG = "WebViewFactory"

    /** Базовый пакет: lazy-загрузка картинок + async-декод (и на новые узлы). */
    private const val LAZY_SCRIPT = """
        (function () {
          function scan(root) {
            var imgs = (root.getElementsByTagName ? root.getElementsByTagName('img') : []);
            for (var i = 0; i < imgs.length; i++) {
              var img = imgs[i];
              if (!img.getAttribute('loading')) { img.loading = 'lazy'; }
              img.decoding = 'async';
            }
          }
          scan(document);
          new MutationObserver(function (ms) {
            for (var m = 0; m < ms.length; m++) {
              for (var n = 0; n < ms[m].addedNodes.length; n++) {
                if (ms[m].addedNodes[n].nodeType === 1) { scan(ms[m].addedNodes[n]); }
              }
            }
          }).observe(document.documentElement, { childList: true, subtree: true });
        })();
    """

    /** Турбо: рендерить только видимую область (content-visibility). */
    private const val CONTENT_VIS_SCRIPT = """
        (function () {
          if (CSS.supports('content-visibility', 'auto')) {
            var s = document.createElement('style');
            s.textContent = 'main,article,section,[class*="feed"],[class*="timeline"]{content-visibility:auto;contain-intrinsic-size:auto 800px;}';
            document.documentElement.appendChild(s);
          }
        })();
    """

    /**
     * Базовый пакет: сторожевик viewport — если SPA удалил/не отдал
     * viewport-meta (сайт начинает рендериться в широком desktop-вьюпорте),
     * возвращаем его. Существующий meta не трогаем.
     */
    private const val VIEWPORT_SCRIPT = """
        (function () {
          var ensure = function () {
            if (!document.head) return;
            if (document.querySelector('meta[name=viewport]')) return;
            var m = document.createElement('meta');
            m.setAttribute('name', 'viewport');
            m.setAttribute('content', 'width=device-width,initial-scale=1');
            document.head.appendChild(m);
          };
          var watch = function () {
            ensure();
            if (!document.head) return;
            new MutationObserver(function () {
              if (!document.querySelector('meta[name=viewport]')) { ensure(); }
            }).observe(document.head, { childList: true, subtree: true });
          };
          // 문서 시작에는 head가 아직 없다: 그때 appendChild 하면 오류(모든 페이지 콘솔). 준비된 뒤에 본다.
          if (document.head) { watch(); }
          else { document.addEventListener('DOMContentLoaded', watch, { once: true }); }
        })();
    """

    /** Турбо: отключить CSS-анимации и переходы. */
    private const val NO_ANIM_SCRIPT = """
        (function () {
          var s = document.createElement('style');
          s.textContent = '*,*::before,*::after{animation-duration:0.01ms!important;animation-iteration-count:1!important;transition-duration:0.01ms!important;}';
          document.documentElement.appendChild(s);
        })();
    """

    /** Турбо: GPU-облегчение — тени/blur/fixed-фоны выключены (дешевле скролл). */
    private const val GPU_SCRIPT = """
        (function () {
          var s = document.createElement('style');
          s.textContent = '*,*::before,*::after{box-shadow:none!important;filter:none!important;backdrop-filter:none!important;}*{background-attachment:scroll!important;}';
          document.documentElement.appendChild(s);
        })();
    """
}
