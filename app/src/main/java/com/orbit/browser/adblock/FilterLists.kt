package com.orbit.browser.adblock

import android.content.Context
import com.orbit.browser.R

/**
 * Varsayılan abonelikler. uBlock Origin'in "built-in" listelerinin aynısı;
 * motor da aynı sözdizimini okuduğu için kural davranışı birebir aynı.
 */
data class FilterList(
    val id: String,
    val title: String,
    val url: String,
    val defaultOn: Boolean,
    /** 목록 제공자 (설정 화면 표시용). */
    val source: String = "",
    val license: String = "",
    /** 신뢰 등급: 앱이 제공한 목록은 APP_APPROVED. 사용자 URL은 목록이 아니라 별도로 처리한다. */
    val trust: String = "APP_APPROVED"
)

object FilterLists {

    val CATALOG: List<FilterList> = listOf(
        // --------------------- Küresel çekirdek (öntanımlı açık) ------------------
        // D-05: uBlock filters/privacy/quick-fixes에는 YouTube scriptlet 규칙이 들어 있어 기본 끔
        // (목록에는 남겨 사용자가 켤 수 있다). 검사 결과는 docs의 ADB1 보고 참고.
        FilterList(
            "ubo-filters", "uBlock filters",
            "https://ublockorigin.github.io/uAssets/filters/filters.txt", false,
            "uBlock Origin / uAssets", "GPL-3.0"
        ),
        FilterList(
            "ubo-badware", "uBlock filters – Badware risks",
            "https://ublockorigin.github.io/uAssets/filters/badware.txt", true,
            "uBlock Origin / uAssets", "GPL-3.0"
        ),
        FilterList(
            "ubo-privacy", "uBlock filters – Privacy",
            "https://ublockorigin.github.io/uAssets/filters/privacy.txt", false,
            "uBlock Origin / uAssets", "GPL-3.0"
        ),
        FilterList(
            "ubo-quick-fixes", "uBlock filters – Quick fixes",
            "https://ublockorigin.github.io/uAssets/filters/quick-fixes.txt", false,
            "uBlock Origin / uAssets", "GPL-3.0"
        ),
        FilterList(
            "ubo-unbreak", "uBlock filters – Unbreak",
            "https://ublockorigin.github.io/uAssets/filters/unbreak.txt", true,
            "uBlock Origin / uAssets", "GPL-3.0"
        ),
        FilterList(
            "easylist", "EasyList",
            "https://easylist.to/easylist/easylist.txt", true,
            "EasyList", "GPL-3.0 / CC BY-SA 3.0"
        ),
        FilterList(
            "easyprivacy", "EasyPrivacy",
            "https://easylist.to/easylist/easyprivacy.txt", true,
            "EasyList", "GPL-3.0 / CC BY-SA 3.0"
        ),
        FilterList(
            "peter-lowe", "Peter Lowe’s Ad and tracking server list",
            "https://pgl.yoyo.org/adservers/serverlist.php?hostformat=adblockplus&mimetype=plaintext", true,
            "Peter Lowe (pgl.yoyo.org)", "Free to use, see source"
        ),
        // AdGuard Base ve Tracking Protection öntanımlı KAPALI. İkisi
        // EasyList/EasyPrivacy'nin yaptığını büyük ölçüde tekrarlıyor ama
        // motoru dört katına çıkarıyor: 2.5'teki 14 listelik varsayılan
        // derlemede ~450 MB yerel bellek (yalnız Tracking 13,8 MB metin,
        // ~320 MB), önbellek 11 MB'tan 48 MB'a. 1 GB'lık cihazda derleme
        // süreci 1 GB'ın üstüne çıkarıp OOM ile öldürüyordu. Ayrıntı:
        // Prefs'teki `KEY_LISTS_MIGRATED_V3`.
        FilterList(
            "adguard-base", "AdGuard Base filter",
            "https://filters.adtidy.org/extension/ublock/filters/2.txt", false,
            "AdGuard", "GPL-3.0"
        ),
        FilterList(
            "adguard-tracking", "AdGuard Tracking Protection filter",
            "https://filters.adtidy.org/extension/ublock/filters/3.txt", false,
            "AdGuard", "GPL-3.0"
        ),
        FilterList(
            "adguard-mobile", "AdGuard Mobile Ads filter",
            "https://filters.adtidy.org/extension/ublock/filters/11.txt", true,
            "AdGuard", "GPL-3.0"
        ),
        FilterList(
            "adguard-annoyances", "AdGuard Annoyances filter",
            "https://filters.adtidy.org/extension/ublock/filters/14.txt", false,
            "AdGuard", "GPL-3.0"
        ),
        FilterList(
            "adguard-social", "AdGuard Social Media filter",
            "https://filters.adtidy.org/extension/ublock/filters/4.txt", false,
            "AdGuard", "GPL-3.0"
        ),
        FilterList(
            "easylist-cookie", "EasyList Cookie List",
            "https://secure.fanboy.co.nz/fanboy-cookiemonster.txt", false,
            "Fanboy", "GPL-3.0 / CC BY-SA 3.0"
        ),
        FilterList(
            "ubo-annoyances", "uBlock filters – Annoyances",
            "https://ublockorigin.github.io/uAssets/filters/annoyances.txt", false,
            "uBlock Origin / uAssets", "GPL-3.0"
        ),
        FilterList(
            "fanboy-social", "Fanboy’s Social Blocking List",
            "https://easylist.to/easylist/fanboy-social.txt", false,
            "EasyList", "GPL-3.0 / CC BY-SA 3.0"
        ),
        FilterList(
            "fanboy-annoyance", "Fanboy’s Annoyance List",
            "https://secure.fanboy.co.nz/fanboy-annoyance.txt", false,
            "Fanboy", "GPL-3.0 / CC BY-SA 3.0"
        ),

        // List-KR (uBlock Origin용): 국내 사이트 광고. 본문이 !#include로 하위 파일을 부른다.
        FilterList(
            "list-kr", "List-KR (uBlock Origin)",
            "https://cdn.jsdelivr.net/gh/List-KR/List-KR@latest/filter-uBlockOrigin.txt", true,
            "List-KR community", "GPL-3.0"
        ),
        // --------------------- Yerel/dile özgü listeler ---
        // W26 (사용자 결정): 터키어·러시아어 목록 3개는 기본 끔. Orbit에서는 기본 켬이었다. 이미 쓰던 설치의 선택은 그대로다.
        FilterList(
            "adguard-turkish", "AdGuard Turkish filter",
            "https://filters.adtidy.org/extension/ublock/filters/13.txt", false,
            "AdGuard", "GPL-3.0"
        ),
        FilterList(
            "adguard-russian", "AdGuard Russian filter",
            "https://filters.adtidy.org/extension/ublock/filters/1.txt", false,
            "AdGuard", "GPL-3.0"
        ),
        FilterList(
            "ruadlist", "RU AdList",
            "https://easylist-downloads.adblockplus.org/advblock.txt", false,
            "RU AdList", "CC BY-SA 3.0"
        ),
        FilterList(
            "adguard-german", "AdGuard German filter",
            "https://filters.adtidy.org/extension/ublock/filters/6.txt", false,
            "AdGuard", "GPL-3.0"
        ),
        FilterList(
            "adguard-french", "AdGuard French filter",
            "https://filters.adtidy.org/extension/ublock/filters/16.txt", false,
            "AdGuard", "GPL-3.0"
        ),
        FilterList(
            "adguard-spanish-portuguese", "AdGuard Spanish/Portuguese filter",
            "https://filters.adtidy.org/extension/ublock/filters/9.txt", false,
            "AdGuard", "GPL-3.0"
        ),
        FilterList(
            "adguard-japanese", "AdGuard Japanese filter",
            "https://filters.adtidy.org/extension/ublock/filters/7.txt", false,
            "AdGuard", "GPL-3.0"
        ),
        FilterList(
            "adguard-dutch", "AdGuard Dutch filter",
            "https://filters.adtidy.org/extension/ublock/filters/8.txt", false,
            "AdGuard", "GPL-3.0"
        ),
        FilterList(
            "easylist-italy", "EasyList Italy",
            "https://easylist-downloads.adblockplus.org/easylistitaly.txt", false,
            "EasyList", "GPL-3.0 / CC BY-SA 3.0"
        ),
        FilterList(
            "easylist-china", "EasyList China",
            "https://easylist-downloads.adblockplus.org/easylistchina.txt", false,
            "EasyList", "GPL-3.0 / CC BY-SA 3.0"
        ),
        FilterList(
            "easylist-poland", "EasyList Polish",
            "https://easylist-downloads.adblockplus.org/easylistpolish.txt", false,
            "EasyList", "GPL-3.0 / CC BY-SA 3.0"
        ),
        FilterList(
            "abpindo", "ABPindo",
            "https://raw.githubusercontent.com/ABPindo/indonesianadblockrules/master/subscriptions/abpindo.txt", false,
            "ABPindo", "See source repository"
        ),
        FilterList(
            "koreanlist", "YousList",
            "https://raw.githubusercontent.com/yous/YousList/master/youslist.txt", false,
            "YousList", "See source repository"
        ),
        // QTie 보강 목록 (W10, D-05): 모바일 사이트에서 기본 목록이 놓치는 광고 요소. 별도 공개 repo, 기본 꺼짐.
        // W28: 이름을 Qrbit에서 QTie로 바꿨다(저장소 cihkill3/qtie-filters). 예전 id는 [RENAMED_IDS]로 옮긴다.
        FilterList(
            "qtie-mobile-extra", "QTie — Mobile site fixes",
            "https://raw.githubusercontent.com/cihkill3/qtie-filters/main/mobile-extra.txt", false,
            "QTie (cihkill3/qtie-filters)", "GPL-3.0"
        )
    )

