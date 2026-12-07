package com.orbit.browser.ui.bottombar

import android.content.Context
import android.util.AttributeSet
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.appcompat.widget.TooltipCompat
import androidx.core.view.ViewCompat
import com.orbit.browser.R
import com.orbit.browser.browser.command.Command
import com.orbit.browser.browser.command.CommandSink
import com.orbit.browser.data.Prefs

/**
 * Bottom bar (spec 5.3, 5.6): main/sub rows, vertical swipe to switch rows,
 * horizontal scroll when a cell would be narrower than 48dp, disabled look, long press shows the name.
 */
class BottomBarView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null,
) : FrameLayout(context, attrs) {

    private val scroll: HorizontalScrollView
    private val rowView: LinearLayout
    private val density = resources.displayMetrics.density
    private val slop = ViewConfiguration.get(context).scaledTouchSlop

    private var sink: CommandSink? = null
    private var prefs: Prefs? = null
    private var main: List<Command> = Command.DEFAULT_MAIN_ROW
    private var sub: List<Command> = emptyList()
    private var showingSub = false
    private var loading = false
    private var sizeLevel = DEFAULT_LEVEL
    private val buttons = ArrayList<Pair<Command, ImageButton>>()

    /** Called after the row changed (false = main, true = sub). */
    var onRowChanged: ((Boolean) -> Unit)? = null

    init {
        LayoutInflater.from(context).inflate(R.layout.bottombar_view, this, true)
        scroll = findViewById(R.id.bottombar_scroll)
        rowView = findViewById(R.id.bottombar_row)
    }

    /** Starts on the main row (spec 5.6). */
    fun bind(sink: CommandSink, prefs: Prefs) {
        this.sink = sink
        this.prefs = prefs
        showingSub = false
        sink.addListener { updateStates() }
        reload()
    }

    /** Call when the row config or size level changed; applies without restart. */
    fun reload() {
        val p = prefs ?: return
        main = BottomBarModel.parse(p.bottomMainActions).ifEmpty { Command.DEFAULT_MAIN_ROW }
        sub = BottomBarModel.parse(p.bottomSubActions)
        sizeLevel = p.bottomSizeLevel.coerceIn(0, HEIGHT_DP.lastIndex)
        if (sub.isEmpty()) showingSub = false
        // 큰 터치 영역이면 줄 높이 최소 48dp (명세 5.3)
        val hDp = if (p.largeTouchTargets) maxOf(HEIGHT_DP[sizeLevel], MIN_CELL_DP) else HEIGHT_DP[sizeLevel]
        layoutParams?.let { it.height = dp(hDp); layoutParams = it }
        rebuild()
    }

    val hasSubRow: Boolean get() = sub.isNotEmpty()
    val isShowingSub: Boolean get() = showingSub

    /** Swaps the RELOAD cell to the stop icon while loading. */
    fun setLoading(value: Boolean) {
        if (loading == value) return
        loading = value
        updateStates()
    }

    fun toggleRow() {
        if (sub.isEmpty()) return
        showingSub = !showingSub
        rebuild()
        onRowChanged?.invoke(showingSub)
    }

    fun updateStates() {
        val s = sink ?: return
        val disabledText = context.getString(R.string.bar_state_disabled)
        for ((c, b) in buttons) {
            val on = s.isEnabled(c)
            val label = context.getString(CommandUi.label(c, loading))
            b.alpha = if (on) 1f else 0.38f
            b.setImageResource(CommandUi.icon(context, c, loading))
            b.contentDescription = label
            TooltipCompat.setTooltipText(b, label)
            ViewCompat.setStateDescription(b, if (on) null else disabledText)
        }
    }

    private fun rebuild() {
        rowView.removeAllViews()
        buttons.clear()
        val inflater = LayoutInflater.from(context)
        for (c in if (showingSub) sub else main) {
            val b = inflater.inflate(R.layout.bottombar_button, rowView, false) as ImageButton
            val pad = dp((HEIGHT_DP[sizeLevel] - ICON_DP[sizeLevel]) / 2)
            b.scaleType = ImageView.ScaleType.FIT_CENTER
            b.setPadding(0, pad, 0, pad)
            b.setOnClickListener { sink?.let { s -> if (s.isEnabled(c)) s.execute(c) } }
            rowView.addView(b)
            buttons.add(c to b)
        }
        applyCellWidths(width)
        updateStates()
        scroll.scrollTo(0, 0)
        contentDescription = context.getString(
            if (showingSub) R.string.bar_row_sub_desc else R.string.bar_row_main_desc
        )
    }

    /** Below 48dp per cell: fixed 48dp cells and horizontal scroll; otherwise equal split. */
    private fun applyCellWidths(totalWidth: Int) {
        val n = buttons.size
        if (n == 0 || totalWidth <= 0) return
        val min = dp(MIN_CELL_DP)
        val scrolling = totalWidth / n < min
        val wantW = if (scrolling) min else 0
        val wantWeight = if (scrolling) 0f else 1f
        for ((_, b) in buttons) {
            val lp = b.layoutParams as LinearLayout.LayoutParams
            if (lp.width == wantW && lp.weight == wantWeight) continue
            lp.width = wantW
            lp.weight = wantWeight
            b.layoutParams = lp
        }
    }

    /**
     * 칸 너비는 측정 전에 정한다. 예전에는 onSizeChanged에서 바꿨는데, 그때의 requestLayout은
     * 같은 배치 단계에서 지워져 다음 배치가 올 때까지 반영되지 않았다 (좁은 화면에서 8칸이
     * 48dp 미만인데도 가로 스크롤로 바뀌지 않음).
     */
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        applyCellWidths(MeasureSpec.getSize(widthMeasureSpec))
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    // Intercept vertical drags before the scroller/buttons so they switch rows.
    private var downX = 0f
    private var downY = 0f
    private var dragging = false

    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = e.x; downY = e.y; dragging = false }
            MotionEvent.ACTION_MOVE -> {
                val dy = e.y - downY
                if (sub.isNotEmpty() && Math.abs(dy) > slop && Math.abs(dy) > Math.abs(e.x - downX)) {
                    dragging = true
                    parent?.requestDisallowInterceptTouchEvent(true)
                    return true
                }
            }
        }
        return false
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_UP -> {
                if (dragging && Math.abs(e.y - downY) > dp(SWIPE_DP)) toggleRow()
                dragging = false
            }
            MotionEvent.ACTION_CANCEL -> dragging = false
        }
        return dragging || super.onTouchEvent(e)
    }

    private fun dp(v: Int) = (v * density + 0.5f).toInt()

    companion object {
        // Spec 5.3 bottom bar height / icon per level 0..3. INTEG may swap in CHROME's Sizes.
        val HEIGHT_DP = intArrayOf(48, 42, 36, 32)
        val ICON_DP = intArrayOf(32, 28, 26, 24)
        private const val DEFAULT_LEVEL = 2
        private const val MIN_CELL_DP = 48
        private const val SWIPE_DP = 24
    }
}
