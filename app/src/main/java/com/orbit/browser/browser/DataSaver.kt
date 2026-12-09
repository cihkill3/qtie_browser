package com.orbit.browser.browser

import android.util.Log
import android.webkit.WebView
import androidx.webkit.ScriptHandler
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.orbit.browser.data.Prefs
import java.util.WeakHashMap

/**
 * 데이터 절약 (명세 5.22, W30). 고급 설정의 옵션 다섯 개, 모두 기본 끔. 특정 사이트 전용 코드는 없다.
 * W34: "모바일 데이터에서만 적용"(기본 켬)이 켜져 있으면 요금이 없는 연결(Wi-Fi 등)에서는 다섯 옵션이 꺼진 것처럼 동작한다.
 * W37: 이름은 "모바일 데이터·핫스팟에서만 적용". 판단은 전송 종류(셀룰러)가 아니라 종량제 여부(NOT_METERED 없음)라서
 *   Android가 종량제로 표시하는 휴대폰 핫스팟·사용자가 종량제로 지정한 Wi-Fi도 적용된다.
 *
 * WebView는 사이트의 화질이나 요청 헤더를 앱이 직접 정하게 해 주지 않는다. 그래서 할 수 있는 만큼만 한다:
 * - 자동 재생 막기: 사용자가 누르기 전의 재생(play() 호출, autoplay 속성)을 문서 안에서 되돌린다.
 *   한 번 사용자가 재생한 영상 요소는 그 뒤로 막지 않는다(같은 플레이어의 연속 재생은 그대로 된다).
 * - 화질 낮추기: 사이트가 읽는 연결 정보(navigator.connection)를 "느린 연결 + 데이터 절약"으로 보여 준다.
 *   그 값을 보고 화질을 고르는 사이트만 낮아진다. 화질을 직접 정하지는 못한다.
 * - 이미지 늦게 불러오기: loading 속성이 없는 img에 lazy를 붙인다. 스크립트가 나중에 넣는 이미지(피드·더 보기)에 듣고,
 *   문서에 처음부터 적힌 이미지는 WebView가 먼저 받기 시작해서 줄지 않는다(W30 측정: 나중에 넣은 30개 중 30개 미룸,
 *   처음부터 있던 20개는 20개 다 받음). "최적화"의 같은 기능은 묶음째 넣은 이미지에만 듣는다(같은 측정에서 10개).
 * - 미리 불러오기 끄기: link의 rel에서 prefetch·prerender를 뺀다(스크립트가 넣는 것은 넣기 전에, 문서에 적힌 것은
 *   들어온 직후에 — 드물게 그 사이에 요청이 먼저 나간다, AT 7회 중 1회). 영상·음성의 preload는 metadata로 낮춘다. link rel=preload는 그 페이지가 곧 쓰는 자원이라
 *   건드리지 않는다(막으면 페이지가 깨진다). 요청 단계에서 막지는 못한다: WebView는 shouldInterceptRequest에
 *   Purpose 헤더를 넘겨주지 않아 미리 불러오기 요청을 가려낼 수 없다(W30에서 확인).
 * - Save-Data: 앱이 직접 여는 요청(주소창·북마크·새 탭)에 헤더를 붙이고, 문서에는 navigator.connection.saveData = true 로 보인다.
 *   페이지 안 링크 이동과 하위 자원 요청의 헤더는 WebView가 바꾸게 해 주지 않는다.
 */
object DataSaver {
    private const val TAG = "OrbitDataSaver"

    data class Opts(
        val noAutoplay: Boolean = false,
        val lowQuality: Boolean = false,
        val lazyImages: Boolean = false,
        val noPrefetch: Boolean = false,
        val saveData: Boolean = false,
    ) {
        val any: Boolean get() = noAutoplay || lowQuality || lazyImages || noPrefetch || saveData
    }

