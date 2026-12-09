package com.orbit.browser.backup

import com.orbit.browser.browser.command.Command

/** 백업에 넣을 수 있는 설정 값의 형식. 허용 목록의 한 항목이 하나씩 가진다. */
sealed class SettingType {
    /** 맞으면 정규화한 값, 틀리면 null. */
    abstract fun accept(v: Any?): Any?

    object Bool : SettingType() {
        override fun accept(v: Any?): Any? = v as? Boolean
    }

    class IntRange(val range: kotlin.ranges.IntRange) : SettingType() {
        override fun accept(v: Any?): Any? {
            val n = when (v) {
                is Int -> v.toLong()
                is Long -> v
                is Double -> if (v == Math.floor(v) && !v.isInfinite()) v.toLong() else return null
                else -> return null
            }
            return if (n in range.first.toLong()..range.last.toLong()) n.toInt() else null
        }
    }

    /** 문자열. [allow]가 있으면 통과해야 한다. */
    class Str(val max: Int, val allow: ((String) -> Boolean)? = null) : SettingType() {
        override fun accept(v: Any?): Any? {
            val s = v as? String ?: return null
            if (s.length > max || s.any { it.isISOControl() }) return null
            return if (allow == null || allow.invoke(s)) s else null
        }
    }

    /** 명령 ID 목록. 모르는 ID가 있거나 [maxSize]를 넘으면 거부. */
    class Commands(val maxSize: Int, val allowEmpty: Boolean) : SettingType() {
        override fun accept(v: Any?): Any? {
            val l = (v as? List<*>)?.map { it as? String ?: return null } ?: return null
            if (l.size > maxSize || (!allowEmpty && l.isEmpty())) return null
            return if (l.all { Command.fromId(it) != null }) l else null
        }
    }

    /** 주소창 줄 구성 (W16). */
    object AddressBarItems : SettingType() {
        override fun accept(v: Any?): Any? {
            val l = (v as? List<*>)?.map { it as? String ?: return null } ?: return null
            return if (com.orbit.browser.ui.chrome.AddressBarModel.isValid(l)) l else null
        }
    }

    /** 문자열 목록. 항목마다 [allow]를 통과해야 한다. */
    class StrList(val maxSize: Int, val itemMax: Int, val allow: (String) -> Boolean) : SettingType() {
        override fun accept(v: Any?): Any? {
            val l = (v as? List<*>)?.map { it as? String ?: return null } ?: return null
            if (l.size > maxSize || l.any { it.length > itemMax || it.any { c -> c.isISOControl() } || !allow(it) }) return null
            return l
        }
    }

    /** 제스처(U/D/L/R 1~3글자) → 명령 ID. */
    object GestureMap : SettingType() {
        override fun accept(v: Any?): Any? {
            val m = v as? Map<*, *> ?: return null
            if (m.size > 64) return null
            val out = LinkedHashMap<String, String>()
            for ((k, c) in m) {
                if (k !is String || c !is String) return null
                if (k.isEmpty() || k.length > 3 || !k.all { it in "UDLR" } || Command.fromId(c) == null) return null
                out[k] = c
            }
            return out
        }
    }
}

/**
 * 백업 설정의 허용 목록. [PrefsBackupPort]의 표와 [BackupValidator]가 같은 정의를 쓴다.
 * 여기 없는 키는 파일에 있어도 받지 않는다(쿠키·비밀번호 같은 값은 애초에 표에 없다).
 */
object BackupSettings {
    const val GESTURE_MAP = "gestureMap"

    private fun httpUrl(s: String) = BackupValidator.isValidUrl(s)

    private val bool = SettingType.Bool

