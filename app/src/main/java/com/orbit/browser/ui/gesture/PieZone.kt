package com.orbit.browser.ui.gesture

import kotlin.math.max
import kotlin.math.min

/**
 * 파이 메뉴 시작 구간·위치 판정 (W17-PIE). Android 클래스에 의존하지 않는다.
 *
 * 기본값(W26 배포판, 사용자 결정): 왼쪽·오른쪽 모두 켬, 구간 52~73%. 그 전 기본값은 오른쪽만 켬, 40~65%였다(가장자리 중간 높이),
 * 폭 20dp(시스템 뒤로 기본 약 24dp 안쪽; 제외 영역을 걸어 두므로 이 폭 안에서는 앱이 받는다).
 * One Hand Operation+ 같은 다른 앱 손잡이의 기본 위치는 미확인 -> 설정에서 구간·폭을 조정하게 안내한다.
 */
object PieZone {
    enum class Side { LEFT, RIGHT }

    const val ZONE_MIN = 25
    const val ZONE_MAX = 75
    const val ZONE_GAP = 5
    const val EDGE_MIN = 12
    const val EDGE_MAX = 40
    const val DEF_START = 52
    const val DEF_END = 73
    const val DEF_EDGE = 20
    const val EXCLUSION_MAX_DP = 200f
    const val STRIP_DP = 4f
    const val SWEEP_DEG = 170f
    const val RADIUS_DP = 150f
    const val RADIUS_MIN_DP = 120f

    data class Config(
        val on: Boolean, val left: Boolean, val right: Boolean,
        val start: Int, val end: Int, val edgeDp: Int, val visible: Boolean,
    )

    data class Rect(val l: Int, val t: Int, val r: Int, val b: Int) { val height get() = b - t }
    data class Geom(val cy: Float, val radius: Float)

    /** 시작 25..70, 끝은 시작+5..75로 맞춘다. */
    fun normalize(start: Int, end: Int): Pair<Int, Int> {
        val s = start.coerceIn(ZONE_MIN, ZONE_MAX - ZONE_GAP)
        return s to end.coerceIn(s + ZONE_GAP, ZONE_MAX)
    }

    fun edgeDp(v: Int) = v.coerceIn(EDGE_MIN, EDGE_MAX)

    /** (x, y)가 켜진 구간의 가장자리 [edgeDp] 이내이면 그 쪽. 경계는 포함. 좌표는 창(화면) 기준. */
    fun inZone(x: Float, y: Float, w: Float, h: Float, density: Float, c: Config): Side? {
        if (!c.on || w <= 0f || h <= 0f) return null
        val (s, e) = normalize(c.start, c.end)
        if (y < h * s / 100f || y > h * e / 100f) return null
        val edge = edgeDp(c.edgeDp) * density
        return when {
            c.left && x >= 0f && x <= edge -> Side.LEFT
            c.right && x <= w && x >= w - edge -> Side.RIGHT
            else -> null
        }
    }

    /**
     * 터치 높이를 중심으로 하되 반원(위아래 [radius])이 [top]..[bottom] 안에 들게 중심을 민다.
     * 높이가 모자라면 반지름을 [minRadius]까지 줄이고, 그래도 안 들면 구간 가운데에 둔다.
     */
    fun pieCenter(touchY: Float, top: Float, bottom: Float, radius: Float, minRadius: Float): Geom {
        val half = (bottom - top) / 2f
        val r = min(radius, max(half, minRadius))
        val lo = top + r
        val hi = bottom - r
        val cy = if (lo > hi) (top + bottom) / 2f else touchY.coerceIn(lo, hi)
        return Geom(cy, r)
    }

    /** 시스템 뒤로 제스처 제외 사각형(창 좌표). 구간이 200dp보다 길면 가운데 200dp. 꺼진 쪽은 null. */
    fun exclusionRect(side: Side, w: Int, h: Int, c: Config, density: Float): Rect? {
        if (!c.on || (side == Side.LEFT && !c.left) || (side == Side.RIGHT && !c.right)) return null
        val (s, e) = normalize(c.start, c.end)
        var t = (h * s / 100f).toInt()
        var b = (h * e / 100f).toInt()
        val maxPx = (EXCLUSION_MAX_DP * density).toInt()
        if (b - t > maxPx) { val mid = (t + b) / 2; t = mid - maxPx / 2; b = t + maxPx }
        val edge = (edgeDp(c.edgeDp) * density).toInt()
        return if (side == Side.LEFT) Rect(0, t, edge, b) else Rect(w - edge, t, w, b)
    }

    /** 가장자리에서 안쪽으로 [slop] 넘게 움직였는지 (가로 이동이 세로 이상). */
    fun draggedInward(side: Side, dx: Float, dy: Float, slop: Float): Boolean {
        val inward = if (side == Side.LEFT) dx else -dx
        return inward > slop && inward >= kotlin.math.abs(dy)
    }

    /** 반원 시작각(도, 반시계, 오른쪽 0). 왼쪽 가장자리는 오른쪽을 향한다. 양 끝을 비워 170도. */
    fun startDeg(side: Side): Float = if (side == Side.LEFT) 360f - SWEEP_DEG / 2 else 90f + (180f - SWEEP_DEG) / 2
}
