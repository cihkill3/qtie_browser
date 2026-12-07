package com.orbit.browser.protect

import android.util.Base64
import android.util.Log
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.SecureRandom
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * 보호 연결 (W16): 앱 안 HTTP 프록시. 127.0.0.1에서만 받고 매번 새 토큰으로 인증한다(다른 앱이 쓰지 못하게).
 * 이름은 DoH로 풀고, 방식에 따라 첫 패킷(TLS ClientHello)을 쪼개 보낸다.
 * HTTPS는 CONNECT 터널, http는 절대 주소 요청을 그대로 넘긴다. 원격 서버·VPN 없음.
 */
class ProtectProxy(@Volatile var config: Config) {

    enum class Mode { DNS_ONLY, SPLIT, TLSFRAG, SPLIT_TLSFRAG, AUTO, UPSTREAM }

    /** [n] 0 = 기본 위치. [doh] null = 시스템 DNS. [upstream] socks5://·http:// (UPSTREAM일 때). */
    data class Config(val mode: Mode, val n: Int = 0, val doh: String? = DEFAULT_DOH, val upstream: String? = null)

    val user = "orbit"
    val token: String = ByteArray(18).also { SecureRandom().nextBytes(it) }
        .let { Base64.encodeToString(it, Base64.NO_WRAP or Base64.URL_SAFE or Base64.NO_PADDING) }
    private val expectAuth = "Basic " + Base64.encodeToString("$user:$token".toByteArray(), Base64.NO_WRAP)

    private var server: ServerSocket? = null
    private var pool: ExecutorService? = null
    @Volatile private var resolver: Pair<String, DohResolver>? = null

    /** 최근 연결 (진단·시험용): "호스트 방식 결과". */
    val recent = java.util.ArrayDeque<String>()
    @Volatile var authFailures = 0; private set

    val port: Int get() = server?.localPort ?: 0
    val running: Boolean get() = server?.isClosed == false

