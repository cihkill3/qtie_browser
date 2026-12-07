package com.orbit.browser.ui.gesture

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot

/** Android에 의존하지 않는 순수 판정 로직 (단위 시험용). */
object GestureLogic {

    enum class Swipe { NONE, NEXT, PREVIOUS }

    /** 가로로 slop보다 크고 세로의 2배 이상이면 스와이프. 왼쪽으로 민 것이 NEXT. */
    fun classifySwipe(dx: Float, dy: Float, slop: Float): Swipe {
        if (abs(dx) <= slop || abs(dx) < abs(dy) * 2f) return Swipe.NONE
        return if (dx < 0) Swipe.NEXT else Swipe.PREVIOUS
    }

    /**
     * 파이 칸 계산. 각도는 오른쪽 0도, 위쪽 90도, 왼쪽 180도(반시계).
     * 부채꼴은 [startDeg]부터 [sweepDeg]만큼. 바깥/안쪽/범위 밖이면 -1. 칸 0이 [startDeg] 쪽.
     */
    fun pieSlot(dx: Float, dy: Float, count: Int, startDeg: Float, sweepDeg: Float, inner: Float, outer: Float): Int {
        if (count <= 0) return -1
        val r = hypot(dx, dy)
        if (r < inner || r > outer) return -1
        var a = Math.toDegrees(atan2((-dy).toDouble(), dx.toDouble())).toFloat() // -180..180, 위쪽이 +
        if (a < 0) a += 360f
        var rel = a - startDeg
        if (rel < 0) rel += 360f
        if (rel > sweepDeg) return -1
        val i = (rel / (sweepDeg / count)).toInt()
        return i.coerceAtMost(count - 1)
    }

    /** 점 목록(x0,y0,x1,y1,...)을 방향 글자열(U/D/L/R, 최대 [maxLen])로. 구간 길이가 [minSeg] 이상일 때만 센다. */
    fun directions(points: List<Pair<Float, Float>>, minSeg: Float, maxLen: Int = 3): String {
        if (points.size < 2) return ""
        val sb = StringBuilder()
        var ax = points[0].first
        var ay = points[0].second
        for (p in points) {
            val dx = p.first - ax
            val dy = p.second - ay
            if (hypot(dx, dy) < minSeg) continue
            val d = if (abs(dx) >= abs(dy)) { if (dx > 0) 'R' else 'L' } else { if (dy > 0) 'D' else 'U' }
            if (sb.isEmpty() || sb.last() != d) {
                if (sb.length >= maxLen) break
                sb.append(d)
            }
            ax = p.first
            ay = p.second
        }
        return sb.toString()
    }

    /** 제스처 글자열이 올바른지 (U/D/L/R 1~3글자). */
    fun isValidGesture(s: String) = s.length in 1..3 && s.all { it in "UDLR" }
}
