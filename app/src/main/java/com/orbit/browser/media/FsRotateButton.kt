package com.orbit.browser.media

import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import com.orbit.browser.R
import org.json.JSONObject

/**
 * 전체화면 영상 위의 회전 버튼 (명세 5.8, W33). 누르면 가로↔세로를 바꾸고, 그 전체화면 동안에는 사용자가 고른 방향이
 * 자동 판단보다 먼저다([VideoOrientation.userRotate]).
 *
 * 영상을 가리지 않게 평소에는 숨어 있다가, 전체화면에 들어갈 때와 화면을 건드릴 때 잠깐 보였다 사라진다(플레이어의 조작 단추처럼).
 * 숨어 있는 동안에는 터치를 받지 않는다. 탭 화면과 웹앱 창이 같이 쓴다.
 */
class FsRotateButton(private val activity: Activity, private val container: () -> FrameLayout) {
    private var button: ImageButton? = null
    private val hide = Runnable { fade() }

    /** 전체화면 화면(custom view)을 붙인 뒤에 부른다: 그 위에 버튼을 올리고 잠깐 보여 준다. */
    fun attach() {
        detach()
        val d = activity.resources.displayMetrics.density
        val b = ImageButton(activity).apply {
            setImageResource(R.drawable.ic_screen_rotation)
            scaleType = ImageView.ScaleType.FIT_CENTER
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0x99000000.toInt()) }
            setColorFilter(Color.WHITE)
            val p = (10 * d).toInt()
            setPadding(p, p, p, p)
            contentDescription = activity.getString(R.string.fs_rotate)
            alpha = 0f
            visibility = View.GONE
            setOnClickListener {
                VideoOrientation.userRotate(activity)
                poke()
            }
        }
        val size = (SIZE_DP * d).toInt()
        container().addView(b, FrameLayout.LayoutParams(size, size, Gravity.TOP or Gravity.START))
        button = b
        poke()
    }

    /** 화면을 건드렸다: 버튼을 보이고 [SHOW_MS] 뒤에 숨긴다. */
    fun poke() {
        val b = button ?: return
        place(b)
        b.removeCallbacks(hide)
        b.animate().cancel()
        b.visibility = View.VISIBLE
        b.animate().alpha(1f).setDuration(120).start()
        b.postDelayed(hide, SHOW_MS)
    }

    /** 왼쪽 위 모서리 근처(플레이어의 맨 윗줄 단추 아래). 화면이 파인 곳(카메라 구멍)은 피한다. */
    private fun place(b: View) {
        val d = activity.resources.displayMetrics.density
        val cut = b.rootWindowInsets?.displayCutout
        val lp = b.layoutParams as? FrameLayout.LayoutParams ?: return
        val top = (TOP_DP * d).toInt() + (cut?.safeInsetTop ?: 0)
        val start = (START_DP * d).toInt() + (cut?.safeInsetLeft ?: 0)
        if (lp.topMargin != top || lp.leftMargin != start) {
            lp.topMargin = top
            lp.leftMargin = start
            b.layoutParams = lp
        }
    }

    private fun fade() {
        val b = button ?: return
        b.animate().alpha(0f).setDuration(250).withEndAction { if (button === b) b.visibility = View.GONE }.start()
    }

    /** 전체화면에서 나올 때 부른다. */
    fun detach() {
        val b = button ?: return
        button = null
        b.removeCallbacks(hide)
        b.animate().cancel()
        (b.parent as? ViewGroup)?.removeView(b)
    }

    /** 시험용: 붙어 있는지, 보이는지, 화면에서의 가운데 좌표. */
    fun debug(): JSONObject {
        val b = button ?: return JSONObject().put("on", false)
        val xy = IntArray(2)
        b.getLocationOnScreen(xy)
        return JSONObject().put("on", true).put("vis", b.visibility == View.VISIBLE && b.alpha > 0.5f)
            .put("cx", xy[0] + b.width / 2).put("cy", xy[1] + b.height / 2)
    }

    companion object {
        const val SHOW_MS = 3000L
        private const val SIZE_DP = 44
        private const val TOP_DP = 64
        private const val START_DP = 12
    }
}
