package com.orbit.browser.ui.gesture

import android.os.Build
import android.util.Log
import android.view.HapticFeedbackConstants
import android.view.View
import com.orbit.browser.BuildConfig

/**
 * 파이 메뉴·그리기 제스처의 짧은 진동 (W20-3).
 *
 * View.performHapticFeedback을 쓰므로 진동 권한이 필요 없고, 시스템의 '터치 진동' 설정이 꺼져 있으면 울리지 않는다.
 * 앱 설정(설정 > 제스처 > 진동)이 꺼져 있으면 부르지 않는다.
 */
object Haptics {
    private const val TAG = "OrbitHaptic"

    /** 메뉴가 나타남·제스처 인식 시작: 약한 틱. */
    fun open(v: View, on: Boolean) = fire(v, on, "open", HapticFeedbackConstants.CONTEXT_CLICK)

    /** 끌면서 다른 칸으로 넘어감: 아주 약한 틱. */
    fun tick(v: View, on: Boolean) = fire(v, on, "tick", HapticFeedbackConstants.CLOCK_TICK)

    /** 명령 실행: 확정 느낌. API 30 미만은 가상 키 진동. */
    fun confirm(v: View, on: Boolean) = fire(
        v, on, "confirm",
        if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.VIRTUAL_KEY
    )

    private fun fire(v: View, on: Boolean, what: String, constant: Int) {
        if (!on) return
        val ok = try { v.performHapticFeedback(constant) } catch (_: Throwable) { false }
        if (BuildConfig.DEBUG) Log.i(TAG, "$what performed=$ok")
    }
}
