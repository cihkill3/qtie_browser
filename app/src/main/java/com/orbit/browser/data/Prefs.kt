package com.orbit.browser.data

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import com.orbit.browser.adblock.FilterLists
import com.orbit.browser.browser.command.Command
import java.util.HashSet

/** Tüm ayarlar tek bir SharedPreferences dosyasında; ekstra bağımlılık yok. */
class Prefs(context: Context) {

    private val sp: SharedPreferences =
        context.applicationContext.getSharedPreferences("orbit", Context.MODE_PRIVATE)
            .also { Hot.attach(it) }

    /** Сессии открытых вкладок — отдельный файл вне облачного бэкапа. */
    private val spSession: SharedPreferences =
        context.applicationContext.getSharedPreferences("orbit_session", Context.MODE_PRIVATE)

    /**
     * Android 자동 백업·기기 이전에 넣지 않는 설정 (W27). 상위 프록시 주소(사용자·암호가 들 수 있다), 직접 넣은 보안 DNS 주소,
     * 보호 연결 사이트 목록. 백업 규칙(res/xml/backup_rules.xml, data_extraction_rules.xml)은 orbit.xml만 포함하므로
     * 이 파일은 빠진다. 사용자가 직접 내보내는 백업 파일에는 전과 같이 들어간다.
     */
    private val spPrivate: SharedPreferences =
        context.applicationContext.getSharedPreferences("orbit_private", Context.MODE_PRIVATE)

    init {
        // 예전 판이 orbit.xml에 두던 값을 한 번 옮긴다. 옮긴 것을 먼저 저장하고 나서 원래 자리에서 지운다.
        if (PRIVATE_KEYS.any { sp.contains(it) }) {
            synchronized(LOCK) {
                val moved = PRIVATE_KEYS.filter { sp.contains(it) }
                if (moved.isNotEmpty()) {
                    spPrivate.edit(commit = true) { for (k in moved) putString(k, sp.getString(k, "")) }
                    sp.edit { for (k in moved) remove(k) }
                }
            }
        }
        // W26 배포판 기본값: 새 설치에만 쓴다. 이미 쓰던 설치는 값을 저장한 적 없는 설정이 새 기본값으로 바뀌지 않게,
        // 예전 기본값을 그대로 적어 고정한다(한 번). 새 설치는 첫 실행 안내와 로컬 페이지 기본 항목을 예약한다.
        synchronized(LOCK) {
            if (!sp.contains(KEY_DEFAULTS_V26)) {
                val fresh = sp.all.isEmpty()
                sp.edit {
                    if (fresh) {
                        putBoolean(KEY_GUIDE_PENDING, true)
                        putBoolean(KEY_SEED_LOCAL_PENDING, true)
                    } else {
                        for ((k, v) in OLD_DEFAULTS_V26) {
                            if (sp.contains(k)) continue
                            when (v) {
                                is Boolean -> putBoolean(k, v)
                                is Int -> putInt(k, v)
                                is String -> putString(k, v)
                            }
                        }
                    }
                    putBoolean(KEY_DEFAULTS_V26, true)
                }
            }
        }
        // Новые defaultOn-списки каталога на уже установленной версии
        // не включены: набор сохранён в SharedPreferences. Одноразово
        // объединяем его с дефолтным набором, чтобы пользователь не
        // потерял свой выбор при обновлении.
        if (!sp.getBoolean(KEY_LISTS_MIGRATED_V2, false)) {
            val merged = HashSet(enabledLists)
            merged.addAll(FilterLists.defaultIds)
            sp.edit {
                putStringSet(KEY_LISTS, merged)
                putBoolean(KEY_LISTS_MIGRATED_V2, true)
            }
        }
        // 2.5'in yukarıdaki göçü AdGuard Base ve Tracking'i herkese ekledi;
        // ikisi motor derlemesini 1 GB'lık cihazda OOM'a sürüklüyordu (bkz.
        // FilterLists). Bir kez geri alınır — 2.5'ten önce bu listeler
        // katalogda yoktu, yani etkin olmaları neredeyse her zaman göçten.
        // İsteyen Ayarlar'dan yeniden açabilir.
        if (!sp.getBoolean(KEY_LISTS_MIGRATED_V3, false)) {
            sp.edit {
                putStringSet(KEY_LISTS, enabledLists - FilterLists.withdrawnDefaults)
                putBoolean(KEY_LISTS_MIGRATED_V3, true)
            }
        }
        // 명세 10.3 (D-05): YouTube scriptlet 규칙이 든 uBlock 목록은 기본 끔, List-KR 기본 켬.
        // 이전 판이 켜 둔 값을 한 번 바로잡는다. 사용자는 필터 설정에서 다시 켤 수 있다.
        if (!sp.getBoolean(KEY_LISTS_MIGRATED_V4, false)) {
            sp.edit {
                putStringSet(KEY_LISTS, enabledLists - setOf("ubo-filters", "ubo-privacy", "ubo-quick-fixes") + "list-kr")
                putBoolean(KEY_LISTS_MIGRATED_V4, true)
            }
        }
        // W28: 보강 목록의 id가 바뀌었다(qrbit-mobile-extra → qtie-mobile-extra). 켜 둔 선택을 새 id로 옮긴다(한 번).
        if (!sp.getBoolean(KEY_LISTS_MIGRATED_V5, false)) {
            sp.edit {
                if (sp.contains(KEY_LISTS)) putStringSet(KEY_LISTS, FilterLists.currentIds(enabledLists))
                putBoolean(KEY_LISTS_MIGRATED_V5, true)
            }
        }
        // Старые турбо-исключения → пер-сайт профили (cv/anim выключены,
        // как раньше делало исключение); иначе дефолт — chatgpt.com.
        if (!sp.getBoolean(KEY_SITE_OVERRIDES_V2, false)) {
            val old = sp.getStringSet(KEY_TURBO_EXCLUDED, null)
            val profiles = mutableMapOf<String, Map<String, Boolean>>()
            if (old != null) {
                for (h in old) profiles[h] = mapOf(FEATURE_CV to false, FEATURE_ANIM to false)
            }
            if (profiles.isEmpty()) {
                profiles["chatgpt.com"] = mapOf(FEATURE_CV to false, FEATURE_ANIM to false)
            }
            sp.edit {
                putStringSet(
                    KEY_SITE_OVERRIDES,
                    profiles.map { (h, f) ->
                        "$h=${f.map { (k, b) -> "$k:${if (b) 1 else 0}" }.joinToString(",")}"
                    }.toSet()
                )
                putBoolean(KEY_SITE_OVERRIDES_V2, true)
                remove(KEY_TURBO_EXCLUDED)
            }
        }
    }

    // ------------------------------------------------------------- arama / açılış

    var searchEngine: String
        get() = sp.getString(KEY_SEARCH, DEFAULT_SEARCH)!!
        set(v) = sp.edit { putString(KEY_SEARCH, v) }

    var searchSuggestions: Boolean
        get() = sp.getBoolean(KEY_SEARCH_SUGGESTIONS, false)
        set(v) = sp.edit { putBoolean(KEY_SEARCH_SUGGESTIONS, v) }

    var homePage: String
        get() = sp.getString(KEY_HOME, HOME_URL)!!
        set(v) = sp.edit { putString(KEY_HOME, v) }

    // -------------------------------------------------------------------- gizlilik

    var javaScriptEnabled: Boolean
        get() = sp.getBoolean(KEY_JS, true)
        set(v) = sp.edit { putBoolean(KEY_JS, v) }

    var blockThirdPartyCookies: Boolean
        get() = sp.getBoolean(KEY_3P_COOKIES, true)
        set(v) = sp.edit { putBoolean(KEY_3P_COOKIES, v) }

    var doNotTrack: Boolean
        get() = sp.getBoolean(KEY_DNT, true)
        set(v) = sp.edit { putBoolean(KEY_DNT, v) }

