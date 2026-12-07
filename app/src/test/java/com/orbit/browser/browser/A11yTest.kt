package com.orbit.browser.browser

import org.junit.Assert.assertEquals
import org.junit.Test

class A11yTest {
    @Test fun removesUserScalableNo() =
        assertEquals("width=device-width, initial-scale=1",
            A11y.relaxViewport("width=device-width, initial-scale=1, user-scalable=no"))

    @Test fun removesUserScalableZeroWithSpaces() =
        assertEquals("width=device-width",
            A11y.relaxViewport("width=device-width,  user-scalable = 0 "))

    @Test fun caseInsensitive() =
        assertEquals("width=device-width, maximum-scale=10",
            A11y.relaxViewport("width=device-width, USER-SCALABLE=No, Maximum-Scale=1.0"))

    @Test fun maxScaleReplaced() =
        assertEquals("initial-scale=1, maximum-scale=10",
            A11y.relaxViewport("initial-scale=1, maximum-scale=1"))

    @Test fun untouchedWhenNothingToRelax() =
        assertEquals("width=device-width, initial-scale=1",
            A11y.relaxViewport("width=device-width, initial-scale=1"))

    @Test fun userScalableYesKept() =
        assertEquals("user-scalable=yes", A11y.relaxViewport("user-scalable=yes"))

    @Test fun emptyInput() = assertEquals("", A11y.relaxViewport(""))

    @Test fun semicolonSeparated() =
        assertEquals("width=device-width", A11y.relaxViewport("width=device-width; user-scalable=no"))
}
