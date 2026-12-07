package com.orbit.browser.adblock

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.util.Log
import com.orbit.browser.data.Prefs
import android.content.SharedPreferences
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.GZIPInputStream

/**
 * Filtre listelerinin indirilmesi, derlenmesi ve motorun yaşam döngüsü.
 *
 * Soğuk açılışta 3 MB'lık metni yeniden ayrıştırmak zayıf cihazlarda
 * saniyeler sürdüğü için derlenmiş motor diske serileştirilir; sonraki
 * açılışlarda yalnızca bu ikili dosya okunur.
 */
class AdblockService private constructor(context: Context) {

    private val app = context.applicationContext
    private val prefs = Prefs(app)

    /**
     * İndirme ve derleme. Arka plan önceliğiyle çalışır: soğuk açılışta
     * 4 MB'lık listeyi ayrıştırırken kullanıcı arayüzü iş parçacığıyla eşit
     * öncelikte yarışması, zayıf cihazda ilk karenin gecikmesi demekti.
     */
    private val io = background("adblock", Process.THREAD_PRIORITY_BACKGROUND)

    /**
     * Sayfa çalışırken yapılan motor sorguları (genel kozmetik seçiciler).
     * İndirmeyle aynı sıraya girmemesi için ayrı; tek iş parçacığı olduğu
     * için sorgular kendiliğinden birikmeden sırayla işlenir. Sonucu sayfa
     * beklediğinden indirmeden bir tık öncelikli.
     */
    private val queries = background("adblock-query", Process.THREAD_PRIORITY_DEFAULT + 2)

    private val main = Handler(Looper.getMainLooper())

    /** İstek başına verilen kararların önbelleği; motor değişince temizlenir. */
    val decisions = DecisionCache()

    private val filtersDir = File(app.filesDir, "filters")
    private val engineFile = File(app.filesDir, "engine.bin")
    private val hostsFile = File(app.filesDir, "hosts.bin")

    @Volatile
    var engine: AdblockEngine = AdblockEngine.empty()
        private set

    /**
     * Saf ana bilgisayar kurallarının hızlı yolu. Motordan **önce** kurulur:
     * ~670 KB'lık tablo milisaniyeler içinde okunurken tam motor bu cihaz
     * sınıfında ~900 ms sürüyor. Böylece motor hazırlanırken de engelleme
     * çalışır.
     */
    @Volatile
    var hosts: HostBlocklist = HostBlocklist.EMPTY
        private set

    @Volatile
    var state: State = State.IDLE
        private set

    private val blocked = AtomicLong(prefs.blockedCount)
    private val listeners = ArrayList<(State) -> Unit>()

    enum class State { IDLE, LOADING, READY, FAILED }

