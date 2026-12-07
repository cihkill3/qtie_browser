package com.orbit.browser.ui.chrome

import kotlin.math.abs

/** 바 이동 계산. Android 클래스 없이 시험할 수 있는 순수 함수만 둔다. */
object BarMath {
    const val DIRECTION_DP = 4f

    /** 방향이 정해진 뒤 반대로 바꾸려면 이만큼 거꾸로 움직여야 한다 (W16: 손을 뗄 때의 흔들림으로 숨은 바가 다시 나오지 않게). */
    const val REVERSE_DP = 24f

    /** 방향 누적 결과. [dir] > 0 숨김, < 0 보임, 0 미정. */
    data class Dir(val acc: Float, val dir: Int)

    /** [d] > 0 은 손가락이 위로(숨김). 같은 방향이면 누적, 뒤집히면 새로 시작. 누적이 한계를 넘으면 확정. */
    fun accumulateDir(prev: Dir, d: Float, thresholdPx: Float, reverseThresholdPx: Float = thresholdPx): Dir {
        if (d == 0f) return prev
        val acc = if (prev.acc != 0f && (d > 0) == (prev.acc > 0)) prev.acc + d else d
        val sign = if (acc > 0) 1 else -1
        // 아직 방향이 없거나 같은 방향이면 작은 한계, 정해진 방향을 뒤집을 때는 큰 한계.
        val need = if (prev.dir == 0 || prev.dir == sign) thresholdPx else reverseThresholdPx
        val dir = if (abs(acc) > need) sign else prev.dir
        return Dir(acc, dir)
    }

    fun clampOffset(off: Float, d: Float, max: Float): Float = (off + d).coerceIn(0f, maxOf(0f, max))

    /** 손을 뗐을 때 목표. 방향이 확정되었으면 그쪽 끝, 아니면 가까운 쪽. */
    fun settleTarget(dir: Int, off: Float, max: Float): Float = when {
        max <= 0f -> 0f
        dir > 0 -> max
        dir < 0 -> 0f
        off * 2 >= max -> max
        else -> 0f
    }

    /** 스크롤 가능한 길이가 숨길 양 이하이면 짧은 페이지. */
    fun isShortPage(contentHeight: Int, viewHeight: Int, hideRangePx: Int): Boolean =
        contentHeight - viewHeight <= hideRangePx

    /** WebView가 스크롤을 시작했고 세로로 slop 이상 움직였으면 바가 따라가기 시작한다. */
    fun shouldStartTracking(dx: Float, dy: Float, slop: Float, webScrolled: Boolean): Boolean =
        shouldStartTracking(dx, dy, slop, webScrolled, pullDownAtTop = false)

    /**
     * W13: 문서가 더 위로 스크롤될 수 없을 때(맨 위, 스크롤 없는 문서, 안쪽 스크롤 상자만 있는 SPA)
     * 손가락을 아래로 끌면([dy] > 0) WebView 스크롤이 없어도 바가 따라 나온다.
     */
    fun shouldStartTracking(dx: Float, dy: Float, slop: Float, webScrolled: Boolean, pullDownAtTop: Boolean): Boolean =
        shouldStartTracking(dx, dy, slop, webScrolled, pullDownAtTop, free = false)

    /**
     * W25-3: [free]는 스크롤할 것이 없는(또는 숨길 양보다 적은) 문서다. 페이지가 스크롤되기를 기다릴 수 없으므로
     * 세로로 slop 이상 밀면 위·아래 어느 쪽이든 바가 따라간다.
     */
    fun shouldStartTracking(dx: Float, dy: Float, slop: Float, webScrolled: Boolean, pullDownAtTop: Boolean, free: Boolean): Boolean =
        (webScrolled || free || (pullDownAtTop && dy > 0)) && abs(dy) > slop && abs(dx) <= abs(dy)
}
