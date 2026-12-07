package com.orbit.browser.browser

/** 다운로드 판정과 파일명 정리. Android 클래스에 의존하지 않는 순수 로직. */
object DownloadPolicy {

    private val MEDIA_EXT = setOf("mp4", "webm", "mp3", "ogg", "wav", "m4a", "flac")
    private val FILE_EXT = setOf(
        "apk", "zip", "pdf", "rar", "7z", "tar", "gz", "iso", "exe", "msi", "dmg",
        "doc", "docx", "xls", "xlsx", "ppt", "pptx", "epub"
    )

    fun extensionOf(url: String): String {
        val path = url.substringBefore('#').substringBefore('?')
        val seg = path.substringAfterLast('/')
        if (!seg.contains('.')) return ""
        return seg.substringAfterLast('.').lowercase()
    }

    /** true면 이동을 가로채 다운로드 후보로 다룬다. 영상·음성은 절대 가로채지 않는다. */
    fun interceptNavigation(url: String, isMainFrame: Boolean, hasGesture: Boolean): Boolean {
        if (!isMainFrame || !hasGesture) return false
        val ext = extensionOf(url)
        if (ext in MEDIA_EXT) return false
        return ext in FILE_EXT
    }

    /**
     * 받은 것이 파일이 아니라 웹 페이지(로그인 화면·오류 안내)로 보이는가 (W20-1).
     * 파일을 기대했는데(pdf 같은 확장자나 html이 아닌 MIME) 실제 응답이 HTML이면 그렇다고 본다.
     */
    fun looksLikeErrorPage(name: String, expectedMime: String?, actualMime: String?): Boolean {
        val actual = actualMime?.substringBefore(';')?.trim()?.lowercase() ?: return false
        if (actual != "text/html" && actual != "application/xhtml+xml") return false
        val expected = expectedMime?.substringBefore(';')?.trim()?.lowercase().orEmpty()
        if (expected == "text/html" || expected == "application/xhtml+xml") return false
        val ext = extensionOf(name)
        if (ext in FILE_EXT || ext in MEDIA_EXT) return true
        return expected.isNotEmpty() && expected != "application/octet-stream" && !expected.startsWith("text/")
    }

    class DataUrl(val mime: String, val base64: Boolean, val payload: String)

    /** data: 주소를 나눈다. 형식이 아니면 null. */
    fun parseDataUrl(url: String): DataUrl? {
        if (!url.startsWith("data:", ignoreCase = true)) return null
        val comma = url.indexOf(',')
        if (comma < 0) return null
        val parts = url.substring(5, comma).split(';')
        val mime = parts[0].trim().lowercase().ifEmpty { "text/plain" }
        val b64 = parts.drop(1).any { it.trim().equals("base64", ignoreCase = true) }
        return DataUrl(mime, b64, url.substring(comma + 1))
    }

    /** 페이지가 알려 준 이름(download 속성 등)을 정리한다. 없으면 "download" + MIME에 맞는 확장자. */
    fun cleanName(raw: String?, mime: String?): String {
        var name = sanitize(raw.orEmpty())
        if (name.isEmpty()) name = "download"
        if (!name.contains('.')) extForMime(mime)?.let { name += ".$it" }
        return limit(name)
    }

    private const val MAX_NAME = 100

    /**
     * 받을 파일 이름 (W25-7). Content-Disposition(RFC 6266: filename*, filename)에서 꺼내고, 없으면 주소의 마지막 마디.
     * 옛 국내 서버가 쓰는 모양도 읽는다: %로 인코딩한 이름(UTF-8, 아니면 EUC-KR/CP949), RFC 2047(=?UTF-8?B?…?=),
     * filename*=EUC-KR''…. [latin1]이 true면 헤더 바이트가 그대로 한 글자씩(ISO-8859-1) 들어 있는 문자열로 보고
     * UTF-8 → CP949 순으로 다시 읽는다(페이지의 fetch가 준 헤더).
     *
     * 헤더에 인코딩 없이 실린 EUC-KR 바이트는 WebView와 시스템 HTTP가 U+FFFD로 바꿔 넘기므로 여기서는 되살릴 수 없다:
     * 그런 이름은 "download" + 확장자로 둔다. 부르는 쪽이 [garbled]를 보고 원래 바이트를 다시 읽어 온다(NameProbe).
     */
    fun fileName(url: String, contentDisposition: String?, mime: String?, latin1: Boolean = false): String {
        var raw = fromDisposition(contentDisposition, latin1)
        if (raw != null && garbled(raw)) raw = "download" + asciiExt(raw)
        if (raw.isNullOrBlank()) {
            val seg = url.substringBefore('#').substringBefore('?').substringAfterLast('/')
            raw = decodePercent(seg)
        }
        var name = sanitize(raw)
        if (name.isEmpty()) name = "download"
        if (!name.contains('.')) {
            val ext = extForMime(mime)
            if (ext != null) name += ".$ext"
        }
        return limit(name)
    }

