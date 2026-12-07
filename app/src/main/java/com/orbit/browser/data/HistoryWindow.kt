package com.orbit.browser.data

/** 앱 기록 창 계산 (명세 7.3). Android 의존 없음. */
object HistoryWindow {
    const val MAX = 20

    /** [start, end) 구간과 창 안에서의 새 현재 위치. */
    data class Range(val start: Int, val end: Int, val currentIndex: Int)

    /** 길이 [n], 현재 위치 [i]. n이 0이면 빈 구간. */
    fun range(n: Int, i: Int): Range {
        if (n <= 0) return Range(0, 0, 0)
        val cur = i.coerceIn(0, n - 1)
        var start = maxOf(0, cur - (MAX - 1))
        val end = minOf(n, start + MAX)
        start = maxOf(0, end - MAX)
        return Range(start, end, cur - start)
    }

    data class Windowed<T>(val entries: List<T>, val currentIndex: Int)

    fun <T> window(all: List<T>, currentIndex: Int): Windowed<T> {
        val r = range(all.size, currentIndex)
        return Windowed(all.subList(r.start, r.end).toList(), r.currentIndex)
    }

    /**
     * 새 링크로 이동: 현재 뒤쪽 항목을 버리고 [next]를 붙인 뒤 창을 적용한다 (7.3 재시작 후 3번).
     * [entries]가 비어 있으면 [next]만 남는다.
     */
    fun <T> pushNew(entries: List<T>, currentIndex: Int, next: T): Windowed<T> {
        val keep = if (entries.isEmpty()) 0 else currentIndex.coerceIn(0, entries.size - 1) + 1
        val list = ArrayList<T>(keep + 1)
        list.addAll(entries.subList(0, keep))
        list.add(next)
        return window(list, list.size - 1)
    }
}