    /**
     * Google Safe Browsing. Kapatmak gezinme gecikmesini düşürür (her adres
     * için yapılan denetim kalkar) ama kötü amaçlı site uyarısı da kalkar.
     */
    var safeBrowsing: Boolean
        get() = sp.getBoolean(KEY_SAFE_BROWSING, true)
        set(v) = sp.edit { putBoolean(KEY_SAFE_BROWSING, v) }

    var saveHistory: Boolean
        get() = sp.getBoolean(KEY_HISTORY, true)
        set(v) = sp.edit { putBoolean(KEY_HISTORY, v) }

    var clearOnExit: Boolean
        get() = sp.getBoolean(KEY_CLEAR_EXIT, false)
        set(v) = sp.edit { putBoolean(KEY_CLEAR_EXIT, v) }

    /** 종료할 때 지울 항목 (W34, [BrowsingData.Item]의 key를 쉼표로). 기본은 W34 전과 같은 기록·쿠키·캐시. */
    var clearExitItems: String
        get() = sp.getString(KEY_CLEAR_EXIT_ITEMS, null) ?: BrowsingData.Item.format(BrowsingData.DEFAULT_EXIT)
        set(v) = sp.edit { putString(KEY_CLEAR_EXIT_ITEMS, v) }

    // ------------------------------------------------------------------ engelleme

    // Bu üçü istek başına okunur; değerleri [Hot] içinde bellekte tutulur.

    var adBlockEnabled: Boolean
        get() = Hot.adBlock
        set(v) {
            Hot.adBlock = v
            sp.edit { putBoolean(KEY_ADBLOCK, v) }
        }

    var cosmeticFiltering: Boolean
        get() = Hot.cosmetic
        set(v) {
            Hot.cosmetic = v
            sp.edit { putBoolean(KEY_COSMETIC, v) }
        }

    /** DOM taramasına dayalı genel kozmetik filtreleme (uBO'nun yaptığı gibi). */
    var genericCosmetic: Boolean
        get() = Hot.generic
        set(v) {
            Hot.generic = v
            sp.edit { putBoolean(KEY_GENERIC_COSMETIC, v) }
        }

    var enabledLists: Set<String>
        get() = sp.getStringSet(KEY_LISTS, null) ?: FilterLists.defaultIds
        set(v) = sp.edit { putStringSet(KEY_LISTS, v) }

    var customRules: String
        get() = sp.getString(KEY_CUSTOM_RULES, "")!!
        set(v) = sp.edit { putString(KEY_CUSTOM_RULES, v) }

    var customFilterUrls: Set<String>
        get() = sp.getStringSet(KEY_CUSTOM_URLS, null) ?: emptySet()
        set(v) = sp.edit { putStringSet(KEY_CUSTOM_URLS, v) }

    var lastListUpdate: Long
        get() = sp.getLong(KEY_LAST_UPDATE, 0L)
        set(v) = sp.edit { putLong(KEY_LAST_UPDATE, v) }

    var engineStamp: String
        get() = sp.getString(KEY_STAMP, "")!!
        set(v) = sp.edit { putString(KEY_STAMP, v) }

    /**
     * Başlayıp bitmeyen motor derlemesinin girdi damgası. Derleme süreci
     * öldürürse (OOM) açılışta aynı girdiyle yeniden denenmesin diye
     * derlemeden önce **eşzamanlı** yazılır, bitince silinir.
     */
    var pendingBuildStamp: String
        get() = sp.getString(KEY_PENDING_BUILD, "")!!
        set(v) = sp.edit(commit = true) { putString(KEY_PENDING_BUILD, v) }

    var blockedCount: Long
        get() = sp.getLong(KEY_BLOCKED, 0L)
        set(v) = sp.edit { putLong(KEY_BLOCKED, v) }

    // --------------------------------------------------------- site bazlı izin listesi

    fun isAllowlisted(host: String): Boolean =
        host.isNotEmpty() && Hot.allowlist.contains(host)

    /** 광고 차단 예외 사이트를 모두 지운다 (W34: 사용 기록 삭제의 "사이트별 설정"). */
    fun clearAllowlist() {
        Hot.allowlist = emptySet()
        sp.edit { putStringSet(KEY_ALLOWLIST, emptySet()) }
    }

    fun setAllowlisted(host: String, allowed: Boolean) {
        if (host.isEmpty()) return
        val set = HashSet(Hot.allowlist)
        if (allowed) set.add(host) else set.remove(host)
        Hot.allowlist = set
        sp.edit { putStringSet(KEY_ALLOWLIST, set) }
    }

    // -------------------------------------------------------------------- görünüm

    /** 0 = sistem, 1 = açık, 2 = koyu */
    var theme: Int
        get() = sp.getInt(KEY_THEME, 0)
        set(v) = sp.edit { putInt(KEY_THEME, v) }

    /** Sayfayı WebView'in karanlık moduyla zorla koyult. */
    var forceDarkWeb: Boolean
        get() = sp.getBoolean(KEY_FORCE_DARK, false)
        set(v) = sp.edit { putBoolean(KEY_FORCE_DARK, v) }

    /** 1 GB RAM'de aynı anda canlı tutulacak WebView sayısı. */
    var liveTabLimit: Int
        get() = sp.getInt(KEY_LIVE_TABS, DEFAULT_LIVE_TABS).let { if (it in 1..8) it else DEFAULT_LIVE_TABS }
        set(v) = sp.edit { putInt(KEY_LIVE_TABS, v) }

    var blockImages: Boolean
        get() = sp.getBoolean(KEY_BLOCK_IMAGES, false)
        set(v) = sp.edit { putBoolean(KEY_BLOCK_IMAGES, v) }

    /** Базовый пакет оптимизации: lazy-картинки, async-декод, приоритет рендерера. */
    var optimizations: Boolean
        get() = sp.getBoolean(KEY_OPTIMIZATIONS, true)
        set(v) = sp.edit { putBoolean(KEY_OPTIMIZATIONS, v) }

    /** Турбо-пакет: агрессивные оптимизации, могут ломать отдельные функции сайтов. */
    var turboPack: Boolean
        get() = sp.getBoolean(KEY_TURBO_PACK, false)
        set(v) = sp.edit { putBoolean(KEY_TURBO_PACK, v) }

    /** Турбо: не рендерить секции вне экрана (content-visibility). */
    var turboContentVis: Boolean
        get() = sp.getBoolean(KEY_TURBO_CONTENT_VIS, true)
        set(v) = sp.edit { putBoolean(KEY_TURBO_CONTENT_VIS, v) }

    /** Турбо: отключить CSS-анимации и переходы. */
    var turboNoAnim: Boolean
        get() = sp.getBoolean(KEY_TURBO_NO_ANIM, true)
        set(v) = sp.edit { putBoolean(KEY_TURBO_NO_ANIM, v) }

    /** Турбо: отдавать популярные CDN-библиотеки из локального кэша. */
    var turboLibCache: Boolean
        get() = sp.getBoolean(KEY_TURBO_LIB_CACHE, true)
        set(v) = sp.edit { putBoolean(KEY_TURBO_LIB_CACHE, v) }

    /** GPU-облегчение (тени/blur/fixed-фоны выключены) — глобально, вне турбо. */
    var gpuEase: Boolean
        get() = sp.getBoolean(KEY_GPU_EASE, false)
        set(v) = sp.edit { putBoolean(KEY_GPU_EASE, v) }

    /**
     * Пер-сайт профили оптимизации: host → опция→значение (только отличия от
     * глобальных). Опции: base, cv, anim, gpu, lib.
     */
    var siteOverrides: Map<String, Map<String, Boolean>>
        // Ayrıştırılmış harita [Hot] içinde tutulur: eskiden her okumada
        // StringSet çözülüp yeni harita kuruluyordu ve bu, `LibCache`
        // üzerinden **her ağ isteğinde** tekrarlanıyordu.
        get() = Hot.siteOverrides
        set(v) {
            // 바로 읽는 쪽이 옛 값을 보지 않게 캐시도 먼저 바꾼다 (W21 M-7: 메인 스레드 밖에서 쓰면 알림이 늦게 와 한동안 옛 값이었다)
            Hot.siteOverrides = v
            sp.edit {
                putStringSet(
                    KEY_SITE_OVERRIDES,
                    v.map { (h, f) ->
                        "$h=${f.map { (k, b) -> "$k:${if (b) 1 else 0}" }.joinToString(",")}"
                    }.toSet()
                )
            }
        }

