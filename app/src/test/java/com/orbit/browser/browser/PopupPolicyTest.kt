package com.orbit.browser.browser

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PopupPolicyTest {
    @Test fun gestureFromWebViewIsAllowed() {
        assertTrue(PopupPolicy.allow(true, 100_000, 0, -1))
    }

    @Test fun withinFiveSecondsOfInputIsAllowedOnce() {
        // ajax 콜백에서 부른 window.open: 입력 1.5초 뒤
        assertTrue(PopupPolicy.allow(false, 11_500, 10_000, -1))
        // 같은 입력으로 두 번째 창은 열지 않는다
        assertFalse(PopupPolicy.allow(false, 11_600, 10_000, 10_000))
        // 새 입력이 있으면 다시 하나
        assertTrue(PopupPolicy.allow(false, 12_500, 12_000, 10_000))
    }

    @Test fun afterFiveSecondsOrWithoutInputIsBlocked() {
        assertFalse(PopupPolicy.allow(false, 16_000, 10_000, -1))
        assertFalse(PopupPolicy.allow(false, 16_000, 0, -1))
        assertTrue(PopupPolicy.allow(false, 15_000, 10_000, -1))
    }
}
