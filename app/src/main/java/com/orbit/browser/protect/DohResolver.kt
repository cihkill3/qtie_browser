package com.orbit.browser.protect

import android.util.Base64
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

/** RFC 8484 DNS over HTTPS (GET, application/dns-message). A·AAAA만, TTL 동안 캐시. */
class DohResolver(private val endpoint: String) {

    private class Entry(val addrs: List<InetAddress>, val until: Long)
    private val cache = ConcurrentHashMap<String, Entry>()

    fun resolve(host: String): List<InetAddress> {
        literal(host)?.let { return listOf(it) }
        val now = System.currentTimeMillis()
        cache[host]?.takeIf { it.until > now }?.let { return it.addrs }
        val a = query(host, 1)
        val all = (a.first + if (a.first.isEmpty()) query(host, 28).first else emptyList())
        if (all.isEmpty()) throw java.net.UnknownHostException(host)
        cache[host] = Entry(all, now + a.second.coerceIn(60, 3600) * 1000L)
        return all
    }

    private fun query(host: String, type: Int): Pair<List<InetAddress>, Int> {
        val q = build(host, type)
        val url = URL(endpoint + (if ('?' in endpoint) "&" else "?") + "dns=" +
            Base64.encodeToString(q, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP))
        val c = url.openConnection() as HttpURLConnection
        c.connectTimeout = 5000; c.readTimeout = 5000
        c.setRequestProperty("Accept", "application/dns-message")
        try {
            if (c.responseCode != 200) throw java.io.IOException("doh " + c.responseCode)
            return parse(c.inputStream.readBytes(), type)
        } finally { c.disconnect() }
    }

    companion object {
        fun literal(host: String): InetAddress? {
            val h = host.removePrefix("[").removeSuffix("]")
            val v4 = Regex("""^\d{1,3}(\.\d{1,3}){3}$""")
            return if (v4.matches(h) || (':' in h && h.all { it.isLetterOrDigit() || it == ':' || it == '.' }))
                InetAddress.getByName(h) else null
        }

        fun build(host: String, type: Int): ByteArray {
            val o = ByteArrayOutputStream()
            o.write(byteArrayOf(0, 0, 1, 0, 0, 1, 0, 0, 0, 0, 0, 0)) // id 0, RD, 1 question
            for (label in host.trimEnd('.').split('.')) {
                val b = label.toByteArray(Charsets.US_ASCII); o.write(b.size); o.write(b)
            }
            o.write(0); o.write(0); o.write(type); o.write(0); o.write(1)
            return o.toByteArray()
        }

        /**
         * 응답에서 [type] 레코드 주소들과 최소 TTL.
         * 잘렸거나 깨진 응답은 IOException으로 알린다(W21 H-1: 배열 범위 예외가 그대로 나가 호출 쪽의
         * "dns-fail" 처리를 건너뛰었다).
         */
        fun parse(r: ByteArray, type: Int): Pair<List<InetAddress>, Int> = try {
            parseChecked(r, type)
        } catch (e: IndexOutOfBoundsException) {
            throw java.io.IOException("malformed dns response", e)
        } catch (e: IllegalArgumentException) {
            throw java.io.IOException("malformed dns response", e)
        }

        private fun parseChecked(r: ByteArray, type: Int): Pair<List<InetAddress>, Int> {
            fun u16(i: Int) = ((r[i].toInt() and 0xff) shl 8) or (r[i + 1].toInt() and 0xff)
            fun skipName(start: Int): Int {
                var p = start
                // 이름 하나는 255바이트를 넘지 못한다: 마디 수에 상한을 둔다
                repeat(128) {
                    val l = r[p].toInt() and 0xff
                    if (l == 0) return p + 1
                    if (l and 0xc0 == 0xc0) return p + 2
                    p += 1 + l
                }
                throw java.io.IOException("dns name too long")
            }
            val qd = u16(4); val an = u16(6)
            var p = 12
            repeat(qd) { p = skipName(p) + 4 }
            val out = ArrayList<InetAddress>(); var ttl = Int.MAX_VALUE
            repeat(an) {
                p = skipName(p)
                val t = u16(p); val rdl = u16(p + 8)
                val tt = ((u16(p + 4) shl 16) or u16(p + 6))
                val d = p + 10
                if (d + rdl > r.size) throw java.io.IOException("truncated dns response")
                if (t == type && ((t == 1 && rdl == 4) || (t == 28 && rdl == 16))) {
                    out += InetAddress.getByAddress(r.copyOfRange(d, d + rdl)); ttl = minOf(ttl, tt)
                }
                p = d + rdl
            }
            return out to (if (ttl == Int.MAX_VALUE) 300 else ttl)
        }
    }
}