    /**
     * 엔진이 아직 없고 적재 중이면 최대 [ms]까지 기다린다 (W4-YT).
     * 앱을 막 켰을 때 복구된 YouTube 탭처럼 엔진이 뜨기 전에 열린 문서는 scriptlet을 못 받아
     * 광고가 "간헐적으로" 나왔다. 문서 시작 통로(자바 브리지 스레드)에서만 부른다. 메인 스레드에서는 기다리지 않는다.
     */
    fun awaitEngine(ms: Long): Boolean {
        if (engine.isValid()) return true
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) return false
        // 적재를 시작하지 않은 상태(차단 끔 등)면 기다리지 않는다 (리뷰 15: 문서마다 3초 지연)
        if (state == State.IDLE || state == State.FAILED) return false
        val end = android.os.SystemClock.elapsedRealtime() + ms
        while (!engine.isValid() && state != State.FAILED && android.os.SystemClock.elapsedRealtime() < end) {
            try { Thread.sleep(20) } catch (_: InterruptedException) { break }
        }
        return engine.isValid()
    }

    // ------------------------------------------------------------ 갱신 상태 (명세 10.4)

    /** 갱신 상태 전용 저장소. Prefs(다른 WP 소유)와 분리해 둔다. */
    private val updPrefs: SharedPreferences = app.getSharedPreferences("adblock_update", Context.MODE_PRIVATE)

    @Volatile
    private var updating = false

    @Volatile
    private var lastError = false

    /** 갱신 주기(시간). 6~168로 보정된다. */
    var updateIntervalHours: Int
        get() = UpdatePolicy.clampHours(updPrefs.getInt(KEY_INTERVAL_H, UpdatePolicy.DEFAULT_HOURS))
        set(v) { updPrefs.edit().putInt(KEY_INTERVAL_H, UpdatePolicy.clampHours(v)).apply() }

    /** 마지막으로 모든 목록 갱신과 엔진 생성이 성공한 시각(ms). 없으면 0. */
    val lastSuccessMs: Long get() = updPrefs.getLong(KEY_LAST_SUCCESS, 0L)

    /** 목록 id별 규칙 수(마지막 내려받기 기준). */
    val ruleCounts: Map<String, Int>
        get() = updPrefs.all.mapNotNull { (k, v) ->
            if (k.startsWith(KEY_RULES_PREFIX) && v is Int) k.removePrefix(KEY_RULES_PREFIX) to v else null
        }.toMap()

    /** 설정 화면이 읽는 상태. 리스너 없이 필요할 때 조회한다. */
    val updateStatus: UpdateStatus
        get() = UpdatePolicy.status(
            updating = updating,
            engineReady = state == State.READY,
            engineFailed = state == State.FAILED,
            lastError = lastError,
            lastSuccessMs = lastSuccessMs,
            nowMs = System.currentTimeMillis(),
            intervalHours = updateIntervalHours
        )

    val blockedTotal: Long get() = blocked.get()

    /**
     * Ağ iş parçacığından çağrılır. Sayaç bellekte tutulur; diske yazım
     * seyrekleştirildi ve uygulamadan çıkarken [flushCounters] ile tamamlanır.
     */
    fun onBlocked() {
        val n = blocked.incrementAndGet()
        if (n % 250L == 0L) prefs.blockedCount = n
    }

    /** Uygulama arka plana alınırken sayaç kalıcı hale getirilir. */
    fun flushCounters() {
        prefs.blockedCount = blocked.get()
    }

    /**
     * Sayfa çalışırken yapılan motor sorgusunu arka plana taşır.
     * Sonucu ana iş parçacığına döndürmek çağıranın işi ([postMain]).
     */
    fun query(block: () -> Unit) {
        queries.execute(block)
    }

    fun postMain(block: () -> Unit) {
        main.post(block)
    }

    fun addListener(l: (State) -> Unit) {
        listeners.add(l)
        l(state)
    }

    fun removeListener(l: (State) -> Unit) {
        listeners.remove(l)
    }

    private fun publish(s: State) {
        state = s
        main.post { for (l in ArrayList(listeners)) l(s) }
    }

    /** Uygulama açılışında çağrılır; hızlı yol diskteki derlenmiş motordur. */
    fun start() {
        if (state == State.LOADING) return
        publish(State.LOADING)
        io.execute {
            try {
                val stamp = currentStamp()
                // Hızlı yol tam motordan önce kurulur.
                loadHostsCache(stamp)
                if (stamp == prefs.engineStamp && engineFile.isFile) {
                    val t0 = android.os.SystemClock.elapsedRealtime()
                    // Dosya yerel tarafta okunur: 12 MB'lık bayt dizisi
                    // her soğuk açılışta Java yığınından geçmez.
                    val cached = AdblockEngine.fromCacheFile(engineFile)
                    if (cached != null) {
                        // 캐시에는 리소스가 들어 있지 않다: 공유되기 전에 넣는다.
                        loadResources(cached)
                        val tDone = android.os.SystemClock.elapsedRealtime()
                        Log.i(
                            TAG,
                            "motor önbellekten kuruldu: ${engineFile.length() / 1024} KB, " +
                                "toplam ${tDone - t0} ms"
                        )
                        install(cached)
                        releaseFreeMemory()
                        publish(State.READY)
                        // Motor önbellekten geldiğinde yeniden derleme yolu
                        // hiç çalışmaz; hızlı yol tablosu yoksa (sürüm
                        // yükseltmesi) burada bir kez üretilir.
                        ensureHosts(stamp)
                        maybeAutoUpdate()
                        return@execute
                    }
                    Log.w(TAG, "Önbellek okunamadı, listeler yeniden derleniyor")
                }
                // 목록·규칙이 바뀌어 캐시가 오래됐어도, 새 엔진을 만드는 동안(목록이 많으면 수십 초)
                // 이전 엔진으로 막는다. 이전에는 이 사이 요청 차단이 비었다 (W5 스모크 AT-12).
                // 새 캐시는 임시 파일에 쓴 뒤 바꿔치기하므로 지금 매핑한 파일은 안전하다.
                if (!engine.isValid() && engineFile.isFile) {
                    AdblockEngine.fromCacheFile(engineFile)?.let { stale ->
                        loadResources(stale)
                        install(stale)
                        Log.i(TAG, "이전 엔진 캐시로 임시 차단 (재컴파일 중)")
                    }
                }
                // Aynı girdiyle başlayan son derleme bitmeden süreç öldü
                // (çoğunlukla OOM). Açılışta yeniden denemek her açılışta
                // aynı çöküş demekti. Hızlı yol tablosu yine engeller; liste
                // seçimi ya da içeriği değişince (damga değişir) ya da
                // kullanıcı elle güncelleyince derleme yeniden denenir.
                if (prefs.pendingBuildStamp == stamp) {
                    Log.w(TAG, "Önceki derleme tamamlanmadı; otomatik yeniden deneme atlandı")
                    buildHosts(ruleSources())
                    // 이번 시작에서는 재시도하지 않되, 표시를 지워 자동 갱신이 영영 멈추지 않게 한다 (리뷰 14)
                    prefs.pendingBuildStamp = ""
                    publish(State.FAILED)
                    maybeAutoUpdate()
                    return@execute
                }
                if (!rebuildFromDisk(stamp)) {
                    // Hiç liste yok: ilk çalıştırma. İndirip derle.
                    refreshNow(force = true)
                } else if (damagedLists) {
                    // 손상된 목록을 버렸다: 없는 것만 다시 받는다 (나머지는 그대로).
                    refreshNow(force = false)
                } else {
                    maybeAutoUpdate()
                }
            } catch (t: Throwable) {
                Log.e(TAG, "Motor kurulamadı", t)
                publish(State.FAILED)
            }
        }
    }

    /** Listeleri indirir ve motoru yeniden derler. */
    fun refresh(onDone: ((Boolean) -> Unit)? = null) {
        io.execute {
            val ok = try {
                refreshNow(force = true)
            } catch (t: Throwable) {
                Log.e(TAG, "Güncelleme başarısız", t)
                false
            }
            onDone?.let { cb -> main.post { cb(ok) } }
        }
    }

    /** "내 규칙"에 한 줄을 덧붙이고 엔진을 다시 읽는다 (길게 누르기 메뉴, W17). */
    fun addCustomRule(rule: String) {
        prefs.customRules = com.orbit.browser.browser.LongPressItems.appendRule(prefs.customRules, rule)
        rebuild()
    }

    /** Ayar değişikliğinden sonra indirmeden yeniden derler. */
    fun rebuild() {
        io.execute {
            try {
                rebuildFromDisk(currentStamp())
            } catch (t: Throwable) {
                Log.e(TAG, "Yeniden derleme başarısız", t)
            }
        }
    }

    // ------------------------------------------------------------------ iç işleyiş

    private fun maybeAutoUpdate() {
        val now = System.currentTimeMillis()
        val retryAt = updPrefs.getLong(KEY_RETRY_AT, 0L)
        if (now < retryAt) {
            scheduleRetry(retryAt - now)
            return
        }
        val last = maxOf(prefs.lastListUpdate, lastSuccessMs)
        if (UpdatePolicy.isDue(last, now, updateIntervalHours)) {
            io.execute {
                try {
                    refreshNow(force = false)
                } catch (t: Throwable) {
                    Log.w(TAG, "Otomatik güncelleme atlandı: ${t.message}")
                }
            }
        }
    }

    /** 앱이 떠 있는 동안만 재시도를 예약한다. 상시 서비스는 두지 않는다. */
    private fun scheduleRetry(delayMs: Long) {
        main.postDelayed({ io.execute { runCatching { refreshNow(force = false) } } }, delayMs)
    }

    private fun refreshNow(force: Boolean): Boolean {
        updating = true
        publish(State.LOADING)
        filtersDir.mkdirs()
        moveRenamedListFiles()
        val intervalMs = updateIntervalHours * 3_600_000L
        var downloaded = 0
        var failed = 0
        val jobs = ArrayList<Pair<String, String>>() // id to url
        for (id in prefs.enabledLists) FilterLists.byId(id)?.let { jobs.add(id to it.url) }
        for (url in prefs.customFilterUrls) {
            if (url.isBlank()) continue
            jobs.add((customListId(url)) to url)
        }
        for ((id, url) in jobs) {
            val target = File(filtersDir, "$id.txt")
            if (!force && target.isFile &&
                System.currentTimeMillis() - target.lastModified() < intervalMs
            ) continue
            try {
                if (download(id, url, target)) downloaded++ else failed++
            } catch (t: Throwable) {
                failed++
                Log.w(TAG, "$id indirilemedi: ${t.message}")
            }
        }
        if (downloaded > 0) prefs.lastListUpdate = System.currentTimeMillis()
        damagedLists = false
        val ok = try {
            rebuildFromDisk(currentStamp())
        } finally {
            updating = false
        }
        if (ok && failed == 0) {
            lastError = false
            updPrefs.edit()
                .putLong(KEY_LAST_SUCCESS, System.currentTimeMillis())
                .putInt(KEY_FAILURES, 0)
                .putLong(KEY_RETRY_AT, 0L)
                .apply()
        } else {
            lastError = true
            val n = updPrefs.getInt(KEY_FAILURES, 0)
            val delay = UpdatePolicy.retryDelayMs(n)
            updPrefs.edit()
                .putInt(KEY_FAILURES, n + 1)
                .putLong(KEY_RETRY_AT, System.currentTimeMillis() + delay)
                .apply()
            scheduleRetry(delay)
        }
        // 상태 변화를 화면에 알린다.
        publish(state)
        // 받기에 실패한 목록이 있으면 성공으로 알리지 않는다 (엔진은 이전 세대로 동작).
        return ok && failed == 0
    }

    /**
     * Motoru diskteki listelerden derler.
     * @return kullanılabilir bir motor kurulduysa true
     */
    private fun rebuildFromDisk(stamp: String): Boolean {
        val sources = ruleSources()
        // 빠른 길 표와 엔진은 같은 세대로 함께 바꾼다 (FIX P2-11). 이전 세대 엔진이 없을 때만(첫 실행)
        // 표를 먼저 써서, 긴 컴파일 동안에도 막는다.
        val preparedHosts = prepareHosts(sources)
        val hostsEarly = !engine.isValid()
        if (hostsEarly) preparedHosts?.let { commitHosts(it) }

        // Süreç derleme sırasında ölürse işaret kalır; [start] onu görüp
        // aynı girdiyle yeniden denemez. Süreç yaşadığı sürece (istisna
        // dahil) işaret kaldırılır.
        prefs.pendingBuildStamp = stamp
        try {
            val built = AdblockEngine.fromFiles(sources.paths, sources.trusted, sources.extra)
            if (built == null) {
                // 실패: 이전 세대(엔진·빠른 길 표)를 그대로 둔다
                if (!hostsEarly) preparedHosts?.first?.delete()
                publish(State.FAILED)
                return false
            }
            if (!hostsEarly) preparedHosts?.let { commitHosts(it) }

            // Serileştirme kurulumdan ÖNCE yapılmalı: [install] tutamacın sahipliğini
            // çalışan motora devreder ve [built] geçersiz hale gelir.
            // Derlenmiş motoru sakla: sonraki açılış saniyeler yerine milisaniye sürer.
            // Yazamazsak damga temizlenir; aksi halde açılışta bayat önbellek
            // güncel sanılıp yüklenirdi.
            val saved = try {
                built.serializeTo(engineFile)
            } catch (t: Throwable) {
                Log.w(TAG, "Motor önbelleğe yazılamadı: ${t.message}")
                false
            }
            prefs.engineStamp = if (saved) stamp else ""

            // Önbellek yazıldıysa motor ondan, eşlenmiş dosyadan yeniden
            // kurulur ve derlenen kopya bırakılır. Yoksa derlemenin yapıldığı
            // oturum boyunca motor 12 MB'lık kendi kopyasını ve derlemeden
            // kalan parçalanmayı taşıyordu (SM-T320: native heap 56 MB;
            // yeniden açılışta 15 MB). Liste güncellemesi 3 günde bir ve her
            // liste ayarı değişikliğinde bu yoldan geçiliyor.
            val mapped = if (saved) AdblockEngine.fromCacheFile(engineFile) else null
            if (mapped != null) {
                built.close()
                loadResources(mapped)
                install(mapped)
            } else {
                loadResources(built)
                install(built)
            }
            publish(State.READY)
            return sources.used > 0
        } finally {
            prefs.pendingBuildStamp = ""
            // Derlemenin geçici yapıları ve (varsa) eski motor serbest
            // bırakıldı; ayırıcı o sayfaları kendiliğinden geri vermiyor.
            releaseFreeMemory()
        }
    }

    /**
     * Yerel ayırıcının elindeki boş sayfaları sisteme iade eder. Derleme ve
     * önbellekten kurulum sonrasında, bir de sistem bellek istediğinde çağrılır.
     */
    fun releaseFreeMemory() {
        if (!NativeAdblock.available) return
        try {
            NativeAdblock.nativeReleaseFreeMemory()
        } catch (_: Throwable) {
            // Eski .so: sembol yok, iade atlanır.
        }
    }

    /**
     * Motorun girdisi: diskteki liste dosyalarının yolları ve küçük ek metin
     * (paket içi başlangıç listesi, kullanıcının elle yazdığı kurallar).
     *
     * Liste metinleri burada okunmaz; yerel taraf dosyaları kendisi okur.
     * Eskiden ~8 MB'lık metin Java yığınında birkaç kez çoğalıyordu.
     */
    private class RuleSources(val paths: Array<String>, val trusted: Int, val extra: String, val used: Int)

    /** 디스크의 목록이 손상됐다고 보고 지운 것이 있으면 true. 다음 기회에 다시 받는다 (AT-13). */
    @Volatile
    private var damagedLists = false

    /**
     * 목록 파일을 쓸 수 있는가. 잘렸거나(너무 작음) 규칙이 아닌 내용(HTML, 쓰레기)이면 지우고 false.
     * 다운로드 때와 같은 기준(UpdatePolicy.suspicion)을 앞 64KB에만 쓴다.
     */
    private fun usable(id: String, f: File): Boolean {
        if (!f.isFile) return false
        // 재컴파일을 늦추지 않도록 앞부분만 본다 (전체 규칙 수·급감 검사는 다운로드 때 이미 했다).
        val bad = if (f.length() <= MIN_LIST_BYTES) "too-small" else {
            val (head, rules) = scanHead(f, 64 * 1024)
            UpdatePolicy.suspicion(head, rules, -1)
        }
        if (bad == null) return true
        Log.w(TAG, "$id 목록 손상으로 보고 버림: $bad")
        f.delete()
        updPrefs.edit().remove(KEY_RULES_PREFIX + id).apply()
        damagedLists = true
        return false
    }

    /** 이름이 바뀐 목록(W28)의 내려받아 둔 파일을 새 이름으로 옮긴다. 다시 받을 때까지 예전 사본을 쓴다. */
    private fun moveRenamedListFiles() {
        for ((old, new) in FilterLists.RENAMED_IDS) {
            val o = File(filtersDir, "$old.txt")
            if (!o.isFile) continue
            val n = File(filtersDir, "$new.txt")
            if (n.exists() || !o.renameTo(n)) o.delete()
        }
    }

    private fun ruleSources(): RuleSources {
        moveRenamedListFiles()
        val paths = ArrayList<String>()
        // 앱이 제공하는 목록을 앞에 둔다: 이것들만 신뢰 권한을 받는다 (명세 10.2).
        for (id in prefs.enabledLists) {
            if (FilterLists.byId(id) == null) continue
            val f = File(filtersDir, "$id.txt")
            if (usable(id, f)) paths.add(f.absolutePath)
        }
        val trusted = paths.size
        for (url in prefs.customFilterUrls) {
            val id = customListId(url)
            val f = File(filtersDir, "$id.txt")
            if (usable(id, f)) paths.add(f.absolutePath)
        }
        val extra = StringBuilder()
        // Paket içindeki başlangıç listesi (2,5 KB): ilk açılışta ağ beklenmeden korur.
        if (paths.isEmpty()) {
            extra.append(app.assets.open(BUNDLED_LIST).bufferedReader().use { it.readText() })
        }
        prefs.customRules.takeIf { it.isNotBlank() }?.let { extra.append('\n').append(it) }
        return RuleSources(paths.toTypedArray(), trusted, extra.toString(), paths.size)
    }

    /**
     * Hızlı yol tablosu yoksa listelerden bir kez üretir. Motor zaten
     * kurulmuş olduğu için aceleye gerek yok; sıradaki işlerin arkasına
     * konur.
     */
    private fun ensureHosts(stamp: String) {
        if (hosts.size > 0 || stamp != prefs.engineStamp) return
        io.execute {
            try {
                val t0 = android.os.SystemClock.elapsedRealtime()
                buildHosts(ruleSources())
                Log.i(
                    TAG,
                    "hızlı yol listelerden üretildi: ${hosts.size} ana bilgisayar, " +
                        "${android.os.SystemClock.elapsedRealtime() - t0} ms"
                )
            } catch (t: Throwable) {
                Log.w(TAG, "Hızlı yol üretilemedi: ${t.message}")
            }
        }
    }

    /**
     * Hızlı yol tablosunu diskten kurar. Damga tutmuyorsa hiçbir şey
     * yapılmaz: tablo birazdan [rebuildFromDisk] içinde yeniden üretilecek.
     */
    private fun loadHostsCache(stamp: String) {
        if (stamp != prefs.engineStamp || !hostsFile.isFile) return
        try {
            val t0 = android.os.SystemClock.elapsedRealtime()
            val table = HostBlocklist.fromBytes(hostsFile.readBytes())
            hosts = table
            Log.i(
                TAG,
                "hızlı yol kuruldu: ${table.size} ana bilgisayar, " +
                    "${android.os.SystemClock.elapsedRealtime() - t0} ms"
            )
        } catch (t: Throwable) {
            Log.w(TAG, "Hızlı yol okunamadı: ${t.message}")
        }
    }

    /** Hızlı yol tablosunu listelerden üretip diske yazar, sonra diskten kurar. */
    private fun buildHosts(sources: RuleSources) {
        prepareHosts(sources)?.let { commitHosts(it) }
    }

    /** 새 세대의 빠른 길 표를 임시 파일에 만든다. 아직 쓰지 않는다 (FIX P2-11). */
    private fun prepareHosts(sources: RuleSources): Pair<File, HostBlocklist>? {
        val tmp = File(hostsFile.path + ".new")
        val ok = try {
            NativeAdblock.available &&
                NativeAdblock.nativeHostsToFile(sources.paths, sources.extra, tmp.absolutePath)
        } catch (t: Throwable) {
            Log.w(TAG, "Hızlı yol üretilemedi: ${t.message}")
            false
        }
        if (!ok) { tmp.delete(); return null }
        return try {
            // ~700 KB; arama tablosu zaten Java tarafında tutuluyor.
            tmp to HostBlocklist.fromBytes(tmp.readBytes())
        } catch (t: Throwable) {
            Log.w(TAG, "Hızlı yol okunamadı: ${t.message}")
            tmp.delete()
            null
        }
    }

    private fun commitHosts(prepared: Pair<File, HostBlocklist>) {
        val (tmp, table) = prepared
        if (!tmp.renameTo(hostsFile)) { hostsFile.delete(); tmp.renameTo(hostsFile) }
        hosts = table
    }

    private fun install(built: AdblockEngine) {
        val current = engine
        if (current.isValid()) current.swap(built) else engine = built
        // Eski motorun kararları artık geçerli olmayabilir.
        decisions.clear()
    }

    /**
     * Listeyi indirip [target]'a yazar (임시 파일 -> 검증 -> 교체). Gövde satır satır
     * doğrudan dosyaya akar. HTML 오류 페이지, 규칙 0개, 규칙 수 급감은 의심 결과로 보고
     * 기존 파일을 유지한다 (명세 10.4).
     *
     * @return yeni liste yerine konduysa true
     */
    private fun download(id: String, url: String, target: File): Boolean {
        val tmp = File(target.path + ".part")
        try {
            val budget = DownloadBudget(
                UpdatePolicy.MAX_LIST_BYTES,
                System.currentTimeMillis() + UpdatePolicy.LIST_DEADLINE_MS
            )
            tmp.bufferedWriter().use { out -> fetchInto(url, out, 0, budget) }
            if (tmp.length() <= MIN_LIST_BYTES) return false
            val (head, rules) = scan(tmp)
            val previous = updPrefs.getInt(KEY_RULES_PREFIX + id, -1)
            val why = UpdatePolicy.suspicion(head, rules, previous)
            if (why != null) {
                Log.w(TAG, "$id 의심 결과 거부: $why (규칙 $rules, 이전 $previous)")
                return false
            }
            if (!tmp.renameTo(target)) return false
            updPrefs.edit().putInt(KEY_RULES_PREFIX + id, rules).apply()
            return true
        } finally {
            if (tmp.exists()) tmp.delete()
        }
    }

    /** 파일 앞부분과 규칙 줄 수를 스트리밍으로 센다. */
    /** [scan]과 같되 앞 [limit]자만 읽는다. */
    private fun scanHead(f: File, limit: Int): Pair<String, Int> {
        val buf = CharArray(limit)
        val len = f.bufferedReader().use { r ->
            var off = 0
            while (off < limit) { val k = r.read(buf, off, limit - off); if (k < 0) break; off += k }
            off
        }
        val text = String(buf, 0, len)
        val lines = text.split('\n').let { if (len == limit) it.dropLast(1) else it }
        return text.take(1024) to lines.count { UpdatePolicy.isRuleLine(it) }
    }

    private fun scan(f: File): Pair<String, Int> {
        var head = ""
        var n = 0
        f.bufferedReader().useLines { lines ->
            val sb = StringBuilder()
            for (line in lines) {
                if (sb.length < 1024) sb.append(line).append('\n')
                if (UpdatePolicy.isRuleLine(line)) n++
            }
            head = sb.toString()
        }
        return head to n
    }

    /**
     * `!#include <dosya>` yönergelerini çözerek listeyi [out]'a yazar.
     * uBlock Origin'in ana listesi içeriğinin çoğunu bu şekilde parçalara
     * ayırdığı için, çözülmezse listenin neredeyse tamamı kaybolur.
     */
    private fun fetchInto(url: String, out: java.io.Writer, depth: Int, budget: DownloadBudget) {
        val base = url.substringBeforeLast('/', "")
        httpGet(url, budget) { reader ->
            reader.lineSequence().forEach { line ->
                if (line.startsWith("!#include ") && depth < MAX_INCLUDE_DEPTH) {
                    val rel = line.removePrefix("!#include ").trim()
                    if (rel.isEmpty() || rel.contains("..") || base.isEmpty()) return@forEach
                    try {
                        fetchInto("$base/$rel", out, depth + 1, budget)
                    } catch (t: Throwable) {
                        Log.w(TAG, "include alınamadı: $rel (${t.message})")
                    }
                } else {
                    out.write(line)
                    out.write('\n'.code)
                }
            }
        }
    }

    /**
     * 연결 10초, 목록당 전체 60초, 리다이렉트 5회, 목록당 10MiB.
     * HTTPS에서 HTTP로 내려가는 리다이렉트는 거부한다. 잘못된 인증서는 기본 검증이 거부한다.
     */
    private fun httpGet(url: String, budget: DownloadBudget, body: (java.io.BufferedReader) -> Unit) {
        var current = url
        var redirects = 0
        while (true) {
            if (!current.startsWith("https://")) throw IOException("HTTPS only: $current")
            val conn = URL(current).openConnection() as HttpURLConnection
            conn.connectTimeout = UpdatePolicy.CONNECT_TIMEOUT_MS
            conn.readTimeout = UpdatePolicy.CONNECT_TIMEOUT_MS * 3
            conn.instanceFollowRedirects = false
            conn.setRequestProperty("Accept-Encoding", "gzip")
            conn.setRequestProperty("User-Agent", "QTieBrowser-FilterUpdate")
            try {
                val code = conn.responseCode
                if (code in 300..399 && code != 304) {
                    val loc = conn.getHeaderField("Location") ?: throw IOException("redirect without Location")
                    if (++redirects > UpdatePolicy.MAX_REDIRECTS) throw IOException("too many redirects")
                    val next = URL(URL(current), loc).toString()
                    if (!next.startsWith("https://")) throw IOException("redirect downgrade to HTTP")
                    current = next
                    continue
                }
                if (code !in 200..299) error("HTTP $code")
                val raw = conn.inputStream
                val stream = if (conn.contentEncoding?.contains("gzip", true) == true) GZIPInputStream(raw) else raw
                LimitedInput(stream, budget).bufferedReader().use(body)
                return
            } finally {
                conn.disconnect()
            }
        }
    }

    /** 목록 하나의 바이트 상한과 전체 시간 상한. include 하위 파일도 같은 예산을 쓴다. */
    private class DownloadBudget(var bytesLeft: Long, val deadlineMs: Long)

    private class LimitedInput(private val inner: java.io.InputStream, private val b: DownloadBudget) :
        java.io.InputStream() {
        private fun check() {
            if (System.currentTimeMillis() > b.deadlineMs) throw IOException("list deadline exceeded")
            if (b.bytesLeft < 0) throw IOException("list too large")
        }

        override fun read(): Int {
            check()
            val r = inner.read()
            if (r >= 0) b.bytesLeft--
            return r
        }

        override fun read(buf: ByteArray, off: Int, len: Int): Int {
            check()
            val r = inner.read(buf, off, len)
            if (r > 0) b.bytesLeft -= r
            check()
            return r
        }

        override fun close() = inner.close()
    }

    /** Motorun hangi girdiden derlendiğini özetler; değişirse önbellek geçersizdir. */
    private fun currentStamp(): String {
        val sb = StringBuilder(ENGINE_FORMAT)
        for (id in prefs.enabledLists.sorted()) {
            val f = File(filtersDir, "$id.txt")
            sb.append('|').append(id).append(':').append(f.length()).append('@').append(f.lastModified())
        }
        for (url in prefs.customFilterUrls.sorted()) {
            val id = customListId(url)
            val f = File(filtersDir, "$id.txt")
            sb.append('|').append(id).append(':').append(f.length()).append('@').append(f.lastModified())
        }
        sb.append("|customRules:").append(prefs.customRules.hashCode())
        sb.append("|resources:").append(resourcesVersion)
        return sb.toString()
    }

    // ------------------------------------------------------- scriptlet 리소스 (명세 10.2)

    private val resourcesFile = File(app.filesDir, "adblock-resources.json")
    private val resourcesVersionFile = File(app.filesDir, "adblock-resources.version")

    /** assets의 모음 해시 (`tools/scriptlets/build.mjs`가 쓴다). 엔진 캐시 키에 들어간다. */
    private val resourcesVersion: String by lazy {
        try {
            app.assets.open(RESOURCES_VERSION_ASSET).bufferedReader().use { it.readText().trim() }
        } catch (_: Throwable) {
            ""
        }
    }

    /** assets의 모음을 파일로 꺼낸다(네이티브가 경로로 읽어 Java 힙을 거치지 않게). 버전이 같으면 그대로. */
    private fun resourcesPath(): String? {
        if (resourcesVersion.isEmpty()) return null
        try {
            val have = if (resourcesVersionFile.isFile) resourcesVersionFile.readText().trim() else ""
            if (have != resourcesVersion || !resourcesFile.isFile) {
                val tmp = File(resourcesFile.path + ".part")
                app.assets.open(RESOURCES_ASSET).use { input -> tmp.outputStream().use { input.copyTo(it) } }
                if (!tmp.renameTo(resourcesFile)) {
                    resourcesFile.delete()
                    if (!tmp.renameTo(resourcesFile)) return null
                }
                resourcesVersionFile.writeText(resourcesVersion)
            }
            return resourcesFile.absolutePath
        } catch (t: Throwable) {
            Log.w(TAG, "scriptlet 모음을 꺼내지 못함: ${t.message}")
            return null
        }
    }

    /** 공유 전 엔진에 리소스를 넣는다. 실패해도 요청 차단·요소 숨김은 동작한다. */
    private fun loadResources(e: AdblockEngine) {
        val path = resourcesPath() ?: return
        val ok = try { e.loadResourcesFile(path) } catch (t: Throwable) { false }
        if (!ok) Log.w(TAG, "scriptlet 모음 적재 실패") else Log.i(TAG, "scriptlet 모음 적재: $path")
    }

    companion object {
        /** 사용자가 더한 목록 주소의 id. 저장된 캐시 파일 이름과 화면 표시가 같은 값을 쓴다. */
        fun customListId(url: String): String = "custom_" + url.hashCode().toUInt().toString(16)

        private const val TAG = "Adblock"
        private const val RESOURCES_ASSET = "adblock/resources.json"
        private const val RESOURCES_VERSION_ASSET = "adblock/resources.version"

        /** Ana iş parçacığından düşük öncelikli, tek iş parçacıklı havuz. */
        private fun background(name: String, priority: Int) =
            Executors.newSingleThreadExecutor { r ->
                Thread({
                    Process.setThreadPriority(priority)
                    r.run()
                }, name).apply { isDaemon = true }
            }

        /**
         * Serileştirme biçimi değişirse artırılır; eski önbellekleri geçersiz kılar.
         * v2: adblock 0.13 (FlatBuffers); 0.10'un `engine.bin`'i okunamaz.
         * v3: adblock 0.13.6 — veri biçimi 8 → 9 (`$to=` kovaları). Eski
         *     dosya zaten reddedilirdi; damga değişince 11 MB boşuna okunup
         *     çözülmeye çalışılmaz, motor doğrudan bir kez yeniden derlenir.
         * v4: dosyanın başında 3 bayt dolgu; motor dosyayı kopyalamadan
         *     eşleyerek kullanır (bkz. lib.rs `nativeFromCacheFile`).
         */
        private const val ENGINE_FORMAT = "v4"

        private const val BUNDLED_LIST = "default_filters.txt"
        private const val KEY_INTERVAL_H = "interval_hours"
        private const val KEY_LAST_SUCCESS = "last_success"
        private const val KEY_FAILURES = "failures"
        private const val KEY_RETRY_AT = "retry_at"
        private const val KEY_RULES_PREFIX = "rules_"
        private const val MIN_LIST_BYTES = 256

        /** Bir liste kendi içinde başka listeleri çağırabilir; döngüye karşı sınır. */
        private const val MAX_INCLUDE_DEPTH = 3

        @Volatile
        private var instance: AdblockService? = null

        fun get(context: Context): AdblockService =
            instance ?: synchronized(this) {
                instance ?: AdblockService(context).also { instance = it }
            }
    }
}

