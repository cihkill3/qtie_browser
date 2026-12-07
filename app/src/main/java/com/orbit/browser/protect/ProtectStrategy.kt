package com.orbit.browser.protect

import java.io.ByteArrayOutputStream

/** 보호 연결의 첫 패킷 처리. Android에 의존하지 않는 순수 함수 (단위 시험용). */
object ProtectStrategy {

    /** TLS ClientHello에서 서버 이름(SNI)의 위치. [offset]은 [data] 안의 바이트 위치. 없으면 null. */
    data class Sni(val offset: Int, val length: Int, val name: String)

    fun findSni(data: ByteArray): Sni? {
        fun u8(i: Int) = data[i].toInt() and 0xff
        fun u16(i: Int) = (u8(i) shl 8) or u8(i + 1)
        try {
            if (data.size < 9 || u8(0) != 0x16 || u8(5) != 0x01) return null
            val recEnd = minOf(data.size, 5 + u16(3))
            var p = 5 + 4 + 2 + 32
            p += 1 + u8(p)                 // session id
            p += 2 + u16(p)                // cipher suites
            p += 1 + u8(p)                 // compression
            val extEnd = minOf(recEnd, p + 2 + u16(p))
            p += 2
            while (p + 4 <= extEnd) {
                val type = u16(p); val len = u16(p + 2)
                val body = p + 4
                if (type == 0 && body + 5 <= extEnd) {
                    // server_name_list: len(2) type(1) name_len(2) name
                    val nameLen = u16(body + 3)
                    val off = body + 5
                    if (u8(body + 2) != 0 || off + nameLen > extEnd) return null
                    return Sni(off, nameLen, String(data, off, nameLen, Charsets.US_ASCII))
                }
                p = body + len
            }
        } catch (_: IndexOutOfBoundsException) { }
        return null
    }

    /** 쪼갤 위치: [n] > 0이면 그 바이트, 0이면 서버 이름 가운데(없으면 1). 결과는 1..size-1. */
    fun splitPoint(data: ByteArray, n: Int): Int {
        if (data.size < 2) return 0
        val p = if (n > 0) n else findSni(data)?.let { it.offset + it.length / 2 } ?: 1
        return p.coerceIn(1, data.size - 1)
    }

    /**
     * TLS 레코드 쪼개기: 첫 레코드가 handshake(0x16)이면 그 내용을 [at] 바이트(레코드 내용 기준)에서
     * 두 레코드로 나눈다. TLS가 아니거나 나눌 수 없으면 null.
     */
    fun tlsFrag(data: ByteArray, at: Int): ByteArray? {
        if (data.size < 6 || data[0] != 0x16.toByte()) return null
        val len = ((data[3].toInt() and 0xff) shl 8) or (data[4].toInt() and 0xff)
        if (data.size < 5 + len || at <= 0 || at >= len) return null
        val out = ByteArrayOutputStream(data.size + 5)
        fun rec(off: Int, l: Int) {
            out.write(data, 0, 3); out.write(l ushr 8); out.write(l and 0xff); out.write(data, 5 + off, l)
        }
        rec(0, at); rec(at, len - at)
        out.write(data, 5 + len, data.size - 5 - len)
        return out.toByteArray()
    }

    /** 레코드 내용 기준 위치: [n] > 0이면 그대로, 0이면 서버 이름 가운데. */
    fun fragPoint(data: ByteArray, n: Int): Int =
        if (n > 0) n else findSni(data)?.let { it.offset - 5 + it.length / 2 } ?: 1
}
