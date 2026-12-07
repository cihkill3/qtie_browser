package com.orbit.browser.util

import com.orbit.browser.util.UrlPolicy.Decision
import com.orbit.browser.util.UrlPolicy.Source
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UrlPolicyTest {
    private fun rejected(u: String, s: Source = Source.TYPED) =
        assertTrue("$u should reject", UrlPolicy.check(u, s) is Decision.Reject)

    @Test fun allowsHttp() {
        assertEquals(Decision.Allow("https://a.com/x"), UrlPolicy.check("  https://a.com/x\n", Source.TYPED))
        assertEquals(Decision.Allow("HTTP://a.com"), UrlPolicy.check("HTTP://a.com", Source.LINK))
    }

    @Test fun bypassForms() {
        for (u in listOf("javascript:alert(1)", "JaVaScRiPt:alert(1)", " \t\n javascript:x",
            "java\tscript:x", "java\nscript:x", "jav\u0000ascript:x", "file:///sdcard/a", "content://x/y",
            "data:text/html,hi", "intent://x#Intent;end", "blob:https://a/b", "ftp://a.com", "tel:1"))
            for (s in Source.values()) rejected(u, s)
    }

    @Test fun aboutBlank() {
        for (s in Source.values()) {
            val d = UrlPolicy.check("about:blank", s)
            if (s == Source.RESTORED || s == Source.LINK) assertEquals(Decision.Allow("about:blank"), d)
            else assertTrue(d is Decision.Reject)
        }
        rejected("about:config", Source.RESTORED)
    }

    @Test fun home() {
        assertEquals(Decision.Home, UrlPolicy.check("orbit://home", Source.RESTORED))
        assertEquals(Decision.Home, UrlPolicy.check(" ORBIT://Home ", Source.HOME_PAGE))
        rejected("orbit://other")
    }

    @Test fun length() {
        val ok = "https://a.com/" + "a".repeat(UrlPolicy.MAX_LENGTH - 14)
        assertTrue(UrlPolicy.check(ok, Source.TYPED) is Decision.Allow)
        rejected(ok + "a")
        rejected("")
        rejected("   ")
    }
}
