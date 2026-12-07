package com.orbit.browser.browser.download

import android.util.Base64
import java.io.BufferedInputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.zip.GZIPInputStream
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLPeerUnverifiedException
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/** 앱이 직접 보낸 요청의 응답 (W20-5). [body]는 처음 읽을 때 연다. [close]는 연결을 끊는다(다른 스레드에서 불러도 된다). */
internal class HttpResp(
    val code: Int,
    val message: String,
    val headers: List<Pair<String, String>>,
    body: () -> InputStream,
    private val closer: () -> Unit,
) {
    val body: InputStream by lazy(body)
    fun header(name: String): String? = headers.firstOrNull { it.first.equals(name, ignoreCase = true) }?.second
    fun all(name: String): List<String> = headers.filter { it.first.equals(name, ignoreCase = true) }.map { it.second }
    fun close() { try { closer() } catch (_: Throwable) { } }
}

/**
 * 보호 연결(앱 안 프록시)을 거치는 작은 HTTP/1.1 클라이언트 (W20-5).
 *
 * 시스템 HttpURLConnection은 프록시 인증(407 뒤 같은 연결로 다시 보냄)이 우리 프록시와 맞지 않고 CONNECT에 토큰을
 * 미리 실을 수 없다. 그래서 프록시 연결만 직접 한다: 토큰과 함께 CONNECT → TLS(이름 검증) → 요청 한 번, 연결은 닫는다.
 * 그 밖의 요청은 HttpURLConnection을 쓴다.
 */
internal object MiniHttp {

    /**
     * 프록시 없이 서버에 바로 붙는 요청 (W25-7). 응답 머리를 원래 바이트로 읽어야 할 때만 쓴다:
     * 시스템 HTTP는 머리를 UTF-8로만 읽어 EUC-KR 파일 이름이 깨진다.
     */
    fun direct(u: URL, method: String, headers: List<Pair<String, String>>, connectMs: Int, readMs: Int): HttpResp =
        request(0, "", "", u, method, headers, null, connectMs, readMs)

    /** [proxyPort]가 0 이하면 프록시 없이 서버에 바로 붙는다. */
    fun request(
        proxyPort: Int, user: String, token: String, u: URL, method: String, headers: List<Pair<String, String>>, body: ByteArray?,
        connectMs: Int, readMs: Int, onSend: () -> Unit = {},
    ): HttpResp {
        val direct = proxyPort <= 0
        val auth = "Basic " + Base64.encodeToString("$user:$token".toByteArray(), Base64.NO_WRAP)
        val https = u.protocol.equals("https", ignoreCase = true)
        val port = if (u.port > 0) u.port else if (https) 443 else 80
        val hostHeader = if (u.port > 0 && u.port != (if (https) 443 else 80)) u.host + ":" + u.port else u.host
        val file = u.path.ifEmpty { "/" } + (u.query?.let { "?" + it } ?: "")
        var sock = Socket()
        try {
            sock.tcpNoDelay = true
            if (direct) sock.connect(InetSocketAddress(InetAddress.getByName(u.host.trim('[', ']')), port), connectMs)
            else sock.connect(InetSocketAddress(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)), proxyPort), connectMs)
            sock.soTimeout = readMs
            val target: String
            if (https) {
                if (!direct) {
                    val o = sock.getOutputStream()
                    o.write(("CONNECT " + u.host + ":" + port + " HTTP/1.1\r\nHost: " + u.host + ":" + port + "\r\nProxy-Authorization: " + auth + "\r\n\r\n").toByteArray(Charsets.ISO_8859_1))
                    o.flush()
                    val head = readHead(sock.getInputStream()) ?: throw IOException("proxy closed")
                    if (!head[0].contains(" 200")) throw IOException("proxy: " + head[0].take(60))
                }
                val name = u.host.trim('[', ']')
                val ssl = (SSLSocketFactory.getDefault() as SSLSocketFactory).createSocket(sock, name, port, true) as SSLSocket
                sock = ssl
                try { val p = ssl.sslParameters; p.endpointIdentificationAlgorithm = "HTTPS"; ssl.sslParameters = p } catch (_: Throwable) { }
                ssl.startHandshake()
                if (!HttpsURLConnection.getDefaultHostnameVerifier().verify(name, ssl.session)) throw SSLPeerUnverifiedException(name)
                target = file
            } else {
                target = if (direct) file else "http://" + hostHeader + file
            }
            val sb = StringBuilder(method).append(' ').append(target).append(" HTTP/1.1\r\nHost: ").append(hostHeader).append("\r\n")
            for ((k, v) in headers) {
                if (k.any { it <= ' ' || it == ':' } || v.any { it == '\r' || it == '\n' }) continue
                sb.append(k).append(": ").append(v).append("\r\n")
            }
            if (!https && !direct) sb.append("Proxy-Authorization: ").append(auth).append("\r\n")
            if (body != null) sb.append("Content-Length: ").append(body.size).append("\r\n")
            sb.append("Accept-Encoding: gzip\r\nConnection: close\r\n\r\n")
            val out = sock.getOutputStream()
            onSend()
            out.write(sb.toString().toByteArray(Charsets.UTF_8))
            if (body != null) out.write(body)
            out.flush()

