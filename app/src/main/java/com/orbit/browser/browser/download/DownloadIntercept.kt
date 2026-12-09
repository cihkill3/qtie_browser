package com.orbit.browser.browser.download

import android.content.Context
import android.net.Uri
import android.os.LocaleList
import android.util.Log
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import com.orbit.browser.BuildConfig
import com.orbit.browser.browser.DownloadPolicy
import com.orbit.browser.browser.IncognitoProfiles
import com.orbit.browser.browser.Tab
import com.orbit.browser.protect.ProtectController
import com.orbit.browser.util.UrlUtils
import java.io.ByteArrayInputStream
import java.io.FilterInputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicIntegerArray

/**
 * 선제 가로채기 (W20-5): 다운로드일 것 같은 요청을 WebView 대신 앱이 보낸다.
 *
 * WebView는 다운로드 응답을 앱에 넘기지 않고 주소만 알려 줘서(onDownloadStart) 앱이 같은 주소를 다시 요청해야 했다.
 * 한 번만 쓸 수 있는 주소는 그 두 번째 요청이 거부된다. 여기서는 첫 요청 자체를 앱이 한다.
 * - 응답이 파일이면: 연결을 쥔 채 [HeldDownload]로 넘기고 WebView에는 빈 응답(204)을 준다. 페이지는 그대로 남는다.
 * - 응답이 페이지면: 상태·헤더·본문을 그대로 WebView에 돌려준다. 3xx는 돌려줄 수 없어 앱이 따라가고,
 *   끝이 페이지면 그 주소로 옮겨 가는 작은 문서를 준다.
 * - 4xx·5xx·연결 오류면: 아무것도 하지 않은 것처럼 WebView가 직접 요청하게 한다(전과 같은 동작).
 * 쿠키는 그 탭의 쿠키 저장소에서 읽고 응답의 Set-Cookie를 되돌려 넣는다. 보호 연결 대상이면 앱 안 프록시를 거친다.
 * 요청 가로채기 스레드에서 부른다.
 */
object DownloadIntercept {

    sealed class Outcome {
        class Download(val held: HeldDownload) : Outcome()
        class Page(val response: WebResourceResponse) : Outcome()
    }

    private const val TAG = "OrbitDl"
    private const val MAX_HOPS = 8
    private const val CONNECT_MS = 12_000
    private const val READ_MS = 60_000
    private const val PREFS = "dl_intercept"
    private const val MAX_LEARNED = 200

    /** 0 앱이 보낸 요청, 1 파일, 2 페이지, 3 WebView로 되돌림, 4 보호 연결 프록시를 거친 연결. 진단·시험용. */
    private val counters = AtomicIntegerArray(5)

    fun stats(): String = "tried=" + counters.get(0) + " file=" + counters.get(1) + " page=" + counters.get(2) +
        " fallback=" + counters.get(3) + " proxied=" + counters.get(4) + " learned=" + synchronized(learned) { learned.keys.toList() }

    // ------------------------------------------------------------------ 받았던 주소 기억

    /** 열쇠([InterceptPolicy.learnKey]) → 파일 대신 페이지가 연달아 온 횟수. */
    private val learned = LinkedHashMap<String, Int>()
    private val unsaved = HashSet<String>()
    private var loaded = false

    private fun load(app: Context) {
        if (loaded) return
        loaded = true
        try {
            for (k in app.getSharedPreferences(PREFS, 0).getString("learned", "").orEmpty().split('\n')) if (k.isNotEmpty()) learned[k] = 0
        } catch (_: Throwable) { }
    }

    private fun save(app: Context) {
        try {
            app.getSharedPreferences(PREFS, 0).edit().putString("learned", learned.keys.filter { it !in unsaved }.joinToString("\n")).apply()
        } catch (_: Throwable) { }
    }

    /**
     * WebView가 다운로드로 알려 준 주소를 기억한다. 같은 곳(호스트+경로)으로 가는 다음 요청은 앱이 먼저 받는다:
     * 단서가 없어 처음에 실패한 일회용 주소도 다시 누르면 받을 수 있다. 시크릿 탭의 것은 파일에 남기지 않는다.
     */
    fun learn(context: Context, url: String, incognito: Boolean) {
        val u = try { Uri.parse(url) } catch (_: Throwable) { return }
        if (u.scheme != "http" && u.scheme != "https") return
        val host = u.host ?: return
        val path = u.path.orEmpty()
        if (InterceptPolicy.pageLike(path)) return
        val key = InterceptPolicy.learnKey(host, path)
        val app = context.applicationContext
        synchronized(learned) {
            load(app)
            learned.remove(key)
            learned[key] = 0
            if (incognito) unsaved.add(key) else unsaved.remove(key)
            while (learned.size > MAX_LEARNED) { val k = learned.keys.first(); learned.remove(k); unsaved.remove(k) }
            if (!incognito) save(app)
        }
    }

