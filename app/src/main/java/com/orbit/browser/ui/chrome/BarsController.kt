package com.orbit.browser.ui.chrome

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.DecelerateInterpolator
import com.orbit.browser.data.Prefs

/**
 * 상단바·하단바를 손가락을 따라 translationY로 옮긴다 (명세 5.4). 레이아웃은 다시 계산하지 않는다.
 * content도 상단 이동량만큼 같이 올려 빈틈이 생기지 않게 한다. 모두 메인 스레드.
 */
class BarsController(
    private val top: View,
    private val bottom: View,
    private val content: View,
    private val prefs: Prefs,
) : ChromeHooks {

    private val density get() = top.resources.displayMetrics.density
    private val slop = ViewConfiguration.get(top.context).scaledTouchSlop.toFloat()

    private var topOff = 0f
    private var botOff = 0f
    private var suspended = false
    private var ime = false

    private var dragOk = false
    private var tracking = false
    private var touching = false

    /** 마지막으로 손을 뗀 시각. 그 뒤 관성 스크롤로 맨 위에 닿은 것까지만 사용자 동작으로 본다 (W8). */
    private var lastTouchUpAt = 0L
    /** 마지막 터치가 실제로 페이지를 스크롤했는가 (링크 누르기 같은 탭은 아니다). */
    private var lastGestureScrolled = false
    /** 마지막 터치의 손가락 방향(-1 아래로 = 맨 위 쪽으로, 1 위로, 0 모름). 맨 위 도달 표시는 아래로 끈 동작에만 (W16). */
    private var lastGestureDir = 0
    /** 이번 터치의 순 세로 이동(양수 = 손가락 아래로). */
    private var gestureDy = 0f
    private var webScrolled = false
    private var downX = 0f
    private var downY = 0f
    private var lastY = 0f
    private var dir = BarMath.Dir(0f, 0)
    private var settle: ValueAnimator? = null

    private var contentH = 0
    private var viewH = 0

    /** 이번 터치를 시작할 때 문서가 더 위로 스크롤될 수 없었는가 / 문서가 스크롤되는가 (W13). */
    private var atTop = false
    private var docScrollable = true

    /** 이번 터치를 시작할 때 문서에 스크롤할 것이 없었다(없거나 숨길 양 이하): 스크롤 없이도 바가 손가락을 따라간다 (W25-3). */
    private var free = false

    private fun topMax() = if (prefs.topAutoHide) top.height.toFloat() else 0f
    private fun botMax() = if (!prefs.bottomBarFixed) bottom.height.toFloat() else 0f

    override fun onWebTouch(e: MotionEvent) {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                touching = true
                cancelSettle() // 진행 중인 움직임을 멈추고 그 위치에서 이어 간다
                tracking = false
                webScrolled = false
                dir = BarMath.Dir(0f, 0)
                downX = e.x; downY = e.y; lastY = e.y
                gestureDy = 0f
                dragOk = !suspended && !ime
                atTop = canScrollUp?.invoke() == false
                docScrollable = canScrollDoc?.invoke() != false
                val room = scrollRoom?.invoke()
                free = blockFree?.invoke() != true &&
                    (!docScrollable || (room != null && room <= (topMax() + botMax()).toInt()))
            }
            MotionEvent.ACTION_POINTER_DOWN -> { dragOk = false; tracking = false }
            MotionEvent.ACTION_MOVE -> {
                gestureDy = e.y - downY
                if (!dragOk) return
                if (!tracking) {
                    val dx = e.x - downX
                    val dy = e.y - downY
                    if (!BarMath.shouldStartTracking(dx, dy, slop, webScrolled, pullDownAtTop = atTop, free = free)) {
                        // 가로로 밀면 이번 터치는 포기
                        if (Math.abs(dx) > Math.abs(dy) + slop) dragOk = false
                        return
                    }
                    tracking = true
                    lastY = e.y
                    return
                }
                val d = lastY - e.y // 양수: 손가락이 위로 = 숨김
                lastY = e.y
                if (d != 0f) drag(d)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                touching = false
                lastTouchUpAt = android.os.SystemClock.uptimeMillis()
                lastGestureScrolled = webScrolled
                lastGestureDir = gestureSign()
                val was = tracking
                tracking = false
                dragOk = false
                if (was) {
                    log?.invoke("release dir=" + dir.dir + " acc=" + dir.acc + " top=" + topOff)
                    settleTo(
                        BarMath.settleTarget(dir.dir, topOff, topMax()),
                        BarMath.settleTarget(dir.dir, botOff, botMax()),
                    )
                }
            }
        }
    }

    override fun onWebScroll(dy: Int, scrollY: Int, contentHeight: Int, viewHeight: Int) {
        contentH = contentHeight
        viewH = viewHeight
        if (touching && dy != 0) webScrolled = true
        // 같은 페이지에서 사용자가 맨 위로 올렸을 때만 보인다(명세 5.4). 새 페이지가 열리며 스크롤이 0이 되거나
        // 페이지 스크립트가 맨 위로 올린 것(YouTube 재생목록 이동 등)은 사용자 동작이 아니므로 상태를 그대로 둔다 (W8).
        // W16: 손가락을 아래로(맨 위 쪽으로) 끈 동작과 그 관성만. 위로 민 동작의 되돌아옴·레이아웃 변화는 제외.
        val byUser = (touching && webScrolled && gestureSign() < 0) ||
            (lastGestureScrolled && lastGestureDir < 0 &&
                android.os.SystemClock.uptimeMillis() - lastTouchUpAt < FLING_WINDOW_MS)
        if (scrollY <= 0 && byUser && (topOff > 0f || botOff > 0f)) show("scroll-top-by-user", true)
    }

    /** 이번(또는 방금 끝난) 터치의 손가락 방향: 정해진 바 방향이 있으면 그것(숨김=위로=1), 없으면 순 이동. */
    private fun gestureSign(): Int = when {
        dir.dir != 0 -> dir.dir
        gestureDy > slop -> -1
        gestureDy < -slop -> 1
        else -> 0
    }

    private fun drag(d: Float) {
        if (suspended || ime) return
        // 짧은 페이지·스크롤 없는 문서(안쪽 스크롤 상자 SPA 포함)도 위로 밀면 숨기고 아래로 밀면 보인다 (W25-3).
        // 예전에는 이런 문서에서 숨기지 않았다(W13).
        reason = if (free) "drag-free" else "drag"
        dir = BarMath.accumulateDir(dir, d, BarMath.DIRECTION_DP * density, BarMath.REVERSE_DP * density)
        topOff = BarMath.clampOffset(topOff, d, topMax())
        botOff = BarMath.clampOffset(botOff, d, botMax())
        apply()
    }

    /** 문서가 더 위로 스크롤될 수 있는가 / 세로로 스크롤되는 문서인가 (MainActivity가 넣음, W13). */
    var canScrollUp: (() -> Boolean)? = null
    var canScrollDoc: (() -> Boolean)? = null

    /** 문서가 세로로 스크롤될 수 있는 길이(px). 모르면 null (MainActivity가 넣음, W25-3). */
    var scrollRoom: (() -> Int)? = null

    /** true면 스크롤 없는 문서에서의 따라가기를 하지 않는다(글자 선택 손잡이를 끄는 중 등). */
    var blockFree: (() -> Boolean)? = null

    /** 진단 로그 (debug·webDebug 빌드만 MainActivity가 넣음, W13). 바가 보임↔숨김으로 바뀔 때 원인과 함께. */
    var log: ((String) -> Unit)? = null
    private var reason = "init"
    private var wasHidden = false

    /** 바가 일부라도 숨어 있는가. */
    val hidden: Boolean get() = topOff > 0f || botOff > 0f

    /** 바 위치가 바뀔 때마다 (진행 막대 위치 맞추기, W9). */
    var onMoved: (() -> Unit)? = null

    private fun apply() {
        top.translationY = -topOff
        content.translationY = -topOff
        bottom.translationY = if (ime) bottom.height.toFloat() else botOff
        val h = hidden
        if (h != wasHidden) { wasHidden = h; log?.invoke((if (h) "hidden" else "shown") + " by " + reason + " top=" + topOff + " bot=" + botOff) }
        onMoved?.invoke()
    }

    private fun settleTo(toTop: Float, toBot: Float) {
        cancelSettle()
        val fromTop = topOff
        val fromBot = botOff
        if (Math.abs(toTop - fromTop) < 0.5f && Math.abs(toBot - fromBot) < 0.5f) {
            topOff = toTop; botOff = toBot; apply()
            return
        }
        val a = ValueAnimator.ofFloat(0f, 1f)
        a.duration = SETTLE_MS // 시스템 애니메이션 배율은 ValueAnimator가 적용한다
        a.interpolator = DecelerateInterpolator()
        a.addUpdateListener {
            val f = it.animatedValue as Float
            topOff = fromTop + (toTop - fromTop) * f
            botOff = fromBot + (toBot - fromBot) * f
            apply()
        }
        a.addListener(object : AnimatorListenerAdapter() {
            private var cancelled = false
            override fun onAnimationCancel(animation: Animator) { cancelled = true }
            override fun onAnimationEnd(animation: Animator) {
                if (settle === animation) settle = null
                if (!cancelled) { topOff = toTop; botOff = toBot; apply() }
            }
        })
        settle = a
        a.start()
    }

    private fun cancelSettle() {
        val a = settle
        settle = null
        a?.cancel()
    }

    override fun onImeVisible(visible: Boolean, imeHeight: Int) {
        ime = visible
        cancelSettle()
        tracking = false
        dragOk = false
        if (visible) { reason = "ime"; topOff = 0f; botOff = 0f } // 상단은 보이고 하단은 숨김
        apply()
    }

    /** 페이지가 바뀌었다: 이전 관성 스크롤은 더 이상 사용자 동작이 아니다 (W8). */
    fun onNavigation() {
        lastGestureScrolled = false
        lastGestureDir = 0
    }

    /** 바(주소창·하단바) 안을 눌렀다: 그 전 웹 관성 스크롤은 이후 일과 무관 (W13). */
    fun onChromeTouch() {
        lastGestureScrolled = false
        lastGestureDir = 0
    }

    /** [showBars]와 같고 진단 로그에 원인을 남긴다 (W13). */
    fun show(why: String, animate: Boolean) {
        if (tracking) return
        reason = why
        showBars(animate)
    }

    override fun setSuspended(suspended: Boolean) {
        this.suspended = suspended
        if (suspended) {
            cancelSettle()
            tracking = false
            dragOk = false
        }
    }

    override fun showBars(animate: Boolean) {
        if (tracking) return
        if (animate) {
            settleTo(0f, 0f)
        } else {
            cancelSettle(); topOff = 0f; botOff = 0f; apply()
        }
    }

    companion object {
        const val SETTLE_MS = 150L

        /** 손을 뗀 뒤 이 시간 안의 스크롤은 관성 스크롤로 본다. */
        const val FLING_WINDOW_MS = 2000L
    }
}
