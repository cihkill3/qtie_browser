package com.orbit.browser.browser.download

import com.orbit.browser.browser.DownloadPolicy
import com.orbit.browser.protect.ProtectController
import java.net.URL

/**
 * 깨진 파일 이름을 되살리려고 응답 머리를 원래 바이트로 한 번 더 읽는다 (W25-7).
 *
 * 옛 국내 서버는 Content-Disposition에 EUC-KR 바이트를 그대로 싣는다. WebView(DownloadListener)와 시스템
 * HttpURLConnection은 머리를 UTF-8로만 읽어 그 바이트를 U+FFFD로 바꿔 넘기므로 받은 문자열로는 이름을 알 수 없다.
 * 이름이 깨졌을 때만 같은 주소를 GET으로 다시 요청해 머리만 읽고 끊는다(본문은 받지 않는다). 머리는 UTF-8이 아니면
 * CP949로 읽는다([MiniHttp.decode]). POST 응답에는 쓰지 않는다(다시 보내면 두 번 제출된다).
 */
internal object NameProbe {
    private const val TIMEOUT_MS = 4000
    private const val MAX_HOPS = 4

    /**
     * [url]의 Content-Disposition. 못 읽었거나 여전히 깨져 있으면 null. 작업 스레드에서 부른다.
     * [headersFor]: 주소마다 보낼 요청 머리(쿠키·User-Agent·Referer). 리다이렉트를 따라갈 때 주소별로 다시 묻는다.
     */
    fun disposition(url: String, headersFor: (String) -> List<Pair<String, String>>): String? {
        var cur = url
        for (hop in 0..MAX_HOPS) {
            val u = try { URL(cur) } catch (_: Exception) { return null }
            if (!u.protocol.equals("http", ignoreCase = true) && !u.protocol.equals("https", ignoreCase = true)) return null
            val r = try {
                val proxy = ProtectController.proxyOrNull()
                if (proxy != null && proxy.running && ProtectController.isProtected(u.host)) {
                    MiniHttp.request(proxy.port, proxy.user, proxy.token, u, "GET", headersFor(cur), null, TIMEOUT_MS, TIMEOUT_MS)
                } else MiniHttp.direct(u, "GET", headersFor(cur), TIMEOUT_MS, TIMEOUT_MS)
            } catch (_: Throwable) { return null }
            try {
                val code = r.code
                if (code in 301..303 || code == 307 || code == 308) {
                    val loc = r.header("Location")?.trim().orEmpty()
                    if (loc.isEmpty()) return null
                    cur = try { URL(u, loc).toString() } catch (_: Exception) { return null }
                    continue
                }
                if (code !in 200..299) return null
                val cd = r.header("Content-Disposition") ?: return null
                return if (DownloadPolicy.garbled(cd)) null else cd
            } finally {
                r.close()
            }
        }
        return null
    }
}