    /** 페이지 안 이동을 새로 불러오기로 바꾸는 사이트(명세 5.15). */
    fun spaReloadHosts(): Set<String> = siteOverrides.filterValues { it[FEATURE_SPA_RELOAD] == true }.keys

    /** 사이트 하나의 "페이지 안 이동 새로 불러오기"를 켜고 끈다. 다른 사이트 설정은 그대로 둔다. */
    fun setSpaReload(host: String, on: Boolean) {
        val ov = siteOverrides.toMutableMap()
        val f = (ov[host] ?: emptyMap()).toMutableMap()
        if (on) f[FEATURE_SPA_RELOAD] = true else f.remove(FEATURE_SPA_RELOAD)
        if (f.isEmpty()) ov.remove(host) else ov[host] = f
        siteOverrides = ov
    }

    /** Эффективное значение опции для хоста: профиль сайта ?: глобальное. */
    fun effectiveFeature(host: String, feature: String, global: Boolean): Boolean {
        return siteOverrides[host]?.get(feature) ?: global
    }

    /**
     * Yerel kütüphane önbelleği herhangi bir yerde (küresel ya da bir site
     * profilinde) açık mı? İstek yolunda önce buna bakılır; kapalıysa
     * adres hiç incelenmez. Değer [Hot] içinde hazır tutulur.
     */
    val libCacheAnywhere: Boolean get() = Hot.libCacheAnywhere

    /**
     * Kullanıcının başlangıç ekranına elle eklediği kısayollar. Izgarada
     * geçmişten türeyenlerden **önce** ve buradaki sırayla görünürler.
     *
     * Sıra korunmalı olduğu için `StringSet` (sırasız) değil, satır başına
     * bir kayıt tutan tek metin kullanılır: `adres \t başlık`. Başlıktaki
     * ayraç karakterleri yazarken boşluğa çevrilir.
     */
    var pinnedShortcuts: List<BrowserDb.Entry>
        get() {
            val raw = sp.getString(KEY_PINNED_SHORTCUTS, "").orEmpty()
            if (raw.isEmpty()) return emptyList()
            val out = ArrayList<BrowserDb.Entry>()
            for (line in raw.split('\n')) {
                val tab = line.indexOf('\t')
                if (tab <= 0) continue
                out.add(BrowserDb.Entry(line.substring(0, tab), line.substring(tab + 1)))
            }
            return out
        }
        set(v) = sp.edit {
            putString(
                KEY_PINNED_SHORTCUTS,
                v.joinToString("\n") { "${it.url.clean()}\t${it.title.clean()}" }
            )
        }

    /**
     * Başlangıç ekranından kaldırılan siteler (ana bilgisayar adıyla).
     * Geçmiş silinmez; site yalnızca ızgarada görünmez — aksi hâlde
     * kaldırılan site bir sonraki ziyarette geri gelirdi.
     */
    var hiddenShortcutHosts: Set<String>
        get() = sp.getStringSet(KEY_HIDDEN_SHORTCUTS, null) ?: emptySet()
        set(v) = sp.edit { putStringSet(KEY_HIDDEN_SHORTCUTS, HashSet(v)) }

    /** Izgarayı fabrika hâline döndürür: elle eklenenler ve gizlenenler silinir. */
    fun resetHomeShortcuts() = sp.edit {
        remove(KEY_PINNED_SHORTCUTS)
        remove(KEY_HIDDEN_SHORTCUTS)
    }

    private fun String.clean() = replace('\n', ' ').replace('\t', ' ').trim()

    var restoreTabs: Boolean
        get() = sp.getBoolean(KEY_RESTORE_TABS, true)
        set(v) = sp.edit { putBoolean(KEY_RESTORE_TABS, v) }

    var savedSession: String
        // URI открытых вкладок — приватность: отдельный SharedPreferences,
        // который не попадает в облачный бэкап и перенос (см. backup_rules).
        get() = spSession.getString(KEY_SAVED_SESSION, "")!!
        set(v) = spSession.edit { putString(KEY_SAVED_SESSION, v) }

    // ------------------------------------------------- 새 브라우저 설정 (명세 8장)
    //
    // 잘못 저장된 값(범위 밖, 모르는 명령 ID)은 읽을 때 기본값으로 되돌린다.

    var showTabStrip: Boolean
        get() = sp.getBoolean(KEY_SHOW_TAB_STRIP, true)
        set(v) = sp.edit { putBoolean(KEY_SHOW_TAB_STRIP, v) }

    /** 상단 크기 단계 0~3 (5.3). */
    var topSizeLevel: Int
        get() = sp.getInt(KEY_TOP_SIZE_LEVEL, DEFAULT_SIZE_LEVEL).inRangeOr(SIZE_LEVEL_RANGE, DEFAULT_SIZE_LEVEL)
        set(v) = sp.edit { putInt(KEY_TOP_SIZE_LEVEL, v.inRangeOr(SIZE_LEVEL_RANGE, DEFAULT_SIZE_LEVEL)) }

    /** 하단바 크기 단계 0~3 (5.3). */
    var bottomSizeLevel: Int
        get() = sp.getInt(KEY_BOTTOM_SIZE_LEVEL, DEFAULT_BOTTOM_SIZE_LEVEL).inRangeOr(SIZE_LEVEL_RANGE, DEFAULT_BOTTOM_SIZE_LEVEL)
        set(v) = sp.edit { putInt(KEY_BOTTOM_SIZE_LEVEL, v.inRangeOr(SIZE_LEVEL_RANGE, DEFAULT_BOTTOM_SIZE_LEVEL)) }

    var showBottomBar: Boolean
        get() = sp.getBoolean(KEY_SHOW_BOTTOM_BAR, true)
        set(v) = sp.edit { putBoolean(KEY_SHOW_BOTTOM_BAR, v) }

    /** 켜면 하단바는 자동 숨김에서 빠진다. */
    var bottomBarFixed: Boolean
        get() = sp.getBoolean(KEY_BOTTOM_BAR_FIXED, false)
        set(v) = sp.edit { putBoolean(KEY_BOTTOM_BAR_FIXED, v) }

    var topAutoHide: Boolean
        get() = sp.getBoolean(KEY_TOP_AUTO_HIDE, true)
        set(v) = sp.edit { putBoolean(KEY_TOP_AUTO_HIDE, v) }

    /** 뒤로 갈 기록이 없을 때 탭을 닫는다. */
    var backClosesTab: Boolean
        get() = sp.getBoolean(KEY_BACK_CLOSES_TAB, true)
        set(v) = sp.edit { putBoolean(KEY_BACK_CLOSES_TAB, v) }

    /** 하단바 메인 줄 명령 ID (1~8개, 5.6). 잘못되면 기본 줄. */
    var bottomMainActions: List<String>
        get() = readActions(KEY_BOTTOM_MAIN)?.takeIf { it.isNotEmpty() } ?: DEFAULT_BOTTOM_MAIN
        set(v) = sp.edit { putString(KEY_BOTTOM_MAIN, v.joinToString(",")) }

    /** 하단바 서브 줄 명령 ID (0~8개). 잘못되면 빈 줄. */
    var bottomSubActions: List<String>
        get() = readActions(KEY_BOTTOM_SUB) ?: emptyList()
        set(v) = sp.edit { putString(KEY_BOTTOM_SUB, v.joinToString(",")) }

