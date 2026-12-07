package com.orbit.browser.backup

import com.orbit.browser.data.store.BookmarkNode
import com.orbit.browser.data.store.LocalItem
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** 명세 9.1 JSON 형식 읽기·쓰기. 검사(한도·주소)는 [BackupValidator]가 한다. */
object BackupCodec {
    const val FORMAT = "browser-backup"
    const val SCHEMA_VERSION = 1

    fun encode(data: BackupData, appVersion: String, exportedAtIso: String): String {
        val root = JSONObject()
        root.put("format", FORMAT)
        root.put("schemaVersion", SCHEMA_VERSION)
        root.put("appVersion", appVersion)
        root.put("exportedAt", exportedAtIso)
        root.put("sections", JSONArray(data.categories().map { it.key }))
        data.settings?.let { s ->
            val o = JSONObject()
            for ((k, v) in s.toSortedMap()) {
                when (v) {
                    null -> {}
                    is List<*> -> o.put(k, JSONArray(v.map { it.toString() }))
                    // gestureMap 같은 문자열→문자열 표 (FIX P2-10)
                    is Map<*, *> -> o.put(k, JSONObject().also { m -> v.forEach { (a, b) -> if (a != null && b != null) m.put(a.toString(), b.toString()) } })
                    is Boolean, is Int, is Long, is Double, is String -> o.put(k, v)
                    is Float -> o.put(k, v.toDouble())
                    else -> {}
                }
            }
            root.put("settings", o)
        }
        data.localItems?.let { l ->
            val a = JSONArray()
            l.forEach {
                a.put(JSONObject().put("id", it.id).put("title", it.title).put("url", it.url).put("position", it.position))
            }
            root.put("localItems", a)
        }
        data.bookmarks?.let { l ->
            val a = JSONArray()
            l.forEach {
                a.put(JSONObject().apply {
                    put("id", it.id)
                    put("parentId", it.parentId ?: JSONObject.NULL)
                    put("isFolder", it.isFolder)
                    put("title", it.title)
                    put("url", it.url ?: JSONObject.NULL)
                    put("position", it.position)
                })
            }
            root.put("bookmarks", a)
        }
        data.sitePolicies?.let { l ->
            val a = JSONArray()
            l.forEach { p ->
                a.put(JSONObject().apply {
                    put("host", p.host)
                    put("allowlisted", p.allowlisted)
                    val f = JSONObject()
                    p.features.toSortedMap().forEach { (k, v) -> f.put(k, v) }
                    put("features", f)
                })
            }
            root.put("sitePolicies", a)
        }
        data.subscriptions?.let { s ->
            root.put("subscriptions", JSONObject().apply {
                put("enabledListIds", JSONArray(s.enabledListIds))
                put("customFilterUrls", JSONArray(s.customFilterUrls))
                put("customRules", s.customRules)
            })
        }
        return root.toString(2)
    }

    /** 문자열 안의 괄호는 세지 않고 중첩 깊이를 센다. 파서가 재귀하기 전에 걸러 스택 오버플로를 막는다. */
    fun maxDepth(text: String): Int {
        var depth = 0
        var max = 0
        var inStr = false
        var esc = false
        for (ch in text) {
            if (inStr) {
                if (esc) esc = false else if (ch == '\\') esc = true else if (ch == '"') inStr = false
                continue
            }
            when (ch) {
                '"' -> inStr = true
                '{', '[' -> { depth++; if (depth > max) max = depth }
                '}', ']' -> depth--
            }
        }
        return max
    }

    /** 헤더 검사와 구조 읽기. 항목 단위의 잘못된 값은 [BackupValidator]에서 제외 처리한다. */
    fun decode(text: String): Decoded {
        if (text.toByteArray(Charsets.UTF_8).size > BackupLimits.MAX_FILE_BYTES) {
            throw BackupException(BackupError.TOO_LARGE, "file too large")
        }
        if (maxDepth(text) > BackupLimits.MAX_JSON_DEPTH) {
            throw BackupException(BackupError.TOO_DEEP, "json too deep")
        }
        val root = try {
            JSONObject(text.removePrefix("\uFEFF"))
        } catch (e: JSONException) {
            throw BackupException(BackupError.CORRUPT, "not valid json", e)
        }
        if (root.optString("format") != FORMAT) throw BackupException(BackupError.WRONG_FORMAT, "wrong format")
        val ver = root.optInt("schemaVersion", -1)
        if (ver < 1) throw BackupException(BackupError.CORRUPT, "bad schemaVersion")
        if (ver > SCHEMA_VERSION) throw BackupException(BackupError.FUTURE_SCHEMA, "newer schema $ver")
        try {
            val sections = root.optJSONArray("sections")
                ?.let { a -> (0 until a.length()).mapNotNull { BackupCategory.fromKey(a.optString(it)) } }
                ?: BackupCategory.entries.filter { root.has(it.key) }
            val raw = RawBackup(
                settings = if (BackupCategory.SETTINGS in sections && root.has("settings")) root.getJSONObject("settings") else null,
                localItems = arr(root, BackupCategory.LOCAL_ITEMS, sections),
                bookmarks = arr(root, BackupCategory.BOOKMARKS, sections),
                sitePolicies = arr(root, BackupCategory.SITE_POLICIES, sections),
                subscriptions = if (BackupCategory.SUBSCRIPTIONS in sections && root.has("subscriptions")) root.getJSONObject("subscriptions") else null,
            )
            return Decoded(ver, root.optString("appVersion"), raw)
        } catch (e: JSONException) {
            throw BackupException(BackupError.CORRUPT, "bad section type", e)
        }
    }

    private fun arr(root: JSONObject, c: BackupCategory, sections: List<BackupCategory>): JSONArray? =
        if (c in sections && root.has(c.key)) root.getJSONArray(c.key) else null

    class RawBackup(
        val settings: JSONObject?,
        val localItems: JSONArray?,
        val bookmarks: JSONArray?,
        val sitePolicies: JSONArray?,
        val subscriptions: JSONObject?,
    )

    class Decoded(val schemaVersion: Int, val appVersion: String, val raw: RawBackup)
}

internal fun JSONObject.strOrNull(k: String): String? =
    if (!has(k) || isNull(k)) null else (opt(k) as? String)

internal fun parseLocalItem(o: JSONObject): LocalItem? {
    val id = o.strOrNull("id") ?: return null
    return LocalItem(id, o.strOrNull("title") ?: "", o.strOrNull("url") ?: return null, o.optInt("position", 0))
}

internal fun parseBookmark(o: JSONObject): BookmarkNode? {
    val id = o.strOrNull("id") ?: return null
    if (o.has("isFolder") && o.opt("isFolder") !is Boolean) return null
    return BookmarkNode(
        id = id,
        parentId = o.strOrNull("parentId"),
        isFolder = o.optBoolean("isFolder", false),
        title = o.strOrNull("title") ?: "",
        url = o.strOrNull("url"),
        position = o.optInt("position", 0),
    )
}
