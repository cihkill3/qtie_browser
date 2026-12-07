package com.orbit.browser.ui.gesture

import android.annotation.SuppressLint
import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import com.orbit.browser.browser.command.Command
import com.orbit.browser.browser.command.CommandSink

/**
 * 붙인 뷰를 가로로 밀어 탭 전환 (왼쪽으로 밀기=다음, 오른쪽=이전).
 *
 * 붙이는 뷰가 [SwipeLayout]이면 가로 밀기가 시작될 때만 자식 이벤트를 가로채므로 클릭이 깨지지 않는다.
 * 일반 뷰이면 OnTouchListener로 건다(자식이 소비한 이벤트는 못 본다). 가능하면 [SwipeLayout]으로 감싸 쓴다.
 */
class SwipeTabs(private val sink: CommandSink, private val enabled: () -> Boolean) {

    private var downX = 0f
    private var downY = 0f
    private var tracking = false

    @SuppressLint("ClickableViewAccessibility")
    fun attach(v: View) {
        if (v is SwipeLayout) { v.swipe = this; return }
        val slop = ViewConfiguration.get(v.context).scaledTouchSlop.toFloat()
        v.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> onDown(e)
                MotionEvent.ACTION_UP -> return@setOnTouchListener onUp(e, slop)
                MotionEvent.ACTION_CANCEL -> tracking = false
            }
            false
        }
    }

    internal fun onDown(e: MotionEvent) { downX = e.rawX; downY = e.rawY; tracking = enabled() }

    internal fun isHorizontal(e: MotionEvent, slop: Float): Boolean =
        tracking && GestureLogic.classifySwipe(e.rawX - downX, e.rawY - downY, slop) != GestureLogic.Swipe.NONE

    /** 손을 뗄 때 판정해 실행. 실행했으면 true. */
    internal fun onUp(e: MotionEvent, slop: Float): Boolean {
        if (!tracking) return false
        tracking = false
        val cmd = when (GestureLogic.classifySwipe(e.rawX - downX, e.rawY - downY, slop)) {
            GestureLogic.Swipe.NEXT -> Command.NEXT_TAB
            GestureLogic.Swipe.PREVIOUS -> Command.PREVIOUS_TAB
            GestureLogic.Swipe.NONE -> return false
        }
        return sink.isEnabled(cmd) && sink.execute(cmd)
    }

    internal fun cancel() { tracking = false }
}

/** 가로 밀기만 가로채는 FrameLayout. 주소창 줄·하단바를 이것으로 감싼다. */
class SwipeLayout @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null,
) : FrameLayout(context, attrs) {

    var swipe: SwipeTabs? = null
    private val slop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private var intercepting = false

    /** 이번 터치를 안쪽 가로 스크롤(칸이 많은 하단바)에 양보했는지. DOWN에서 푼다. */
    private var yielded = false
    private var downLocalX = 0f
    private var downLocalY = 0f

    /**
     * 가로 밀기를 가로챌지. 손가락 아래에 그 방향으로 더 스크롤할 수 있는 가로 스크롤 뷰가 있으면
     * 탭 전환보다 스크롤이 먼저다 (가려진 하단바 버튼에 닿을 수 없던 문제). 한 번 양보하면 손을 뗄 때까지 유지.
     */
    private fun shouldIntercept(s: SwipeTabs, e: MotionEvent): Boolean {
        if (yielded || !s.isHorizontal(e, slop)) return false
        if (scrollableUnder(this, e.x - downLocalX, downLocalX, downLocalY)) {
            yielded = true
            s.cancel()
            return false
        }
        return true
    }

    private fun scrollableUnder(v: View, dx: Float, x: Float, y: Float): Boolean {
        if (v is android.view.ViewGroup) {
            for (i in v.childCount - 1 downTo 0) {
                val c = v.getChildAt(i)
                if (c.visibility != VISIBLE) continue
                val cx = x + v.scrollX - c.left
                val cy = y + v.scrollY - c.top
                if (cx < 0 || cy < 0 || cx >= c.width || cy >= c.height) continue
                if (scrollableUnder(c, dx, cx, cy)) return true
            }
        }
        val scroller = v is android.widget.HorizontalScrollView || v is androidx.recyclerview.widget.RecyclerView
        // 손가락이 오른쪽으로 가면(dx > 0) 내용은 왼쪽 끝 쪽으로 스크롤된다.
        return scroller && v.canScrollHorizontally(if (dx > 0) -1 else 1)
    }

    /**
     * 자식(주소 입력칸 등)이 requestDisallowInterceptTouchEvent로 가로채기를 막아도 가로 밀기를 잡도록
     * dispatch 단계에서 먼저 본다 (W4-INTEG: 주소창 줄에서 스와이프가 안 되던 문제).
     */
    override fun dispatchTouchEvent(e: MotionEvent): Boolean {
        val s = swipe ?: return super.dispatchTouchEvent(e)
        if (intercepting) return onTouchEvent(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { s.onDown(e); intercepting = false; yielded = false; downLocalX = e.x; downLocalY = e.y }
            MotionEvent.ACTION_MOVE -> if (shouldIntercept(s, e)) {
                intercepting = true
                parent?.requestDisallowInterceptTouchEvent(true)
                // 자식에게는 취소를 보내 눌림·선택을 거둔다
                val cancel = MotionEvent.obtain(e).apply { action = MotionEvent.ACTION_CANCEL }
                sendingCancel = true
                try { super.dispatchTouchEvent(cancel) } finally { sendingCancel = false }
                cancel.recycle()
                return true
            }
            MotionEvent.ACTION_CANCEL -> s.cancel()
        }
        return super.dispatchTouchEvent(e)
    }

    /** 자식에게 보내는 취소가 우리 추적까지 끊지 않게. */
    private var sendingCancel = false

    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        if (sendingCancel) return false
        val s = swipe ?: return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { s.onDown(e); intercepting = false; yielded = false; downLocalX = e.x; downLocalY = e.y }
            MotionEvent.ACTION_MOVE -> if (shouldIntercept(s, e)) {
                intercepting = true
                parent?.requestDisallowInterceptTouchEvent(true)
                return true
            }
            MotionEvent.ACTION_CANCEL -> s.cancel()
        }
        return false
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (sendingCancel) return true
        val s = swipe ?: return super.onTouchEvent(e)
        if (!intercepting) return super.onTouchEvent(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_UP -> { intercepting = false; s.onUp(e, slop) }
            MotionEvent.ACTION_CANCEL -> { intercepting = false; s.cancel() }
        }
        return true
    }
}
