package com.orbit.browser.browser

/** 탭 순서 계산. Android 클래스 없이 시험할 수 있는 순수 함수만 둔다. */
object TabOrder {
    /**
     * 선택 탭을 닫은 뒤 선택할 자리 (명세 5.1, W25-4). 닫힌 탭을 연 탭이 남아 있으면 그 탭, 없으면 오른쪽, 오른쪽도 없으면 왼쪽.
     * [removedAt] 닫힌 탭이 있던 자리, [remaining] 남은 탭 수, [parentAt] 남은 목록에서 연 탭의 자리(없으면 -1).
     * 남은 탭이 없으면 -1.
     */
    fun afterClose(removedAt: Int, remaining: Int, parentAt: Int): Int = when {
        remaining <= 0 -> -1
        parentAt in 0 until remaining -> parentAt
        removedAt in 0 until remaining -> removedAt
        else -> remaining - 1
    }
}