    val defs: Map<String, SettingType> = linkedMapOf<String, SettingType>().apply {
        put("searchEngine", SettingType.Str(2_048) { httpUrl(it) })
        put("homePage", SettingType.Str(2_048) { it == "orbit://home" || httpUrl(it) })
        put("appLanguage", SettingType.Str(16) { it in setOf("SYSTEM", "KO", "EN") })
        for (k in listOf(
            "searchSuggestions", "javaScriptEnabled", "blockThirdPartyCookies", "doNotTrack", "safeBrowsing",
            "saveHistory", "clearOnExit", "adBlockEnabled", "cosmeticFiltering", "genericCosmetic", "forceDarkWeb",
            "blockImages", "optimizations", "turboPack", "turboContentVis", "turboNoAnim", "turboLibCache", "gpuEase",
            "restoreTabs", "showTabStrip", "showBottomBar", "bottomBarFixed", "topAutoHide", "backClosesTab",
            "showMostVisited", "largeTouchTargets", "forceZoom", "pullToRefresh", "swipeTabs", "pieControl",
            "gestures", "gestureVisible", "gestureHaptics", "videoSeek", "videoRateGesture", "videoZoom", "soundAfterTouch", "pieLeft", "pieRight", "pieZoneVisible",
            // 고급 설정 (W30)
            "shieldDiag", "dsNoAutoplay", "dsLowQuality", "dsLazyImages", "dsNoPrefetch", "dsSaveData",
            // W31
            "popupBlock", "httpsFirst", "dlAsk",
            // W34
            "dsMobileOnly",
        )) put(k, bool)
        // W34: 종료할 때 지울 항목 (BrowsingData.Item의 key를 쉼표로)
        put("clearExitItems", SettingType.Str(64) { s -> s.isEmpty() || s.split(',').all { it in setOf("history", "cookies", "cache", "downloads", "tabs", "site") } })
        put("pieZoneStart", SettingType.IntRange(25..75))
        put("pieZoneEnd", SettingType.IntRange(25..75))
        put("pieEdgeDp", SettingType.IntRange(12..40))
        put("videoSeekSens", SettingType.IntRange(0..2))
        put("gestureStart", SettingType.IntRange(0..1))
        put("gestureSens", SettingType.IntRange(0..2))
        put("videoSeekExclude", SettingType.StrList(com.orbit.browser.protect.ProtectHosts.MAX, 260) { com.orbit.browser.protect.ProtectHosts.normalize(it) == it })
        put("httpAllow", SettingType.StrList(com.orbit.browser.protect.ProtectHosts.MAX, 260) { com.orbit.browser.protect.ProtectHosts.normalize(it) == it })
        put("popupAllow", SettingType.StrList(com.orbit.browser.protect.ProtectHosts.MAX, 260) { com.orbit.browser.protect.ProtectHosts.normalize(it) == it })
        put("theme", SettingType.IntRange(0..2))
        put("liveTabLimit", SettingType.IntRange(1..8))
        put(SettingsKeys.TOP_SIZE, SettingType.IntRange(0..3))
        put(SettingsKeys.BOTTOM_SIZE, SettingType.IntRange(0..3))
        put(SettingsKeys.LOCAL_COLUMNS, SettingType.IntRange(3..6))
        put("textZoom", SettingType.IntRange(50..200))
        put("minFontSize", SettingType.IntRange(1..24))
        put(SettingsKeys.BOTTOM_MAIN, SettingType.Commands(Command.MAX_PER_ROW, allowEmpty = false))
        put(SettingsKeys.BOTTOM_SUB, SettingType.Commands(Command.MAX_PER_ROW, allowEmpty = true))
        put("pieActions", SettingType.Commands(Command.MAX_PER_ROW, allowEmpty = false))
        put(GESTURE_MAP, SettingType.GestureMap)
        // 보호 연결·주소창 버튼 (W16)
        put("protectScope", SettingType.IntRange(0..2))
        put("protectHosts", SettingType.StrList(com.orbit.browser.protect.ProtectHosts.MAX, 260) { com.orbit.browser.protect.ProtectHosts.normalize(it) == it })
        put("protectMode", SettingType.Str(32) { m -> com.orbit.browser.protect.ProtectProxy.Mode.entries.any { it.name == m } })
        put("protectDoh", SettingType.Str(16) { it in com.orbit.browser.data.Prefs.PROTECT_DOH_KEYS })
        put("protectDohUrl", SettingType.Str(2_048) { it.isEmpty() || (it.startsWith("https://") && httpUrl(it)) })
        put("protectUpstream", SettingType.Str(512) { it.isEmpty() || com.orbit.browser.protect.Upstream.isValid(it) })
        put("addressBarItems", SettingType.AddressBarItems)
    }

    /** 허용된 키이고 형식이 맞으면 정규화한 값. 아니면 null. */
    fun normalize(key: String, v: Any?): Any? = defs[key]?.accept(v)

    /** 제외 이유. 통과하면 null. */
    fun rejectReason(key: String, v: Any?): String? {
        val t = defs[key] ?: return "unknown setting"
        if (v == null) return "null value"
        if (t.accept(v) != null) return null
        return if (t is SettingType.IntRange && (v is Int || v is Long || v is Double)) "out of range" else "wrong type or value"
    }
}
