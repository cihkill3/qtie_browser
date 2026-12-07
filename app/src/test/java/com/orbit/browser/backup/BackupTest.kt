package com.orbit.browser.backup

import android.net.Uri
import com.orbit.browser.data.store.BookmarkNode
import com.orbit.browser.data.store.BookmarkStore
import com.orbit.browser.data.store.LocalItem
import com.orbit.browser.data.store.LocalItemStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.InputStream
import java.io.OutputStream
import java.util.Base64

private class FakeLocal(var items: List<LocalItem> = emptyList(), var failReplace: Boolean = false) : LocalItemStore {
    override fun all() = items
    override fun add(title: String, url: String) = TODO()
    override fun update(id: String, title: String, url: String) = TODO()
    override fun remove(id: String) = TODO()
    override fun reorder(idsInOrder: List<String>) = TODO()
    override fun replaceAll(items: List<LocalItem>) {
        if (failReplace) throw IllegalStateException("boom")
        this.items = items
    }
}

private class FakeBookmarks(var nodes: List<BookmarkNode> = emptyList()) : BookmarkStore {
    override fun children(parentId: String?) = TODO()
    override fun all() = nodes
    override fun get(id: String) = TODO()
    override fun path(id: String) = TODO()
    override fun isBookmarked(url: String) = TODO()
    override fun findByUrl(url: String) = TODO()
    override fun addBookmark(parentId: String?, title: String, url: String) = TODO()
    override fun addFolder(parentId: String?, title: String) = TODO()
    override fun update(id: String, title: String, url: String?) = TODO()
    override fun move(id: String, newParentId: String?, position: Int) = TODO()
    override fun reorder(parentId: String?, idsInOrder: List<String>) = TODO()
    override fun delete(id: String) = TODO()
    override fun replaceAll(nodes: List<BookmarkNode>) { this.nodes = nodes }
}

private class FakeSettings : BackupSettingsPort {
    var settings: Map<String, Any?> = mapOf("searchEngine" to "https://duck.example/?q=%s", "localColumns" to 4, "bottomMainActions" to listOf("BACK", "RELOAD"))
    var policies = listOf(SitePolicy("example.com", true, mapOf("cv" to false)))
    var subs = SubscriptionData(listOf("a", "b"), listOf("https://f.example/list.txt"), "||ads.example^")
    override fun readSettings() = settings
    override fun writeSettings(values: Map<String, Any?>) { settings = values }
    override fun readSitePolicies() = policies
    override fun writeSitePolicies(policies: List<SitePolicy>) { this.policies = policies }
    override fun readSubscriptions() = subs
    override fun writeSubscriptions(s: SubscriptionData) { subs = s }
}

private object NoIo : BackupIo {
    override fun openInput(uri: Uri): InputStream = TODO()
    override fun openOutput(uri: Uri): OutputStream = TODO()
}

class BackupTest {

    private val bm = listOf(
        BookmarkNode("f1", null, true, "Folder", null, 0),
        BookmarkNode("b1", "f1", false, "In folder", "https://a.example/x?y=1", 0),
        BookmarkNode("b2", null, false, "Top", "http://b.example/", 1),
    )

    private fun service(
        local: FakeLocal = FakeLocal(listOf(LocalItem("l1", "L", "https://l.example/", 0))),
        bookmarks: FakeBookmarks = FakeBookmarks(bm),
        settings: FakeSettings = FakeSettings(),
    ) = BackupService(NoIo, local, bookmarks, settings, "0.1.0") { 0L }

    private fun codeOf(block: () -> Unit): BackupError? =
        try { block(); null } catch (e: BackupException) { e.error }

