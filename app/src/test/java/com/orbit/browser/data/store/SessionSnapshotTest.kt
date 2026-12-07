package com.orbit.browser.data.store

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class SessionSnapshotTest {
    private val s = SessionRecord(1, "b", 42L, listOf(
        TabRecord("a", 0, TabKind.HOME, emptyList(), 0, 1L),
        TabRecord("b", 1, TabKind.WEB, listOf(
            NavEntry("e1", "https://a.com/", "A"),
            NavEntry("e2", "https://b.com/p", "B", ReplayPolicy.REQUIRES_USER_ACTION),
        ), 1, 2L),
    ))

    @Test fun roundTrip() = assertEquals(s, SessionSnapshot.fromJson(SessionSnapshot.toJson(s)))

    @Test fun brokenTextIsNull() = assertNull(SessionSnapshot.fromJson("{\"tabs\": [tr"))

    @Test fun badTabSkipped() {
        val j = SessionSnapshot.toJson(s).replace("\"WEB\"", "\"NOPE\"")
        assertEquals(1, SessionSnapshot.fromJson(j)!!.tabs.size)
    }

    @Test fun chooseDbWhenReadable() {
        val empty = SessionRecord(1, null, 0, emptyList())
        assertSame(empty, SessionSnapshot.choose(empty, false, s))   // 빈 목록도 정상 상태
        assertSame(s, SessionSnapshot.choose(null, false, s))        // 세션 행 없음 → 사본
        assertSame(s, SessionSnapshot.choose(null, true, s))         // DB 읽기 실패 → 사본
        assertNull(SessionSnapshot.choose(null, true, null))
    }
}
