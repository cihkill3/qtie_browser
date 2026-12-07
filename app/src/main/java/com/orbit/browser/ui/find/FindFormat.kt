package com.orbit.browser.ui.find

/** 찾기 결과 표시 문자열. Android 의존 없음(단위 시험용). */
object FindFormat {
    /** activeOrdinal은 0부터, total이 0이면 "0/0". */
    fun count(activeOrdinal: Int, total: Int): String =
        if (total <= 0) "0/0" else "${(activeOrdinal + 1).coerceIn(1, total)}/$total"
}
