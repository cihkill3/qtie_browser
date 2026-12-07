package com.orbit.browser.backup

import com.orbit.browser.data.store.BookmarkNode
import com.orbit.browser.data.store.LocalItem
import org.json.JSONArray
import org.json.JSONObject

/**
 * 명세 9.2 검사. 한도를 넘거나 형식이 틀린 항목은 파일 전체를 거부하지 않고 제외 목록에 이유와 함께 넣는다.
 * 파일 크기·깊이·schemaVersion은 [BackupCodec.decode]가 이미 거부했다.
 * 제외 목록의 label에는 주소를 넣지 않는다(로그·화면에 주소를 남기지 않는 규칙) — 제목이나 순번만 쓴다.
 */
object BackupValidator {

    private val URL_RE = Regex("^https?://[^\\s/?#]+[^\\s]*$", RegexOption.IGNORE_CASE)
    private val HOST_RE = Regex("^[a-z0-9]([a-z0-9.-]*[a-z0-9])?$")
    private val FEATURE_RE = Regex("^[A-Za-z0-9_]{1,32}$")

    fun isValidUrl(url: String): Boolean =
        url.length <= BackupLimits.MAX_URL && URL_RE.matches(url) && url.none { it.isISOControl() }

    /** 파일에서 읽은 구조를 검사해 미리보기를 만든다. */
    fun validate(decoded: BackupCodec.Decoded): ImportPreview {
        val ex = ArrayList<ExcludedItem>()
        val raw = decoded.raw
        val data = BackupData(
            settings = raw.settings?.let { settings(it, ex) },
            localItems = raw.localItems?.let { a ->
                localItems(a.objects(BackupCategory.LOCAL_ITEMS, ex).mapIndexedNotNull { i, o ->
                    parseLocalItem(o) ?: run { ex += ExcludedItem(BackupCategory.LOCAL_ITEMS, "#${i + 1}", "missing fields"); null }
                }, ex)
            },
            bookmarks = raw.bookmarks?.let { a ->
                bookmarks(a.objects(BackupCategory.BOOKMARKS, ex).mapIndexedNotNull { i, o ->
                    parseBookmark(o) ?: run { ex += ExcludedItem(BackupCategory.BOOKMARKS, "#${i + 1}", "missing fields"); null }
                }, ex)
            },
            sitePolicies = raw.sitePolicies?.let { sitePolicies(it, ex) },
            subscriptions = raw.subscriptions?.let { subscriptions(it, ex) },
        )
        return preview(BackupSource.NATIVE, decoded.schemaVersion, data, ex)
    }

    /** 이미 만들어진 [BackupData](Mod 변환 결과)를 같은 규칙으로 검사한다. */
    fun validateData(source: BackupSource, data: BackupData, unsupported: List<String> = emptyList()): ImportPreview {
        val ex = ArrayList<ExcludedItem>()
        val clean = BackupData(
            settings = data.settings?.let { settingsMap(it, ex) },
            localItems = data.localItems?.let { localItems(it, ex) },
            bookmarks = data.bookmarks?.let { bookmarks(it, ex) },
            sitePolicies = data.sitePolicies?.let { sitePolicies(it, ex) },
            subscriptions = data.subscriptions?.let { subscriptions(it, ex) },
        )
        return preview(source, BackupCodec.SCHEMA_VERSION, clean, ex, unsupported)
    }

    private fun preview(
        source: BackupSource, ver: Int, d: BackupData, ex: List<ExcludedItem>, unsupported: List<String> = emptyList(),
    ): ImportPreview {
        val counts = LinkedHashMap<BackupCategory, Int>()
        d.settings?.let { counts[BackupCategory.SETTINGS] = it.size }
        d.localItems?.let { counts[BackupCategory.LOCAL_ITEMS] = it.size }
        d.bookmarks?.let { counts[BackupCategory.BOOKMARKS] = it.size }
        d.sitePolicies?.let { counts[BackupCategory.SITE_POLICIES] = it.size }
        d.subscriptions?.let { counts[BackupCategory.SUBSCRIPTIONS] = it.enabledListIds.size + it.customFilterUrls.size + (if (it.customRules.isEmpty()) 0 else 1) }
        return ImportPreview(source, ver, d, counts, ex, unsupported)
    }

    private fun JSONArray.objects(c: BackupCategory, ex: MutableList<ExcludedItem>): List<JSONObject> {
        val out = ArrayList<JSONObject>()
        for (i in 0 until length()) {
            val o = optJSONObject(i)
            if (o == null) ex += ExcludedItem(c, "#${i + 1}", "not an object") else out += o
        }
        return out
    }

