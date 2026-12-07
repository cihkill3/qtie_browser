package com.orbit.browser.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SoundGateTest {

    @Test fun siteOfUsesRegistrableDomain() {
        assertEquals("youtube.com", SoundGate.siteOf("https://m.youtube.com/watch?v=x"))
        assertEquals("youtube.com", SoundGate.siteOf("https://www.youtube.com/"))
        assertEquals("example.co.kr", SoundGate.siteOf("http://a.b.example.co.kr:8080/p?q=1"))
        assertEquals("10.0.2.2", SoundGate.siteOf("http://10.0.2.2:19876/snd"))
        assertEquals("example.com", SoundGate.siteOf("https://user:pw@example.com/x"))
        assertEquals("", SoundGate.siteOf("about:blank"))
        assertEquals("", SoundGate.siteOf("blob:https://example.com/1"))
        assertEquals("", SoundGate.siteOf(""))
    }

    @Test fun nothingAllowedBeforeTap() {
        val g = SoundGate()
        assertFalse(g.navigate("https://m.youtube.com/watch?v=x"))
        assertEquals("", g.site)
    }

    @Test fun tapAllowsReloadAndSameSiteNavigation() {
        val g = SoundGate()
        assertTrue(g.tap("https://m.youtube.com/watch?v=x"))
        assertTrue(g.navigate("https://m.youtube.com/watch?v=x"))
        assertTrue(g.navigate("https://www.youtube.com/watch?v=y"))
    }

    @Test fun requestDoesNotChangeMemory() {
        val g = SoundGate()
        g.tap("https://m.youtube.com/")
        assertFalse(g.allows("https://example.com/file.zip"))
        assertTrue(g.allows("https://m.youtube.com/watch?v=x"))
        assertEquals("youtube.com", g.site)
        assertFalse(g.allows("about:blank"))
    }

    @Test fun otherSiteClearsMemory() {
        val g = SoundGate()
        g.tap("https://m.youtube.com/")
        assertFalse(g.navigate("https://example.com/"))
        assertFalse(g.navigate("https://m.youtube.com/"))
    }

    @Test fun nonWebPageKeepsMemoryButIsNotAllowed() {
        val g = SoundGate()
        g.tap("https://m.youtube.com/")
        assertFalse(g.navigate("about:blank"))
        assertTrue(g.navigate("https://m.youtube.com/"))
        assertFalse(g.tap("about:blank"))
        assertEquals("youtube.com", g.site)
    }
}
