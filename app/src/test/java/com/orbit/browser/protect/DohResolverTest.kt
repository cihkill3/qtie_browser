package com.orbit.browser.protect

import java.io.ByteArrayOutputStream
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class DohResolverTest {

    /** 질문 하나와 A 레코드 [addrs]를 담은 응답. 이름은 압축 포인터(0xc00c)로 쓴다. */
    private fun answer(host: String, addrs: List<ByteArray>, ttl: Int = 60): ByteArray {
        val o = ByteArrayOutputStream()
        val q = DohResolver.build(host, 1)
        o.write(q, 0, q.size)
        val r = o.toByteArray()
        r[2] = 0x81.toByte(); r[3] = 0x80.toByte()
        r[6] = 0; r[7] = addrs.size.toByte()
        val out = ByteArrayOutputStream(); out.write(r)
        for (a in addrs) {
            out.write(byteArrayOf(0xc0.toByte(), 0x0c, 0, 1, 0, 1))
            out.write(byteArrayOf((ttl ushr 24).toByte(), (ttl ushr 16).toByte(), (ttl ushr 8).toByte(), ttl.toByte()))
            out.write(byteArrayOf(0, a.size.toByte())); out.write(a)
        }
        return out.toByteArray()
    }

    @Test fun parsesAddressesAndTtl() {
        val r = answer("example.com", listOf(byteArrayOf(1, 2, 3, 4), byteArrayOf(5, 6, 7, 8)), ttl = 120)
        val (addrs, ttl) = DohResolver.parse(r, 1)
        assertEquals(listOf("1.2.3.4", "5.6.7.8"), addrs.map { it.hostAddress })
        assertEquals(120, ttl)
    }

    @Test fun truncatedResponseIsIoError() {
        val full = answer("example.com", listOf(byteArrayOf(1, 2, 3, 4)))
        // 어디에서 잘려도 배열 범위 예외가 아니라 IOException이어야 한다
        for (n in 0 until full.size) {
            try {
                DohResolver.parse(full.copyOf(n), 1)
                // 답 레코드 앞에서 잘렸는데 개수는 그대로면 실패해야 한다
                fail("잘린 응답($n 바이트)을 받아들임")
            } catch (e: IOException) {
                assertTrue(true)
            }
        }
    }

    @Test fun recordLengthBeyondPacketIsIoError() {
        val r = answer("example.com", listOf(byteArrayOf(1, 2, 3, 4)))
        r[r.size - 5] = 0x40   // rdlength 상위 바이트를 크게
        try { DohResolver.parse(r, 1); fail("범위를 넘는 레코드를 받아들임") } catch (e: IOException) { }
    }

    @Test fun endlessNameIsIoError() {
        // 길이 1짜리 마디가 끝없이 이어지는 이름(끝 표시 없음)
        val r = ByteArray(12 + 600) { 1 }
        r[4] = 0; r[5] = 1; r[6] = 0; r[7] = 0
        try { DohResolver.parse(r, 1); fail("끝없는 이름을 받아들임") } catch (e: IOException) { }
    }
}