    @Synchronized fun start(): Int {
        if (running) return port
        val s = ServerSocket()
        s.reuseAddress = true
        s.bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 64)
        server = s
        val p = Executors.newCachedThreadPool { r -> Thread(r, "protect").apply { isDaemon = true } }
        pool = p
        p.execute {
            while (!s.isClosed) {
                val c = try { s.accept() } catch (_: IOException) { break }
                p.execute { handle(c) }
            }
        }
        return s.localPort
    }

    @Synchronized fun stop() {
        try { server?.close() } catch (_: IOException) { }
        server = null
        pool?.shutdownNow(); pool = null
    }

    private fun note(s: String) {
        synchronized(recent) { recent.addFirst(s); while (recent.size > 60) recent.removeLast() }
    }

    fun resolve(host: String): List<InetAddress> {
        val doh = config.doh ?: return InetAddress.getAllByName(host).toList()
        val r = resolver?.takeIf { it.first == doh }?.second ?: DohResolver(doh).also { resolver = doh to it }
        return r.resolve(host)
    }

    private fun handle(client: Socket) {
        try {
            client.tcpNoDelay = true
            client.soTimeout = 30_000
            val cin = BufferedInputStream(client.getInputStream())
            val cout = client.getOutputStream()
            val head = readHead(cin) ?: return client.close()
            val lines = head.split("\r\n")
            val parts = lines[0].split(' ')
            if (parts.size < 3) return client.close()
            val auth = lines.drop(1).firstOrNull { it.startsWith("Proxy-Authorization:", true) }
                ?.substringAfter(':')?.trim()
            if (auth != expectAuth) {
                authFailures++
                cout.write(("HTTP/1.1 407 Proxy Authentication Required\r\n" +
                    "Proxy-Authenticate: Basic realm=\"" + REALM + "\"\r\nContent-Length: 0\r\nConnection: close\r\n\r\n").toByteArray())
                cout.flush(); client.close(); return
            }
            if (parts[0].equals("CONNECT", true)) {
                val (host, port) = hostPort(parts[1], 443)
                client.soTimeout = 0
                cout.write("HTTP/1.1 200 Connection Established\r\n\r\n".toByteArray()); cout.flush()
                // 첫 패킷(ClientHello)을 받아 방식대로 보낸다.
                val first = readFirst(cin)
                val server = open(host, port, first) ?: return client.close()
                pipe(client, cin, server.first, server.second)
            } else {
                val url = java.net.URI(parts[1])
                val host = url.host ?: return client.close()
                val port = if (url.port > 0) url.port else 80
                val path = (url.rawPath?.ifEmpty { "/" } ?: "/") + (url.rawQuery?.let { "?$it" } ?: "")
                val sb = StringBuilder(parts[0]).append(' ').append(path).append(" HTTP/1.1\r\n")
                for (l in lines.drop(1)) {
                    if (l.isEmpty() || l.startsWith("Proxy-", true) || l.startsWith("Connection:", true)) continue
                    sb.append(l).append("\r\n")
                }
                sb.append("Connection: close\r\n\r\n")
                // 본문이 있는 요청(POST)은 본문이 아직 [cin]에 있다: 서버는 본문을 받기 전에는 답하지 않으므로
                // AUTO의 "답을 기다려 보기"를 하면 매번 제한 시간(4초)을 채운다 (W21 H-3).
                val hasBody = lines.drop(1).any { l ->
                    l.startsWith("Transfer-Encoding:", true) ||
                        (l.startsWith("Content-Length:", true) && (l.substringAfter(':').trim().toLongOrNull() ?: 0L) > 0L)
                }
                val server = open(host, port, sb.toString().toByteArray(), waitReply = !hasBody) ?: return client.close()
                pipe(client, cin, server.first, server.second)
            }
        } catch (t: Throwable) {
            try { client.close() } catch (_: IOException) { }
        }
    }

    /** 대상에 연결하고 [first]를 방식대로 보낸다. AUTO는 직접 보낸 뒤 응답이 없으면 쪼개서 다시. */
    private fun open(host: String, port: Int, first: ByteArray, waitReply: Boolean = true): Pair<Socket, ByteArray?>? {
        val cfg = config
        if (cfg.mode == Mode.UPSTREAM) {
            val s = try { Upstream.connect(cfg.upstream.orEmpty(), host, port) { resolve(it) } } catch (e: IOException) {
                note("$host upstream-fail " + e.message); return null
            }
            s.getOutputStream().write(first); s.getOutputStream().flush()
            note("$host upstream")
            return s to null
        }
        val addrs = try { resolve(host) } catch (e: IOException) { note("$host dns-fail"); return null }
        if (cfg.mode == Mode.AUTO) {
            val s = connect(addrs, port) ?: run { note("$host connect-fail"); return null }
            if (!waitReply) {
                s.getOutputStream().write(first); s.getOutputStream().flush()
                note("$host auto-direct-body")
                return s to null
            }
            try {
                s.getOutputStream().write(first); s.getOutputStream().flush()
                s.soTimeout = AUTO_WAIT_MS
                val buf = ByteArray(16 * 1024)
                val n = s.getInputStream().read(buf)
                if (n > 0) { s.soTimeout = 0; note("$host auto-direct"); return s to buf.copyOf(n) }
            } catch (_: SocketTimeoutException) { } catch (_: IOException) { }
            try { s.close() } catch (_: IOException) { }
            val s2 = connect(addrs, port) ?: run { note("$host connect-fail"); return null }
            send(s2, first, Mode.SPLIT_TLSFRAG, cfg.n)
            note("$host auto-retry")
            return s2 to null
        }
        val s = connect(addrs, port) ?: run { note("$host connect-fail"); return null }
        send(s, first, cfg.mode, cfg.n)
        note("$host " + cfg.mode.name.lowercase())
        return s to null
    }

    private fun connect(addrs: List<InetAddress>, port: Int): Socket? {
        for (a in addrs.sortedBy { if (it is java.net.Inet4Address) 0 else 1 }) {
            val s = Socket()
            try {
                s.tcpNoDelay = true
                s.connect(InetSocketAddress(a, port), CONNECT_MS)
                return s
            } catch (_: IOException) { try { s.close() } catch (_: IOException) { } }
        }
        return null
    }

    private fun send(s: Socket, data: ByteArray, mode: Mode, n: Int) {
        val out = s.getOutputStream()
        var d = data
        if (mode == Mode.TLSFRAG) {
            // 레코드 쪼개기만: 기본은 앞 3바이트. 서버 이름 가운데에서 나누면 일부 망 장비가 연결을 끊었다(사전 시험).
            ProtectStrategy.tlsFrag(d, if (n > 0) n else 3)?.let { d = it }
        } else if (mode == Mode.SPLIT_TLSFRAG) {
            // 서버 이름 가운데에서 레코드를 나누고, 첫 TCP 조각은 1바이트만 보낸다.
            ProtectStrategy.tlsFrag(d, ProtectStrategy.fragPoint(d, 0))?.let { d = it }
        }
        if ((mode == Mode.SPLIT || mode == Mode.SPLIT_TLSFRAG) && d.size > 1) {
            val p = if (mode == Mode.SPLIT_TLSFRAG) 1 else ProtectStrategy.splitPoint(d, n)
            out.write(d, 0, p); out.flush()
            Thread.sleep(SPLIT_GAP_MS)
            out.write(d, p, d.size - p)
        } else out.write(d)
        out.flush()
    }

    private fun pipe(client: Socket, cin: InputStream, server: Socket, early: ByteArray?) {
        val sout = server.getOutputStream()
        val cout = client.getOutputStream()
        early?.let { cout.write(it); cout.flush() }
        val up = Thread({ copy(cin, sout); try { server.shutdownOutput() } catch (_: IOException) { } }, "protect-up")
        up.isDaemon = true; up.start()
        copy(server.getInputStream(), cout)
        try { client.close() } catch (_: IOException) { }
        try { server.close() } catch (_: IOException) { }
    }

    private fun copy(i: InputStream, o: OutputStream) {
        val b = ByteArray(32 * 1024)
        try { while (true) { val n = i.read(b); if (n < 0) break; o.write(b, 0, n); o.flush() } } catch (_: IOException) { }
    }

    private fun readFirst(i: InputStream): ByteArray {
        val b = ByteArray(16 * 1024)
        val n = i.read(b)
        if (n <= 0) return ByteArray(0)
        var d = b.copyOf(n)
        // ClientHello가 여러 TCP 조각으로 오면 레코드 끝까지 모은다.
        if (d.size >= 5 && d[0] == 0x16.toByte()) {
            val need = 5 + (((d[3].toInt() and 0xff) shl 8) or (d[4].toInt() and 0xff))
            val o = ByteArrayOutputStream().apply { write(d) }
            while (o.size() < need) { val m = i.read(b); if (m < 0) break; o.write(b, 0, m) }
            d = o.toByteArray()
        }
        return d
    }

    private fun readHead(i: InputStream): String? {
        val o = ByteArrayOutputStream()
        var state = 0
        while (o.size() < 32 * 1024) {
            val c = i.read(); if (c < 0) return null
            o.write(c)
            state = when {
                c == '\r'.code && (state == 0 || state == 2) -> state + 1
                c == '\n'.code && (state == 1 || state == 3) -> state + 1
                else -> 0
            }
            if (state == 4) return String(o.toByteArray(), Charsets.ISO_8859_1).trimEnd()
        }
        return null
    }

    private fun hostPort(s: String, def: Int): Pair<String, Int> {
        if (s.startsWith("[")) {
            val h = s.substringBefore(']') + "]"
            return h to (s.substringAfter("]:", "").toIntOrNull() ?: def)
        }
        val i = s.lastIndexOf(':')
        return if (i > 0) s.substring(0, i) to (s.substring(i + 1).toIntOrNull() ?: def) else s to def
    }

    companion object {
        const val REALM = "orbit-protect"
        const val DEFAULT_DOH = "https://dns.google/dns-query"
        const val CONNECT_MS = 8000
        const val AUTO_WAIT_MS = 4000
        const val SPLIT_GAP_MS = 5L
        const val TAG = "OrbitProtect"
    }
}
