package com.orbit.browser.browser

import android.os.Handler
import android.os.Looper
import android.webkit.WebView
import com.orbit.browser.R
import com.orbit.browser.data.Prefs
import com.orbit.browser.protect.ProtectHosts

/**
 * HTTPS 우선 모드 (W31, 명세 5.25). http 주소를 먼저 https로 열어 보고, 안 되면 경고 화면에서 사용자가 고른다.
 * 이 object의 판정·주소 변환은 Android 클래스에 의존하지 않는다(단위 시험용). WebView 쪽 처리는 [HttpsFirstNav].
 */
object HttpsFirst {
    /**
     * 이 시간 안에 https 문서가 열리기 시작하지 않으면 실패로 본다. 12초였는데(W31), 443 포트가 연결만 받고 답하지 않는
     * http 전용 사이트에서 경고 화면까지 10초쯤 걸려 줄였다 (W32). 다른 브라우저는 3초를 쓴다. 느린 망에서 정상 사이트가
     * 넘길 수 있어 그보다는 길게 둔다.
     */
    const val TIMEOUT_MS = 5_000L

    /** 경고 화면의 버튼이 가는 주소의 호스트. "계속"은 탭마다 새로 만드는 값(nonce)이 맞아야 듣는다: 웹 페이지가 흉내 내지 못한다. */
    const val ACTION_HOST = "httpsfirst.invalid"

    private val IPV4 = Regex("^\\d{1,3}(\\.\\d{1,3}){3}$")
    private val LOCAL_SUFFIX = listOf(".local", ".localhost", ".internal", ".lan", ".home", ".home.arpa", ".test", ".invalid")

    /** 시도 중인 올리기 하나. */
    class Try(val httpUrl: String, val httpsUrl: String) { var timeout: Runnable? = null }

    /** 탭에 띄운 경고 화면. [html]은 [WARN_PATH] 주소의 내용으로 내준다. */
    class Warn(val httpUrl: String, val nonce: String, val html: String)

    const val WARN_PATH = "/w"
    fun warnUrl(nonce: String) = "https://$ACTION_HOST$WARN_PATH?n=$nonce"

    /** 이번 실행 동안 http로 열기로 한 호스트(시크릿 탭 포함). 저장하는 목록은 Prefs.httpAllow. */
    private val session: MutableSet<String> = java.util.Collections.synchronizedSet(HashSet())

    /** 시험용(debug 통로): 이 앞부분으로 시작하는 주소를 다른 앞부분으로 바꿔 "https 주소"로 삼는다. */
    @Volatile var debugMap: Pair<String, String>? = null

    fun allowSession(host: String) { if (host.isNotEmpty()) session.add(host) }
    fun resetSession() = session.clear()

    /** 주소의 호스트(소문자, 포트·사용자 정보 제외). 없으면 빈 문자열. */
    fun hostOf(url: String): String {
        val auth = authority(url) ?: return ""
        val h = auth.substringAfterLast('@')
        return (if (h.startsWith("[")) h.substringBefore(']') + "]" else h.substringBefore(':')).lowercase().trimEnd('.')
    }

    private fun authority(url: String): String? {
        val i = url.indexOf("://")
        if (i <= 0) return null
        return url.substring(i + 3).substringBefore('/').substringBefore('?').substringBefore('#')
    }

    /**
     * https로 먼저 열어 볼 주소인가: 공개 사이트의 http 주소만.
     * IP 주소, localhost·점 없는 이름, 사설 이름(.local 등), 포트를 적은 주소(80 제외)는 그대로 둔다(집 공유기·개발 서버).
     */
    fun eligible(url: String): Boolean {
        if (!url.startsWith("http://", ignoreCase = true)) return false
        val auth = authority(url) ?: return false
        if (auth.isEmpty() || auth.contains('@') || auth.startsWith("[")) return false
        val port = auth.substringAfter(':', "")
        if (port.isNotEmpty() && port != "80") return false
        val host = hostOf(url)
        if (!host.contains('.') || IPV4.matches(host)) return false
        return LOCAL_SUFFIX.none { host.endsWith(it) }
    }

    /** http 주소를 https 주소로 (":80"은 뗀다). */
    fun upgrade(url: String): String {
        val rest = url.substring("http://".length)
        val auth = rest.substringBefore('/').substringBefore('?').substringBefore('#')
        return "https://" + auth.removeSuffix(":80") + rest.substring(auth.length)
    }

