package com.orbit.browser.ui

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.webkit.WebView
import android.widget.ImageView
import android.widget.TextView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.orbit.browser.R
import com.orbit.browser.browser.LongPressItems
import com.orbit.browser.browser.LongPressItems.Item
import com.orbit.browser.browser.LongPressItems.Target

/**
 * 링크·이미지 길게 누르기 메뉴 (W17-LPMENU, W15-제안 1.3).
 * 일반 글자 길게 누르기(시스템 선택 막대)는 건드리지 않는다: 링크·이미지가 아니면 false를 돌려 WebView 기본 동작에 맡긴다.
 */
object LongPressMenu {

    /** MainActivity가 구현하는 연결점. */
    interface Host {
        val activity: Activity
        fun isIncognito(web: WebView): Boolean
        fun pageHost(web: WebView): String
        fun openTab(url: String, incognito: Boolean, background: Boolean)
        fun saveImage(url: String)
        fun openExternal(url: String)
        fun share(url: String)
        fun copy(text: String)
        fun searchEngine(): String
        fun setBarsSuspended(suspended: Boolean)
        fun addBlockRule(rule: String)
    }

    @Volatile var host: Host? = null

    private var lastX = 0f
    private var lastY = 0f
    private val main = Handler(Looper.getMainLooper())

    /** 썸네일로 풀어 볼 data: 주소의 최대 길이(글자). */
    private const val MAX_DATA_THUMB = 3_000_000

    /** 시험·진단용: 마지막으로 연 메뉴의 항목 이름. */
    /** 시험용: 마지막으로 복사한 글자. */
    @Volatile var lastCopied: String = ""

    @Volatile var lastItems: List<String> = emptyList()

    fun attach(web: WebView) {
        web.setOnTouchListener { _, e ->
            if (e.actionMasked == MotionEvent.ACTION_DOWN) { lastX = e.x; lastY = e.y }
            false
        }
        web.setOnLongClickListener { onLongPress(web) }
    }

    private fun onLongPress(web: WebView): Boolean {
        val h = host ?: return false
        val r = web.hitTestResult
        val extra = r.extra
        when (r.type) {
            WebView.HitTestResult.SRC_ANCHOR_TYPE -> {
                if (extra.isNullOrEmpty() || extra.startsWith("javascript:", true)) return false
                web.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                resolveLink(web, Target(linkUrl = extra)) { show(h, web, it) }
            }
            WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE -> {
                if (extra.isNullOrEmpty()) return false
                web.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                resolveLink(web, Target(imageUrl = extra)) { show(h, web, it) }
            }
            WebView.HitTestResult.IMAGE_TYPE -> {
                if (extra.isNullOrEmpty()) return false
                web.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                show(h, web, Target(imageUrl = extra))
            }
            else -> return false
        }
        return true
    }

    /** 누른 지점을 페이지 CSS 좌표로 바꾼다. */
    private fun cssPoint(web: WebView): Pair<Float, Float> {
        val scale = try { @Suppress("DEPRECATION") web.scale } catch (_: Throwable) { 0f }
        val s = if (scale > 0f) scale else web.resources.displayMetrics.density
        return Pair(lastX / s, lastY / s)
    }

    /**
     * 링크 주소·글자는 requestFocusNodeHref로 얻는다(이미지 링크는 extra가 이미지 주소라 링크를 따로 물어야 한다).
     * 이 값이 비는 경우가 있어 이미지일 때는 페이지 스크립트로 한 번 더 찾는다.
     */
    private fun resolveLink(web: WebView, base: Target, done: (Target) -> Unit) {
        fun finish(href: String?, title: String?) {
            val h = href?.takeIf { it.isNotEmpty() && !it.startsWith("javascript:", true) }
            val t = title?.takeIf { it.isNotBlank() }
            val r = if (base.imageUrl != null) base.copy(linkUrl = h, imageAlt = t)
                else base.copy(linkUrl = h ?: base.linkUrl, linkText = t)
            done(r)
        }
        val handler = Handler(Looper.getMainLooper()) { m ->
            val href = m.data?.getString("url")
            val title = m.data?.getString("title")
            if (href.isNullOrEmpty() && base.imageUrl != null) {
                val (cx, cy) = cssPoint(web)
                try {
                    web.evaluateJavascript(LongPressItems.linkScript(cx, cy)) { raw ->
                        val v = try { org.json.JSONTokener(raw ?: "").nextValue() as? String } catch (_: Throwable) { null }.orEmpty()
                        finish(v.substringBefore('\n').ifEmpty { null }, v.substringAfter('\n', "").ifEmpty { title })
                    }
                } catch (_: Throwable) { finish(null, title) }
            } else finish(href, title)
            true
        }
        web.requestFocusNodeHref(handler.obtainMessage())
    }

