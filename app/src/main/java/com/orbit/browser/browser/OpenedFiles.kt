package com.orbit.browser.browser

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.WebResourceResponse
import com.orbit.browser.R
import java.io.ByteArrayInputStream
import java.io.File
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.SecureRandom

/**
 * 다른 앱이 건넨 HTML·텍스트 파일(이메일 첨부 등)을 여는 통로 (W29).
 *
 * 받은 `content://` 주소를 WebView에 그대로 주지 않는다. 받은 즉시 앱 캐시로 복사하고, 파일마다 다른 가짜 https 주소
 * (`https://f-<무작위 32자>.file.qtie.invalid/<이름>`)를 만들어 [respond]가 그 사본을 응답으로 돌려준다. 그래서
 *  - WebView의 파일·content 접근 설정을 건드리지 않는다(파일 접근은 꺼진 그대로).
 *  - 파일은 보통 웹 페이지와 같은 규칙으로 돈다. 출처(origin)가 파일마다 달라 다른 파일·다른 사이트의 저장소를 읽지 못한다.
 *  - 탭·새로고침·세션 복원은 주소 하나로 그대로 동작한다.
 * `.invalid`는 실제로 존재할 수 없는 최상위 도메인이라(RFC 2606) 응답을 못 돌려줘도 밖으로 나가 닿는 곳이 없다.
 * `file://`과 이 앱 자신의 provider 주소는 받지 않는다(다른 앱이 이 앱의 내부 파일을 페이지로 열게 만들 수 없게).
 * 사본은 7일 뒤 지운다. 방문 기록에는 남기지 않는다.
 */
object OpenedFiles {

    const val HOST_SUFFIX = ".file.qtie.invalid"
    const val MAX_BYTES = 32L * 1024 * 1024
    private const val DIR = "opened"
    private const val KEEP_MS = 7L * 24 * 3600 * 1000
    private val HOST = Regex("^f-([0-9a-f]{32})\\.file\\.qtie\\.invalid$")

    enum class Kind(val mime: String, val ext: String) {
        HTML("text/html", "html"),
        XHTML("application/xhtml+xml", "xhtml"),
        TEXT("text/plain", "txt"),
    }

    sealed class Result {
        data class Ok(val url: String) : Result()
        object TooBig : Result()
        object Unsupported : Result()
        object Failed : Result()
    }

    // ---- Android에 기대지 않는 부분 (단위 시험 대상) ----

    /** 열 수 있는 형식인가. 보낸 쪽이 적은 형식을 먼저 보고, 없거나 뜻이 없으면(`application/octet-stream`, `*`) 파일 이름으로 본다. */
    fun kindOf(mime: String?, name: String?): Kind? {
        val m = mime?.substringBefore(';')?.trim()?.lowercase().orEmpty()
        when (m) {
            "text/html" -> return Kind.HTML
            "application/xhtml+xml" -> return Kind.XHTML
            "text/plain" -> return Kind.TEXT
        }
        if (m.isNotEmpty() && m != "application/octet-stream" && !m.contains('*')) return null
        return when (name?.substringAfterLast('.', "")?.lowercase()) {
            "html", "htm" -> Kind.HTML
            "xhtml", "xht" -> Kind.XHTML
            "txt" -> Kind.TEXT
            else -> null
        }
    }

    /** 주소에 넣을 파일 이름: 경로 구분·제어 문자를 없애고 길이를 줄인다. 비면 형식에 맞는 기본 이름. */
    fun safeName(raw: String?, kind: Kind): String {
        val sb = StringBuilder()
        for (c in raw.orEmpty().substringAfterLast('/').substringAfterLast('\\')) {
            if (c.isISOControl() || c == '/' || c == '\\' || c == '?' || c == '#' || c == '%') continue
            sb.append(c)
        }
        val s = sb.toString().trim().trim('.').take(80)
        return s.ifEmpty { "file." + kind.ext }
    }

    fun urlFor(id: String, name: String): String =
        "https://f-" + id + HOST_SUFFIX + "/" + URLEncoder.encode(name, "UTF-8").replace("+", "%20")

    /** 이 통로의 주소면 사본의 id, 아니면 null. */
    fun idOf(url: String?): String? {
        if (url == null || !url.startsWith("https://f-")) return null
        val host = try { URI(url).host } catch (_: Exception) { null } ?: return null
        return HOST.matchEntire(host.lowercase())?.groupValues?.get(1)
    }

    fun isOpenedFile(url: String?): Boolean = idOf(url) != null

