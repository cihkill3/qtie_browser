package com.orbit.browser.ui.chrome

import android.view.MotionEvent

/**
 * 바 제어기(CHROME의 `BarsController`)로 들어가는 입력 (명세 5.3·5.4).
 * MainActivity(INTEG)가 WebView·키보드 이벤트를 여기로 넘긴다. 모두 메인 스레드.
 */
interface ChromeHooks {
    /** WebView에 들어온 터치. 두 손가락·가로 제스처 판정은 구현 쪽에서 한다. */
    fun onWebTouch(e: MotionEvent)

    /** WebView 스크롤. [dy]는 이번 변화량(px), 나머지는 현재 값(px). */
    fun onWebScroll(dy: Int, scrollY: Int, contentHeight: Int, viewHeight: Int)

    /** 키보드 표시 변화. 보이면 하단바를 숨기고 상단을 보인다. */
    fun onImeVisible(visible: Boolean, imeHeight: Int)

    /** 전체화면·찾기 등에서 바 움직임을 멈춘다. */
    fun setSuspended(suspended: Boolean)

    /** 바를 모두 보인다 (같은 페이지 맨 위, 탭 전환 등). */
    fun showBars(animate: Boolean)
}

/** 바 제어기가 붙기 전의 빈 구현. 아무 일도 하지 않는다. */
object NoopChromeHooks : ChromeHooks {
    override fun onWebTouch(e: MotionEvent) {}
    override fun onWebScroll(dy: Int, scrollY: Int, contentHeight: Int, viewHeight: Int) {}
    override fun onImeVisible(visible: Boolean, imeHeight: Int) {}
    override fun setSuspended(suspended: Boolean) {}
    override fun showBars(animate: Boolean) {}
}
