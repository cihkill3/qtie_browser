package com.orbit.browser.browser.download

/**
 * 선제 가로채기(W20-5)의 판정. Android 클래스에 의존하지 않는 순수 로직.
 *
 * WebView는 다운로드로 판정한 응답을 앱에 넘기지 않아 앱이 같은 주소를 다시 요청해야 한다. 한 번만 쓸 수 있는
 * 주소는 두 번째 요청이 거부된다. 그래서 "다운로드일 것 같은" 요청은 처음부터 앱이 보내고, 응답이 파일이면 그대로 저장한다.
 * 후보를 좁게 잡는다: 후보가 아닌 요청은 WebView가 전과 같이 처리한다.
 */
object InterceptPolicy {

    /** 주소가 이 확장자로 끝나면 파일일 가능성이 높다. */
    private val FILE_EXT = setOf(
        "pdf", "hwp", "hwpx", "hwt", "cell", "show", "zip", "rar", "7z", "alz", "egg", "tar", "gz", "tgz",
        "xls", "xlsx", "xlsm", "doc", "docx", "ppt", "pptx", "odt", "ods", "odp", "rtf", "csv", "epub",
        "apk", "iso", "exe", "msi", "dmg",
    )

    /** 단서가 있어도 가로채지 않는 확장자: 페이지·자원·재생되는 미디어. */
    private val PAGE_EXT = setOf(
        "html", "htm", "xhtml", "js", "mjs", "css", "json", "xml", "png", "jpg", "jpeg", "gif", "webp", "svg", "ico", "bmp", "avif",
        "woff", "woff2", "ttf", "otf", "mp4", "webm", "mp3", "ogg", "wav", "m4a", "flac", "m3u8", "mpd", "ts", "m4s", "vtt", "map", "wasm",
    )

    private val HINT = Regex(
        "download|file[_-]?down|down[_-]?file|attach|get[_-]?file|file[_-]?get|" +
            "(excel|xlsx?|pdf|hwp|docx?|zip|report|file)[_-]?(down|dn|export)|" +
            "/(down|dn|dwn|dwld)(\\.[a-z]{2,6})?(/|\$)"
    )

    private fun ext(path: String): String {
        val seg = path.substringAfterLast('/')
        val dot = seg.lastIndexOf('.')
        return if (dot < 0) "" else seg.substring(dot + 1).lowercase()
    }

    /**
     * 주소만 보고 후보인가. "ext"(파일 확장자), "hint"(경로·쿼리의 다운로드 단서), 아니면 null.
     * [path]는 경로, [query]는 ? 뒤(없으면 빈 문자열).
     */
    fun urlReason(path: String, query: String): String? {
        val e = ext(path)
        if (e in PAGE_EXT) return null
        if (e in FILE_EXT) return "ext"
        if (HINT.containsMatchIn(path.lowercase())) return "hint"
        if (query.isNotEmpty() && HINT.containsMatchIn("?" + query.take(300).lowercase())) return "hint"
        return null
    }

    /** 페이지·자원 확장자인가(학습·새 창 규칙에서도 뺀다). */
    fun pageLike(path: String): Boolean = ext(path) in PAGE_EXT

    enum class Verdict { DOWNLOAD, PAGE }

    /**
     * 응답이 다운로드인가. PAGE면 WebView에 그대로 돌려준다(WebView가 다시 판정한다: 애매하면 PAGE가 안전하다).
     * WebView가 그리지 못하는 형식(PDF, 압축, 문서, 알 수 없는 application/…)과 attachment는 DOWNLOAD.
     */
    fun classify(contentDisposition: String?, contentType: String?): Verdict {
        if (contentDisposition?.trim()?.startsWith("attachment", ignoreCase = true) == true) return Verdict.DOWNLOAD
        val mime = mimeOf(contentType)
        if (mime.isEmpty()) return Verdict.PAGE
        val top = mime.substringBefore('/')
        val sub = mime.substringAfter('/', "")
        return when (top) {
            "text" -> if (sub == "csv" || sub == "comma-separated-values") Verdict.DOWNLOAD else Verdict.PAGE
            "application" -> when {
                sub in RENDERED_APP || sub.endsWith("+xml") || sub.endsWith("+json") -> Verdict.PAGE
                else -> Verdict.DOWNLOAD
            }
            "binary" -> Verdict.DOWNLOAD
            else -> Verdict.PAGE
        }
    }