    /** 로컬 페이지 열 수 3~6 (5.7). */
    var localColumns: Int
        get() = sp.getInt(KEY_LOCAL_COLUMNS, DEFAULT_LOCAL_COLUMNS).inRangeOr(LOCAL_COLUMNS_RANGE, DEFAULT_LOCAL_COLUMNS)
        set(v) = sp.edit { putInt(KEY_LOCAL_COLUMNS, v.inRangeOr(LOCAL_COLUMNS_RANGE, DEFAULT_LOCAL_COLUMNS)) }

    var showMostVisited: Boolean
        get() = sp.getBoolean(KEY_SHOW_MOST_VISITED, true)
        set(v) = sp.edit { putBoolean(KEY_SHOW_MOST_VISITED, v) }

    var largeTouchTargets: Boolean
        get() = sp.getBoolean(KEY_LARGE_TOUCH, false)
        set(v) = sp.edit { putBoolean(KEY_LARGE_TOUCH, v) }

    // ------------------------------------------------ W4 (실사용 피드백 2026-11-28)

    /** 웹 글자 크기 % (WebSettings.textZoom), 50~200. 기본 100. */
    var textZoom: Int
        get() = sp.getInt(KEY_TEXT_ZOOM, 100).coerceIn(50, 200)
        set(v) = sp.edit { putInt(KEY_TEXT_ZOOM, v.coerceIn(50, 200)) }

    /** 최소 글꼴 크기 px (WebSettings.minimumFontSize), 1~24. 기본 8. */
    var minFontSize: Int
        get() = sp.getInt(KEY_MIN_FONT, 8).coerceIn(1, 24)
        set(v) = sp.edit { putInt(KEY_MIN_FONT, v.coerceIn(1, 24)) }

    /** 사이트가 막아도 두 손가락 확대/축소 허용. */
    /** 첫 실행 사용법 안내를 아직 보여 주지 않았다. 새 설치에서만 true로 시작한다 (W26). */
    var guidePending: Boolean
        get() = sp.getBoolean(KEY_GUIDE_PENDING, false)
        set(v) = sp.edit { putBoolean(KEY_GUIDE_PENDING, v) }

    /** 로컬 페이지 기본 항목을 아직 넣지 않았다. 새 설치에서만 true로 시작한다 (W26). */
    /**
     * 자동 백업 사본(files/autobackup/library.json, AutoBackupMirror)을 이 설치가 썼는가 (W35). 백업되지 않는 orbit_session.xml에
     * 둔다: 사본만 있고 이 표시가 없으면 Android가 다른 설치의 사본을 되돌려 놓은 것이다.
     */
    var mirrorOwned: Boolean
        get() = spSession.getBoolean("mirror_owned", false)
        set(v) { spSession.edit().putBoolean("mirror_owned", v).commit() }

    /** 사본에 적은 내용의 지문. 같으면 다시 쓰지 않는다. */
    var mirrorHash: String
        get() = spSession.getString("mirror_hash", "").orEmpty()
        set(v) { spSession.edit().putString("mirror_hash", v).commit() }

    var seedLocalPending: Boolean
        get() = sp.getBoolean(KEY_SEED_LOCAL_PENDING, false)
        set(v) = sp.edit { putBoolean(KEY_SEED_LOCAL_PENDING, v) }

    var forceZoom: Boolean
        get() = sp.getBoolean(KEY_FORCE_ZOOM, true)
        set(v) = sp.edit { putBoolean(KEY_FORCE_ZOOM, v) }

    var pullToRefresh: Boolean
        get() = sp.getBoolean(KEY_PULL_REFRESH, true)
        set(v) = sp.edit { putBoolean(KEY_PULL_REFRESH, v) }

    /** 주소창·하단바를 가로로 밀어 이전/다음 탭. */
    var swipeTabs: Boolean
        get() = sp.getBoolean(KEY_SWIPE_TABS, false)
        set(v) = sp.edit { putBoolean(KEY_SWIPE_TABS, v) }

    /** 영상 위 가로 스와이프로 재생 위치 옮기기(명세 5.14). */
    var videoSeek: Boolean
        get() = sp.getBoolean(KEY_VIDEO_SEEK, true)
        set(v) = sp.edit { putBoolean(KEY_VIDEO_SEEK, v) }

    /** 이 탭에서 누른 사이트는 새로고침·같은 사이트 이동 뒤에도 소리 있는 재생을 허용한다 (명세 5.18, W20-7). */
    var soundAfterTouch: Boolean
        get() = sp.getBoolean(KEY_SOUND_AFTER_TOUCH, true)
        set(v) = sp.edit { putBoolean(KEY_SOUND_AFTER_TOUCH, v) }

    /** 0 느리게 / 1 보통 / 2 빠르게. */
    var videoSeekSens: Int
        get() = sp.getInt(KEY_VIDEO_SEEK_SENS, 1).coerceIn(0, 2)
        set(v) = sp.edit { putInt(KEY_VIDEO_SEEK_SENS, v.coerceIn(0, 2)) }

    // ---------------------------------------------------------------- 고급 설정 (W30, 명세 8.1)

    /** 고급 설정 항목이 값을 두는 저장 키 (W30). "기본값으로"는 이 키를 지운다. */
    object AdvKey {
        const val LIVE_TABS = "live_tabs"
        const val TURBO_PACK = "turbo_pack"
        const val TURBO_CONTENT_VIS = "turbo_content_vis"
        const val TURBO_NO_ANIM = "turbo_no_anim"
        const val TURBO_LIB_CACHE = "turbo_lib_cache"
        const val GENERIC_COSMETIC = "generic_cosmetic"
        const val SHIELD_DIAG = "shield_diag"
        const val VIDEO_SEEK_SENS = "video_seek_sens"
        val SEEK_TUNING = listOf("seek_g_min", "seek_v1", "seek_v2", "seek_g_max_cap")
        const val DS_NO_AUTOPLAY = "ds_no_autoplay"
        const val DS_LOW_QUALITY = "ds_low_quality"
        const val DS_LAZY_IMAGES = "ds_lazy_images"
        const val DS_NO_PREFETCH = "ds_no_prefetch"
        const val DS_SAVE_DATA = "ds_save_data"
        const val DS_MOBILE_ONLY = "ds_mobile_only"
        const val JAVASCRIPT = "javascript"
        const val OPTIMIZATIONS = "optimizations"
        const val GPU_EASE = "gpu_ease"
        /** W34: 이미지 차단을 고급 › 데이터 절약으로 옮기며 초기화 대상에 넣었다. 저장 키(KEY_BLOCK_IMAGES)와 같다. */
        const val BLOCK_IMAGES = "block_images"
    }

    // ---------------------------------------------------------- W31
    /** 데스크톱 모드 (W31): 켜면 다시 끌 때까지 모든 탭·새 페이지를 데스크톱 User-Agent로 연다. 백업 제외(상태). */
    var desktopGlobal: Boolean
        get() = sp.getBoolean(KEY_DESKTOP_GLOBAL, false)
        set(v) = sp.edit { putBoolean(KEY_DESKTOP_GLOBAL, v) }

    /** 팝업 차단 (W31). 켜면 사용자가 누르지 않았는데 열리는 새 창을 막는다(명세 5.24). 기본 켬. */
    var popupBlock: Boolean
        get() = sp.getBoolean(KEY_POPUP_BLOCK, true)
        set(v) = sp.edit { putBoolean(KEY_POPUP_BLOCK, v) }

    /** 팝업을 허용한 사이트. 한 줄에 하나, 하위 도메인 포함 (ProtectHosts 형식). */
    var popupAllow: List<String>
        get() = com.orbit.browser.protect.ProtectHosts.parse(sp.getString(KEY_POPUP_ALLOW, "").orEmpty())
        set(v) = sp.edit { putString(KEY_POPUP_ALLOW, com.orbit.browser.protect.ProtectHosts.toText(v.take(com.orbit.browser.protect.ProtectHosts.MAX))) }

