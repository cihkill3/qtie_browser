package com.orbit.browser.media

import android.net.Uri
import android.util.Log
import android.webkit.WebView
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.WebMessageCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.WeakHashMap

/**
 * 보던 영상의 재생 위치 유지 (명세 5.20, W24). 페이지를 다시 불러오면 영상은 처음부터 시작한다. 사용자가 고르지 않은
 * 다시 불러오기가 여럿 있다: 뒤에 있던 탭의 휴면(메모리), 페이지 프로세스(렌더러) 종료, 앱이 뒤에서 종료된 뒤의 탭 복원.
 * 그래서 탭마다 "페이지 주소 → 재생 위치·영상 길이"를 기억해 두고, 다시 불러온 문서에서 같은 길이의 영상이 준비되면
 * 그 위치로 옮긴다. 사이트 전용 코드는 없다.
 *
 * 옮기는 경우: 앱이 스스로 다시 연 문서(휴면에서 깨움, 렌더러 종료 뒤, 탭 복원), 새로고침, 뒤로·앞으로 돌아온 문서.
 * 옮기지 않는 경우: 링크·주소 입력으로 새로 연 문서(같은 주소라도), 다른 탭, 끝까지 본 영상, 처음 몇 초만 본 영상,
 * 길이가 다른 영상(광고 포함), 실시간 방송, 사이트가 이미 스스로 이어 재생한 경우.
 */
object PosKeep {
    private const val TAG = "OrbitPos"
    private const val JS_OBJECT = "OrbitPosKeep"
    /** 한 탭이 기억하는 주소 수. */
    const val MAX_URLS = 4
    /** 이보다 짧은 영상은 기억하지 않는다(초). */
    const val MIN_DURATION = 60.0
    /** 처음 이만큼, 끝에서 이만큼 안의 위치는 기억하지 않는다(초): 다시 열면 처음부터. */
    const val MIN_T = 5.0
    const val END_MARGIN = 8.0
    /** 앱이 스스로 다시 연 문서로 보는 시간(ms). */
    const val AUTO_WINDOW_MS = 60_000L
    /** 저장해 둔 위치를 쓰는 기한(ms). */
    const val EXPIRE_MS = 7L * 24 * 3600 * 1000

    data class Pos(val t: Double, val d: Double, val at: Long)

    /** 탭이 쥐는 상태. 메인 스레드에서만 쓴다. */
    class State {
        val map = LinkedHashMap<String, Pos>()
        internal var autoUrl: String? = null
        internal var autoAt = 0L

        /** 앱이 스스로(사용자의 이동이 아니라) [url]을 다시 열려고 한다: 휴면에서 깨움, 렌더러 종료 뒤, 탭 복원. */
        fun markAuto(url: String?, now: Long = android.os.SystemClock.elapsedRealtime()) {
            if (url.isNullOrEmpty() || map.isEmpty()) return
            autoUrl = key(url); autoAt = now
        }
    }

    /** 위치가 바뀌었다(파일에 적을 때가 됐다). 메인 스레드에서 불린다. */
    @Volatile var onChange: (() -> Unit)? = null

    private val listening = WeakHashMap<WebView, Boolean>()