    private val RENDERED_APP = setOf(
        "json", "xml", "xhtml+xml", "javascript", "x-javascript", "ecmascript", "wasm", "x-www-form-urlencoded",
        "ogg", "x-mpegurl", "vnd.apple.mpegurl", "signed-exchange", "x-shockwave-flash",
    )

    fun mimeOf(contentType: String?): String = contentType?.substringBefore(';')?.trim()?.lowercase().orEmpty()

    fun charsetOf(contentType: String?): String? {
        val m = Regex("charset\\s*=\\s*\"?([A-Za-z0-9._:-]+)", RegexOption.IGNORE_CASE).find(contentType ?: return null)
        return m?.groupValues?.get(1)
    }

    /**
     * 받았던 다운로드 주소를 기억하는 열쇠: 호스트 + 경로(쿼리 제외). 숫자와 긴 식별자는 뭉갠다
     * (/files/1234/get 과 /files/98/get 을 같은 곳으로 본다).
     */
    fun learnKey(host: String, path: String): String {
        val sb = StringBuilder(host.lowercase())
        for (seg in path.split('/')) {
            if (seg.isEmpty()) continue
            sb.append('/')
            val dot = seg.lastIndexOf('.')
            val stem = if (dot > 0) seg.substring(0, dot) else seg
            val tail = if (dot > 0) seg.substring(dot).lowercase() else ""
            if (stem.length >= 20 && stem.any { it.isDigit() } && stem.all { it.isLetterOrDigit() || it == '-' || it == '_' || it == '%' }) sb.append('*')
            else sb.append(stem.replace(DIGITS, "#"))
            sb.append(tail)
        }
        return sb.toString()
    }

    private val DIGITS = Regex("[0-9]+")
    private val SECOND_LEVEL = setOf("co", "or", "go", "ac", "ne", "re", "pe", "com", "net", "org", "edu", "gov", "mil")

    /** 등록 도메인 근사: 끝 두 마디, "co.kr" 같은 두 마디 최상위면 세 마디. IP 주소는 그대로. */
    fun site(host: String): String {
        val h = host.lowercase().trimEnd('.')
        if (h.isEmpty() || h.all { it.isDigit() || it == '.' } || h.contains(':')) return h
        val parts = h.split('.')
        if (parts.size <= 2) return h
        val n = if (parts.last().length == 2 && parts[parts.size - 2] in SECOND_LEVEL) 3 else 2
        return parts.takeLast(n).joinToString(".")
    }

    fun sameSite(a: String, b: String): Boolean = a.isNotEmpty() && b.isNotEmpty() && site(a) == site(b)

    /** 3xx를 WebView에 돌려줄 수 없어, 최종 주소로 바로 옮겨 가는 작은 문서를 준다(기록에는 최종 주소만 남는다). */
    fun redirectHtml(url: String): String {
        val js = StringBuilder("\"")
        for (c in url) {
            if (c == '"' || c == '\\') js.append('\\').append(c)
            else if (c == '<' || c == '>' || c == '&' || c < ' ' || c.code == 0x2028 || c.code == 0x2029) js.append("\\u").append(String.format("%04x", c.code))
            else js.append(c)
        }
        js.append('"')
        val attr = url.replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;").replace(">", "&gt;")
        return "<!doctype html><meta charset=utf-8><script>location.replace(" + js + ")</script>" +
            "<noscript><meta http-equiv=refresh content=\"0;url=" + attr + "\"></noscript>"
    }

    /** 헤더로 온 파일명이 깨졌는가(EUC-KR 바이트를 UTF-8로 읽으면 U+FFFD가 생긴다). */
    fun garbled(s: String?): Boolean = s != null && s.any { it.code == 0xFFFD }
}
