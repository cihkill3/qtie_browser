package com.orbit.browser.protect

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProtectHostsTest {
    @Test fun normalize() {
        assertEquals("example.com", ProtectHosts.normalize(" https://Example.com/path?q=1 "))
        assertEquals("*.example.com", ProtectHosts.normalize("*.example.com"))
        assertEquals("a.b.co.kr", ProtectHosts.normalize("a.b.co.kr:8443"))
        assertEquals("xn--3e0b707e.kr", ProtectHosts.normalize("한국.kr"))
        assertNull(ProtectHosts.normalize("localhost"))
        assertNull(ProtectHosts.normalize("# 주석"))
        assertNull(ProtectHosts.normalize("bad_host.com"))
    }

    @Test fun parseDedup() {
        assertEquals(listOf("a.com", "*.b.com"), ProtectHosts.parse("a.com\n*.b.com, a.com\n\nlocalhost"))
    }

    @Test fun matches() {
        val l = listOf("a.com", "*.b.com")
        assertTrue(ProtectHosts.matches("a.com", l))
        assertTrue(ProtectHosts.matches("www.a.com", l))
        assertFalse(ProtectHosts.matches("xa.com", l))
        assertTrue(ProtectHosts.matches("m.b.com", l))
        assertFalse(ProtectHosts.matches("b.com", l))
    }

    @Test fun rulesAndRemove() {
        assertEquals(listOf("a.com", "*.a.com", "*.b.com"), ProtectHosts.proxyRules(listOf("a.com", "*.b.com")))
        assertEquals(listOf("*.b.com", "c.com"), ProtectHosts.remove("www.a.com", listOf("a.com", "*.b.com", "c.com")))
    }
}
