package com.orbit.browser.ui.gesture

/**
 * "탭하고 바로 스와이프" 제스처 시작 판정(명세 5.7, D-30). 화면 좌표 하나의 터치 흐름만 본다(순수).
 *
 * 1. 첫 탭은 페이지가 그대로 받는다. 짧고(≤ [TAP_MS]) 거의 움직이지 않은 탭이면 기억한다.
 * 2. [intervalMs] 안에 [nearPx] 안을 다시 누르면 그 DOWN을 **보류**한다(페이지에 아직 안 보냄).
 * 3. 보류 중 [movePx] 이상 움직이면 그리기 시작 — 페이지는 이 터치를 끝까지 보지 못한다. 그래서
 *    WebView의 quick-scale(두 번 탭 후 끌어 확대)도 일어나지 않고, 확대는 핀치로만 한다.
 * 4. 움직이지 않고 떼면(더블탭) 보류한 DOWN과 UP을 원래 시각 그대로 페이지에 다시 보낸다: 사이트의
 *    더블탭 동작(10초 이동, 확대)이 그대로 산다. 손가락을 [HOLD_MS] 넘게 대고만 있거나 두 번째 손가락이
 *    닿으면 보류를 풀고 페이지에 넘긴다(길게 누르기·핀치).
 */
class TapDrag(var intervalMs: Long = 300, var nearPx: Float = 84f, var movePx: Float = 52f, var slopPx: Float = 24f) {

    enum class Out {
        /** 이 이벤트를 페이지에 보낸다. */ PASS,
        /** 이 이벤트를 삼킨다(보류 중). */ HOLD,
        /** 보류한 DOWN을 먼저 보내고 이 이벤트도 보낸다. */ REPLAY,
        /** 그리기 시작(보류한 DOWN 위치부터). */ START,
        /** 그리기 중. */ MOVE,
        /** 그리기 끝: 인식해 실행. */ END,
        /** 그리기 취소(두 번째 손가락 등): 실행하지 않고 남은 이벤트는 삼킨다. */ ABORT,
    }

    private enum class S { IDLE, FIRST, WAIT, HELD, DRAW, SWALLOW }
    private var s = S.IDLE
    private var dx = 0f; private var dy = 0f; private var dt = 0L; private var moved = false
    private var tx = 0f; private var ty = 0f; private var tUp = 0L
    /** 보류한 DOWN의 위치. START 때 궤적의 첫 점으로 쓴다. */
    var heldX = 0f; private set
    var heldY = 0f; private set
    private var heldT = 0L

    val holding get() = s == S.HELD
    val drawing get() = s == S.DRAW

    /** 첫 탭이 링크·입력칸 위였거나 페이지 이동이 시작되면 이번 흐름의 제스처를 취소한다. */
    fun cancelSequence() { if (s == S.WAIT || s == S.FIRST) s = S.IDLE }

    /** 보류 중 손가락을 대고만 있을 때(MOVE가 오지 않을 때) 부른다. true면 보류한 DOWN을 페이지에 보낸다. */
    fun onTimeout(now: Long): Boolean {
        if (s == S.HELD && now - heldT >= HOLD_MS) { s = S.IDLE; return true }
        return false
    }

    /** [action]은 MotionEvent.actionMasked 값. 좌표는 화면 기준. */
    fun on(action: Int, x: Float, y: Float, t: Long, enabled: Boolean): Out = when (action) {
        DOWN -> {
            if (enabled && s == S.WAIT && t - tUp <= intervalMs && dist(x, y, tx, ty) <= nearPx) {
                s = S.HELD; heldX = x; heldY = y; heldT = t; Out.HOLD
            } else {
                s = if (enabled) S.FIRST else S.IDLE
                dx = x; dy = y; dt = t; moved = false; Out.PASS
            }
        }
        MOVE -> when (s) {
            S.HELD -> when {
                dist(x, y, heldX, heldY) >= movePx -> { s = S.DRAW; Out.START }
                t - heldT >= HOLD_MS -> { s = S.IDLE; Out.REPLAY }
                else -> Out.HOLD
            }
            S.DRAW -> Out.MOVE
            S.SWALLOW -> Out.HOLD
            else -> { if (s == S.FIRST && dist(x, y, dx, dy) > slopPx) moved = true; Out.PASS }
        }
        UP -> when (s) {
            S.HELD -> { s = S.IDLE; Out.REPLAY }
            S.DRAW -> { s = S.IDLE; Out.END }
            S.SWALLOW -> { s = S.IDLE; Out.HOLD }
            S.FIRST -> {
                if (!moved && t - dt <= TAP_MS && dist(x, y, dx, dy) <= slopPx) { s = S.WAIT; tx = x; ty = y; tUp = t } else s = S.IDLE
                Out.PASS
            }
            else -> { s = S.IDLE; Out.PASS }
        }
        POINTER_DOWN -> when (s) {
            S.HELD -> { s = S.IDLE; Out.REPLAY }
            S.DRAW -> { s = S.SWALLOW; Out.ABORT }
            S.SWALLOW -> Out.HOLD
            else -> { s = S.IDLE; Out.PASS }
        }
        CANCEL -> when (s) {
            S.HELD -> { s = S.IDLE; Out.HOLD }
            S.DRAW -> { s = S.IDLE; Out.ABORT }
            S.SWALLOW -> { s = S.IDLE; Out.HOLD }
            else -> { s = S.IDLE; Out.PASS }
        }
        else -> when (s) { S.HELD, S.SWALLOW -> Out.HOLD; S.DRAW -> Out.MOVE; else -> Out.PASS }
    }

    private fun dist(ax: Float, ay: Float, bx: Float, by: Float) = kotlin.math.hypot(ax - bx, ay - by)

    companion object {
        const val DOWN = 0; const val UP = 1; const val MOVE = 2; const val CANCEL = 3; const val POINTER_DOWN = 5
        const val TAP_MS = 300L
        const val HOLD_MS = 450L
        /** 감도 0(둔하게)/1(보통)/2(민감하게): 탭 간격 ms, 거리 허용 dp, 이동 문턱 dp. */
        val INTERVAL_MS = longArrayOf(250, 300, 400)
        val NEAR_DP = floatArrayOf(24f, 32f, 48f)
        val MOVE_DP = floatArrayOf(24f, 20f, 16f)
    }
}
