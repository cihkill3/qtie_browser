package com.orbit.browser.ui

import android.view.View
import android.webkit.CookieManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.appcompat.app.AlertDialog
import com.orbit.browser.BuildConfig
import com.orbit.browser.R
import com.orbit.browser.browser.IncognitoProfiles
import com.orbit.browser.browser.Tab
import com.orbit.browser.browser.download.DownloadIntercept
import com.orbit.browser.browser.DownloadPolicy
import com.orbit.browser.browser.download.DownloadRecord
import com.orbit.browser.browser.download.DownloadStore
import com.orbit.browser.browser.download.Downloads
import com.orbit.browser.browser.download.HeldDownload
import com.orbit.browser.browser.download.PageDownloads
import com.orbit.browser.util.UrlUtils

/**
 * 다운로드 한 건의 흐름: 파일명·출처·크기 확인 → 종류에 맞게 받기 → 끝나면 알림 (명세 5.10).
 * 탭 화면(MainActivity)과 웹앱 창(WebappActivity)이 같이 쓴다 (W20-8: 웹앱 창은 확인 없이 주소로만 받았다).
 */
class DownloadFlow(private val activity: ComponentActivity, private val host: Host) {

    interface Host {
        /** 끝났다는 알림(Snackbar)을 붙일 뷰. */
        val noticeRoot: View

        /** 새 창이 다운로드로만 끝났다: 빈 탭을 닫고 연 탭으로 돌아간다 (탭 화면만). */
        fun closeBlankPopup(tab: Tab) {}

        /** 다운로드 목록 화면을 연다. */
        fun openDownloads()
    }

    /** 떠 있는 확인창. 화면이 닫힐 때 같이 닫아, 쥐고 있던 응답을 바로 버린다 (W21 M-2). */
    private var dialog: AlertDialog? = null

    /** 화면이 닫힌다(onDestroy). 확인창이 떠 있으면 닫는다: 닫히면서 쥐고 있던 응답이 취소된다. */
    fun close() {
        try { dialog?.takeIf { it.isShowing }?.dismiss() } catch (_: Throwable) { }
        dialog = null
    }

    private var lastAskUrl: String? = null
    private var lastAskAt = 0L

    private fun toast(text: String) = Toast.makeText(activity, text, Toast.LENGTH_SHORT).show()

    /**
     * 다운로드 (FIX P2-8): 파일명·출처·크기 확인 → 탭의 쿠키·Referer와 함께 등록 → 결과 안내.
     * 시크릿 탭은 그 세션 프로필의 쿠키를 쓴다.
     */
    fun start(
        tab: Tab?,
        url: String,
        userAgent: String?,
        contentDisposition: String?,
        mimeType: String?,
        size: Long,
        held: HeldDownload? = null,
    ) = start(tab, url, userAgent, contentDisposition, mimeType, size, held, probed = false)

