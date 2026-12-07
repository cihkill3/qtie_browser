package com.orbit.browser.browser

import com.orbit.browser.browser.LongPressItems.Item
import com.orbit.browser.browser.LongPressItems.Target
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LongPressItemsTest {
    private val link = Target(linkUrl = "https://a.com/x?y=1", linkText = "Hello")
    private val image = Target(imageUrl = "https://a.com/i.png")
    private val both = Target(linkUrl = "https://a.com/x", linkText = "t", imageUrl = "https://a.com/i.png")

    @Test fun linkGroups() {
        val g = LongPressItems.groups(link, false)
        assertEquals(2, g.size)
        assertEquals(listOf(Item.NEW_TAB, Item.BACKGROUND_TAB, Item.INCOGNITO_TAB, Item.OPEN_EXTERNAL,
            Item.COPY_LINK, Item.COPY_LINK_TEXT, Item.SHARE_LINK), g[0])
        assertEquals(listOf(Item.BLOCK), g[1])
    }

    @Test fun imageGroups() {
        val g = LongPressItems.groups(image, false)
        assertEquals(listOf(Item.OPEN_IMAGE, Item.SAVE_IMAGE, Item.SEARCH_IMAGE, Item.COPY_IMAGE_URL, Item.SHARE_IMAGE), g[0])
        assertEquals(listOf(Item.BLOCK), g[1])
    }

    @Test fun imageLinkHasThreeGroups() {
        val g = LongPressItems.groups(both, false)
        assertEquals(3, g.size)
        assertEquals(Item.NEW_TAB, g[0][0])
        assertEquals(Item.OPEN_IMAGE, g[1][0])
        assertEquals(Item.BLOCK, g[2][0])
    }

    @Test fun incognitoHidesIncognitoOpen() {
        assertFalse(Item.INCOGNITO_TAB in LongPressItems.groups(link, true).flatten())
        assertTrue(Item.INCOGNITO_TAB in LongPressItems.groups(link, false).flatten())
    }

    @Test fun telLinkIsLimited() {
        val g = LongPressItems.groups(Target(linkUrl = "tel:0101234"), false)
        assertEquals(listOf(listOf(Item.OPEN_EXTERNAL, Item.COPY_LINK, Item.SHARE_LINK)), g)
        assertEquals(1, LongPressItems.groups(Target(linkUrl = "mailto:a@b.c"), false).size)
    }

    @Test fun emptyTarget() {
        assertTrue(Target().isEmpty)
        assertTrue(LongPressItems.groups(Target(), false).isEmpty())
    }

    @Test fun imageSearchPerEngine() {
        val u = "https://a.com/i.png?x=1&y=ü"
        val enc = "https%3A%2F%2Fa.com%2Fi.png%3Fx%3D1%26y%3D%C3%BC"
        assertEquals(LongPressItems.LENS + enc, LongPressItems.imageSearchUrl("https://www.google.com/search?q=%s", u))
        assertEquals(LongPressItems.BING + enc, LongPressItems.imageSearchUrl("https://www.bing.com/search?q=%s", u))
        assertEquals(LongPressItems.YANDEX + enc, LongPressItems.imageSearchUrl("https://yandex.com.tr/search/?text=%s", u))
        assertEquals(LongPressItems.LENS + enc, LongPressItems.imageSearchUrl("https://duckduckgo.com/?q=%s", u))
        assertEquals(LongPressItems.LENS + enc, LongPressItems.imageSearchUrl(null, u))
    }

    @Test fun ruleCandidates() {
        val c = LongPressItems.ruleCandidates("https://Ads.Example.com/ad/banner.jpg?id=5#z", "a[href*=\"x\"]", "m.site.com")!!
        assertEquals("||ads.example.com/ad/banner.jpg", c.address)
        assertEquals("||ads.example.com^", c.domain)
        assertEquals("m.site.com##a[href*=\"x\"]", c.element)
        assertEquals("||a.com^", LongPressItems.ruleCandidates("https://a.com", null)!!.address)
        assertNull(LongPressItems.ruleCandidates("https://a.com", null)!!.element)
        assertNull(LongPressItems.ruleCandidates("tel:123", null))
    }

    @Test fun fallbackSelector() {
        assertEquals("img[src*=\"https://a.com/i.png\"]", LongPressItems.fallbackSelector(both))
        assertEquals("a[href*=\"https://a.com/x\"]", LongPressItems.fallbackSelector(Target(linkUrl = "https://a.com/x?q=1")))
        assertNull(LongPressItems.fallbackSelector(Target(linkUrl = "tel:1")))
    }

    @Test fun appendRule() {
        assertEquals("||a^", LongPressItems.appendRule("", "||a^"))
        assertEquals("x\n||a^", LongPressItems.appendRule("x\n", "||a^"))
        assertEquals("||a^", LongPressItems.appendRule("||a^", " ||a^ "))
    }
}
