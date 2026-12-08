package com.orbit.browser.browser.download

/**
 * 다운로드 한 건 (W20-2 목록의 한 줄). 값 객체이며 바꿀 때는 copy로 새로 만든다.
 *
 * [Kind.SYSTEM]은 시스템 DownloadManager가 받는 http(s) GET, [Kind.PAGE]는 앱이 직접 저장하는 것
 * (blob:, data:, POST 폼처럼 주소만으로 다시 요청할 수 없는 경우 — 페이지 안에서 받아 넘긴다).
 */
data class DownloadRecord(
    val id: Long,
    val name: String,
    /** 다시 시도할 때 쓰는 주소. 페이지 안에서 받은 것(blob:, POST)은 빈 문자열. */
    val url: String,
    /** 표시용 출처(호스트). */
    val host: String,
    val mime: String?,
    /** 전체 크기. 모르면 -1. */
    val total: Long,
    val received: Long,
    val startedAt: Long,
    val status: Status,
    /** 실패 이유 코드: not_file, http_403, network, space, interrupted, page_gone, timeout, unsupported … */
    val reason: String? = null,
    val kind: Kind,
    val dmId: Long = -1,
    /** PAGE 종류가 저장한 파일의 content URI. */
    val uri: String? = null,
    val referer: String? = null,
    val userAgent: String? = null,
    /** 시크릿 탭에서 받은 것: 파일에 기록하지 않아 앱을 다시 켜면 목록에서 사라진다(파일은 남는다). */
    val incognito: Boolean = false,
    /** 받을 때 사용자가 고른 저장 폴더(tree URI, W31). 시스템 다운로드는 다 받은 뒤 이 폴더로 옮긴다. 없으면 공용 Download. */
    val dest: String? = null,
) {
    enum class Status { RUNNING, DONE, FAILED, CANCELED }
    enum class Kind { SYSTEM, PAGE }

    val retryable: Boolean
        get() = (url.startsWith("http://") || url.startsWith("https://")) &&
            (status == Status.FAILED || status == Status.CANCELED)

    /** 0~100, 전체 크기를 모르면 -1. */
    val percent: Int
        get() = if (total > 0) ((received * 100) / total).toInt().coerceIn(0, 100) else -1
}
