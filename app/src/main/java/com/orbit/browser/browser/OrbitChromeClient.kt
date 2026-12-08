package com.orbit.browser.browser

import android.graphics.Bitmap
import android.net.Uri
import android.os.Message
import android.view.View
import android.webkit.GeolocationPermissions
import android.webkit.PermissionRequest
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebView

/**
 * Başlık/ikon/ilerleme, tam ekran video, dosya seçici ve yeni pencere
 * (hedefi `_blank` olan bağlantılar) yönetimi.
 */
class OrbitChromeClient(
    private val tab: Tab,
    private val host: Host
) : WebChromeClient() {

    interface Host {
        fun onProgress(tab: Tab, progress: Int)
        fun onTitle(tab: Tab, title: String)
        fun onIcon(tab: Tab, icon: Bitmap?)
        fun onNewWindow(url: String?): Boolean
        fun onCreateNewTab(): Tab?

        /** Açılır pencere WebView'i açana bağlandıktan sonra çağrılır; sekme artık seçilebilir. */
        fun onNewTabReady(tab: Tab)

        /** 사용자 입력 없이 열려던 새 창을 막았다. [url]은 그 창이 가려던 http(s) 주소. */
        fun onPopupBlocked(tab: Tab, url: String) {}
        /** 이 탭의 페이지는 사용자 입력 없이도 새 창을 열 수 있는가 (W31: 팝업 차단을 껐거나 허용한 사이트). */
        fun popupAllowedFor(tab: Tab): Boolean = false

        /** Sayfa betiği kendi açtığı pencereyi `window.close()` ile kapattı. */
        fun onCloseTab(tab: Tab)
        fun onShowCustomView(view: View, callback: CustomViewCallback)
        fun onHideCustomView()
        fun onFileChooser(callback: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean
    }

    override fun onProgressChanged(view: WebView, newProgress: Int) {
        tab.progress = newProgress
        host.onProgress(tab, newProgress)
    }

    override fun onReceivedTitle(view: WebView, title: String?) {
        tab.title = title.orEmpty()
        host.onTitle(tab, tab.title)
    }

    override fun onReceivedIcon(view: WebView, icon: Bitmap?) {
        host.onIcon(tab, icon)
    }

    /**
     * 새 창(window.open, target=_blank). 주소는 WebView가 새 WebView에 직접 넘긴다(transport).
     *
     * 예전에는 마지막에 눌린 요소(hitTestResult)의 주소로 새 탭을 열었다. 버튼이 `<a href="#">`이고 스크립트가
     * 나중에 window.open(파일 주소)을 부르면 파일 대신 현재 페이지가 새 탭에 다시 열렸다 (W20-1).
     * 사용자 입력이 없는(또는 5초가 지난) 새 창은 열지 않고 주소만 알아내 알린다.
     */
    override fun onCreateWindow(
        view: WebView,
        isDialog: Boolean,
        isUserGesture: Boolean,
        resultMsg: Message?
    ): Boolean {
        if (resultMsg?.obj !is WebView.WebViewTransport) return false
        val ow = view as? OrbitWebView
        val allowed = host.popupAllowedFor(tab) || PopupPolicy.allow(
            isUserGesture, android.os.SystemClock.uptimeMillis(), ow?.lastUserInputAt ?: 0L, ow?.popupInputUsed ?: -1L
        )
        if (com.orbit.browser.BuildConfig.DEBUG) android.util.Log.i("OrbitPopup", "createWindow gesture=$isUserGesture allowed=$allowed")
        if (!allowed) {
            return PopupProbe.capture(view, tab.incognito, resultMsg) { url -> if (url != null) host.onPopupBlocked(tab, url) }
        }
        ow?.let { it.popupInputUsed = it.lastUserInputAt }
        val newTab = host.onCreateNewTab()
            // 탭이 없는 화면(웹앱 창): 주소를 알아내 같은 화면에서 연다
            ?: return PopupProbe.capture(view, tab.incognito, resultMsg) { url -> if (url != null) host.onNewWindow(url) }
        val web = newTab.webView
        if (web == null) { host.onCloseTab(newTab); return false }
        newTab.popupOpenerUrl = tab.pageUrl
        newTab.popupPending = true
        (resultMsg.obj as WebView.WebViewTransport).webView = web
        resultMsg.sendToTarget()
        host.onNewTabReady(newTab)
        return true
    }

    override fun onCloseWindow(window: WebView) {
        host.onCloseTab(tab)
    }

    override fun onShowCustomView(view: View, callback: CustomViewCallback) {
        host.onShowCustomView(view, callback)
    }

    override fun onHideCustomView() {
        host.onHideCustomView()
    }

    override fun onShowFileChooser(
        webView: WebView,
        filePathCallback: ValueCallback<Array<Uri>>,
        fileChooserParams: FileChooserParams
    ): Boolean = host.onFileChooser(filePathCallback, fileChooserParams)

    /** Konum izni varsayılan olarak reddedilir. */
    override fun onGeolocationPermissionsShowPrompt(
        origin: String?,
        callback: GeolocationPermissions.Callback?
    ) {
        callback?.invoke(origin, false, false)
    }

    /** Kamera/mikrofon istekleri de açıkça reddedilir. */
    override fun onPermissionRequest(request: PermissionRequest?) {
        request?.deny()
    }
}
