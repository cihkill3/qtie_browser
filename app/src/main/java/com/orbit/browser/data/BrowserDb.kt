package com.orbit.browser.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.os.Handler
import android.os.Looper
import android.os.Process
import com.orbit.browser.data.store.BookmarkStore
import com.orbit.browser.data.store.LocalItemStore
import com.orbit.browser.data.store.TabStore
import com.orbit.browser.data.store.impl.SqliteBookmarkStore
import com.orbit.browser.data.store.impl.SqliteLocalItemStore
import com.orbit.browser.data.store.impl.SqliteTabStore
import java.util.concurrent.Executors

/**
 * Geçmiş ve yer imleri. Room yerine düz SQLite: hem APK'yı küçük tutar hem
 * de açılışta ek sınıf yükleme maliyeti çıkarmaz.
 */
class BrowserDb private constructor(context: Context) :
    SQLiteOpenHelper(context.applicationContext, NAME, null, VERSION, PreservingErrorHandler) {

    private val io = Executors.newSingleThreadExecutor { r ->
        Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
            r.run()
        }, "browser-db").apply { isDaemon = true }
    }

    /**
     * Çevrimiçi arama önerileri için ayrı iş parçacığı. Eskiden ağ isteği
     * veritabanı sırasına giriyordu: yavaş bağlantıda her tuş vuruşu 2,5 s'ye
     * kadar bekleyebilen bir isteği kuyruğa ekliyor, arkasındaki geçmiş
     * yazımları ve yerel öneriler de onu bekliyordu.
     */
    private val net = Executors.newSingleThreadExecutor { r ->
        Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
            r.run()
        }, "suggest-net").apply { isDaemon = true }
    }

    /** Sırada bekleyen eskimiş çevrimiçi sorgular ağa hiç çıkmadan düşer. */
    @Volatile
    private var latestOnlineQuery: String = ""

    private val main = Handler(Looper.getMainLooper())

    init {
        // WAL: her ziyaret kaydında günlük dosyası yaratıp silmek ve iki kez
        // fsync yapmak yerine tek ekleme; okuyucular yazarı beklemez. Yavaş
        // eMMC'li cihazlarda sayfa sonu geçmiş yazımı ucuzlar.
        setWriteAheadLoggingEnabled(true)
    }

    /**
     * Sorguyu arka planda çalıştırır, sonucu ana iş parçacığında verir.
     * 실패하면 [onError]로 알린다(FIX P1-5: 예전에는 조용히 끝나 첫 화면 복구가 빠질 수 있었다).
     */
    private fun <T> async(work: () -> T, then: (T) -> Unit) = asyncOr(work, null, then)

    private fun <T> asyncOr(work: () -> T, onError: ((Throwable) -> Unit)?, then: (T) -> Unit) {
        io.execute {
            val result = try {
                work()
            } catch (t: Throwable) {
                android.util.Log.w("BrowserDb", "DB 작업 실패", t)
                if (onError != null) main.post { onError(t) }
                return@execute
            }
            main.post { then(result) }
        }
    }

    /** Adres çubuğu önerileri — her tuş vuruşunda çağrıldığı için ana iş parçacığından uzak. */
    fun suggestAsync(query: String, then: (List<Entry>) -> Unit) =
        async({ suggest(query) }, then)

    /**
     * Adres çubuğu önerileri: yerel geçmiş + isteğe bağlı seçili arama
     * motoru önerileri.
     *
     * [then] iki kez çağrılabilir: önce yerel sonuçlar hemen, sonra (varsa)
     * çevrimiçi önerilerle birleşmiş liste. Böylece yerel öneriler ağı
     * beklemez ve ağ isteği veritabanı iş parçacığını tıkamaz.
     */
    fun suggestWithOnlineAsync(
        query: String,
        includeOnline: Boolean,
        engineUrl: String,
        then: (List<Entry>) -> Unit
    ) {
        if (includeOnline) latestOnlineQuery = query
        async({ suggest(query, limit = 5) }) { local ->
            then(local)
            if (!includeOnline) return@async
            net.execute {
                // Kullanıcı yazmaya devam ettiyse bu sorgu için ağa çıkılmaz.
                if (latestOnlineQuery != query) return@execute
                val online = try {
                    SearchSuggestions.fetch(query, engineUrl)
                } catch (_: Throwable) {
                    emptyList()
                }
                if (online.isEmpty() || latestOnlineQuery != query) return@execute
                val combined = ArrayList<Entry>(local.size + online.size)
                combined.addAll(local)
                for (item in online) {
                    if (local.none { it.title.equals(item.title, ignoreCase = true) }) {
                        combined.add(item)
                    }
                }
                val result = if (combined.size > 7) combined.subList(0, 7) else combined
                main.post { then(result) }
            }
        }
    }

    /** Başlangıç ekranı kısayolları. */
    fun topSitesAsync(limit: Int, then: (List<Entry>) -> Unit) =
        async({ topSites(limit) }, then)

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE history (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT," +
                "url TEXT NOT NULL," +
                "title TEXT," +
                "visits INTEGER NOT NULL DEFAULT 1," +
                "last_visit INTEGER NOT NULL)"
        )
        db.execSQL("CREATE UNIQUE INDEX history_url ON history(url)")
        db.execSQL("CREATE INDEX history_time ON history(last_visit DESC)")
        createStoreTables(db)
    }

    private fun createStoreTables(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE bookmarks (" +
                "id TEXT PRIMARY KEY," +
                "parent_id TEXT," +
                "is_folder INTEGER NOT NULL DEFAULT 0," +
                "title TEXT NOT NULL DEFAULT ''," +
                "url TEXT," +
                "position INTEGER NOT NULL DEFAULT 0," +
                "created INTEGER NOT NULL DEFAULT 0)"
        )
        db.execSQL("CREATE INDEX bookmarks_url ON bookmarks(url)")
        db.execSQL("CREATE INDEX bookmarks_parent ON bookmarks(parent_id, position)")
        db.execSQL(
            "CREATE TABLE tabs (" +
                "id TEXT PRIMARY KEY," +
                "position INTEGER NOT NULL," +
                "kind TEXT NOT NULL," +
                "current_index INTEGER NOT NULL DEFAULT 0," +
                "last_access_at INTEGER NOT NULL DEFAULT 0)"
        )
        db.execSQL(
            "CREATE TABLE nav_entries (" +
                "id TEXT PRIMARY KEY," +
                "tab_id TEXT NOT NULL," +
                "position INTEGER NOT NULL," +
                "url TEXT NOT NULL," +
                "title TEXT NOT NULL DEFAULT ''," +
                "replay_policy TEXT NOT NULL DEFAULT 'SAFE_GET')"
        )
        db.execSQL("CREATE INDEX nav_entries_tab ON nav_entries(tab_id, position)")
        db.execSQL(
            "CREATE TABLE session (" +
                "id INTEGER PRIMARY KEY CHECK (id = 1)," +
                "schema_version INTEGER NOT NULL," +
                "selected_tab_id TEXT," +
                "saved_at INTEGER NOT NULL)"
        )
        db.execSQL(
            "CREATE TABLE local_items (" +
                "id TEXT PRIMARY KEY," +
                "title TEXT NOT NULL DEFAULT ''," +
                "url TEXT NOT NULL," +
                "position INTEGER NOT NULL)"
        )
    }

    /**
     * 버전별 데이터 이전 (FIX P1-1). 표를 지우지 않는다. 버전을 올릴 때마다 [migrate]에 단계를 더한다.
     * SQLiteOpenHelper가 한 트랜잭션 안에서 부르므로 도중에 실패하면 이전 상태로 되돌아간다.
     */
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        for (v in oldVersion until newVersion) migrate(db, v)
    }

    private fun migrate(db: SQLiteDatabase, from: Int) {
        when (from) {
            // 1 (Orbit 2.7): history(같은 구조, 그대로 둔다), bookmarks(id, url, title, created) 평면 목록.
            // 2: 북마크 트리(폴더) + 탭·기록 창·세션·로컬 항목 표.
            1 -> {
                db.execSQL("ALTER TABLE bookmarks RENAME TO bookmarks_v1")
                db.execSQL("DROP INDEX IF EXISTS bookmarks_url")
                createStoreTables(db)
                db.rawQuery("SELECT url, title, created FROM bookmarks_v1 ORDER BY created, id", null).use { c ->
                    var pos = 0
                    while (c.moveToNext()) {
                        db.insert("bookmarks", null, android.content.ContentValues().apply {
                            put("id", java.util.UUID.randomUUID().toString())
                            putNull("parent_id")
                            put("is_folder", 0)
                            put("title", c.getString(1).orEmpty())
                            put("url", c.getString(0))
                            put("position", pos++)
                            put("created", c.getLong(2))
                        })
                    }
                }
                db.execSQL("DROP TABLE bookmarks_v1")
            }
            else -> throw IllegalStateException("no migration from DB version $from")
        }
    }

    // -------------------------------------------------------------------- geçmiş

    fun recordVisit(url: String, title: String?) {
        if (url.isBlank()) return
        io.execute {
            val db = writableDatabase
            val now = System.currentTimeMillis()
            val updated = db.compileStatement(
                "UPDATE history SET visits = visits + 1, last_visit = ?, " +
                    "title = COALESCE(NULLIF(?, ''), title) WHERE url = ?"
            ).use { st ->
                st.bindLong(1, now)
                st.bindString(2, title.orEmpty())
                st.bindString(3, url)
                st.executeUpdateDelete()
            }
            if (updated == 0) {
                db.insertWithOnConflict(
                    "history", null,
                    ContentValues().apply {
                        put("url", url)
                        put("title", title.orEmpty())
                        put("last_visit", now)
                    },
                    SQLiteDatabase.CONFLICT_IGNORE
                )
            }
        }
    }

    /** Adres çubuğu önerileri: sık ve yeni ziyaret edilenler önce. */
    fun suggest(query: String, limit: Int = 6): List<Entry> {
        if (query.isBlank()) return emptyList()
        // %·_·\ 를 글자 그대로 찾게 이스케이프한다 (W7 리뷰 17)
        val esc = query.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
        val like = "%$esc%"
        val out = ArrayList<Entry>(limit)
        readableDatabase.rawQuery(
            "SELECT url, title FROM history WHERE url LIKE ? ESCAPE '\\' OR title LIKE ? ESCAPE '\\' " +
                "ORDER BY visits DESC, last_visit DESC LIMIT ?",
            arrayOf(like, like, limit.toString())
        ).use { c ->
            while (c.moveToNext()) out.add(Entry(c.getString(0), c.getString(1).orEmpty()))
        }
        return out
    }

    fun history(limit: Int = 300): List<Entry> {
        val out = ArrayList<Entry>()
        readableDatabase.rawQuery(
            "SELECT url, title, last_visit FROM history ORDER BY last_visit DESC LIMIT ?",
            arrayOf(limit.toString())
        ).use { c ->
            while (c.moveToNext()) out.add(Entry(c.getString(0), c.getString(1).orEmpty(), c.getLong(2)))
        }
        return out
    }

    /** Başlangıç ekranındaki kısayollar: en çok ziyaret edilen siteler. */
    fun topSites(limit: Int = 12): List<Entry> {
        val out = ArrayList<Entry>(limit)
        val seen = HashSet<String>(limit * 2)
        readableDatabase.rawQuery(
            "SELECT url, title FROM history ORDER BY visits DESC, last_visit DESC LIMIT ?",
            arrayOf((limit * 6).toString())
        ).use { c ->
            while (c.moveToNext() && out.size < limit) {
                val url = c.getString(0)
                // Aynı siteden tek girdi yeter; ızgara alan adı bazlıdır.
                val host = com.orbit.browser.util.UrlUtils.host(url)
                if (host.isEmpty() || !seen.add(host)) continue
                out.add(Entry(url, c.getString(1).orEmpty()))
            }
        }
        return out
    }

    /**
     * 방문 기록을 지운다. [since]가 0보다 크면 그 시각(ms) 뒤에 마지막으로 방문한 주소만 지운다 (W34: 기간 선택).
     * 기록은 주소마다 한 줄(마지막 방문 시각)이라, 그 기간에 다시 간 주소는 예전 방문 횟수와 함께 지워진다.
     */
    fun clearHistory(since: Long = 0L) {
        io.execute {
            if (since <= 0L) writableDatabase.delete("history", null, null)
            else writableDatabase.delete("history", "last_visit >= ?", arrayOf(since.toString()))
        }
    }

    // ----------------------------------------------------------------- yer imleri

    // Eski çağıranlar için uyumluluk: arayüz BookmarkStore'a geçene kadar.

    fun isBookmarked(url: String): Boolean =
        readableDatabase.rawQuery(
            "SELECT 1 FROM bookmarks WHERE url = ? AND is_folder = 0 LIMIT 1", arrayOf(url)
        ).use { it.moveToFirst() }

    fun addBookmark(url: String, title: String?) {
        io.execute {
            if (isBookmarked(url)) return@execute
            bookmarkStore.addBookmark(null, title.orEmpty(), url)
        }
    }

    fun removeBookmark(url: String) {
        io.execute {
            writableDatabase.delete("bookmarks", "url = ? AND is_folder = 0", arrayOf(url))
        }
    }

    fun bookmarks(): List<Entry> {
        val out = ArrayList<Entry>()
        readableDatabase.rawQuery(
            "SELECT url, title FROM bookmarks WHERE is_folder = 0 ORDER BY created DESC", null
        ).use { c ->
            while (c.moveToNext()) out.add(Entry(c.getString(0), c.getString(1).orEmpty()))
        }
        return out
    }

    // ------------------------------------------------------------------ store layer

    val tabStore: TabStore by lazy { SqliteTabStore(this) }
    val localItemStore: LocalItemStore by lazy { SqliteLocalItemStore(this) }
    val bookmarkStore: BookmarkStore by lazy { SqliteBookmarkStore(this) }

    /** Store 호출을 DB 스레드에서 실행한다 (결과 없음). */
    fun runIo(work: () -> Unit) = io.execute {
        try { work() } catch (_: Throwable) { }
    }

    /** DB 스레드에서 [work]를 실행하고 결과를 메인 스레드로 돌려준다. */
    fun <T> runIo(work: () -> T, then: (T) -> Unit) = async(work, then)

    /** [runIo]와 같고, 실패하면 메인 스레드에서 [onError]. */
    fun <T> runIo(work: () -> T, then: (T) -> Unit, onError: (Throwable) -> Unit) = asyncOr(work, onError, then)

    /** [time]: 방문 기록의 마지막 방문 시각(ms). 기록이 아닌 목록은 0 (W5). */
    data class Entry(val url: String, val title: String, val time: Long = 0L)

    companion object {
        private const val NAME = "orbit.db"

        /**
         * 손상된 DB를 기본 처리(파일 삭제)하기 전에 옆에 복사해 둔다 (FIX P1-5: 원본 보존).
         * 앱은 빈 DB로 로컬 탭 하나에서 시작하고, 사본(orbit.db.corrupt-<시각>)은 복구용으로 남는다.
         */
        private object PreservingErrorHandler : android.database.DatabaseErrorHandler {
            override fun onCorruption(dbObj: SQLiteDatabase) {
                try {
                    val f = java.io.File(dbObj.path)
                    if (f.isFile) f.copyTo(java.io.File(f.path + ".corrupt-" + System.currentTimeMillis()), overwrite = true)
                } catch (_: Throwable) { }
                android.database.DefaultDatabaseErrorHandler().onCorruption(dbObj)
            }
        }
        private const val VERSION = 2

        @Volatile
        private var instance: BrowserDb? = null

        fun get(context: Context): BrowserDb =
            instance ?: synchronized(this) {
                instance ?: BrowserDb(context).also { instance = it }
            }
    }
}
