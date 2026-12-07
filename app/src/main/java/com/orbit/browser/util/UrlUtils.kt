package com.orbit.browser.util

import android.net.Uri
import android.util.Patterns
import java.util.Locale

object UrlUtils {

    /**
     * Adres çubuğuna yazılanı ya URL'ye ya da arama sorgusuna çevirir.
     * Jelly'deki davranışın aynısı: boşluk içeriyorsa veya geçerli bir alan
     * adına benzemiyorsa arama motoruna gider.
     */
    fun normalizeOrSearch(input: String, searchTemplate: String): String {
        val text = UrlPolicy.sanitize(input)
        if (text.isEmpty()) return ""

        // 금지 스킴은 그대로 돌려주지 않고 검색어로 취급한다.
        if (UrlPolicy.schemeOf(text) in BLOCKED_SCHEMES) {
            return searchTemplate.replace("%s", Uri.encode(text))
        }

        val hasScheme = text.startsWith("http://", true) ||
            text.startsWith("https://", true) ||
            text.startsWith("ftp://", true)

        if (hasScheme) return text

        val looksLikeHost = !text.contains(' ') &&
            (Patterns.WEB_URL.matcher(text).matches() || text.matches(IP_PORT))

        if (looksLikeHost) return "https://$text"

        return searchTemplate.replace("%s", Uri.encode(text))
    }

    private val BLOCKED_SCHEMES = setOf(
        "about", "javascript", "data", "file", "content", "intent", "blob"
    )

    private val IP_PORT = Regex("""^\d{1,3}(\.\d{1,3}){3}(:\d+)?(/.*)?$""")

    fun host(url: String?): String {
        if (url.isNullOrEmpty()) return ""
        return try {
            Uri.parse(url).host?.lowercase(Locale.ROOT).orEmpty()
        } catch (_: Exception) {
            ""
        }
    }

    /** Adres çubuğunda gösterilecek sade biçim: şema ve `www.` atılır. */
    fun forDisplay(url: String?): String {
        if (url.isNullOrEmpty()) return ""
        // 다른 앱이 건넨 파일의 사본(W29)은 가짜 주소 대신 파일 이름을 보인다
        com.orbit.browser.browser.OpenedFiles.displayName(url)?.let { return it }
        var s = url
        for (p in arrayOf("https://", "http://")) if (s!!.startsWith(p)) { s = s.substring(p.length); break }
        if (s!!.startsWith("www.")) s = s.substring(4)
        return decodeForDisplay(s.removeSuffix("/"))
    }

    /**
     * 표시용: `%EB%8C%80`처럼 적힌 UTF-8 글자(한글 등)를 읽을 수 있게 푼다.
     * ASCII 이스케이프(`%20`, `%2F`, `%3F`…)와 글자·숫자가 아닌 것(방향 제어 문자, 공백류)은
     * 주소의 뜻이나 모양을 바꿀 수 있어 그대로 둔다. 잘못된 UTF-8도 그대로 둔다.
     */
    internal fun decodeForDisplay(s: String): String {
        if (s.indexOf('%') < 0) return s
        val out = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            if (s[i] != '%') { out.append(s[i]); i++; continue }
            // 연속된 %XX 묶음을 바이트로 모은다.
            var j = i
            val bytes = java.io.ByteArrayOutputStream()
            while (j + 2 < s.length && s[j] == '%') {
                val hi = Character.digit(s[j + 1], 16)
                val lo = Character.digit(s[j + 2], 16)
                if (hi < 0 || lo < 0) break
                bytes.write(hi * 16 + lo)
                j += 3
            }
            val arr = bytes.toByteArray()
            if (arr.isEmpty()) { out.append('%'); i++; continue }
            var k = 0
            while (k < arr.size) {
                val lead = arr[k].toInt() and 0xFF
                val n = when {
                    lead < 0x80 -> 1
                    lead in 0xC2..0xDF -> 2
                    lead in 0xE0..0xEF -> 3
                    lead in 0xF0..0xF4 -> 4
                    else -> 1
                }
                var decoded: String? = null
                if (lead >= 0x80 && n > 1 && k + n <= arr.size) {
                    decoded = try {
                        Charsets.UTF_8.newDecoder()
                            .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                            .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
                            .decode(java.nio.ByteBuffer.wrap(arr, k, n)).toString()
                    } catch (_: java.nio.charset.CharacterCodingException) { null }
                    if (decoded != null && !Character.isLetterOrDigit(decoded.codePointAt(0))) decoded = null
                }
                if (decoded != null) {
                    out.append(decoded)
                    k += n
                } else {
                    out.append(s, i + 3 * k, i + 3 * k + 3)
                    k++
                }
            }
            i = j
        }
        return out.toString()
    }

    fun isHttp(url: String?): Boolean =
        url != null && (url.startsWith("http://") || url.startsWith("https://"))

    /** Kullanıcıya gösterilecek sekme başlığı. */
    fun titleOrHost(title: String?, url: String?): String {
        // 다른 앱이 건넨 파일(W29): 제목이 없는 문서는 WebView가 가짜 주소를 제목으로 주므로 파일 이름을 쓴다
        com.orbit.browser.browser.OpenedFiles.displayName(url)?.let { name ->
            if (title.isNullOrBlank() || title.contains(com.orbit.browser.browser.OpenedFiles.HOST_SUFFIX)) return name
        }
        return if (!title.isNullOrBlank()) title else forDisplay(url).ifEmpty { "Yeni sekme" }
    }
}
