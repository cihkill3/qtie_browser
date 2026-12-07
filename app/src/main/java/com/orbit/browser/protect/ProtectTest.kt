package com.orbit.browser.protect

import android.util.Base64
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/** 연결 시험 (W16): 같은 주소를 일반 연결과 보호 연결로 열어 결과·시간을 비교한다. 작업 스레드에서 부른다. */
object ProtectTest {

    data class Result(val ok: Boolean, val status: String, val ms: Long)

    fun direct(url: String): Result {
        val t0 = System.nanoTime()
        return try {
            val c = URL(url).openConnection() as HttpURLConnection
            c.connectTimeout = 8000; c.readTimeout = 8000; c.instanceFollowRedirects = false
            val code = c.responseCode
            val loc = c.getHeaderField("Location")
            c.disconnect()
            Result(code in 200..399, "HTTP $code" + (loc?.let { " → $it" } ?: ""), ms(t0))
        } catch (e: Exception) { Result(false, e.javaClass.simpleName + ": " + e.message, ms(t0)) }
    }

    fun viaProxy(p: ProtectProxy, url: String): Result {
        val t0 = System.nanoTime()
        val u = URL(url)
        val auth = "Proxy-Authorization: Basic " + Base64.encodeToString("${p.user}:${p.token}".toByteArray(), Base64.NO_WRAP)
        return try {
            Socket().use { s ->
                s.soTimeout = 10_000
                s.connect(InetSocketAddress("127.0.0.1", p.port), 3000)
                val path = (u.path.ifEmpty { "/" }) + (u.query?.let { "?$it" } ?: "")
                if (u.protocol == "https") {
                    val port = if (u.port > 0) u.port else 443
                    s.getOutputStream().write("CONNECT ${u.host}:$port HTTP/1.1\r\nHost: ${u.host}:$port\r\n$auth\r\n\r\n".toByteArray())
                    val line = readLine(s)
                    if (!line.contains(" 200")) return Result(false, "proxy: $line", ms(t0))
                    while (readLine(s).isNotEmpty()) { }
                    val ssl = (SSLSocketFactory.getDefault() as SSLSocketFactory).createSocket(s, u.host, port, true) as SSLSocket
                    ssl.startHandshake()
                    ssl.outputStream.write("GET $path HTTP/1.1\r\nHost: ${u.host}\r\nConnection: close\r\nUser-Agent: Mozilla/5.0\r\n\r\n".toByteArray())
                    val st = readLine(ssl)
                    Result(st.startsWith("HTTP/"), st, ms(t0))
                } else {
                    s.getOutputStream().write("GET $url HTTP/1.1\r\nHost: ${u.host}\r\n$auth\r\nConnection: close\r\n\r\n".toByteArray())
                    val st = readLine(s)
                    Result(st.startsWith("HTTP/"), st, ms(t0))
                }
            }
        } catch (e: Exception) { Result(false, e.javaClass.simpleName + ": " + e.message, ms(t0)) }
    }

    private fun readLine(s: Socket): String {
        val i = s.getInputStream(); val sb = StringBuilder()
        while (true) { val c = i.read(); if (c < 0 || c == '\n'.code) break; if (c != '\r'.code) sb.append(c.toChar()) }
        return sb.toString()
    }

    private fun ms(t0: Long) = (System.nanoTime() - t0) / 1_000_000
}
