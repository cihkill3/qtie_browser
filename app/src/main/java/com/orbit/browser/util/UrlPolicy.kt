package com.orbit.browser.util

/** 주소를 화면에 로딩해도 되는지 판단하는 공통 규칙. Android 클래스에 의존하지 않는다. */
object UrlPolicy {

    const val HOME = "orbit://home"
    const val MAX_LENGTH = 8192

    enum class Source { TYPED, SHARED, EXTERNAL_INTENT, HOME_PAGE, RESTORED, BOOKMARK, LOCAL_ITEM, LINK }

    sealed class Decision {
        data class Allow(val url: String) : Decision()
        object Home : Decision()
        data class Reject(val reason: String) : Decision()
    }

    /** 앞뒤 공백과 모든 제어문자(탭·줄바꿈 포함)를 없앤다. 스킴 우회(`java\tscript:`) 방지. */
    fun sanitize(raw: String): String {
        val sb = StringBuilder(raw.length)
        for (c in raw) if (!c.isISOControl()) sb.append(c)
        return sb.toString().trim()
    }

    /** 소문자 스킴(콜론 제외). 스킴이 없으면 null. */
    fun schemeOf(cleaned: String): String? {
        val i = cleaned.indexOf(':')
        if (i <= 0) return null
        val s = cleaned.substring(0, i)
        if (!s[0].isLetter()) return null
        if (!s.all { it.isLetterOrDigit() || it == '+' || it == '-' || it == '.' }) return null
        return s.lowercase()
    }

    fun check(url: String, source: Source): Decision {
        if (url.length > MAX_LENGTH * 2) return Decision.Reject("too long")
        val cleaned = sanitize(url)
        if (cleaned.isEmpty()) return Decision.Reject("empty")
        if (cleaned.length > MAX_LENGTH) return Decision.Reject("too long")
        if (cleaned.equals(HOME, ignoreCase = true)) return Decision.Home
        return when (val scheme = schemeOf(cleaned)) {
            "http", "https" -> Decision.Allow(cleaned)
            "about" ->
                if (cleaned.equals("about:blank", ignoreCase = true) &&
                    (source == Source.RESTORED || source == Source.LINK)
                ) Decision.Allow("about:blank")
                else Decision.Reject("about")
            null -> Decision.Reject("no scheme")
            else -> Decision.Reject("scheme $scheme")
        }
    }
}
