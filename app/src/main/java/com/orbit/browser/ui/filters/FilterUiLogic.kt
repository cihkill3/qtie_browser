package com.orbit.browser.ui.filters

import java.net.URI

/** 필터 설정 화면의 순수 로직. Android에 의존하지 않아 JVM에서 시험한다. */
object FilterUiLogic {

    enum class UrlCheck { OK, EMPTY, INVALID, NOT_HTTPS, EXECUTABLE }

    /** 실행 코드로 보이는 확장자. 텍스트 규칙 목록만 받는다. */
    private val EXEC_EXT = listOf(".js", ".mjs", ".so", ".dex", ".jar", ".apk", ".zip", ".exe")

    fun checkUserUrl(raw: String): UrlCheck {
        val s = raw.trim()
        if (s.isEmpty()) return UrlCheck.EMPTY
        val uri = try { URI(s) } catch (e: Exception) { return UrlCheck.INVALID }
        if (uri.host.isNullOrEmpty()) return UrlCheck.INVALID
        if (!"https".equals(uri.scheme, ignoreCase = true)) return UrlCheck.NOT_HTTPS
        val path = (uri.path ?: "").lowercase()
        if (EXEC_EXT.any { path.endsWith(it) }) return UrlCheck.EXECUTABLE
        return UrlCheck.OK
    }

    /** 사용자 목록 id. AdblockService.refreshNow의 규칙과 같아야 규칙 수를 찾을 수 있다. */
    fun customId(url: String): String = com.orbit.browser.adblock.AdblockService.customListId(url)

    /** 갱신 주기 슬라이더 값(0 기준)을 시간으로. 6~168. */
    fun hoursFromProgress(progress: Int): Int = (progress + 6).coerceIn(6, 168)

    fun progressFromHours(hours: Int): Int = hours.coerceIn(6, 168) - 6

    /** 짧은 규칙 수. null이면 아직 모름. */
    fun formatCount(n: Int?): String = when {
        n == null -> "-"
        n < 1000 -> n.toString()
        n < 10_000 -> String.format(java.util.Locale.US, "%.1fk", n / 1000.0)
        else -> "${n / 1000}k"
    }

    /** 마지막 성공 이후 경과를 (값, 단위)로. 단위: 0=방금, 1=분, 2=시간, 3=일. 기록 없으면 null. */
    fun ago(lastMs: Long, nowMs: Long): Pair<Int, Int>? {
        if (lastMs <= 0) return null
        val m = ((nowMs - lastMs) / 60_000L).coerceAtLeast(0)
        return when {
            m < 1 -> 0 to 0
            m < 60 -> m.toInt() to 1
            m < 60 * 24 -> (m / 60).toInt() to 2
            else -> (m / (60 * 24)).toInt() to 3
        }
    }
}
