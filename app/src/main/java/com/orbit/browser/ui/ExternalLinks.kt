package com.orbit.browser.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.appcompat.app.AlertDialog
import com.orbit.browser.R
import com.orbit.browser.util.UrlUtils

/**
 * 외부 앱으로 가는 링크(tel:, mailto:, intent: …) 열기 (명세 5.2).
 * 탭 화면과 웹앱 창이 같이 쓴다 (W20-8: 웹앱 창에서는 열리지 않고 오류 페이지가 떴다).
 * [loadFallback]: intent: 링크를 받을 앱이 없을 때 browser_fallback_url을 이 화면에서 연다.
 */
class ExternalLinks(private val activity: ComponentActivity, private val loadFallback: (String) -> Unit) {

    /** 확인 창이 떠 있으면 같은 페이지의 연속 시도를 또 묻지 않는다. */
    private var prompt: AlertDialog? = null
    val prompting: Boolean get() = prompt?.isShowing == true

    private fun noApp() = Toast.makeText(activity, activity.getString(R.string.no_app_for_link), Toast.LENGTH_SHORT).show()

    /** 사용자가 누른 링크: 허용한 scheme이면 바로 연다. 항상 true(이 이동은 여기서 끝난다). */
    fun open(uri: Uri): Boolean {
        val scheme = uri.scheme?.lowercase() ?: return true
        if (scheme !in ALLOWED) {
            noApp()
            return true
        }
        if (scheme == "intent") return openIntentUri(uri)
        return try {
            activity.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        } catch (_: ActivityNotFoundException) {
            noApp()
            true
        }
    }

    /** 사용자 조작 없이(스크립트·자동 이동) 외부 앱으로 가려 한다: 바로 열지 않고 묻는다. */
    fun ask(pageUrl: String, uri: Uri) {
        if (prompting) return
        val target = uri.scheme.orEmpty() + ":"
        prompt = AlertDialog.Builder(activity)
            .setMessage(activity.getString(R.string.external_open_prompt, UrlUtils.host(pageUrl).ifEmpty { "?" }, target))
            .setPositiveButton(R.string.external_open) { _, _ -> open(uri) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /**
     * intent: 링크 (W7 리뷰 4): Intent.parseUri로 풀고, 다른 앱 내부 화면을 직접 겨냥하지 못하게
     * component·selector를 지우고 BROWSABLE만 허용. 받을 앱이 없으면 browser_fallback_url(http(s)만)로.
     */
    private fun openIntentUri(uri: Uri): Boolean {
        val intent = try { Intent.parseUri(uri.toString(), Intent.URI_INTENT_SCHEME) } catch (_: Throwable) {
            noApp(); return true
        }
        intent.addCategory(Intent.CATEGORY_BROWSABLE)
        intent.component = null
        intent.selector = null
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            activity.startActivity(intent)
            true
        } catch (_: ActivityNotFoundException) {
            val fallback = intent.getStringExtra("browser_fallback_url")
            if (fallback != null && UrlUtils.isHttp(fallback)) loadFallback(fallback) else noApp()
            true
        } catch (_: SecurityException) {
            noApp()
            true
        }
    }

    private companion object {
        val ALLOWED = setOf(
            "tel", "mailto", "sms", "mms", "geo", "market",
            "whatsapp", "tg", "t.me", "viber", "vk", "vksms", "ok",
            "skype", "zoommtg", "intent", "maps"
        )
    }
}
