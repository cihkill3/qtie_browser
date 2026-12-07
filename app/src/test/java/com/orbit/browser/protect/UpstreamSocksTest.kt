package com.orbit.browser.protect

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.fail
import org.junit.Test

class UpstreamSocksTest {

    /** 인증 없음 선택 + 연결 성공(BND = IPv4 0.0.0.0:0) */
    private val ok = byteArrayOf(5, 0, 5, 0, 0, 1, 0, 0, 0, 0, 0, 0)

    private fun request(host: String, port: Int = 443): ByteArray {
        val o = ByteArrayOutputStream()
        Upstream.socks5(o, ByteArrayInputStream(ok), host, port, null, null)
        return o.toByteArray().drop(3).toByteArray()   // 인사(5,1,0) 뒤가 연결 요청
    }

    @Test fun domainIsSentAsName() {
        assertArrayEquals(byteArrayOf(5, 1, 0, 3, 5) + "a.com".toByteArray() + byteArrayOf(1, 0xbb.toByte()), request("a.com"))
    }

    @Test fun ipv4LiteralIsSentAsAddress() {
        assertArrayEquals(byteArrayOf(5, 1, 0, 1, 1, 2, 3, 4, 0, 80), request("1.2.3.4", 80))
    }

    @Test fun bracketedIpv6LiteralIsSentAsAddress() {
        val want = byteArrayOf(5, 1, 0, 4) + ByteArray(15) + byteArrayOf(1) + byteArrayOf(1, 0xbb.toByte())
        assertArrayEquals(want, request("[::1]"))
    }

    @Test fun tooLongNameIsRejected() {
        try { request("a".repeat(256) + ".com"); fail("255바이트를 넘는 이름을 보냄") } catch (e: IOException) { }
    }

    @Test fun eofInDomainReplyIsIoError() {
        // 연결 성공인데 BND 주소(이름 꼴)의 길이 바이트 전에 끊김
        val cut = byteArrayOf(5, 0, 5, 0, 0, 3)
        try {
            Upstream.socks5(ByteArrayOutputStream(), ByteArrayInputStream(cut), "a.com", 443, null, null)
            fail("끊긴 응답을 받아들임")
        } catch (e: IOException) { }
    }
}
