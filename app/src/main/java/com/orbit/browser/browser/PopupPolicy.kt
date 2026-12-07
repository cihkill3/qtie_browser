package com.orbit.browser.browser

/**
 * 새 창(window.open, target=_blank) 허용 판정 (W20-1). Android 클래스에 의존하지 않는 순수 로직.
 *
 * Chrome과 같은 기준: 사용자 입력 뒤 [ACTIVATION_MS] 안이면 허용하고, 입력 하나로는 창 하나만 연다.
 * WebView가 사용자 조작이 있다고 알려 준 경우(userGesture)는 그대로 허용한다.
 */
object PopupPolicy {
    const val ACTIVATION_MS = 5000L

    /**
     * @param lastInputAt 연 쪽 WebView의 마지막 터치·키 입력 시각(없으면 0)
     * @param usedInputAt 이미 새 창을 연 입력의 시각(없으면 -1)
     */
    fun allow(userGesture: Boolean, now: Long, lastInputAt: Long, usedInputAt: Long): Boolean {
        if (userGesture) return true
        if (lastInputAt <= 0L || now - lastInputAt > ACTIVATION_MS) return false
        return usedInputAt != lastInputAt
    }
}
