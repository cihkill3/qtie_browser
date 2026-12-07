package com.orbit.browser.browser

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TabPostedTest {
    @Test fun postIsRememberedAndGetClearsIt() {
        val t = Tab(1, incognito = false)
        t.noteMainFrameRequest("https://a/form", "POST")
        assertTrue(t.wasPosted("https://a/form"))
        assertFalse(t.wasPosted("https://a/other"))
        t.noteMainFrameRequest("https://a/form", "GET")
        assertFalse(t.wasPosted("https://a/form"))
    }

    @Test fun keepsAtMost32() {
        val t = Tab(1, incognito = false)
        for (i in 0 until 40) t.noteMainFrameRequest("https://a/$i", "post")
        assertFalse(t.wasPosted("https://a/0"))
        assertTrue(t.wasPosted("https://a/39"))
    }
}
