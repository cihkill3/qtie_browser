package com.orbit.browser.browser

import android.os.Handler
import android.os.Looper
import android.os.Message
import android.os.SystemClock
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient

/**
 * 열지 않을 새 창의 주소만 알아낸다 (W20-1).
 *
 * window.open은 주소를 앱에 직접 주지 않고, 새 WebView가 그 주소로 이동하게 한다. 그래서 막은 팝업을
 * "열기"로 다시 열어 주려면 버릴 WebView를 잠깐 붙여 첫 이동 주소를 받아야 한다. 이 WebView는 네트워크를
 * 막고 JavaScript를 끈 채 주소만 받고 바로 없앤다.
 */
object PopupProbe {
    private const val GAP_MS = 1500L
    private const val WAIT_MS = 4000L
    private var busyUntil = 0L

    /**
     * @return false면 붙이지 못했다(연달아 열려는 경우 포함). 그때는 새 창을 그냥 거절한다.
     * [onUrl]은 메인 스레드에서 한 번 불린다. http(s) 주소를 못 얻으면 null.
     */
    fun capture(opener: WebView, incognito: Boolean, resultMsg: Message, onUrl: (String?) -> Unit): Boolean {
        val transport = resultMsg.obj as? WebView.WebViewTransport ?: return false
        val now = SystemClock.uptimeMillis()
        if (now < busyUntil) return false
        busyUntil = now + GAP_MS
        val w = try { WebView(opener.context) } catch (_: Throwable) { return false }
        // 새 창 WebView는 연 쪽과 같은 프로필이어야 한다
        if (incognito && IncognitoProfiles.attach(w) == null) {
            try { w.destroy() } catch (_: Throwable) { }
            return false
        }
        w.settings.javaScriptEnabled = false
        w.settings.blockNetworkLoads = true
        val main = Handler(Looper.getMainLooper())
        var done = false
        fun finish(url: String?) {
            if (done) return
            done = true
            main.removeCallbacksAndMessages(null)
            val ok = url?.takeIf { it.startsWith("http://") || it.startsWith("https://") }
            try { onUrl(ok) } catch (_: Throwable) { }
            main.post { try { w.stopLoading(); w.destroy() } catch (_: Throwable) { } }
        }
        w.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (request.isForMainFrame) finish(request.url.toString())
                return true
            }

            override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
                if (url != null && url != "about:blank") finish(url)
            }

            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                if (request.isForMainFrame) {
                    val u = request.url.toString()
                    main.post { finish(u) }
                }
                return WebResourceResponse("text/plain", "utf-8", java.io.ByteArrayInputStream(ByteArray(0)))
            }
        }
        return try {
            transport.webView = w
            resultMsg.sendToTarget()
            main.postDelayed({ finish(null) }, WAIT_MS)
            true
        } catch (_: Throwable) {
            try { w.destroy() } catch (_: Throwable) { }
            false
        }
    }
}