    /** 지금 적용할 옵션. "모바일 데이터에서만 적용"(W34)이 켜져 있고 요금이 없는 연결이면 모두 끈 것과 같다. */
    fun opts(prefs: Prefs) =
        if (active(prefs)) Opts(prefs.dsNoAutoplay, prefs.dsLowQuality, prefs.dsLazyImages, prefs.dsNoPrefetch, prefs.dsSaveData) else Opts()

    // ---- 모바일 데이터에서만 적용 (W34) ----

    /** 지금 연결에 데이터 요금이 붙는가(모바일 데이터, 요금제 표시가 된 Wi-Fi). 모르면 true(절약하는 쪽). */
    @Volatile private var metered = true
    /** 시험용: 연결 상태를 이 값으로 본다. */
    @Volatile var debugMetered: Boolean? = null
        set(v) { field = v; main.post { reapply() } }
    private var watching = false
    private var lastPrefs: Prefs? = null
    private val known = java.util.Collections.newSetFromMap(WeakHashMap<WebView, Boolean>())
    // 단위 시험(JVM)에서는 Looper가 없다: 쓸 때 만든다
    private val main by lazy { android.os.Handler(android.os.Looper.getMainLooper()) }

    fun meteredNow(): Boolean = debugMetered ?: metered

    /** 데이터 절약 옵션을 지금 적용하는가. */
    fun active(prefs: Prefs): Boolean = !prefs.dsMobileOnly || meteredNow()

