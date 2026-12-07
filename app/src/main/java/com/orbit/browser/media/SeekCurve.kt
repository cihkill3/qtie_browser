package com.orbit.browser.media

import kotlin.math.abs
import kotlin.math.exp

/**
 * 영상 스와이프 탐색의 속도별 배율(초/px) 곡선(명세 5.14). Android에 의존하지 않는다.
 * 페이지 스크립트(JS)가 같은 식을 쓰며, 상수는 [Params]에서 스크립트 문자열로 넣는다.
 */
object SeekCurve {
    /** 순간 속도 평활(EMA) 시간상수 ms. */
    const val TAU_MS = 80.0
    /** g_max = clamp(duration / (FILL × 화면 폭), G_MAX_FLOOR, cap): 화면 폭의 80%를 빠르게 끌면 영상 끝까지. */
    const val FILL = 0.8
    const val G_MAX_FLOOR = 0.3
    /** 되돌리기 취소 범위 px. */
    const val CANCEL_PX = 24

    /** 튜닝 값: 정밀 구간 배율, 가속 시작·끝 속도(px/s), g_max 상한. */
    data class Params(val gMin: Double = 0.05, val v1: Double = 150.0, val v2: Double = 1500.0, val gMaxCap: Double = 3.0) {
        /** 범위를 벗어난 값은 잘라 낸다. v2는 v1보다 크게 유지. */
        fun clamped(): Params {
            val a = gMin.coerceIn(0.01, 0.5)
            val b = v1.coerceIn(50.0, 500.0)
            return Params(a, b, v2.coerceIn(maxOf(600.0, b + 100.0), 5000.0), gMaxCap.coerceIn(0.5, 10.0))
        }
    }

    fun smoothstep(t: Double): Double { val c = t.coerceIn(0.0, 1.0); return c * c * (3 - 2 * c) }

    /** 감도(0.5/1/2)는 g_max에만 곱한다. g_max가 g_min보다 작으면 g_min. */
    fun gMax(duration: Double, widthPx: Double, sens: Double, p: Params = Params()): Double {
        val base = (duration / (FILL * maxOf(1.0, widthPx))).coerceIn(G_MAX_FLOOR, p.gMaxCap)
        return maxOf(p.gMin, base * sens)
    }

    /** 속도 v(px/s)에서의 배율(초/px). */
    fun gain(v: Double, gMax: Double, p: Params = Params()): Double {
        val top = maxOf(p.gMin, gMax)
        return p.gMin + smoothstep((v - p.v1) / (p.v2 - p.v1)) * (top - p.gMin)
    }

    /** EMA 한 단계: dt ms 동안의 순간 속도 inst를 prev에 섞는다. */
    fun ema(prev: Double, inst: Double, dtMs: Double): Double {
        if (dtMs <= 0) return prev
        val a = 1 - exp(-dtMs / TAU_MS)
        return prev + (inst - prev) * a
    }

    /** JS와 같은 누적 규칙(시험용 모델): 이동마다 dx × g(v)를 더한다. */
    class Tracker(private val x0: Double, private val duration: Double, private val t0: Double,
                  private val gMax: Double, private val p: Params = Params(), v0: Double = 0.0) {
        private var lastX = x0; private var lastT = 0.0; private var prevX = Double.NaN
        private var v = v0   // 시험에서 이미 속도가 붙은 상태로 시작할 때
        var acc = 0.0; private set
        var fast = false; private set

        /** 터치 위치 x, 시각 tMs. 되돌아와 시작점 근처면 0. 반환은 목표 변화량(초). */
        fun move(x: Double, tMs: Double): Double {
            val dt = tMs - lastT
            if (dt > 0) { v = ema(v, abs(x - lastX) / dt * 1000, dt); lastT = tMs }
            lastX = x
            if (abs(x - x0) < CANCEL_PX) { acc = 0.0; prevX = x0 + (if (x >= x0) CANCEL_PX else -CANCEL_PX); fast = false; return 0.0 }
            if (prevX.isNaN()) prevX = x0 + (if (x >= x0) CANCEL_PX else -CANCEL_PX)   // 탐색이 정해진 지점부터 센다
            val g = gain(v, gMax, p)
            acc = (acc + (x - prevX) * g).coerceIn(-t0, duration - t0)
            prevX = x
            fast = g > 0.5 * maxOf(p.gMin, gMax)
            return acc
        }
    }
}