    /** 헤더로 온 이름이 깨졌는가(UTF-8이 아닌 바이트를 UTF-8로 읽으면 U+FFFD가 생긴다). */
    fun garbled(s: String?): Boolean = s != null && s.any { it.code == 0xFFFD }

    /** 깨진 이름에서 살릴 수 있는 것: 끝의 ASCII 확장자(".hwp"). 없으면 빈 문자열. */
    private fun asciiExt(s: String): String {
        val dot = s.lastIndexOf('.')
        if (dot < 0) return ""
        val ext = s.substring(dot + 1).trim().trim('"')
        return if (ext.length in 1..10 && ext.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' }) "." + ext.lowercase() else ""
    }

    /** Content-Disposition에서 파일 이름을 꺼낸다. 없으면 null. filename*가 filename보다 먼저다(RFC 6266). */
    internal fun fromDisposition(cd: String?, latin1: Boolean = false): String? {
        if (cd.isNullOrBlank()) return null
        val params = dispositionParams(cd)
        params["filename*"]?.let { v -> extValue(v)?.takeIf { it.isNotBlank() }?.let { return it } }
        val plain = params["filename"]?.takeIf { it.isNotBlank() } ?: return null
        return decodePlain(plain, latin1)
    }

    /** "attachment; a=b; c=\"d;e\"" → {a=b, c=d;e}. 이름은 소문자. 따옴표 안의 \" 와 \\ 만 푼다(옛 서버의 C:\dir\이름 보존). */
    internal fun dispositionParams(cd: String): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        val n = cd.length
        // 첫 마디(attachment/inline)는 건너뛴다. "filename=x"만 보내는 서버는 처음부터 읽는다
        var i = if (cd.trimStart().startsWith("filename", ignoreCase = true)) 0 else cd.indexOf(';').let { if (it < 0) n else it + 1 }
        while (i < n) {
            while (i < n && (cd[i] == ' ' || cd[i] == '\t' || cd[i] == ';')) i++
            val eq = cd.indexOf('=', i)
            if (eq < 0) break
            val semi = cd.indexOf(';', i)
            if (semi in 0 until eq) { i = semi + 1; continue }
            val key = cd.substring(i, eq).trim().lowercase()
            i = eq + 1
            while (i < n && (cd[i] == ' ' || cd[i] == '\t')) i++
            val sb = StringBuilder()
            if (i < n && cd[i] == '"') {
                i++
                while (i < n && cd[i] != '"') {
                    if (cd[i] == '\\' && i + 1 < n && (cd[i + 1] == '"' || cd[i + 1] == '\\')) i++
                    sb.append(cd[i]); i++
                }
                i++
                while (i < n && cd[i] != ';') i++
            } else {
                while (i < n && cd[i] != ';') { sb.append(cd[i]); i++ }
            }
            if (key.isNotEmpty() && key !in out) out[key] = sb.toString().trim()
        }
        return out
    }

    /** RFC 5987 값: charset'언어'%인코딩. 형식이 아니면 그냥 %인코딩으로 읽는다. */
    private fun extValue(v: String): String? {
        val q1 = v.indexOf('\'')
        val q2 = if (q1 >= 0) v.indexOf('\'', q1 + 1) else -1
        if (q2 < 0) return decodePercent(v)
        val bytes = percentBytes(v.substring(q2 + 1))
        return decodeWith(bytes, v.substring(0, q1).trim()) ?: smart(bytes) ?: String(bytes, Charsets.UTF_8)
    }

    private val ENCODED_WORD = Regex("=\\?([A-Za-z0-9._:-]+)\\?([BbQq])\\?([^?]*)\\?=")

    /** filename 값. RFC 2047, %인코딩, ([latin1]이면) 바이트 그대로인 문자열을 읽는다. 이미 맞는 이름은 그대로. */
    internal fun decodePlain(s: String, latin1: Boolean = false): String {
        if (garbled(s)) return s
        if (ENCODED_WORD.containsMatchIn(s)) {
            // 이어진 조각 사이의 공백은 버린다
            val joined = s.replace(Regex("\\?=\\s+=\\?"), "?==?")
            return ENCODED_WORD.replace(joined) { m ->
                val bytes = try {
                    if (m.groupValues[2].equals("B", ignoreCase = true)) java.util.Base64.getMimeDecoder().decode(m.groupValues[3])
                    else percentBytes(m.groupValues[3].replace('_', ' ').replace('=', '%'))
                } catch (_: Exception) { return@replace m.value }
                decodeWith(bytes, m.groupValues[1]) ?: smart(bytes) ?: m.value
            }
        }
        var t = s
        if (latin1 && t.any { it.code >= 0x80 } && t.all { it.code <= 0xFF }) {
            t = smart(t.toByteArray(Charsets.ISO_8859_1)) ?: t
        }
        return if (PERCENT.containsMatchIn(t)) decodePercent(t) else t
    }

