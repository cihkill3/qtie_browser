package com.orbit.browser.ui.home

import com.orbit.browser.data.store.LocalItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeRulesTest {
    private fun item(id: String, url: String) = LocalItem(id, id, url, 0)

    @Test fun hostCaseAndDefaultPortUnified() {
        assertEquals(
            HomeRules.dedupKey("https://Example.COM:443/a?b=1"),
            HomeRules.dedupKey("https://example.com/a?b=1")
        )
        assertEquals(HomeRules.dedupKey("http://a.com:80"), HomeRules.dedupKey("http://A.com"))
    }

    @Test fun otherDifferencesKept() {
        assertTrue(HomeRules.dedupKey("https://a.com/X") != HomeRules.dedupKey("https://a.com/x"))
        assertTrue(HomeRules.dedupKey("https://a.com:8443") != HomeRules.dedupKey("https://a.com"))
        assertTrue(HomeRules.dedupKey("http://a.com") != HomeRules.dedupKey("https://a.com"))
        assertTrue(HomeRules.dedupKey("https://a.com/") != HomeRules.dedupKey("https://a.com"))
    }

    @Test fun duplicateFoundAndExcluded() {
        val items = listOf(item("1", "https://a.com"))
        assertNotNull(HomeRules.findDuplicate(items, "https://A.com:443"))
        assertNull(HomeRules.findDuplicate(items, "https://a.com", excludeId = "1"))
    }

    @Test fun checkRules() {
        val items = listOf(item("1", "https://a.com"))
        assertEquals(HomeRules.Check.InvalidUrl, HomeRules.check(items, "t", "nohost"))
        assertEquals(HomeRules.Check.TooLong, HomeRules.check(items, "x".repeat(201), "https://b.com"))
        assertEquals(HomeRules.Check.Ok, HomeRules.check(items, "t", "https://b.com"))
        assertTrue(HomeRules.check(items, "t", "https://a.com") is HomeRules.Check.Duplicate)
        val full = (0 until 1000).map { item("$it", "https://h$it.com") }
        assertEquals(HomeRules.Check.Full, HomeRules.check(full, "t", "https://new.com"))
    }

    @Test fun titleFallsBackToHost() {
        assertEquals("a.com", HomeRules.titleOrHost("  ", "https://A.com/x"))
        assertEquals("Hi", HomeRules.titleOrHost(" Hi ", "https://a.com"))
    }

    @Test fun moveAndColumns() {
        assertEquals(listOf("b", "c", "a"), HomeRules.moved(listOf("a", "b", "c"), 0, 2))
        assertEquals(listOf("a", "b"), HomeRules.moved(listOf("a", "b"), 0, 5))
        assertEquals(3, HomeRules.clampColumns(1))
        assertEquals(6, HomeRules.clampColumns(9))
    }

    @Test fun migrationPlanSkipsDuplicates() {
        val plan = LocalItemMigration.plan(
            listOf("https://a.com" to "A", "https://A.com:443" to "dup", "bad" to "x", "https://b.com" to ""),
            emptyList()
        )
        assertEquals(listOf("https://a.com" to "A", "https://b.com" to "b.com"), plan)
    }
}
