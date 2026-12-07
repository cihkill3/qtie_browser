package com.orbit.browser.adblock

import android.annotation.SuppressLint
import android.net.Uri
import android.util.Log
import android.webkit.JavascriptInterface
import android.webkit.WebView
import androidx.webkit.ScriptHandler
import androidx.webkit.WebViewCompat
import com.orbit.browser.R
import com.orbit.browser.browser.WebViewFactory
import com.orbit.browser.data.Prefs
import java.security.SecureRandom

/**
 * scriptlet 문서 시작 주입 (명세 10.2).
 *
 * 모든 문서(iframe 포함)에 작은 시작 스크립트를 등록한다. 이 스크립트는 페이지 스크립트보다
 * 먼저 돌며 [Bridge.get]을 **동기**로 불러 현재 주소의 scriptlet 글자를 받아 실행하고,
 * 통로 객체를 window에서 지운다.
 *
 * 통로 규칙: 주소 문자열 하나만 받고 scriptlet 글자만 돌려준다. 길이 상한, http(s)만,
 * 앱 상태·파일·설정을 바꾸지 않는다. 이름은 프로세스마다 무작위. `OrbitCosmetic`과 분리.
 * 차단이 꺼져 있거나 사이트 예외(허용 목록)면 빈 글자.
 */
object ScriptletBridge {

    private const val TAG = "Scriptlets"
    const val MAX_URL = 4096
    private const val ENGINE_WAIT_MS = 3000L

    /** 앱을 시작할 때마다 바뀌는 통로 이름. */
    val name: String by lazy {
        val abc = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ"
        val r = SecureRandom()
        "_" + (1..14).map { abc[r.nextInt(abc.length)] }.joinToString("")
    }

    /**
     * 시작 스크립트. eval이 페이지의 CSP·Trusted Types에 막히면 무작위 이름의 정책으로 한 번 더
     * 시도한다. 실패는 조용히 넘긴다(요청 차단·요소 숨김은 그대로 동작).
     */
    private val startScript: String by lazy {
        val n = name
        "(function(){var w=window,b;try{b=w['$n'];}catch(e){}if(!b)return;" +
            "var s='';try{s=b.get(String(location.href));}catch(e){}" +
            "try{delete w['$n'];}catch(e){}" +
            "if(!s)return;" +
            "try{(0,eval)(s);return;}catch(e){}" +
            "try{var t=w.trustedTypes;if(t&&t.createPolicy){" +
            "var p=t.createPolicy('$n',{createScript:function(x){return x;}});(0,eval)(p.createScript(s));}}catch(e){}" +
            "})();"
    }

    class Bridge(private val prefs: Prefs, private val adblock: AdblockService) {
        @JavascriptInterface
        fun get(url: String?): String {
            if (url == null || url.length > MAX_URL) return ""
            if (!url.startsWith("https://") && !url.startsWith("http://")) return ""
            if (!prefs.adBlockEnabled) return ""
            val host = try { Uri.parse(url).host.orEmpty() } catch (_: Throwable) { "" }
            if (host.isEmpty() || prefs.isAllowlisted(host)) return ""
            // 엔진이 뜨기 전에 열린 문서(앱 시작 직후 복구된 탭 등)는 잠깐 기다린다. 이 통로는 문서 시작에
            // 페이지 스크립트보다 먼저 한 번만 불리므로, 여기서 빈 글자를 주면 그 문서에는 scriptlet이 없다.
            if (!adblock.engine.isValid()) adblock.awaitEngine(ENGINE_WAIT_MS)
            val s = try { adblock.engine.scriptlets(url) } catch (t: Throwable) { Log.w(TAG, "scriptlets 조회 실패", t); "" }
            if (com.orbit.browser.BuildConfig.DEBUG) Log.d(TAG, "get(${url.take(80)}) -> ${s.length}자")
            if (s.isEmpty()) return ""
            // uBO scriptlet은 주입 쪽이 만든 scriptletGlobals 객체를 전제로 한다(uBO·Brave가 감싸는 방식).
            // 함수 안에 가둬 페이지 전역을 더럽히지 않는다.
            return "(function(){var scriptletGlobals={};\n" + s + "\n})();"
        }
    }

    /** 문서 시작 주입을 쓸 수 있는가. 없으면 요청 차단·요소 숨김만 동작한다(설정 화면 표시용). */
    val supported: Boolean get() = WebViewFactory.Features.documentStartScript

    @SuppressLint("AddJavascriptInterface")
    fun attach(web: WebView, prefs: Prefs, adblock: AdblockService) {
        if (!supported) return
        if (web.getTag(R.id.orbit_scriptlet_script) != null) return
        try {
            web.addJavascriptInterface(Bridge(prefs, adblock), name)
            val handler = WebViewCompat.addDocumentStartJavaScript(web, startScript, setOf("*"))
            web.setTag(R.id.orbit_scriptlet_script, handler)
        } catch (t: Throwable) {
            Log.w(TAG, "scriptlet 시작 스크립트를 넣지 못함: ${t.message}")
            web.removeJavascriptInterface(name)
        }
    }

    fun detach(web: WebView) {
        (web.getTag(R.id.orbit_scriptlet_script) as? ScriptHandler)?.let {
            try { it.remove() } catch (_: Throwable) { }
        }
        web.setTag(R.id.orbit_scriptlet_script, null)
        web.removeJavascriptInterface(name)
    }
}