/** 갱신 상태 (명세 10.4). */
enum class UpdateStatus { NOT_READY, UPDATING, READY, STALE, ERROR }

/** 갱신 정책의 순수 로직. Android에 의존하지 않아 JVM 단위 시험이 가능하다. */
object UpdatePolicy {
    const val DEFAULT_HOURS = 24
    const val MIN_HOURS = 6
    const val MAX_HOURS = 168
    const val CONNECT_TIMEOUT_MS = 10_000
    const val LIST_DEADLINE_MS = 60_000L
    const val MAX_REDIRECTS = 5
    const val MAX_LIST_BYTES = 10L * 1024 * 1024

    private const val HOUR_MS = 3_600_000L

    /** 이 비율 미만으로 줄면 급감으로 본다. */
    private const val DROP_RATIO = 0.5

    /** 이전 규칙 수가 이보다 작으면 급감 판정을 하지 않는다(작은 목록의 변동). */
    private const val DROP_MIN_PREVIOUS = 100

    fun clampHours(h: Int): Int = h.coerceIn(MIN_HOURS, MAX_HOURS)

    /** 실패 횟수(0부터)에 따른 재시도 간격: 1시간, 6시간, 24시간(이후 계속 24시간). */
    fun retryDelayMs(failures: Int): Long = when {
        failures <= 0 -> 1 * HOUR_MS
        failures == 1 -> 6 * HOUR_MS
        else -> 24 * HOUR_MS
    }