    /** 같은 목록을 글로 (설정의 편집 창, 시험 통로). */
    var popupAllowText: String
        get() = com.orbit.browser.protect.ProtectHosts.toText(popupAllow)
        set(v) { popupAllow = com.orbit.browser.protect.ProtectHosts.parse(v) }

    /** HTTPS 우선 모드 (W31, 명세 5.25): http 주소를 먼저 https로 연다. 기본 켬. */
    var httpsFirst: Boolean
        get() = sp.getBoolean(KEY_HTTPS_FIRST, true)
        set(v) = sp.edit { putBoolean(KEY_HTTPS_FIRST, v) }

    /** 경고 화면에서 "HTTP로 계속"을 고른 사이트(하위 도메인 포함). 시크릿 탭에서 고른 것은 넣지 않는다. */
    var httpAllow: List<String>
        get() = com.orbit.browser.protect.ProtectHosts.parse(sp.getString(KEY_HTTP_ALLOW, "").orEmpty())
        set(v) = sp.edit { putString(KEY_HTTP_ALLOW, com.orbit.browser.protect.ProtectHosts.toText(v.take(com.orbit.browser.protect.ProtectHosts.MAX))) }
    var httpAllowText: String
        get() = com.orbit.browser.protect.ProtectHosts.toText(httpAllow)
        set(v) { httpAllow = com.orbit.browser.protect.ProtectHosts.parse(v) }

    /** 다운로드 (W31, 명세 5.10): 받기 전에 물어본다. 끄면 확인 창 없이 바로 받는다. 기본 켬. */
    var dlAsk: Boolean
        get() = sp.getBoolean(KEY_DL_ASK, true)
        set(v) = sp.edit { putBoolean(KEY_DL_ASK, v) }

    /** 다운로드 저장 폴더(SAF tree URI). 비면 공용 Download. 기기마다 다른 권한이라 백업하지 않는다. */
    var dlDir: String
        get() = sp.getString(KEY_DL_DIR, "").orEmpty()
        set(v) = sp.edit { putString(KEY_DL_DIR, v) }

    /** [pageUrl]의 페이지가 사용자 입력 없이 새 창을 열어도 되는가: 팝업 차단을 껐거나, 허용한 사이트다. */
    fun popupAllowedOn(pageUrl: String?): Boolean =
        !popupBlock || com.orbit.browser.protect.ProtectHosts.matches(com.orbit.browser.util.UrlUtils.host(pageUrl), popupAllow)

    /** 고급 설정에 들어갈 때의 경고를 다시 보이지 않는다. 백업 제외. */
    var advWarnSkip: Boolean
        get() = sp.getBoolean(KEY_ADV_WARN_SKIP, false)
        set(v) = sp.edit { putBoolean(KEY_ADV_WARN_SKIP, v) }

    /** 보호 패널에 진단 줄(이 페이지의 scriptlet, 내 규칙 줄 수)을 보인다. 기본 끔 (W30 전에는 늘 보였다). */
    var shieldDiag: Boolean
        get() = sp.getBoolean(AdvKey.SHIELD_DIAG, false)
        set(v) = sp.edit { putBoolean(AdvKey.SHIELD_DIAG, v) }

    /** 데이터 절약 (명세 5.22). 모두 기본 끔. 동작은 browser/DataSaver. */
    var dsNoAutoplay: Boolean
        get() = sp.getBoolean(AdvKey.DS_NO_AUTOPLAY, false)
        set(v) = sp.edit { putBoolean(AdvKey.DS_NO_AUTOPLAY, v) }
    var dsLowQuality: Boolean
        get() = sp.getBoolean(AdvKey.DS_LOW_QUALITY, false)
        set(v) = sp.edit { putBoolean(AdvKey.DS_LOW_QUALITY, v) }
    var dsLazyImages: Boolean
        get() = sp.getBoolean(AdvKey.DS_LAZY_IMAGES, false)
        set(v) = sp.edit { putBoolean(AdvKey.DS_LAZY_IMAGES, v) }
    var dsNoPrefetch: Boolean
        get() = sp.getBoolean(AdvKey.DS_NO_PREFETCH, false)
        set(v) = sp.edit { putBoolean(AdvKey.DS_NO_PREFETCH, v) }
    var dsSaveData: Boolean
        get() = sp.getBoolean(AdvKey.DS_SAVE_DATA, false)
        set(v) = sp.edit { putBoolean(AdvKey.DS_SAVE_DATA, v) }

    /**
     * 데이터 절약을 모바일 데이터(요금이 붙는 연결)에서만 적용 (W34). 기본 켬: Wi-Fi 같은 연결에서는 위 다섯 옵션이
     * 꺼진 것처럼 동작한다. 끄면 연결과 관계없이 늘 적용한다.
     */
    var dsMobileOnly: Boolean
        get() = sp.getBoolean(AdvKey.DS_MOBILE_ONLY, true)
        set(v) = sp.edit { putBoolean(AdvKey.DS_MOBILE_ONLY, v) }

    /** 저장한 값을 지워 코드의 기본값으로 되돌린다 (고급 설정의 "기본값으로"·"이 묶음 초기화"·"전체 초기화"). */
    fun resetToDefault(keys: Collection<String>) {
        if (keys.isEmpty()) return
        sp.edit { for (k in keys) remove(k) }
    }

    /** 영상 탐색 곡선 튜닝(고급 설정에서만 고친다, 백업 제외). 범위 밖은 잘라 낸다. */
    var seekGMin: Float
        get() = sp.getFloat("seek_g_min", 0.05f).coerceIn(0.01f, 0.5f)
        set(v) = sp.edit { putFloat("seek_g_min", v) }
    var seekV1: Float
        get() = sp.getFloat("seek_v1", 150f).coerceIn(50f, 500f)
        set(v) = sp.edit { putFloat("seek_v1", v) }
    var seekV2: Float
        get() = sp.getFloat("seek_v2", 1500f).coerceIn(600f, 5000f)
        set(v) = sp.edit { putFloat("seek_v2", v) }
    var seekGMaxCap: Float
        get() = sp.getFloat("seek_g_max_cap", 3f).coerceIn(0.5f, 10f)
        set(v) = sp.edit { putFloat("seek_g_max_cap", v) }
    val seekParams: com.orbit.browser.media.SeekCurve.Params
        get() = com.orbit.browser.media.SeekCurve.Params(seekGMin.toDouble(), seekV1.toDouble(), seekV2.toDouble(), seekGMaxCap.toDouble()).clamped()
    fun resetSeekTuning() = resetToDefault(AdvKey.SEEK_TUNING)

    /** 영상 스와이프를 쓰지 않을 사이트(하위 도메인 포함). */
    /** 전체화면 영상 두 손가락 위아래로 재생 속도(명세 5.17, D-32). 기본 켬. */
    var videoRateGesture: Boolean
        get() = sp.getBoolean("video_rate_gesture", true)
        set(v) = sp.edit { putBoolean("video_rate_gesture", v) }

    /** 전체화면 영상 두 손가락 확대·화면 이동 (명세 5.27, W35). */
    var videoZoom: Boolean
        get() = sp.getBoolean("video_zoom", true)
        set(v) = sp.edit { putBoolean("video_zoom", v) }

    var videoSeekExclude: List<String>
        get() = com.orbit.browser.protect.ProtectHosts.parse(sp.getString(KEY_VIDEO_SEEK_EXCLUDE, "").orEmpty())
        set(v) = sp.edit { putString(KEY_VIDEO_SEEK_EXCLUDE, com.orbit.browser.protect.ProtectHosts.toText(v.take(com.orbit.browser.protect.ProtectHosts.MAX))) }

    var pieControl: Boolean
        get() = sp.getBoolean(KEY_PIE, true)
        set(v) = sp.edit { putBoolean(KEY_PIE, v) }

    // 파이 시작 구간 (W17-PIE): 가장자리별 켜기, 화면 높이 25~75% 구간, 가장자리 폭(dp)
    var pieLeft: Boolean
        get() = sp.getBoolean(KEY_PIE_LEFT, true)
        set(v) = sp.edit { putBoolean(KEY_PIE_LEFT, v) }