    /**
     * 이름이 바뀐 목록: 예전 id → 지금 id (W28). 저장된 선택([com.orbit.browser.data.Prefs.enabledLists]), 예전 판에서 만든
     * 백업 파일, 내려받아 둔 목록 파일 이름을 옮길 때 쓴다.
     */
    val RENAMED_IDS: Map<String, String> = mapOf("qrbit-mobile-extra" to "qtie-mobile-extra")

    /** 예전 id면 지금 id로, 아니면 그대로. */
    fun currentId(id: String): String = RENAMED_IDS[id] ?: id

    fun currentIds(ids: Collection<String>): Set<String> = ids.mapTo(LinkedHashSet()) { currentId(it) }

    /** 화면 표시: 출처 묶음과 묶음 안 이름 (W10). 순서가 곧 화면 순서다(출처별로 묶고, 기본 → 세부 → 언어별). */
    data class Display(val id: String, val group: String, val nameRes: Int)

    val DISPLAY: List<Display> = listOf(
        Display("ubo-filters", "uBlock Origin", R.string.filterlist_ubo_filters),
        Display("ubo-badware", "uBlock Origin", R.string.filterlist_ubo_badware),
        Display("ubo-privacy", "uBlock Origin", R.string.filterlist_ubo_privacy),
        Display("ubo-quick-fixes", "uBlock Origin", R.string.filterlist_ubo_quick_fixes),
        Display("ubo-unbreak", "uBlock Origin", R.string.filterlist_ubo_unbreak),
        Display("ubo-annoyances", "uBlock Origin", R.string.filterlist_ubo_annoyances),
        Display("easylist", "EasyList", R.string.filterlist_easylist),
        Display("easyprivacy", "EasyList", R.string.filterlist_easyprivacy),
        Display("easylist-cookie", "EasyList", R.string.filterlist_easylist_cookie),
        Display("easylist-china", "EasyList", R.string.filterlist_easylist_china),
        Display("easylist-poland", "EasyList", R.string.filterlist_easylist_poland),
        Display("easylist-italy", "EasyList", R.string.filterlist_easylist_italy),
        Display("adguard-base", "AdGuard", R.string.filterlist_adguard_base),
        Display("adguard-mobile", "AdGuard", R.string.filterlist_adguard_mobile),
        Display("adguard-tracking", "AdGuard", R.string.filterlist_adguard_tracking),
        Display("adguard-social", "AdGuard", R.string.filterlist_adguard_social),
        Display("adguard-annoyances", "AdGuard", R.string.filterlist_adguard_annoyances),
        Display("adguard-dutch", "AdGuard", R.string.filterlist_adguard_dutch),
        Display("adguard-german", "AdGuard", R.string.filterlist_adguard_german),
        Display("adguard-russian", "AdGuard", R.string.filterlist_adguard_russian),
        Display("adguard-spanish-portuguese", "AdGuard", R.string.filterlist_adguard_spanish_portuguese),
        Display("adguard-japanese", "AdGuard", R.string.filterlist_adguard_japanese),
        Display("adguard-turkish", "AdGuard", R.string.filterlist_adguard_turkish),
        Display("adguard-french", "AdGuard", R.string.filterlist_adguard_french),
        Display("fanboy-social", "Fanboy", R.string.filterlist_fanboy_social),
        Display("fanboy-annoyance", "Fanboy", R.string.filterlist_fanboy_annoyance),
        Display("list-kr", "List-KR", R.string.filterlist_list_kr),
        Display("koreanlist", "YousList", R.string.filterlist_koreanlist),
        Display("peter-lowe", "Peter Lowe", R.string.filterlist_peter_lowe),
        Display("ruadlist", "RU AdList", R.string.filterlist_ruadlist),
        Display("abpindo", "ABPindo", R.string.filterlist_abpindo),
        Display("qtie-mobile-extra", "QTie", R.string.filterlist_qtie_mobile_extra)
    )

