package com.orbit.browser.backup

import com.orbit.browser.browser.command.Command
import com.orbit.browser.data.store.BookmarkNode
import com.orbit.browser.data.store.LocalItem
import org.json.JSONArray
import org.json.JSONObject
import java.util.Base64
import java.util.UUID

/** 백업 `settings` 안의 키 이름. Prefs 프로퍼티 이름과 같다. */
object SettingsKeys {
    const val BOTTOM_MAIN = "bottomMainActions"
    const val BOTTOM_SUB = "bottomSubActions"
    const val BOTTOM_SIZE = "bottomSizeLevel"
    const val TOP_SIZE = "topSizeLevel"
    const val LOCAL_COLUMNS = "localColumns"
}

/**
 * TF/Mod 내보내기 파일(명세 9.3)에서 데이터를 옮긴다.
 *
 * 2026-11-28 범위 확대(사용자 결정): `<tfaddon>` 줄뿐 아니라 TF 기본 설정 줄(`<pref_…>`)과
 * 북마크 줄(`<bookmark><level/><title/><url/><path/></bookmark>`)도 읽는다. 대응 설정이 없는 키는
 * "지원 안 함"에 이름(과 값)을 적는다. `<tfaddon>` 없는 TF 순정 백업도 받는다.
 *
 * 파일은 "<키>값</키>" 줄들이고, 그 가운데 `<tfaddon>Base64(JSON)</tfaddon>` 한 줄이 Mod 설정이다.
 * JSON은 `{version, prefs:[{k,t,v}]}`. Mod 소스(Backup.java, Prefs.java, LocalPage.java)로 형식을 확인한
 * 항목만 읽는다: 로컬 항목(pref_local_items), 하단바(pref_bottom_custom_values_2_1_2, "메인/서브"),
 * 크기 단계(pref_tf_top_size, pref_tf_bottom_size), 열 수(pref_tf_local_columns, 0~3 -> 3~6).
 * 나머지 키는 변환하지 않고 [ImportPreview.unsupported]에 이름만 적는다.
 */
object ModImporter {
    private val SECTION = Regex("<tfaddon>([A-Za-z0-9+/=\\s]+)</tfaddon>")

    private const val K_LOCAL_ITEMS = "pref_local_items"
    private const val K_BOTTOM = "pref_bottom_custom_values_2_1_2"
    private const val K_TOP_SIZE = "pref_tf_top_size"
    private const val K_BOTTOM_SIZE = "pref_tf_bottom_size"
    private const val K_LOCAL_COLS = "pref_tf_local_columns"
    private val SUPPORTED = setOf(K_LOCAL_ITEMS, K_BOTTOM, K_TOP_SIZE, K_BOTTOM_SIZE, K_LOCAL_COLS)

    private const val MAX_UNSUPPORTED = 100

    /** Mod 파일인지 가볍게 확인한다. */
    fun looksLikeMod(text: String): Boolean =
        text.contains("<tfaddon>") || text.trimStart('\uFEFF', ' ', '\n', '\r', '\t').startsWith(TF_HEADER)

    private const val TF_HEADER = "TF Browser backup"
    private val BASE_PREF = Regex("<(pref_[A-Za-z0-9_.]+)>(.*?)</\\1>", RegexOption.DOT_MATCHES_ALL)
    private val BOOKMARK = Regex("<bookmark>(.*?)</bookmark>", RegexOption.DOT_MATCHES_ALL)
    private val TFADDON_LINE = Regex("<tfaddon>[^\\n]*")

    /** TF 검색엔진 이름 → 새 앱의 검색 주소. 없는 엔진(네이버·다음 등)은 지원 안 함. */
    private val ENGINES = mapOf(
        "구글" to "Google", "google" to "Google", "빙" to "Bing", "bing" to "Bing",
        "덕덕고" to "DuckDuckGo", "duckduckgo" to "DuckDuckGo", "얀덱스" to "Yandex", "yandex" to "Yandex",
        "브레이브" to "Brave", "brave" to "Brave", "startpage" to "Startpage",
    )
    private val SEARCH_URLS = mapOf(
        "DuckDuckGo" to "https://duckduckgo.com/?q=%s", "Google" to "https://www.google.com/search?q=%s",
        "Bing" to "https://www.bing.com/search?q=%s", "Brave" to "https://search.brave.com/search?q=%s",
        "Startpage" to "https://www.startpage.com/sp/search?query=%s", "Yandex" to "https://yandex.com.tr/search/?text=%s",
    )
    /** 로컬 페이지(홈 화면) 주소. Prefs.HOME_URL과 같다. */
    private const val LOCAL_HOME_URL = "orbit://home"

