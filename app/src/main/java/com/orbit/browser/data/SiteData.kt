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

    /** 쿠키 저장 파일에서 읽는 것. 크기는 이름+값의 길이: 값이 NULL인 줄이 있어도 합이 NULL이 되지 않게 0으로 센다 (W35 리뷰). */
    internal const val COOKIE_SQL = "SELECT host_key, name, path, is_secure, " +
        "coalesce(length(name), 0) + coalesce(length(value), 0) + coalesce(length(encrypted_value), 0) FROM cookies"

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
                db.rawQuery(COOKIE_SQL, null).use { c ->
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
     * 쿠키 만료가 끝난 것을 확인하고 저장 파일에 쓴 뒤에 [then]을 부른다([CookieClear], W35 리뷰): 바로 목록을 다시 읽어도 지운 쿠키가 보이지 않는다.
     */
    fun delete(site: Site, then: () -> Unit) {
        CookieClear.set(CookieManager.getInstance(), expiring(site.cookies)) { deleteStorage(site, then) }
    }

    /** [cookies]를 만료시키는 (주소, Set-Cookie 값). 같은 이름·경로·도메인으로 넣어야 덮어쓴다. */
    internal fun expiring(cookies: List<Cookie>): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>()
        for (c in cookies) {
            val host = c.hostKey.trimStart('.')
            if (host.isEmpty() || c.name.isEmpty()) continue
            val domain = if (c.hostKey.startsWith(".")) "; Domain=${c.hostKey}" else ""
            // https 주소로 넣으면 Secure 쿠키도 덮어쓸 수 있다
            out.add("https://$host${c.path}" to "${c.name}=; Max-Age=0; Path=${c.path}$domain" + if (c.secure) "; Secure" else "")
            if (!c.secure) out.add("http://$host${c.path}" to "${c.name}=; Max-Age=0; Path=${c.path}$domain")
        }
        return out
    }

    private fun deleteStorage(site: Site, then: () -> Unit) {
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

    /**
     * 모든 사이트의 쿠키와 저장소. 방문 기록은 건드리지 않는다.
     * 쿠키 지우기가 끝나 저장 파일에 쓰고, 저장소 지우기도 끝난 뒤에 [then]을 메인 스레드에서 부른다 (W35 리뷰):
     * 기다리지 않고 목록을 다시 읽으면 방금 지운 사이트가 남아 보인다. 저장소 쪽 끝남 알림은 WebView가 지원할 때
     * (DELETE_BROWSING_DATA — 사이트가 남긴 것 전부, HTTP 캐시 포함)만 있다. 알림이 없어도 [ALL_TIMEOUT_MS] 뒤에는 넘어간다.
     */
    fun deleteAll(then: () -> Unit) {
        val main = Handler(Looper.getMainLooper())
        val once = Once(then)
        val both = Countdown(2) { once.fire() }
        val ws = WebStorage.getInstance()
        try { ws.deleteAllData() } catch (_: Throwable) { }
        var waiting = false
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DELETE_BROWSING_DATA)) {
            try {
                WebStorageCompat.deleteBrowsingData(ws) { main.post { both.tick() } }
                waiting = true
            } catch (t: Throwable) {
                Log.w(TAG, "전체 데이터 삭제 API 실패: ${t.message}")
            }
        }
        if (!waiting) both.tick()
        CookieClear.all(CookieManager.getInstance()) { both.tick() }
        main.postDelayed({ once.fire() }, ALL_TIMEOUT_MS)
    }

    private const val ALL_TIMEOUT_MS = 5000L
}
