package com.orbit.browser.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.webkit.CookieManager
import android.webkit.WebStorage
import androidx.webkit.WebStorageCompat
import androidx.webkit.WebViewFeature
import com.orbit.browser.browser.download.InterceptPolicy
import java.io.File

/**
 * 사이트별 저장 데이터 (W31, 명세 8.3): 쿠키와 저장소(IndexedDB·Cache Storage 등 WebView가 용량을 세는 것).
 *
 * WebView에는 쿠키를 나열하는 API가 없다. 쿠키 저장 파일(SQLite)의 사본을 읽어 사이트·이름·경로만 꺼낸다(값은 읽지 않는다).
 * 파일 형식이 달라져 읽지 못하면 방문 기록의 사이트에 대해 CookieManager에 물어 대신한다.
 * 일반 프로필만 본다: 시크릿 탭의 데이터는 따로 있고 탭을 닫으면 지워진다.
 */
object SiteData {
    private const val TAG = "OrbitSiteData"

    class Cookie(val hostKey: String, val name: String, val path: String, val secure: Boolean, val bytes: Long)

    class Site(val site: String) {
        val cookies = ArrayList<Cookie>()
        val origins = ArrayList<String>()
        var storageBytes = 0L
        val cookieBytes: Long get() = cookies.sumOf { it.bytes }
        val total: Long get() = cookieBytes + storageBytes
    }

    internal fun hostOfOrigin(origin: String): String =
        origin.substringAfter("://").substringBefore('/').substringAfterLast('@').let {
            if (it.startsWith("[")) it.substringBefore(']') + "]" else it.substringBefore(':')
        }.lowercase()

    /** 쿠키와 저장소를 사이트(등록 도메인 근사)로 묶는다. 큰 것부터. */
    fun group(cookies: List<Cookie>, origins: Map<String, Long>): List<Site> {
        val map = LinkedHashMap<String, Site>()
        fun at(host: String): Site? {
            val s = InterceptPolicy.site(host.trimStart('.'))
            return if (s.isEmpty()) null else map.getOrPut(s) { Site(s) }
        }
        for (c in cookies) at(c.hostKey)?.cookies?.add(c)
        for ((o, bytes) in origins) at(hostOfOrigin(o))?.let { it.origins.add(o); it.storageBytes += bytes.coerceAtLeast(0) }
        return map.values.sortedWith(compareByDescending<Site> { it.total }.thenBy { it.site })
    }

    /** 사이트별 저장 데이터를 읽는다. [then]은 메인 스레드에서 한 번 불린다. 메인 스레드에서 부른다. */
    fun load(context: Context, then: (List<Site>) -> Unit) {
        val app = context.applicationContext
        val main = Handler(Looper.getMainLooper())
        var started = false
        fun finish(origins: Map<String, Long>) {
            if (started) return
            started = true
            Thread {
                val cookies = readCookies(app) ?: cookiesFromHistory(app)
                val result = group(cookies, origins)
                main.post { then(result) }
            }.start()
        }
        try {
            WebStorage.getInstance().getOrigins { m ->
                val o = HashMap<String, Long>()
                (m as? Map<*, *>)?.values?.forEach { v -> (v as? WebStorage.Origin)?.let { o[it.origin] = it.usage } }
                finish(o)
            }
        } catch (t: Throwable) {
            finish(emptyMap())
        }
        main.postDelayed({ finish(emptyMap()) }, 3000)   // 저장소 쪽 응답이 없으면 쿠키만 보인다
    }

