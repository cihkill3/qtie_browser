package com.orbit.browser.browser

/** shouldOverrideUrlLoading에서 이동을 누가 처리할지. */
enum class ExternalDecision { WEBVIEW, BLOCK, ASK, OPEN }

/** 외부 앱으로 넘기지 않고 WebView가 처리하는 스킴. */
internal val INTERNAL_SCHEMES = setOf("data", "blob", "javascript", "about", "file", "filesystem", "content")

/**
 * - http/https와 브라우저 내부 스킴(data:, blob:, javascript:, about:, file: …) → WebView
 *   (메인 프레임 data: 이동은 Chromium이 막는다).
 * - 하위 프레임(광고·삽입 iframe)의 외부 스킴: 사용자가 누른 것만 외부 앱, 아니면 조용히 막는다.
 * - 메인 프레임의 외부 스킴: 누른 것이면 외부 앱, 조작 없는 이동이면 묻는다.
 */
fun externalDecision(scheme: String?, mainFrame: Boolean, gesture: Boolean): ExternalDecision {
    val s = scheme?.lowercase()
    if (s == null || s == "http" || s == "https" || s in INTERNAL_SCHEMES) return ExternalDecision.WEBVIEW
    if (!mainFrame) return if (gesture) ExternalDecision.OPEN else ExternalDecision.BLOCK
    return if (gesture) ExternalDecision.OPEN else ExternalDecision.ASK
}
