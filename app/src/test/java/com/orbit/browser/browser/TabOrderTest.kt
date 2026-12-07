package com.orbit.browser.browser

import org.junit.Assert.assertEquals
import org.junit.Test

class TabOrderTest {
    @Test fun parentFirst() {
        // [A, B(닫힘), C] 에서 B를 A가 열었으면 A
        assertEquals(0, TabOrder.afterClose(removedAt = 1, remaining = 2, parentAt = 0))
        // 부모가 오른쪽 멀리 있어도 부모
        assertEquals(3, TabOrder.afterClose(removedAt = 0, remaining = 4, parentAt = 3))
    }

    @Test fun rightThenLeftWithoutParent() {
        assertEquals(1, TabOrder.afterClose(removedAt = 1, remaining = 2, parentAt = -1))
        assertEquals(1, TabOrder.afterClose(removedAt = 2, remaining = 2, parentAt = -1))
        assertEquals(0, TabOrder.afterClose(removedAt = 0, remaining = 1, parentAt = -1))
    }

    @Test fun lastTab() {
        assertEquals(-1, TabOrder.afterClose(removedAt = 0, remaining = 0, parentAt = -1))
        assertEquals(-1, TabOrder.afterClose(removedAt = 0, remaining = 0, parentAt = 0))
    }

    @Test fun staleParentIndexIgnored() {
        assertEquals(0, TabOrder.afterClose(removedAt = 0, remaining = 2, parentAt = 5))
    }
}
