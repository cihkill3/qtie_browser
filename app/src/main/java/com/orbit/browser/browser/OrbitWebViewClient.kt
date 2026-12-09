package com.orbit.browser.browser

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import com.orbit.browser.BuildConfig
import com.orbit.browser.adblock.AdblockService
import com.orbit.browser.adblock.RequestTypes
import com.orbit.browser.browser.download.AutoDownloads
import com.orbit.browser.browser.download.DownloadIntercept
import com.orbit.browser.browser.download.HeldDownload
import com.orbit.browser.browser.download.PageDownloads
import com.orbit.browser.data.Prefs
import com.orbit.browser.media.MediaPlaybackTracker
import com.orbit.browser.util.UrlUtils
import org.json.JSONObject

/**
 * Engelleme kararlarının verildiği yer.
 *
 * [shouldInterceptRequest] arka plan iş parçacıklarından ve saniyede yüzlerce
 * kez çağrılır; bu yüzden burada tahsis ve kilit en aza indirildi.
 */
class OrbitWebViewClient(
    private val context: Context,
    private val tab: Tab,
    private val adblock: AdblockService,
    private val prefs: Prefs,
    private val callbacks: Callbacks
) : WebViewClient() {

    interface Callbacks {
        fun onPageUrlChanged(tab: Tab, url: String)

        /** 이동이 확정될 때마다 (명세 7.3). 앱 기록 동기화용. */
        fun onHistoryUpdated(tab: Tab) {}
        fun onPageStarted(tab: Tab)
        fun onPageFinished(tab: Tab)
        fun onBlockedCountChanged(tab: Tab)
        fun onExternalIntent(uri: Uri): Boolean

        /** 메인 프레임에서 파일 주소로 이동 (다운로드 확인을 받는다). 메인 스레드. */
        fun onFileNavigation(tab: Tab, url: String) {}

        /**
         * 다운로드일 것 같은 요청을 앱이 먼저 보내도 되는가 (W20-5, [DownloadIntercept]). 받기 전 확인창이 있는 화면만 true.
         */
        val interceptsDownloads: Boolean get() = false

        /** 앱이 먼저 받은 응답이 파일이었다. 확인을 받아 [HeldDownload.accept] 또는 [HeldDownload.cancel]. 메인 스레드. */
        fun onHeldDownload(tab: Tab, held: HeldDownload) { held.cancel() }

        /**
         * 사용자 동작 없이 페이지(iframe 등)가 일으킨 다운로드다 (W32, [AutoDownloads]). true를 돌려주면 묻지 않고 막은 것이고
         * 화면이 알림 줄로 알린다. false면 전처럼 확인 창으로 간다(알릴 곳이 없는 화면). 메인 스레드.
         */
        fun onAutoDownload(tab: Tab, file: AutoDownloads.Blocked): Boolean = false

        /** 막아 둔 파일의 자리 표시를 사용자가 눌렀다 (W32). 메인 스레드. */
        fun onBlockedFileTapped(tab: Tab, url: String) {}

        /** 새 창의 첫 주소가 광고 팝업 규칙에 걸려 막았다. 탭을 닫고 알린다. 메인 스레드. */
        fun onPopupAdBlocked(tab: Tab) {}

        /** 아무 페이지도 열지 못한 새 창 탭이 외부 앱 등으로 끝났다. 탭을 닫는다. */
        fun onBlankPopupDone(tab: Tab) {}

        /**
         * 사용자 조작 없이(스크립트·자동 이동) 외부 앱으로 가려 한다. 바로 열지 않고 확인을 묻는다.
         * 기본: 막는다(웹앱 창 등 묻는 화면이 없는 곳).
         */
        fun onExternalIntentWithoutGesture(tab: Tab, uri: Uri): Boolean = true

        /**
         * WebView'in oluşturucu süreci öldü (çoğunlukla düşük bellekte
         * sistem öldürdü). [view] artık kullanılamaz; yalnızca hiyerarşiden
         * çıkarılıp yok edilmeli.
         */
        fun onRendererGone(tab: Tab, view: WebView)

        /** Ana belgenin sertifikası doğrulanamadı; sayfa açılmadı. */
        fun onMainFrameSslError(tab: Tab, url: String) {}

        /** HTTPS 우선 경고 화면에서 "뒤로"를 눌렀는데 돌아갈 기록이 없다 (W31). */
        fun onHttpsFirstBack(tab: Tab) {}
    }

    /** Son kozmetik enjeksiyonun adresi ve hazırlanmış betiği (ana iş parçacığı). */
    private var cosmeticUrl: String? = null
    private var cosmeticJs: String? = null

    /**
     * Engellenen istek için iptal yanıtı.
     *
     * Görseller için 1x1 saydam GIF dönerek sayfa düzeninin kaymasını engeller.
     * Diğer istekler için bilerek `null` gövdeli yanıt döner: `null` akış isteği
     * düşürür ve sayfa `onerror` görür. (Via'daki mantığın aynısı.)
     */
    private fun blockedResponse(request: WebResourceRequest, url: String, type: String): WebResourceResponse {
        val isImage = type == "image" || isImageRequest(request, url)
        return if (isImage) BLOCKED_IMAGE else BLOCKED
    }

    private fun isImageRequest(request: WebResourceRequest, url: String): Boolean {
        // Küçük harfe çevrilmiş kopya çıkarılmaz; uzantı yerinde karşılaştırılır.
        val path = request.url.path.orEmpty()
        for (ext in IMAGE_EXTENSIONS) {
            if (path.endsWith(ext, ignoreCase = true)) return true
        }
        return request.requestHeaders["Accept"]?.contains("image/") == true
    }

    /** Sayaçları işleyip iptal yanıtını döndürür. */
    private fun blockedFor(request: WebResourceRequest, url: String, type: String, pageUrl: String = ""): WebResourceResponse {
        adblock.onBlocked()
        tab.countBlocked()
        // redirect 리소스가 있으면 끊지 않고 대체 리소스를 준다 (W14, 명세 10.2)
        val redirect = if (pageUrl.isEmpty()) null
            else runCatching { adblock.engine.redirect(url, pageUrl, type, request.method ?: "GET") }.getOrNull()
        tab.noteBlocked(if (redirect != null) "$type→redirect" else type, url)
        if (redirect != null) {
            callbacks.onBlockedCountChanged(tab)
            return WebResourceResponse(redirect.mime, "utf-8", 200, "OK", REDIRECT_HEADERS, redirect.body.inputStream())
        }
        callbacks.onBlockedCountChanged(tab)
        if (BuildConfig.DEBUG) Log.d(TAG, "engellendi $url")
        return blockedResponse(request, url, type)
    }

    override fun shouldInterceptRequest(
        view: WebView,
        request: WebResourceRequest
    ): WebResourceResponse? {
        // 다른 앱이 건넨 파일의 사본 (W29): 차단·다운로드 판단보다 먼저 돌려준다. 그 주소가 아니면 null
        OpenedFiles.respond(context, request.url.toString(), request.isForMainFrame)?.let { return it }
        // HTTPS 우선 경고 화면 (W31): 앱이 만든 문서를 내준다. 이 호스트는 네트워크로 나가지 않는다
        if (request.url.host == HttpsFirst.ACTION_HOST) {
            val html = tab.httpsWarn?.html?.takeIf { request.url.path == HttpsFirst.WARN_PATH }
                ?: return WebResourceResponse("text/plain", "utf-8", 404, "Not Found", emptyMap(), java.io.ByteArrayInputStream(ByteArray(0)))
            return WebResourceResponse("text/html", "utf-8", 200, "OK", mapOf("Cache-Control" to "no-store"), html.byteInputStream())
        }
        val r = intercept(view, request)
        if (r != null || request.isForMainFrame) return r
        noteFrameRequest(request)
        // 막지 않은 프레임 이동(숨은 iframe으로 받는 다운로드): 후보면 앱이 먼저 받는다 (W20-5)
        return downloadFirst(request, false)?.response
    }

    /** 프레임의 문서 요청을 적어 둔다: 이 요청이 다운로드로 끝나면 사용자가 시작한 것인지 가린다 (W32). */
    private fun noteFrameRequest(request: WebResourceRequest) {
        if (!"GET".equals(request.method, ignoreCase = true)) return
        val accept = request.requestHeaders["Accept"] ?: return
        if (!accept.startsWith("text/html")) return
        val scheme = request.url.scheme
        if (scheme != "http" && scheme != "https") return
        tab.autoDl.onFrameRequest(request.url.toString(), request.hasGesture(), android.os.SystemClock.elapsedRealtime())
    }

    /**
     * 다운로드 후보 요청을 앱이 직접 보낸다 (W20-5). 파일이면 확인창으로 넘기고 빈 응답을, 페이지면 받은 응답을 돌려준다.
     * null이면 WebView가 직접 요청한다.
     */
    private fun downloadFirst(request: WebResourceRequest, popupFirst: Boolean): DownloadIntercept.Outcome.Page? {
        if (!callbacks.interceptsDownloads) return null
        val why = DownloadIntercept.reason(context, tab, request, popupFirst) ?: return null
        var post: DownloadIntercept.PostBody? = null
        if ("POST".equals(request.method, ignoreCase = true)) {
            // 본문은 WebView가 알려 주지 않는다: 폼을 보낸 페이지에 값을 물어 같은 본문을 만든다. 못 만들면 WebView가 보낸다
            post = askForm(request.url.toString())?.let { DownloadIntercept.postBody(it) } ?: return null
        }
        return when (val o = DownloadIntercept.fetch(context, tab, request, why, post)) {
            is DownloadIntercept.Outcome.Download -> {
                val held = o.held
                // 사용자가 시작하지 않은 프레임의 다운로드는 묻지 않고 막아 둔다 (W32). 쥔 응답은 버린다(열거나 받을 때 다시 요청)
                val start = request.url.toString()
                val auto = !request.isForMainFrame && post == null && tab.autoDl.isAuto(start, android.os.SystemClock.elapsedRealtime())
                mainHandler.post {
                    if (auto && callbacks.onAutoDownload(tab, AutoDownloads.Blocked(start, held.name, held.mime, held.total, null, held.userAgent))) held.cancel()
                    else callbacks.onHeldDownload(tab, held)
                }
                // 204: 이동을 끝내고 지금 페이지를 그대로 둔다. 다운로드 알림(onDownloadStart)도 오지 않는다
                DownloadIntercept.Outcome.Page(
                    WebResourceResponse("text/plain", "utf-8", 204, "No Content", null, java.io.ByteArrayInputStream(ByteArray(0)))
                )
            }
            is DownloadIntercept.Outcome.Page -> o
            null -> null
        }
    }

    /** 방금 [url]로 보낸 폼의 값을 그 페이지에 묻고 잠깐 기다린다. 요청 가로채기 스레드에서 부른다. */
    private fun askForm(url: String): PageDownloads.FormReply? {
        val latch = java.util.concurrent.CountDownLatch(1)
        val out = java.util.concurrent.atomic.AtomicReference<PageDownloads.FormReply?>()
        mainHandler.post {
            // 새 창으로 보낸 폼(target=_blank)은 연 탭의 페이지가 값을 갖고 있다
            val src = if (tab.isBlankPopup) tab.opener ?: tab else tab
            val pd = src.webView?.let { PageDownloads.of(it) }?.takeIf { it.ready }
            if (pd == null) latch.countDown() else pd.askForm(url) { out.set(it); latch.countDown() }
        }
        try { latch.await(1500, java.util.concurrent.TimeUnit.MILLISECONDS) } catch (_: InterruptedException) { }
        return out.get()
    }

    private fun intercept(view: WebView, request: WebResourceRequest): WebResourceResponse? {
        // Файловая навигация (.apk и пр.): сайты без Content-Disposition
        // (auroraoss.com отдаёт APK как octet-stream) не запускают системный
        // DownloadListener, а WebView отражал бы пустую страницу. Перехват
        // ЛЮБОЙ main-frame навигации на такой URL (клики, target=_blank,
        // редиректы) — скачивание через DownloadManager, навигация потреблена.
        // FIX P2-8 (W7 리뷰 12): 확장자만 보고 가로채지 않는다. 영상·음성은 재생되게 두고, 파일 주소는
        // 사용자가 연 메인 프레임 이동일 때만 다운로드 후보로 넘겨 확인을 받는다(뒤로·새로고침·복원 때 다시 받지 않음).
        // POST 응답이 다운로드로 오면 주소만으로는 다시 받을 수 없다: POST였는지 기억해 둔다 (W20-1)
        if ("POST".equals(request.method, ignoreCase = true)) tab.notePost(request.url.toString())
        // 새 창 탭의 첫 요청: 광고 팝업 규칙에 걸리면 열지 않는다 (W20-1, 예전에는 주소를 미리 알 때만 확인했다)
        val popupFirst = request.isForMainFrame && tab.popupPending
        if (popupFirst) {
            tab.popupPending = false
            val first = request.url.toString()
            val opener = tab.popupOpenerUrl
            val page = if (UrlUtils.isHttp(opener)) opener else "https://local.invalid/"
            val blocked = prefs.adBlockEnabled && UrlUtils.isHttp(first) &&
                runCatching { adblock.engine.blocks(first, page, "popup") }.getOrDefault(false)
            if (blocked) {
                mainHandler.post { callbacks.onPopupAdBlocked(tab) }
                return BLOCKED
            }
        }
        if (DownloadPolicy.interceptNavigation(request.url.toString(), request.isForMainFrame, request.hasGesture())) {
            val target = request.url.toString()
            mainHandler.post { callbacks.onFileNavigation(tab, target) }
            return WebResourceResponse(
                "application/octet-stream",
                "utf-8",
                200,
                "OK",
                null,
                java.io.ByteArrayInputStream(ByteArray(0))
            )
        }
        // `request.url` zaten çözümlenmiş bir `Uri`: metin ve ana bilgisayar
        // buradan bir kez okunur, aşağıdaki hiçbir adım adresi yeniden
        // ayrıştırmaz.
        val url = request.url.toString()
        val host = request.url.host
        // 7.3: POST로 연 기록 항목 표시. WebView 스택에는 요청 방식이 없어 여기서 기억한다.
        if (request.isForMainFrame) {
            tab.autoDl.onMainRequest(url, android.os.SystemClock.elapsedRealtime())
            // 다운로드 후보(일회용 주소일 수 있다)는 앱이 먼저 받는다 (W20-5). 파일이면 이 탭은 이동하지 않는다
            val first = downloadFirst(request, popupFirst)
            if (first != null && first.response.statusCode == 204) return first.response
            tab.noteMainFrameRequest(url, request.method)
            tab.mainFrameUrl = url
            // 다른 사이트로 가는 길이면 소리 있는 재생 허용을 미리 거둔다 (W20-7)
            view.post { SoundGate.onRequest(tab.sound, view, prefs, url) }
            if (first != null) return first.response
        }
        // Турбо: популярные CDN-библиотеки отдаются из локального кэша
        // (эффективное значение с учётом пер-сайт профиля). Özellik
        // kapalıyken tek bir `volatile` okumayla geçilir.
        if (prefs.libCacheAnywhere) {
            LibCache.match(context, prefs, url, host)?.let { return it }
        }
        // Kozmetik CSS isteğini yakala: Via'daki gibi <link> üzerinden
        // gelen CSS isteğine doğrudan stil yanıtı dönülür.
        if (url.endsWith(COSMETIC_CSS_PATH) && request.url.path == COSMETIC_CSS_PATH) {
            val pageUrl = tab.pageUrl
            val css = if (prefs.adBlockEnabled && prefs.cosmeticFiltering && pageUrl.isNotEmpty()) {
                adblock.engine.cosmetic(pageUrl)?.css.orEmpty()
            } else ""
            return WebResourceResponse(
                "text/css",
                "utf-8",
                200,
                "OK",
                CSS_HEADERS,
                css.toByteArray().inputStream()
            )
        }

        // Denetimler ucuzdan pahalıya sıralı: alan okumaları önce, motor en son.

        // Ana çerçeve hiçbir zaman engellenmez: gezinmeyi tamamen kırar.
        if (request.isForMainFrame) return null
        if (!prefs.adBlockEnabled) return null

        val pageUrl = tab.pageUrl.ifEmpty { tab.mainFrameUrl }
        if (pageUrl.isEmpty()) return null
        // 사이트 예외: onPageStarted 전이면 allowlisted가 아직 이전 페이지 값일 수 있어 주소로 다시 본다
        if (tab.allowlisted || (tab.pageUrl.isEmpty() && prefs.isAllowlisted(UrlUtils.host(pageUrl)))) return null

        if (!UrlUtils.isHttp(url)) return null

        val type = RequestTypes.of(request, url)

        // Hızlı yol: kuralların dörtte üçü tek bir ana bilgisayar adından
        // ibaret ve bunlar sıralı bir dizide ikili aramayla yanıtlanıyor —
        // JNI sınırı geçilmiyor, adres ayrıştırılmıyor, motorun global
        // kilidi alınmıyor. Tablo motor hazır olmadan önce kurulduğu için
        // soğuk açılışta da engelleme çalışır.
        if (host != null && adblock.hosts.blocks(host)) {
            return blockedFor(request, url, type, pageUrl)
        }

        // Aynı sayfa aynı adresi çoğu kez birden fazla ister; tekrarlar
        // motora hiç gitmez.
        val cache = adblock.decisions
        val method = request.method ?: "GET"
        val cached = cache.get(url, pageUrl, type, method)
        val gen = cache.generation
        val blocked = if (cached != null) {
            cached
        } else {
            // `blocks` motor yoksa da güvenli biçimde false döner; ayrıca
            // `isValid` sorgusu yapmak kilidi istek başına ikinci kez almak
            // demekti.
            adblock.engine.blocks(url, pageUrl, type, method).also {
                cache.put(url, pageUrl, type, method, it, gen)
            }
        }

        if (!blocked) return null
        return blockedFor(request, url, type, pageUrl)
    }

    /**
     * Android 8+ WebView'in oluşturucusu ayrı süreçte çalışır (SM-G530FZ'de
     * de: `sandboxed_process`, ~110 MB). 1 GB'lık cihazda düşük bellek
     * katili onu sık sık öldürür. Bu metot ezilmeden `false` dönerse sistem
     * uygulamanın kendisini de sonlandırıyordu: sayfa öldüğünde tarayıcı
     * çöküyordu. Artık sekme yerinde kalır, WebView'i bırakılır.
     */
    @android.annotation.TargetApi(26)
    override fun onRenderProcessGone(
        view: WebView,
        detail: android.webkit.RenderProcessGoneDetail
    ): Boolean {
        Log.w(
            TAG,
            "oluşturucu öldü: çöktü=${detail.didCrash()}, " +
                "öncelik=${detail.rendererPriorityAtExit()}, ${tab.pageUrl}"
        )
        callbacks.onRendererGone(tab, view)
        return true
    }

    /**
     * Sertifika hatasında yükleme iptal edilir (varsayılan davranış). Eskiden
     * kullanıcıya hiçbir şey söylenmiyor, sayfa sessizce boş kalıyordu. Android
     * 7'den eski cihazların sertifika deposu Let's Encrypt (ISRG Root X1) gibi
     * yeni kökleri tanımadığı için bu, o cihazlarda sık görülüyor. Yalnızca
     * açılmaya çalışılan sayfanın kendisi için bildirilir; alt kaynaklar sessiz.
     */
    override fun onReceivedSslError(
        view: WebView,
        handler: android.webkit.SslErrorHandler,
        error: android.net.http.SslError
    ) {
        handler.cancel()
        val url = error.url.orEmpty()
        // HTTPS 우선 (W31): https로 올려 본 문서의 인증서가 맞지 않는다 → 경고 화면에서 고른다
        val t = tab.httpsTry
        if (t != null && HttpsFirst.hostOf(url) == HttpsFirst.hostOf(t.httpsUrl)) { HttpsFirstNav.fail(tab, view); return }
        val expected = tab.pendingUrl ?: tab.pageUrl
        if (url.isNotEmpty() && (url == expected || UrlUtils.host(url) == UrlUtils.host(expected) &&
                UrlUtils.host(url).isNotEmpty() && tab.pageUrl.isEmpty())
        ) {
            callbacks.onMainFrameSslError(tab, url)
        }
    }

    /** HTTPS 우선 (W31): https로 올려 본 문서를 열지 못했다. 이름을 못 찾았거나 인터넷이 끊긴 것은 https 탓이 아니므로 기본 오류 화면에 맡긴다. */
    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: android.webkit.WebResourceError) {
        if (request.isForMainFrame && tab.httpsTry != null) {
            val d = error.description?.toString().orEmpty()
            if (error.errorCode == ERROR_HOST_LOOKUP || d.contains("ERR_NAME_NOT_RESOLVED") || d.contains("ERR_INTERNET_DISCONNECTED")) {
                HttpsFirstNav.cancel(tab)
            } else {
                HttpsFirstNav.fail(tab, view, errorShown = true, failedUrl = request.url?.toString())
                return
            }
        }
        super.onReceivedError(view, request, error)
    }

    /** 경고 화면의 버튼. "계속"은 이 탭에 띄운 화면의 값(nonce)이 맞을 때만 듣는다. */
    private fun httpsFirstAction(view: WebView, uri: Uri) {
        when (uri.path) {
            "/continue" -> {
                val w = tab.httpsWarn ?: return
                if (uri.getQueryParameter("n") != w.nonce) return
                val h = HttpsFirst.hostOf(w.httpUrl)
                HttpsFirst.allowSession(h)
                if (!tab.incognito) com.orbit.browser.protect.ProtectHosts.normalize(h)?.let { prefs.httpAllow = (prefs.httpAllow + it).distinct() }
                // 경고 화면을 기록에 남기지 않게 그 자리에서 바꾼다.
                // 새 문서가 그려질 때까지 WebView는 앞 화면을 그대로 보여 준다: 느린 사이트에서는 누른 뒤에도 경고가 몇 초씩 남았다 (W32).
                // 경고 내용을 먼저 지우고(빈 화면 + 진행 막대), 그 화면이 한 번 그려진 뒤에 이동한다.
                if (view.settings.javaScriptEnabled) view.evaluateJavascript(
                    "(function(){var u=" + JSONObject.quote(w.httpUrl) + ",d=false;function go(){if(d)return;d=true;location.replace(u);}" +
                        "try{document.body.innerHTML='';}catch(e){}" +
                        "try{requestAnimationFrame(function(){requestAnimationFrame(go);});}catch(e){}setTimeout(go,250);})()", null
                )
                else view.loadUrl(w.httpUrl)
            }
            "/back" -> if (view.canGoBack()) view.goBack() else callbacks.onHttpsFirstBack(tab)
        }
    }

    /** 경고 화면은 앱이 넣은 문서다: 주소로는 원래 http 주소를 보인다. */
    private fun shownUrl(url: String): String =
        if (url.startsWith("https://" + HttpsFirst.ACTION_HOST + "/")) tab.httpsWarn?.httpUrl ?: url else url

    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
        val uri = request.url
        val scheme = uri.scheme?.lowercase()
        if (request.isForMainFrame) {
            if (scheme == "https" && uri.host == HttpsFirst.ACTION_HOST && uri.path != HttpsFirst.WARN_PATH) { httpsFirstAction(view, uri); return true }
            val s = uri.toString()
            // 경고 화면을 기다리는 사이에 페이지가 다른 곳으로 간다 (W35 리뷰): 기다리던 것을 버린다. 경고 화면 자신(오류 화면에서 바꿔 넣는 이동)은 뺀다
            if (tab.httpsWarnPending != null && !(scheme == "https" && uri.host == HttpsFirst.ACTION_HOST)) HttpsFirstNav.cancelPending(tab)
            val t = tab.httpsTry
            if (scheme == "http") {
                if (t != null && request.isRedirect && HttpsFirst.hostOf(s) == HttpsFirst.hostOf(t.httpUrl)) {
                    // https로 열었더니 서버가 http로 돌려보냈다: https를 지원하지 않는 것으로 본다
                    view.stopLoading()
                    HttpsFirstNav.fail(tab, view)
                    return true
                }
                val up = HttpsFirstNav.begin(tab, view, prefs, s)
                if (up != s) {
                    val headers = HashMap<String, String>()
                    request.requestHeaders?.get("Referer")?.let { headers["Referer"] = it }
                    view.loadUrl(up, headers)
                    return true
                }
            } else if (t != null && !request.isRedirect) {
                // 기다리는 동안 다른 곳으로 간다: 앞의 시도는 버린다
                HttpsFirstNav.cancel(tab)
            }
        }
        val decision = externalDecision(scheme, request.isForMainFrame, request.hasGesture())
        if (decision != ExternalDecision.WEBVIEW) {
            android.util.Log.d("OrbitExt", "$decision scheme=$scheme main=${request.isForMainFrame} gesture=${request.hasGesture()}")
        }
        // 리다이렉트로 사이트가 바뀌는 길에는 요청 가로채기가 다시 불리지 않는다 (W20-7)
        if (decision == ExternalDecision.WEBVIEW && request.isForMainFrame) SoundGate.onRequest(tab.sound, view, prefs, uri.toString())
        val handled = when (decision) {
            ExternalDecision.WEBVIEW -> false
            ExternalDecision.BLOCK -> true
            ExternalDecision.ASK -> callbacks.onExternalIntentWithoutGesture(tab, uri)
            ExternalDecision.OPEN -> callbacks.onExternalIntent(uri)
        }
        // 새 창이 외부 앱 주소(또는 막힌 주소)로만 가고 끝났으면 빈 탭을 남기지 않는다 (W20-1)
        if (handled && request.isForMainFrame && tab.isBlankPopup) callbacks.onBlankPopupDone(tab)
        return handled
    }


    /** 보호 연결 프록시(W16)의 인증 요청이면 토큰으로 답한다. 그 밖의 인증은 기본 동작(취소). */
    override fun onReceivedHttpAuthRequest(view: WebView, handler: android.webkit.HttpAuthHandler, host: String?, realm: String?) {
        val cred = com.orbit.browser.protect.ProtectController.credentialsFor(host, realm)
        if (cred != null) { handler.proceed(cred.first, cred.second); return }
        super.onReceivedHttpAuthRequest(view, handler, host, realm)
    }

    override fun onPageStarted(view: WebView, url0: String, favicon: Bitmap?) {
        val url = shownUrl(url0)
        // 경고 화면이 열리기 시작했으면 기다리던 것은 끝났다. 다른 페이지가 열리기 시작했으면 기다리던 경고 화면을 버린다 (W35 리뷰)
        if (url !== url0) HttpsFirstNav.cancelPending(tab) else HttpsFirstNav.onPageStarted(tab, url0)
        // "about:blank" başlangıç ekranının taşıyıcısıdır, gerçek gezinme değil.
        if (url != BLANK) tab.isHome = false
        // Taban rengi belgeye göre: başlangıç ekranında tema zemini, gerçek
        // sayfada beyaz (karartma açık değilse). Bkz. `applyBaseBackground`.
        WebViewFactory.applyBaseBackground(view, prefs, blank = url == BLANK)
        tab.pageUrl = url
        // 소리 있는 재생 허용은 사용자가 누른 사이트 안에서만 (W20-7)
        SoundGate.onNavigate(tab.sound, view, prefs, url)
        // Bekleyen adres yalnızca `pageUrl` boşken adres çubuğuna
        // düşer; gerçek gezinme başladığına göre artık gereksiz.
        tab.pendingUrl = null
        tab.blockedOnPage = 0
        tab.autoDl.onDocument()
        // Yeni belge: eski belgenin ses veren çerçeveleri artık yok.
        MediaPlaybackTracker.reset(view)
        tab.allowlisted = prefs.isAllowlisted(UrlUtils.host(url))
        callbacks.onPageUrlChanged(tab, url)
        callbacks.onPageStarted(tab)
        injectCosmetic(view, url)
    }

    /** 새 문서의 첫 화면이 준비됐다: 화면을 한 번 다시 그리게 한다 (W32, 휴대폰에서 앞 화면이 남아 있다가 화면을 누르면 바뀐 사례). */
    override fun onPageCommitVisible(view: WebView, url: String) {
        view.postInvalidateOnAnimation()
    }

    override fun onPageFinished(view: WebView, url0: String) {
        val url = shownUrl(url0)
        HttpsFirstNav.replaceError(tab, view)
        tab.pageUrl = url
        callbacks.onPageUrlChanged(tab, url)
        callbacks.onPageFinished(tab)
        // Belge başında enjeksiyon desteklenmiyorsa ikinci deneme burada olur.
        injectCosmetic(view, url)
    }

    override fun doUpdateVisitedHistory(view: WebView, url0: String, isReload: Boolean) {
        val url = shownUrl(url0)
        // HTTPS 우선 (W31): 문서가 열리기 시작했다 → 올리기 성공
        if (tab.httpsTry != null) HttpsFirstNav.cancel(tab)
        callbacks.onHistoryUpdated(tab)
        // Tek sayfalık uygulamalarda adres yalnızca burada değişir.
        if (url != tab.pageUrl) {
            tab.pageUrl = url
            tab.allowlisted = prefs.isAllowlisted(UrlUtils.host(url))
            callbacks.onPageUrlChanged(tab, url)
            injectCosmetic(view, url)
        }
    }

    /**
     * Sayfaya özel gizleme CSS'i, prosedürel filtreler ve genel kozmetik
     * taramasının açılışı. Betiğin kendisi `WebViewFactory` tarafından
     * belge başında yüklenir.
     *
     * Aynı adres için üç kez çağrılabiliyor (belge başı, sayfa sonu, tek
     * sayfalık uygulamada adres değişimi). Motor sorgusu ve — asıl pahalı
     * kısım — yüz kilobaytı bulabilen CSS'in JSON'a kaçışlanması bu yüzden
     * adres başına bir kez yapılır, sonraki çağrılar hazır metni kullanır.
     * Betiğin kendisi zaten tekrar uygulamaya karşı korumalı.
     */
    private fun injectCosmetic(view: WebView, url: String) {
        if (!prefs.adBlockEnabled || !prefs.cosmeticFiltering) return
        if (!UrlUtils.isHttp(url) || tab.allowlisted) return

        val cached = if (url == cosmeticUrl) cosmeticJs else null
        val js = cached ?: buildCosmeticJs(url)?.also {
            cosmeticUrl = url
            cosmeticJs = it
        } ?: return

        view.evaluateJavascript(js, null)
    }

    private fun buildCosmeticJs(url: String): String? {
        val result = adblock.engine.cosmetic(url) ?: return null
        val generic = prefs.genericCosmetic && !result.genericHide
        val hasCss = result.css.isNotEmpty()
        val hasProcedural = result.proceduralJson.length > 2

        if (!hasCss && !hasProcedural && !generic) return null

        val uri = Uri.parse(url)
        val host = uri.host.orEmpty()
        val scheme = uri.scheme ?: "https"

        return buildString {
            append("(function(){var o=window.__orbit;if(!o)return;")
            if (hasCss && host.isNotEmpty()) {
                // Via'nın numarası: 26 KB CSS dizgisini JS olarak V8'e yollamak yerine
                // bir <link> öğesi enjekte edip shouldInterceptRequest'in /orbit_inject_blocker.css
                // isteğini yakalamasını sağlıyoruz. Native Blink CSS parser çalışır.
                append("if(!document.getElementById('__orbit_css')){")
                append("var l=document.createElement('link');l.id='__orbit_css';l.rel='stylesheet';")
                append("l.href='").append(scheme).append("://").append(host).append("/orbit_inject_blocker.css';")
                append("(document.head||document.documentElement).appendChild(l);}")
            }
            if (hasProcedural) {
                append("o.procedural(").append(JSONObject.quote(result.proceduralJson)).append(");")
            }
            append("o.generic(").append(generic).append(");")
            append("})();")
        }
    }

    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())

    private companion object {
        const val BLANK = "about:blank"

        const val TAG = "OrbitBlock"
        const val COSMETIC_CSS_PATH = "/orbit_inject_blocker.css"

        private val IMAGE_EXTENSIONS =
            arrayOf(".png", ".jpg", ".jpeg", ".gif", ".webp", ".svg", ".ico")

        private val CSS_HEADERS = mapOf(
            "Access-Control-Allow-Origin" to "*",
            "Cache-Control" to "no-store, no-cache"
        )

        /** Engellenen görsel yanıtlarının ortak başlıkları; istek başına harita kurulmaz. */
        private val IMAGE_HEADERS = mapOf("Access-Control-Allow-Origin" to "*")

        /** Bütün engellemelerde paylaşılan iptal yanıtı; gövdesi yok. */
        val BLOCKED = WebResourceResponse("text/plain", "utf-8", null)

        /** redirect 리소스는 다른 출처 스크립트·XHR가 읽을 수 있어야 한다 (W14). */
        val REDIRECT_HEADERS = mapOf("Access-Control-Allow-Origin" to "*", "Cache-Control" to "no-store")

        /** Görsel engellemeleri için paylaşılan 1x1 saydam GIF yanıtı. */
        private val GIF_1X1 = byteArrayOf(
            0x47, 0x49, 0x46, 0x38, 0x39, 0x61, 0x01, 0x00, 0x01, 0x00,
            0x80.toByte(), 0x00, 0x00, 0xff.toByte(), 0xff.toByte(), 0xff.toByte(),
            0x00, 0x00, 0x00, 0x21.toByte(), 0xf9.toByte(), 0x04, 0x01, 0x00,
            0x00, 0x00, 0x00, 0x2c, 0x00, 0x00, 0x00, 0x00, 0x01, 0x00,
            0x01, 0x00, 0x00, 0x02, 0x02, 0x44, 0x01, 0x00, 0x3b
        )

        /** Akış tüketildiği için yanıt nesnesi her seferinde yeni; başlıklar ve gövde paylaşılır. */
        val BLOCKED_IMAGE: WebResourceResponse
            get() = WebResourceResponse(
                "image/gif",
                "utf-8",
                200,
                "OK",
                IMAGE_HEADERS,
                GIF_1X1.inputStream()
            )
    }
}
