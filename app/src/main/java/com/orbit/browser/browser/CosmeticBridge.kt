package com.orbit.browser.browser

import android.net.Uri
import android.util.Log
import android.webkit.JavascriptInterface
import android.webkit.WebView
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.WebMessageCompat
import androidx.webkit.WebViewCompat
import com.orbit.browser.adblock.AdblockService
import com.orbit.browser.data.Prefs
import org.json.JSONArray
import org.json.JSONObject
import java.lang.ref.WeakReference
import java.security.SecureRandom

/**
 * Sayfadaki betikle motor arasındaki tek köprü.
 *
 * İçerik betiği DOM'da gerçekten bulunan class/id değerlerini gönderir,
 * karşılığında yalnızca onlarla eşleşen genel kozmetik seçicilerin CSS'ini
 * alır. Bu yüzey bilinçli olarak tek yönlü ve salt hesaplama: sayfaya
 * tarayıcıya ait hiçbir yetenek açılmaz.
 *
 * Köprü **eşzamansızdır**. `@JavascriptInterface` metodu sayfanın betik iş
 * parçacığında çalışır; eskiden burada JSON ayrıştırma, kilit alma ve JNI
 * sorgusu yapılıp sonuç döndürülüyordu — yani sorgu bitene kadar sayfanın
 * betikleri ve dolayısıyla çizimi duruyordu. Bu, DOM değiştikçe saniyede
 * birkaç kez tekrarlandığı için kaydırma ve etkileşimde takılma olarak
 * hissediliyordu. Artık istek anında geri döner, iş arka planda yapılır ve
 * CSS sayfaya `window.__orbit.css()` ile itilir.
 */
