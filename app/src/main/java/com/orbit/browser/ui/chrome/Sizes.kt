package com.orbit.browser.ui.chrome

/** 명세 5.3 크기 단계 표. dp/sp 값만 돌려주고 뷰는 건드리지 않는다. */
object Sizes {
    const val DEFAULT_LEVEL = 2
    const val MIN_LEVEL = 0
    const val MAX_LEVEL = 3
    const val MIN_TOUCH_DP = 48

    class Top(
        val tabHeightDp: Int, val tabWidthDp: Int, val tabTextSp: Int, val tabPadStartDp: Int,
        val closeIconDp: Int, val closeCellDp: Int, val newTabIconDp: Int, val newTabCellDp: Int,
        val addressHeightDp: Int, val addressTextSp: Int, val addressIconDp: Int,
    )

    class Bottom(val heightDp: Int, val iconDp: Int)

    private val TOP = arrayOf(
        Top(40, 140, 14, 8, 20, 30, 32, 40, 54, 15, 32),
        Top(30, 100, 12, 6, 16, 26, 22, 32, 42, 13, 32),
        Top(26, 84, 11, 5, 14, 22, 18, 28, 36, 12, 28),
        Top(22, 72, 10, 4, 12, 20, 16, 24, 30, 11, 24),
    )
    private val BOTTOM = arrayOf(Bottom(48, 32), Bottom(42, 28), Bottom(36, 26), Bottom(32, 24))

    fun clamp(level: Int): Int = level.coerceIn(MIN_LEVEL, MAX_LEVEL)

    fun top(level: Int): Top = TOP[clamp(level)]

    fun bottom(level: Int): Bottom = BOTTOM[clamp(level)]

    /** 큰 터치 영역 설정이 켜지면 최소 48dp. */
    fun touchTarget(dp: Int, large: Boolean): Int = if (large) maxOf(dp, MIN_TOUCH_DP) else dp

    fun dpToPx(dp: Number, density: Float): Int = Math.round(dp.toFloat() * density)
}