    /** 기본 연결이 바뀌는 것을 지켜본다(앱에서 한 번). 바뀌면 열려 있는 WebView에 다시 맞춘다: 다음 문서부터 반영된다. */
    private fun watch(context: android.content.Context) {
        if (watching) return
        watching = true
        val cm = context.applicationContext.getSystemService(android.net.ConnectivityManager::class.java) ?: return
        try {
            metered = cm.isActiveNetworkMetered
            cm.registerDefaultNetworkCallback(object : android.net.ConnectivityManager.NetworkCallback() {
                override fun onCapabilitiesChanged(network: android.net.Network, caps: android.net.NetworkCapabilities) =
                    update(!caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_NOT_METERED))
            })
        } catch (t: Throwable) {
            Log.w(TAG, "연결 상태를 읽지 못함: " + t.message)
        }
    }

    private fun update(m: Boolean) {
        if (m == metered) return
        metered = m
        main.post { reapply() }
    }

    private fun reapply() {
        val p = lastPrefs ?: return
        for (w in known.toList()) try { apply(w, p) } catch (_: Throwable) { }
    }

    private class Installed(val source: String, val handler: ScriptHandler)
    private val installed = WeakHashMap<WebView, Installed>()

    /** 새 WebView와 설정이 바뀐 뒤(onResume), 연결이 바뀐 뒤에 부른다. 다음 문서부터 반영된다. */
    fun apply(web: WebView, prefs: Prefs) {
        lastPrefs = prefs
        known.add(web)
        watch(web.context)
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) return
        val want = script(opts(prefs))
        val cur = installed[web]
        if (cur?.source == want) return
        try { cur?.handler?.remove() } catch (_: Throwable) {}
        installed.remove(web)
        if (want.isEmpty()) return
        try {
            installed[web] = Installed(want, WebViewCompat.addDocumentStartJavaScript(web, want, setOf("*")))
        } catch (t: Throwable) {
            Log.w(TAG, "스크립트를 붙이지 못함: " + t.message)
        }
    }

    /** 켠 옵션이 없으면 빈 문자열. */
    internal fun script(o: Opts): String {
        if (!o.any) return ""
        fun b(v: Boolean) = if (v) "1" else "0"
        return SCRIPT.replace("%A%", b(o.noAutoplay)).replace("%Q%", b(o.lowQuality)).replace("%L%", b(o.lazyImages))
            .replace("%P%", b(o.noPrefetch)).replace("%S%", b(o.saveData))
    }

    /** 앱이 직접 여는 요청(loadUrl)에 붙일 헤더. */
    fun headers(prefs: Prefs): Map<String, String> =
        if (prefs.dsSaveData && active(prefs)) mapOf("Save-Data" to "on") else emptyMap()

    private val SCRIPT = """
(function(){
  if (window.__qtDs) return;
  window.__qtDs = 1;
  var A = %A%, Q = %Q%, L = %L%, P = %P%, S = %S%;
  if (Q || S) {
    try {
      var c = navigator.connection, proto = c && Object.getPrototypeOf(c);
      var def = function(k, v){
        try { Object.defineProperty(proto, k, { get: function(){ return v; }, configurable: true }); } catch (e) {}
      };
      if (proto) {
        def('saveData', true);
        if (Q) { def('effectiveType', '3g'); def('downlink', 1.2); def('rtt', 400); }
      }
    } catch (e) {}
  }
  if (A) {
    var last = 0, ok = new WeakSet();
    var mark = function(e){ if (e.isTrusted) last = Date.now(); };
    ['pointerdown', 'pointerup', 'touchend', 'click', 'keydown'].forEach(function(t){ window.addEventListener(t, mark, true); });
    var active = function(){
      try { if (navigator.userActivation && navigator.userActivation.isActive) return true; } catch (e) {}
      return Date.now() - last < 5000;
    };
    var play = HTMLMediaElement.prototype.play;
    HTMLMediaElement.prototype.play = function(){
      if (ok.has(this) || active()) { ok.add(this); return play.apply(this, arguments); }
      return Promise.reject(new DOMException('autoplay is off (data saving)', 'NotAllowedError'));
    };
    document.addEventListener('play', function(e){
      var m = e.target;
      if (!(m instanceof HTMLMediaElement) || ok.has(m)) return;
      if (active()) { ok.add(m); return; }
      try { m.autoplay = false; m.pause(); } catch (x) {}
    }, true);
  }
  if (P) {
    var BAD = /^(prefetch|prerender)$/i;
    var clean = function(v){
      return String(v).split(/\s+/).filter(function(x){ return x && !BAD.test(x); }).join(' ');
    };
    try {
      var rd = Object.getOwnPropertyDescriptor(HTMLLinkElement.prototype, 'rel');
      if (rd && rd.set) {
        Object.defineProperty(HTMLLinkElement.prototype, 'rel', {
          get: rd.get, set: function(v){ rd.set.call(this, clean(v)); }, configurable: true, enumerable: rd.enumerable
        });
      }
      var sa = Element.prototype.setAttribute;
      Element.prototype.setAttribute = function(n, v){
        if (this instanceof HTMLLinkElement && String(n).toLowerCase() === 'rel') v = clean(v);
        return sa.call(this, n, v);
      };
    } catch (e) {}
  }
  if (L || P) {
    var SEL = [L ? 'img' : '', P ? 'video,audio,link' : ''].filter(Boolean).join(',');
    var fix = function(el){
      var t = el.tagName;
      if (t === 'IMG') {
        if (L && !el.getAttribute('loading')) el.setAttribute('loading', 'lazy');
      } else if (P && t === 'LINK') {
        var r = el.getAttribute('rel') || '';
        if (/prefetch|prerender/i.test(r)) { el.setAttribute('rel', r); if (!el.getAttribute('rel')) el.removeAttribute('href'); }
      } else if (P && (t === 'VIDEO' || t === 'AUDIO')) {
        var p = (el.getAttribute('preload') || 'auto').toLowerCase();
        if (p === 'auto' || p === '') el.setAttribute('preload', 'metadata');
      }
    };
    var scan = function(n){
      if (n.nodeType !== 1) return;
      fix(n);
      var q = n.querySelectorAll ? n.querySelectorAll(SEL) : [];
      for (var i = 0; i < q.length; i++) fix(q[i]);
    };
    try {
      new MutationObserver(function(ms){
        for (var i = 0; i < ms.length; i++) {
          var a = ms[i].addedNodes;
          for (var j = 0; j < a.length; j++) scan(a[j]);
        }
      }).observe(document, { childList: true, subtree: true });
    } catch (e) {}
  }
})();
""".trimIndent()
}
