package com.orbit.browser.browser

import android.webkit.WebView
import com.orbit.browser.data.HistoryWindow
import com.orbit.browser.data.store.NavEntry
import com.orbit.browser.data.store.ReplayPolicy
import java.util.UUID

/**
 * 탭의 앱 기록과 WebView 스택을 맞춘다 (명세 7.3).
 *
 * - 이동이 확정될 때마다(`doUpdateVisitedHistory`) `copyBackForwardList()`로 실제 스택을 읽는다.
 *   콜백 순서로 이동을 추정하지 않는다.
 * - 앱 기록 = (스택 앞의 가상 항목) + (WebView 스택) + (스택 뒤의 가상 항목), 20개 창.
 * - 가상 항목으로 이동이 확정되면 `clearHistory()`로 스택을 비워 스택 첫 항목이 앱 기록의 그 위치가 되게 한다.
 * 모두 메인 스레드.
 */
object HistorySync {

    /** 순수 계산부 (단위 시험 대상). */
    data class State(
        val history: List<NavEntry>,
        val index: Int,
        val stackBase: Int,
        val virtualAfter: List<NavEntry>,
    )

    /**
     * [prevHistory]·[prevBase]·[prevAfter]에 새 스택([stack], 현재 [stackIndex])을 합친다.
     * [grew]: 스택이 길어지며 끝에 섰다 = 새 링크로 이동 → 뒤쪽 가상 항목을 버린다.
     */
    fun merge(
        prevHistory: List<NavEntry>,
        prevBase: Int,
        prevAfter: List<NavEntry>,
        stack: List<NavEntry>,
        stackIndex: Int,
        grew: Boolean,
    ): State {
        val before = prevHistory.take(prevBase.coerceIn(0, prevHistory.size))
        val after = if (grew) emptyList() else prevAfter
        val all = before + stack + after
        val idx = before.size + stackIndex.coerceIn(0, maxOf(0, stack.size - 1))
        val r = HistoryWindow.range(all.size, idx)
        val win = all.subList(r.start, r.end).toList()
        val stackEnd = before.size + stack.size
        val keptAfter = after.take(maxOf(0, r.end - stackEnd))
        return State(win, r.currentIndex, before.size - r.start, keptAfter)
    }

    /** 이동 확정 시 호출. 앱 기록이 바뀌었으면 true. */
    fun sync(tab: Tab, web: WebView): Boolean {
        val list = web.copyBackForwardList()
        val n = list.size
        if (n == 0) return false

        val target = tab.pendingVirtual
        if (target >= 0 && target < tab.history.size) {
            // 가상 항목으로 이동이 확정됐다: 스택을 비우고 그 위치를 기준으로 삼는다.
            tab.pendingVirtual = -1
            val h = tab.history
            tab.historyIndex = target
            tab.stackBase = target
            tab.virtualAfter = h.subList(target + 1, h.size).toList()
            tab.history = h
            web.post { try { web.clearHistory() } catch (_: Throwable) { } }
            tab.lastStackSize = 1
            return true
        }
        tab.pendingVirtual = -1

        val old = tab.history
        val stack = (0 until n).map { k ->
            val item = list.getItemAtIndex(k)
            val url = item.url.orEmpty()
            // 같은 위치·같은 주소면 기존 id와 재전송 정책을 유지한다.
            val prev = old.getOrNull(tab.stackBase + k)?.takeIf { it.url == url }
            NavEntry(
                id = prev?.id ?: UUID.randomUUID().toString(),
                url = url,
                title = item.title.orEmpty().ifEmpty { prev?.title.orEmpty() },
                // POST로 연 항목은 자동으로 다시 보내지 않는다 (7.3).
                replayPolicy = if (tab.wasPosted(url)) ReplayPolicy.REQUIRES_USER_ACTION
                else prev?.replayPolicy ?: ReplayPolicy.SAFE_GET,
            )
        }.filter { it.url.isNotEmpty() && it.url != "about:blank" }
        if (stack.isEmpty()) return false
        val cur = list.currentIndex.coerceIn(0, stack.size - 1)
        val grew = tab.lastStackSize in 1 until n && list.currentIndex == n - 1
        val s = merge(old, tab.stackBase, tab.virtualAfter, stack, cur, grew)
        tab.lastStackSize = n
        val changed = s.history != old || s.index != tab.historyIndex
        tab.history = s.history
        tab.historyIndex = s.index
        tab.stackBase = s.stackBase
        tab.virtualAfter = s.virtualAfter
        return changed
    }

    /** WebView 스택으로 못 갈 때 쓸 가상 뒤 항목 위치, 없으면 -1. */
    fun virtualBack(tab: Tab): Int =
        if (tab.historyIndex > 0 && tab.historyIndex <= tab.stackBase) tab.historyIndex - 1 else -1

    /** 가상 앞 항목 위치, 없으면 -1. */
    fun virtualForward(tab: Tab): Int =
        if (tab.virtualAfter.isNotEmpty() && tab.historyIndex + 1 < tab.history.size) tab.historyIndex + 1 else -1
}
