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
 * 세로 영상 -> 세로, 가로 영상 -> 가로, 정사각형이거나 크기를 모르면 현재 방향 유지.
 *
 * 먼저 따르는 순서 (W33): ① 사용자가 회전 버튼으로 고른 방향(그 전체화면 동안) ② 영상 크기 ③ 크기를 모를 때만 페이지의
 * screen.orientation.lock() 요청. 전에는 ③이 ②보다 먼저여서, 영상 모양과 상관없이 landscape를 청하는 플레이어에서
 * 세로 영상도 가로로 열렸다.
 *
 * 크기는 두 길로 안다 (W25-1):
 * 1. 프레임마다 넣는 문서 시작 스크립트가, 자기 문서에 전체화면 요소가 생기면 그 안의 영상 크기를 앱에 알린다.
 *    다른 사이트의 플레이어를 iframe으로 넣은 페이지에서는 맨 위 문서의 전체화면 요소가 iframe이라 맨 위 문서에서는
 *    영상을 볼 수 없다. 안쪽 프레임이 직접 알려야 한다. 열린 shadow DOM 안의 영상도 찾는다. 전체화면 중에 영상이
 *    바뀌어 크기가 달라지면 다시 알린다. 페이지의 screen.orientation.lock() 요청도 이 길로 온다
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

    /** 페이지의 방향 고정 요청은 이만큼 기다렸다가 따른다: 그 사이 영상 크기를 알게 되면 크기가 먼저다 (W33). */
    const val LOCK_WAIT_MS = 700L

    /** 전체화면 중인 영상(없으면 재생 중인 첫 영상)의 "가로x세로". 못 찾으면 빈 문자열. */
    private const val VIDEO_SIZE_JS =
        "(function(){try{var e=document.fullscreenElement||document.webkitFullscreenElement;" +
            "var v=e?(e.tagName==='VIDEO'?e:e.querySelector('video')):null;" +
            "if(!v){var a=document.querySelectorAll('video');for(var i=0;i<a.length;i++){if(!a[i].paused){v=a[i];break;}}}" +
            "return v&&v.videoWidth?v.videoWidth+'x'+v.videoHeight:'';}catch(e){return '';}})()"

    private val main by lazy { Handler(Looper.getMainLooper()) }

    /** 전체화면 진입 직전의 방향. null이면 저장된 것이 없다. */
    private var savedOrientation: Int? = null

    /** 프레임이 알려 준 것: 영상 크기로 본 방향(정사각형이면 null)과 페이지가 청한 방향, 받은 시각. */
    private class Hints {
        var sizeKnown = false
        var size: Int? = null
        var sizeAt = 0L
        var lock: Int? = null
        var lockAt = 0L
    }
    private val hints = WeakHashMap<WebView, Hints>()
    private val attached = WeakHashMap<WebView, Boolean>()

    /** 지금 전체화면인 화면. 프레임의 알림이 오면 바로 방향을 건다. */
    private class Session(val web: WebView, val activity: Activity, val isFullscreen: () -> Boolean, val startedAt: Long) {
        /** 회전 버튼으로 고른 방향. 이 전체화면 동안 자동 판단보다 먼저다. */
        var user: Int? = null
        var lockTimer: Runnable? = null
    }
    private var session: Session? = null

    /** 프레임이 보낸 말을 푼 것: 방향 고정 요청인지, 그리고 방향(크기 알림에서 정사각형이면 null). */
    internal data class Msg(val lock: Boolean, val orientation: Int?)

    /** evaluateJavascript 결과("\"1920x1080\"" 형태)를 (너비, 높이)로. 읽을 수 없으면 null. */
    fun parseSize(raw: String?): Pair<Int, Int>? {
        val s = raw?.replace("\"", "")?.trim().orEmpty()
        val x = s.indexOf('x')
        if (x <= 0) return null
        val w = s.substring(0, x).trim().toIntOrNull() ?: return null
        val h = s.substring(x + 1).trim().toIntOrNull() ?: return null
        return if (w > 0 && h > 0) w to h else null
    }

    /** 영상 크기로 고정할 방향을 정한다. 크기를 모르거나 정사각형(가로·세로 차이가 5% 이하)이면 null(현재 방향 유지). */
    fun orientationFor(size: Pair<Int, Int>?): Int? {
        if (size == null) return null
        val (w, h) = size
        if (kotlin.math.abs(w - h) * 20 <= maxOf(w, h)) return null
        return if (w > h) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
    }

    /**
     * 걸 방향 (W33): 사용자가 고른 것 → 영상 크기(알면. 정사각형이면 바꾸지 않는다) → 크기를 모를 때만 페이지의 요청.
     * null이면 지금 방향을 그대로 둔다.
     */
    internal fun choose(user: Int?, sizeKnown: Boolean, size: Int?, lock: Int?): Int? = user ?: if (sizeKnown) size else lock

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

    /** 프레임이 보낸 말: "s:<가로>x<세로>"(영상 크기) 또는 "l:<방향>"(페이지의 방향 고정 요청). */
    internal fun parseMessage(raw: String?): Msg? {
        val s = raw ?: return null
        return when {
            s.startsWith("s:") -> parseSize(s.substring(2))?.let { Msg(false, orientationFor(it)) }
            s.startsWith("l:") -> orientationForLock(s.substring(2))?.let { Msg(true, it) }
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
                    view.post { onHint(view, m) }
                }
            })
            WebViewCompat.addDocumentStartJavaScript(web, SCRIPT, setOf("*"))
            attached[web] = true
        } catch (t: Throwable) {
            Log.w(TAG, "attach failed: undefined")
        }
    }

    private fun onHint(web: WebView, m: Msg) {
        val now = SystemClock.uptimeMillis()
        val h = hints.getOrPut(web) { Hints() }
        if (m.lock) {
            h.lock = m.orientation
            h.lockAt = now
        } else {
            h.sizeKnown = true
            h.size = m.orientation
            h.sizeAt = now
        }
        val s = session ?: return
        if (s.web === web) resolve(s)
    }

    /** 지금 아는 것으로 방향을 건다. 페이지의 요청만 있으면 영상 크기를 잠깐 기다린다([LOCK_WAIT_MS]). */
    private fun resolve(s: Session) {
        s.lockTimer?.let { main.removeCallbacks(it) }
        s.lockTimer = null
        val h = hints[s.web]
        val sizeKnown = h?.sizeKnown == true
        if (s.user != null || sizeKnown) {
            choose(s.user, sizeKnown, h?.size, h?.lock)?.let { apply(s, it) }
            return
        }
        val lock = h?.lock ?: return
        val wait = LOCK_WAIT_MS - (SystemClock.uptimeMillis() - maxOf(h.lockAt, s.startedAt))
        if (wait <= 0) {
            apply(s, lock)
            return
        }
        val r = Runnable {
            s.lockTimer = null
            if (session === s) {
                val hh = hints[s.web]
                choose(s.user, hh?.sizeKnown == true, hh?.size, hh?.lock)?.let { apply(s, it) }
            }
        }
        s.lockTimer = r
        main.postDelayed(r, wait)
    }

    /**
     * 회전 버튼 (W33): 지금 가로면 세로로, 세로면 가로로 돌린다. 이 전체화면이 끝날 때까지 자동 판단(영상 크기, 페이지 요청)보다 먼저다.
     * 전체화면이 아니면 아무것도 하지 않고 false.
     */
    fun userRotate(activity: Activity): Boolean {
        val s = session ?: return false
        if (s.activity !== activity || activity.isFinishing || !s.isFullscreen()) return false
        val land = activity.resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
        s.user = if (land) ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        resolve(s)
        return true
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
        val now = SystemClock.uptimeMillis()
        val s = Session(web, activity, isFullscreen, now)
        session = s
        // 프레임의 알림이 먼저 와 있었으면 그것을 쓴다. 오래된 것(앞의 전체화면 것)은 버린다
        hints[web]?.let { h ->
            if (now - h.sizeAt >= FRESH_MS) { h.sizeKnown = false; h.size = null }
            if (now - h.lockAt >= FRESH_MS) h.lock = null
        }
        resolve(s)
        attempt(s, 0)
    }

    private fun attempt(s: Session, n: Int) {
        if (session !== s || s.activity.isFinishing || !s.isFullscreen()) return
        try {
            s.web.evaluateJavascript(VIDEO_SIZE_JS) { raw ->
                if (session !== s) return@evaluateJavascript
                // 프레임이 이미 크기를 알려 왔으면(iframe 안 영상 포함) 그쪽이 맞다
                if (hints[s.web]?.sizeKnown == true) return@evaluateJavascript
                val size = parseSize(raw)
                if (size == null) {
                    if (n < MAX_RETRIES) main.postDelayed({ attempt(s, n + 1) }, RETRY_DELAY_MS)
                    return@evaluateJavascript
                }
                onHint(s.web, Msg(false, orientationFor(size)))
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