    /** 쿠키 저장 파일의 사본에서 사이트·이름·경로를 읽는다. 읽지 못하면 null. */
    private fun readCookies(app: Context): List<Cookie>? {
        val root = app.getDir("webview", Context.MODE_PRIVATE)
        val src = listOf(File(root, "Default/Cookies"), File(root, "Cookies")).firstOrNull { it.isFile } ?: return emptyList()
        val tmp = File(app.cacheDir, "sitedata-cookies.db")
        return try {
            try { CookieManager.getInstance().flush() } catch (_: Throwable) { }
            src.copyTo(tmp, overwrite = true)
            val out = ArrayList<Cookie>()
            SQLiteDatabase.openDatabase(tmp.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
                db.rawQuery("SELECT host_key, name, path, is_secure, length(name) + length(value) + length(encrypted_value) FROM cookies", null).use { c ->
                    while (c.moveToNext()) {
                        out.add(Cookie(c.getString(0).orEmpty(), c.getString(1).orEmpty(), c.getString(2) ?: "/", c.getInt(3) != 0, c.getLong(4)))
                    }
                }
            }
            out
        } catch (t: Throwable) {
            Log.w(TAG, "쿠키 저장 파일을 읽지 못함: ${t.message}")
            null
        } finally {
            tmp.delete(); File(tmp.path + "-journal").delete()
        }
    }

    /** 대신하는 길: 방문 기록에 있는 사이트의 쿠키만. 경로·도메인 속성은 알 수 없다. */
    private fun cookiesFromHistory(app: Context): List<Cookie> {
        val out = ArrayList<Cookie>()
        try {
            val cm = CookieManager.getInstance()
            val hosts = BrowserDb.get(app).history(300).map { hostOfOrigin(it.url) }.filter { it.isNotEmpty() }.distinct()
            for (h in hosts) {
                val line = cm.getCookie("https://$h/") ?: continue
                for (p in line.split(';')) {
                    val name = p.substringBefore('=').trim()
                    if (name.isNotEmpty()) out.add(Cookie(h, name, "/", false, p.trim().length.toLong()))
                }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "방문 기록으로 쿠키를 찾지 못함: ${t.message}")
        }
        return out
    }

    /**
     * 한 사이트의 쿠키와 저장소를 지운다. 메인 스레드에서 부르고, [then]도 메인 스레드에서 불린다.
     * 아는 쿠키는 같은 이름·경로·도메인으로 만료시키고, 저장소는 origin마다 지운다.
     * WebView가 지원하면(DELETE_BROWSING_DATA) 그 사이트의 나머지(localStorage, HTTP 캐시)도 지운다.
     */
    fun delete(site: Site, then: () -> Unit) {
        val cm = CookieManager.getInstance()
        for (c in site.cookies) {
            val host = c.hostKey.trimStart('.')
            if (host.isEmpty() || c.name.isEmpty()) continue
            val domain = if (c.hostKey.startsWith(".")) "; Domain=${c.hostKey}" else ""
            // https 주소로 넣으면 Secure 쿠키도 덮어쓸 수 있다
            cm.setCookie("https://$host${c.path}", "${c.name}=; Max-Age=0; Path=${c.path}$domain" + if (c.secure) "; Secure" else "")
            if (!c.secure) cm.setCookie("http://$host${c.path}", "${c.name}=; Max-Age=0; Path=${c.path}$domain")
        }
        try { cm.flush() } catch (_: Throwable) { }
        val ws = WebStorage.getInstance()
        for (o in site.origins) try { ws.deleteOrigin(o) } catch (_: Throwable) { }
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DELETE_BROWSING_DATA)) {
            try {
                WebStorageCompat.deleteBrowsingDataForSite(ws, site.site) { Handler(Looper.getMainLooper()).post(then) }
                return
            } catch (t: Throwable) {
                Log.w(TAG, "사이트 데이터 삭제 API 실패: ${t.message}")
            }
        }
        then()
    }

    /** 모든 사이트의 쿠키와 저장소. 방문 기록·캐시 파일은 건드리지 않는다. */
    fun deleteAll(then: () -> Unit) {
        CookieManager.getInstance().apply { removeAllCookies(null); flush() }
        WebStorage.getInstance().deleteAllData()
        then()
    }
}
