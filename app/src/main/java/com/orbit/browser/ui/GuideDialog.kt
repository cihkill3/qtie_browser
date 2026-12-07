package com.orbit.browser.ui

import android.app.Activity
import androidx.appcompat.app.AlertDialog
import com.orbit.browser.R

/**
 * 사용법 안내 (W26). 새 설치의 첫 실행 때 한 번 뜨고, 설정 > 정보 > 사용법 안내로 다시 볼 수 있다.
 * 그리기 제스처와 파이 메뉴가 배포판에서 기본으로 켜져 있어, 무엇이 있고 어떻게 끄는지 알린다.
 * 네 쪽짜리 글이고 어느 쪽에서든 건너뛸 수 있다.
 */
object GuideDialog {
    private val PAGES = intArrayOf(R.string.guide_1, R.string.guide_2, R.string.guide_3, R.string.guide_4)

    /** 지금 떠 있는가 (시험용). */
    @Volatile
    var showing = false
        private set

    fun show(activity: Activity) {
        if (activity.isFinishing || showing) return
        var page = 0
        val d = AlertDialog.Builder(activity)
            .setTitle(activity.getString(R.string.guide_title_step, 1, PAGES.size))
            .setMessage(PAGES[0])
            .setNegativeButton(R.string.guide_skip, null)
            // 누를 때마다 닫히지 않게 아래에서 다시 건다
            .setPositiveButton(R.string.guide_next, null)
            .setOnDismissListener { showing = false }
            .create()
        d.setOnShowListener {
            val next = d.getButton(AlertDialog.BUTTON_POSITIVE)
            next.setOnClickListener {
                if (page >= PAGES.size - 1) { d.dismiss(); return@setOnClickListener }
                page++
                d.setTitle(activity.getString(R.string.guide_title_step, page + 1, PAGES.size))
                d.setMessage(activity.getString(PAGES[page]))
                if (page == PAGES.size - 1) {
                    next.setText(R.string.guide_done)
                    d.getButton(AlertDialog.BUTTON_NEGATIVE).visibility = android.view.View.GONE
                }
            }
        }
        showing = true
        try { d.show() } catch (_: Throwable) { showing = false }
    }
}
