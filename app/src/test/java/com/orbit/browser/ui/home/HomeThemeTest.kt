package com.orbit.browser.ui.home

import com.orbit.browser.ui.HomeTheme
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeThemeTest {
    @Test fun darkContextOnlyWhenForcedOnLightApp() {
        assertTrue(HomeTheme.needsDarkContext(forceDarkWeb = true, systemNight = false))
        assertFalse(HomeTheme.needsDarkContext(forceDarkWeb = true, systemNight = true))
        assertFalse(HomeTheme.needsDarkContext(forceDarkWeb = false, systemNight = false))
        assertFalse(HomeTheme.needsDarkContext(forceDarkWeb = false, systemNight = true))
    }
}