    // ---- 설정

    private fun settings(o: JSONObject, ex: MutableList<ExcludedItem>): Map<String, Any?> {
        val m = LinkedHashMap<String, Any?>()
        for (k in o.keys()) {
            val v = o.opt(k)
            when {
                v is Boolean || v is String -> m[k] = v
                // org.json은 소수를 BigDecimal로 돌려줄 수 있어 Int/Long/Double로 맞춘다
                v is Number -> m[k] = when (v) {
                    is Int, is Long, is Double -> v
                    is java.math.BigInteger -> if (v.bitLength() < 63) v.toLong() else null
                    else -> v.toDouble()
                } ?: run { ex += ExcludedItem(BackupCategory.SETTINGS, k, "number out of range"); continue }
                v is JSONArray -> {
                    val l = (0 until v.length()).map { v.opt(it) }
                    if (l.all { it is String }) m[k] = l.map { it as String }
                    else ex += ExcludedItem(BackupCategory.SETTINGS, k, "unsupported value type")
                }
                v is JSONObject -> {
                    val g = v.keys().asSequence().associateWith { v.opt(it) }
                    if (g.values.all { it is String }) m[k] = g
                    else ex += ExcludedItem(BackupCategory.SETTINGS, k, "unsupported value type")
                }
                else -> ex += ExcludedItem(BackupCategory.SETTINGS, k, "unsupported value type")
            }
        }
        return settingsMap(m, ex)
    }

    /** 허용 목록([BackupSettings.defs])에 있는 키만 받고 키마다 형식·범위를 본다. */
    private fun settingsMap(m: Map<String, Any?>, ex: MutableList<ExcludedItem>): Map<String, Any?> {
        val out = LinkedHashMap<String, Any?>()
        for ((k, v) in m) {
            val reason = when {
                k.isEmpty() || k.length > 100 -> "bad key"
                out.size >= BackupLimits.MAX_SETTINGS -> "too many settings"
                else -> BackupSettings.rejectReason(k, v)
            }
            if (reason != null) ex += ExcludedItem(BackupCategory.SETTINGS, k.take(100), reason)
            else out[k] = BackupSettings.normalize(k, v)
        }
        return out
    }

    // ---- 로컬 항목

    private fun localItems(src: List<LocalItem>, ex: MutableList<ExcludedItem>): List<LocalItem> {
        val seen = HashSet<String>()
        val out = ArrayList<LocalItem>()
        src.forEachIndexed { i, it ->
            val reason = when {
                out.size >= BackupLimits.MAX_LOCAL_ITEMS -> "too many items"
                it.id.isBlank() || it.id.length > 64 -> "bad id"
                !seen.add(it.id) -> "duplicate id"
                it.title.length > BackupLimits.MAX_TITLE -> "title too long"
                !isValidUrl(it.url) -> "invalid address"
                else -> null
            }
            if (reason != null) ex += ExcludedItem(BackupCategory.LOCAL_ITEMS, it.title.take(40).ifEmpty { "#${i + 1}" }, reason) else out += it
        }
        return out
    }

    // ---- 북마크

    private fun bookmarks(src: List<BookmarkNode>, ex: MutableList<ExcludedItem>): List<BookmarkNode> {
        val seen = HashSet<String>()
        val first = ArrayList<BookmarkNode>()
        src.forEachIndexed { i, b ->
            val label = b.title.take(40).ifEmpty { "#${i + 1}" }
            val reason = when {
                first.size >= BackupLimits.MAX_BOOKMARKS -> "too many bookmarks"
                b.id.isBlank() || b.id.length > 64 -> "bad id"
                !seen.add(b.id) -> "duplicate id"
                b.title.length > BackupLimits.MAX_TITLE -> "title too long"
                !b.isFolder && (b.url == null || !isValidUrl(b.url)) -> "invalid address"
                else -> null
            }
            if (reason != null) ex += ExcludedItem(BackupCategory.BOOKMARKS, label, reason)
            else first += if (b.isFolder && b.url != null) b.copy(url = null) else b
        }
        return pruneUnreachable(first, ex)
    }

