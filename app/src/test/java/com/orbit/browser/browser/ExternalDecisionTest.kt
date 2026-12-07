package com.orbit.browser.browser

import org.junit.Assert.assertEquals
import org.junit.Test

class ExternalDecisionTest {
    @Test fun webSchemesStayInWebView() {
        for (s in listOf(null, "http", "https", "HTTPS")) for (m in listOf(true, false)) for (g in listOf(true, false))
            assertEquals(ExternalDecision.WEBVIEW, externalDecision(s, m, g))
    }

    @Test fun internalSchemesNeverGoExternal() {
        // 1129 휴대폰: m.ppomppu 하위 프레임의 data:text/html;base64 이동이 "다른 앱(data:)" 확인창을 띄웠다.
        for (s in listOf("data", "blob", "javascript", "about", "file", "filesystem", "content", "DATA"))
            for (m in listOf(true, false)) for (g in listOf(true, false))
                assertEquals(s, ExternalDecision.WEBVIEW, externalDecision(s, m, g))
    }

    @Test fun subframeExternalWithoutGestureIsBlockedSilently() {
        assertEquals(ExternalDecision.BLOCK, externalDecision("intent", false, false))
        assertEquals(ExternalDecision.BLOCK, externalDecision("market", false, false))
        assertEquals(ExternalDecision.BLOCK, externalDecision("tel", false, false))
        assertEquals(ExternalDecision.OPEN, externalDecision("tel", false, true))
    }

    @Test fun mainFrameExternal() {
        assertEquals(ExternalDecision.ASK, externalDecision("tel", true, false))
        assertEquals(ExternalDecision.OPEN, externalDecision("intent", true, true))
    }
}
