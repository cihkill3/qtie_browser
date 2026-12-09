package com.orbit.browser.ui

import android.app.Activity
import android.graphics.Typeface
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import com.orbit.browser.R
import com.orbit.browser.data.BrowsingData
import com.orbit.browser.data.BrowsingData.Item

/**
 * 인터넷 사용 기록 삭제 창 (명세 8.4, W34). 지울 항목을 체크하고(항목마다 무엇이 지워지는지 한 줄) 확인을 눌러야 지운다.
 * 같은 창을 "종료 시 데이터 삭제"의 항목 고르기에도 쓴다([pickOnly]: 기간 없이 고르기만).
 */
object ClearDataDialog {

    /** 항목 → (이름, 설명) 문자열. 화면에 나오는 순서다. */
    private val ROWS = listOf(
        Triple(Item.HISTORY, R.string.clr_history, R.string.clr_history_sum),
        Triple(Item.COOKIES, R.string.clr_cookies, R.string.clr_cookies_sum),
        Triple(Item.CACHE, R.string.clr_cache, R.string.clr_cache_sum),
        Triple(Item.DOWNLOADS, R.string.clr_downloads, R.string.clr_downloads_sum),
        Triple(Item.TABS, R.string.clr_tabs, R.string.clr_tabs_sum),
        Triple(Item.SITE, R.string.clr_site, R.string.clr_site_sum),
    )

    /** 기간 선택: 지난 1시간 / 24시간 / 7일 / 전체. 값은 지금부터 거슬러 올라갈 ms(0 = 전체). */
    private val RANGES = listOf(
        R.string.clr_range_hour to 3_600_000L,
        R.string.clr_range_day to 86_400_000L,
        R.string.clr_range_week to 7 * 86_400_000L,
        R.string.clr_range_all to 0L,
    )

    fun names(activity: Activity, items: Set<Item>): String =
        ROWS.filter { it.first in items }.joinToString(", ") { activity.getString(it.second) }

    /**
     * [checked]가 처음 체크된다. [pickOnly]면 기간 줄 없이 고르기만 하고 [onOk]에 고른 것을 넘긴다(지우지 않는다).
     * 아니면 확인을 누를 때 지우고 [onOk]를 부른다.
     */
    fun show(activity: Activity, checked: Set<Item>, pickOnly: Boolean, onCancel: () -> Unit = {}, onOk: (Set<Item>) -> Unit) {
        val d = activity.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
        }
        var spinner: Spinner? = null
        if (!pickOnly) {
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
            }
            row.addView(TextView(activity).apply {
                setText(R.string.clr_range)
                textSize = 15f
                setPadding(dp(4), 0, dp(12), 0)
            })
            spinner = Spinner(activity).apply {
                adapter = ArrayAdapter(activity, android.R.layout.simple_spinner_dropdown_item, RANGES.map { activity.getString(it.first) })
                setSelection(RANGES.size - 1)
                contentDescription = activity.getString(R.string.clr_range)
            }
            row.addView(spinner, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            box.addView(row)
            box.addView(TextView(activity).apply {
                setText(R.string.clr_range_note)
                textSize = 12f
                alpha = 0.7f
                setPadding(dp(4), dp(2), 0, dp(6))
            })
        }
        val boxes = LinkedHashMap<Item, CheckBox>()
        for ((item, title, sum) in ROWS) {
            val cb = CheckBox(activity).apply {
                text = activity.getString(title)
                textSize = 15f
                setTypeface(typeface, Typeface.NORMAL)
                isChecked = item in checked
            }
            boxes[item] = cb
            box.addView(cb)
            box.addView(TextView(activity).apply {
                setText(sum)
                textSize = 12f
                alpha = 0.7f
                // 체크 상자의 글자와 같은 자리에서 시작한다
                setPadding(dp(32), 0, 0, dp(6))
                setOnClickListener { cb.toggle() }
            })
        }
        val dialog = AlertDialog.Builder(activity)
            .setTitle(if (pickOnly) R.string.clr_exit_title else R.string.pref_clear_now)
            .setView(ScrollView(activity).apply { addView(box) })
            .setPositiveButton(if (pickOnly) R.string.save else R.string.clr_delete, null)
            .setNegativeButton(R.string.cancel) { _, _ -> onCancel() }
            .setOnCancelListener { onCancel() }
            .create()
        dialog.setOnShowListener {
            val ok = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            fun picked() = boxes.filterValues { it.isChecked }.keys.toSet()
            fun sync() { ok.isEnabled = picked().isNotEmpty() }
            boxes.values.forEach { it.setOnCheckedChangeListener { _, _ -> sync() } }
            sync()
            ok.setOnClickListener {
                val items = picked()
                if (items.isEmpty()) return@setOnClickListener
                if (!pickOnly) {
                    val back = RANGES[spinner?.selectedItemPosition ?: RANGES.size - 1].second
                    BrowsingData.clear(activity, items, if (back > 0) System.currentTimeMillis() - back else 0L)
                }
                dialog.dismiss()
                onOk(items)
            }
        }
        dialog.show()
    }
}
