package com.orbit.browser.browser.download

import java.nio.charset.Charset

/**
 * 폼 값을 application/x-www-form-urlencoded 로 만든다 (W20-1). Android 클래스에 의존하지 않는 순수 로직.
 *
 * 페이지 스크립트는 UTF-8로만 인코딩할 수 있어, EUC-KR 같은 문서에서 보낸 POST를 다시 보낼 때는
 * 앱이 문서의 문자 집합으로 인코딩해 준다. 규칙은 브라우저와 같다: 줄바꿈은 CRLF, 빈칸은 '+',
 * 그 문자 집합으로 못 쓰는 글자는 &#코드; 로 바꾼 뒤 인코딩.
 */
object FormEncoder {

    fun encode(entries: List<Pair<String, String>>, charsetName: String?): String {
        val cs = try { Charset.forName(charsetName?.ifBlank { null } ?: "UTF-8") } catch (_: Exception) { Charsets.UTF_8 }
        return entries.joinToString("&") { (k, v) -> component(k, cs) + "=" + component(v, cs) }
    }

    internal fun component(raw: String, cs: Charset): String {
        val s = raw.replace("\r\n", "\n").replace('\r', '\n').replace("\n", "\r\n")
        val enc = cs.newEncoder()
        val sb = StringBuilder(s.length + 16)
        var i = 0
        while (i < s.length) {
            val cp = s.codePointAt(i)
            val n = Character.charCount(cp)
            val part = s.substring(i, i + n)
            i += n
            if (cp < 0x80) { ascii(sb, cp); continue }
            if (enc.canEncode(part)) {
                for (b in part.toByteArray(cs)) pct(sb, b.toInt() and 0xFF)
            } else {
                for (ch in "&#$cp;") ascii(sb, ch.code)
            }
        }
        return sb.toString()
    }

    private fun ascii(sb: StringBuilder, c: Int) {
        val ch = c.toChar()
        when {
            ch in 'a'..'z' || ch in 'A'..'Z' || ch in '0'..'9' || ch == '*' || ch == '-' || ch == '.' || ch == '_' -> sb.append(ch)
            ch == ' ' -> sb.append('+')
            else -> pct(sb, c)
        }
    }

    private const val HEX = "0123456789ABCDEF"
    private fun pct(sb: StringBuilder, b: Int) {
        sb.append('%').append(HEX[(b shr 4) and 0xF]).append(HEX[b and 0xF])
    }
}