    /**
     * 최상위(parentId == null)에서 폴더를 따라 닿지 않는 항목을 뺀다.
     * 부모가 없거나 부모가 북마크(폴더 아님)면 고아, 부모 사슬이 돌아오면 순환.
     */
    private fun pruneUnreachable(nodes: List<BookmarkNode>, ex: MutableList<ExcludedItem>): List<BookmarkNode> {
        val byId = nodes.associateBy { it.id }
        val children = nodes.groupBy { it.parentId }
        val reached = HashSet<String>()
        val stack = ArrayDeque<String>()
        children[null]?.forEach { reached += it.id; if (it.isFolder) stack += it.id }
        while (stack.isNotEmpty()) {
            val f = stack.removeLast()
            for (c in children[f].orEmpty()) {
                if (reached.add(c.id) && c.isFolder) stack += c.id
            }
        }
        for (n in nodes) {
            if (n.id in reached) continue
            var cur: BookmarkNode? = n
            val path = HashSet<String>()
            var cycle = false
            while (cur?.parentId != null) {
                if (!path.add(cur.id)) { cycle = true; break }
                cur = byId[cur.parentId]
                if (cur == null) break
            }
            val reason = if (cycle) "folder cycle" else "orphan (missing or invalid parent)"
            ex += ExcludedItem(BackupCategory.BOOKMARKS, n.title.take(40).ifEmpty { "(untitled)" }, reason)
        }
        return nodes.filter { it.id in reached }
    }

    // ---- 사이트 정책

    private fun sitePolicies(a: JSONArray, ex: MutableList<ExcludedItem>): List<SitePolicy> {
        val list = ArrayList<SitePolicy>()
        a.objects(BackupCategory.SITE_POLICIES, ex).forEachIndexed { i, o ->
            val feats = LinkedHashMap<String, Boolean>()
            o.optJSONObject("features")?.let { f ->
                for (k in f.keys()) (f.opt(k) as? Boolean)?.let { feats[k] = it }
            }
            val host = o.strOrNull("host")
            if (host == null) ex += ExcludedItem(BackupCategory.SITE_POLICIES, "#${i + 1}", "missing host")
            else list += SitePolicy(host, o.optBoolean("allowlisted", false), feats)
        }
        return sitePolicies(list, ex)
    }

    private fun sitePolicies(src: List<SitePolicy>, ex: MutableList<ExcludedItem>): List<SitePolicy> {
        val seen = HashSet<String>()
        val out = ArrayList<SitePolicy>()
        for (p in src) {
            val h = p.host.lowercase()
            val reason = when {
                out.size >= BackupLimits.MAX_SITE_POLICIES -> "too many policies"
                h.length > BackupLimits.MAX_HOST || !HOST_RE.matches(h) -> "invalid host"
                !seen.add(h) -> "duplicate host"
                p.features.size > 32 || p.features.keys.any { !FEATURE_RE.matches(it) } -> "invalid features"
                else -> null
            }
            if (reason != null) ex += ExcludedItem(BackupCategory.SITE_POLICIES, p.host.take(60), reason)
            else out += p.copy(host = h)
        }
        return out
    }

    // ---- 구독

    private fun subscriptions(o: JSONObject, ex: MutableList<ExcludedItem>): SubscriptionData =
        subscriptions(
            SubscriptionData(
                o.optJSONArray("enabledListIds").strings(),
                o.optJSONArray("customFilterUrls").strings(),
                o.strOrNull("customRules") ?: "",
            ), ex,
        )

    private fun JSONArray?.strings(): List<String> =
        if (this == null) emptyList() else (0 until length()).mapNotNull { opt(it) as? String }

    private fun subscriptions(s: SubscriptionData, ex: MutableList<ExcludedItem>): SubscriptionData {
        val cat = BackupCategory.SUBSCRIPTIONS
        val ids = ArrayList<String>()
        for (id in s.enabledListIds) {
            val r = when {
                ids.size >= BackupLimits.MAX_LIST_IDS -> "too many lists"
                id.isBlank() || id.length > 100 -> "bad list id"
                id in ids -> "duplicate"
                else -> null
            }
            if (r != null) ex += ExcludedItem(cat, id.take(40), r) else ids += id
        }
        val urls = ArrayList<String>()
        s.customFilterUrls.forEachIndexed { i, u ->
            val r = when {
                urls.size >= BackupLimits.MAX_FILTER_URLS -> "too many filter urls"
                !isValidUrl(u) -> "invalid address"
                u in urls -> "duplicate"
                else -> null
            }
            if (r != null) ex += ExcludedItem(cat, "filter url #${i + 1}", r) else urls += u
        }
        var rules = s.customRules
        if (rules.length > BackupLimits.MAX_CUSTOM_RULES) {
            ex += ExcludedItem(cat, "custom rules", "too long")
            rules = ""
        }
        return SubscriptionData(ids, urls, rules)
    }
}