    /** 주소창에 보일 이름(파일 이름). 이 통로의 주소가 아니면 null. */
    fun displayName(url: String?): String? {
        if (idOf(url) == null) return null
        val path = try { URI(url!!).rawPath } catch (_: Exception) { null }.orEmpty().removePrefix("/")
        val name = try { URLDecoder.decode(path.replace("+", "%2B"), "UTF-8") } catch (_: Exception) { path }
        return name.ifEmpty { "file" }
    }

    // ---- Android 부분 ----

    /** 받은 주소의 내용을 캐시에 복사하고 열 주소를 돌려준다. 오래 걸릴 수 있으니 UI 스레드 밖에서 부른다. */
    fun import(context: Context, uri: Uri, typeHint: String?): Result {
        val authority = uri.authority.orEmpty()
        val own = context.packageName
        if (!"content".equals(uri.scheme, ignoreCase = true) || authority.isEmpty()) return Result.Unsupported
        if (authority == own || authority.startsWith("$own.")) return Result.Unsupported
        val cr = context.contentResolver
        return try {
            var name: String? = null
            var size = -1L
            runCatching {
                cr.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                    if (c.moveToFirst()) {
                        val ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        val si = c.getColumnIndex(OpenableColumns.SIZE)
                        if (ni >= 0 && !c.isNull(ni)) name = c.getString(ni)
                        if (si >= 0 && !c.isNull(si)) size = c.getLong(si)
                    }
                }
            }
            if (name.isNullOrBlank()) name = uri.lastPathSegment
            val kind = kindOf(typeHint, name) ?: kindOf(runCatching { cr.getType(uri) }.getOrNull(), name) ?: return Result.Unsupported
            if (size > MAX_BYTES) return Result.TooBig
            val dir = File(context.cacheDir, DIR).apply { mkdirs() }
            val id = ByteArray(16).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
            val tmp = File(dir, "$id.tmp")
            var total = 0L
            var tooBig = false
            (cr.openInputStream(uri) ?: return Result.Failed).use { input ->
                tmp.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        total += n
                        if (total > MAX_BYTES) { tooBig = true; break }
                        out.write(buf, 0, n)
                    }
                }
            }
            if (tooBig) { tmp.delete(); return Result.TooBig }
            if (!tmp.renameTo(File(dir, id + "." + kind.ext))) { tmp.delete(); return Result.Failed }
            Result.Ok(urlFor(id, safeName(name, kind)))
        } catch (_: Exception) {
            // 권한이 없거나(SecurityException) 보낸 앱이 파일을 못 내준 경우
            Result.Failed
        }
    }

    private fun find(context: Context, id: String): Pair<File, Kind>? {
        val dir = File(context.cacheDir, DIR)
        for (k in Kind.values()) {
            val f = File(dir, id + "." + k.ext)
            if (f.isFile) return f to k
        }
        return null
    }

    private val HEADERS = mapOf(
        "Cache-Control" to "no-store",
        "X-Content-Type-Options" to "nosniff",
        // 파일 이름이 든 주소가 페이지 안 그림·링크의 Referer로 밖에 나가지 않게
        "Referrer-Policy" to "no-referrer",
    )

    /**
     * 이 통로의 주소로 온 요청의 응답. 다른 주소면 null(평소대로). WebView의 요청 스레드에서 불린다.
     * 문서 자체(main frame)만 사본을 돌려주고, 같은 주소 아래의 다른 요청(상대 경로 그림·스크립트)은 404다 — 파일 하나만 받았기 때문.
     */
    fun respond(context: Context, url: String, mainFrame: Boolean): WebResourceResponse? {
        val id = idOf(url) ?: return null
        val hit = if (mainFrame) find(context, id) else null
        if (hit != null) {
            val stream = runCatching { hit.first.inputStream() }.getOrNull()
            // 글자 인코딩은 적지 않는다: 문서의 meta charset이나 WebView의 추정을 따른다
            if (stream != null) return WebResourceResponse(hit.second.mime, null, 200, "OK", HEADERS, stream)
        }
        val body = if (mainFrame) {
            "<!doctype html><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">" +
                "<body style=\"font-family:sans-serif;margin:24px;line-height:1.6\"><p>" +
                android.text.TextUtils.htmlEncode(context.getString(R.string.opened_file_gone)) + "</p></body>"
        } else ""
        return WebResourceResponse("text/html", "utf-8", 404, "Not Found", HEADERS, ByteArrayInputStream(body.toByteArray()))
    }

    /** 오래된 사본과 쓰다 만 임시 파일을 지운다. 앱 시작 때 뒤에서 부른다. */
    fun purge(context: Context) {
        val now = System.currentTimeMillis()
        File(context.cacheDir, DIR).listFiles()?.forEach { f ->
            if (now - f.lastModified() > KEEP_MS || (f.name.endsWith(".tmp") && now - f.lastModified() > 3600_000L)) f.delete()
        }
    }
}