    fun clearLearned(context: Context) = synchronized(learned) {
        load(context.applicationContext)
        learned.clear(); unsaved.clear()
        save(context.applicationContext)
    }

    private fun isLearned(app: Context, host: String, path: String): Boolean = synchronized(learned) {
        load(app)
        learned.isNotEmpty() && learned.containsKey(InterceptPolicy.learnKey(host, path))
    }

    /** 기억한 주소에서 파일이 왔으면 횟수를 지우고, 페이지만 세 번 연달아 오면 잊는다(일반 페이지를 계속 대신 받지 않게). */
    private fun learnedResult(app: Context, url: String, file: Boolean) {
        val u = try { Uri.parse(url) } catch (_: Throwable) { return }
        val key = InterceptPolicy.learnKey(u.host ?: return, u.path.orEmpty())
        synchronized(learned) {
            val n = learned[key] ?: return
            if (file) learned[key] = 0
            else if (n + 1 >= 3) { learned.remove(key); unsaved.remove(key); save(app) }
            else learned[key] = n + 1
        }
    }

    // ------------------------------------------------------------------ download 속성 링크

    private val expected = LinkedHashMap<String, Long>()

    /** 이 시각까지만 [expected]를 들여다본다(요청마다 잠그지 않게). */
    @Volatile private var expectedUntil = 0L

    /** 페이지가 알려 준 "방금 눌린 download 속성 링크의 주소". 잠깐만 후보로 본다. */
    fun expect(url: String) {
        if (url.length > 2048 || !(url.startsWith("http://") || url.startsWith("https://"))) return
        synchronized(expected) {
            expected[url.substringBefore('#')] = android.os.SystemClock.elapsedRealtime()
            while (expected.size > 8) expected.remove(expected.keys.first())
            expectedUntil = android.os.SystemClock.elapsedRealtime() + 10_000
        }
    }

    private fun awaitExpected(url: String): Boolean {
        val end = android.os.SystemClock.elapsedRealtime() + 400
        while (true) {
            if (android.os.SystemClock.elapsedRealtime() <= expectedUntil && isExpected(url)) return true
            if (android.os.SystemClock.elapsedRealtime() >= end) return false
            try { Thread.sleep(25) } catch (_: InterruptedException) { return false }
        }
    }

    private fun isExpected(url: String): Boolean = synchronized(expected) {
        if (expected.isEmpty()) return false
        val t = expected[url.substringBefore('#')] ?: return false
        android.os.SystemClock.elapsedRealtime() - t < 10_000
    }

    // ------------------------------------------------------------------ 후보 판정

    /**
     * 이 요청을 앱이 대신 보낼 것인가. 이유("ext", "hint", "learned", "attr", "popup") 또는 null.
     * 요청마다 불리므로 싼 검사부터 한다: GET, http(s), 문서 이동(메인 프레임이거나 프레임 이동)만.
     * [popupFirst]는 새 창 탭의 첫 요청.
     */
    fun reason(context: Context, tab: Tab, request: WebResourceRequest, popupFirst: Boolean): String? {
        val method = request.method ?: "GET"
        val post = method.equals("POST", ignoreCase = true)
        if (!post && !method.equals("GET", ignoreCase = true)) return null
        val main = request.isForMainFrame
        val headers = request.requestHeaders
        val uri = request.url
        if (!main) {
            // 프레임 이동만(스크립트의 fetch·XHR은 페이지가 응답을 직접 쓴다)
            val accept = headers["Accept"]
            if (accept == null) {
                // 예외: download 속성 링크. WebView는 이것을 문서 이동이 아니라 Accept 없는 요청으로 보낸다.
                // 페이지의 "눌렸다" 알림이 요청보다 조금 늦게 올 수 있어 잠깐 기다린다(Accept 없는 요청은 드물다)
                if (post || headers.keys.any { it.equals("Range", ignoreCase = true) }) return null
                val host = uri.host ?: return null
                if (!InterceptPolicy.sameSite(UrlUtils.host(tab.pageUrl.ifEmpty { tab.mainFrameUrl }), host)) return null
                return if (awaitExpected(uri.toString())) "attr" else null
            }
            if (!accept.startsWith("text/html")) return null
        }
        val scheme = uri.scheme
        if (scheme != "http" && scheme != "https") return null
        val host = uri.host ?: return null
        val path = uri.path.orEmpty()
        val why = InterceptPolicy.urlReason(path, uri.encodedQuery.orEmpty())
            ?: when {
                InterceptPolicy.pageLike(path) -> null
                isLearned(context.applicationContext, host, path) -> "learned"
                post -> null
                isExpected(uri.toString()) -> "attr"
                popupFirst && InterceptPolicy.sameSite(UrlUtils.host(tab.popupOpenerUrl), host) -> "popup"
                else -> null
            } ?: return null
        if (headers.keys.any { it.equals("Range", ignoreCase = true) }) return null
        // 다른 사이트의 프레임에는 그 사이트 쿠키를 실어 보내지 않는다
        if (!main && !InterceptPolicy.sameSite(UrlUtils.host(tab.pageUrl.ifEmpty { tab.mainFrameUrl }), host)) return null
        return why
    }

