package com.orbit.browser.ui.chrome

import org.junit.Assert.assertEquals
import org.junit.Test

class SizesTest {
    @Test fun table() {
        assertEquals(26, Sizes.top(2).tabHeightDp)
        assertEquals(30, Sizes.top(3).addressHeightDp)
        assertEquals(48, Sizes.bottom(0).heightDp)
        assertEquals(24, Sizes.bottom(3).iconDp)
    }

    @Test fun clampAndTouch() {
        assertEquals(3, Sizes.clamp(9))
        assertEquals(0, Sizes.clamp(-1))
        assertEquals(48, Sizes.touchTarget(22, true))
        assertEquals(22, Sizes.touchTarget(22, false))
    }
}
