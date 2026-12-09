package com.orbit.browser

import android.app.Application
import android.os.Build
import android.webkit.CookieManager
import android.webkit.WebView
import androidx.appcompat.app.AppCompatDelegate
import com.orbit.browser.adblock.AdblockService
import com.orbit.browser.data.BrowserDb
import com.orbit.browser.data.Prefs

class OrbitApp : Application() {

    override fun onCreate() {
        super.onCreate()
        // 크래시 기록 (W11): 다음 실행에서 설정 > 마지막 충돌 기록으로 보거나 공유
        com.orbit.browser.util.CrashLog.install(this)
        // 앱 전체가 가려지면 재생 중인 소리를 멈춘다 (Play판: 백그라운드 재생 없음, W28)
        com.orbit.browser.util.AppVisibility.install(this)
        val prefs = Prefs(this)

        AppCompatDelegate.setDefaultNightMode(
            when (prefs.theme) {
                1 -> AppCompatDelegate.MODE_NIGHT_NO
                2 -> AppCompatDelegate.MODE_NIGHT_YES
                else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
            }
        )

        // Gizli sekmelerin ayrı bir veri dizini kullanabilmesi için süreç adı ayrımı.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val process = getProcessName()
            if (packageName != process) WebView.setDataDirectorySuffix(process)
        }

        // Android 자동 백업 사본 (W35, 명세 9.4): 다른 설치에서 되돌려진 북마크·로컬 페이지 항목을 첫 실행 때 한 번 넣고,
        // 앱이 가려질 때마다 사본을 지금 내용으로 맞춘다. 주 프로세스에서만.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P || packageName == getProcessName()) {
            if (com.orbit.browser.backup.AutoBackupMirror.needsRestore(this, prefs)) {
                try { com.orbit.browser.backup.AutoBackupMirror.restoreIfNeeded(this, prefs, BrowserDb.get(this)) } catch (_: Throwable) {}
            }
            com.orbit.browser.util.AppVisibility.addOnHidden {
                Thread {
                    try { com.orbit.browser.backup.AutoBackupMirror.refresh(this@OrbitApp, prefs, BrowserDb.get(this@OrbitApp)) } catch (_: Throwable) {}
                }.start()
            }
        }

        // Açılış hızını katlamak için WebView sağlayıcısını, SharedPreferences önbelleğini
        // ve SQLite veritabanı bağlantısını uygulama açıldığı an arka planda paralel ısıt.
        // MainActivity açıldığında 0 ms I/O gecikmesi oluşur.
        Thread {
            try {
                CookieManager.getInstance()
                BrowserDb.get(this@OrbitApp)
            } catch (_: Throwable) {}
            // 다른 앱이 건넨 파일의 오래된 사본 지우기 (W29)
            try { com.orbit.browser.browser.OpenedFiles.purge(this@OrbitApp) } catch (_: Throwable) {}
        }.start()

        // 다운로드 기록 (W20-2): 시스템 다운로드 완료 알림을 받아 목록을 맞춘다
        com.orbit.browser.browser.download.Downloads.init(this)

        if (prefs.adBlockEnabled) AdblockService.get(this).start()
        // 보호 연결 (W16): 켜져 있을 때만 프록시를 띄운다. 꺼져 있으면 아무것도 하지 않는다.
        if (prefs.protectScope != 0) com.orbit.browser.protect.ProtectController.applyPrefs(this, prefs)
    }
}