    var pieRight: Boolean
        get() = sp.getBoolean(KEY_PIE_RIGHT, true)
        set(v) = sp.edit { putBoolean(KEY_PIE_RIGHT, v) }

    var pieZoneStart: Int
        get() = com.orbit.browser.ui.gesture.PieZone.normalize(sp.getInt(KEY_PIE_ZONE_START, com.orbit.browser.ui.gesture.PieZone.DEF_START), sp.getInt(KEY_PIE_ZONE_END, com.orbit.browser.ui.gesture.PieZone.DEF_END)).first
        set(v) = sp.edit { putInt(KEY_PIE_ZONE_START, v.coerceIn(com.orbit.browser.ui.gesture.PieZone.ZONE_MIN, com.orbit.browser.ui.gesture.PieZone.ZONE_MAX)) }

    var pieZoneEnd: Int
        get() = com.orbit.browser.ui.gesture.PieZone.normalize(sp.getInt(KEY_PIE_ZONE_START, com.orbit.browser.ui.gesture.PieZone.DEF_START), sp.getInt(KEY_PIE_ZONE_END, com.orbit.browser.ui.gesture.PieZone.DEF_END)).second
        set(v) = sp.edit { putInt(KEY_PIE_ZONE_END, v.coerceIn(com.orbit.browser.ui.gesture.PieZone.ZONE_MIN, com.orbit.browser.ui.gesture.PieZone.ZONE_MAX)) }

    var pieEdgeDp: Int
        get() = com.orbit.browser.ui.gesture.PieZone.edgeDp(sp.getInt(KEY_PIE_EDGE, com.orbit.browser.ui.gesture.PieZone.DEF_EDGE))
        set(v) = sp.edit { putInt(KEY_PIE_EDGE, com.orbit.browser.ui.gesture.PieZone.edgeDp(v)) }

    var pieZoneVisible: Boolean
        get() = sp.getBoolean(KEY_PIE_ZONE_VISIBLE, true)
        set(v) = sp.edit { putBoolean(KEY_PIE_ZONE_VISIBLE, v) }

    /** 파이 컨트롤 명령 ID (최대 8개). 잘못되면 기본. */
    var pieActions: List<String>
        get() = readActions(KEY_PIE_ACTIONS)?.takeIf { it.isNotEmpty() } ?: DEFAULT_PIE
        set(v) = sp.edit { putString(KEY_PIE_ACTIONS, v.joinToString(",")) }

    // ---------------------------------------------------------- 보호 연결 (W16)

    /** 0 끔, 1 목록 사이트만, 2 모든 사이트. */
    var protectScope: Int
        get() = sp.getInt(KEY_PROTECT_SCOPE, 0).let { if (it in 0..2) it else 0 }
        set(v) = sp.edit { putInt(KEY_PROTECT_SCOPE, v.coerceIn(0, 2)) }

    var protectHosts: List<String>
        get() = com.orbit.browser.protect.ProtectHosts.parse(spPrivate.getString(KEY_PROTECT_HOSTS, "").orEmpty())
        set(v) = spPrivate.edit { putString(KEY_PROTECT_HOSTS, com.orbit.browser.protect.ProtectHosts.toText(v.take(com.orbit.browser.protect.ProtectHosts.MAX))) }

    /** [com.orbit.browser.protect.ProtectProxy.Mode] 이름. */
    var protectMode: String
        get() = sp.getString(KEY_PROTECT_MODE, null)?.takeIf { m -> com.orbit.browser.protect.ProtectProxy.Mode.entries.any { it.name == m } } ?: "AUTO"
        set(v) = sp.edit { putString(KEY_PROTECT_MODE, v) }

    /** 보안 DNS 서버: google, cloudflare, quad9, adguard, custom. */
    var protectDoh: String
        get() = sp.getString(KEY_PROTECT_DOH, null)?.takeIf { it in PROTECT_DOH_KEYS } ?: "google"
        set(v) = sp.edit { putString(KEY_PROTECT_DOH, v) }

    var protectDohUrl: String
        get() = spPrivate.getString(KEY_PROTECT_DOH_URL, "").orEmpty()
        set(v) = spPrivate.edit { putString(KEY_PROTECT_DOH_URL, v.trim()) }

    /** 상위 프록시 주소 (socks5://호스트:포트 또는 http://호스트:포트). 방식이 UPSTREAM일 때만. */
    var protectUpstream: String
        get() = spPrivate.getString(KEY_PROTECT_UPSTREAM, "").orEmpty()
        set(v) = spPrivate.edit { putString(KEY_PROTECT_UPSTREAM, v.trim()) }

    /** 실제로 쓸 DoH 주소. 직접 입력이 비었거나 https가 아니면 Google. */
    fun protectDohEndpoint(): String = when (protectDoh) {
        "cloudflare" -> "https://cloudflare-dns.com/dns-query"
        "quad9" -> "https://dns.quad9.net/dns-query"
        "adguard" -> "https://dns.adguard-dns.com/dns-query"
        "custom" -> protectDohUrl.takeIf { it.startsWith("https://") } ?: com.orbit.browser.protect.ProtectProxy.DEFAULT_DOH
        else -> com.orbit.browser.protect.ProtectProxy.DEFAULT_DOH
    }

    // ---------------------------------------------------- 주소창 줄 버튼 (W16)

    /** 주소창 줄의 항목 순서. "URL"(주소 입력)은 꼭 하나. 잘못되면 기본값. */
    var addressBarItems: List<String>
        get() = sp.getString(KEY_ADDRESS_BAR, null)?.split(',')?.map { it.trim() }
            ?.takeIf { com.orbit.browser.ui.chrome.AddressBarModel.isValid(it) } ?: com.orbit.browser.ui.chrome.AddressBarModel.DEFAULT
        set(v) = sp.edit { putString(KEY_ADDRESS_BAR, v.joinToString(",")) }

    var gestures: Boolean
        get() = sp.getBoolean(KEY_GESTURES, true)
        set(v) = sp.edit { putBoolean(KEY_GESTURES, v) }

    /** 그리기 제스처 시작 방식(D-30): 0 탭하고 바로 스와이프(기본), 1 가장자리 띠. 그리기 버튼은 언제나 쓸 수 있다. */
    var gestureStart: Int
        get() = sp.getInt(KEY_GESTURE_START, 0).coerceIn(0, 1)
        set(v) = sp.edit { putInt(KEY_GESTURE_START, v.coerceIn(0, 1)) }

    /** 탭하고 바로 스와이프 감도 0 둔하게 / 1 보통 / 2 민감하게 (탭 간격·거리 허용·이동 문턱). */
    var gestureSens: Int
        get() = sp.getInt(KEY_GESTURE_SENS, 1).coerceIn(0, 2)
        set(v) = sp.edit { putInt(KEY_GESTURE_SENS, v.coerceIn(0, 2)) }

    var gestureVisible: Boolean
        get() = sp.getBoolean(KEY_GESTURE_VISIBLE, true)
        set(v) = sp.edit { putBoolean(KEY_GESTURE_VISIBLE, v) }

    /** 파이 메뉴·그리기 제스처의 짧은 진동 (W20-3). 시스템 '터치 진동'이 꺼져 있으면 울리지 않는다. */
    var gestureHaptics: Boolean
        get() = sp.getBoolean(KEY_GESTURE_HAPTICS, true)
        set(v) = sp.edit { putBoolean(KEY_GESTURE_HAPTICS, v) }

    /** 제스처 → 명령 ID. 제스처는 방향 글자 1~3개(U,D,L,R), 예 "DR". 형식 "DR=CLOSE_TAB;L=BACK". */
    var gestureMap: Map<String, String>
        get() = parseGestureMap(sp.getString(KEY_GESTURE_MAP, null)) ?: DEFAULT_GESTURES
        set(v) = sp.edit { putString(KEY_GESTURE_MAP, v.entries.joinToString(";") { it.key + "=" + it.value }) }