    /** 화면 순서대로 정렬한 목록. DISPLAY에 없는 항목은 맨 뒤에 둔다. */
    val ordered: List<FilterList> get() {
        val rank = DISPLAY.withIndex().associate { it.value.id to it.index }
        return CATALOG.sortedBy { rank[it.id] ?: Int.MAX_VALUE }
    }

    /**
     * 항목 아래에 보일 안내 문구(없으면 0). uBlock 목록을 켤 때 QTie 목록을 자동으로 켜지 않고 안내만 둔다 (W20-6, 사용자 결정).
     * 문구에 차단·우회·사이트 이름을 쓰지 않는다 (D-05, D-26).
     */
    fun noteRes(id: String): Int = if (id == "qtie-mobile-extra") R.string.filterlist_qtie_mobile_extra_note else 0

    fun group(f: FilterList): String = DISPLAY.firstOrNull { it.id == f.id }?.group ?: f.source

    /** "출처 — 목록명" (예: "uBlock Origin — 기본"). */
    fun displayName(ctx: Context, f: FilterList): String {
        val d = DISPLAY.firstOrNull { it.id == f.id } ?: return f.title
        return "${d.group} — ${ctx.getString(d.nameRes)}"
    }

    fun byId(id: String): FilterList? = CATALOG.firstOrNull { it.id == id }

    val defaultIds: Set<String> get() = CATALOG.filter { it.defaultOn }.map { it.id }.toSet()

    /**
     * 2.5'te öntanımlı açılıp `KEY_LISTS_MIGRATED_V2` göçüyle herkese
     * zorla eklenen, bellek yüzünden geri alınan listeler.
     */
    val withdrawnDefaults: Set<String> = setOf("adguard-base", "adguard-tracking")
}
