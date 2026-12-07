package com.orbit.browser.ui.home

import com.orbit.browser.ui.HomeLayout
import com.orbit.browser.ui.HomeLayout.Kind
import org.junit.Assert.assertEquals
import org.junit.Test

class HomeLayoutTest {
    @Test fun noAutoHasNoHeader() {
        assertEquals(3, HomeLayout.count(2, 0))
        assertEquals(Kind.LOCAL, HomeLayout.kind(1, 2, 0))
        assertEquals(Kind.ADD, HomeLayout.kind(2, 2, 0))
    }

    @Test fun headerThenAuto() {
        // local 2, auto 3: L L ADD HEADER A A A
        assertEquals(7, HomeLayout.count(2, 3))
        assertEquals(Kind.ADD, HomeLayout.kind(2, 2, 3))
        assertEquals(Kind.HEADER, HomeLayout.kind(3, 2, 3))
        assertEquals(Kind.AUTO, HomeLayout.kind(4, 2, 3))
        assertEquals(0, HomeLayout.autoIndex(4, 2, 3))
        assertEquals(2, HomeLayout.autoIndex(6, 2, 3))
        assertEquals(-1, HomeLayout.autoIndex(3, 2, 3))
    }

    @Test fun headerSpansFullWidth() {
        assertEquals(4, HomeLayout.spanSize(1, 0, 2, 4))
        assertEquals(1, HomeLayout.spanSize(0, 0, 2, 4))
        assertEquals(1, HomeLayout.spanSize(2, 0, 2, 4))
    }

    @Test fun emptyLocalStillHasAddTile() {
        assertEquals(Kind.ADD, HomeLayout.kind(0, 0, 0))
        assertEquals(1, HomeLayout.count(0, 0))
    }
}
