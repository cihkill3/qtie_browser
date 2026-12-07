package com.orbit.browser.browser.download

import com.orbit.browser.protect.ProtectProxy
import java.io.IOException
import java.io.InputStream
import java.net.URL

/** 보호 연결(앱 안 프록시)을 거치는 간단한 GET. 앱이 페이지 밖에서 직접 받는 작은 것(썸네일 등)에 쓴다 (W21 M-5). */
object ProtectedFetch {
    fun <T> get(proxy: ProtectProxy, url: URL, timeoutMs: Int, read: (InputStream) -> T): T {
        val headers = listOf("User-Agent" to (System.getProperty("http.agent") ?: "Mozilla/5.0"), "Accept" to "*/*")
        val r = MiniHttp.request(proxy.port, proxy.user, proxy.token, url, "GET", headers, null, timeoutMs, timeoutMs)
        try {
            if (r.code !in 200..299) throw IOException("http " + r.code)
            return read(r.body)
        } finally {
            r.close()
        }
    }
}
