package com.orbit.browser.data

import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager

/**
 * 쿠키 지우기 (W35 리뷰): WebView의 쿠키 지우기·쓰기는 끝남 알림이 따로 온다. 알림을 받은 뒤에 저장 파일에 쓰고(flush)
 * 다음 일을 한다 — 기다리지 않으면 방금 지운 쿠키가 저장 파일에 남아 목록에 다시 보일 수 있다.
 * 메인 스레드에서 부르고, [then]도 메인 스레드에서 한 번 불린다. 알림이 오지 않아도 [TIMEOUT_MS] 뒤에는 넘어간다.
 */
object CookieClear {
    const val TIMEOUT_MS = 3000L
    private val main = Handler(Looper.getMainLooper())

    private fun finish(cm: CookieManager, then: () -> Unit): Runnable {
        val once = Once {
            try { cm.flush() } catch (_: Throwable) { }
            then()
        }
        return Runnable { once.fire() }
    }

    /** [cm]의 모든 쿠키. */
    fun all(cm: CookieManager, then: () -> Unit = {}) {
        val done = finish(cm, then)
        try {
            cm.removeAllCookies { main.post(done) }
        } catch (_: Throwable) {
            main.post(done)
            return
        }
        main.postDelayed(done, TIMEOUT_MS)
    }

    /** [sets]의 (주소, Set-Cookie 값)을 모두 넣는다(만료시켜 지우는 데 쓴다). 넣을 것이 없으면 [then]을 바로 부른다. */
    fun set(cm: CookieManager, sets: List<Pair<String, String>>, then: () -> Unit) {
        if (sets.isEmpty()) { then(); return }
        val done = finish(cm, then)
        val count = Countdown(sets.size) { done.run() }
        for ((url, value) in sets) {
            try {
                cm.setCookie(url, value) { main.post { count.tick() } }
            } catch (_: Throwable) {
                main.post { count.tick() }
            }
        }
        main.postDelayed(done, TIMEOUT_MS)
    }
}