class CosmeticBridge(
    private val adblock: AdblockService,
    private val prefs: Prefs
) {

    private fun isEnabled(): Boolean = prefs.adBlockEnabled && prefs.cosmeticFiltering

    /**
     * 프레임별 응답 통로 (G1 후속: iframe 요소 숨김).
     *
     * [requestGenericCss]의 답은 evaluateJavascript라 메인 프레임에만 갔고, iframe은 사이트 CSS와
     * 일반 숨김 시작 신호를 받지 못했다. WebMessageListener는 보낸 프레임에 그대로 답할 수 있어
     * iframe마다 자기 주소의 CSS·procedural·generic 여부와 class/id 일반 CSS를 받는다.
     *
     * 받는 글: JSON `{"t":"i","u":주소}`(iframe 시작, 메인 프레임은 무시 — WebViewClient가 처리)
     * 또는 `{"t":"g","c":[class],"i":[id]}`. 답: `{"css":..,"proc":..,"gen":bool}` 중 있는 것.
     * 차단·요소 숨김이 꺼졌거나 탭 주소가 사이트 예외면 답하지 않는다.
     */
    /** @return 통로를 넣었는가. 못 넣었으면 호출 쪽이 옛 통로([requestGenericCss])를 대신 넣는다. */
    fun install(web: WebView): Boolean {
        if (!WebViewFactory.Features.webMessageListener) return false
        return try {
            WebViewCompat.addWebMessageListener(web, CHANNEL, setOf("*"), object : WebViewCompat.WebMessageListener {
                override fun onPostMessage(
                    view: WebView,
                    message: WebMessageCompat,
                    sourceOrigin: Uri,
                    isMainFrame: Boolean,
                    replyProxy: JavaScriptReplyProxy
                ) {
                    onFrameMessage(view, message.data, isMainFrame, replyProxy)
                }
            })
            true
        } catch (t: Throwable) {
            Log.w(TAG, "요소 숨김 통로를 넣지 못함: ${t.message}")
            false
        }
    }

    private fun onFrameMessage(view: WebView, data: String?, isMainFrame: Boolean, reply: JavaScriptReplyProxy) {
        if (data == null || data.length > MAX_MESSAGE || !isEnabled()) return
        val pageHost = try { Uri.parse(view.url.orEmpty()).host.orEmpty() } catch (_: Throwable) { "" }
        if (pageHost.isNotEmpty() && prefs.isAllowlisted(pageHost)) return
        val msg = try { JSONObject(data) } catch (_: Exception) { return }
        when (msg.optString("t")) {
            "i" -> {
                if (isMainFrame) return
                val url = msg.optString("u")
                if (url.length > MAX_URL || !(url.startsWith("https://") || url.startsWith("http://"))) return
                val generic = prefs.genericCosmetic
                adblock.query {
                    val engine = adblock.engine
                    if (!engine.isValid()) return@query
                    val r = engine.cosmetic(url) ?: return@query
                    val out = JSONObject()
                    if (r.css.isNotEmpty()) out.put("css", r.css)
                    if (r.proceduralJson.length > 2) out.put("proc", r.proceduralJson)
                    out.put("gen", generic && !r.genericHide)
                    val text = out.toString()
                    adblock.postMain { try { reply.postMessage(text) } catch (_: Throwable) { } }
                }
            }
            "g" -> {
                val classes = toArray(msg.optJSONArray("c"))
                val ids = toArray(msg.optJSONArray("i"))
                if (classes.isEmpty() && ids.isEmpty()) return
                // 그 프레임의 주소에서 풀린 선택자(#@#)를 함께 넘긴다 (W21 H-5). 메인 프레임은 탭 주소를 쓴다.
                val frameUrl = msg.optString("u").takeIf { it.length <= MAX_URL && (it.startsWith("https://") || it.startsWith("http://")) }
                    ?: if (isMainFrame) view.url.orEmpty() else ""
                adblock.query {
                    val engine = adblock.engine
                    if (!engine.isValid()) return@query
                    val css = engine.classIdCss(classes, ids, if (frameUrl.isEmpty()) EMPTY else engine.cosmeticExceptions(frameUrl))
                    if (css.isEmpty()) return@query
                    val text = JSONObject().put("css", css).toString()
                    adblock.postMain { try { reply.postMessage(text) } catch (_: Throwable) { } }
                }
            }
        }
    }

    private fun toArray(arr: JSONArray?): Array<String> {
        if (arr == null) return EMPTY
        val n = minOf(arr.length(), MAX_NAMES)
        return Array(n) { arr.optString(it) }
    }

    /**
     * CSS'in itileceği görünüm. WebView yok edildikten sonra sırada bekleyen
     * bir sorgunun onu canlı tutmaması için zayıf referans.
     */
    @Volatile
    private var target: WeakReference<WebView>? = null

    fun attach(web: WebView) {
        target = WeakReference(web)
    }

    fun detach() {
        target = null
    }

    /**
     * 옛 WebView(프레임별 통로가 없는 경우)용. 통로를 넣을 수 있으면 이 통로는 등록하지 않는다 (W21 H-5).
     * 답이 메인 프레임에만 가고, 프레임 주소를 몰라 선택자 예외(#@#)는 적용하지 못한다.
     */
    @JavascriptInterface
    fun requestGenericCss(classesJson: String, idsJson: String) {
        if (!isEnabled() || classesJson.length + idsJson.length > MAX_MESSAGE) return
        adblock.query {
            val engine = adblock.engine
            if (!engine.isValid()) return@query
            val classes = parse(classesJson)
            val ids = parse(idsJson)
            if (classes.isEmpty() && ids.isEmpty()) return@query
            val css = engine.classIdCss(classes, ids, EMPTY)
            if (css.isEmpty()) return@query

            val js = "(function(){var o=window.__orbit;if(o)o.css(" +
                JSONObject.quote(css) + ");})();"
            adblock.postMain {
                target?.get()?.evaluateJavascript(js, null)
            }
        }
    }

    private fun parse(json: String): Array<String> = try {
        val arr = JSONArray(json)
        Array(minOf(arr.length(), MAX_NAMES)) { arr.optString(it) }
    } catch (_: Exception) {
        EMPTY
    }

    companion object {
        private const val TAG = "CosmeticBridge"
        private const val MAX_MESSAGE = 512 * 1024
        private const val MAX_URL = 4096
        private const val MAX_NAMES = 20000
        private val EMPTY = emptyArray<String>()

        /** 프로세스마다 바뀌는 통로 이름. orbit_cosmetic.js의 `__ORBIT_CHANNEL__` 자리에 들어간다. */
        val CHANNEL: String by lazy {
            val abc = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ"
            val r = SecureRandom()
            "_" + (1..14).map { abc[r.nextInt(abc.length)] }.joinToString("")
        }
    }
}