    @Test fun roundTripIsIdentical() {
        val text = service().exportToString()
        assertTrue(text.contains("\"format\": \"browser-backup\""))
        assertTrue(text.contains("1970-01-01T00:00:00Z"))
        val p = service().inspectText(text)
        assertTrue(p.excluded.isEmpty())
        assertEquals(BackupCategory.entries.toSet(), p.categories)

        // 다른 빈 기기에 적용한 뒤 다시 내보내면 같은 글이어야 한다
        val local = FakeLocal(); val bms = FakeBookmarks(); val st = FakeSettings().apply {
            settings = emptyMap(); policies = emptyList(); subs = SubscriptionData(emptyList(), emptyList(), "")
        }
        val target = service(local, bms, st)
        val r = target.apply(p, BackupCategory.entries.toSet())
        assertTrue(r.needsFilterRebuild)
        assertEquals(text, target.exportToString())
        assertEquals(bm, bms.nodes)
    }

    @Test fun settingsKeepTypes() {
        val p = service().inspectText(service().exportToString())
        val s = p.data.settings!!
        assertEquals(4, s["localColumns"])
        assertEquals(listOf("BACK", "RELOAD"), s["bottomMainActions"])
    }

    @Test fun corruptJson() {
        assertEquals(BackupError.CORRUPT, codeOf { service().inspectText("{not json") })
        assertEquals(BackupError.CORRUPT, codeOf { service().inspectText("""{"format":"browser-backup","schemaVersion":1,"bookmarks":{}}""") })
        assertEquals(BackupError.WRONG_FORMAT, codeOf { service().inspectText("""{"format":"other","schemaVersion":1}""") })
        assertEquals(BackupError.CORRUPT, codeOf { service().inspectText("""{"format":"browser-backup","schemaVersion":"x"}""") })
    }

    @Test fun futureSchemaRejected() {
        val t = """{"format":"browser-backup","schemaVersion":2,"sections":[]}"""
        assertEquals(BackupError.FUTURE_SCHEMA, codeOf { service().inspectText(t) })
    }

    @Test fun tooDeepAndTooLarge() {
        val deep = "[".repeat(40) + "]".repeat(40)
        assertEquals(BackupError.TOO_DEEP, codeOf { BackupCodec.decode(deep) })
        // 문자열 안의 괄호는 깊이로 세지 않는다
        assertEquals(1, BackupCodec.maxDepth("""{"a":"[[[[[[[["}"""))
        val big = """{"format":"browser-backup","schemaVersion":1,"x":"""" + "a".repeat(BackupLimits.MAX_FILE_BYTES) + """"}"""
        assertEquals(BackupError.TOO_LARGE, codeOf { BackupCodec.decode(big) })
    }

    @Test fun limitsExcludeOverflow() {
        val many = (0 until BackupLimits.MAX_BOOKMARKS + 5).map { BookmarkNode("n$it", null, false, "t", "https://x.example/$it", it) }
        val pols = (0 until BackupLimits.MAX_SITE_POLICIES + 3).map { SitePolicy("h$it.example", false, mapOf("cv" to true)) }
        val urls = (0 until BackupLimits.MAX_FILTER_URLS + 2).map { "https://f.example/$it.txt" }
        val p = BackupValidator.validateData(
            BackupSource.NATIVE,
            BackupData(bookmarks = many, sitePolicies = pols, subscriptions = SubscriptionData(emptyList(), urls, "")),
        )
        assertEquals(BackupLimits.MAX_BOOKMARKS, p.data.bookmarks!!.size)
        assertEquals(BackupLimits.MAX_SITE_POLICIES, p.data.sitePolicies!!.size)
        assertEquals(BackupLimits.MAX_FILTER_URLS, p.data.subscriptions!!.customFilterUrls.size)
        assertEquals(5 + 3 + 2, p.excluded.size)
    }

    @Test fun invalidAddressesExcluded() {
        val d = BackupData(
            bookmarks = listOf(
                BookmarkNode("a", null, false, "js", "javascript:alert(1)", 0),
                BookmarkNode("b", null, false, "file", "file:///sdcard/x", 1),
                BookmarkNode("c", null, false, "ok", "https://ok.example/", 2),
                BookmarkNode("d", null, false, "none", null, 3),
            ),
            localItems = listOf(LocalItem("l", "t", "ftp://x.example/", 0)),
        )
        val p = BackupValidator.validateData(BackupSource.NATIVE, d)
        assertEquals(listOf("c"), p.data.bookmarks!!.map { it.id })
        assertEquals(0, p.data.localItems!!.size)
        assertEquals(4, p.excluded.size)
        assertTrue(p.excluded.none { it.label.contains("alert") || it.label.contains("sdcard") })
    }