    private fun start(
        tab: Tab?,
        url: String,
        userAgent: String?,
        contentDisposition: String?,
        mimeType: String?,
        size: Long,
        held: HeldDownload?,
        probed: Boolean,
    ) {
        if (!probed) {
            // 파일 주소 가로채기와 DownloadListener가 같은 주소로 연달아 오면 확인창이 두 번 떴다 (W20-1)
            val nowMs = android.os.SystemClock.uptimeMillis()
            if (url == lastAskUrl && nowMs - lastAskAt < 3000) { held?.cancel(); return }
            lastAskUrl = url; lastAskAt = nowMs
            if (BuildConfig.DEBUG) android.util.Log.i("OrbitDl", "download event url=" + url.take(80) + " mime=" + mimeType + " cd=" + contentDisposition)
            // WebView가 넘긴 파일 이름이 깨졌다(인코딩 없이 실린 EUC-KR 바이트): 응답 머리를 원래 바이트로 다시 읽어 온 뒤
            // 이어 간다 (W25-7). POST 응답은 다시 요청하지 않는다(페이지 안에서 다시 받을 때 이름을 읽는다).
            if (held == null && DownloadPolicy.garbled(contentDisposition) && UrlUtils.isHttp(url) && tab?.postedRecently(url) != true) {
                val incog = tab?.incognito == true
                val ua = userAgent ?: tab?.webView?.settings?.userAgentString
                val ref = (if (tab != null && tab.isBlankPopup) tab.popupOpenerUrl.ifEmpty { tab.opener?.pageUrl.orEmpty() } else tab?.pageUrl.orEmpty())
                    .takeIf { UrlUtils.isHttp(it) }
                Downloads.io.execute {
                    val cd = try {
                        com.orbit.browser.browser.download.NameProbe.disposition(url) { u ->
                            val hs = ArrayList<Pair<String, String>>(4)
                            if (!ua.isNullOrBlank()) hs.add("User-Agent" to ua)
                            hs.add("Accept" to "*/*")
                            val cm = try { if (incog) IncognitoProfiles.sessionCookies() else CookieManager.getInstance() } catch (_: Throwable) { null }
                            val c = try { cm?.getCookie(u) } catch (_: Throwable) { null }
                            if (!c.isNullOrBlank()) hs.add("Cookie" to c)
                            if (ref != null) hs.add("Referer" to ref)
                            hs
                        }
                    } catch (_: Throwable) { null }
                    if (BuildConfig.DEBUG) android.util.Log.i("OrbitDl", "name probe " + (if (cd != null) "ok" else "none") + " " + url.take(80))
                    activity.runOnUiThread {
                        if (!activity.isFinishing && !activity.isDestroyed) start(tab, url, userAgent, cd ?: contentDisposition, mimeType, size, null, probed = true)
                    }
                }
                return
            }
        }
        // 새 창이 다운로드로만 끝났으면 빈 탭을 닫고 연 탭으로 돌아간다. Referer와 페이지 안 재요청은 연 페이지 기준.
        val blankPopup = tab != null && tab.isBlankPopup
        val pageTab = if (blankPopup) tab!!.opener ?: tab else tab
        val tabUa = tab?.webView?.settings?.userAgentString
        val refererPage = if (blankPopup) tab!!.popupOpenerUrl.ifEmpty { tab.opener?.pageUrl.orEmpty() } else tab?.pageUrl.orEmpty()
        val incognito = tab?.incognito == true
        val pd = pageTab?.webView?.let { PageDownloads.of(it) }?.takeIf { it.ready }
        val scheme = url.take(5).lowercase()
        // G: 시스템 다운로드(http GET), D: data:, B: blob:, P: POST 폼의 응답(페이지 안에서 같은 값으로 다시 받는다),
        // H: 앱이 먼저 받아 쥐고 있는 응답(W20-5, 다시 요청하지 않는다)
        val kind = when {
            held != null -> 'H'
            scheme == "data:" -> 'D'
            scheme == "blob:" -> 'B'
            pd != null && tab?.postedRecently(url) == true -> 'P'
            else -> 'G'
        }
        if (blankPopup) host.closeBlankPopup(tab!!)
        if (kind == 'B' && pd == null) { toast(activity.getString(R.string.dlfix_unsupported)); return }
        // WebView가 다운로드로 알려 준 주소는 기억해 두고, 같은 곳으로 가는 다음 요청은 앱이 먼저 받는다 (W20-5)
        // WebView는 리다이렉트된 주소로는 가로채기를 부르지 않는다: 이 이동을 시작한 첫 주소도 기억한다
        if (kind == 'G' || kind == 'P') {
            DownloadIntercept.learn(activity, url, incognito)
            val first = tab?.mainFrameUrl.orEmpty()
            if (first.isNotEmpty() && first != url && first != tab?.pageUrl) DownloadIntercept.learn(activity, first, incognito)
        }
        val hint = if (kind == 'B' || kind == 'D') pageTab?.webView?.let { PageDownloads.of(it) }?.hintFor(url) else null
        val mime = mimeType?.takeIf { it.isNotBlank() } ?: hint?.mime?.takeIf { it.isNotBlank() }
            ?: if (kind == 'D') DownloadPolicy.parseDataUrl(url)?.mime else null
        val inPage = kind == 'B' || kind == 'D'
        val name = held?.name ?: if (inPage) DownloadPolicy.cleanName(hint?.name, mime) else DownloadPolicy.fileName(url, contentDisposition, mime)
        val host = (if (inPage) UrlUtils.host(pageTab?.pageUrl.orEmpty()) else UrlUtils.host(url)).ifEmpty { "?" }
        val known = if (size > 0) size else hint?.size ?: -1L
        val sizeText = if (known > 0) activity.getString(R.string.dlfix_confirm_size, android.text.format.Formatter.formatShortFileSize(activity, known)) else ""

        fun system() {
            val cm = if (incognito) IncognitoProfiles.sessionCookies() else CookieManager.getInstance()
            val cookies = try { cm?.getCookie(url) } catch (_: Throwable) { null }
            val referer = refererPage.takeIf { UrlUtils.isHttp(it) }
            when (val r = Downloads.enqueueHttp(activity, url, userAgent ?: tabUa, contentDisposition, mimeType, cookies, referer, incognito, nameOverride = name)) {
                is Downloads.Result.Started -> toast(activity.getString(R.string.dlfix_started))
                is Downloads.Result.Failed -> toast(activity.getString(R.string.dlfix_failed, r.reason))
            }
        }

        val go = fun() {
            when (kind) {
                'H' -> { toast(activity.getString(R.string.dlfix_started)); held!!.accept() }
                'D' -> { toast(activity.getString(R.string.dlfix_started)); Downloads.saveData(activity, url, name, host, incognito) }
                'B', 'P' -> {
                    toast(activity.getString(R.string.dlfix_started))
                    val k = if (kind == 'B') PageDownloads.Kind.BLOB else PageDownloads.Kind.POST
                    // POST 응답의 이름이 깨져 왔으면 페이지 안에서 다시 받을 때의 머리에서 읽는다 (W25-7)
                    val pageName = if (kind == 'P' && DownloadPolicy.garbled(contentDisposition)) null else name
                    pd!!.start(activity, k, url, pageName, mime, host, incognito) { ok, why, recorded ->
                        if (ok || recorded || activity.isFinishing) return@start
                        // 보낸 폼을 못 찾았으면 예전처럼 주소로 받는다. 그 밖의 실패는 목록에 남긴다.
                        if (kind == 'P' && (why == "noform" || why == "unsupported" || why == "timeout")) system()
                        else Downloads.noteFailed(activity, name, mime, host, incognito, why)
                    }
                }
                else -> system()
            }
        }
        // 받기 전에 물어보기를 껐으면 (W31) 확인 창 없이 바로 받는다
        if (!com.orbit.browser.data.Prefs(activity).dlAsk) { go(); return }
        dialog = AlertDialog.Builder(activity)
            .setTitle(R.string.dlfix_confirm_title)
            .setMessage(activity.getString(R.string.dlfix_confirm_message, name, host, sizeText))
            // 쥐고 있는 응답은 받기를 누르지 않으면(취소·뒤로·화면 종료) 연결을 끊고 버린다
            .setOnDismissListener { held?.cancel() }
            .setPositiveButton(R.string.dlfix_confirm_action) { _, _ -> go() }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** 다운로드가 끝나면 알린다: 완료는 "열기", 실패는 이유와 "목록" (W20-2). 앞에 보이는 화면만 알린다. */
    val listener = object : DownloadStore.Listener {
        override fun onFinished(record: DownloadRecord) {
            if (activity.isFinishing || !activity.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) return
            val done = record.status == DownloadRecord.Status.DONE
            val failed = record.status == DownloadRecord.Status.FAILED
            if (!done && !failed) return
            val text = if (done) activity.getString(R.string.dl_done_msg, record.name)
                else activity.getString(R.string.dl_failed_msg, record.name, Downloads.reasonText(activity, record.reason))
            val bar = com.google.android.material.snackbar.Snackbar.make(host.noticeRoot, text, if (done) 5000 else 8000)
            if (done) bar.setAction(R.string.dl_open) {
                when (Downloads.open(activity, record)) {
                    1 -> toast(activity.getString(R.string.dl_missing))
                    2 -> toast(activity.getString(R.string.dl_no_app))
                }
            } else bar.setAction(R.string.dl_list) { host.openDownloads() }
            bar.show()
        }
    }
}
