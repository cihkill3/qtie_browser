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

    /** 열린 분류 (W31). 빈 문자열이면 첫 화면. */
    private var section = ""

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
        section = intent.getStringExtra(EXTRA_SECTION) ?: if (intent.getBooleanExtra(EXTRA_ADVANCED, false)) SEC_ADVANCED else ""
        advMode = section == SEC_ADVANCED
        sectionTitle(section)?.let { supportActionBar?.setTitle(it) }

        build()
        if (section == SEC_SITES) loadSites()
    }

    companion object {
        /** true면 고급 설정 화면으로 연다 (W30). EXTRA_SECTION = SEC_ADVANCED 와 같다. */
        const val EXTRA_ADVANCED = "advanced"
        /** 열 분류 (W31). 없으면 첫 화면(분류 목록). */
        const val EXTRA_SECTION = "section"
        const val SEC_GENERAL = "general"
        const val SEC_SCREEN = "screen"
        /** W35: "글자·접근성" 분류는 화면으로 합쳤다. 예전 값으로 열면 화면이 나온다. */
        const val SEC_A11Y = "a11y"
        /** 상하단바 및 버튼 (W35: 화면·바에서 나눔). */
        const val SEC_BARS = "bars"
        /** 백업 (W35: 개인정보에서 나눔). */
        const val SEC_BACKUP = "backup"
        /** W34: "탭·홈" 분류는 일반으로 합쳤다. 예전 값으로 열면 일반 화면이 나온다. */
        const val SEC_TABS = "tabs"
        const val SEC_GESTURE = "gesture"
        const val SEC_PROTECT = "protect"
        const val SEC_PRIVACY = "privacy"
        const val SEC_ADVANCED = "advanced"
        /** 사이트 권한·데이터 (W34: 고급 › 개인정보·진단 안에서 연다). */
        const val SEC_SITES = "sites"

        /** 다른 화면에서 설정의 한 분류로 바로 갈 때. */
        fun intent(context: android.content.Context, section: String): android.content.Intent =
            android.content.Intent(context, SettingsActivity::class.java).putExtra(EXTRA_SECTION, section)

        private fun sectionTitle(section: String): Int? = when (section) {
            SEC_GENERAL -> R.string.set_cat_general
            SEC_SCREEN -> R.string.set_cat_screen
            SEC_A11Y -> R.string.set_cat_screen
            SEC_BARS -> R.string.set_cat_bars
            SEC_BACKUP -> R.string.set_cat_backup
            SEC_TABS -> R.string.set_cat_general
            SEC_GESTURE -> R.string.set_cat_gesture
            SEC_PROTECT -> R.string.set_cat_protect
            SEC_PRIVACY -> R.string.set_cat_privacy
            SEC_ADVANCED -> R.string.adv_title
            SEC_SITES -> R.string.set_sites
            else -> null
        }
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
        when (section) {
            SEC_ADVANCED -> buildAdvanced()
            SEC_GENERAL -> buildGeneral()
            SEC_SCREEN -> buildScreen()
            SEC_A11Y -> buildScreen()
            SEC_BARS -> buildBars()
            SEC_BACKUP -> buildBackup()
            SEC_TABS -> buildGeneral()
            SEC_GESTURE -> buildGesture()
            SEC_PROTECT -> buildProtect()
            SEC_PRIVACY -> buildPrivacy()
            SEC_SITES -> buildSites()
            else -> buildHome()
        }
    }

    private fun open(sec: String) = startActivity(intent(this, sec))

    /** 첫 화면 (W31·W34·W35, 명세 8.2): 분류 목록. 누르면 그 분류의 화면으로 간다. 맨 아래는 정보(앱 정보, 사용법 안내). */
    private fun buildHome() {
        category(R.drawable.ic_settings, R.string.set_cat_general, R.string.set_cat_general_sum) { open(SEC_GENERAL) }
        category(R.drawable.ic_format_size, R.string.set_cat_screen, R.string.set_cat_screen_sum) { open(SEC_SCREEN) }
        category(R.drawable.ic_dashboard_customize, R.string.set_cat_bars, R.string.set_cat_bars_sum) { open(SEC_BARS) }
        category(R.drawable.ic_gesture, R.string.set_cat_gesture, R.string.set_cat_gesture_sum) { open(SEC_GESTURE) }
        category(R.drawable.ic_shield, R.string.set_cat_protect, R.string.set_cat_protect_sum) { open(SEC_PROTECT) }
        category(R.drawable.ic_lock, R.string.set_cat_privacy, R.string.set_cat_privacy_sum) { open(SEC_PRIVACY) }
        category(R.drawable.ic_swap_vert, R.string.set_cat_backup, R.string.set_cat_backup_sum) { open(SEC_BACKUP) }
        // 고급 설정 (W30): 들어갈 때 경고를 한 번 띄운다(다시 보지 않기 가능).
        category(R.drawable.ic_tune, R.string.adv_title, R.string.adv_entry_sum) { openAdvanced() }

        header(R.string.settings_about)
        action(getString(R.string.pref_about_orbit), getString(R.string.pref_about_orbit_sum, com.orbit.browser.BuildConfig.VERSION_NAME)) {
            startActivity(android.content.Intent(this, AboutActivity::class.java))
        }
        // 사용법 안내 다시 보기 (W26)
        action(getString(R.string.guide_again), getString(R.string.guide_again_sum)) { GuideDialog.show(this) }
        // W34: "오픈소스 라이선스" 줄과 맨 아래 상태 줄(보호 중 · 총 N건 차단됨)은 없앴다.
        // 라이선스는 앱 정보 화면 안에 있고, 차단 통계는 보호 패널(방패)에 있다.
    }

    private fun buildGeneral() {
        action(getString(R.string.home_page), homePageSummary()) { editHomePage() }
        action(getString(R.string.search_engine), currentSearchName()) { chooseSearchEngine() }
        switch(
            getString(R.string.pref_search_suggestions),
            getString(R.string.pref_search_suggestions_sum),
            prefs.searchSuggestions
        ) { prefs.searchSuggestions = it }
        val isDefault = isDefaultBrowser()
        action(
            getString(R.string.set_default_browser),
            getString(if (isDefault) R.string.set_default_browser_yes else R.string.set_default_browser_no)
        ) { requestDefaultBrowser() }
        action(getString(R.string.set_language), languageName()) { chooseLanguage() }

        // W34: "탭·홈" 분류와 다운로드 설정을 여기로 합쳤다.
        // 다운로드 (W31, 명세 5.10): 두 줄뿐이라 머리글 없이 위 묶음에 둔다(줄 이름에 "다운로드"). 한 화면에 들어오게 (W34 e)
        val dir = com.orbit.browser.browser.download.DownloadDir.tree(this)
        action(
            getString(R.string.dl_set_dir),
            dir?.let { com.orbit.browser.browser.download.DownloadDir.label(it) } ?: getString(R.string.dl_set_dir_default)
        ) { chooseDownloadDir() }
        switch(getString(R.string.dl_set_ask), getString(R.string.dl_set_ask_sum), prefs.dlAsk) { prefs.dlAsk = it }

        // W35: 탭과 로컬 페이지를 소제목으로 나눴다
        header(R.string.set_sub_tabs)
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
        header(R.string.set_sub_local)
        action(getString(R.string.set_local_columns), prefs.localColumns.toString()) { chooseColumns() }
        switch(
            getString(R.string.set_most_visited), getString(R.string.set_most_visited_sum),
            prefs.showMostVisited
        ) { prefs.showMostVisited = it }
    }

    /** 화면 (W35): 테마·웹 강제 다크 + 예전 "글자·접근성" 전부. */
    private fun buildScreen() {
        action(getString(R.string.pref_theme), themeName()) { chooseTheme() }
        switch(getString(R.string.pref_force_dark), null, prefs.forceDarkWeb) {
            prefs.forceDarkWeb = it
        }

        header(R.string.set_sub_a11y)
        a11yRows()
    }

    /** 상하단바 및 버튼 (W35): 예전 "화면·바"의 탭 줄·상단바·하단바·버튼 구성. */
    private fun buildBars() {
        switch(getString(R.string.set_tab_strip), null, prefs.showTabStrip) { prefs.showTabStrip = it }
        action(getString(R.string.set_top_size), levelName(prefs.topSizeLevel)) {
            chooseLevel(R.string.set_top_size, prefs.topSizeLevel) { prefs.topSizeLevel = it }
        }
        action(getString(R.string.set_bottom_size), levelName(prefs.bottomSizeLevel)) {
            chooseLevel(R.string.set_bottom_size, prefs.bottomSizeLevel) { prefs.bottomSizeLevel = it }
        }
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
        switch(
            getString(R.string.set_large_touch), getString(R.string.set_large_touch_sum),
            prefs.largeTouchTargets
        ) { prefs.largeTouchTargets = it }
    }

    private fun a11yRows() {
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
    }

    private fun buildGesture() {
        header(R.string.gesture_group)
        switch(getString(R.string.gesture_pull_refresh), null, prefs.pullToRefresh) {
            prefs.pullToRefresh = it
        }
        switch(
            getString(R.string.settings_gesture_swipe_tabs), getString(R.string.gesture_swipe_tabs_sum),
            prefs.swipeTabs
        ) { prefs.swipeTabs = it }
        switch(getString(R.string.settings_gesture_pie), null, prefs.pieControl) { prefs.pieControl = it }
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

        header(R.string.adv_group_video)
        switch(getString(R.string.video_seek_title), getString(R.string.video_seek_sum), prefs.videoSeek) {
            prefs.videoSeek = it
        }
        switch(getString(R.string.video_rate_title), getString(R.string.video_rate_sum), prefs.videoRateGesture) {
            prefs.videoRateGesture = it
        }
        // 두 손가락 확대 (W35, 명세 5.27)
        switch(getString(R.string.video_zoom_title), getString(R.string.video_zoom_sum), prefs.videoZoom) {
            prefs.videoZoom = it
        }
        switch(getString(R.string.sound_after_touch_title), getString(R.string.sound_after_touch_sum), prefs.soundAfterTouch) {
            prefs.soundAfterTouch = it
        }
    }

    private fun buildProtect() {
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
        // 팝업 (W31, 명세 5.24)
        switch(getString(R.string.popup_block), getString(R.string.popup_block_sum), prefs.popupBlock) {
            prefs.popupBlock = it
        }
        val allow = prefs.popupAllow
        action(
            getString(R.string.popup_allow_list),
            if (allow.isEmpty()) getString(R.string.popup_allow_none) else allow.take(3).joinToString(", ") + if (allow.size > 3) " …" else ""
        ) { editPopupAllow() }

        // W35: 보호 연결은 "개인정보·보호 연결"로, 사이트별 성능 설정(예전 "사이트 예외")은 고급 › 성능·메모리로 옮겼다
    }

    private fun buildPrivacy() {
        // HTTPS 우선 모드 (W31, 명세 5.25)
        switch(getString(R.string.https_first), getString(R.string.https_first_sum), prefs.httpsFirst) {
            prefs.httpsFirst = it
        }
        val http = prefs.httpAllow
        action(
            getString(R.string.https_first_allow),
            if (http.isEmpty()) getString(R.string.popup_allow_none) else http.take(3).joinToString(", ") + if (http.size > 3) " …" else ""
        ) { editHostList(R.string.https_first_allow, prefs.httpAllowText) { prefs.httpAllowText = it } }
        switch(getString(R.string.pref_3p_cookies), null, prefs.blockThirdPartyCookies) {
            prefs.blockThirdPartyCookies = it
        }
        switch(getString(R.string.pref_dnt), null, prefs.doNotTrack) { prefs.doNotTrack = it }
        switch(
            getString(R.string.pref_safe_browsing), getString(R.string.pref_safe_browsing_sum),
            prefs.safeBrowsing
        ) { prefs.safeBrowsing = it }
        switch(getString(R.string.pref_history), null, prefs.saveHistory) { prefs.saveHistory = it }
        // 종료 시 데이터 삭제 (W34): 켤 때 지울 항목을 고른다(사용 기록 삭제와 같은 항목). 켜져 있으면 고른 항목이 설명에 보인다
        val exitItems = BrowsingData.Item.parse(prefs.clearExitItems)
        switch(
            getString(R.string.pref_clear_exit),
            if (prefs.clearOnExit) getString(R.string.clr_exit_sum, ClearDataDialog.names(this, exitItems)) else null,
            prefs.clearOnExit
        ) { on ->
            if (!on) { prefs.clearOnExit = false; build() }
            else ClearDataDialog.show(this, exitItems.ifEmpty { BrowsingData.DEFAULT_EXIT }, pickOnly = true, onCancel = { build() }) { picked ->
                prefs.clearExitItems = BrowsingData.Item.format(picked)
                prefs.clearOnExit = true
                build()
            }
        }
        // 인터넷 사용 기록 삭제 (W34, 명세 8.4): 바로 지우지 않고 항목을 고르는 확인 창을 띄운다
        action(getString(R.string.pref_clear_now), null) {
            ClearDataDialog.show(this, BrowsingData.DEFAULT_NOW, pickOnly = false) { done ->
                toast(getString(R.string.clr_done, ClearDataDialog.names(this, done)))
            }
        }

        // W34: 이미지 차단·사이트 권한·데이터는 고급으로, 다운로드는 일반으로 옮겼다
        // W35: 보호 연결을 광고 차단에서 여기로, 백업은 따로 분류로
        header(R.string.set_sub_protect)
        action(getString(R.string.protect_title), protectSummary()) {
            ProtectSheet(this, prefs, "", "") { build() }.show()
        }
    }

    /** 백업 (W35, 명세 9장): 내보내기·보내기·가져오기와 Android 자동 백업 안내. */
    private fun buildBackup() {
        action(getString(R.string.set_backup_export), getString(R.string.set_backup_export_sum)) {
            exportLauncher.launch(SettingsRules.backupFileName(System.currentTimeMillis()))
        }
        // 보내기: 지금 백업을 만들어 공유 창으로 다른 앱에 넘긴다
        action(getString(R.string.set_backup_send), getString(R.string.set_backup_send_sum)) { shareBackup() }
        action(getString(R.string.set_backup_import), getString(R.string.set_backup_import_sum)) {
            importLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
        }
        header(R.string.set_backup_auto)
        action(getString(R.string.set_backup_auto_what), getString(R.string.set_backup_auto_sum), null)
    }

    // ------------------------------------------------------------------ 사이트 권한·데이터 (W31, 명세 8.3)

    /** 사이트별 저장 데이터. null이면 읽는 중. */
    private var sites: List<com.orbit.browser.data.SiteData.Site>? = null

    private fun loadSites() {
        sites = null
        com.orbit.browser.data.SiteData.load(this) {
            sites = it
            if (!isFinishing && !isDestroyed) build()
        }
    }

    private fun size(bytes: Long): String = android.text.format.Formatter.formatShortFileSize(this, bytes)

    private fun buildSites() {
        header(R.string.sites_perm)
        note(getString(R.string.sites_perm_note))
        val denied = getString(R.string.sites_perm_denied)
        action(getString(R.string.sites_perm_location), denied, null)
        action(getString(R.string.sites_perm_camera), getString(R.string.sites_perm_camera_val), null)
        action(getString(R.string.sites_perm_mic), denied, null)
        action(getString(R.string.sites_perm_notify), getString(R.string.sites_perm_unsupported), null)
        action(
            getString(R.string.sites_perm_popup),
            if (prefs.popupBlock) getString(R.string.sites_popup_blocked, prefs.popupAllow.size) else getString(R.string.sites_popup_allowed)
        ) { editPopupAllow() }

        header(R.string.sites_data)
        val list = sites
        if (list == null) { note(getString(R.string.sites_loading)); return }
        if (list.isEmpty()) { note(getString(R.string.sites_none)); return }
        note(getString(R.string.sites_total, list.size, size(list.sumOf { it.total })))
        for (s in list) {
            val parts = ArrayList<String>(2)
            if (s.cookies.isNotEmpty()) parts.add(getString(R.string.sites_cookies, s.cookies.size))
            if (s.storageBytes > 0 || s.cookies.isEmpty()) parts.add(getString(R.string.sites_storage, size(s.storageBytes)))
            action(s.site, parts.joinToString(" · ")) {
                AlertDialog.Builder(this)
                    .setTitle(s.site)
                    .setMessage(getString(R.string.sites_delete_q, s.site))
                    .setPositiveButton(R.string.sites_delete) { _, _ ->
                        com.orbit.browser.data.SiteData.delete(s) {
                            toast(getString(R.string.sites_deleted))
                            if (!isFinishing && !isDestroyed) loadSites()
                        }
                    }
                    .setNegativeButton(R.string.cancel, null)
                    .show()
            }
        }
        action(getString(R.string.sites_delete_all), null) {
            AlertDialog.Builder(this)
                .setTitle(R.string.sites_delete_all)
                .setMessage(R.string.sites_delete_all_q)
                .setPositiveButton(R.string.sites_delete) { _, _ ->
                    com.orbit.browser.data.SiteData.deleteAll {
                        toast(getString(R.string.sites_deleted))
                        if (!isFinishing && !isDestroyed) loadSites()
                    }
                }
                .setNegativeButton(R.string.cancel, null)
                .show()
        }
    }

    private val dirLauncher = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            try { com.orbit.browser.browser.download.DownloadDir.set(this, uri) }
            catch (e: Exception) { toast(getString(R.string.dl_set_dir_failed)) }
            build()
        }
    }

    /** 저장 위치: 기본(공용 Download) 또는 시스템 화면에서 고른 폴더. */
    private fun chooseDownloadDir() {
        val items = arrayOf(getString(R.string.dl_set_dir_default), getString(R.string.dl_set_dir_pick))
        AlertDialog.Builder(this)
            .setTitle(R.string.dl_set_dir)
            .setItems(items) { _, which ->
                if (which == 0) { com.orbit.browser.browser.download.DownloadDir.set(this, null); build() }
                else try { dirLauncher.launch(com.orbit.browser.browser.download.DownloadDir.initial) }
                catch (e: android.content.ActivityNotFoundException) { toast(getString(R.string.gesture_unavailable)) }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    /** 팝업 허용 사이트: 한 줄에 하나씩 적는다. 지우려면 그 줄을 지운다. */
    private fun editPopupAllow() = editHostList(R.string.popup_allow_list, prefs.popupAllowText) { prefs.popupAllowText = it }

    /** 사이트 목록 편집 창: 한 줄에 하나. */
    private fun editHostList(titleRes: Int, text: String, save: (String) -> Unit) {
        val input = EditText(this).apply {
            hint = getString(R.string.popup_allow_hint)
            minLines = 3
            setText(text)
        }
        AlertDialog.Builder(this)
            .setTitle(titleRes)
            .setView(pad(input))
            .setPositiveButton(R.string.save) { _, _ ->
                save(input.text.toString())
                build()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    /** 보호 연결 줄의 요약: 끔 / 목록 사이트 / 모든 사이트. */
    private fun protectSummary(): String = getString(
        when (prefs.protectScope) {
            1 -> R.string.set_protect_list
            2 -> R.string.set_protect_all
            else -> R.string.adv_off
        }
    )

    // ------------------------------------------------------------------ 기본 브라우저 (W31)

    private val roleLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { build() }

    private fun isDefaultBrowser(): Boolean {
        val rm = getSystemService(android.app.role.RoleManager::class.java) ?: return false
        return rm.isRoleAvailable(android.app.role.RoleManager.ROLE_BROWSER) && rm.isRoleHeld(android.app.role.RoleManager.ROLE_BROWSER)
    }

    /** 기본 브라우저가 아니면 시스템의 선택 창을, 이미 기본이거나 창을 띄울 수 없으면 기본 앱 설정을 연다. */
    private fun requestDefaultBrowser() {
        val rm = getSystemService(android.app.role.RoleManager::class.java)
        val role = android.app.role.RoleManager.ROLE_BROWSER
        try {
            if (rm != null && rm.isRoleAvailable(role) && !rm.isRoleHeld(role)) roleLauncher.launch(rm.createRequestRoleIntent(role))
            else roleLauncher.launch(android.content.Intent(android.provider.Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))
        } catch (e: android.content.ActivityNotFoundException) {
            toast(getString(R.string.gesture_unavailable))
        }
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
        // W31: 일반 설정의 "성능" 묶음에 있던 둘을 여기로 합쳤다.
        switch(getString(R.string.pref_optimizations), getString(R.string.pref_optimizations_sum), prefs.optimizations) {
            prefs.optimizations = it
        }.resettable(on, Prefs.AdvKey.OPTIMIZATIONS)
        switch(getString(R.string.pref_turbo_gpu), getString(R.string.pref_turbo_gpu_sum), prefs.gpuEase) {
            prefs.gpuEase = it
        }.resettable(off, Prefs.AdvKey.GPU_EASE)
        // 사이트별 성능 설정 (W35: 예전 "사이트 예외", 광고 차단 화면에서 옮김). 직접 적는 목록이라 초기화 대상이 아니다
        action(
            getString(R.string.pref_site_exceptions), getString(R.string.pref_site_exceptions_sum)
        ) { chooseSiteExceptions() }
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
        // W34: 모바일 데이터에서만 적용 (기본 켬)
        switch(getString(R.string.ds_mobile_only), getString(R.string.ds_mobile_only_sum), prefs.dsMobileOnly) {
            prefs.dsMobileOnly = it
        }.resettable(on, Prefs.AdvKey.DS_MOBILE_ONLY)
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
        // W34: 개인정보·데이터에서 옮겨 왔다
        switch(getString(R.string.pref_block_images), getString(R.string.pref_block_images_sum), prefs.blockImages) {
            prefs.blockImages = it
        }.resettable(off, Prefs.AdvKey.BLOCK_IMAGES)
        groupReset(R.string.adv_group_data)

        header(R.string.adv_group_privacy)
        switch(getString(R.string.pref_js), getString(R.string.adv_js_sum), prefs.javaScriptEnabled) {
            prefs.javaScriptEnabled = it
        }.resettable(on, Prefs.AdvKey.JAVASCRIPT)
        // 사이트 권한·데이터 (W31, 명세 8.3). W34: 개인정보·데이터에서 옮겨 왔다. 설정값이 아니라 초기화 대상이 아니다
        action(getString(R.string.set_sites), getString(R.string.set_sites_sum)) { open(SEC_SITES) }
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

    /** 첫 화면의 분류 줄: 아이콘 + 이름 + 들어 있는 것. */
    private fun category(iconRes: Int, titleRes: Int, summaryRes: Int, onClick: () -> Unit): RowSettingBinding {
        val r = action(getString(titleRes), getString(summaryRes), onClick)
        r.rowIcon.setImageResource(iconRes)
        r.rowIcon.visibility = View.VISIBLE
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
            val err = try {
                backupService().export(uri)
                null
            } catch (e: BackupException) {
                getString(backupErrorRes(e.error))
            } catch (e: Exception) {
                getString(R.string.backup_error_io)
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (err != null) { toast(err); return@runOnUiThread }
                // 저장한 뒤 바로 다른 앱으로 보낼 수 있게 묻는다 (W35)
                AlertDialog.Builder(this)
                    .setMessage(R.string.set_backup_export_done)
                    .setPositiveButton(R.string.set_backup_send_action) { _, _ -> shareBackup() }
                    .setNegativeButton(android.R.string.ok, null)
                    .show()
            }
        }.start()
    }

    /**
     * 백업 보내기 (W35, 명세 9.1): 지금 내용으로 백업 파일을 만들어 공유 창(ACTION_SEND)으로 넘긴다.
     * 파일은 캐시의 backup_share/ 에 두고(앞서 만든 것은 지운다) FileProvider 주소에 읽기 권한만 붙인다.
     */
    private fun shareBackup() {
        Thread {
            try {
                val dir = java.io.File(cacheDir, "backup_share")
                dir.mkdirs()
                dir.listFiles()?.forEach { it.delete() }
                val f = java.io.File(dir, SettingsRules.backupFileName(System.currentTimeMillis()))
                f.writeText(backupService().exportToString(), Charsets.UTF_8)
                val uri = androidx.core.content.FileProvider.getUriForFile(this, packageName + ".capture", f)
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    val send = android.content.Intent(android.content.Intent.ACTION_SEND)
                        .setType("application/json")
                        .putExtra(android.content.Intent.EXTRA_STREAM, uri)
                        .putExtra(android.content.Intent.EXTRA_SUBJECT, f.name)
                        .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    send.clipData = android.content.ClipData.newRawUri(f.name, uri)
                    try {
                        startActivity(android.content.Intent.createChooser(send, getString(R.string.set_backup_send)))
                    } catch (_: android.content.ActivityNotFoundException) {
                        toast(getString(R.string.backup_error_io))
                    }
                }
            } catch (e: BackupException) {
                runOnUiThread { if (!isFinishing) toast(getString(backupErrorRes(e.error))) }
            } catch (e: Exception) {
                runOnUiThread { if (!isFinishing) toast(getString(R.string.backup_error_io)) }
            }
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
