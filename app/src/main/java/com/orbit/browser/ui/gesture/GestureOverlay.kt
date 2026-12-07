package com.orbit.browser.ui.gesture

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.MotionEvent
import android.view.View
import android.widget.Toast
import com.google.android.material.color.MaterialColors
import com.orbit.browser.R
import com.orbit.browser.browser.command.Command
import com.orbit.browser.browser.command.CommandSink
import com.orbit.browser.ui.bottombar.CommandUi

/**
 * 그리기 제스처의 궤적 표시와 인식(명세 5.7). 시작 방식(D-30):
 * - 탭하고 바로 스와이프(기본): MainActivity가 [TapDrag]로 판정해 [begin]/[move]/[end]로 넘긴다.
 * - 가장자리 띠(선택): 화면 왼쪽·오른쪽 24dp에서 시작한 스트로크. 밖에서 시작한 터치는 소비하지 않는다.
 * - 그리기 버튼(GESTURE_DRAW 명령): [arm] 뒤 웹 영역 어디서나 한 획.
 */
class GestureOverlay(
    context: Context,
    private val sink: CommandSink,
    private val map: () -> Map<String, String>,
    private val visible: () -> Boolean,
    /** 가장자리 띠에서 시작하는 방식을 쓰는지. */
    private val edgeMode: () -> Boolean = { true },
    /** 진동을 쓸지 (설정 > 제스처 > 진동, W20-3). */
    private val haptics: () -> Boolean = { true },
) : View(context) {

    private val dp = resources.displayMetrics.density
    private val edge = 24 * dp
    private val minSeg = 32 * dp
    private val points = ArrayList<Pair<Float, Float>>()
    private val path = Path()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 4 * dp; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private var on = false
    private var active = false
    private var toast: Toast? = null

    fun setActive(on: Boolean) {
        this.on = on
        if (!on) { active = false; path.reset(); invalidate() }
        visibility = if (on) VISIBLE else GONE
    }

    /** 그리기 버튼으로 켠 한 획 모드. 시각(uptime)까지 유효. */
    private var armedUntil = 0L

    /** 그리기 버튼(GESTURE_DRAW): 다음 한 획을 웹 영역 어디서나 받는다(5초). */
    fun arm() {
        armedUntil = android.os.SystemClock.uptimeMillis() + ARM_MS
        show(context.getString(R.string.gesture_draw_armed))
    }

    // ---- 탭하고 바로 스와이프: 좌표는 화면 기준, 여기서 이 뷰 기준으로 바꾼다.
    private val loc = IntArray(2)
    private fun lx(x: Float) = x - loc[0]
    private fun ly(y: Float) = y - loc[1]

    fun begin(x0: Float, y0: Float, x: Float, y: Float) {
        getLocationOnScreen(loc)
        active = true
        points.clear(); path.reset()
        points.add(lx(x0) to ly(y0)); path.moveTo(lx(x0), ly(y0))
        points.add(lx(x) to ly(y)); path.lineTo(lx(x), ly(y))
        // 탭하고 바로 스와이프(D-30)가 그리기로 인식된 순간을 알린다
        Haptics.open(this, haptics())
        if (visible()) invalidate()
    }

    fun move(x: Float, y: Float) {
        if (!active) return
        points.add(lx(x) to ly(y)); path.lineTo(lx(x), ly(y))
        if (visible()) invalidate()
    }

    fun end(x: Float, y: Float) {
        if (!active) return
        active = false
        points.add(lx(x) to ly(y))
        val g = GestureLogic.directions(points, minSeg)
        path.reset(); invalidate()
        if (com.orbit.browser.BuildConfig.DEBUG) android.util.Log.d("OrbitGesture", "gesture=$g")
        run(g)
    }

    fun abort() { active = false; path.reset(); invalidate() }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (!on) return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val armed = android.os.SystemClock.uptimeMillis() < armedUntil
                armedUntil = 0L
                if (!armed && (!edgeMode() || (e.x > edge && e.x < width - edge))) return false
                active = true
                points.clear(); path.reset()
                points.add(e.x to e.y); path.moveTo(e.x, e.y)
                parent?.requestDisallowInterceptTouchEvent(true)
                return true
            }
            MotionEvent.ACTION_MOVE -> if (active) {
                points.add(e.x to e.y); path.lineTo(e.x, e.y)
                if (visible()) invalidate()
            }
            MotionEvent.ACTION_UP -> if (active) {
                active = false
                points.add(e.x to e.y)
                val g = GestureLogic.directions(points, minSeg)
                path.reset(); invalidate()
                if (com.orbit.browser.BuildConfig.DEBUG) android.util.Log.d("OrbitGesture", "gesture=$g")
                run(g)
                return true
            }
            MotionEvent.ACTION_CANCEL -> { active = false; path.reset(); invalidate() }
        }
        return active
    }

    private fun run(g: String) {
        if (g.isEmpty()) return
        val c = map()[g]?.let { Command.fromId(it) }
        if (c == null) { show(context.getString(R.string.gesture_unknown)); return }
        show(context.getString(CommandUi.label(c)))
        if (sink.isEnabled(c)) {
            Haptics.confirm(this, haptics())
            sink.execute(c)
        }
    }

    private fun show(msg: String) {
        toast?.cancel()
        toast = Toast.makeText(context, msg, Toast.LENGTH_SHORT).also { it.show() }
    }

    companion object { const val ARM_MS = 5000L }

    override fun onDraw(canvas: Canvas) {
        if (!active || !visible()) return
        paint.color = MaterialColors.getColor(this, androidx.appcompat.R.attr.colorPrimary)
        canvas.drawPath(path, paint)
    }
}
