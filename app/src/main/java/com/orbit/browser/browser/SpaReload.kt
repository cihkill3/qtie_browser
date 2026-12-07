package com.orbit.browser.browser

import android.util.Log
import android.webkit.WebView
import androidx.webkit.ScriptHandler
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.orbit.browser.data.Prefs
import java.util.WeakHashMap

/**
 * 사이트별 "페이지 안 이동 새로 불러오기"(명세 5.15). 기본 꺼짐, 특정 사이트 전용 코드는 없다.
 *
 * 켜진 사이트의 맨 위 문서에서 history.pushState가 경로나 쿼리를 바꾸려 하면, 그 주소를 새로
 * 불러오는 이동(location.assign)으로 바꾼다. 전체화면 중의 이동은 바꾸지 않는다(전체화면이 풀리므로, W25-5). 페이지 안 이동이 무거운 사이트(휴대폰에서 YouTube 같은 곳)를
 * 새 문서로 열어 이전 화면의 상태가 쌓이지 않게 하려는 선택 기능이다. replaceState와 해시만 바뀌는 이동은
 * 그대로 둔다.
 */
object SpaReload {
    private const val TAG = "OrbitSpa"
    private val HOST_RE = Regex("^[a-z0-9.-]+$")

    private class Installed(val source: String, val handler: ScriptHandler)
    private val installed = WeakHashMap<WebView, Installed>()

    /** 새 WebView와 설정이 바뀐 뒤(onResume)에 부른다. 다음 문서부터 반영된다. */
    fun apply(web: WebView, prefs: Prefs) {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) return
        val want = script(prefs.spaReloadHosts())
        val cur = installed[web]
        if (cur?.source == want) return
        try { cur?.handler?.remove() } catch (_: Throwable) {}
        installed.remove(web)
        if (want.isEmpty()) return
        try {
            installed[web] = Installed(want, WebViewCompat.addDocumentStartJavaScript(web, want, setOf("*")))
            if (com.orbit.browser.BuildConfig.DEBUG) Log.d(TAG, "hosts=" + prefs.spaReloadHosts())
        } catch (t: Throwable) {
            Log.w(TAG, "스크립트를 붙이지 못함: ${t.message}")
        }
    }

    /** 켜진 사이트가 없으면 빈 문자열. 호스트는 소문자·문자 검사 뒤 정확히 같은 호스트만. */
    internal fun script(hosts: Collection<String>): String {
        val hs = hosts.map { it.lowercase() }.filter { HOST_RE.matches(it) }.distinct().sorted()
        if (hs.isEmpty()) return ""
        return SCRIPT.replace("%HOSTS%", hs.joinToString(",") { "\"$it\"" })
    }

    private val SCRIPT = """
(function(){
  if (window.top !== window || window.__orbitSpa) return;
  var H = [%HOSTS%];
  if (H.indexOf(location.hostname) < 0) return;
  window.__orbitSpa = 1;
  var push = history.pushState;
  history.pushState = function(st, title, url){
    // 전체화면 중에는 그대로 둔다: 새로 불러오면 문서가 바뀌어 전체화면이 풀린다 (W25-5, 다음 영상으로 넘어갈 때)
    var fs = false;
    try { fs = !!(document.fullscreenElement || document.webkitFullscreenElement); } catch (e) {}
    if (!fs) try {
      if (url != null && url !== '') {
        var n = new URL(url, location.href);
        if (n.origin === location.origin && (n.pathname !== location.pathname || n.search !== location.search)) {
          location.assign(n.href);
          return;
        }
      }
    } catch (e) {}
    return push.apply(this, arguments);
  };
})();
""".trimIndent()
}