    private fun parseGestureMap(raw: String?): Map<String, String>? {
        if (raw == null) return null
        val out = LinkedHashMap<String, String>()
        for (pair in raw.split(';')) {
            val k = pair.substringBefore('=').trim(); val v = pair.substringAfter('=', "").trim()
            if (k.isEmpty() || !k.all { it in "UDLR" } || k.length > 3 || Command.fromId(v) == null) continue
            out[k] = v
        }
        return out
    }

    /** [LANG_SYSTEM] / [LANG_KO] / [LANG_EN]. */
    var appLanguage: String
        get() = sp.getString(KEY_APP_LANGUAGE, LANG_SYSTEM).takeIf { it in APP_LANGUAGES } ?: LANG_SYSTEM
        set(v) = sp.edit { putString(KEY_APP_LANGUAGE, if (v in APP_LANGUAGES) v else LANG_SYSTEM) }

    /**
     * 저장된 명령 ID 목록. 키가 없으면 null.
     * 모르는 ID가 있거나 8개를 넘으면 잘못된 값으로 보고 null(→ 기본값).
     */
    private fun readActions(key: String): List<String>? {
        val raw = sp.getString(key, null) ?: return null
        val ids = raw.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        if (ids.size > Command.MAX_PER_ROW) return null
        if (ids.any { Command.fromId(it) == null }) return null
        return ids
    }

    private fun Int.inRangeOr(range: IntRange, def: Int) = if (this in range) this else def

    /**
     * İstek başına okunan ayarların bellek içi kopyası.
     *
     * `SharedPreferences` her `get` çağrısında kendi kilidini alır.
     * `shouldInterceptRequest` bir sayfa yüklenirken saniyede yüzlerce kez,
     * üstelik birkaç ağ iş parçacığından birden çalışıyor; bu kilit orada
     * ölçülebilir bir sıraya dönüşüyordu. Değerler burada `volatile` alanlarda
     * tutulur, dosya değiştikçe dinleyiciyle tazelenir.
     */
    private object Hot {
        @Volatile var adBlock: Boolean = true
        @Volatile var cosmetic: Boolean = true
        @Volatile var generic: Boolean = true
        @Volatile var allowlist: Set<String> = emptySet()
        @Volatile var siteOverrides: Map<String, Map<String, Boolean>> = emptyMap()
        @Volatile var libCacheAnywhere: Boolean = false

        // Dinleyici güçlü referansla tutulmalı; SharedPreferences zayıf tutar.
        private val listener =
            SharedPreferences.OnSharedPreferenceChangeListener { sp, _ -> read(sp) }

        private var attached = false

        @Synchronized
        fun attach(sp: SharedPreferences) {
            if (attached) return
            attached = true
            read(sp)
            sp.registerOnSharedPreferenceChangeListener(listener)
        }

        private fun read(sp: SharedPreferences) {
            adBlock = sp.getBoolean(KEY_ADBLOCK, true)
            cosmetic = sp.getBoolean(KEY_COSMETIC, true)
            generic = sp.getBoolean(KEY_GENERIC_COSMETIC, true)
            // Kopyalanır: SharedPreferences kendi kümesini geri verir ve o küme
            // sonraki yazımlarda değişebilir.
            allowlist = sp.getStringSet(KEY_ALLOWLIST, null)?.let { HashSet(it) } ?: emptySet()
            val overrides = parseOverrides(sp.getStringSet(KEY_SITE_OVERRIDES, null))
            siteOverrides = overrides
            libCacheAnywhere =
                (sp.getBoolean(KEY_TURBO_PACK, false) && sp.getBoolean(KEY_TURBO_LIB_CACHE, false)) ||
                    overrides.values.any { it[FEATURE_LIB] == true }
        }

        private fun parseOverrides(raw: Set<String>?): Map<String, Map<String, Boolean>> {
            if (raw.isNullOrEmpty()) return emptyMap()
            val out = HashMap<String, Map<String, Boolean>>(raw.size * 2)
            for (line in raw) {
                val eq = line.indexOf('=')
                if (eq <= 0) continue
                val host = line.substring(0, eq)
                val flags = HashMap<String, Boolean>(8)
                for (p in line.substring(eq + 1).split(',')) {
                    val c = p.indexOf(':')
                    if (c > 0) flags[p.substring(0, c)] = p.substring(c + 1) == "1"
                }
                out[host] = flags
            }
            return out
        }
    }

    fun getSearchEngineName(): String =
        SEARCH_ENGINES.entries.firstOrNull { it.value == searchEngine }?.key ?: "Google"

