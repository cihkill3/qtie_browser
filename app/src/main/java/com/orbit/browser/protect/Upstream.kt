package com.orbit.browser.protect

import android.util.Base64
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI

/** 사용자 상위 프록시 연결 (W16): socks5://[사용자:암호@]호스트:포트, http://[사용자:암호@]호스트:포트. */
object Upstream {

    /** 주소가 쓸 수 있는 꼴인가. */
    fun isValid(url: String): Boolean = try {
        val u = URI(url.trim())
        u.scheme in setOf("socks5", "socks", "http") && !u.host.isNullOrEmpty() && u.port in 1..65535
    } catch (_: Exception) { false }

    fun connect(url: String, host: String, port: Int, resolve: (String) -> List<InetAddress>): Socket {
        if (!isValid(url)) throw IOException("bad upstream")
        val u = URI(url.trim())
        val addr = resolve(u.host).first()
        val s = Socket()
        s.tcpNoDelay = true
        s.connect(InetSocketAddress(addr, u.port), ProtectProxy.CONNECT_MS)
        s.soTimeout = ProtectProxy.CONNECT_MS
        try {
            val user = u.rawUserInfo?.substringBefore(':')?.let { java.net.URLDecoder.decode(it, "UTF-8") }
            val pass = u.rawUserInfo?.substringAfter(':', "")?.let { java.net.URLDecoder.decode(it, "UTF-8") }
            if (u.scheme == "http") httpConnect(s, host, port, user, pass)
            else socks5(s.getOutputStream(), s.getInputStream(), host, port, user, pass)
            s.soTimeout = 0
            return s
        } catch (e: IOException) { s.close(); throw e }
    }

    private fun httpConnect(s: Socket, host: String, port: Int, user: String?, pass: String?) {
        val auth = if (user != null) "Proxy-Authorization: Basic " +
            Base64.encodeToString("$user:$pass".toByteArray(), Base64.NO_WRAP) + "\r\n" else ""
        s.getOutputStream().write("CONNECT $host:$port HTTP/1.1\r\nHost: $host:$port\r\n$auth\r\n".toByteArray())
        val i = s.getInputStream()
        val status = line(i)
        if (!status.matches(Regex("HTTP/1\\.[01] 200.*"))) throw IOException("upstream: $status")
        while (line(i).isNotEmpty()) { }
    }

    internal fun socks5(o: java.io.OutputStream, i: InputStream, host: String, port: Int, user: String?, pass: String?) {
        o.write(if (user != null) byteArrayOf(5, 2, 0, 2) else byteArrayOf(5, 1, 0))
        val r = ByteArray(2); readFully(i, r)
        if (r[0].toInt() != 5) throw IOException("socks version")
        when (r[1].toInt()) {
            0 -> {}
            2 -> {
                val ub = user.orEmpty().toByteArray(); val pb = pass.orEmpty().toByteArray()
                if (ub.size > 255 || pb.size > 255) throw IOException("socks auth length")
                o.write(byteArrayOf(1, ub.size.toByte()) + ub + byteArrayOf(pb.size.toByte()) + pb)
                val a = ByteArray(2); readFully(i, a)
                if (a[1].toInt() != 0) throw IOException("socks auth")
            }
            else -> throw IOException("socks method")
        }
        // 주소 리터럴은 주소 꼴(ATYP 1·4)로 보낸다. IPv6 리터럴의 대괄호를 이름으로 보내지 않는다 (W21 M-4).
        val bare = host.removePrefix("[").removeSuffix("]")
        val lit = try { DohResolver.literal(bare) } catch (_: Exception) { null }
        val dst = if (lit != null) {
            byteArrayOf(if (lit is java.net.Inet4Address) 1 else 4) + lit.address
        } else {
            val hb = bare.toByteArray()
            if (hb.size !in 1..255) throw IOException("socks host length")
            byteArrayOf(3, hb.size.toByte()) + hb
        }
        o.write(byteArrayOf(5, 1, 0) + dst + byteArrayOf((port ushr 8).toByte(), port.toByte()))
        val h = ByteArray(4); readFully(i, h)
        if (h[1].toInt() != 0) throw IOException("socks connect " + h[1])
        val skip = when (h[3].toInt()) {
            1 -> 4
            4 -> 16
            3 -> i.read().also { if (it < 0) throw IOException("eof") }
            else -> throw IOException("socks atyp")
        } + 2
        readFully(i, ByteArray(skip))
    }

    private fun readFully(i: InputStream, b: ByteArray) {
        var n = 0
        while (n < b.size) { val m = i.read(b, n, b.size - n); if (m < 0) throw IOException("eof"); n += m }
    }

    private fun line(i: InputStream): String {
        val sb = StringBuilder()
        while (true) { val c = i.read(); if (c < 0 || c == '\n'.code) break; if (c != '\r'.code) sb.append(c.toChar()) }
        return sb.toString()
    }
}
