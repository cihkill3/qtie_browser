package com.orbit.browser.browser

import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.webkit.WebView

/**
 * Otomatik araç çubuğu gizleme/gösterme için kaydırma olaylarını yakalayan
 * ve dokunulduğunda klavye odağını alan WebView.
 */
class OrbitWebView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : WebView(context, attrs, defStyleAttr) {

    var onScrollListener: ((dy: Int, scrollY: Int) -> Unit)? = null

    /** Tam ekran videoya girilmeden önceki gerçek kaydırma konumu. */
    var lastScrollY = 0
        private set

    /** 문서 맨 위에서 위로 더 당겨 overscroll이 난 시각 (당겨서 새로고침 판정, W4). */
    var topOverscrollAt = 0L
        private set

    override fun onOverScrolled(scrollX: Int, scrollY: Int, clampedX: Boolean, clampedY: Boolean) {
        super.onOverScrolled(scrollX, scrollY, clampedX, clampedY)
        if (clampedY && scrollY <= 0) topOverscrollAt = android.os.SystemClock.uptimeMillis()
    }

    /** 마지막 사용자 터치·키 입력 시각(uptime). 새 창 허용 판정에 쓴다 (W20-1). */
    var lastUserInputAt = 0L
        private set

    /** 새 창을 이미 하나 연 입력의 시각. 같은 입력으로 두 번째 창은 열지 않는다. */
    var popupInputUsed = -1L

    /** 사용자가 페이지를 눌렀다(끌지 않고 뗌) 또는 키를 눌렀다. 소리 있는 재생 허용 판정에 쓴다 (W20-7). */
    var onUserTap: (() -> Unit)? = null
    private var downX = 0f
    private var downY = 0f
    private var tapMoved = false
    private val tapSlop = android.view.ViewConfiguration.get(context).scaledTouchSlop

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        val a = ev.actionMasked
        if (a == MotionEvent.ACTION_DOWN || a == MotionEvent.ACTION_UP) lastUserInputAt = android.os.SystemClock.uptimeMillis()
        when (a) {
            MotionEvent.ACTION_DOWN -> { downX = ev.x; downY = ev.y; tapMoved = false }
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> tapMoved = true
            MotionEvent.ACTION_MOVE -> if (Math.abs(ev.x - downX) > tapSlop || Math.abs(ev.y - downY) > tapSlop) tapMoved = true
            MotionEvent.ACTION_UP -> if (!tapMoved) onUserTap?.invoke()
        }
        return super.dispatchTouchEvent(ev)
    }

    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        lastUserInputAt = android.os.SystemClock.uptimeMillis()
        if (event.action == android.view.KeyEvent.ACTION_UP && !event.isSystem) onUserTap?.invoke()
        return super.dispatchKeyEvent(event)
    }

    init {
        isFocusable = true
        isFocusableInTouchMode = true
    }

    override fun onScrollChanged(l: Int, t: Int, oldl: Int, oldt: Int) {
        super.onScrollChanged(l, t, oldl, oldt)
        lastScrollY = t
        onScrollListener?.invoke(t - oldt, t)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_DOWN) {
            if (!hasFocus()) {
                requestFocus()
            }
        }
        return super.onTouchEvent(event)
    }
}
