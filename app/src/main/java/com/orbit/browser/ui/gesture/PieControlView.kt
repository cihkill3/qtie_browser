package com.orbit.browser.ui.gesture

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.Log
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.widget.FrameLayout
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.color.MaterialColors
import com.orbit.browser.BuildConfig
import com.orbit.browser.browser.command.Command
import com.orbit.browser.browser.command.CommandSink
import com.orbit.browser.ui.bottombar.CommandUi
import kotlin.math.cos
import kotlin.math.sin

/**
 * 화면 왼쪽·오른쪽 가장자리의 정해 둔 높이 구간에서 안쪽으로 끌면, 터치한 높이를 중심으로 반원(약 170도)
 * 부채꼴 메뉴가 펼쳐지고 칸 위에서 손을 떼면 명령을 실행한다. 구간 밖의 터치는 소비하지 않아 웹이 받는다.
 * 키보드가 떠 있거나 전체화면 영상([suppressed])이면 구간을 숨기고 받지 않는다.
 */
class PieControlView(
    context: Context,
    private val sink: CommandSink,
    private val config: () -> PieZone.Config,
    private val suppressed: () -> Boolean,
    private val actions: () -> List<String>,
    /** 진동을 쓸지 (설정 > 제스처 > 진동). */
    private val haptics: () -> Boolean = { true },
) : FrameLayout(context) {

    private val dp = resources.displayMetrics.density
    private val inner = 28 * dp
    private val outerMax = PieZone.RADIUS_DP * dp
    private val outerMin = PieZone.RADIUS_MIN_DP * dp
    private val slop = ViewConfiguration.get(context).scaledTouchSlop

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private var cfg: PieZone.Config = config()
    private var open = false
    private var side = PieZone.Side.RIGHT
    private var downX = 0f
    private var downY = 0f
    private var curX = 0f
    private var curY = 0f
    private var outer = outerMax
    private var cx = 0f
    private var cy = 0f
    private var tracking = false
    private var cmds: List<Command> = emptyList()
    private val loc = IntArray(2)

    init { setWillNotDraw(false) }

    /** 설정이 바뀌었거나 화면 상태(키보드 등)가 바뀌었을 때 다시 읽고 구간 표시·제외 영역을 갱신한다. */
    fun refresh() {
        cfg = config()
        if (!cfg.on) close()
        visibility = if (cfg.on) VISIBLE else GONE
        updateExclusion()
        invalidate()
    }

    private fun active() = cfg.on && !suppressed() && !imeVisible()

    private fun imeVisible() = ViewCompat.getRootWindowInsets(this)?.isVisible(WindowInsetsCompat.Type.ime()) == true

    /** 구간은 웹 영역이 아니라 창(화면) 크기 기준이다. */
    private fun winW() = rootView.width.toFloat()
    private fun winH() = rootView.height.toFloat()

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        updateExclusion()
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        if (changed) updateExclusion()
    }

    /** 켜진 구간에만 시스템 뒤로 제스처 제외 영역을 건다(가장자리당 최대 200dp). API 29+. */
    private fun updateExclusion() {
        if (android.os.Build.VERSION.SDK_INT < 29) return
        val list = ArrayList<android.graphics.Rect>(2)
        if (active() && width > 0) {
            getLocationInWindow(loc)
            val ww = winW().toInt(); val wh = winH().toInt()
            for (sd in PieZone.Side.entries) {
                val r = PieZone.exclusionRect(sd, ww, wh, cfg, dp) ?: continue
                // 창 좌표 -> 이 뷰 좌표, 뷰 밖은 자른다.
                val lr = android.graphics.Rect(r.l - loc[0], r.t - loc[1], r.r - loc[0], r.b - loc[1])
                if (lr.intersect(0, 0, width, height)) list.add(lr)
            }
        }
        systemGestureExclusionRects = list
        if (BuildConfig.DEBUG) {
            val parts = list.joinToString(" ") { "${if (it.left <= 0) "L" else "R"}=${(it.height() / dp).toInt()}dp" }
            Log.i(TAG, "exclusion n=${list.size} $parts")
        }
    }

    private fun openPie() {
        cmds = actions().mapNotNull { Command.fromId(it) }.take(8)
        if (cmds.isEmpty()) return
        // 반원이 웹 영역(이 뷰) 안에 들게 중심을 밀고, 모자라면 반지름을 줄인다.
        val g = PieZone.pieCenter(downY, 0f, height.toFloat(), outerMax, outerMin)
        cy = g.cy; outer = g.radius
        cx = if (side == PieZone.Side.LEFT) 0f else width.toFloat()
        open = true
        lastSlot = -1
        Haptics.open(this, haptics())
        parent?.requestDisallowInterceptTouchEvent(true)
        if (BuildConfig.DEBUG) Log.i(TAG, "open side=$side cy=${cy.toInt()} r=${(outer / dp).toInt()}dp n=${cmds.size}")
        invalidate()
    }

    /** 마지막으로 손가락이 있던 칸(칸이 바뀔 때만 틱). */
    private var lastSlot = -1

    private var downEv: MotionEvent? = null
    private var passing = false

    private fun passTap(up: MotionEvent) {
        val down = downEv ?: return
        downEv = null
        val root = rootView ?: return
        getLocationInWindow(loc)
        val u = MotionEvent.obtain(up).also { it.offsetLocation(loc[0].toFloat(), loc[1].toFloat()) }
        passing = true
        try {
            root.dispatchTouchEvent(down)
            root.dispatchTouchEvent(u)
        } finally {
            passing = false
            down.recycle(); u.recycle()
        }
    }

    private fun close() {
        open = false
        tracking = false
        invalidate()
    }

    private fun startDeg() = PieZone.startDeg(side)

    private fun slot(): Int =
        if (!open) -1 else GestureLogic.pieSlot(curX - cx, curY - cy, cmds.size, startDeg(), PieZone.SWEEP_DEG, inner, outer)

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (passing || !active()) return false
                getLocationInWindow(loc)
                val sd = PieZone.inZone(e.x + loc[0], e.y + loc[1], winW(), winH(), dp, cfg) ?: return false
                side = sd
                downX = e.x; downY = e.y; curX = e.x; curY = e.y
                tracking = true
                downEv?.recycle(); downEv = MotionEvent.obtain(e).also { it.offsetLocation(loc[0].toFloat(), loc[1].toFloat()) }
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (!tracking) return false
                curX = e.x; curY = e.y
                if (!open && PieZone.draggedInward(side, curX - downX, curY - downY, slop * 2f)) openPie()
                if (open) {
                    val s = slot()
                    if (s != lastSlot) {
                        if (s >= 0) Haptics.tick(this, haptics())
                        lastSlot = s
                    }
                    invalidate()
                }
            }
            MotionEvent.ACTION_UP -> {
                if (!tracking) return false
                val c = cmds.getOrNull(slot())
                val wasOpen = open
                close()
                if (c != null && sink.isEnabled(c)) {
                    Haptics.confirm(this, haptics())
                    sink.execute(c)
                }
                // 끌지 않고 뗀 탭은 아래(웹 페이지)로 넘긴다: 가장자리 구간 안의 링크·버튼도 눌리게.
                if (!wasOpen && kotlin.math.hypot(e.x - downX, e.y - downY) < slop) passTap(e)
            }
            MotionEvent.ACTION_CANCEL -> { if (tracking) close() }
        }
        return tracking
    }

    override fun onDraw(canvas: Canvas) {
        if (!cfg.on) return
        val surface = MaterialColors.getColor(this, com.google.android.material.R.attr.colorSurfaceVariant)
        val onSurface = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurface)
        val primary = MaterialColors.getColor(this, androidx.appcompat.R.attr.colorPrimary)
        paint.style = Paint.Style.FILL
        if (cfg.visible && !open && active()) drawStrips(canvas, primary)
        if (!open) return
        val ox = cx; val oy = cy
        val n = cmds.size
        val step = PieZone.SWEEP_DEG / n
        val sel = slot()
        val mid = (inner + outer) / 2
        for (i in 0 until n) {
            val a0 = startDeg() + i * step
            rect.set(ox - outer, oy - outer, ox + outer, oy + outer)
            paint.color = if (i == sel) primary else surface
            paint.alpha = if (i == sel) 235 else 220
            // 캔버스 각도는 시계방향이라 부호를 뒤집는다.
            canvas.drawArc(rect, -(a0 + step), step, true, paint)
            val ang = Math.toRadians((a0 + step / 2).toDouble())
            val ix = (ox + mid * cos(ang)).toFloat()
            val iy = (oy - mid * sin(ang)).toFloat()
            val res = CommandUi.icon(context, cmds[i])
            val d = if (res != 0) ContextCompat.getDrawable(context, res)?.mutate() else null
            if (d != null) {
                val half = (12 * dp).toInt()
                d.setBounds((ix - half).toInt(), (iy - half).toInt(), (ix + half).toInt(), (iy + half).toInt())
                d.setTint(onSurface)
                d.alpha = if (sink.isEnabled(cmds[i])) 255 else 90
                d.draw(canvas)
            }
        }
        paint.color = onSurface; paint.alpha = 70
        canvas.drawCircle(ox, oy, inner, paint)
    }

    /** 켜진 구간을 가장자리에 붙은 얇은 반투명 띠로 흐리게 보인다(폭 = 시작 폭과 4dp 중 작은 값). */
    private fun drawStrips(canvas: Canvas, color: Int) {
        getLocationInWindow(loc)
        val (s, e) = PieZone.normalize(cfg.start, cfg.end)
        val top = winH() * s / 100f - loc[1]
        val bottom = winH() * e / 100f - loc[1]
        val sw = minOf(PieZone.edgeDp(cfg.edgeDp).toFloat(), PieZone.STRIP_DP) * dp
        paint.color = color; paint.alpha = 70
        if (cfg.left) canvas.drawRect(0f, top, sw, bottom, paint)
        if (cfg.right) canvas.drawRect(width - sw, top, width.toFloat(), bottom, paint)
    }

    private companion object { const val TAG = "OrbitPie" }
}
