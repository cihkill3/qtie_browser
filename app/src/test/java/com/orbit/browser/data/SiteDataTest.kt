package com.orbit.browser.data

import org.junit.Assert.assertEquals
import org.junit.Test

class SiteDataTest {
    private fun c(host: String, bytes: Long = 10) = SiteData.Cookie(host, "n", "/", true, bytes)

    @Test fun cookiesAndStorageAreGroupedBySite() {
        val sites = SiteData.group(
            listOf(c(".example.com"), c("www.example.com"), c("shop.example.co.kr", 5), c("10.0.2.2")),
            mapOf("https://m.example.com" to 1000L, "https://other.org:8443" to 50L, "http://10.0.2.2:19876" to 0L),
        )
        assertEquals(listOf("example.com", "other.org", "10.0.2.2", "example.co.kr"), sites.map { it.site })
        val ex = sites[0]
        assertEquals(2, ex.cookies.size); assertEquals(1000L, ex.storageBytes); assertEquals(1020L, ex.total)
        assertEquals(listOf("https://m.example.com"), ex.origins)
        assertEquals(listOf("http://10.0.2.2:19876"), sites[2].origins)
    }

    @Test fun originHost() {
        assertEquals("example.com", SiteData.hostOfOrigin("https://Example.com:8443"))
        assertEquals("example.com", SiteData.hostOfOrigin("http://example.com/a/b"))
    }
}
