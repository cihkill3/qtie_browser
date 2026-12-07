package com.orbit.browser.data.store

import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 탭 세션의 예비 사본 (W11). DB 세션을 저장할 때마다 같은 내용을 파일에도 원자적으로 쓴다
 * (AtomicFile: 쓰는 도중에 죽어도 이전 세대가 남는다). 시작할 때 DB를 못 읽거나 DB 세션 행이 없으면
 * 이 사본으로 복원한다.
 */
object SessionSnapshot {
    const val FILE = "session_snapshot.json"

    fun toJson(s: SessionRecord): String = JSONObject().apply {
        put("v", s.schemaVersion)
        put("selected", s.selectedTabId ?: JSONObject.NULL)
        put("savedAt", s.savedAt)
        put("tabs", JSONArray().apply {
            for (t in s.tabs) put(JSONObject().apply {
                put("id", t.id); put("kind", t.kind.name); put("index", t.currentIndex); put("access", t.lastAccessAt)
                put("entries", JSONArray().apply {
                    for (e in t.entries) put(JSONObject().apply {
                        put("id", e.id); put("url", e.url); put("title", e.title); put("policy", e.replayPolicy.name)
                    })
                })
            })
        })
    }.toString()

    /** 잘못된 탭·항목은 건너뛴다. 전체가 깨졌으면 null. */
    fun fromJson(text: String): SessionRecord? = try {
        val o = JSONObject(text)
        val arr = o.getJSONArray("tabs")
        val tabs = ArrayList<TabRecord>()
        for (i in 0 until arr.length()) {
            val t = arr.optJSONObject(i) ?: continue
            val kind = runCatching { TabKind.valueOf(t.getString("kind")) }.getOrNull() ?: continue
            val es = t.optJSONArray("entries") ?: JSONArray()
            val entries = (0 until es.length()).mapNotNull { j ->
                val e = es.optJSONObject(j) ?: return@mapNotNull null
                val url = e.optString("url").takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                NavEntry(e.optString("id", "s$i-$j"), url, e.optString("title"),
                    runCatching { ReplayPolicy.valueOf(e.optString("policy")) }.getOrDefault(ReplayPolicy.SAFE_GET))
            }
            val idx = if (entries.isEmpty()) 0 else t.optInt("index", 0).coerceIn(0, entries.size - 1)
            tabs.add(TabRecord(t.optString("id", "snap-$i"), tabs.size, kind, entries, idx, t.optLong("access")))
        }
        SessionRecord(o.optInt("v", 1), if (o.isNull("selected")) null else o.optString("selected"), o.optLong("savedAt"), tabs)
    } catch (_: Exception) { null }

    fun write(dir: File, s: SessionRecord) {
        val f = AtomicFile(File(dir, FILE))
        val out = f.startWrite()
        try { out.write(toJson(s).toByteArray()); f.finishWrite(out) } catch (e: Exception) { f.failWrite(out); throw e }
    }

    fun read(dir: File): SessionRecord? = try {
        val f = File(dir, FILE)
        if (!f.exists() && !File(dir, "$FILE.bak").exists()) null else fromJson(String(AtomicFile(f).readFully()))
    } catch (_: Exception) { null }

    fun delete(dir: File) { AtomicFile(File(dir, FILE)).delete() }

    /**
     * 시작할 때 쓸 세션 고르기. DB가 읽혔고 세션 행이 있으면 DB가 기준(빈 목록도 정상 상태).
     * DB를 못 읽었거나(예외) 세션 행이 없으면 예비 사본.
     */
    fun choose(db: SessionRecord?, dbFailed: Boolean, snapshot: SessionRecord?): SessionRecord? =
        if (!dbFailed && db != null) db else snapshot ?: db
}
