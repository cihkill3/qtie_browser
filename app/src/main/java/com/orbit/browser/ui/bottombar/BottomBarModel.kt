package com.orbit.browser.ui.bottombar

import com.orbit.browser.browser.command.Command

/** 구성 화면의 순수 편집 로직 (Android 의존 없음, 단위 시험 대상). 명세 5.6. */
class BottomBarModel(main: List<Command>, sub: List<Command>) {
    val main: MutableList<Command> = main.toMutableList()
    val sub: MutableList<Command> = sub.toMutableList()

    fun row(isSub: Boolean) = if (isSub) sub else main

    /** 하단바 줄에 넣을 수 있는 명령 (SWITCH_BAR_ROW 제외). */
    fun available(): List<Command> = Command.entries.filter { it != Command.SWITCH_BAR_ROW }

    /** 줄이 가득 차거나 이미 있으면 false. */
    fun add(c: Command, toSub: Boolean): Boolean {
        val r = row(toSub)
        if (c == Command.SWITCH_BAR_ROW || r.size >= Command.MAX_PER_ROW || c in r) return false
        r.add(c)
        return true
    }

    fun removeAt(index: Int, fromSub: Boolean) {
        val r = row(fromSub)
        if (index in r.indices) r.removeAt(index)
    }

    fun move(from: Int, to: Int, inSub: Boolean) {
        val r = row(inSub)
        if (from !in r.indices || to !in r.indices || from == to) return
        r.add(to, r.removeAt(from))
    }

    fun reset() {
        main.clear(); main.addAll(Command.DEFAULT_MAIN_ROW)
        sub.clear()
    }

    /** 메인 줄은 비워 저장할 수 없다. */
    fun canSave(): Boolean = main.isNotEmpty()

    fun isInRow(c: Command): Boolean = c in main || c in sub

    companion object {
        fun parse(ids: List<String>): List<Command> = ids.mapNotNull { Command.fromId(it) }
    }
}