    @Test fun bookmarkCycleAndOrphan() {
        val d = BackupData(bookmarks = listOf(
            BookmarkNode("root", null, true, "R", null, 0),
            BookmarkNode("c1", "c2", true, "C1", null, 0),
            BookmarkNode("c2", "c1", true, "C2", null, 0),
            BookmarkNode("in-cycle", "c1", false, "X", "https://x.example/", 0),
            BookmarkNode("orph", "missing", false, "O", "https://o.example/", 0),
            BookmarkNode("under-bookmark", "leaf", false, "U", "https://u.example/", 0),
            BookmarkNode("leaf", "root", false, "L", "https://l.example/", 0),
            BookmarkNode("dup", "root", false, "D", "https://d.example/", 1),
            BookmarkNode("dup", "root", false, "D2", "https://d.example/2", 2),
        ))
        val p = BackupValidator.validateData(BackupSource.NATIVE, d)
        assertEquals(listOf("root", "leaf", "dup"), p.data.bookmarks!!.map { it.id })
        val reasons = p.excluded.map { it.reason }
        assertTrue(reasons.count { it == "folder cycle" } >= 2)
        assertTrue(reasons.any { it.startsWith("orphan") })
        assertTrue(reasons.contains("duplicate id"))
    }

    @Test fun sensitiveSettingsDropped() {
        val d = BackupData(settings = mapOf("cookieJar" to "x", "authToken" to "y", "theme" to 1))
        val p = BackupValidator.validateData(BackupSource.NATIVE, d)
        assertEquals(mapOf<String, Any?>("theme" to 1), p.data.settings)
        assertEquals(2, p.excluded.size)
    }

    @Test fun applyRollsBackOnFailure() {
        val local = FakeLocal(listOf(LocalItem("old", "Old", "https://old.example/", 0)), failReplace = true)
        val bms = FakeBookmarks(bm)
        val st = FakeSettings()
        val s = service(local, bms, st)
        val src = service(FakeLocal(listOf(LocalItem("n", "N", "https://n.example/", 0))), FakeBookmarks(emptyList()), FakeSettings().apply { policies = emptyList() })
        val p = src.inspectText(src.exportToString())
        val before = st.policies
        // 범주 순서: settings, localItems(실패)...  settings는 이미 바뀌었다가 되돌려져야 한다
        val e = try { s.apply(p, setOf(BackupCategory.SETTINGS, BackupCategory.LOCAL_ITEMS, BackupCategory.BOOKMARKS)); null } catch (e: BackupException) { e }
        assertNotNull(e)
        assertEquals(BackupError.IO, e!!.error)
        assertEquals("old", local.items.single().id)
        assertEquals(bm, bms.nodes)
        assertEquals("https://duck.example/?q=%s", st.settings["searchEngine"])
        assertEquals(before, st.policies)
    }

    @Test fun applyOnlyChosenCategories() {
        val text = service().exportToString()
        val bms = FakeBookmarks(); val local = FakeLocal(listOf(LocalItem("keep", "K", "https://k.example/", 0)))
        val s = service(local, bms)
        val r = s.apply(s.inspectText(text), setOf(BackupCategory.BOOKMARKS))
        assertEquals(setOf(BackupCategory.BOOKMARKS), r.applied)
        assertFalse(r.needsFilterRebuild)
        assertEquals(3, bms.nodes.size)
        assertEquals("keep", local.items.single().id)
    }

    // ---- Mod

    private fun modFile(prefs: String): String {
        val json = """{"version":1,"prefs":[$prefs]}"""
        val b64 = Base64.getEncoder().encodeToString(json.toByteArray())
        return "TF Browser backup\n<pref_x>1</pref_x>\n<tfaddon>$b64</tfaddon>\n"
    }

