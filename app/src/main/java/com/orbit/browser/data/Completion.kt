package com.orbit.browser.data

/**
 * 끝남 알림을 모으는 작은 도구 (W35). 한 스레드(메인)에서만 쓴다.
 * 쿠키 지우기처럼 "끝났다"는 알림이 따로 오는 일에서, 알림과 시간 제한이 겹쳐도 다음 일이 한 번만 돌게 한다.
 */
internal class Once(private val done: () -> Unit) {
    var fired = false
        private set

    fun fire() {
        if (fired) return
        fired = true
        done()
    }
}

/** [n]번 [tick]이 불리면 [done]을 한 번 부른다. [n]이 0 이하면 만들 때 바로 부른다. 더 불려도 다시 부르지 않는다. */
internal class Countdown(n: Int, done: () -> Unit) {
    private var left = n
    private val once = Once(done)

    init { if (left <= 0) once.fire() }

    fun tick() {
        if (once.fired) return
        left--
        if (left <= 0) once.fire()
    }
}