            val input = BufferedInputStream(sock.getInputStream(), 32 * 1024)
            var head: List<String>
            var code: Int
            while (true) {
                head = readHead(input) ?: throw IOException("no response")
                code = head[0].split(' ', limit = 3).getOrNull(1)?.toIntOrNull() ?: throw IOException("bad status: " + head[0].take(40))
                if (code !in 100..199 || code == 101) break
            }
            val message = head[0].split(' ', limit = 3).getOrNull(2).orEmpty()
            val hs = ArrayList<Pair<String, String>>()
            for (l in head.drop(1)) {
                val i = l.indexOf(':')
                if (i > 0) hs.add(l.substring(0, i).trim() to l.substring(i + 1).trim())
            }
            fun h(n: String) = hs.firstOrNull { it.first.equals(n, ignoreCase = true) }?.second
            val noBody = code == 204 || code == 304 || method == "HEAD"
            val raw: InputStream = when {
                noBody -> ByteArrayInputStream(ByteArray(0))
                h("Transfer-Encoding")?.contains("chunked", ignoreCase = true) == true -> Chunked(input)
                else -> h("Content-Length")?.trim()?.toLongOrNull()?.let { Limited(input, it) } ?: input
            }
            val enc = h("Content-Encoding")?.trim()?.lowercase()
            val gzip = !noBody && (enc == "gzip" || enc == "x-gzip")
            if (gzip) hs.removeAll { it.first.equals("Content-Encoding", ignoreCase = true) || it.first.equals("Content-Length", ignoreCase = true) }
            val s = sock
            return HttpResp(code, message, hs, { if (gzip) GZIPInputStream(raw) else raw }, { s.close() })
        } catch (t: Throwable) {
            try { sock.close() } catch (_: Throwable) { }
            throw t
        }
    }

    /** 빈 줄까지 읽어 줄 목록으로. 연결이 먼저 끊기면 null. 한 바이트씩 읽는다(뒤에 오는 TLS·본문을 먹지 않게). */
    private fun readHead(i: InputStream): List<String>? {
        val o = ByteArrayOutputStream(1024)
        var nl = 0
        while (o.size() < 64 * 1024) {
            val c = i.read()
            if (c < 0) return null
            o.write(c)
            if (c == '\n'.code) { if (++nl == 2) break } else if (c != '\r'.code) nl = 0
        }
        val lines = decode(o.toByteArray()).split('\n').map { it.trimEnd('\r') }.filter { it.isNotEmpty() }
        return lines.ifEmpty { null }
    }

    /** 헤더 바이트: UTF-8이 아니면 EUC-KR(옛 국내 서버가 파일명을 그대로 싣는 경우)로 읽는다. */
    internal fun decode(b: ByteArray): String = try {
        Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(b)).toString()
    } catch (_: Exception) {
        try { String(b, Charset.forName("x-windows-949")) } catch (_: Exception) {
            try { String(b, Charset.forName("EUC-KR")) } catch (_: Exception) { String(b, Charsets.ISO_8859_1) }
        }
    }

    private fun line(src: InputStream): String {
        val sb = StringBuilder()
        while (true) {
            val c = src.read()
            if (c < 0 || c == '\n'.code) break
            if (c != '\r'.code) sb.append(c.toChar())
            // 조각 크기 줄·트레일러 한 줄에 상한 (W21 M-3: 끝없는 줄을 보내는 서버가 메모리를 채우지 못하게)
            if (sb.length > MAX_LINE) throw IOException("line too long")
        }
        return sb.toString()
    }

    private const val MAX_LINE = 8 * 1024

    private class Chunked(private val src: InputStream) : InputStream() {
        private var left = 0L
        private var done = false
        override fun read(): Int { val b = ByteArray(1); return if (read(b, 0, 1) < 0) -1 else b[0].toInt() and 0xff }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (done) return -1
            if (len == 0) return 0
            if (left == 0L) {
                var l = line(src)
                if (l.isEmpty()) l = line(src)   // 앞 조각 끝의 줄바꿈
                left = l.substringBefore(';').trim().toLongOrNull(16) ?: throw IOException("bad chunk")
                if (left == 0L) { while (line(src).isNotEmpty()) { }; done = true; return -1 }
            }
            val n = src.read(b, off, minOf(len.toLong(), left).toInt())
            if (n < 0) throw EOFException("chunk")
            left -= n
            return n
        }
    }

    private class Limited(private val src: InputStream, private var left: Long) : InputStream() {
        override fun read(): Int { val b = ByteArray(1); return if (read(b, 0, 1) < 0) -1 else b[0].toInt() and 0xff }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (left <= 0) return -1
            if (len == 0) return 0
            val n = src.read(b, off, minOf(len.toLong(), left).toInt())
            if (n < 0) throw EOFException("short body")
            left -= n
            return n
        }
    }
}
