package com.orbit.browser.ui

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import com.orbit.browser.R
import com.orbit.browser.backup.BackupCategory
import com.orbit.browser.backup.BackupError
import com.orbit.browser.backup.BackupException
import com.orbit.browser.backup.BackupService
import com.orbit.browser.backup.ImportPreview
import com.orbit.browser.data.BrowserDb
import com.orbit.browser.ui.bottombar.BottomBarConfigActivity
import androidx.activity.result.contract.ActivityResultContracts
import android.net.Uri
import com.orbit.browser.adblock.AdblockService
import com.orbit.browser.adblock.FilterLists
import com.orbit.browser.data.BrowsingData
import com.orbit.browser.data.Prefs
import com.orbit.browser.databinding.ActivitySettingsBinding
import com.orbit.browser.databinding.RowSettingBinding

/**
 * Ayarlar. `androidx.preference` yerine düz görünümler kullanıldı: bir
 * tarayıcıya kütüphane ve açılış maliyeti eklemeye değmiyor.
 */
class SettingsActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySettingsBinding
    private lateinit var prefs: Prefs
    private lateinit var adblock: AdblockService

    /** 고급 설정 화면으로 열렸는가 (W30, 그 전의 개발자용 고급 설정 W29). 같은 Activity가 항목만 바꿔 그린다. */
    private var advMode = false

    private val exportLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri -> if (uri != null) runExport(uri) }

    private val importLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> if (uri != null) runInspect(uri) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setupSystemBars()

        prefs = Prefs(this)
        adblock = AdblockService.get(this)

        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        binding.toolbar.setNavigationOnClickListener { finish() }
        binding.settingsContainer.limitContentWidth()
        advMode = intent.getBooleanExtra(EXTRA_ADVANCED, false)
        if (advMode) supportActionBar?.setTitle(R.string.adv_title)

        build()
    }

    companion object {
        /** true면 고급 설정 화면으로 연다 (W30). */
        const val EXTRA_ADVANCED = "advanced"
    }

    private fun setupSystemBars() {
        val isNight = (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES
        val controller = androidx.core.view.WindowCompat.getInsetsController(window, window.decorView)
        controller.isAppearanceLightStatusBars = !isNight
        controller.isAppearanceLightNavigationBars = !isNight
    }

    private fun build() {
        val c = binding.settingsContainer
        c.removeAllViews()
        if (advMode) { buildAdvanced(); return }

        header(R.string.settings_general)
        action(getString(R.string.search_engine), currentSearchName()) { chooseSearchEngine() }
        switch(
            getString(R.string.pref_search_suggestions),
            getString(R.string.pref_search_suggestions_sum),
            prefs.searchSuggestions
        ) { prefs.searchSuggestions = it }
        action(getString(R.string.home_page), homePageSummary()) { editHomePage() }

        header(R.string.set_group_screen)
        switch(getString(R.string.set_tab_strip), null, prefs.showTabStrip) { prefs.showTabStrip = it }
        action(getString(R.string.set_top_size), levelName(prefs.topSizeLevel)) {
            chooseLevel(R.string.set_top_size, prefs.topSizeLevel) { prefs.topSizeLevel = it }
        }
        action(getString(R.string.set_bottom_size), levelName(prefs.bottomSizeLevel)) {
            chooseLevel(R.string.set_bottom_size, prefs.bottomSizeLevel) { prefs.bottomSizeLevel = it }
        }
        switch(
            getString(R.string.set_large_touch), getString(R.string.set_large_touch_sum),
            prefs.largeTouchTargets
        ) { prefs.largeTouchTargets = it }
        switch(getString(R.string.set_show_bottom_bar), null, prefs.showBottomBar) {
            prefs.showBottomBar = it
        }
        switch(
            getString(R.string.set_bottom_fixed), getString(R.string.set_bottom_fixed_sum),
            prefs.bottomBarFixed
        ) { prefs.bottomBarFixed = it }
        switch(getString(R.string.set_top_auto_hide), null, prefs.topAutoHide) {
            prefs.topAutoHide = it
        }
        action(getString(R.string.set_bottom_config), getString(R.string.set_bottom_config_sum)) {
            startActivity(android.content.Intent(this, BottomBarConfigActivity::class.java))
        }
        action(getString(R.string.address_bar_config), getString(R.string.address_bar_config_desc)) {
            startActivity(android.content.Intent(this, com.orbit.browser.ui.chrome.AddressBarConfigActivity::class.java))
        }

        header(R.string.set_group_navigation)
        switch(
            getString(R.string.set_back_closes_tab), getString(R.string.set_back_closes_tab_sum),
            prefs.backClosesTab
        ) { prefs.backClosesTab = it }
        switch(
            getString(R.string.pref_restore_tabs),
            getString(R.string.pref_restore_tabs_sum),
            prefs.restoreTabs
        ) {
            prefs.restoreTabs = it
            if (!it) prefs.savedSession = ""
        }
        action(getString(R.string.pref_live_tabs), prefs.liveTabLimit.toString()) {
            chooseLiveTabs()
        }

        header(R.string.set_group_local)
        action(getString(R.string.set_local_columns), prefs.localColumns.toString()) { chooseColumns() }
        switch(
            getString(R.string.set_most_visited), getString(R.string.set_most_visited_sum),
            prefs.showMostVisited
        ) { prefs.showMostVisited = it }

        header(R.string.set_group_data)
        action(getString(R.string.set_backup_export), getString(R.string.set_backup_export_sum)) {
            exportLauncher.launch(SettingsRules.backupFileName(System.currentTimeMillis()))
        }
        action(getString(R.string.set_backup_import), getString(R.string.set_backup_import_sum)) {
            importLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
        }

        header(R.string.set_group_language)
        action(getString(R.string.set_language), languageName()) { chooseLanguage() }

        header(R.string.settings_blocking)
        switch(
            getString(R.string.pref_adblock), getString(R.string.pref_adblock_sum),
            prefs.adBlockEnabled
        ) { prefs.adBlockEnabled = it }
        switch(
            getString(R.string.pref_cosmetic), getString(R.string.pref_cosmetic_sum),
            prefs.cosmeticFiltering
        ) { prefs.cosmeticFiltering = it }
        // 필터 상세(상태·출처·라이선스·갱신·사용자 목록)는 ADB2의 필터 화면에서
        action(getString(R.string.pref_filter_lists), listSummary()) {
            startActivity(android.content.Intent(this, com.orbit.browser.ui.filters.FiltersActivity::class.java))
        }
        action(getString(R.string.pref_update_lists), updateSummary()) { updateLists() }

        header(R.string.settings_privacy)
        switch(getString(R.string.pref_3p_cookies), null, prefs.blockThirdPartyCookies) {
            prefs.blockThirdPartyCookies = it
        }
        switch(getString(R.string.pref_dnt), null, prefs.doNotTrack) { prefs.doNotTrack = it }
        switch(
            getString(R.string.pref_safe_browsing), getString(R.string.pref_safe_browsing_sum),
            prefs.safeBrowsing
        ) { prefs.safeBrowsing = it }
        switch(getString(R.string.pref_history), null, prefs.saveHistory) { prefs.saveHistory = it }
        switch(getString(R.string.pref_clear_exit), null, prefs.clearOnExit) {
            prefs.clearOnExit = it
        }
        action(getString(R.string.pref_clear_now), null) {
            BrowsingData.clear(this)
            toast(getString(R.string.data_cleared))
        }

        header(R.string.settings_performance)
        switch(
            getString(R.string.pref_block_images), getString(R.string.pref_block_images_sum),
            prefs.blockImages
        ) { prefs.blockImages = it }
        switch(
            getString(R.string.pref_optimizations), getString(R.string.pref_optimizations_sum),
            prefs.optimizations
        ) { prefs.optimizations = it }
        switch(
            getString(R.string.pref_turbo_gpu), getString(R.string.pref_turbo_gpu_sum),
            prefs.gpuEase
        ) { prefs.gpuEase = it }
        action(
            getString(R.string.pref_site_exceptions), getString(R.string.pref_site_exceptions_sum)
        ) { chooseSiteExceptions() }

        header(R.string.settings_appearance)
        action(getString(R.string.pref_theme), themeName()) { chooseTheme() }
        switch(getString(R.string.pref_force_dark), null, prefs.forceDarkWeb) {
            prefs.forceDarkWeb = it
        }

        header(R.string.a11y_group)
        action(getString(R.string.a11y_text_zoom), "${prefs.textZoom}%") {
            chooseNumber(R.string.a11y_text_zoom, (50..200 step 10).toList(), prefs.textZoom, "%") {
                prefs.textZoom = it
            }
        }
        action(getString(R.string.a11y_min_font), "${prefs.minFontSize}") {
            chooseNumber(R.string.a11y_min_font, (1..24).toList(), prefs.minFontSize, "") {
                prefs.minFontSize = it
            }
        }
        switch(
            getString(R.string.a11y_force_zoom), getString(R.string.a11y_force_zoom_sum),
            prefs.forceZoom
        ) { prefs.forceZoom = it }

        header(R.string.gesture_group)
        switch(getString(R.string.gesture_pull_refresh), null, prefs.pullToRefresh) {
            prefs.pullToRefresh = it
        }
        switch(
            getString(R.string.settings_gesture_swipe_tabs), getString(R.string.gesture_swipe_tabs_sum),
            prefs.swipeTabs
        ) { prefs.swipeTabs = it }
        switch(getString(R.string.settings_gesture_pie), null, prefs.pieControl) { prefs.pieControl = it }
        switch(getString(R.string.video_seek_title), getString(R.string.video_seek_sum), prefs.videoSeek) {
            prefs.videoSeek = it
            build()
        }
        switch(getString(R.string.video_rate_title), getString(R.string.video_rate_sum), prefs.videoRateGesture) {
            prefs.videoRateGesture = it
            build()
        }
        switch(getString(R.string.sound_after_touch_title), getString(R.string.sound_after_touch_sum), prefs.soundAfterTouch) {
            prefs.soundAfterTouch = it
        }
        switch(getString(R.string.settings_gesture_draw), null, prefs.gestures) { prefs.gestures = it }
        switch(getString(R.string.gesture_visible), null, prefs.gestureVisible) {
            prefs.gestureVisible = it
        }
        action(getString(R.string.gesture_commands), getString(R.string.gesture_commands_sum)) {
            try {
                startActivity(
                    android.content.Intent().setClassName(
                        this, "com.orbit.browser.ui.gesture.GestureSettingsActivity"
                    )
                )
            } catch (e: android.content.ActivityNotFoundException) {
                toast(getString(R.string.gesture_unavailable))
            }
        }

        // 고급 설정 (W30): 늘 보인다. 들어갈 때 경고를 한 번 띄운다(다시 보지 않기 가능).
        // 여기로 옮긴 것: 메모리에 유지할 탭 수, 터보 팩, 일반 요소 숨김 필터, 사용자 규칙·필터 주소, 영상 스와이프 속도·끌 사이트,
        // JavaScript, 홈 바로가기 초기화, 마지막 충돌 기록.
        header(R.string.adv_title)
        action(getString(R.string.adv_title), getString(R.string.adv_entry_sum)) { openAdvanced() }

        header(R.string.settings_about)
        // 사용법 안내 다시 보기 (W26)
        action(getString(R.string.guide_again), getString(R.string.guide_again_sum)) { GuideDialog.show(this) }
        action(getString(R.string.pref_about_orbit), getString(R.string.pref_about_orbit_sum, com.orbit.browser.BuildConfig.VERSION_NAME)) {
            startActivity(android.content.Intent(this, AboutActivity::class.java))
        }

        // Motor durumu, en altta bilgi satırı olarak.
        action(getString(R.string.app_name), engineSummary(), null)
    }

    // ------------------------------------------------------------------ 고급 설정 (W30, 명세 8.1)

    /** 고급 설정에 들어간다. 경고를 한 번 보이고, "다시 보지 않기"를 고르면 다음부터 바로 연다. */
    private fun openAdvanced() {
        val go = { startActivity(android.content.Intent(this, SettingsActivity::class.java).putExtra(EXTRA_ADVANCED, true)) }
        if (prefs.advWarnSkip) { go(); return }
        val skip = android.widget.CheckBox(this).apply { setText(R.string.adv_warn_skip) }
        val msg = android.widget.TextView(this).apply {
            setText(R.string.adv_warn_msg)
            textSize = 15f
            setPadding(0, 0, 0, (12 * resources.displayMetrics.density).toInt())
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(msg)
            addView(skip)
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.adv_title)
            .setView(pad(box))
            .setPositiveButton(R.string.adv_warn_continue) { _, _ ->
                if (skip.isChecked) prefs.advWarnSkip = true
                go()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    /** 지금 그리는 묶음의 저장 키와 화면 전체의 저장 키. "이 묶음 초기화"·"전체 초기화"가 지운다. */
    private val advGroupKeys = mutableListOf<String>()
    private val advAllKeys = mutableListOf<String>()

    private fun track(vararg keys: String) { advGroupKeys += keys; advAllKeys += keys }

    /** 이 줄을 길게 누르면 기본값([defaultText])으로 되돌린다. 묶음·전체 초기화 대상에도 넣는다. */
    private fun RowSettingBinding.resettable(defaultText: String, vararg keys: String): RowSettingBinding {
        track(*keys)
        val title = rowTitle.text.toString()
        root.setOnLongClickListener {
            AlertDialog.Builder(this@SettingsActivity)
                .setTitle(title)
                .setMessage(getString(R.string.adv_reset_item_msg, defaultText))
                .setPositiveButton(R.string.adv_reset_item) { _, _ -> resetKeys(keys.toList()) }
                .setNegativeButton(R.string.cancel, null)
                .show()
            true
        }
        return this
    }

    private fun resetKeys(keys: List<String>) {
        prefs.resetToDefault(keys)
        toast(getString(R.string.adv_reset_done))
        build()
    }

    /** 묶음 끝의 "이 묶음 초기화". 되돌릴 설정이 없는 묶음에는 넣지 않는다. */
    private fun groupReset(nameRes: Int) {
        val keys = advGroupKeys.toList()
        advGroupKeys.clear()
        if (keys.isEmpty()) return
        action(getString(R.string.adv_reset_group), null) {
            AlertDialog.Builder(this)
                .setTitle(R.string.adv_reset_group)
                .setMessage(getString(R.string.adv_reset_group_q, getString(nameRes)))
                .setPositiveButton(R.string.adv_reset_item) { _, _ -> resetKeys(keys) }
                .setNegativeButton(R.string.cancel, null)
                .show()
        }
    }

    /**
     * 고급 설정 (W30). 묶음: 성능·메모리 / 광고 차단·필터 / 영상 / 데이터 절약 / 개인정보·진단 / 문제 해결.
     * 직접 적는 목록(사용자 규칙, 사용자 필터 주소, 영상 제스처 끌 사이트)은 초기화 대상이 아니다: 편집 창에서 지운다.
     */
    private fun buildAdvanced() {
        advGroupKeys.clear(); advAllKeys.clear()
        val on = getString(R.string.adv_on)
        val off = getString(R.string.adv_off)
        note(getString(R.string.adv_hint))

        header(R.string.adv_group_perf)
        action(getString(R.string.pref_live_tabs), "${prefs.liveTabLimit} · ${getString(R.string.pref_live_tabs_sum)}") {
            chooseLiveTabs()
        }.resettable(Prefs.DEFAULT_LIVE_TABS.toString(), Prefs.AdvKey.LIVE_TABS)
        warning(getString(R.string.pref_turbo_warning))
        switch(getString(R.string.pref_turbo), null, prefs.turboPack) {
            prefs.turboPack = it
            build()
        }.resettable(off, Prefs.AdvKey.TURBO_PACK)
        if (prefs.turboPack) {
            switch(getString(R.string.pref_turbo_content_vis), null, prefs.turboContentVis) { prefs.turboContentVis = it }
                .resettable(on, Prefs.AdvKey.TURBO_CONTENT_VIS)
            switch(getString(R.string.pref_turbo_no_anim), null, prefs.turboNoAnim) { prefs.turboNoAnim = it }
                .resettable(on, Prefs.AdvKey.TURBO_NO_ANIM)
            switch(getString(R.string.pref_turbo_lib_cache), null, prefs.turboLibCache) { prefs.turboLibCache = it }
                .resettable(on, Prefs.AdvKey.TURBO_LIB_CACHE)
        } else {
            // 가려져 있어도 묶음·전체 초기화에는 들어간다
            track(Prefs.AdvKey.TURBO_CONTENT_VIS, Prefs.AdvKey.TURBO_NO_ANIM, Prefs.AdvKey.TURBO_LIB_CACHE)
        }
        groupReset(R.string.adv_group_perf)

        header(R.string.adv_group_filter)
        switch(
            getString(R.string.pref_generic_cosmetic), getString(R.string.pref_generic_cosmetic_sum),
            prefs.genericCosmetic
        ) { prefs.genericCosmetic = it }.resettable(on, Prefs.AdvKey.GENERIC_COSMETIC)
        action(getString(R.string.pref_custom_rules), getString(R.string.pref_custom_rules_sum)) { editCustomRules() }
        action(getString(R.string.pref_custom_urls), customUrlsSummary()) { editCustomFilterUrls() }
        switch(
            getString(R.string.adv_shield_diag), getString(R.string.adv_shield_diag_sum), prefs.shieldDiag
        ) { prefs.shieldDiag = it }.resettable(off, Prefs.AdvKey.SHIELD_DIAG)
        groupReset(R.string.adv_group_filter)

        header(R.string.adv_group_video)
        val sens = arrayOf(R.string.video_seek_sens_0, R.string.video_seek_sens_1, R.string.video_seek_sens_2).map { getString(it) }
        action(getString(R.string.video_seek_sens), sens[prefs.videoSeekSens]) {
            AlertDialog.Builder(this)
                .setTitle(R.string.video_seek_sens)
                .setSingleChoiceItems(sens.toTypedArray(), prefs.videoSeekSens) { d, i -> prefs.videoSeekSens = i; d.dismiss(); build() }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }.resettable(sens[1], Prefs.AdvKey.VIDEO_SEEK_SENS)
        val ex = prefs.videoSeekExclude
        action(getString(R.string.video_seek_exclude), ex.take(3).joinToString(", ") + if (ex.size > 3) " …" else "") {
            val input = EditText(this).apply {
                hint = getString(R.string.video_seek_exclude_hint)
                minLines = 3
                setText(com.orbit.browser.protect.ProtectHosts.toText(prefs.videoSeekExclude))
            }
            AlertDialog.Builder(this)
                .setTitle(R.string.video_seek_exclude)
                .setView(pad(input))
                .setPositiveButton(R.string.save) { _, _ ->
                    prefs.videoSeekExclude = com.orbit.browser.protect.ProtectHosts.parse(input.text.toString())
                    build()
                }
                .setNegativeButton(R.string.cancel, null)
                .show()
        }
        // 영상 탐색 곡선 튜닝: 휴대폰에서 값을 바로 고쳐 본다(백업 제외).
        action(getString(R.string.seektune_title),
            "g_min ${prefs.seekGMin}, v1 ${prefs.seekV1.toInt()}, v2 ${prefs.seekV2.toInt()}, g_max cap ${prefs.seekGMaxCap}") {
            val fields = listOf(prefs.seekGMin, prefs.seekV1, prefs.seekV2, prefs.seekGMaxCap).map { v ->
                EditText(this).apply {
                    inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
                    setText(v.toString())
                }
            }
            val names = listOf(R.string.seektune_gmin, R.string.seektune_v1, R.string.seektune_v2, R.string.seektune_gcap)
            val box = android.widget.LinearLayout(this).apply {
                orientation = android.widget.LinearLayout.VERTICAL
                fields.forEachIndexed { i, f -> addView(android.widget.TextView(context).apply { setText(names[i]) }); addView(f) }
            }
            AlertDialog.Builder(this)
                .setTitle(R.string.seektune_title)
                .setView(pad(box))
                .setPositiveButton(R.string.save) { _, _ ->
                    fields[0].text.toString().toFloatOrNull()?.let { prefs.seekGMin = it }
                    fields[1].text.toString().toFloatOrNull()?.let { prefs.seekV1 = it }
                    fields[2].text.toString().toFloatOrNull()?.let { prefs.seekV2 = it }
                    fields[3].text.toString().toFloatOrNull()?.let { prefs.seekGMaxCap = it }
                    build()
                }
                .setNeutralButton(R.string.seektune_reset) { _, _ -> prefs.resetSeekTuning(); build() }
                .setNegativeButton(R.string.cancel, null)
                .show()
        }.resettable("g_min 0.05, v1 150, v2 1500, g_max cap 3", *Prefs.AdvKey.SEEK_TUNING.toTypedArray())
        groupReset(R.string.adv_group_video)

        header(R.string.adv_group_data)
        switch(getString(R.string.ds_no_autoplay), getString(R.string.ds_no_autoplay_sum), prefs.dsNoAutoplay) {
            prefs.dsNoAutoplay = it
        }.resettable(off, Prefs.AdvKey.DS_NO_AUTOPLAY)
        switch(getString(R.string.ds_low_quality), getString(R.string.ds_low_quality_sum), prefs.dsLowQuality) {
            prefs.dsLowQuality = it
        }.resettable(off, Prefs.AdvKey.DS_LOW_QUALITY)
        switch(getString(R.string.ds_lazy_images), getString(R.string.ds_lazy_images_sum), prefs.dsLazyImages) {
            prefs.dsLazyImages = it
        }.resettable(off, Prefs.AdvKey.DS_LAZY_IMAGES)
        switch(getString(R.string.ds_no_prefetch), getString(R.string.ds_no_prefetch_sum), prefs.dsNoPrefetch) {
            prefs.dsNoPrefetch = it
        }.resettable(off, Prefs.AdvKey.DS_NO_PREFETCH)
        switch(getString(R.string.ds_save_data), getString(R.string.ds_save_data_sum), prefs.dsSaveData) {
            prefs.dsSaveData = it
        }.resettable(off, Prefs.AdvKey.DS_SAVE_DATA)
        groupReset(R.string.adv_group_data)

        header(R.string.adv_group_privacy)
        switch(getString(R.string.pref_js), getString(R.string.adv_js_sum), prefs.javaScriptEnabled) {
            prefs.javaScriptEnabled = it
        }.resettable(on, Prefs.AdvKey.JAVASCRIPT)
        val wv = try { android.webkit.WebView.getCurrentWebViewPackage() } catch (e: Exception) { null }
        action(getString(R.string.dev_webview_version), wv?.let { "${it.packageName} ${it.versionName}" } ?: "-", null)
        // 진단 데이터: manifest의 android.webkit.WebView.MetricsOptOut=true 로 이 앱에서는 늘 꺼져 있다 (W30 사용자 결정).
        // 실행 중에 바꿀 수 있는 값이 아니라 정보로만 보인다.
        action(getString(R.string.dev_webview_diag), getString(R.string.adv_webview_diag_off), null)
        groupReset(R.string.adv_group_privacy)

        header(R.string.adv_group_trouble)
        // 마지막 충돌 기록 (W11): 실기기 크래시를 adb 없이 공유. 없으면 없다고 적는다.
        val crash = com.orbit.browser.util.CrashLog.read(this)
        if (crash != null) {
            val first = crash.lineSequence().firstOrNull().orEmpty().removePrefix("=== ")
            action(getString(R.string.pref_crash_log), first) { showCrashLog(crash) }
        } else {
            action(getString(R.string.pref_crash_log), getString(R.string.adv_crash_none), null)
        }
        action(getString(R.string.pref_reset_shortcuts), getString(R.string.pref_reset_shortcuts_sum)) {
            // 로컬 페이지를 손으로 고치다 막히지 않게: 지운 바로가기가 여기서 돌아온다.
            prefs.resetHomeShortcuts()
            Toast.makeText(this, R.string.shortcuts_reset_done, Toast.LENGTH_SHORT).show()
        }
        advGroupKeys.clear()

        header(R.string.adv_group_reset)
        val all = advAllKeys.toList()
        action(getString(R.string.adv_reset_all), getString(R.string.adv_reset_all_sum)) {
            AlertDialog.Builder(this)
                .setTitle(R.string.adv_reset_all)
                .setMessage(R.string.adv_reset_all_q)
                .setPositiveButton(R.string.adv_reset_item) { _, _ -> resetKeys(all) }
                .setNegativeButton(R.string.cancel, null)
                .show()
        }
    }

    // ------------------------------------------------------------------ satırlar

    private fun header(textRes: Int) {
        val tv = LayoutInflater.from(this)
            .inflate(R.layout.row_header, binding.settingsContainer, false) as android.widget.TextView
        tv.setText(textRes)
        // 첫 머리글 위에는 구분선을 긋지 않는다 (툴바 바로 아래).
        if (binding.settingsContainer.childCount == 0) {
            tv.background = null
            tv.setPadding(tv.paddingLeft, tv.paddingBottom, tv.paddingRight, tv.paddingBottom)
        }
        binding.settingsContainer.addView(tv)
    }

    private fun row(): RowSettingBinding =
        RowSettingBinding.inflate(layoutInflater, binding.settingsContainer, false)

    private fun action(title: String, summary: String?, onClick: (() -> Unit)?): RowSettingBinding {
        val r = row()
        r.rowTitle.text = title
        bindSummary(r, summary)
        if (onClick != null) {
            r.root.setOnClickListener { onClick() }
        } else {
            r.root.isClickable = false
        }
        binding.settingsContainer.addView(r.root)
        return r
    }

    private fun switch(
        title: String,
        summary: String?,
        value: Boolean,
        onChange: (Boolean) -> Unit
    ): RowSettingBinding {
        val r = row()
        r.rowTitle.text = title
        bindSummary(r, summary)
        r.rowSwitch.visibility = View.VISIBLE
        r.rowSwitch.isChecked = value
        r.root.setOnClickListener {
            val next = !r.rowSwitch.isChecked
            r.rowSwitch.isChecked = next
            onChange(next)
            onSettingChanged(title)
        }
        binding.settingsContainer.addView(r.root)
        return r
    }

    /** 화면 맨 위의 설명 줄 (머리글 모양, 보통 글자색). */
    private fun note(text: String) {
        val tv = LayoutInflater.from(this)
            .inflate(R.layout.row_header, binding.settingsContainer, false) as android.widget.TextView
        tv.text = text
        tv.background = null
        tv.isAllCaps = false
        tv.textSize = 13f
        tv.setTextColor(com.google.android.material.color.MaterialColors.getColor(tv, com.google.android.material.R.attr.colorOnSurfaceVariant))
        binding.settingsContainer.addView(tv)
    }

    private fun warning(text: String) {
        val tv = LayoutInflater.from(this)
            .inflate(R.layout.row_header, binding.settingsContainer, false) as android.widget.TextView
        tv.text = text
        tv.background = null
        tv.setTextColor(com.google.android.material.color.MaterialColors.getColor(tv, androidx.appcompat.R.attr.colorError))
        tv.textSize = 13f
        tv.setPadding(tv.paddingLeft, (tv.paddingTop * 1.4f).toInt(), tv.paddingRight, tv.paddingBottom)
        binding.settingsContainer.addView(tv)
    }

    private fun bindSummary(r: RowSettingBinding, summary: String?) {
        if (summary.isNullOrEmpty()) {
            r.rowSummary.visibility = View.GONE
        } else {
            r.rowSummary.visibility = View.VISIBLE
            r.rowSummary.text = summary
        }
    }

    /** Engellemeyi etkileyen ayarlarda motorun yeniden derlenmesi gerekir. */
    private fun onSettingChanged(title: String) {
        if (title == getString(R.string.pref_adblock)) build()
    }

    /** 숫자 목록 단일 선택 대화상자. */
    private fun chooseNumber(
        titleRes: Int, values: List<Int>, current: Int, unit: String, onPick: (Int) -> Unit
    ) {
        val labels = values.map { "$it$unit" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle(titleRes)
            .setSingleChoiceItems(labels, values.indexOf(current)) { d, i ->
                onPick(values[i])
                d.dismiss()
                build()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    // ------------------------------------------------------------------ eylemler

    private fun currentSearchName(): String =
        Prefs.SEARCH_ENGINES.entries.firstOrNull { it.value == prefs.searchEngine }?.key
            ?: prefs.searchEngine

    private fun chooseSearchEngine() {
        val names = Prefs.SEARCH_ENGINES.keys.toTypedArray()
        val values = Prefs.SEARCH_ENGINES.values.toList()
        val checked = values.indexOf(prefs.searchEngine)
        AlertDialog.Builder(this)
            .setTitle(R.string.search_engine)
            .setSingleChoiceItems(names, checked) { dialog, which ->
                prefs.searchEngine = values[which]
                dialog.dismiss()
                build()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    /** Başlangıç ekranının iç adresi (`orbit://home`) kullanıcıya gösterilmez. */
    private fun homePageSummary(): String =
        if (prefs.homePage == Prefs.HOME_URL) getString(R.string.home_start_screen) else prefs.homePage

    private fun editHomePage() {
        val input = EditText(this).apply {
            // Başlangıç ekranı seçiliyken alan boş açılır; ipucu ne anlama
            // geldiğini söyler. Boş kaydetmek başlangıç ekranına döner
            // (eskiden boş adres kaydediliyordu).
            setText(if (prefs.homePage == Prefs.HOME_URL) "" else prefs.homePage)
            hint = getString(R.string.home_page_hint)
            setSingleLine()
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_VARIATION_URI
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.home_page)
            .setView(pad(input))
            .setPositiveButton(R.string.save) { _, _ ->
                prefs.homePage = input.text.toString().trim().ifEmpty { Prefs.HOME_URL }
                build()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun showCrashLog(log: String) {
        val tv = android.widget.TextView(this).apply {
            text = log
            setTextIsSelectable(true)
            textSize = 11f
            typeface = android.graphics.Typeface.MONOSPACE
            val p = (16 * resources.displayMetrics.density).toInt()
            setPadding(p, p, p, p)
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.pref_crash_log)
            .setView(android.widget.ScrollView(this).apply { addView(tv) })
            .setPositiveButton(R.string.crash_log_share) { _, _ ->
                val send = android.content.Intent(android.content.Intent.ACTION_SEND)
                    .setType("text/plain").putExtra(android.content.Intent.EXTRA_TEXT, log)
                startActivity(android.content.Intent.createChooser(send, getString(R.string.pref_crash_log)))
            }
            .setNeutralButton(R.string.crash_log_delete) { _, _ ->
                com.orbit.browser.util.CrashLog.clear(this)
                build()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun listSummary(): String {
        val on = prefs.enabledLists.size
        return "$on / ${FilterLists.CATALOG.size}"
    }

    private fun chooseLists() {
        val catalog = FilterLists.ordered
        val titles = catalog.map { FilterLists.displayName(this, it) }.toTypedArray()
        val enabled = prefs.enabledLists
        val checked = BooleanArray(catalog.size) { enabled.contains(catalog[it].id) }

        AlertDialog.Builder(this)
            .setTitle(R.string.pref_filter_lists)
            .setMultiChoiceItems(titles, checked) { _, which, isChecked ->
                checked[which] = isChecked
            }
            .setPositiveButton(R.string.save) { _, _ ->
                val next = HashSet<String>()
                catalog.forEachIndexed { i, list -> if (checked[i]) next.add(list.id) }
                prefs.enabledLists = next
                build()
                updateLists()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun updateSummary(): String {
        val last = prefs.lastListUpdate
        if (last == 0L) return getString(R.string.engine_loading)
        val days = (System.currentTimeMillis() - last) / (24 * 60 * 60 * 1000)
        return when {
            days <= 0L -> getString(R.string.updated_today)
            days == 1L -> getString(R.string.updated_yesterday)
            else -> getString(R.string.updated_days_ago, days)
        }
    }

    private fun updateLists() {
        toast(getString(R.string.updating_lists))
        adblock.refresh { ok ->
            toast(getString(if (ok) R.string.lists_updated else R.string.lists_update_failed))
            build()
        }
    }

    private fun editCustomRules() {
        val input = EditText(this).apply {
            setText(prefs.customRules)
            hint = "||reklam.example.com^\nexample.com##.banner"
            minLines = 5
            maxLines = 12
            gravity = android.view.Gravity.TOP or android.view.Gravity.START
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.pref_custom_rules)
            .setView(pad(input))
            .setPositiveButton(R.string.save) { _, _ ->
                prefs.customRules = input.text.toString()
                adblock.rebuild()
                toast(getString(R.string.lists_updated))
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun customUrlsSummary(): String {
        val count = prefs.customFilterUrls.size
        return if (count == 0) getString(R.string.pref_custom_urls_sum)
        else getString(R.string.custom_urls_added, count)
    }

    private fun chooseSiteExceptions() {
        val hosts = prefs.siteOverrides.keys.sorted()
        val names = if (hosts.isEmpty()) arrayOf(getString(R.string.no_exceptions)) else hosts.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle(R.string.pref_site_exceptions)
            .setItems(names) { _, which -> if (hosts.isNotEmpty()) editSiteProfile(hosts[which]) }
            .setPositiveButton(R.string.add_site) { _, _ -> addSiteException() }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun addSiteException() {
        val input = EditText(this).apply {
            hint = "example.com"
            minLines = 1
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.add_site)
            .setView(pad(input))
            .setPositiveButton(R.string.save) { _, _ ->
                val host = input.text.toString().trim().trimStart('.').lowercase()
                if (host.isNotEmpty() && !host.contains('/')) {
                    val ov = prefs.siteOverrides.toMutableMap()
                    if (!ov.containsKey(host)) ov[host] = emptyMap()
                    prefs.siteOverrides = ov
                    toast(getString(R.string.saved))
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun editSiteProfile(host: String) {
        val overrides = prefs.siteOverrides.toMutableMap()
        val current = overrides[host] ?: emptyMap()
        fun global(feature: String): Boolean = when (feature) {
            Prefs.FEATURE_BASE -> prefs.optimizations
            Prefs.FEATURE_GPU -> prefs.gpuEase
            Prefs.FEATURE_LIB -> prefs.turboPack && prefs.turboLibCache
            Prefs.FEATURE_CV -> prefs.turboPack && prefs.turboContentVis
            Prefs.FEATURE_SPA_RELOAD -> false
            else -> prefs.turboPack && prefs.turboNoAnim
        }
        fun eff(feature: String) = current[feature] ?: global(feature)

        val container = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val labels = listOf(
            R.string.pref_optimizations to Prefs.FEATURE_BASE,
            R.string.pref_turbo_content_vis to Prefs.FEATURE_CV,
            R.string.pref_turbo_no_anim to Prefs.FEATURE_ANIM,
            R.string.pref_turbo_gpu to Prefs.FEATURE_GPU,
            R.string.pref_turbo_lib_cache to Prefs.FEATURE_LIB,
            R.string.spa_reload_title to Prefs.FEATURE_SPA_RELOAD
        )
        val switches = labels.map { (titleRes, feature) ->
            val sw = android.widget.Switch(this).apply {
                text = getString(titleRes)
                isChecked = eff(feature)
            }
            container.addView(
                sw,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )
            feature to sw
        }
        AlertDialog.Builder(this)
            .setTitle(host)
            .setView(container)
            .setPositiveButton(R.string.save) { _, _ ->
                val newFlags = mutableMapOf<String, Boolean>()
                switches.forEach { (feature, sw) -> newFlags[feature] = sw.isChecked }
                overrides[host] = newFlags
                prefs.siteOverrides = overrides
            }
            .setNeutralButton(R.string.reset) { _, _ ->
                overrides.remove(host)
                prefs.siteOverrides = overrides
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun editCustomFilterUrls() {
        val currentText = prefs.customFilterUrls.joinToString("\n")
        val input = EditText(this).apply {
            setText(currentText)
            hint = "https://example.com/custom_filters.txt\nhttps://example.com/privacy_list.txt"
            minLines = 5
            maxLines = 12
            gravity = android.view.Gravity.TOP or android.view.Gravity.START
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.pref_custom_urls)
            .setView(pad(input))
            .setPositiveButton(R.string.save) { _, _ ->
                val urls = input.text.toString()
                    .lineSequence()
                    .map { it.trim() }
                    .filter { it.startsWith("http://") || it.startsWith("https://") }
                    .toSet()
                prefs.customFilterUrls = urls
                build()
                updateLists()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun chooseLiveTabs() = chooseNumber(R.string.pref_live_tabs, 1..8, prefs.liveTabLimit) {
        prefs.liveTabLimit = it
    }

    private fun chooseColumns() = chooseNumber(R.string.set_local_columns, 3..6, prefs.localColumns) {
        prefs.localColumns = it
    }

    private fun chooseNumber(titleRes: Int, range: IntRange, current: Int, onPick: (Int) -> Unit) {
        val values = range.toList()
        AlertDialog.Builder(this)
            .setTitle(titleRes)
            .setSingleChoiceItems(
                values.map { it.toString() }.toTypedArray(), values.indexOf(current)
            ) { dialog, which ->
                onPick(values[which])
                dialog.dismiss()
                build()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun levelName(level: Int): String = getString(
        when (level) {
            0 -> R.string.set_level_0
            1 -> R.string.set_level_1
            3 -> R.string.set_level_3
            else -> R.string.set_level_2
        }
    )

    private fun chooseLevel(titleRes: Int, current: Int, onPick: (Int) -> Unit) {
        val names = (0..3).map { levelName(it) }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle(titleRes)
            .setSingleChoiceItems(names, current) { dialog, which ->
                onPick(which)
                dialog.dismiss()
                build()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun languageName(): String = getString(
        when (prefs.appLanguage) {
            Prefs.LANG_KO -> R.string.set_language_ko
            Prefs.LANG_EN -> R.string.set_language_en
            else -> R.string.set_language_system
        }
    )

    private fun chooseLanguage() {
        val values = listOf(Prefs.LANG_SYSTEM, Prefs.LANG_KO, Prefs.LANG_EN)
        val names = arrayOf(
            getString(R.string.set_language_system),
            getString(R.string.set_language_ko),
            getString(R.string.set_language_en)
        )
        AlertDialog.Builder(this)
            .setTitle(R.string.set_language)
            .setSingleChoiceItems(names, values.indexOf(prefs.appLanguage)) { dialog, which ->
                prefs.appLanguage = values[which]
                dialog.dismiss()
                // Locale is normally applied at app start (I18N/INTEG); this applies it immediately.
                AppCompatDelegate.setApplicationLocales(
                    androidx.core.os.LocaleListCompat.forLanguageTags(
                        SettingsRules.languageTag(values[which])
                    )
                )
                build()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    // ------------------------------------------------------------------ backup

    private fun backupService(): BackupService {
        val db = BrowserDb.get(applicationContext)
        return BackupService.create(
            applicationContext, prefs, db.localItemStore, db.bookmarkStore,
            com.orbit.browser.BuildConfig.VERSION_NAME
        )
    }

    private fun runExport(uri: Uri) {
        Thread {
            val msg = try {
                backupService().export(uri)
                getString(R.string.set_backup_export_done)
            } catch (e: BackupException) {
                getString(backupErrorRes(e.error))
            } catch (e: Exception) {
                getString(R.string.backup_error_io)
            }
            runOnUiThread { if (!isFinishing) toast(msg) }
        }.start()
    }

    private fun runInspect(uri: Uri) {
        Thread {
            try {
                val preview = backupService().inspect(uri)
                runOnUiThread { if (!isFinishing) showPreview(preview) }
            } catch (e: BackupException) {
                runOnUiThread { if (!isFinishing) toast(getString(backupErrorRes(e.error))) }
            } catch (e: Exception) {
                runOnUiThread { if (!isFinishing) toast(getString(R.string.backup_error_io)) }
            }
        }.start()
    }

    private fun backupErrorRes(e: BackupError): Int = when (e) {
        BackupError.TOO_LARGE -> R.string.backup_error_too_large
        BackupError.TOO_DEEP -> R.string.backup_error_too_deep
        BackupError.CORRUPT -> R.string.backup_error_corrupt
        BackupError.WRONG_FORMAT -> R.string.backup_error_wrong_format
        BackupError.FUTURE_SCHEMA -> R.string.backup_error_future_schema
        BackupError.IO -> R.string.backup_error_io
    }

    private fun categoryName(c: BackupCategory): Int = when (c) {
        BackupCategory.SETTINGS -> R.string.backup_category_settings
        BackupCategory.LOCAL_ITEMS -> R.string.backup_category_local_items
        BackupCategory.BOOKMARKS -> R.string.backup_category_bookmarks
        BackupCategory.SITE_POLICIES -> R.string.backup_category_site_policies
        BackupCategory.SUBSCRIPTIONS -> R.string.backup_category_subscriptions
    }

    /** Preview: show per-category counts and let the user pick which to apply. */
    private fun showPreview(preview: ImportPreview) {
        val cats = BackupCategory.entries.filter { it in preview.categories }
        if (cats.isEmpty()) {
            toast(getString(R.string.set_backup_nothing))
            return
        }
        val labels = cats.map { "${getString(categoryName(it))} (${preview.counts[it] ?: 0})" }
            .toTypedArray()
        val checked = BooleanArray(cats.size) { true }
        val title = if (preview.unsupported.isEmpty()) getString(R.string.set_backup_import)
        else getString(R.string.set_backup_import) + " - " +
            getString(R.string.set_backup_unsupported, preview.unsupported.size)
        AlertDialog.Builder(this)
            .setTitle(title)
            .setMultiChoiceItems(labels, checked) { _, which, on -> checked[which] = on }
            .setPositiveButton(R.string.set_backup_apply) { _, _ ->
                val chosen = cats.filterIndexed { i, _ -> checked[i] }.toSet()
                if (chosen.isNotEmpty()) runApply(preview, chosen)
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun runApply(preview: ImportPreview, chosen: Set<BackupCategory>) {
        Thread {
            val msg = try {
                val result = backupService().apply(preview, chosen)
                if (result.needsFilterRebuild) AdblockService.get(applicationContext).refresh()
                getString(R.string.set_backup_import_done)
            } catch (e: BackupException) {
                getString(backupErrorRes(e.error))
            } catch (e: Exception) {
                getString(R.string.backup_error_io)
            }
            runOnUiThread { if (!isFinishing) { toast(msg); build() } }
        }.start()
    }

    private fun themeName(): String = when (prefs.theme) {
        1 -> getString(R.string.theme_light)
        2 -> getString(R.string.theme_dark)
        else -> getString(R.string.theme_system)
    }

    private fun chooseTheme() {
        val names = arrayOf(
            getString(R.string.theme_system),
            getString(R.string.theme_light),
            getString(R.string.theme_dark)
        )
        AlertDialog.Builder(this)
            .setTitle(R.string.pref_theme)
            .setSingleChoiceItems(names, prefs.theme) { dialog, which ->
                prefs.theme = which
                AppCompatDelegate.setDefaultNightMode(
                    when (which) {
                        1 -> AppCompatDelegate.MODE_NIGHT_NO
                        2 -> AppCompatDelegate.MODE_NIGHT_YES
                        else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
                    }
                )
                dialog.dismiss()
                recreate()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun engineSummary(): String = buildString {
        append(
            when (adblock.state) {
                AdblockService.State.READY -> getString(R.string.engine_ready)
                AdblockService.State.LOADING -> getString(R.string.engine_loading)
                AdblockService.State.FAILED -> getString(R.string.engine_failed)
                AdblockService.State.IDLE -> "—"
            }
        )
        append(" · ")
        append(getString(R.string.blocked_total, adblock.blockedTotal.toString()))
    }

    private fun pad(view: View): View {
        val container = LinearLayout(this)
        val p = (20 * resources.displayMetrics.density).toInt()
        container.setPadding(p, p / 2, p, 0)
        container.addView(view)
        return container
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
}

/** Pure logic kept out of the Activity so it can be unit tested. */
object SettingsRules {
    fun backupFileName(nowMs: Long): String {
        val fmt = java.text.SimpleDateFormat("yyyyMMdd-HHmm", java.util.Locale.US)
        return "qtie-backup-" + fmt.format(java.util.Date(nowMs)) + ".json"
    }

    /** Empty tag means follow the system locale. */
    fun languageTag(pref: String): String = when (pref) {
        Prefs.LANG_KO -> "ko"
        Prefs.LANG_EN -> "en"
        else -> ""
    }
}
