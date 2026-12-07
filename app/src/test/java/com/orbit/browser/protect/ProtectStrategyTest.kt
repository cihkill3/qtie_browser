package com.orbit.browser.protect

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ProtectStrategyTest {
    /** 최소 ClientHello: SNI "example.com" 하나. */
    private fun hello(name: String = "example.com"): ByteArray {
        val n = name.toByteArray()
        val sni = byteArrayOf(0, 0) + u16(n.size + 5) + u16(n.size + 3) + byteArrayOf(0) + u16(n.size) + n
        val exts = sni
        val body = byteArrayOf(3, 3) + ByteArray(32) + byteArrayOf(0) + u16(2) + byteArrayOf(0x13, 0x01) +
            byteArrayOf(1, 0) + u16(exts.size) + exts
        val hs = byteArrayOf(1) + byteArrayOf(0) + u16(body.size) + body
        return byteArrayOf(0x16, 3, 1) + u16(hs.size) + hs
    }
    private fun u16(v: Int) = byteArrayOf((v ushr 8).toByte(), (v and 0xff).toByte())

    @Test fun findsSni() {
        val h = hello()
        val s = ProtectStrategy.findSni(h)!!
        assertEquals("example.com", s.name)
        assertEquals("example.com", String(h, s.offset, s.length))
        assertNull(ProtectStrategy.findSni("GET / HTTP/1.1\r\n".toByteArray()))
    }

    @Test fun tlsFragSplitsIntoTwoRecords() {
        val h = hello()
        val at = ProtectStrategy.fragPoint(h, 0)
        val f = ProtectStrategy.tlsFrag(h, at)!!
        assertEquals(h.size + 5, f.size)
        assertEquals(0x16, f[0].toInt()); assertEquals(at, ((f[3].toInt() and 0xff) shl 8) or (f[4].toInt() and 0xff))
        val second = 5 + at
        assertEquals(0x16, f[second].toInt())
        // 두 레코드 내용을 이으면 원래 내용
        val l2 = ((f[second + 3].toInt() and 0xff) shl 8) or (f[second + 4].toInt() and 0xff)
        assertArrayEquals(h.copyOfRange(5, h.size), f.copyOfRange(5, 5 + at) + f.copyOfRange(second + 5, second + 5 + l2))
        // SNI 가운데에서 나뉜다
        val sni = ProtectStrategy.findSni(h)!!
        assertEquals(sni.offset - 5 + sni.length / 2, at)
    }

    @Test fun nonTlsIsUntouched() {
        assertNull(ProtectStrategy.tlsFrag("GET / HTTP/1.1".toByteArray(), 3))
        assertEquals(3, ProtectStrategy.splitPoint("GET / HTTP/1.1".toByteArray(), 3))
        assertEquals(1, ProtectStrategy.splitPoint("GET".toByteArray(), 0))
        assertNotNull(ProtectStrategy.findSni(hello("a.b")))
    }

    @Test fun dnsWire() {
        val q = DohResolver.build("a.bc", 1)
        assertEquals(12 + 1 + 1 + 1 + 2 + 1 + 4, q.size)
        // 응답: 질문 + A 1.2.3.4 TTL 300 (이름 압축 포인터)
        val ans = q.copyOf().also { it[7] = 1 } + byteArrayOf(0xc0.toByte(), 12, 0, 1, 0, 1, 0, 0, 1, 0x2c, 0, 4, 1, 2, 3, 4)
        val (a, ttl) = DohResolver.parse(ans, 1)
        assertEquals("1.2.3.4", a.single().hostAddress); assertEquals(300, ttl)
    }
}
