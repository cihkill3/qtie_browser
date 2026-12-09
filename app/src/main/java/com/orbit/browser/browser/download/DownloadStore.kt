package com.orbit.browser.browser.download

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

/**
 * 다운로드 기록 (W20-2). 최신이 앞. 작은 JSON 파일 하나에 저장한다(진행 바이트는 저장하지 않는다).
 * 어느 스레드에서 불러도 되고, 알림은 메인 스레드로 간다.
 */
class DownloadStore private constructor(private val file: File) {

    interface Listener {
        /** 목록이나 진행 상태가 바뀜. */
        fun onChanged() {}

        /** 받는 중이던 항목이 끝남(완료·실패·취소). */
        fun onFinished(record: DownloadRecord) {}
    }

    private val main = Handler(Looper.getMainLooper())
    private val disk = Executors.newSingleThreadExecutor()
    private val items = ArrayList<DownloadRecord>()
    private val listeners = CopyOnWriteArrayList<Listener>()
    private var nextId = 1L

    /** 기록 파일이 없던 첫 실행인가 (예전에 시스템 다운로드로 받은 것을 한 번 가져온다). */
    val fresh: Boolean = !file.exists()

    init { load() }

    fun addListener(l: Listener) { listeners.addIfAbsent(l) }
    fun removeListener(l: Listener) { listeners.remove(l) }

    @Synchronized fun list(): List<DownloadRecord> = ArrayList(items)
    @Synchronized fun get(id: Long): DownloadRecord? = items.firstOrNull { it.id == id }

    fun add(make: (Long) -> DownloadRecord): DownloadRecord {
        val r = synchronized(this) {
            val rec = make(nextId++)
            items.add(0, rec)
            while (items.size > MAX) items.removeAt(items.size - 1)
            rec
        }
        changed(true)
        return r
    }

    /** [persist]가 false면 파일에 쓰지 않는다(진행 바이트 갱신). */
    fun update(id: Long, persist: Boolean = true, f: (DownloadRecord) -> DownloadRecord): DownloadRecord? {
        var before: DownloadRecord? = null
        var after: DownloadRecord? = null
        synchronized(this) {
            val i = items.indexOfFirst { it.id == id }
            if (i < 0) return null
            before = items[i]
            after = f(items[i])
            items[i] = after!!
        }
        if (before == after) return after
        changed(persist)
        val a = after!!
        if (before!!.status == DownloadRecord.Status.RUNNING && a.status != DownloadRecord.Status.RUNNING) {
            main.post { for (l in listeners) l.onFinished(a) }
        }
        return a
    }

    fun remove(id: Long) {
        val removed = synchronized(this) { items.removeAll { it.id == id } }
        if (removed) changed(true)
    }

    /** 끝난 항목(완료·실패·취소)을 목록에서만 지운다. [since]가 0보다 크면 그 시각(ms) 뒤에 시작한 것만 (W34). 파일은 건드리지 않는다. */
    fun clearFinished(since: Long = 0L) {
        val removed = synchronized(this) { items.removeAll { it.status != DownloadRecord.Status.RUNNING && it.startedAt >= since } }
        if (removed) changed(true)
    }

    private val saver = Runnable {
        val text = synchronized(this) {
            val a = JSONArray()
            for (r in items) if (!r.incognito) a.put(toJson(r))
            a.toString()
        }
        disk.execute {
            try {
                val tmp = File(file.path + ".tmp")
                tmp.writeText(text)
                if (!tmp.renameTo(file)) { file.writeText(text); tmp.delete() }
            } catch (t: Throwable) {
                Log.w(TAG, "기록을 쓰지 못함: ${t.message}")
            }
        }
    }

    private fun changed(persist: Boolean) {
        if (persist) { main.removeCallbacks(saver); main.postDelayed(saver, 400) }
        main.post { for (l in listeners) l.onChanged() }
    }

    private fun load() {
        if (!file.exists()) return
        try {
            val a = JSONArray(file.readText())
            for (i in 0 until a.length()) {
                var r = fromJson(a.getJSONObject(i)) ?: continue
                // 앱이 직접 받던 것은 프로세스가 끝나면 이어받을 수 없다
                if (r.kind == DownloadRecord.Kind.PAGE && r.status == DownloadRecord.Status.RUNNING) {
                    r = r.copy(status = DownloadRecord.Status.FAILED, reason = "interrupted")
                }
                items.add(r)
                if (r.id >= nextId) nextId = r.id + 1
            }
        } catch (t: Throwable) {
            Log.w(TAG, "기록을 읽지 못함: ${t.message}")
        }
    }

    private fun toJson(r: DownloadRecord) = JSONObject().apply {
        put("id", r.id); put("name", r.name); put("url", r.url); put("host", r.host)
        put("mime", r.mime ?: JSONObject.NULL); put("total", r.total); put("received", r.received)
        put("at", r.startedAt); put("status", r.status.name); put("reason", r.reason ?: JSONObject.NULL)
        put("kind", r.kind.name); put("dm", r.dmId); put("uri", r.uri ?: JSONObject.NULL)
        put("ref", r.referer ?: JSONObject.NULL); put("ua", r.userAgent ?: JSONObject.NULL)
        put("dest", r.dest ?: JSONObject.NULL)
    }

    private fun fromJson(o: JSONObject): DownloadRecord? = try {
        fun s(k: String): String? = if (o.isNull(k)) null else o.optString(k)
        DownloadRecord(
            id = o.getLong("id"), name = o.getString("name"), url = o.optString("url"), host = o.optString("host"),
            mime = s("mime"), total = o.optLong("total", -1), received = o.optLong("received", 0),
            startedAt = o.optLong("at"), status = DownloadRecord.Status.valueOf(o.getString("status")), reason = s("reason"),
            kind = DownloadRecord.Kind.valueOf(o.getString("kind")), dmId = o.optLong("dm", -1), uri = s("uri"),
            referer = s("ref"), userAgent = s("ua"), incognito = false, dest = s("dest"),
        )
    } catch (_: Throwable) { null }

    companion object {
        private const val TAG = "OrbitDl"
        private const val MAX = 300

        @Volatile private var instance: DownloadStore? = null

        fun get(context: Context): DownloadStore =
            instance ?: synchronized(this) {
                instance ?: DownloadStore(File(context.applicationContext.filesDir, "downloads.json")).also { instance = it }
            }
    }
}