    private val PERCENT = Regex("%[0-9A-Fa-f]{2}")

    /** %XX를 바이트로 풀어 UTF-8, 아니면 CP949로 읽는다. 어느 쪽도 아니면 원래 문자열. '+'는 그대로 둔다. */
    internal fun decodePercent(s: String): String {
        if (!PERCENT.containsMatchIn(s)) return s
        return smart(percentBytes(s)) ?: s
    }

    private fun percentBytes(s: String): ByteArray {
        val o = java.io.ByteArrayOutputStream(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '%' && i + 2 < s.length && hex(s[i + 1]) >= 0 && hex(s[i + 2]) >= 0) {
                o.write(hex(s[i + 1]) * 16 + hex(s[i + 2])); i += 3
            } else {
                val b = c.toString().toByteArray(Charsets.UTF_8)
                o.write(b, 0, b.size); i++
            }
        }
        return o.toByteArray()
    }

    private fun hex(c: Char): Int = when (c) {
        in '0'..'9' -> c - '0'
        in 'a'..'f' -> c - 'a' + 10
        in 'A'..'F' -> c - 'A' + 10
        else -> -1
    }

    private fun strict(bytes: ByteArray, cs: java.nio.charset.Charset): String? = try {
        cs.newDecoder().onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
            .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
            .decode(java.nio.ByteBuffer.wrap(bytes)).toString()
    } catch (_: Exception) { null }

    private fun decodeWith(bytes: ByteArray, charset: String): String? {
        if (charset.equals("euc-kr", ignoreCase = true) || charset.equals("ks_c_5601-1987", ignoreCase = true) || charset.equals("cp949", ignoreCase = true)) {
            return cp949?.let { strict(bytes, it) }
        }
        val cs = try { java.nio.charset.Charset.forName(charset) } catch (_: Exception) { return null }
        return strict(bytes, cs)
    }

    /** CP949는 EUC-KR을 품는다. 기기마다 이름이 달라 있는 것을 쓴다. */
    private val cp949: java.nio.charset.Charset? by lazy {
        arrayOf("x-windows-949", "windows-949", "MS949", "EUC-KR").firstNotNullOfOrNull { n ->
            try { java.nio.charset.Charset.forName(n) } catch (_: Exception) { null }
        }
    }

    /**
     * 인코딩을 모르는 바이트: UTF-8로 맞게 읽히면 UTF-8, 아니면 CP949(EUC-KR 포함)로 읽어 한글·한자·가나가 나올 때만 받는다.
     * 둘 다 아니면 null.
     */
    internal fun smart(bytes: ByteArray): String? {
        strict(bytes, Charsets.UTF_8)?.let { return it }
        val k = cp949?.let { strict(bytes, it) } ?: return null
        // 한글 음절, 한글 자모(호환), 한자, 가나
        return if (k.any { it.code in 0xAC00..0xD7A3 || it.code in 0x3130..0x318F || it.code in 0x4E00..0x9FFF || it.code in 0x3040..0x30FF }) k else null
    }

    private fun sanitize(s: String): String {
        // 경로 구분자 뒤쪽만 남기고 제어·금지 문자 제거, 앞쪽 점 제거(숨김·상위 경로 방지)
        val last = s.substringAfterLast('/').substringAfterLast('\\')
        return last.filter { it >= ' ' && it !in "<>:\"|?*" }.trim().trimStart('.').trim()
    }

    private fun limit(name: String): String {
        if (name.length <= MAX_NAME) return name
        val dot = name.lastIndexOf('.')
        if (dot <= 0 || name.length - dot > 10) return name.take(MAX_NAME)
        val ext = name.substring(dot)
        return name.take(MAX_NAME - ext.length) + ext
    }

    private fun extForMime(mime: String?): String? = when (mime?.substringBefore(';')?.trim()?.lowercase()) {
        "application/pdf" -> "pdf"
        "application/zip" -> "zip"
        "application/vnd.android.package-archive" -> "apk"
        "text/plain" -> "txt"
        "text/csv" -> "csv"
        "text/html" -> "html"
        "application/json" -> "json"
        "application/xml", "text/xml" -> "xml"
        "image/png" -> "png"
        "image/jpeg" -> "jpg"
        "image/gif" -> "gif"
        "image/webp" -> "webp"
        "image/svg+xml" -> "svg"
        "application/vnd.ms-excel" -> "xls"
        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" -> "xlsx"
        "application/msword" -> "doc"
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document" -> "docx"
        "application/x-hwp", "application/haansofthwp", "application/vnd.hancom.hwp" -> "hwp"
        else -> null
    }
}