    companion object {
        const val DEFAULT_SEARCH = "https://www.google.com/search?q=%s"

        /** Yerel başlangıç ekranını temsil eden sözde adres. */
        const val HOME_URL = "orbit://home"

        val SEARCH_ENGINES = linkedMapOf(
            "DuckDuckGo" to "https://duckduckgo.com/?q=%s",
            "Google" to "https://www.google.com/search?q=%s",
            "Bing" to "https://www.bing.com/search?q=%s",
            "Brave" to "https://search.brave.com/search?q=%s",
            "Startpage" to "https://www.startpage.com/sp/search?query=%s",
            "Yandex" to "https://yandex.com.tr/search/?text=%s"
        )

        private const val KEY_ADV_WARN_SKIP = "adv_warn_skip"
        private const val KEY_DESKTOP_GLOBAL = "desktop_global"
        private const val KEY_POPUP_BLOCK = "popup_block"
        private const val KEY_POPUP_ALLOW = "popup_allow"
        private const val KEY_HTTPS_FIRST = "https_first"
        private const val KEY_DL_ASK = "dl_ask"
        private const val KEY_DL_DIR = "dl_dir"
        private const val KEY_HTTP_ALLOW = "http_allow"


        private const val KEY_SEARCH = "search_engine"
        private const val KEY_SEARCH_SUGGESTIONS = "search_suggestions"
        private const val KEY_HOME = "home_page"
        private const val KEY_JS = "javascript"
        private const val KEY_3P_COOKIES = "block_3p_cookies"
        private const val KEY_DNT = "do_not_track"
        private const val KEY_SAFE_BROWSING = "safe_browsing"
        private const val KEY_HISTORY = "save_history"
        private const val KEY_CLEAR_EXIT = "clear_on_exit"
        private const val KEY_CLEAR_EXIT_ITEMS = "clear_exit_items"
        private const val KEY_ADBLOCK = "adblock"
        private const val KEY_COSMETIC = "cosmetic"
        private const val KEY_GENERIC_COSMETIC = "generic_cosmetic"
        private const val KEY_LISTS = "lists"
        private const val KEY_LISTS_MIGRATED_V2 = "lists_migrated_v2"
        private const val KEY_LISTS_MIGRATED_V3 = "lists_migrated_v3"
        private const val KEY_LISTS_MIGRATED_V4 = "lists_migrated_v4"
        private const val KEY_LISTS_MIGRATED_V5 = "lists_migrated_v5"
        private const val KEY_CUSTOM_RULES = "custom_rules"
        private const val KEY_CUSTOM_URLS = "custom_urls"
        private const val KEY_LAST_UPDATE = "last_update"
        private const val KEY_STAMP = "engine_stamp"
        private const val KEY_PENDING_BUILD = "engine_pending_build"
        private const val KEY_BLOCKED = "blocked_count"
        private const val KEY_ALLOWLIST = "allowlist"
        private const val KEY_THEME = "theme"
        private const val KEY_FORCE_DARK = "force_dark"
        private const val KEY_LIVE_TABS = "live_tabs"
        private const val KEY_BLOCK_IMAGES = "block_images"
        private const val KEY_OPTIMIZATIONS = "optimizations"
        private const val KEY_TURBO_PACK = "turbo_pack"
        private const val KEY_TURBO_CONTENT_VIS = "turbo_content_vis"
        private const val KEY_TURBO_NO_ANIM = "turbo_no_anim"
        private const val KEY_TURBO_LIB_CACHE = "turbo_lib_cache"
        private const val KEY_GPU_EASE = "gpu_ease"
        private const val KEY_SITE_OVERRIDES = "site_overrides"
        private const val KEY_SITE_OVERRIDES_V2 = "site_overrides_v2"
        private const val KEY_TURBO_EXCLUDED = "turbo_excluded"

        const val FEATURE_BASE = "base"
        const val FEATURE_CV = "cv"
        const val FEATURE_ANIM = "anim"
        const val FEATURE_GPU = "gpu"
        const val FEATURE_LIB = "lib"
        /** 이 사이트는 페이지 안 이동(history.pushState)을 새로 불러오기로 바꾼다 (명세 5.15). 기본 꺼짐. */
        const val FEATURE_SPA_RELOAD = "spa"
        private const val KEY_RESTORE_TABS = "restore_tabs"

        // 명세 8장 새 키
        private const val KEY_SHOW_TAB_STRIP = "show_tab_strip"
        private const val KEY_TOP_SIZE_LEVEL = "top_size_level"
        private const val KEY_BOTTOM_SIZE_LEVEL = "bottom_size_level"
        private const val KEY_SHOW_BOTTOM_BAR = "show_bottom_bar"
        private const val KEY_BOTTOM_BAR_FIXED = "bottom_bar_fixed"
        private const val KEY_TOP_AUTO_HIDE = "top_auto_hide"
        private const val KEY_BACK_CLOSES_TAB = "back_closes_tab"
        private const val KEY_BOTTOM_MAIN = "bottom_main_actions"
        private const val KEY_BOTTOM_SUB = "bottom_sub_actions"
        private const val KEY_LOCAL_COLUMNS = "local_columns"
        private const val KEY_SHOW_MOST_VISITED = "show_most_visited"
        private const val KEY_LARGE_TOUCH = "large_touch_targets"
        private const val KEY_TEXT_ZOOM = "text_zoom"
        private const val KEY_MIN_FONT = "min_font_size"
        private const val KEY_FORCE_ZOOM = "force_zoom"
        private const val KEY_PULL_REFRESH = "pull_to_refresh"
        private const val KEY_SWIPE_TABS = "swipe_tabs"
        private const val KEY_VIDEO_SEEK = "video_seek"
        private const val KEY_SOUND_AFTER_TOUCH = "sound_after_touch"
        private const val KEY_VIDEO_SEEK_SENS = "video_seek_sens"
        private const val KEY_VIDEO_SEEK_EXCLUDE = "video_seek_exclude"
        private const val KEY_PIE = "pie_control"
        private const val KEY_PIE_ACTIONS = "pie_actions"
        private const val KEY_PIE_LEFT = "pie_left"
        private const val KEY_PIE_RIGHT = "pie_right"
        private const val KEY_PIE_ZONE_START = "pie_zone_start"
        private const val KEY_PIE_ZONE_END = "pie_zone_end"
        private const val KEY_PIE_EDGE = "pie_edge_dp"
        private const val KEY_PIE_ZONE_VISIBLE = "pie_zone_visible"
        private const val KEY_GESTURES = "gestures"
        private const val KEY_PROTECT_SCOPE = "protect_scope"
        private const val KEY_PROTECT_HOSTS = "protect_hosts"
        private const val KEY_PROTECT_MODE = "protect_mode"
        private const val KEY_PROTECT_DOH = "protect_doh"
        private const val KEY_PROTECT_DOH_URL = "protect_doh_url"
        private const val KEY_PROTECT_UPSTREAM = "protect_upstream"

        /** orbit.xml이 아니라 orbit_private.xml에 두는 키(자동 백업 제외, W27). */
        private val PRIVATE_KEYS = listOf(KEY_PROTECT_UPSTREAM, KEY_PROTECT_DOH_URL, KEY_PROTECT_HOSTS)
        private const val KEY_ADDRESS_BAR = "address_bar_items"
        val PROTECT_DOH_KEYS = listOf("google", "cloudflare", "quad9", "adguard", "custom")
        private const val KEY_GESTURE_VISIBLE = "gesture_visible"
        private const val KEY_GESTURE_HAPTICS = "gesture_haptics"
        private const val KEY_GESTURE_START = "gesture_start"
        private const val KEY_GESTURE_SENS = "gesture_sens"
        private const val KEY_GESTURE_MAP = "gesture_map"

        /** 파이 메뉴 기본 항목 (W26 배포판 기본값: 탭 목록·맨 위로·뒤로·맨 아래로·새 탭). */
        val DEFAULT_PIE = listOf("TAB_LIST", "SCROLL_TOP", "BACK", "SCROLL_BOTTOM", "NEW_TAB")
        val DEFAULT_GESTURES = linkedMapOf(
            "L" to "BACK", "R" to "FORWARD", "DR" to "CLOSE_TAB", "UD" to "RELOAD",
            "DL" to "NEW_TAB", "U" to "SCROLL_TOP", "D" to "SCROLL_BOTTOM",
        )
        private const val KEY_APP_LANGUAGE = "app_language"

        const val DEFAULT_LIVE_TABS = 3
        const val DEFAULT_SIZE_LEVEL = 2
        /** 하단바 크기 기본값 (W26: 1단계). 상단은 [DEFAULT_SIZE_LEVEL]. */
        const val DEFAULT_BOTTOM_SIZE_LEVEL = 1
        val SIZE_LEVEL_RANGE = 0..3
        const val DEFAULT_LOCAL_COLUMNS = 4

        // ------------------------------------------------ W26 배포판 기본값
        private val LOCK = Any()
        private const val KEY_DEFAULTS_V26 = "defaults_v26"
        private const val KEY_GUIDE_PENDING = "guide_pending"
        private const val KEY_SEED_LOCAL_PENDING = "seed_local_pending"

        /**
         * W26에서 기본값을 바꾼 설정의 예전 기본값(저장 키 → 값). 이미 쓰던 설치에서 저장된 적 없는 키에 한 번 적는다.
         * 여기 값은 바꾸지 않는다(그때의 기본값 기록이다).
         */
        internal val OLD_DEFAULTS_V26: Map<String, Any> = linkedMapOf(
            KEY_BOTTOM_BAR_FIXED to true,
            KEY_BOTTOM_SIZE_LEVEL to 2,
            KEY_BOTTOM_MAIN to "BACK,FORWARD,NEW_TAB,RELOAD,TAB_LIST,SETTINGS",
            KEY_GESTURES to false,
            KEY_SWIPE_TABS to true,
            KEY_PIE to false,
            KEY_PIE_LEFT to false,
            KEY_PIE_ZONE_START to 40,
            KEY_PIE_ZONE_END to 65,
            KEY_PIE_ACTIONS to "PREVIOUS_TAB,FORWARD,BACK,NEW_TAB,NEXT_TAB",
            KEY_FORCE_ZOOM to false,
            KEY_SHOW_MOST_VISITED to false,
            KEY_LOCAL_COLUMNS to 3,
            KEY_TURBO_CONTENT_VIS to false,
            KEY_TURBO_NO_ANIM to false,
            KEY_TURBO_LIB_CACHE to false,
        )
        val LOCAL_COLUMNS_RANGE = 3..6
        val DEFAULT_BOTTOM_MAIN: List<String> = Command.DEFAULT_MAIN_ROW.map { it.id }
        const val LANG_SYSTEM = "SYSTEM"
        const val LANG_KO = "KO"
        const val LANG_EN = "EN"
        val APP_LANGUAGES = setOf(LANG_SYSTEM, LANG_KO, LANG_EN)
        private const val KEY_SAVED_SESSION = "saved_session"
        private const val KEY_PINNED_SHORTCUTS = "pinned_shortcuts"
        private const val KEY_HIDDEN_SHORTCUTS = "hidden_shortcuts"

        /** 태블릿 판단 기준: 짧은 변 dp. */
        const val TABLET_SW_THRESHOLD_DP = 600
    }
}
