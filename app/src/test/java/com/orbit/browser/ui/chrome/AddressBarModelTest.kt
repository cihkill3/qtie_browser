package com.orbit.browser.ui.chrome

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AddressBarModelTest {
    @Test fun defaultIsValidAndHasProtect() {
        assertTrue(AddressBarModel.isValid(AddressBarModel.DEFAULT))
        assertTrue(AddressBarModel.PROTECT in AddressBarModel.DEFAULT)
    }

    @Test fun urlCannotBeRemoved() {
        val m = AddressBarModel(AddressBarModel.DEFAULT)
        assertFalse(m.removeAt(m.items.indexOf(AddressBarModel.URL)))
        assertTrue(m.removeAt(0))
        assertEquals(AddressBarModel.DEFAULT.size - 1, m.items.size)
    }

    @Test fun addGoesBeforeMenuAndRejectsDuplicates() {
        val m = AddressBarModel(AddressBarModel.DEFAULT)
        assertTrue(m.add("TAB_LIST"))
        assertEquals("TAB_LIST", m.items[m.items.indexOf("MENU") - 1])
        assertFalse(m.add("TAB_LIST"))
        assertFalse(m.add("SWITCH_BAR_ROW"))
        assertFalse(m.add("NOPE"))
    }

    @Test fun validity() {
        assertFalse(AddressBarModel.isValid(listOf("SHIELD")))
        assertFalse(AddressBarModel.isValid(listOf("URL", "URL")))
        assertTrue(AddressBarModel.isValid(listOf("URL")))
    }
}
