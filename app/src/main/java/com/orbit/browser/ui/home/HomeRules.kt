package com.orbit.browser.ui.home

import com.orbit.browser.data.store.LocalItem

/** 로컬 페이지 순수 규칙 (5.7). Android 클래스에 의존하지 않는다. */
object HomeRules {
    const val MAX_TITLE = 200
    const val MAX_URL = 8192
    const val MAX_ITEMS = 1000

    /** 입력 주소를 정리한다. 스킴이 없으면 https를 붙인다. 비면 null. */
    fun normalizeInput(raw: String): String? {
        val s = raw.trim()
        if (s.isEmpty()) return null
        return if (s.contains("://")) s else "https://$s"
    }

    /** 주소에서 호스트만 뽑는다(소문자). 없으면 빈 문자열. */
    fun hostOf(url: String): String = parts(url)?.host.orEmpty()

    /**
     * 중복 비교 키. 호스트 대소문자와 기본 포트(http 80, https 443)만 통일한다.
     * 경로·쿼리·스킴은 그대로 둔다.
     */
    fun dedupKey(url: String): String {
        val p = parts(url) ?: return url.trim()
        val defaultPort = when (p.scheme.lowercase()) {
            "http" -> "80"
            "https" -> "443"
            else -> null
        }
        val port = if (p.port == null || p.port == defaultPort) "" else ":${p.port}"
        return "${p.scheme}://${p.userInfo}${p.host}$port${p.rest}"
    }

    fun findDuplicate(items: List<LocalItem>, url: String, excludeId: String? = null): LocalItem? {
        val key = dedupKey(url)
        return items.firstOrNull { it.id != excludeId && dedupKey(it.url) == key }
    }

    sealed class Check {
        object Ok : Check()
        object InvalidUrl : Check()
        object TooLong : Check()
        object Full : Check()
        data class Duplicate(val existing: LocalItem) : Check()
    }

    /** 추가·편집 전 검사. 편집이면 [excludeId]에 자기 id를 준다. */
    fun check(items: List<LocalItem>, title: String, url: String, excludeId: String? = null): Check {
        if (title.length > MAX_TITLE || url.length > MAX_URL) return Check.TooLong
        if (hostOf(url).isEmpty()) return Check.InvalidUrl
        if (excludeId == null && items.size >= MAX_ITEMS) return Check.Full
        findDuplicate(items, url, excludeId)?.let { return Check.Duplicate(it) }
        return Check.Ok
    }

    /** 제목이 비면 호스트. */
    fun titleOrHost(title: String, url: String): String =
        title.trim().ifEmpty { hostOf(url) }.take(MAX_TITLE)

    fun clampColumns(v: Int): Int = v.coerceIn(3, 6)

    /** [from] 위치 항목을 [to] 위치로 옮긴 id 순서. 범위 밖이면 그대로. */
    fun moved(ids: List<String>, from: Int, to: Int): List<String> {
        if (from !in ids.indices || to !in ids.indices || from == to) return ids
        val out = ids.toMutableList()
        out.add(to, out.removeAt(from))
        return out
    }

    /** 이니셜 한 글자. */
    fun initial(label: String): String = label.trim().take(1).uppercase()

    private class Parts(
        val scheme: String,
        val userInfo: String,
        val host: String,
        val port: String?,
        val rest: String,
    )

    private val URL_RE = Regex("^([A-Za-z][A-Za-z0-9+.-]*)://([^/?#]*)(.*)$", RegexOption.DOT_MATCHES_ALL)

    private fun parts(url: String): Parts? {
        val m = URL_RE.matchEntire(url.trim()) ?: return null
        val authority = m.groupValues[2]
        val at = authority.lastIndexOf('@')
        val userInfo = if (at >= 0) authority.substring(0, at + 1) else ""
        var hostPort = authority.substring(at + 1)
        var port: String? = null
        val colon = hostPort.lastIndexOf(':')
        if (colon >= 0 && !hostPort.endsWith("]")) {
            port = hostPort.substring(colon + 1)
            hostPort = hostPort.substring(0, colon)
            if (port.isEmpty()) port = null
        }
        if (hostPort.isEmpty()) return null
        return Parts(m.groupValues[1], userInfo, hostPort.lowercase(), port, m.groupValues[3])
    }
}