    private fun show(h: Host, web: WebView, t: Target) {
        if (t.isEmpty) return
        val act = h.activity
        if (act.isFinishing || act.isDestroyed) return
        val incognito = h.isIncognito(web)
        val groups = LongPressItems.groups(t, incognito)
        if (groups.isEmpty()) return
        lastItems = groups.flatten().map { it.name }
        val view = LayoutInflater.from(act).inflate(R.layout.dialog_long_press, null)
        val title = view.findViewById<TextView>(R.id.lp_title)
        val url = view.findViewById<TextView>(R.id.lp_url)
        val thumb = view.findViewById<ImageView>(R.id.lp_thumb)
        val shown = t.imageUrl?.takeIf { t.linkUrl == null } ?: t.linkUrl ?: t.imageUrl.orEmpty()
        title.text = (t.linkText ?: t.imageAlt)?.takeIf { it.isNotBlank() }
            ?: if (t.imageUrl != null && t.linkUrl == null) act.getString(R.string.lp_image) else shown.substringAfter("://").substringBefore('/')
        url.text = shown
        // 머리글을 누르면 전체 주소를 펼친다
        view.findViewById<View>(R.id.lp_header).setOnClickListener {
            val open = url.maxLines != Int.MAX_VALUE
            url.maxLines = if (open) Int.MAX_VALUE else 1
            title.maxLines = if (open) Int.MAX_VALUE else 1
        }
        t.imageUrl?.let { loadThumb(it, incognito, thumb) }

        val list = view.findViewById<android.widget.LinearLayout>(R.id.lp_list)
        lateinit var dialog: androidx.appcompat.app.AlertDialog
        groups.forEachIndexed { i, g ->
            if (i > 0) list.addView(com.google.android.material.divider.MaterialDivider(act))
            for (item in g) {
                val row = LayoutInflater.from(act).inflate(R.layout.dialog_long_press_item, list, false) as TextView
                row.setText(label(item))
                row.tag = item.name
                row.setOnClickListener { dialog.dismiss(); run(h, web, t, item, incognito) }
                list.addView(row)
            }
        }
        h.setBarsSuspended(true)
        dialog = MaterialAlertDialogBuilder(act).setView(view).create()
        dialog.setOnDismissListener { h.setBarsSuspended(false) }
        dialog.show()
    }

    private fun label(i: Item): Int = when (i) {
        Item.NEW_TAB -> R.string.lp_new_tab
        Item.BACKGROUND_TAB -> R.string.lp_background_tab
        Item.INCOGNITO_TAB -> R.string.lp_incognito_tab
        Item.OPEN_EXTERNAL -> R.string.lp_open_external
        Item.COPY_LINK -> R.string.lp_copy_link
        Item.COPY_LINK_TEXT -> R.string.lp_copy_link_text
        Item.SHARE_LINK -> R.string.lp_share_link
        Item.OPEN_IMAGE -> R.string.lp_open_image
        Item.SAVE_IMAGE -> R.string.lp_save_image
        Item.SEARCH_IMAGE -> R.string.lp_search_image
        Item.COPY_IMAGE_URL -> R.string.lp_copy_image_url
        Item.SHARE_IMAGE -> R.string.lp_share_image
        Item.BLOCK -> R.string.lp_block
    }