    /** TF·Mod 켜고 끄기 키 → 새 앱 설정 이름(Prefs 프로퍼티). */
    private val BOOL_KEYS = mapOf(
        "pref_ad_block" to "adBlockEnabled",
        "pref_block_image" to "blockImages",
        "pref_web_dark_mode" to "forceDarkWeb",
        "pref_bottom_bar" to "showBottomBar",
        "pref_bottom_bar_fixed" to "bottomBarFixed",
        "pref_with_tab" to "showTabStrip",
        "pref_detail_backkey_handling_close" to "backClosesTab",
    )

    /** TF 기본 설정 줄과 Mod 값에서 대응되는 설정을 [settings]에 넣고, 나머지는 [unsupported]에 적는다. */
    private fun mapPrefs(all: Map<String, Any?>, settings: MutableMap<String, Any?>, unsupported: MutableSet<String>) {
        for ((k, v) in all) {
            val s = v?.toString().orEmpty()
            when {
                k in BOOL_KEYS -> s.toBooleanStrictOrNull()?.let { settings[BOOL_KEYS.getValue(k)] = it }
                    ?: unsupported.add("$k=$s")
                k == "pref_search_engine" -> ENGINES[s.trim().lowercase()]?.let { settings["searchEngine"] = SEARCH_URLS.getValue(it) }
                    ?: unsupported.add("$k=$s (no such engine)")
                k == "pref_new_tab" -> when {
                    s.contains("tfaddon/local") -> settings.putIfAbsent("homePage", LOCAL_HOME_URL)
                    s.startsWith("https://") || s.startsWith("http://") -> settings.putIfAbsent("homePage", s)
                    else -> unsupported.add("$k=$s")
                }
                // 홈 버튼 → 로컬 페이지 (Mod). 꺼져 있으면 TF의 새 탭 주소를 따른다.
                k == "pref_local_home" -> if (s == "true") settings["homePage"] = LOCAL_HOME_URL
                k in SUPPORTED -> {}
                else -> if (unsupported.size < MAX_UNSUPPORTED) unsupported.add(if (s.length <= 40) "$k=$s" else k)
            }
        }
    }

    /**
     * 북마크 줄 → 폴더 트리. path는 "Root/폴더/하위" 꼴로 보고 Root 아래 폴더를 만든다.
     * url이 비면 폴더 항목으로 본다.
     */
    private fun parseBookmarks(text: String, newId: () -> String, unsupported: MutableSet<String>): List<BookmarkNode>? {
        val found = BOOKMARK.findAll(text).toList()
        if (found.isEmpty()) return null
        fun field(s: String, k: String) = Regex("<$k>(.*?)</$k>", RegexOption.DOT_MATCHES_ALL).find(s)?.groupValues?.get(1)?.trim()
        val out = ArrayList<BookmarkNode>()
        val folders = HashMap<String, String>()   // 경로 → 폴더 id
        val nextPos = HashMap<String?, Int>()
        fun pos(parent: String?) = (nextPos[parent] ?: 0).also { nextPos[parent] = it + 1 }
        fun folderFor(path: List<String>): String? {
            var parent: String? = null
            var key = ""
            for (seg in path) {
                key += "/" + seg
                val p = parent
                parent = folders.getOrPut(key) {
                    val id = newId(); out += BookmarkNode(id, p, true, seg, null, pos(p)); id
                }
            }
            return parent
        }
        for (m in found) {
            val b = m.groupValues[1]
            val title = field(b, "title").orEmpty()
            val url = field(b, "url").orEmpty()
            val segs = field(b, "path").orEmpty().split('/').map { it.trim() }.filter { it.isNotEmpty() }
                .let { if (it.firstOrNull().equals("Root", ignoreCase = true)) it.drop(1) else it }
            if (url.isEmpty()) { folderFor(segs + title.ifEmpty { "?" }); continue }
            if (!(url.startsWith("https://") || url.startsWith("http://"))) { unsupported += "bookmark $url"; continue }
            val parent = folderFor(segs)
            out += BookmarkNode(newId(), parent, false, title.ifEmpty { url }, url, pos(parent))
        }
        return out
    }

