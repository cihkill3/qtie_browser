package com.orbit.browser.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

/** TF/Mod 가져오기 범위 확대 (2026-11-28): TF 기본 설정·북마크·지원 안 함 목록. */
class ModImportTfTest {
    private var n = 0
    private fun id() = "id" + (n++)

    private fun addon(json: String) = "<tfaddon>" + Base64.getEncoder().encodeToString(json.toByteArray()) + "</tfaddon>"

    private val file = "TF Browser backup 1\n" +
        "<pref_new_tab>file:///android_asset/tfaddon/local/local.html</pref_new_tab><pref_ad_block>true</pref_ad_block>" +
        "<pref_block_image>false</pref_block_image><pref_web_dark_mode>true</pref_web_dark_mode>" +
        "<pref_search_engine>구글</pref_search_engine><pref_text_size>100</pref_text_size>\n" +
        "<bookmark><level>0</level><title>A & B</title><url>https://a.example/?x=1&y=2</url><path>Root</path></bookmark>" +
        "<bookmark><level>1</level><title>In folder</title><url>https://b.example/</url><path>Root/News</path></bookmark>\n" +
        addon("""{"version":1,"prefs":[{"k":"pref_bottom_bar_fixed","t":"b","v":false},{"k":"pref_with_tab","t":"b","v":true},""" +
            """{"k":"pref_local_page","t":"b","v":false},{"k":"pref_tf_local_columns","t":"i","v":1},""" +
            """{"k":"pref_bottom_custom_values_2_1_2","t":"s","v":"17,18,2"}]}""") + "\n"

    @Test fun importsTfSettingsBookmarksAndAddon() {
        val p = ModImporter.parse(file, ::id)
        val s = p.data.settings!!
        assertEquals(true, s["adBlockEnabled"]); assertEquals(false, s["blockImages"]); assertEquals(true, s["forceDarkWeb"])
        assertEquals("https://www.google.com/search?q=%s", s["searchEngine"])
        assertEquals("orbit://home", s["homePage"])
        assertEquals(false, s["bottomBarFixed"]); assertEquals(true, s["showTabStrip"])
        assertEquals(4, s[SettingsKeys.LOCAL_COLUMNS])
        assertEquals(listOf("PREVIOUS_TAB", "NEXT_TAB", "FORWARD"), s[SettingsKeys.BOTTOM_MAIN])
        val bm = p.data.bookmarks!!
        val folder = bm.single { it.isFolder }
        assertEquals("News", folder.title)
        assertEquals("https://a.example/?x=1&y=2", bm.first { !it.isFolder && it.parentId == null }.url)
        assertEquals(folder.id, bm.single { it.title == "In folder" }.parentId)
        assertTrue(p.unsupported.any { it.startsWith("pref_text_size") })
        assertTrue(p.unsupported.any { it.startsWith("pref_local_page") })
    }

    @Test fun truncatedAddonIsCorrupt() {
        val cut = file.substring(0, file.indexOf("</tfaddon>") - 10)
        try { ModImporter.parse(cut, ::id); throw AssertionError("expected failure") }
        catch (e: BackupException) { assertEquals(BackupError.CORRUPT, e.error) }
    }

    @Test fun plainTfBackupWithoutAddon() {
        val plain = file.substring(0, file.indexOf("<tfaddon>"))
        val p = ModImporter.parse(plain, ::id)
        assertEquals(2 + 1, p.data.bookmarks!!.size)
        assertEquals(true, p.data.settings!!["adBlockEnabled"])
    }
}
