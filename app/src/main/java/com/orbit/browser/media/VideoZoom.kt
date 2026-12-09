package com.orbit.browser.media

/**
 * 전체화면 영상 두 손가락 확대·화면 이동의 셈 (명세 5.27, W35). 페이지 스크립트([VideoSeek])가 같은 식을 쓴다.
 *
 * 좌표는 화면 px. 배율 1에서 영상 그림의 중심을 c0, 크기를 size라 하면 배율 s·이동 t일 때 그림은
 * c0 + t 를 중심으로 s·size 크기다. 그림 위의 점 p(중심 기준, 배율 1 좌표)는 화면의 c0 + t + s·p 에 보인다.
 */
object VideoZoom {
    /** 최소 1(기본 크기보다 작게는 안 된다), 최대 [MAX]. */
    const val MIN = 1.0
    const val MAX = 5.0

    fun clampScale(s: Double): Double = s.coerceIn(MIN, MAX)

    /**
     * 한 축의 이동 t를 가장자리를 넘지 않게 자른다: 키운 그림이 화면([view])보다 크면 그림 끝이 화면 끝 안쪽으로
     * 들어오지 않게, 작거나 같으면 움직이지 않게(0).
     */
    fun clampPan(t: Double, c0: Double, size: Double, view: Double, s: Double): Double {
        val half = s * size / 2
        val lo = minOf(0.0, view - c0 - half)
        val hi = maxOf(0.0, half - c0)
        return t.coerceIn(lo, hi)
    }

    /**
     * 벌리기·모으기: 시작 배율 [s0]·이동 [t0]에서 손가락 사이 거리가 [ratio]배가 됐을 때의 (배율, 이동).
     * 시작할 때 두 손가락 가운데([focal]) 아래에 있던 그림 점이 제자리에 있게 한다. 한 축 기준.
     */
    fun zoomAbout(s0: Double, t0: Double, c0: Double, focal: Double, ratio: Double): Pair<Double, Double> =
        zoomAt(s0, t0, c0, focal, focal, ratio)

    /**
     * 확대 제스처(W36): 시작할 때 두 손가락 가운데([focal0]) 아래에 있던 그림 점이 지금의 가운데([focal])를 따라간다.
     * 손가락 사이 거리가 그대로면 화면 이동만, 가운데가 그대로면 [zoomAbout]과 같다. 한 축 기준, 이동은 자르기 전 값.
     */
    fun zoomAt(s0: Double, t0: Double, c0: Double, focal0: Double, focal: Double, ratio: Double): Pair<Double, Double> {
        val s = clampScale(s0 * ratio)
        val p = (focal0 - c0 - t0) / s0
        return s to (focal - c0 - s * p)
    }
}
