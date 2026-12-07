package com.orbit.browser.media

import android.net.Uri
import android.util.Log
import android.webkit.WebView
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.ScriptHandler
import androidx.webkit.WebMessageCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.orbit.browser.browser.SoundGate
import org.json.JSONObject
import java.util.WeakHashMap

/**
 * 영상 재생 속도 유지 (명세 5.19, W23, 사용자 결정): 사용자가 바꾼 속도를 그 탭에서, 탭을 닫기 전까지 기억해
 * 같은 사이트의 다음 영상(같은 페이지 안 이동, 자동 다음 영상, 새로고침, 같은 사이트의 다른 페이지)에 다시 적용한다.
 * 다른 탭에는 적용하지 않고, 파일에 저장하지 않는다(앱을 다시 켜면 없다).
 *
 * 기억하는 값: 앱의 두 손가락 속도 조절(5.17)로 바꾼 값과, 사이트 자체 메뉴로 바꾼 값(1배로 되돌린 것 포함).
 * 사이트 메뉴는 "사용자 조작 직후에, 이미 불러온 영상의 속도가 바뀜"으로 가린다. 영상을 새로 불러올 때 사이트가
 * 속도를 1배로 되돌리는 것은 사용자 선택이 아니므로 배우지 않고, 기억한 값으로 다시 맞춘다.
 *
 * 사이트 전용 코드는 없다. 사이트 플레이어의 자기 상태(메뉴 표시)를 맞추는 일은 목록 scriptlet(qrbit-rate-sync)이
 * 맡고, 여기서는 영상 요소에 'orbit-rate' 이벤트로 값만 알린다.
 * 광고 넘기기 scriptlet(qrbit-ad-skip)이 광고로 표시한 동안(__orbitAd)은 건드리지 않는다. 광고가 끝나면 그 scriptlet이
 * 영상의 __orbitRate(여기서 기억한 값을 넣어 둔다)로 되돌린다.
 */
object RateKeep {
    private const val TAG = "OrbitRate"
    private const val JS_OBJECT = "OrbitRateKeep"
    /** 한 탭이 기억하는 사이트 수. */
    const val MAX_SITES = 8
    const val MIN_RATE = 0.0625
    const val MAX_RATE = 16.0
    private val SITE_RE = Regex("^[a-z0-9.\\-\\[\\]:]+$")

    private class Installed(val source: String, val handler: ScriptHandler)
    private val installed = WeakHashMap<WebView, Installed>()
    private val listening = WeakHashMap<WebView, Boolean>()

