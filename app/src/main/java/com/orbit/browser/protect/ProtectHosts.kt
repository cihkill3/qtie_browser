package com.orbit.browser.protect

/**
 * 보호 연결 사이트 목록 (W16). 한 줄에 하나: `example.com`(그 도메인과 하위 도메인) 또는
 * `*.example.com`(하위 도메인만). Android에 의존하지 않는다 (단위 시험용).
 */
object ProtectHosts {
    const val MAX = 500
    private val LABEL = Regex("^[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?$")

    /** 입력 한 줄을 목록 항목으로. 주소를 붙여 넣어도 호스트만 남긴다. 쓸 수 없으면 null. */
    fun normalize(raw: String): String? {
        var s = raw.trim().lowercase()
        if (s.isEmpty() || s.startsWith("#")) return null
        s = s.substringAfter("://").substringBefore('/').substringBefore('?').substringBefore('#')
        s = s.substringAfterLast('@').trimEnd('.')
        if (!s.startsWith("[")) s = s.substringBefore(':')
        val wild = s.startsWith("*.")
        val h = if (wild) s.removePrefix("*.") else s
        val labels = h.split('.')
        if (labels.size < 2 || labels.any { !LABEL.matches(java.net.IDN.toASCII(it, java.net.IDN.ALLOW_UNASSIGNED)) }) return null
        val ascii = labels.joinToString(".") { java.net.IDN.toASCII(it, java.net.IDN.ALLOW_UNASSIGNED) }
        return if (wild) "*.$ascii" else ascii
    }

    /** 텍스트(줄·쉼표·공백 구분)를 목록으로. 중복 제거, 순서 유지, [MAX]개까지. */
    fun parse(text: String): List<String> =
        text.split('\n', ',', ' ', '\t', ';').mapNotNull { normalize(it) }.distinct().take(MAX)

    fun toText(list: List<String>): String = list.joinToString("\n")

    /** [host]가 목록에 걸리는가. */
    fun matches(host: String, list: List<String>): Boolean {
        val h = host.lowercase().trimEnd('.')
        if (h.isEmpty()) return false
        return list.any { e ->
            if (e.startsWith("*.")) h.endsWith(e.substring(1))
            else h == e || h.endsWith(".$e")
        }
    }

    /** WebView 프록시 규칙: `example.com`은 자신과 하위 도메인 둘 다. */
    fun proxyRules(list: List<String>): List<String> =
        list.flatMap { if (it.startsWith("*.")) listOf(it) else listOf(it, "*.$it") }.distinct()

    /** 목록에서 [host]를 직접 넣은 항목(같은 호스트, 또는 그 상위 도메인)을 뺀다. 와일드카드 항목은 그대로. */
    fun remove(host: String, list: List<String>): List<String> {
        val h = host.lowercase()
        return list.filterNot { !it.startsWith("*.") && (h == it || h.endsWith(".$it")) }
    }
}
