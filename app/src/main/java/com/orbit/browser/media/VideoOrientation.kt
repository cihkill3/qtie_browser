package com.orbit.browser.media

import android.app.Activity
import android.content.pm.ActivityInfo
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.webkit.WebView
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.WebMessageCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import java.util.WeakHashMap

/**
 * 전체화면 진입 시 영상 크기를 읽어 화면 방향을 정한다 (명세 5.8).
 * 세로 영상 -> 세로, 가로 영상 -> 가로, 크기를 모르면 현재 방향 유지.
 *
 * 크기는 두 길로 안다 (W25-1):
 * 1. 프레임마다 넣는 문서 시작 스크립트가, 자기 문서에 전체화면 요소가 생기면 그 안의 영상 크기를 앱에 알린다.
 *    다른 사이트의 플레이어를 iframe으로 넣은 페이지에서는 맨 위 문서의 전체화면 요소가 iframe이라 맨 위 문서에서는
 *    영상을 볼 수 없다. 안쪽 프레임이 직접 알려야 한다. 열린 shadow DOM 안의 영상도 찾는다. 전체화면 중에 영상이
 *    바뀌어 크기가 달라지면 다시 알린다. 페이지가 screen.orientation.lock()으로 방향을 청하면 그것을 먼저 따른다
 *    (WebView는 이 API를 받아 주지 않아, 방향 고정에 기대는 플레이어는 돌아가지 않았다).
 * 2. 맨 위 문서를 직접 물어본다(예전 방식, 스크립트를 넣을 수 없는 옛 WebView에서도 된다).
 */
object VideoOrientation {

    private const val TAG = "VideoOrientation"
    const val MAX_RETRIES = 6
    const val RETRY_DELAY_MS = 250L
    private const val JS_OBJECT = "OrbitVo"

    /** 전체화면에 들어가기 직전에 온 알림도 쓴다(순서가 바뀌어 올 수 있다). */
    private const val FRESH_MS = 3000L

    /** 전체화면 중인 영상(없으면 재생 중인 첫 영상)의 "가로x세로". 못 찾으면 빈 문자열. */
    private const val VIDEO_SIZE_JS =
        "(function(){try{var e=document.fullscreenElement||document.webkitFullscreenElement;" +
            "var v=e?(e.tagName==='VIDEO'?e:e.querySelector('video')):null;" +
            "if(!v){var a=document.querySelectorAll('video');for(var i=0;i<a.length;i++){if(!a[i].paused){v=a[i];break;}}}" +
            "return v&&v.videoWidth?v.videoWidth+'x'+v.videoHeight:'';}catch(e){return '';}})()"

    private val main by lazy { Handler(Looper.getMainLooper()) }

    /** 전체화면 진입 직전의 방향. null이면 저장된 것이 없다. */
    private var savedOrientation: Int? = null

    /** 프레임이 알려 준 것: 고정할 방향과 받은 시각. */
    private class Hint(val orientation: Int, val at: Long, val fromLock: Boolean)
    private val hints = WeakHashMap<WebView, Hint>()
    private val attached = WeakHashMap<WebView, Boolean>()

    /** 지금 전체화면인 화면. 프레임의 알림이 오면 바로 방향을 건다. */
    private class Session(val web: WebView, val activity: Activity, val isFullscreen: () -> Boolean)
    private var session: Session? = null

    /** evaluateJavascript 결과("\"1920x1080\"" 형태)를 (너비, 높이)로. 읽을 수 없으면 null. */
    fun parseSize(raw: String?): Pair<Int, Int>? {
        val s = raw?.replace("\"", "")?.trim().orEmpty()
        val x = s.indexOf('x')
        if (x <= 0) return null
        val w = s.substring(0, x).trim().toIntOrNull() ?: return null
        val h = s.substring(x + 1).trim().toIntOrNull() ?: return null
        return if (w > 0 && h > 0) w to h else null
    }

    /** 영상 크기로 고정할 방향을 정한다. 크기를 모르면 null(현재 방향 유지). */
    fun orientationFor(size: Pair<Int, Int>?): Int? = when {
        size == null -> null
        size.first >= size.second -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        else -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
    }