    fun isDue(lastMs: Long, nowMs: Long, hours: Int): Boolean =
        nowMs - lastMs > clampHours(hours) * HOUR_MS

    /** 주석(`!`)·헤더(`[`)·빈 줄이 아닌 줄. `#` 단독 주석도 제외하되 `##`, `#@#`, `#?#` 규칙은 센다. */
    fun isRuleLine(line: String): Boolean {
        val t = line.trim()
        if (t.isEmpty()) return false
        val c = t[0]
        if (c == '!' || c == '[') return false
        if (c == '#' && !t.startsWith("##") && !t.startsWith("#@#") && !t.startsWith("#?#")) return false
        return true
    }

    fun looksLikeHtml(head: String): Boolean {
        val h = head.trimStart().take(512).lowercase()
        return h.startsWith("<!doctype html") || h.startsWith("<html") || h.startsWith("<head") ||
            h.startsWith("<body") || (h.startsWith("<") && "<html" in h)
    }

    /** 의심 결과면 사유 문자열, 정상이면 null. [previousRules]가 음수면 이전 값 없음. */
    fun suspicion(head: String, rules: Int, previousRules: Int): String? = when {
        looksLikeHtml(head) -> "html"
        rules <= 0 -> "zero-rules"
        previousRules >= DROP_MIN_PREVIOUS && rules < previousRules * DROP_RATIO -> "sharp-drop"
        else -> null
    }

    fun status(
        updating: Boolean,
        engineReady: Boolean,
        engineFailed: Boolean,
        lastError: Boolean,
        lastSuccessMs: Long,
        nowMs: Long,
        intervalHours: Int
    ): UpdateStatus = when {
        updating -> UpdateStatus.UPDATING
        engineFailed && !engineReady -> UpdateStatus.ERROR
        !engineReady -> UpdateStatus.NOT_READY
        lastError || (lastSuccessMs > 0 && isDue(lastSuccessMs, nowMs, intervalHours)) -> UpdateStatus.STALE
        else -> UpdateStatus.READY
    }
}
