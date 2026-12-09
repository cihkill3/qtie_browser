package com.orbit.browser.ui

import android.app.Activity
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import com.orbit.browser.R
import com.orbit.browser.media.VideoSeek

/**
 * 영상 스와이프 탐색과 두 손가락 재생 속도의 표시(명세 5.14, 5.17). 전체화면 영상 위에도 보이게 창 맨 위 층에 둔다.
 * 탭 화면(MainActivity)과 웹앱 창(WebappActivity)이 같이 쓴다 (W20-6: 웹앱 창에서는 표시가 나오지 않았다).
 * 화면이 앞에 올 때 [attach], 사라질 때 [detach]로 [VideoSeek.ui]에 연결한다.
 */
class VideoSeekOverlay(private val activity: Activity) {

    private var label: TextView? = null
    private val hide = Runnable { label?.visibility = View.GONE }
    private val callback: (VideoSeek.Ui) -> Unit = { show(it) }

    /** 지금 보이는가, 보이는 글 (시험·진단용). */
    val visible: Boolean get() = label?.visibility == View.VISIBLE
    val text: String get() = label?.text?.toString().orEmpty()

    fun attach() { VideoSeek.ui = callback }

    fun detach() { if (VideoSeek.ui === callback) VideoSeek.ui = null }

    fun show(u: VideoSeek.Ui) {
        val root = activity.window.decorView as? FrameLayout ?: return
        label?.removeCallbacks(hide)
        if (!u.active) {
            if (u.linger) label?.postDelayed(hide, 700) else label?.visibility = View.GONE
            return
        }
        val l = label ?: TextView(activity).apply {
            val dp = resources.displayMetrics.density
            setTextColor(activity.getColor(R.color.video_seek_text))
            textSize = 20f
            gravity = Gravity.CENTER
            setPadding((20 * dp).toInt(), (12 * dp).toInt(), (20 * dp).toInt(), (12 * dp).toInt())
            background = GradientDrawable().apply {
                cornerRadius = 16 * dp
                setColor(activity.getColor(R.color.video_seek_scrim))   // 영상 위 표시: 테마와 무관하게 어두운 반투명
            }
            elevation = 24 * dp
            root.addView(this, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
            label = this
        }
        l.text = if (u.zoom > 0) activity.getString(R.string.video_zoom_label, VideoSeek.formatZoom(u.zoom))
            else if (u.rate > 0) VideoSeek.formatRate(u.rate)
            else VideoSeek.seekText(u, activity.getString(R.string.video_seek_cancel)) { a, b, c -> activity.getString(R.string.video_seek_label, a, b, c) }
        l.contentDescription = l.text
        l.bringToFront()
        l.visibility = View.VISIBLE
    }
}
