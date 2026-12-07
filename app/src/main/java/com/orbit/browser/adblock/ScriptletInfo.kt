package com.orbit.browser.adblock

/**
 * 진단 표시용 (W12): 엔진이 돌려준 scriptlet 글자에서 실제로 불리는 scriptlet 이름과 횟수를 뽑는다.
 * 엔진은 규칙마다 `try { 이름(인자…) } catch …`로 감싸 부른다. 이름은 uBO 표기(json-prune-fetch-response)로 바꾼다.
 */
object ScriptletInfo {
    private val CALL = Regex("""try\s*\{\s*([A-Za-z_$][\w$]*)\s*\(""")

    fun calls(src: String): List<Pair<String, Int>> =
        CALL.findAll(src).map { kebab(it.groupValues[1]) }
            .groupingBy { it }.eachCount().toList().sortedByDescending { it.second }

    fun kebab(name: String): String =
        name.replace(Regex("([a-z0-9])([A-Z])"), "$1-$2").lowercase()

    fun summary(src: String): String = calls(src).joinToString(", ") { (n, c) -> if (c > 1) "$n ×$c" else n }
}