    private val supported: Boolean
        get() = WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT) &&
            WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)

    /**
     * 탭의 WebView를 만들 때 부른다(메인 스레드). [rates]는 탭이 쥔 "사이트 → 속도"이고, 탭의 WebView가
     * 다시 만들어져도(휴면 뒤 깨움) 이어진다. [pageUrl]: 탭이 보고 있는 페이지 주소.
     */
    fun attach(web: WebView, rates: MutableMap<String, Double>, pageUrl: () -> String) {
        if (!supported) return
        try {
            if (listening[web] != true) {
                WebViewCompat.addWebMessageListener(web, JS_OBJECT, setOf("*"), object : WebViewCompat.WebMessageListener {
                    override fun onPostMessage(view: WebView, message: WebMessageCompat, sourceOrigin: Uri, isMainFrame: Boolean, replyProxy: JavaScriptReplyProxy) {
                        val r = parse(message.data) ?: return
                        view.post {
                            // 속도는 탭이 보고 있는 페이지의 사이트에 붙인다(다른 출처 프레임 안 플레이어에서 바꿔도 같다)
                            val site = SoundGate.siteOf(if (isMainFrame) sourceOrigin.toString() else pageUrl())
                            if (site.isEmpty()) return@post
                            if (com.orbit.browser.BuildConfig.DEBUG) Log.d(TAG, "keep $site = $r")
                            remember(rates, site, r)
                            install(view, rates)
                        }
                    }
                })
                listening[web] = true
            }
            install(web, rates)
        } catch (t: Throwable) {
            Log.w(TAG, "재생 속도 유지 스크립트를 붙이지 못함: " + t.message)
        }
    }

    /** 다음 문서부터 쓸 값으로 문서 시작 스크립트를 바꿔 끼운다. */
    private fun install(web: WebView, rates: Map<String, Double>) {
        val want = script(rates)
        val cur = installed[web]
        if (cur?.source == want) return
        try { cur?.handler?.remove() } catch (_: Throwable) {}
        installed.remove(web)
        installed[web] = Installed(want, WebViewCompat.addDocumentStartJavaScript(web, want, setOf("*")))
    }

    /** 페이지가 보낸 값은 숫자만 받는다. */
    internal fun parse(data: String?): Double? = try {
        JSONObject(data ?: "").getDouble("r").takeIf { it in MIN_RATE..MAX_RATE }
    } catch (_: Throwable) { null }

    /** 가장 최근에 바꾼 사이트가 뒤에 오고, [MAX_SITES]를 넘으면 오래된 것부터 버린다. */
    internal fun remember(rates: MutableMap<String, Double>, site: String, rate: Double) {
        if (site.isEmpty() || rate !in MIN_RATE..MAX_RATE) return
        rates.remove(site)
        rates[site] = rate
        while (rates.size > MAX_SITES) rates.remove(rates.keys.first())
    }

    internal fun script(rates: Map<String, Double>): String {
        val map = rates.entries.filter { SITE_RE.matches(it.key) && it.value in MIN_RATE..MAX_RATE }
            .joinToString(",") { "\"" + it.key + "\":" + it.value }
        return SCRIPT.replace("%MAP%", "{$map}").replace("%OBJ%", JS_OBJECT).replace("%UI%", VideoSeek.JS_OBJECT)
    }

    private val SCRIPT = """
(function(){
  if (window.__orbitRateKeep) return; window.__orbitRateKeep = 1;
  var MAP = %MAP%, WIN = 1500, keep = null;
  // 탭이 보고 있는 페이지(맨 위 문서)의 사이트로 찾는다. 다른 출처 프레임 안에서는 ancestorOrigins의 마지막이 맨 위다.
  function topHost(){ try { var ao = location.ancestorOrigins; if (ao && ao.length) return new URL(ao[ao.length - 1]).hostname; } catch (e) {} return location.hostname; }
  (function(){ var h = String(topHost() || '').toLowerCase(); for (var k in MAP) { if (h === k || h.slice(-k.length - 1) === '.' + k) { keep = MAP[k]; break; } } })();
  var lastInput = 0, loads = new WeakMap(), fights = new WeakMap(), shown = new WeakMap(), waiting = new WeakSet();
  function isVideo(v){ return !!v && v.tagName === 'VIDEO'; }
  function ok(r){ return typeof r === 'number' && r >= 0.0625 && r <= 16; }
  // 사이트 플레이어의 자기 상태를 맞추는 목록 scriptlet(qrbit-rate-sync)에 알린다.
  function sync(v, r){ try { v.dispatchEvent(new CustomEvent('orbit-rate', { bubbles: true, composed: true, detail: { rate: r } })); } catch (e) {} }
  // 사용자가 고른 속도: 기억하고 앱에 알린다(다음 문서에서도 쓴다).
  function learn(v, r){
    if (!ok(r)) return;
    keep = r; v.__orbitRate = r;
    try { %OBJ%.postMessage(JSON.stringify({ r: r })); } catch (e) {}
    sync(v, r);
  }
  // 앱의 두 손가락 속도 조절(VideoSeek)이 속도를 넣기 직전에 부른다.
  window.__orbitKeepRate = function(v, r){ if (isVideo(v)) learn(v, r); };
  function busy(v){ try { return (window.__orbitRateBusy && window.__orbitRateBusy()) || Date.now() < (v.__orbitGuard || 0); } catch (e) { return false; } }
  function notice(v){
    try {
      var l = loads.get(v) || 0; if (shown.get(v) === l) return;
      if (v.getBoundingClientRect().width < 200) return;
      shown.set(v, l);
      %UI%.postMessage(JSON.stringify({ t: 'rate', r: keep })); %UI%.postMessage(JSON.stringify({ t: 'rateEnd' }));
    } catch (e) {}
  }
  // 광고 표시가 풀릴 때까지 기다렸다가 맞춘다(광고 뒤 본편이 같은 요소에 이어질 때).
  function later(v){
    if (waiting.has(v)) return; waiting.add(v);
    var n = 0, id = setInterval(function(){
      if (v.__orbitAd && ++n < 400) return;
      clearInterval(id); waiting.delete(v); if (!v.__orbitAd) apply(v);
    }, 300);
  }
  function apply(v){
    if (keep === null || !isVideo(v)) return;
    if (v.readyState >= 1 && v.duration === Infinity) return;   // 실시간 방송은 건드리지 않는다
    v.__orbitRate = keep;   // 광고 넘기기 scriptlet이 광고 뒤 이 값으로 되돌린다
    if (v.__orbitAd) { later(v); return; }
    if (v.readyState < 1) return;
    if (Math.abs(v.playbackRate - keep) <= 0.01) return;
    // 사이트가 자기 값을 계속 고집하면 몇 번 뒤 물러난다(서로 되돌리기를 끝없이 하지 않게).
    var f = fights.get(v) || { n: 0, t: 0 }, now = Date.now();
    if (now - f.t > 3000) { f.n = 0; f.t = now; }
    f.n++; fights.set(v, f);
    if (f.n > 6) return;
    try { v.preservesPitch = true; } catch (e) {}
    try { v.playbackRate = keep; } catch (e) { return; }
    sync(v, keep);
    notice(v);
  }
  function onLoad(e){ var v = e.target; if (isVideo(v)) { loads.set(v, Date.now()); fights.delete(v); } }
  document.addEventListener('emptied', onLoad, true);
  document.addEventListener('loadstart', onLoad, true);
  ['loadedmetadata', 'play', 'playing'].forEach(function(n){ document.addEventListener(n, function(e){ apply(e.target); }, true); });
  document.addEventListener('ratechange', function(e){
    var v = e.target;
    if (!isVideo(v) || v.__orbitAd) return;
    var r = v.playbackRate;
    if (keep !== null && Math.abs(r - keep) <= 0.01) return;
    // 우리 속도 조절 중이거나 끝난 직후에 사이트가 바꾼 것(길게 눌러 배속의 되돌림 등)은 배우지 않는다.
    if (busy(v)) { apply(v); return; }
    // 사용자 조작 직후에, 그 조작 뒤로 새로 불러오지 않은(이미 재생 준비가 된) 영상의 속도가 바뀌었다 = 사이트 메뉴로 고른 것.
    if (v.readyState >= 1 && Date.now() - lastInput <= WIN && (loads.get(v) || 0) < lastInput) { learn(v, r); return; }
    apply(v);
  }, true);
  ['pointerup', 'click', 'keydown', 'touchend'].forEach(function(n){ addEventListener(n, function(e){ if (e.isTrusted) lastInput = Date.now(); }, true); });
})();
""".trimIndent()
}
