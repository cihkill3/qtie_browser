package com.orbit.browser.ui.settings

import com.orbit.browser.ui.SettingsRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsRulesTest {
    @Test fun languageTags() {
        assertEquals("ko", SettingsRules.languageTag("KO"))
        assertEquals("en", SettingsRules.languageTag("EN"))
        assertEquals("", SettingsRules.languageTag("SYSTEM"))
        assertEquals("", SettingsRules.languageTag("garbage"))
    }

    @Test fun backupFileName() {
        val n = SettingsRules.backupFileName(0L)
        assertTrue(n.startsWith("qtie-backup-") && n.endsWith(".json"))
    }
}
