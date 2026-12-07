package com.orbit.browser.ui.chrome

import com.orbit.browser.browser.command.Command

/**
 * 주소창 줄 버튼 구성 (W16). 항목은 특수 항목(URL·SHIELD·BOOKMARK·PROTECT) 또는 명령 ID.
 * "URL"은 꼭 하나 있어야 하고 지울 수 없다. Android 의존 없음 (단위 시험용).
 */
class AddressBarModel(items: List<String>) {
    val items: MutableList<String> = items.toMutableList()

    fun available(): List<String> = (SPECIAL + Command.entries.filter { it != Command.SWITCH_BAR_ROW }.map { it.id })
        .filter { it != URL && it !in items }

    fun add(id: String): Boolean {
        if (id in items || items.size >= MAX || !known(id)) return false
        // 새 항목은 메뉴 앞(없으면 끝)에 넣는다.
        val at = items.indexOf(Command.MENU.id).takeIf { it >= 0 } ?: items.size
        items.add(at, id); return true
    }

    fun removeAt(i: Int): Boolean {
        if (i !in items.indices || items[i] == URL) return false
        items.removeAt(i); return true
    }

    fun move(from: Int, to: Int) {
        if (from !in items.indices || to !in items.indices || from == to) return
        items.add(to, items.removeAt(from))
    }

    fun reset() { items.clear(); items.addAll(DEFAULT) }

    companion object {
        const val URL = "URL"
        const val SHIELD = "SHIELD"
        const val BOOKMARK = "BOOKMARK"
        const val PROTECT = "PROTECT"
        val SPECIAL = listOf(URL, SHIELD, BOOKMARK, PROTECT)
        /** 기본: 지금 화면(방패·북마크 추가·북마크 목록·주소·메뉴)에 보호 연결 버튼만 더한 것. */
        val DEFAULT = listOf(SHIELD, BOOKMARK, Command.BOOKMARKS.id, URL, PROTECT, Command.MENU.id)
        const val MAX = 9

        fun known(id: String) = id in SPECIAL || (Command.fromId(id) != null && id != Command.SWITCH_BAR_ROW.id)

        fun isValid(l: List<String>) = l.size in 1..MAX && l.count { it == URL } == 1 && l.all { known(it) } && l.distinct().size == l.size
    }
}
