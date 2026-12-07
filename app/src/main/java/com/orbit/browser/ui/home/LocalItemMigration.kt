package com.orbit.browser.ui.home

import androidx.annotation.WorkerThread
import com.orbit.browser.data.Prefs
import com.orbit.browser.data.store.LocalItem
import com.orbit.browser.data.store.LocalItemStore

/**
 * 예전 `Prefs.pinnedShortcuts`를 `LocalItemStore`로 옮긴다(5.7).
 * 옮긴 뒤 prefs 값을 비우므로 여러 번 불러도 안전하다. 호출은 INTEG.
 */
object LocalItemMigration {
    /** 옮길 (주소, 제목) 목록(순수). 잘못된 주소·중복은 건너뛴다. */
    fun plan(old: List<Pair<String, String>>, existing: List<LocalItem>): List<Pair<String, String>> {
        val seen = ArrayList<LocalItem>(existing)
        val out = ArrayList<Pair<String, String>>()
        for ((url, title) in old) {
            if (seen.size >= HomeRules.MAX_ITEMS) break
            if (HomeRules.check(seen, title, url) != HomeRules.Check.Ok) continue
            val t = HomeRules.titleOrHost(title, url)
            seen.add(LocalItem("", t, url, seen.size))
            out.add(url to t)
        }
        return out
    }

    /** @return 옮긴 항목 수 */
    @WorkerThread
    fun run(prefs: Prefs, store: LocalItemStore): Int {
        val old = prefs.pinnedShortcuts
        if (old.isEmpty()) return 0
        val moved = plan(old.map { it.url to it.title }, store.all())
        for ((url, title) in moved) store.add(title, url)
        prefs.pinnedShortcuts = emptyList()
        return moved.size
    }
}
