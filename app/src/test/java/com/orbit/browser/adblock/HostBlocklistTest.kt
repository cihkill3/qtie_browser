package com.orbit.browser.adblock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** FIX P1-4: Rust hosts.rs와 같은 해시·정렬 규칙 (교차 값은 hosts.rs의 fix_tests와 같다). */
class HostBlocklistTest {
    private fun h(s: String) = HostBlocklist.hash(s, 0)

    @Test fun fnv1aMatchesRustVectors() {
        assertEquals(0xcbf29ce484222325uL.toLong(), h(""))
        assertEquals(0xaf63dc4c8601ec8cuL.toLong(), h("a"))
        assertEquals(h("example.com"), h("Example.COM"))
    }

    /** Rust가 쓰는 파일 형식(부호 없는 순서, 리틀 엔디언)을 그대로 만들어 읽는다. */
    private fun rustFile(hosts: List<String>): ByteArray {
        val sorted = hosts.map { h(it).toULong() }.sorted()
        val out = ByteArray(sorted.size * 8)
        sorted.forEachIndexed { i, v -> for (b in 0 until 8) out[i * 8 + b] = (v shr (8 * b)).toByte() }
        return out
    }

    @Test fun readsRustOrderAndFindsHighBitHashes() {
        val names = (0 until 200).map { "ads$it.example$it.test" }
        val t = HostBlocklist.fromBytes(rustFile(names))
        // 상위 비트가 선 해시와 안 선 해시가 섞여 있어야 의미가 있다
        assertTrue(names.any { h(it) < 0 } && names.any { h(it) > 0 })
        for (n in names) assertTrue(n, t.blocks(n))
        assertTrue(t.blocks("sub." + names[0]))
        assertFalse(t.blocks("example0.test"))
    }
}