    /** [url]을 먼저 열어 볼 https 주소. 대상이 아니거나 사용자가 http로 열기로 한 사이트면 null. */
    fun target(url: String, allowed: (String) -> Boolean): String? {
        val dm = debugMap
        val up = when {
            dm != null && url.startsWith(dm.first) -> dm.second + url.substring(dm.first.length)
            eligible(url) -> upgrade(url)
            else -> return null
        }
        val h = hostOf(url)
        // 하위 도메인도 같이 본다(저장하는 목록과 같은 규칙): 허용한 사이트가 곧바로 하위 도메인으로 넘기는 경우 (W32)
        val inSession = synchronized(session) { session.any { h == it || h.endsWith(".$it") } }
        return if (inSession || allowed(h)) null else up
    }

    /** 오류 화면을 바꿔 넣지 못했을 때 경고 화면을 새로 여는 마지막 수단까지의 시간. */
    const val WARN_FALLBACK_MS = 1500L

    /**
     * 경고 화면을 기다리는 동안 [started] 문서가 열리기 시작했다: 다른 곳으로 가는 것인가 (W35 리뷰).
     * 열지 못한 주소 자신([failed], 그 오류 화면이 뜨는 것)과 WebView의 오류 문서는 다른 곳이 아니다.
     */
    fun leftForElsewhere(started: String, failed: Collection<String>): Boolean {
        if (started.startsWith("chrome-error:") || started.startsWith("data:text/html,chromewebdata")) return false
        fun n(u: String) = u.substringBefore('#').trimEnd('/')
        val s = n(started)
        return failed.none { n(it) == s }
    }

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    /** 경고 화면. 바깥 자원을 쓰지 않는다. */
    fun warningHtml(title: String, body: String, url: String, backLabel: String, continueLabel: String, nonce: String, night: Boolean): String {
        val bg = if (night) "#000000" else "#F8FAFC"
        val fg = if (night) "#F2F2F2" else "#0F172A"
        val sub = if (night) "#A3A3A3" else "#64748B"
        val pri = if (night) "#60A5FA" else "#2563EB"
        val onPri = if (night) "#000000" else "#FFFFFF"
        val line = if (night) "#737373" else "#94A3B8"
        return "<!doctype html><html><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">" +
            "<title>" + esc(hostOf(url)) + "</title><style>" +
            "body{margin:0;font-family:sans-serif;background:" + bg + ";color:" + fg + "}" +
            ".w{max-width:520px;margin:0 auto;padding:56px 24px 24px}" +
            "h1{font-size:22px;margin:20px 0 12px}p{font-size:15px;line-height:1.55;color:" + sub + ";margin:0 0 12px}" +
            ".u{font-size:13px;word-break:break-all}.b{display:flex;flex-wrap:wrap;gap:12px;margin-top:28px}" +
            "a{display:inline-block;padding:12px 22px;border-radius:24px;text-decoration:none;font-size:15px;font-weight:500}" +
            ".p{background:" + pri + ";color:" + onPri + "}.s{border:1px solid " + line + ";color:" + fg + "}" +
            "</style></head><body><div class=\"w\">" +
            "<svg width=\"48\" height=\"48\" viewBox=\"0 0 24 24\" fill=\"#EA580C\"><path d=\"M1 21h22L12 2 1 21zm12-3h-2v-2h2v2zm0-4h-2v-4h2v4z\"/></svg>" +
            "<h1>" + esc(title) + "</h1><p>" + esc(body) + "</p><p class=\"u\">" + esc(url.take(300)) + "</p>" +
            "<div class=\"b\"><a class=\"p\" id=\"hfBack\" href=\"https://" + ACTION_HOST + "/back\">" + esc(backLabel) + "</a>" +
            "<a class=\"s\" id=\"hfContinue\" href=\"https://" + ACTION_HOST + "/continue?n=" + nonce + "\">" + esc(continueLabel) + "</a></div>" +
            "</div></body></html>"
    }
}

/** HTTPS 우선 모드의 WebView 쪽: 시도 기록, 시간 제한, 경고 화면 띄우기. 메인 스레드에서만 부른다. */
object HttpsFirstNav {
    private val main = Handler(Looper.getMainLooper())

    /** 앱이나 페이지가 [url]로 가려 한다: https로 먼저 열 것이면 시도를 기록하고 그 주소를, 아니면 [url]을 돌려준다. */
    fun begin(tab: Tab, web: WebView, prefs: Prefs, url: String): String {
        cancel(tab)
        if (!prefs.httpsFirst) return url
        val up = HttpsFirst.target(url) { ProtectHosts.matches(it, prefs.httpAllow) } ?: return url
        val t = HttpsFirst.Try(url, up)
        val r = Runnable {
            if (tab.httpsTry === t && tab.webView === web) {
                web.stopLoading()
                fail(tab, web)
            }
        }
        t.timeout = r
        tab.httpsTry = t
        main.postDelayed(r, HttpsFirst.TIMEOUT_MS)
        return up
    }

