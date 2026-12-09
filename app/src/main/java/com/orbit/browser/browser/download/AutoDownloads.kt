package com.orbit.browser.browser.download

/**
 * 사용자가 누르지 않았는데 페이지가 일으킨 다운로드를 가려낸다 (W32, 명세 5.10).
 *
 * 사례: 첫 화면의 공지 안에 <iframe src="…pdf 미리보기">가 들어 있으면 WebView는 PDF를 그리지 못해 다운로드로 넘기고,
 * 페이지를 열자마자 "받을까요?" 창이 떴다. 이런 것은 묻지 않고 막아 두고, 화면의 알림 줄에서 열거나 받게 한다.
 *
 * 판정 근거는 프레임의 문서 요청이다. 프레임이 문서를 요청할 때 (1) 요청에 사용자 동작이 없고 (2) 지금 문서에서 방금 누른 적도
 * 없으면 "자동"으로 적어 둔다. 다운로드가 시작되면 그 주소가 자동으로 적힌 것인지 본다. 사용자가 눌러 시작한 것(링크, 버튼이
 * 만든 숨은 iframe, 폼 제출)은 전과 같이 확인 창으로 간다.
 *
 * 탭마다 하나. 요청 가로채기 스레드와 메인 스레드가 같이 쓴다. Android 클래스에 의존하지 않는다.
 */
class AutoDownloads {

    /** 막아 둔 파일 하나. */
    class Blocked(
        val url: String,
        val name: String,
        val mime: String?,
        val size: Long,
        val contentDisposition: String?,
        val userAgent: String?,
    ) {
        val isPdf: Boolean
            get() = mime?.substringBefore(';')?.trim().equals("application/pdf", ignoreCase = true) || name.endsWith(".pdf", ignoreCase = true)
    }

    private class Frame(val at: Long, val auto: Boolean)

    private val frames = LinkedHashMap<String, Frame>()
    private val blockedList = ArrayList<Blocked>()
    private var lastTapAt = 0L
    private var mainPendingAt = 0L
    private var mainPendingUrl = ""

    /** 알림 줄을 사용자가 닫았다(새로 막힌 것이 생기면 다시 보인다). */
    @Volatile var dismissed = false

    private fun key(url: String) = url.substringBefore('#')

    private fun tapped(now: Long) = lastTapAt != 0L && now - lastTapAt in 0 until TAP_MS

    /** 사용자가 화면을 눌렀다(끌기는 아님). */
    @Synchronized fun onUserTap(now: Long) { lastTapAt = now }

    /** 방금(이 문서에서) 눌렀는가: 자리 표시를 누른 것이 사용자인지 확인할 때 쓴다. */
    @Synchronized fun tappedWithin(now: Long, ms: Long): Boolean = lastTapAt != 0L && now - lastTapAt in 0 until ms

    /** 새 문서가 열렸다: 이전 문서의 기록과 막아 둔 파일을 버린다. */
    @Synchronized fun onDocument() {
        frames.clear()
        blockedList.clear()
        lastTapAt = 0L
        mainPendingAt = 0L
        mainPendingUrl = ""
        dismissed = false
    }

    /** 메인 프레임의 문서 요청(이동). 문서가 열리기 전에 다운로드로 끝날 수 있다. */
    @Synchronized fun onMainRequest(url: String, now: Long) {
        mainPendingAt = now
        mainPendingUrl = key(url)
    }

    /** 프레임(iframe)의 문서 요청. [gesture]는 요청에 사용자 동작이 붙어 있는지. */
    @Synchronized fun onFrameRequest(url: String, gesture: Boolean, now: Long) {
        val k = key(url)
        frames.remove(k)
        frames[k] = Frame(now, !gesture && !tapped(now))
        while (frames.size > MAX_FRAMES) frames.remove(frames.keys.first())
    }

    /**
     * [url]에서 시작된 다운로드가 사용자 동작 없이 일어난 것인가.
     * 적어 둔 프레임 요청이면 그때의 판정을 따른다. 처음 보는 주소(프레임 요청이 리다이렉트된 끝 등)는, 방금 누른 적이 없고
     * 메인 프레임 이동이 걸려 있지 않으며 조금 전에 자동 프레임 요청이 있었을 때만 자동으로 본다. 그 밖에는 전처럼 묻는다.
     */
    @Synchronized fun isAuto(url: String, now: Long): Boolean {
        if (!url.startsWith("http://", ignoreCase = true) && !url.startsWith("https://", ignoreCase = true)) return false
        val k = key(url)
        frames[k]?.takeIf { now - it.at in 0 until KEEP_MS }?.let { return it.auto }
        if (mainPendingAt != 0L && now - mainPendingAt in 0 until KEEP_MS) return false
        if (tapped(now)) return false
        return frames.values.any { it.auto && now - it.at in 0 until UNKNOWN_MS }
    }

    /** 막아 둔 파일을 더한다. 같은 주소가 이미 있으면 false. */
    @Synchronized fun add(b: Blocked): Boolean {
        val k = key(b.url)
        if (blockedList.any { key(it.url) == k }) return false
        if (blockedList.size >= MAX_BLOCKED) return false
        blockedList.add(b)
        dismissed = false
        return true
    }

    @get:Synchronized val blocked: List<Blocked> get() = ArrayList(blockedList)

    @Synchronized fun find(url: String): Blocked? { val k = key(url); return blockedList.firstOrNull { key(it.url) == k } }

    /** 아직 끝을 모르는 자동 프레임 요청의 주소들(리다이렉트로 주소가 바뀐 프레임의 자리를 찾을 때 쓴다). */
    @Synchronized fun autoFrameUrls(now: Long): List<String> =
        frames.entries.filter { it.value.auto && now - it.value.at in 0 until KEEP_MS }.map { it.key }

    companion object {
        /** 누른 뒤 이만큼은 사용자가 시작한 것으로 본다(브라우저의 일시 활성화 시간과 같다). */
        const val TAP_MS = 5_000L
        /** 프레임 요청을 기억하는 시간(응답 머리가 올 때까지). */
        const val KEEP_MS = 60_000L
        /** 처음 보는 주소를 자동 프레임 요청의 끝으로 볼 수 있는 시간. */
        const val UNKNOWN_MS = 20_000L
        private const val MAX_FRAMES = 64
        private const val MAX_BLOCKED = 20
    }
}