    private val supported: Boolean
        get() = WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT) &&
            WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)

    /** 탭의 WebView를 만들 때 부른다(메인 스레드). [remember]가 false면(시크릿 탭) 파일에 적으라고 알리지 않는다. */
    fun attach(web: WebView, state: State, remember: Boolean) {
        if (!supported || listening[web] == true) return
        try {
            WebViewCompat.addWebMessageListener(web, JS_OBJECT, setOf("*"), object : WebViewCompat.WebMessageListener {
                override fun onPostMessage(view: WebView, message: WebMessageCompat, sourceOrigin: Uri, isMainFrame: Boolean, replyProxy: JavaScriptReplyProxy) {
                    val o = try { JSONObject(message.data ?: return) } catch (_: Throwable) { return }
                    val u = o.optString("u")
                    if (u.isEmpty() || u.length > 4096) return
                    if (o.has("q")) {
                        val p = find(state, u, System.currentTimeMillis())
                        val auto = isAuto(state, u, android.os.SystemClock.elapsedRealtime())
                        val reply = if (p == null) "{}" else JSONObject().put("t", p.t).put("d", p.d).put("auto", auto).toString()
                        try { replyProxy.postMessage(reply) } catch (_: Throwable) { }
                    } else if (o.has("s")) {
                        state.autoUrl = null
                        if (save(state, u, o.optDouble("t", Double.NaN), o.optDouble("d", Double.NaN), System.currentTimeMillis()) && remember) onChange?.invoke()
                    }
                }
            })
            listening[web] = true
            WebViewCompat.addDocumentStartJavaScript(web, SCRIPT, setOf("*"))
        } catch (t: Throwable) {
            Log.w(TAG, "재생 위치 유지 스크립트를 붙이지 못함: " + t.message)
        }
    }

    /** 주소에서 # 뒤를 뺀 것. */
    internal fun key(url: String): String = url.substringBefore('#')

    /** 기억한다. 바뀐 것이 있으면 true. 처음·끝 근처는 기억을 지운다(다시 열면 처음부터). */
    internal fun save(state: State, url: String, t: Double, d: Double, now: Long): Boolean {
        val k = key(url)
        if (k.isEmpty() || d.isNaN() || d.isInfinite() || d < MIN_DURATION || t.isNaN() || t < 0 || t > d + 1) return false
        // 같은 영상의 다른 주소 꼴(쿼리가 덧붙은 것)로 적어 둔 예전 기억도 함께 치운다: 가장 최근 것 하나만 남긴다
        val old = state.map.keys.filter { it == k || related(it, k) }
        for (o in old) state.map.remove(o)
        if (t < MIN_T || t > d - END_MARGIN) return old.isNotEmpty()
        state.map[k] = Pos(t, d, now)
        while (state.map.size > MAX_URLS) state.map.remove(state.map.keys.first())
        return true
    }

    /**
     * [url]의 기억. 주소가 정확히 같은 것이 먼저다. 없으면 같은 영상의 다른 주소 꼴([related])로 적은 것을 준다.
     * 맞는 영상인지는 페이지에서 길이로 다시 확인한다.
     */
    internal fun find(state: State, url: String, now: Long): Pos? {
        val k = key(url)
        val p = state.map[k] ?: state.map.entries.lastOrNull { related(it.key, k) }?.value
        return p?.takeIf { now - it.at in 0..EXPIRE_MS }
    }

    /**
     * 같은 페이지의 다른 주소 꼴인가: 경로가 같고, 한쪽의 쿼리 항목이 다른 쪽에 모두 들어 있다.
     * 사이트가 재생 중에 주소에 쿼리 항목을 덧붙이는 경우가 있다(예: watch?v=1 → watch?v=1&pp=…).
     * 값이 다른 항목이 하나라도 있으면(watch?v=1 과 watch?v=2) 다른 페이지다.
     */
    internal fun related(a: String, b: String): Boolean {
        if (a.substringBefore('?') != b.substringBefore('?')) return false
        val qa = a.substringAfter('?', "").split('&').filter { it.isNotEmpty() }.toSet()
        val qb = b.substringAfter('?', "").split('&').filter { it.isNotEmpty() }.toSet()
        return qa.containsAll(qb) || qb.containsAll(qa)
    }

    internal fun isAuto(state: State, url: String, now: Long): Boolean {
        val a = state.autoUrl ?: return false
        return now - state.autoAt in 0..AUTO_WINDOW_MS && a.substringBefore('?') == key(url).substringBefore('?')
    }

    // ------------------------------------------------ 파일 (앱이 뒤에서 종료된 뒤의 탭 복원용)

    private const val FILE = "media_pos.json"

    /** 탭 저장 id → 그 탭의 기억. */
    internal fun encode(tabs: Map<String, Map<String, Pos>>): String {
        val o = JSONObject()
        for ((id, m) in tabs) {
            if (m.isEmpty()) continue
            val a = JSONArray()
            for ((u, p) in m) a.put(JSONObject().put("u", u).put("t", p.t).put("d", p.d).put("at", p.at))
            o.put(id, a)
        }
        return JSONObject().put("v", 1).put("tabs", o).toString()
    }

    internal fun decode(text: String, now: Long): Map<String, Map<String, Pos>> {
        val out = LinkedHashMap<String, Map<String, Pos>>()
        try {
            val tabs = JSONObject(text).optJSONObject("tabs") ?: return out
            for (id in tabs.keys()) {
                val a = tabs.optJSONArray(id) ?: continue
                val m = LinkedHashMap<String, Pos>()
                for (i in 0 until minOf(a.length(), MAX_URLS)) {
                    val e = a.optJSONObject(i) ?: continue
                    val u = e.optString("u"); val t = e.optDouble("t", Double.NaN); val d = e.optDouble("d", Double.NaN); val at = e.optLong("at", 0)
                    if (u.isEmpty() || t.isNaN() || d.isNaN() || t < MIN_T || d < MIN_DURATION || t > d || now - at !in 0..EXPIRE_MS) continue
                    m[u] = Pos(t, d, at)
                }
                if (m.isNotEmpty()) out[id] = m
            }
        } catch (_: Throwable) { }
        return out
    }

    /** 작업 스레드에서 부른다. 비었으면 파일을 지운다. */
    fun write(dir: File, tabs: Map<String, Map<String, Pos>>) {
        try {
            val f = File(dir, FILE)
            if (tabs.all { it.value.isEmpty() }) { f.delete(); return }
            val tmp = File(dir, "$FILE.tmp")
            tmp.writeText(encode(tabs))
            if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
        } catch (_: Throwable) { }
    }

    fun read(dir: File): Map<String, Map<String, Pos>> = try {
        val f = File(dir, FILE)
        if (f.exists() && f.length() < 512 * 1024) decode(f.readText(), System.currentTimeMillis()) else emptyMap()
    } catch (_: Throwable) { emptyMap() }

    fun delete(dir: File) {
        try { File(dir, FILE).delete() } catch (_: Throwable) { }
    }

    private val SCRIPT = """
(function(){
  if (window.__orbitPosKeep) return; window.__orbitPosKeep = 1;
  function key(){ return String(location.href).split('#')[0]; }
  var start = key(), saved = null, done = false, settled = false, nav = '', last = 0;
  try { var ne = performance.getEntriesByType('navigation')[0]; nav = ne ? String(ne.type) : ''; } catch (x) {}
  function post(o){ try { %OBJ%.postMessage(JSON.stringify(o)); } catch (x) {} }
  function isVideo(v){ return !!v && v.tagName === 'VIDEO'; }
  // 같은 페이지의 다른 주소 꼴인가(경로가 같고 한쪽 쿼리 항목이 다른 쪽에 모두 있음). 사이트가 주소에 쿼리를 덧붙이는 경우가 있다. PosKeep.related와 같은 규칙.
  function same(a, b){
    if (a === b) return true;
    var ia = a.indexOf('?'), ib = b.indexOf('?');
    if ((ia < 0 ? a : a.slice(0, ia)) !== (ib < 0 ? b : b.slice(0, ib))) return false;
    var qa = ia < 0 ? [] : a.slice(ia + 1).split('&').filter(Boolean), qb = ib < 0 ? [] : b.slice(ib + 1).split('&').filter(Boolean);
    function sub(x, y){ for (var i = 0; i < x.length; i++) if (y.indexOf(x[i]) < 0) return false; return true; }
    return sub(qa, qb) || sub(qb, qa);
  }
  // 기억한 위치로 옮긴다: 이 문서를 연 주소 그대로이고, 길이가 같은 영상이 준비됐을 때 한 번만.
  function restore(v){
    if (!saved || done || !isVideo(v) || v.readyState < 1) return;
    if (!same(key(), start)) { done = true; settled = true; return; }   // 페이지 안에서 다른 영상으로 넘어갔다
    var d = v.duration;
    if (!isFinite(d) || Math.abs(d - saved.d) > 1.5) return;            // 다른 영상(광고 포함)이거나 실시간 방송
    if (v.__orbitAd) return;
    done = true; settled = true;
    if (v.currentTime > 5) return;                                      // 사이트가 스스로 이어 재생했거나 사용자가 이미 옮겼다
    try { v.currentTime = saved.t; } catch (x) {}
  }
  function scan(){ var vs = document.getElementsByTagName('video'); for (var i = 0; i < vs.length; i++) restore(vs[i]); }
  try {
    %OBJ%.onmessage = function(ev){
      var o = null; try { o = JSON.parse(ev.data); } catch (x) {}
      // 앱이 스스로 다시 연 문서, 새로고침, 뒤로·앞으로 돌아온 문서에서만 옮긴다.
      if (o && o.t > 0 && o.d > 0 && (o.auto || nav === 'reload' || nav === 'back_forward')) {
        saved = o; scan(); setTimeout(function(){ settled = true; }, 20000);
      } else settled = true;
    };
  } catch (x) { settled = true; }
  post({ q: 1, u: start });
  setTimeout(function(){ if (!saved) settled = true; }, 3000);
  document.addEventListener('loadedmetadata', function(e){ restore(e.target); }, true);
  document.addEventListener('durationchange', function(e){ restore(e.target); }, true);
  // 위치 알리기: 옮길지 정해지기 전에는 알리지 않는다(막 다시 불러온 문서의 0초가 기억을 덮지 않게).
  function report(v, force){
    if (!settled || !isVideo(v) || v.__orbitAd) return;
    var d = v.duration, t = v.currentTime;
    if (!isFinite(d) || d < %MIN%) return;
    var now = Date.now(); if (!force && now - last < 3000) return; last = now;
    post({ s: 1, u: key(), t: t, d: d });
  }
  document.addEventListener('timeupdate', function(e){ report(e.target, false); }, true);
  ['pause', 'seeked', 'ended'].forEach(function(n){ document.addEventListener(n, function(e){ report(e.target, true); }, true); });
})();
""".trimIndent().replace("%OBJ%", JS_OBJECT).replace("%MIN%", MIN_DURATION.toString())
}