    @Test fun modMapping() {
        val items = """[{"t":"Site","u":"https://s.example/","i":"data:image/png;base64,AA"},{"t":"","u":"https://t.example/"}]"""
        val text = modFile(
            """
            {"k":"pref_local_items","t":"s","v":${org.json.JSONObject.quote(items)}},
            {"k":"pref_bottom_custom_values_2_1_2","t":"s","v":"1,2,3,4,7,11/6,10,24,99"},
            {"k":"pref_tf_bottom_size","t":"i","v":1},
            {"k":"pref_tf_top_size","t":"i","v":3},
            {"k":"pref_tf_local_columns","t":"i","v":0},
            {"k":"pref_with_tab","t":"b","v":true}
            """.trimIndent()
        )
        var n = 0
        val p = ModImporter.parse(text) { "id${n++}" }
        assertEquals(BackupSource.TF_MOD, p.source)
        val l = p.data.localItems!!
        assertEquals(listOf("id0", "id1"), l.map { it.id })
        assertEquals("https://t.example/", l[1].title)
        val s = p.data.settings!!
        assertEquals(listOf("BACK", "FORWARD", "NEW_TAB", "RELOAD", "TAB_LIST", "SETTINGS"), s[SettingsKeys.BOTTOM_MAIN])
        assertEquals(listOf("BOOKMARKS", "SHARE"), s[SettingsKeys.BOTTOM_SUB])
        assertEquals(1, s[SettingsKeys.BOTTOM_SIZE])
        assertEquals(3, s[SettingsKeys.TOP_SIZE])
        assertEquals(3, s[SettingsKeys.LOCAL_COLUMNS])
        // 범위 확대(2026-11-28): 탭 줄 설정은 이제 옮긴다
        assertEquals(true, s["showTabStrip"])
        assertTrue(p.unsupported.contains("pref_x=1"))
        assertTrue(p.unsupported.contains("bottom bar command #10"))
        assertTrue(p.unsupported.contains("bottom bar command #99"))
        assertTrue(p.unsupported.contains("local item icons"))
        assertEquals(setOf(BackupCategory.SETTINGS, BackupCategory.LOCAL_ITEMS), p.categories)
    }

    @Test fun modColumnsRange() {
        for ((mod, ours) in listOf(0 to 3, 1 to 4, 2 to 5, 3 to 6)) {
            val p = ModImporter.parse(modFile("""{"k":"pref_tf_local_columns","t":"i","v":$mod}"""))
            assertEquals(ours, p.data.settings!![SettingsKeys.LOCAL_COLUMNS])
        }
        val bad = ModImporter.parse(modFile("""{"k":"pref_tf_local_columns","t":"i","v":9}"""))
        assertNull(bad.data.settings)
    }

    @Test fun modDetectedByService() {
        val p = service().inspectText(modFile("""{"k":"pref_tf_top_size","t":"i","v":2}"""))
        assertEquals(BackupSource.TF_MOD, p.source)
        assertEquals(2, p.data.settings!![SettingsKeys.TOP_SIZE])
    }

    @Test fun modBadInput() {
        // TF 순정 백업(tfaddon 없음)도 받는다. 머리글도 tfaddon도 없으면 형식 오류.
        assertEquals(BackupError.WRONG_FORMAT, codeOf { ModImporter.parse("hello\n<pref_x>1</pref_x>") })
        assertEquals(BackupError.CORRUPT, codeOf { ModImporter.parse("<tfaddon>" + Base64.getEncoder().encodeToString("nope".toByteArray()) + "</tfaddon>") })
        // TF 머리글만 있고 옮길 것이 없으면 형식 오류
        assertEquals(BackupError.WRONG_FORMAT, codeOf { service().inspectText("TF Browser backup\nplain") })
    }

    @Test fun modUnsafeLocalUrlExcluded() {
        val items = """[{"t":"x","u":"javascript:alert(1)"},{"t":"ok","u":"https://ok.example/"}]"""
        val p = ModImporter.parse(modFile("""{"k":"pref_local_items","t":"s","v":${org.json.JSONObject.quote(items)}}"""))
        assertEquals(1, p.data.localItems!!.size)
        assertEquals(1, p.excluded.size)
        if (p.data.localItems!!.isEmpty()) fail()
    }
}
