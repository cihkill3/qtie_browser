package com.orbit.browser.browser

import android.webkit.WebView
import com.orbit.browser.browser.download.InterceptPolicy
import com.orbit.browser.data.Prefs

/**
 * 소리 있는 자동 재생 허용 (명세 5.18, W20-7).
 *
 * WebView 기본값은 "재생마다 사용자 동작 필요"라서, 방금까지 소리 내며 재생하던 사이트도 새로고침하면
 * 다시 막힌다. Chrome은 사용자가 한 번 조작한 사이트 안에서 옮겨 가는 동안은 소리 있는 재생을 허용한다.
 * 그 조건을 탭 단위로 따른다: 이 탭에서 사용자가 누른 사이트를 기억하고, 그 사이트에 있는 동안은 동작 없이도
 * 재생을 허용한다. 다른 사이트로 가면 기억을 지우고 다시 막는다.
 * 기억은 탭 객체에만 둔다(저장하지 않는다. 시크릿 탭도 같다).
 */
class SoundGate {
    /** 사용자가 누른 사이트(등록 도메인 근사). 없으면 빈 글자. */
    var site: String = ""
        private set

    /** 사용자가 [pageUrl] 페이지를 눌렀다. 그 페이지에서 소리 있는 재생을 허용하는가. */
    fun tap(pageUrl: String): Boolean {
        val s = siteOf(pageUrl)
        if (s.isEmpty()) return false
        site = s
        return true
    }

    /** 메인 프레임이 [url]로 간다. 소리 있는 재생을 허용하는가. 다른 사이트면 기억을 지운다. */
    fun navigate(url: String): Boolean {
        val s = siteOf(url)
        // 홈 화면(about:blank) 같은 웹 밖 주소: 허용하지 않되 기억은 둔다
        if (s.isEmpty()) return false
        if (s != site) { site = ""; return false }
        return true
    }

    /** 메인 프레임이 [url]을 요청한다(아직 옮겨 가지 않았다). 허용 여부만 보고 기억은 건드리지 않는다. */
    fun allows(url: String): Boolean {
        val s = siteOf(url)
        return s.isNotEmpty() && s == site
    }

    companion object {
        fun siteOf(url: String): String {
            val scheme = url.substringBefore(':', "").lowercase()
            if (scheme != "http" && scheme != "https") return ""
            val rest = url.substring(scheme.length + 1).trimStart('/')
            val authority = rest.takeWhile { it != '/' && it != '?' && it != '#' }.substringAfterLast('@')
            val host = if (authority.startsWith("[")) authority.substringBefore(']') + "]" else authority.substringBefore(':')
            return InterceptPolicy.site(host)
        }

        /** 사용자가 [web]을 눌렀다 (메인 스레드). */
        fun onTap(gate: SoundGate, web: WebView, prefs: Prefs) {
            apply(web, prefs, gate.tap(web.url.orEmpty()))
        }

        /**
         * 메인 프레임 요청이 나간다 (메인 스레드). 다른 사이트로 가는 길이면 새 문서가 뜨기 전에 미리 막는다:
         * 설정은 렌더러에 조금 늦게 닿아서, 옮겨 간 뒤(onPageStarted)에 바꾸면 새 문서의 첫 재생이 빠져나간다.
         */
        fun onRequest(gate: SoundGate, web: WebView, prefs: Prefs, url: String) {
            apply(web, prefs, gate.allows(url))
        }

        /** 메인 프레임 이동이 시작됐다 (메인 스레드). */
        fun onNavigate(gate: SoundGate, web: WebView, prefs: Prefs, url: String) {
            apply(web, prefs, gate.navigate(url))
        }

        private fun apply(web: WebView, prefs: Prefs, allow: Boolean) {
            // 데이터 절약의 "자동 재생 막기"를 켜면 누른 사이트라도 풀어 주지 않는다 (W30)
            val need = !(allow && prefs.soundAfterTouch) || prefs.dsNoAutoplay
            val s = web.settings
            if (s.mediaPlaybackRequiresUserGesture != need) s.mediaPlaybackRequiresUserGesture = need
        }
    }
}
