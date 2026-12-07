package com.orbit.browser.util

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import com.orbit.browser.media.MediaPlaybackTracker
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 앱 전체가 화면에서 가려졌는지 본다(보이는 화면 수). Play판에는 백그라운드 재생이 없다 (명세 5.8, D-24, W28):
 * 앱이 가려지면(홈으로 나감, 화면 끔, 다른 앱) 재생 중인 소리를 멈추고, 듣는 쪽([addOnHidden])이 페이지를 쉬게 한다.
 *
 * `WebView.onPause`와 `pauseTimers`만으로는 `<audio>`가 멈추지 않는다(에뮬레이터 실측). 재생 유지 서비스 없이 소리만
 * 남으면 사용자가 멈출 방법이 없으므로 직접 멈춘다. 앱 안의 다른 화면(설정, 다운로드 목록)에 가려진 것은 해당하지 않는다.
 */
object AppVisibility : Application.ActivityLifecycleCallbacks {

    private var started = 0
    private val main = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArrayList<Runnable>()

    /** 앱의 화면이 하나라도 보이는가. */
    val visible: Boolean get() = started > 0

    fun install(app: Application) {
        app.registerActivityLifecycleCallbacks(this)
    }

    /** 앱 전체가 가려지고 소리를 멈춘 뒤 주 스레드에서 불린다. */
    fun addOnHidden(l: Runnable) { listeners.addIfAbsent(l) }

    fun removeOnHidden(l: Runnable) { listeners.remove(l) }

    /** 전체화면 진입·종료, 화면 다시 만들기처럼 잠깐 가려졌다 돌아오는 경우를 거른 뒤에도 가려져 있다. */
    private val hiddenCheck = Runnable {
        if (started > 0) return@Runnable
        MediaPlaybackTracker.pauseAll()
        // 멈춤 메시지가 페이지에서 처리될 틈을 준 뒤 페이지를 쉬게 한다
        main.postDelayed(notifyHidden, SETTLE_MS)
    }

    private val notifyHidden = Runnable {
        if (started > 0) return@Runnable
        for (l in listeners) l.run()
    }

    override fun onActivityStarted(activity: Activity) {
        started++
        main.removeCallbacks(hiddenCheck)
        main.removeCallbacks(notifyHidden)
    }

    override fun onActivityStopped(activity: Activity) {
        if (started > 0) started--
        if (started == 0) {
            main.removeCallbacks(hiddenCheck)
            main.postDelayed(hiddenCheck, HIDE_DELAY_MS)
        }
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
    override fun onActivityResumed(activity: Activity) {}
    override fun onActivityPaused(activity: Activity) {}
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
    override fun onActivityDestroyed(activity: Activity) {}

    /** 가려진 뒤 소리를 멈추기까지. 전체화면 진입·종료의 짧은 onStop → onStart보다 길게. */
    private const val HIDE_DELAY_MS = 800L
    private const val SETTLE_MS = 300L
}
