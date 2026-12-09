package com.orbit.browser.backup

import android.content.Context
import androidx.core.content.edit
import com.orbit.browser.data.Prefs

/**
 * [Prefs]를 백업 범주로 읽고 쓰는 구현. 백업에 넣는 설정은 아래 표의 키뿐이다(허용 목록 방식).
 * 세션, 저장된 탭, 엔진 캐시·도장, 차단 횟수, 마지막 갱신 시각은 일부러 뺐다.
 */
class PrefsBackupPort(context: Context, private val prefs: Prefs) : BackupSettingsPort {

    // allowlist는 Prefs에 전체를 읽는 공개 통로가 없어 같은 파일을 직접 읽는다. Prefs의 변경 감시가 캐시를 갱신한다.
    private val sp = context.applicationContext.getSharedPreferences("orbit", Context.MODE_PRIVATE)

    override fun readSettings(): Map<String, Any?> = table.associate { it.key to it.read(prefs) }

    // 검사기와 같은 정의([BackupSettings])로 한 번 더 걸러 형식이 틀린 값이 Prefs에 닿지 않게 한다.
    override fun writeSettings(values: Map<String, Any?>) {
        val byKey = table.associateBy { it.key }
        for ((k, v) in values) {
            val clean = BackupSettings.normalize(k, v) ?: continue
            byKey[k]?.write?.invoke(prefs, clean)
        }
    }

    override fun readSitePolicies(): List<SitePolicy> {
        val overrides = prefs.siteOverrides
        val allow = sp.getStringSet("allowlist", null).orEmpty()
        return (overrides.keys + allow).toSortedSet().map { h ->
            SitePolicy(h, h in allow, overrides[h].orEmpty())
        }
    }

    override fun writeSitePolicies(policies: List<SitePolicy>) {
        prefs.siteOverrides = policies.filter { it.features.isNotEmpty() }.associate { it.host to it.features }
        val allow = policies.filter { it.allowlisted }.map { it.host }.toSet()
        // Prefs.setAllowlisted를 호스트마다 부르면 비워야 할 항목을 못 지우므로 한 번에 쓴다. 변경 감시가 캐시를 갱신한다.
        sp.edit { putStringSet("allowlist", allow) }
    }

    override fun readSubscriptions() = SubscriptionData(
        enabledListIds = prefs.enabledLists.toList().sorted(),
        customFilterUrls = prefs.customFilterUrls.toList().sorted(),
        customRules = prefs.customRules,
    )

    override fun writeSubscriptions(s: SubscriptionData) {
        // 예전 판의 백업에는 이름이 바뀌기 전의 목록 id가 있을 수 있다 (W28: qrbit-mobile-extra → qtie-mobile-extra)
        prefs.enabledLists = com.orbit.browser.adblock.FilterLists.currentIds(s.enabledListIds)
        prefs.customFilterUrls = s.customFilterUrls.toSet()
        prefs.customRules = s.customRules
    }

