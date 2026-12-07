package com.orbit.browser.ui.find

import org.junit.Assert.assertEquals
import org.junit.Test

class FindFormatTest {
    @Test fun zero() = assertEquals("0/0", FindFormat.count(0, 0))
    @Test fun first() = assertEquals("1/12", FindFormat.count(0, 12))
    @Test fun last() = assertEquals("12/12", FindFormat.count(11, 12))
    @Test fun clamped() = assertEquals("12/12", FindFormat.count(50, 12))
}