    /** [newId]는 시험에서 고정 ID를 넣기 위한 것이다. */
    fun parse(text: String, newId: () -> String = { UUID.randomUUID().toString() }): ImportPreview {
        if (text.toByteArray(Charsets.UTF_8).size > BackupLimits.MAX_FILE_BYTES) {
            throw BackupException(BackupError.TOO_LARGE, "file too large")
        }
        val m = SECTION.find(text)
        if (m == null) {
            // 닫는 태그 없이 잘린 tfaddon 줄은 손상으로 본다(일부만 들어오는 것을 막는다).
            if (text.contains("<tfaddon>")) throw BackupException(BackupError.CORRUPT, "truncated tfaddon section")
            if (!looksLikeMod(text)) throw BackupException(BackupError.WRONG_FORMAT, "not a TF backup")
        }
        val prefs = if (m == null) JSONArray() else {
            val json = try {
                String(Base64.getMimeDecoder().decode(m.groupValues[1]), Charsets.UTF_8)
            } catch (e: IllegalArgumentException) {
                throw BackupException(BackupError.CORRUPT, "bad base64", e)
            }
            if (BackupCodec.maxDepth(json) > BackupLimits.MAX_JSON_DEPTH) throw BackupException(BackupError.TOO_DEEP, "json too deep")
            try {
                JSONObject(json).getJSONArray("prefs")
            } catch (e: org.json.JSONException) {
                throw BackupException(BackupError.CORRUPT, "bad tfaddon json", e)
            }
        }

        val values = HashMap<String, Any?>()
        val unsupported = LinkedHashSet<String>()
        // TF 기본 설정 줄 (tfaddon 줄 바깥). 북마크 줄 안의 태그는 pref_로 시작하지 않는다.
        val outside = TFADDON_LINE.replace(BOOKMARK.replace(text, ""), "")
        val all = LinkedHashMap<String, Any?>()
        for (b in BASE_PREF.findAll(outside)) all[b.groupValues[1]] = b.groupValues[2]
        for (i in 0 until prefs.length()) {
            val o = prefs.optJSONObject(i) ?: continue
            val k = o.optString("k")
            if (k.isEmpty()) continue
            if (k in SUPPORTED) values[k] = o.opt("v") else all[k] = o.opt("v")
        }

        val settings = LinkedHashMap<String, Any?>()
        mapPrefs(all, settings, unsupported)
        var local: List<LocalItem>? = null

        (values[K_LOCAL_ITEMS] as? String)?.let { raw ->
            val arr = try { JSONArray(raw) } catch (e: org.json.JSONException) {
                unsupported += "$K_LOCAL_ITEMS (unreadable)"; null
            }
            if (arr != null) {
                val items = ArrayList<LocalItem>()
                var hasIcon = false
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    if (o.has("i")) hasIcon = true
                    val url = o.optString("u")
                    val title = o.optString("t").ifEmpty { url }
                    items += LocalItem(newId(), title, url, items.size)
                }
                if (hasIcon) unsupported += "local item icons"
                local = items
            }
        }

        (values[K_BOTTOM] as? String)?.let { raw ->
            val parts = raw.split('/')
            val main = convertRow(parts.getOrNull(0).orEmpty(), unsupported)
            val sub = convertRow(parts.getOrNull(1).orEmpty(), unsupported)
            if (main.isEmpty()) unsupported += "$K_BOTTOM (empty main row)" else {
                settings[SettingsKeys.BOTTOM_MAIN] = main
                settings[SettingsKeys.BOTTOM_SUB] = sub
            }
        }
        sizeLevel(values[K_TOP_SIZE])?.let { settings[SettingsKeys.TOP_SIZE] = it }
        sizeLevel(values[K_BOTTOM_SIZE])?.let { settings[SettingsKeys.BOTTOM_SIZE] = it }
        (values[K_LOCAL_COLS] as? Number)?.toInt()?.takeIf { it in 0..3 }?.let { settings[SettingsKeys.LOCAL_COLUMNS] = it + 3 }

        val data = BackupData(
            settings = settings.ifEmpty { null },
            localItems = local,
            bookmarks = parseBookmarks(text, newId, unsupported),
        )
        if (data.settings == null && data.localItems == null && data.bookmarks == null && unsupported.isEmpty()) {
            throw BackupException(BackupError.WRONG_FORMAT, "nothing to import")
        }
        return BackupValidator.validateData(BackupSource.TF_MOD, data, unsupported.toList())
    }

    private fun sizeLevel(v: Any?): Int? = (v as? Number)?.toInt()?.takeIf { it in 0..3 }

    /** "1,2,3" -> ["BACK","FORWARD","NEW_TAB"]. 모르는 숫자(10·13·14·19 등)는 지원 안 함으로 적는다. 한 줄 최대 8개. */
    private fun convertRow(row: String, unsupported: MutableSet<String>): List<String> {
        val out = ArrayList<String>()
        for (tok in row.split(',')) {
            val n = tok.trim().toIntOrNull() ?: continue
            val c = Command.fromModNumber(n)
            when {
                c == null -> unsupported += "bottom bar command #$n"
                c.id in out -> {}
                out.size >= Command.MAX_PER_ROW -> unsupported += "bottom bar command #$n (row full)"
                else -> out += c.id
            }
        }
        return out
    }
}