    // ------------------------------------------------------------------ 요청

    private val SKIP_REQUEST = setOf(
        "cookie", "host", "connection", "content-length", "accept-encoding", "range", "if-none-match", "if-modified-since",
        "if-range", "proxy-authorization", "proxy-connection", "transfer-encoding", "te", "upgrade", "keep-alive",
    )
    private val SKIP_RESPONSE = setOf(
        "set-cookie", "set-cookie2", "content-type", "content-length", "content-encoding", "transfer-encoding", "connection",
        "keep-alive", "proxy-authenticate", "proxy-connection", "trailer", "upgrade",
    )

    class PostBody(val bytes: ByteArray, val contentType: String)

    /** 페이지가 알려 준 폼 값으로 POST 본문을 만든다. 파일이 든 폼과 모르는 인코딩은 null(앱이 대신 보내지 않는다). */
    fun postBody(form: PageDownloads.FormReply): PostBody? {
        if (form.hasFiles) return null
        return when (form.enctype.substringBefore(';').trim().lowercase()) {
            "", "application/x-www-form-urlencoded" ->
                PostBody(FormEncoder.encode(form.entries, form.charset).toByteArray(Charsets.ISO_8859_1), "application/x-www-form-urlencoded")
            "multipart/form-data" -> {
                val cs = try { java.nio.charset.Charset.forName(form.charset.ifBlank { "UTF-8" }) } catch (_: Exception) { Charsets.UTF_8 }
                val boundary = "----FormBoundary" + java.lang.Long.toHexString(java.security.SecureRandom().nextLong())
                val o = java.io.ByteArrayOutputStream()
                for ((k, v) in form.entries) {
                    val name = k.replace("\"", "%22").replace("\r", "%0D").replace("\n", "%0A")
                    o.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + name + "\"\r\n\r\n").toByteArray(cs))
                    o.write(v.toByteArray(cs))
                    o.write("\r\n".toByteArray(Charsets.ISO_8859_1))
                }
                o.write(("--" + boundary + "--\r\n").toByteArray(Charsets.ISO_8859_1))
                PostBody(o.toByteArray(), "multipart/form-data; boundary=" + boundary)
            }
            else -> null
        }
    }

    /**
     * 막아 둔 파일을 열려고 앱이 직접 받는다 (W32). 탭의 쿠키와 보호 연결을 쓰고 리다이렉트를 따라간다.
     * 2xx 응답(부르는 쪽이 닫는다) 또는 null. 메인 스레드에서 부르지 않는다.
     */
    internal fun get(context: Context, tab: Tab, url: String, referer: String?, userAgent: String?): HttpResp? {
        val app = context.applicationContext
        val cm = cookieStore(tab)
        val base = LinkedHashMap<String, String>()
        base["Accept"] = "*/*"
        if (!userAgent.isNullOrBlank()) base["User-Agent"] = userAgent
        if (!referer.isNullOrBlank()) base["Referer"] = referer
        val startOrigin = originOf(url)
        val topHost = UrlUtils.host(tab.pageUrl.ifEmpty { tab.mainFrameUrl })
        val block3p = try { com.orbit.browser.data.Prefs(app).blockThirdPartyCookies } catch (_: Throwable) { false }
        var u = url
        var hops = 0
        while (true) {
            val hopCm = if (block3p && !InterceptPolicy.sameSite(UrlUtils.host(u), topHost)) null else cm
            val r = open(app, u, base, hopCm, null, originOf(u) != startOrigin) { }
            for (v in r.all("Set-Cookie")) try { hopCm?.setCookie(u, v) } catch (_: Throwable) { }
            val code = r.code
            if (code in 301..303 || code == 307 || code == 308) {
                val loc = r.header("Location")?.trim()
                r.close()
                if (loc.isNullOrEmpty() || ++hops > MAX_HOPS) return null
                val next = try { URL(URL(u), loc).toString() } catch (_: Exception) { return null }
                if (!next.startsWith("http://") && !next.startsWith("https://")) return null
                u = next
                continue
            }
            if (code !in 200..299) { r.close(); return null }
            return r
        }
    }

    /** 요청이 실패한 것처럼 끝낸다(WebView가 오류 화면을 보인다). 이미 보낸 POST를 WebView가 한 번 더 보내지 않게 할 때 쓴다. */
    private fun failed(): Outcome = Outcome.Page(WebResourceResponse("text/plain", "utf-8", null))

    /**
     * [request]를 앱이 보낸다. null이면 WebView가 전과 같이 직접 요청한다.
     * POST는 [post](페이지가 알려 준 폼 값)가 있어야 한다. POST는 한 번 보낸 뒤에는 WebView에 되돌리지 않는다(두 번 제출 방지).
     */
    fun fetch(context: Context, tab: Tab, request: WebResourceRequest, why: String, post: PostBody? = null): Outcome? {
        val app = context.applicationContext
        counters.incrementAndGet(0)
        val cm = cookieStore(tab)
        val base = request.requestHeaders
        val start = request.url.toString()
        var url = start
        var hops = 0
        var body = post
        var sent = false
        var resp: HttpResp? = null
        val startOrigin = originOf(start)
        // 제3자 쿠키를 막는 설정이면, 프레임 요청이 리다이렉트로 다른 사이트에 닿았을 때 그 쿠키를 읽지도 쓰지도 않는다 (W21 H-6)
        val topHost = UrlUtils.host(tab.pageUrl.ifEmpty { tab.mainFrameUrl })
        val block3p = !request.isForMainFrame && try { com.orbit.browser.data.Prefs(app).blockThirdPartyCookies } catch (_: Throwable) { false }
        try {
            while (true) {
                sent = false
                val hopCm = if (block3p && !InterceptPolicy.sameSite(UrlUtils.host(url), topHost)) null else cm
                val r = open(app, url, base, hopCm, body, originOf(url) != startOrigin) { sent = true }
                resp = r
                for (v in r.all("Set-Cookie")) try { hopCm?.setCookie(url, v) } catch (_: Throwable) { }
                val code = r.code
                if (code in 301..303 || code == 307 || code == 308) {
                    val loc = r.header("Location")?.trim()
                    r.close(); resp = null
                    if (loc.isNullOrEmpty() || ++hops > MAX_HOPS) { counters.incrementAndGet(3); return null }
                    val next = try { URL(URL(url), loc).toString() } catch (_: Exception) { loc }
                    if (!next.startsWith("http://") && !next.startsWith("https://")) return redirect(next)
                    url = next
                    // 301·302·303 뒤는 GET, 307·308은 같은 본문으로 다시
                    if (code != 307 && code != 308) body = null
                    continue
                }
                val cd = r.header("Content-Disposition")
                val ct = r.header("Content-Type")
                if (code !in 200..299) {
                    // POST의 오류 응답은 그대로 보여 준다(WebView에 되돌리면 한 번 더 제출된다)
                    if (body != null) { resp = null; counters.incrementAndGet(2); return Outcome.Page(passThrough(r, ct)) }
                    r.close(); resp = null
                    return giveUp(hops, url, "http_" + code)
                }
                if (InterceptPolicy.classify(cd, ct) == InterceptPolicy.Verdict.DOWNLOAD) {
                    val mime = InterceptPolicy.mimeOf(ct).ifEmpty { null }
                    // 깨진 파일명(인코딩 없이 실린 EUC-KR 바이트): 머리를 원래 바이트로 한 번 더 읽는다 (W25-7).
                    // POST는 다시 보내지 않는다. 못 읽으면 "download" + 확장자.
                    val cdName = if (InterceptPolicy.garbled(cd) && body == null) {
                        val origin = originOf(url) != startOrigin
                        NameProbe.disposition(url) { hopUrl -> requestHeaders(app, hopUrl, base, if (block3p && !InterceptPolicy.sameSite(UrlUtils.host(hopUrl), topHost)) null else cm, null, origin || originOf(hopUrl) != startOrigin) } ?: cd
                    } else cd
                    val name = DownloadPolicy.fileName(url, cdName, mime)
                    val total = if (r.header("Content-Encoding") != null) -1L else r.header("Content-Length")?.trim()?.toLongOrNull() ?: -1L
                    val held = HeldDownload(
                        // POST로 받은 것은 주소만으로 다시 받을 수 없다(다시 시도 없음)
                        app, if (post != null) "" else start, url, name, mime, total, UrlUtils.host(url).ifEmpty { "?" }, tab.incognito,
                        referer = header(base, "Referer"), userAgent = header(base, "User-Agent"), resp = r,
                    )
                    resp = null
                    held.start()
                    counters.incrementAndGet(1)
                    learnedResult(app, start, true)
                    if (BuildConfig.DEBUG) Log.i(TAG, "intercept(" + why + ") file " + name + " hops=" + hops + " " + start.take(80))
                    return Outcome.Download(held)
                }
                counters.incrementAndGet(2)
                if (why == "learned") learnedResult(app, start, false)
                if (BuildConfig.DEBUG) Log.i(TAG, "intercept(" + why + ") page " + code + " hops=" + hops + " " + start.take(80))
                if (hops > 0) { r.close(); resp = null; return redirect(url) }
                resp = null
                return Outcome.Page(passThrough(r, ct))
            }
        } catch (t: Throwable) {
            resp?.close()
            if (body != null && sent) {
                counters.incrementAndGet(3)
                if (BuildConfig.DEBUG) Log.i(TAG, "intercept POST failed after send: " + t)
                return failed()
            }
            return giveUp(hops, url, t.javaClass.simpleName + ": " + t.message)
        }
    }

    /**
     * 받지 못했다. 첫 요청이면 WebView가 직접 요청한다. 리다이렉트를 이미 따라갔으면 첫 주소를 또 부르지 않게
     * 마지막 주소로 보낸다(그 주소는 WebView가 직접 요청한다).
     */
    private fun giveUp(hops: Int, url: String, why: String): Outcome? {
        counters.incrementAndGet(3)
        if (BuildConfig.DEBUG) Log.i(TAG, "intercept fallback hops=" + hops + " " + why + " " + url.take(80))
        return if (hops == 0) null else redirect(url)
    }

    private fun redirect(url: String): Outcome = Outcome.Page(
        WebResourceResponse(
            "text/html", "utf-8", 200, "OK", mapOf("Cache-Control" to "no-store"),
            ByteArrayInputStream(InterceptPolicy.redirectHtml(url).toByteArray(Charsets.UTF_8)),
        )
    )

    private fun passThrough(r: HttpResp, contentType: String?): WebResourceResponse {
        val headers = LinkedHashMap<String, String>()
        for ((k, v) in r.headers) {
            val lk = k.lowercase()
            if (lk in SKIP_RESPONSE || lk.startsWith("x-android-")) continue
            val old = headers[k]
            headers[k] = if (old == null) v else old + ", " + v
        }
        val body = object : FilterInputStream(r.body) {
            override fun close() { try { super.close() } catch (_: Throwable) { }; r.close() }
        }
        val message = r.message.filter { it in ' '..'~' }.ifBlank { "OK" }
        return WebResourceResponse(
            InterceptPolicy.mimeOf(contentType).ifEmpty { null }, InterceptPolicy.charsetOf(contentType), r.code, message, headers, body,
        )
    }

    private fun header(h: Map<String, String>, name: String): String? = h[name] ?: h.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value

    /** 그 탭이 쓰는 쿠키 저장소. 시크릿 탭은 그 세션의 것만(없으면 쿠키 없이). */
    private fun cookieStore(tab: Tab): CookieManager? = try {
        if (tab.incognito) IncognitoProfiles.sessionCookies() else CookieManager.getInstance()
    } catch (_: Throwable) { null }

    /** scheme://host:port (기본 포트는 채운다). 풀지 못하면 주소 그대로. */
    private fun originOf(url: String): String = try {
        val u = URL(url)
        u.protocol.lowercase() + "://" + u.host.lowercase() + ":" + (if (u.port > 0) u.port else u.defaultPort)
    } catch (_: Exception) { url }

    /**
     * [crossOrigin]: 리다이렉트로 처음 요청과 다른 출처에 닿았다. 브라우저처럼 인증 헤더는 넘기지 않고 Origin은 "null"로 보낸다 (W21 H-6).
     */
    private fun open(
        app: Context, url: String, base: Map<String, String>, cm: CookieManager?, body: PostBody?, crossOrigin: Boolean, onSend: () -> Unit,
    ): HttpResp {
        val u = URL(url)
        val headers = requestHeaders(app, url, base, cm, body, crossOrigin)
        val method = if (body != null) "POST" else "GET"

        val proxy = ProtectController.proxyOrNull()
        if (proxy != null && proxy.running && ProtectController.isProtected(u.host)) {
            counters.incrementAndGet(4)
            return MiniHttp.request(proxy.port, proxy.user, proxy.token, u, method, headers, body?.bytes, CONNECT_MS, READ_MS, onSend)
        }
        return openSystem(u, headers, body, onSend)
    }

    /** 앱이 대신 보내는 요청의 머리: 페이지가 보내려던 것에서 추리고 User-Agent·언어·쿠키를 채운다. */
    private fun requestHeaders(
        app: Context, url: String, base: Map<String, String>, cm: CookieManager?, body: PostBody?, crossOrigin: Boolean,
    ): List<Pair<String, String>> {
        val headers = ArrayList<Pair<String, String>>(base.size + 3)
        var hasUa = false
        var hasLang = false
        for ((k, v) in base) {
            val lk = k.lowercase()
            if (lk in SKIP_REQUEST || lk == "content-type" || (body == null && lk == "origin")) continue
            if (crossOrigin && lk == "authorization") continue
            if (lk == "user-agent") hasUa = true
            if (lk == "accept-language") hasLang = true
            headers.add(k to if (crossOrigin && lk == "origin") "null" else v)
        }
        if (!hasUa) headers.add("User-Agent" to WebSettings.getDefaultUserAgent(app))
        if (!hasLang) headers.add("Accept-Language" to acceptLanguage())
        val cookie = try { cm?.getCookie(url) } catch (_: Throwable) { null }
        if (!cookie.isNullOrBlank()) headers.add("Cookie" to cookie)
        if (body != null) headers.add("Content-Type" to body.contentType)
        return headers
    }

    private fun openSystem(u: URL, headers: List<Pair<String, String>>, body: PostBody?, onSend: () -> Unit): HttpResp {
        val c = u.openConnection() as HttpURLConnection
        try {
            c.instanceFollowRedirects = false
            c.useCaches = false
            c.connectTimeout = CONNECT_MS
            c.readTimeout = READ_MS
            for ((k, v) in headers) c.setRequestProperty(k, v)
            if (body != null) {
                c.requestMethod = "POST"
                c.doOutput = true
                c.setFixedLengthStreamingMode(body.bytes.size)
                c.connect()   // 여기까지 실패하면 아직 아무것도 보내지 않았다
                onSend()
                c.outputStream.use { it.write(body.bytes) }
            } else onSend()
            val code = c.responseCode
            val hs = ArrayList<Pair<String, String>>()
            for ((k, vs) in c.headerFields) if (k != null) for (v in vs) hs.add(k to v)
            return HttpResp(
                code, c.responseMessage.orEmpty(), hs,
                { if (code >= 400) c.errorStream ?: ByteArrayInputStream(ByteArray(0)) else c.inputStream }, { c.disconnect() },
            )
        } catch (t: Throwable) {
            c.disconnect()
            throw t
        }
    }

    private fun acceptLanguage(): String {
        val tags = LinkedHashSet<String>()
        val l = LocaleList.getDefault()
        for (i in 0 until l.size()) {
            val loc = l.get(i)
            if (loc.language.isEmpty()) continue
            if (loc.country.isNotEmpty()) tags.add(loc.language + "-" + loc.country)
            tags.add(loc.language)
        }
        if (tags.isEmpty()) return "en-US,en;q=0.9"
        tags.add("en-US"); tags.add("en")
        return tags.take(5).mapIndexed { i, t -> if (i == 0) t else t + ";q=0." + (9 - i).coerceAtLeast(1) }.joinToString(",")
    }
}