    /**
     * screen.orientation.lock()의 값 → 고정할 방향. 모르는 값이면 null. "any"·"natural"은 영상 크기 판단에 맡긴다(null).
     */
    fun orientationForLock(type: String?): Int? = when (type?.trim()?.lowercase()) {
        "landscape" -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        "landscape-primary" -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        "landscape-secondary" -> ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE
        "portrait" -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        "portrait-primary" -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        "portrait-secondary" -> ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT
        else -> null
    }

    /** 프레임이 보낸 말: "s:<가로>x<세로>"(영상 크기) 또는 "l:<방향>"(페이지의 방향 고정 요청). 방향과 고정 요청 여부. */
    internal fun parseMessage(raw: String?): Pair<Int, Boolean>? {
        val s = raw ?: return null
        return when {
            s.startsWith("s:") -> orientationFor(parseSize(s.substring(2)))?.let { it to false }
            s.startsWith("l:") -> orientationForLock(s.substring(2))?.let { it to true }
            else -> null
        }
    }

    /** 새 WebView에 한 번 부른다. 다음 문서부터 프레임이 전체화면 영상의 크기를 알린다. */
    fun attach(web: WebView) {
        if (attached[web] == true) return
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT) ||
            !WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) return
        try {
            WebViewCompat.addWebMessageListener(web, JS_OBJECT, setOf("*"), object : WebViewCompat.WebMessageListener {
                override fun onPostMessage(view: WebView, message: WebMessageCompat, sourceOrigin: Uri, isMainFrame: Boolean, replyProxy: JavaScriptReplyProxy) {
                    val m = parseMessage(message.data)
                    if (com.orbit.browser.BuildConfig.DEBUG) Log.d(TAG, "frame " + message.data + " main=" + isMainFrame + " from " + sourceOrigin)
                    if (m == null) return
                    view.post { onHint(view, m.first, m.second) }
                }
            })
            WebViewCompat.addDocumentStartJavaScript(web, SCRIPT, setOf("*"))
            attached[web] = true
        } catch (t: Throwable) {
            Log.w(TAG, "attach failed: undefined")
        }
    }

    private fun onHint(web: WebView, orientation: Int, fromLock: Boolean) {
        val prev = hints[web]
        // 페이지가 직접 청한 방향이 영상 크기보다 먼저다: 같은 전체화면 동안에는 크기 알림이 덮지 않는다
        if (prev != null && prev.fromLock && !fromLock && SystemClock.uptimeMillis() - prev.at < FRESH_MS * 20 && session?.web === web) return
        hints[web] = Hint(orientation, SystemClock.uptimeMillis(), fromLock)
        val s = session ?: return
        if (s.web === web) apply(s, orientation)
    }

    private fun apply(s: Session, orientation: Int) {
        if (s.activity.isFinishing || !s.isFullscreen()) return
        try {
            if (s.activity.requestedOrientation != orientation) s.activity.requestedOrientation = orientation
        } catch (t: Throwable) {
            Log.w(TAG, "orientation failed: undefined")
        }
    }

    /**
     * 전체화면 진입 시 호출. 이전 방향을 저장하고, 크기를 읽어 방향을 건다(재시도 6회, 250ms).
     * 끝내 모르면 아무것도 바꾸지 않는다.
     * @param isFullscreen 그 사이 전체화면을 빠져나왔으면 false를 돌려줘 방향을 건드리지 않게 한다.
     */
    fun decide(web: WebView, activity: Activity, isFullscreen: () -> Boolean = { true }) {
        if (savedOrientation == null) savedOrientation = activity.requestedOrientation
        val s = Session(web, activity, isFullscreen)
        session = s
        // 프레임의 알림이 먼저 와 있었으면 그것을 쓴다
        val h = hints[web]
        if (h != null && SystemClock.uptimeMillis() - h.at < FRESH_MS) apply(s, h.orientation) else hints.remove(web)
        attempt(s, 0)
    }

    private fun attempt(s: Session, n: Int) {
        if (session !== s || s.activity.isFinishing || !s.isFullscreen()) return
        try {
            s.web.evaluateJavascript(VIDEO_SIZE_JS) { raw ->
                if (session !== s) return@evaluateJavascript
                // 프레임이 이미 알려 왔으면(iframe 안 영상 포함) 그쪽이 맞다
                if (hints[s.web] != null) return@evaluateJavascript
                val size = parseSize(raw)
                if (size == null) {
                    if (n < MAX_RETRIES) main.postDelayed({ attempt(s, n + 1) }, RETRY_DELAY_MS)
                    return@evaluateJavascript
                }
                val o = orientationFor(size) ?: return@evaluateJavascript
                apply(s, o)
            }
        } catch (t: Throwable) {
            Log.w(TAG, "size query failed: undefined")
        }
    }

    /** 전체화면 종료·뒤로가기·영상 종료 시 호출. 저장된 방향으로 되돌린다. */
    fun restore(activity: Activity) {
        // 크기를 다시 물으려고 걸어 둔 재시도는 버린다 (W21 M-9)
        main.removeCallbacksAndMessages(null)
        session?.let { if (it.activity === activity) { hints.remove(it.web); session = null } }
        val prev = savedOrientation ?: return
        savedOrientation = null
        try {
            activity.requestedOrientation = prev
        } catch (t: Throwable) {
            Log.w(TAG, "restore failed: undefined")
        }
    }

    /**
     * 프레임마다 도는 스크립트. 자기 문서에 전체화면 요소가 있고 그것이 프레임이 아니면(프레임이면 그 안쪽 문서가 알린다)
     * 그 안의 영상 크기를 알린다. 영상이 아직 크기를 모르면 알게 될 때까지 기다린다.
     */
    internal val SCRIPT = """
(function(){
  if (window.__orbitVo) return; window.__orbitVo = 1;
  function post(m){ try { $JS_OBJECT.postMessage(m); } catch (e) {} }
  function fsEl(){ return document.fullscreenElement || document.webkitFullscreenElement || null; }
  function deep(root, depth){
    var v = root.querySelector ? root.querySelector('video') : null;
    if (v || depth > 4) return v;
    // 전체화면 요소 자신이 shadow DOM을 가진 경우(웹 컴포넌트 플레이어)
    if (root.shadowRoot) { v = deep(root.shadowRoot, depth + 1); if (v) return v; }
    var all = root.querySelectorAll ? root.querySelectorAll('*') : [];
    for (var i = 0; i < all.length && i < 4000; i++) {
      var sr = all[i].shadowRoot;
      if (sr) { var r = deep(sr, depth + 1); if (r) return r; }
    }
    return null;
  }
  var timer = 0, tries = 0, sent = '', watched = null;
  function report(){
    var e = fsEl();
    if (!e) return;
    var tag = e.tagName;
    if (tag === 'IFRAME' || tag === 'FRAME') return;
    var v = tag === 'VIDEO' ? e : deep(e, 0);
    if (!v) {
      var a = document.querySelectorAll('video');
      for (var i = 0; i < a.length; i++) { if (!a[i].paused && a[i].videoWidth) { v = a[i]; break; } }
    }
    if (v && v !== watched) {
      watched = v;
      ['loadedmetadata', 'resize', 'playing'].forEach(function(n){ v.addEventListener(n, function(){ if (fsEl()) report(); }); });
    }
    if (v && v.videoWidth > 0 && v.videoHeight > 0) {
      var m = v.videoWidth + 'x' + v.videoHeight;
      if (m !== sent) { sent = m; post('s:' + m); }
      return;
    }
    if (tries++ < 24) { clearTimeout(timer); timer = setTimeout(report, 250); }
  }
  function changed(){ tries = 0; sent = ''; clearTimeout(timer); if (fsEl()) report(); }
  document.addEventListener('fullscreenchange', changed, true);
  document.addEventListener('webkitfullscreenchange', changed, true);
  // 페이지의 방향 고정 요청: WebView가 받아 주지 않으므로 앱에 전하고 받아들인 것으로 답한다(전체화면일 때만 쓰인다)
  try {
    var so = screen.orientation;
    if (so && so.lock) {
      var proto = Object.getPrototypeOf(so);
      var own = Object.prototype.hasOwnProperty.call(so, 'lock') ? so : proto;
      own.lock = function(type){ post('l:' + String(type)); return Promise.resolve(); };
    }
  } catch (e) {}
})();
""".trimIndent()
}