    private fun run(h: Host, web: WebView, t: Target, item: Item, incognito: Boolean) {
        val link = t.linkUrl.orEmpty()
        val image = t.imageUrl.orEmpty()
        when (item) {
            // 시크릿 탭에서는 "새 탭"도 시크릿으로 열린다
            Item.NEW_TAB -> h.openTab(link, incognito, background = false)
            Item.BACKGROUND_TAB -> h.openTab(link, incognito, background = true)
            Item.INCOGNITO_TAB -> h.openTab(link, true, background = false)
            Item.OPEN_EXTERNAL -> h.openExternal(link)
            Item.COPY_LINK -> h.copy(link)
            Item.COPY_LINK_TEXT -> h.copy(t.linkText.orEmpty())
            Item.SHARE_LINK -> h.share(link)
            Item.OPEN_IMAGE -> h.openTab(image, incognito, background = false)
            Item.SAVE_IMAGE -> h.saveImage(image)
            Item.SEARCH_IMAGE -> h.openTab(LongPressItems.imageSearchUrl(h.searchEngine(), image), incognito, background = false)
            Item.COPY_IMAGE_URL -> h.copy(image)
            Item.SHARE_IMAGE -> h.share(image)
            Item.BLOCK -> startBlock(h, web, t)
        }
    }

    private fun startBlock(h: Host, web: WebView, t: Target) {
        val target = t.imageUrl?.takeIf { LongPressItems.isHttp(it) } ?: t.linkUrl ?: return
        val (cx, cy) = cssPoint(web)
        val js = LongPressItems.selectorScript(cx, cy)
        val pageHost = h.pageHost(web)
        fun open(sel: String?) {
            val c = LongPressItems.ruleCandidates(target, sel ?: LongPressItems.fallbackSelector(t), pageHost) ?: return
            AddBlockRuleDialog.show(h.activity, c) { rule -> h.addBlockRule(rule) }
        }
        try {
            web.evaluateJavascript(js) { raw ->
                // 결과는 JSON 문자열("...")
                val sel = try { org.json.JSONTokener(raw ?: "").nextValue() as? String } catch (_: Throwable) { null }
                open(sel?.takeIf { it.isNotBlank() })
            }
        } catch (_: Throwable) { open(null) }
    }

    /** 이미지 썸네일. 시크릿 탭은 앱이 따로 요청하지 않도록 data: 이미지만 보여 준다. */
    private fun loadThumb(url: String, incognito: Boolean, into: ImageView) {
        val isData = url.startsWith("data:image", true)
        if (!isData && (incognito || !LongPressItems.isHttp(url))) return
        // 아주 큰 data: 이미지는 풀지 않는다 (W21 M-5)
        if (isData && url.length > MAX_DATA_THUMB) return
        into.visibility = View.VISIBLE
        Thread {
            val bmp: Bitmap? = try {
                val bytes = if (isData) {
                    Base64.decode(url.substringAfter("base64,", ""), Base64.DEFAULT)
                } else {
                    val u = java.net.URL(url)
                    // readNBytes는 API 33부터라 직접 읽는다(최대 1.5MB).
                    fun read(ins: java.io.InputStream): ByteArray {
                        val out = java.io.ByteArrayOutputStream(); val buf = ByteArray(16 * 1024)
                        while (out.size() < 1_500_000) { val r = ins.read(buf); if (r < 0) break; out.write(buf, 0, r) }
                        return out.toByteArray()
                    }
                    // 보호 연결 대상 사이트의 이미지는 앱도 보호 연결을 거쳐 받는다 (W21 M-5: 직접 연결로 받아 보호를 벗어났다)
                    val proxy = com.orbit.browser.protect.ProtectController.proxyOrNull()
                    if (proxy != null && proxy.running && com.orbit.browser.protect.ProtectController.isProtected(u.host.orEmpty())) {
                        com.orbit.browser.browser.download.ProtectedFetch.get(proxy, u, 4000, ::read)
                    } else {
                        val c = u.openConnection() as java.net.HttpURLConnection
                        c.connectTimeout = 4000; c.readTimeout = 4000
                        c.inputStream.use { ins -> read(ins) }
                    }
                }
                val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
                var n = 1
                while (o.outWidth / n > 192 && o.outHeight / n > 192) n *= 2
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = n })
            } catch (_: Throwable) { null }
            main.post { if (bmp != null) into.setImageBitmap(bmp) else into.visibility = View.GONE }
        }.start()
    }
}