    /** 시험 통로 (W35): 오류 화면 바꿔 넣기를 하지 않고 마지막 수단(새로 열기)만 남긴다. 0보다 크면 그때까지의 시간(ms). */
    @Volatile var debugFallbackOnlyMs = 0L

    /** 시도를 끝낸다(성공했거나 다른 곳으로 간다). 기다리던 경고 화면도 버린다. */
    fun cancel(tab: Tab) {
        tab.httpsTry?.timeout?.let { main.removeCallbacks(it) }
        tab.httpsTry = null
        cancelPending(tab)
    }

    /**
     * 오류 화면 자리에 경고 화면을 넣으려고 기다리던 것을 그만둔다 (W35 리뷰): 남은 타이머도 지운다.
     * 실패 직후 다른 곳으로 가면(주소창, 링크, 뒤로·앞으로) 불러야 한다 — 그러지 않으면 조금 뒤에 경고 화면이 새 페이지를 덮는다.
     */
    fun cancelPending(tab: Tab) {
        for (r in tab.httpsWarnTimers) main.removeCallbacks(r)
        tab.httpsWarnTimers = emptyList()
        tab.httpsWarnPending = null
        tab.httpsWarnFailed = emptyList()
    }

    /** [url] 문서가 열리기 시작했다(경고 화면 자신은 빼고 부른다): 기다리던 실패 주소의 오류 화면이 아니면 다른 곳으로 간 것이다. */
    fun onPageStarted(tab: Tab, url: String) {
        if (tab.httpsWarnPending != null && HttpsFirst.leftForElsewhere(url, tab.httpsWarnFailed)) cancelPending(tab)
    }

    /**
     * https로 열지 못했다: 탭에 경고 화면을 띄운다. 주소창에는 원래 http 주소가 보인다.
     *
     * @param errorShown WebView가 실패한 주소의 오류 화면을 이미 기록에 넣었다(onReceivedError). 그 칸을 경고 화면으로 바꾼다:
     *   새로 열면 "뒤로"가 오류 화면으로 간다. 오류 화면에서도 스크립트는 돈다(실측). JavaScript를 끈 경우에는 새 칸으로 연다.
     * @param failedUrl 실제로 열지 못한 주소(https로 올린 뒤 다른 주소로 넘겨진 경우 올려 본 주소와 다르다).
     */
    fun fail(tab: Tab, web: WebView, errorShown: Boolean = false, failedUrl: String? = null) {
        val t = tab.httpsTry ?: return
        cancel(tab)
        val c = web.context
        val night = (c.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        val nonce = java.util.UUID.randomUUID().toString()
        val html = HttpsFirst.warningHtml(
            c.getString(R.string.hf_title), c.getString(R.string.hf_body, HttpsFirst.hostOf(t.httpUrl)), t.httpUrl,
            c.getString(R.string.hf_back), c.getString(R.string.hf_continue), nonce, night
        )
        tab.httpsWarn = HttpsFirst.Warn(t.httpUrl, nonce, html)
        val url = HttpsFirst.warnUrl(nonce)
        if (errorShown && web.settings.javaScriptEnabled) {
            // onReceivedError가 오류 화면보다 먼저 올 때가 있다(실측): 지금, 오류 화면이 다 뜬 뒤(onPageFinished), 조금 뒤에 다시 해 본다
            // 타이머는 탭에 적어 둔다: 그 사이에 다른 곳으로 가면 [cancelPending]이 지운다 (W35 리뷰)
            tab.httpsWarnPending = url
            tab.httpsWarnFailed = listOfNotNull(t.httpsUrl, failedUrl)
            replaceError(tab, web)
            val timers = ArrayList<Runnable>()
            for (d in longArrayOf(200, 600)) {
                val r = Runnable { replaceError(tab, web) }
                timers.add(r); main.postDelayed(r, d)
            }
            val last = Runnable {
                if (tab.httpsWarnPending == url && tab.webView === web) { cancelPending(tab); web.loadUrl(url) }
            }
            timers.add(last)
            main.postDelayed(last, debugFallbackOnlyMs.takeIf { it > 0 } ?: HttpsFirst.WARN_FALLBACK_MS)
            tab.httpsWarnTimers = timers
        } else {
            web.loadUrl(url)
        }
    }

    /** 지금 문서가 WebView의 오류 화면일 때만 그 칸을 경고 화면으로 바꾼다. 앞 페이지를 바꾸지 않게 문서 쪽에서 확인한다. */
    fun replaceError(tab: Tab, web: WebView) {
        val url = tab.httpsWarnPending ?: return
        if (tab.webView !== web || debugFallbackOnlyMs > 0) return
        web.evaluateJavascript("if(location.protocol==='chrome-error:')location.replace('$url')", null)
    }
}
