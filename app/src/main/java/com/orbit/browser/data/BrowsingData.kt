package com.orbit.browser.data

import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebStorage

/** Çerezler, yerel depolama, geçmiş ve önbellek dosyaları. */
object BrowsingData {

    fun clear(context: Context, clearHistory: Boolean = true) {
        CookieManager.getInstance().apply {
            removeAllCookies(null)
            flush()
        }
        WebStorage.getInstance().deleteAllData()
        if (clearHistory) BrowserDb.get(context).clearHistory()
        // 기억해 둔 다운로드 주소(W20-5)도 방문 흔적이다
        if (clearHistory) com.orbit.browser.browser.download.DownloadIntercept.clearLearned(context)
        context.cacheDir.listFiles()?.forEach { it.deleteRecursively() }
    }
}