    companion object {
        private class S(val key: String, val read: (Prefs) -> Any?, val write: (Prefs, Any?) -> Unit)

        private val table: List<S> = listOf(
            S("searchEngine", { it.searchEngine }, { p, v -> (v as? String)?.let { p.searchEngine = it } }),
            S("searchSuggestions", { it.searchSuggestions }, { p, v -> (v as? Boolean)?.let { p.searchSuggestions = it } }),
            S("homePage", { it.homePage }, { p, v -> (v as? String)?.let { p.homePage = it } }),
            S("javaScriptEnabled", { it.javaScriptEnabled }, { p, v -> (v as? Boolean)?.let { p.javaScriptEnabled = it } }),
            S("blockThirdPartyCookies", { it.blockThirdPartyCookies }, { p, v -> (v as? Boolean)?.let { p.blockThirdPartyCookies = it } }),
            S("doNotTrack", { it.doNotTrack }, { p, v -> (v as? Boolean)?.let { p.doNotTrack = it } }),
            S("safeBrowsing", { it.safeBrowsing }, { p, v -> (v as? Boolean)?.let { p.safeBrowsing = it } }),
            S("saveHistory", { it.saveHistory }, { p, v -> (v as? Boolean)?.let { p.saveHistory = it } }),
            S("clearOnExit", { it.clearOnExit }, { p, v -> (v as? Boolean)?.let { p.clearOnExit = it } }),
            S("adBlockEnabled", { it.adBlockEnabled }, { p, v -> (v as? Boolean)?.let { p.adBlockEnabled = it } }),
            S("cosmeticFiltering", { it.cosmeticFiltering }, { p, v -> (v as? Boolean)?.let { p.cosmeticFiltering = it } }),
            S("genericCosmetic", { it.genericCosmetic }, { p, v -> (v as? Boolean)?.let { p.genericCosmetic = it } }),
            S("theme", { it.theme }, { p, v -> (v as? Number)?.let { p.theme = it.toInt() } }),
            S("forceDarkWeb", { it.forceDarkWeb }, { p, v -> (v as? Boolean)?.let { p.forceDarkWeb = it } }),
            S("liveTabLimit", { it.liveTabLimit }, { p, v -> (v as? Number)?.let { p.liveTabLimit = it.toInt() } }),
            S("blockImages", { it.blockImages }, { p, v -> (v as? Boolean)?.let { p.blockImages = it } }),
            S("optimizations", { it.optimizations }, { p, v -> (v as? Boolean)?.let { p.optimizations = it } }),
            S("turboPack", { it.turboPack }, { p, v -> (v as? Boolean)?.let { p.turboPack = it } }),
            S("turboContentVis", { it.turboContentVis }, { p, v -> (v as? Boolean)?.let { p.turboContentVis = it } }),
            S("turboNoAnim", { it.turboNoAnim }, { p, v -> (v as? Boolean)?.let { p.turboNoAnim = it } }),
            S("turboLibCache", { it.turboLibCache }, { p, v -> (v as? Boolean)?.let { p.turboLibCache = it } }),
            S("gpuEase", { it.gpuEase }, { p, v -> (v as? Boolean)?.let { p.gpuEase = it } }),
            S("restoreTabs", { it.restoreTabs }, { p, v -> (v as? Boolean)?.let { p.restoreTabs = it } }),
            S("showTabStrip", { it.showTabStrip }, { p, v -> (v as? Boolean)?.let { p.showTabStrip = it } }),
            S(SettingsKeys.TOP_SIZE, { it.topSizeLevel }, { p, v -> (v as? Number)?.let { p.topSizeLevel = it.toInt() } }),
            S(SettingsKeys.BOTTOM_SIZE, { it.bottomSizeLevel }, { p, v -> (v as? Number)?.let { p.bottomSizeLevel = it.toInt() } }),
            S("showBottomBar", { it.showBottomBar }, { p, v -> (v as? Boolean)?.let { p.showBottomBar = it } }),
            S("bottomBarFixed", { it.bottomBarFixed }, { p, v -> (v as? Boolean)?.let { p.bottomBarFixed = it } }),
            S("topAutoHide", { it.topAutoHide }, { p, v -> (v as? Boolean)?.let { p.topAutoHide = it } }),
            S("backClosesTab", { it.backClosesTab }, { p, v -> (v as? Boolean)?.let { p.backClosesTab = it } }),
            S(SettingsKeys.BOTTOM_MAIN, { it.bottomMainActions }, { p, v -> strings(v)?.takeIf { it.isNotEmpty() }?.let { p.bottomMainActions = it } }),
            S(SettingsKeys.BOTTOM_SUB, { it.bottomSubActions }, { p, v -> strings(v)?.let { p.bottomSubActions = it } }),
            S(SettingsKeys.LOCAL_COLUMNS, { it.localColumns }, { p, v -> (v as? Number)?.let { p.localColumns = it.toInt() } }),
            S("showMostVisited", { it.showMostVisited }, { p, v -> (v as? Boolean)?.let { p.showMostVisited = it } }),
            S("largeTouchTargets", { it.largeTouchTargets }, { p, v -> (v as? Boolean)?.let { p.largeTouchTargets = it } }),
            S("appLanguage", { it.appLanguage }, { p, v -> (v as? String)?.let { p.appLanguage = it } }),
            S("textZoom", { it.textZoom }, { p, v -> (v as? Number)?.let { p.textZoom = it.toInt() } }),
            S("minFontSize", { it.minFontSize }, { p, v -> (v as? Number)?.let { p.minFontSize = it.toInt() } }),
            S("forceZoom", { it.forceZoom }, { p, v -> (v as? Boolean)?.let { p.forceZoom = it } }),
            S("pullToRefresh", { it.pullToRefresh }, { p, v -> (v as? Boolean)?.let { p.pullToRefresh = it } }),
            S("swipeTabs", { it.swipeTabs }, { p, v -> (v as? Boolean)?.let { p.swipeTabs = it } }),
            S("pieControl", { it.pieControl }, { p, v -> (v as? Boolean)?.let { p.pieControl = it } }),
            S("pieLeft", { it.pieLeft }, { p, v -> (v as? Boolean)?.let { p.pieLeft = it } }),
            S("pieRight", { it.pieRight }, { p, v -> (v as? Boolean)?.let { p.pieRight = it } }),
            S("pieZoneVisible", { it.pieZoneVisible }, { p, v -> (v as? Boolean)?.let { p.pieZoneVisible = it } }),
            S("pieZoneStart", { it.pieZoneStart }, { p, v -> (v as? Number)?.let { p.pieZoneStart = it.toInt() } }),
            S("pieZoneEnd", { it.pieZoneEnd }, { p, v -> (v as? Number)?.let { p.pieZoneEnd = it.toInt() } }),
            S("pieEdgeDp", { it.pieEdgeDp }, { p, v -> (v as? Number)?.let { p.pieEdgeDp = it.toInt() } }),
            S("videoSeek", { it.videoSeek }, { p, v -> (v as? Boolean)?.let { p.videoSeek = it } }),
            S("videoSeekSens", { it.videoSeekSens }, { p, v -> (v as? Number)?.let { p.videoSeekSens = it.toInt() } }),
            S("videoRateGesture", { it.videoRateGesture }, { p, v -> (v as? Boolean)?.let { p.videoRateGesture = it } }),
            S("videoZoom", { it.videoZoom }, { p, v -> (v as? Boolean)?.let { p.videoZoom = it } }),
            S("soundAfterTouch", { it.soundAfterTouch }, { p, v -> (v as? Boolean)?.let { p.soundAfterTouch = it } }),
            // 고급 설정 (W30)
            S("shieldDiag", { it.shieldDiag }, { p, v -> (v as? Boolean)?.let { p.shieldDiag = it } }),
            S("dsNoAutoplay", { it.dsNoAutoplay }, { p, v -> (v as? Boolean)?.let { p.dsNoAutoplay = it } }),
            S("dsLowQuality", { it.dsLowQuality }, { p, v -> (v as? Boolean)?.let { p.dsLowQuality = it } }),
            S("dsLazyImages", { it.dsLazyImages }, { p, v -> (v as? Boolean)?.let { p.dsLazyImages = it } }),
            S("dsNoPrefetch", { it.dsNoPrefetch }, { p, v -> (v as? Boolean)?.let { p.dsNoPrefetch = it } }),
            S("dsSaveData", { it.dsSaveData }, { p, v -> (v as? Boolean)?.let { p.dsSaveData = it } }),
            // W34
            S("dsMobileOnly", { it.dsMobileOnly }, { p, v -> (v as? Boolean)?.let { p.dsMobileOnly = it } }),
            S("clearExitItems", { it.clearExitItems }, { p, v -> (v as? String)?.let { p.clearExitItems = com.orbit.browser.data.BrowsingData.Item.format(com.orbit.browser.data.BrowsingData.Item.parse(it)) } }),
            S("gestureStart", { it.gestureStart }, { p, v -> (v as? Number)?.let { p.gestureStart = it.toInt() } }),
            S("gestureSens", { it.gestureSens }, { p, v -> (v as? Number)?.let { p.gestureSens = it.toInt() } }),
            S("videoSeekExclude", { it.videoSeekExclude }, { p, v -> strings(v)?.let { p.videoSeekExclude = com.orbit.browser.protect.ProtectHosts.parse(it.joinToString("\n")) } }),
            S("popupAllow", { it.popupAllow }, { p, v -> strings(v)?.let { p.popupAllow = com.orbit.browser.protect.ProtectHosts.parse(it.joinToString("\n")) } }),
            S("httpAllow", { it.httpAllow }, { p, v -> strings(v)?.let { p.httpAllow = com.orbit.browser.protect.ProtectHosts.parse(it.joinToString("\n")) } }),
            S("httpsFirst", { it.httpsFirst }, { p, v -> (v as? Boolean)?.let { p.httpsFirst = it } }),
            S("dlAsk", { it.dlAsk }, { p, v -> (v as? Boolean)?.let { p.dlAsk = it } }),
            S("popupBlock", { it.popupBlock }, { p, v -> (v as? Boolean)?.let { p.popupBlock = it } }),
            S("pieActions", { it.pieActions }, { p, v -> strings(v)?.takeIf { it.isNotEmpty() }?.let { p.pieActions = it } }),
            S("gestures", { it.gestures }, { p, v -> (v as? Boolean)?.let { p.gestures = it } }),
            S(BackupSettings.GESTURE_MAP, { it.gestureMap }, { p, v -> gestureMap(v)?.takeIf { it.isNotEmpty() }?.let { p.gestureMap = it } }),
            S("gestureVisible", { it.gestureVisible }, { p, v -> (v as? Boolean)?.let { p.gestureVisible = it } }),
            S("gestureHaptics", { it.gestureHaptics }, { p, v -> (v as? Boolean)?.let { p.gestureHaptics = it } }),
            // 보호 연결·주소창 버튼 (W16)
            S("protectScope", { it.protectScope }, { p, v -> (v as? Number)?.let { p.protectScope = it.toInt() } }),
            S("protectHosts", { it.protectHosts }, { p, v -> strings(v)?.let { p.protectHosts = com.orbit.browser.protect.ProtectHosts.parse(it.joinToString("\n")) } }),
            S("protectMode", { it.protectMode }, { p, v -> (v as? String)?.let { p.protectMode = it } }),
            S("protectDoh", { it.protectDoh }, { p, v -> (v as? String)?.let { p.protectDoh = it } }),
            S("protectDohUrl", { it.protectDohUrl }, { p, v -> (v as? String)?.let { p.protectDohUrl = it } }),
            S("protectUpstream", { it.protectUpstream }, { p, v -> (v as? String)?.let { p.protectUpstream = it } }),
            S("addressBarItems", { it.addressBarItems }, { p, v -> strings(v)?.let { p.addressBarItems = it } }),
        )

        private fun strings(v: Any?): List<String>? = (v as? List<*>)?.takeIf { l -> l.all { it is String } }?.map { it as String }

        private fun gestureMap(v: Any?): Map<String, String>? =
            (v as? Map<*, *>)?.takeIf { m -> m.all { (k, c) -> k is String && c is String } }?.entries?.associate { it.key as String to it.value as String }

        /** 시험용: 표에 있는 키 전체. [BackupSettings.defs]와 같아야 한다. */
        val KEYS: Set<String> get() = table.map { it.key }.toSet()
    }
}
