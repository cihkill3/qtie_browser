package com.orbit.browser.browser.download

import android.content.Context
import android.util.Log
import com.orbit.browser.BuildConfig
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.OutputStream
import java.util.concurrent.Executors

/**
 * 앱이 먼저 받아 쥐고 있는 다운로드 응답 (W20-5).
 *
 * 응답 헤더까지 받은 상태에서 만들어지고, 사용자가 확인창에서 고를 때까지 본문을 임시 파일에 받아 둔다
 * (서버가 기다리다 끊지 않게). [accept]면 공용 Download 폴더로 옮겨 이어 받고, [cancel]이면 연결을 끊고 버린다.
 * 주소를 다시 요청하지 않으므로 한 번만 쓸 수 있는 주소도 받을 수 있다.
 */
class HeldDownload internal constructor(
    private val app: Context,
    /** 페이지가 요청한 주소. */
    val url: String,
    /** 리다이렉트를 따라간 뒤 파일이 온 주소. */
    val finalUrl: String,
    val name: String,
    val mime: String?,
    val total: Long,
    val host: String,
    val incognito: Boolean,
    val referer: String?,
    val userAgent: String?,
    private val resp: HttpResp,
) {
    private val lock = Object()
    private var decision = PENDING
    @Volatile private var canceled = false

    /** 사용자가 받기로 했다. */
    fun accept() = decide(ACCEPTED)

    /** 받지 않는다(확인창 취소, 화면이 사라짐). */
    fun cancel() {
        if (decide(REJECTED)) resp.close()
    }

    private fun decide(d: Int): Boolean = synchronized(lock) {
        if (decision != PENDING) return false
        decision = d
        lock.notifyAll()
        true
    }

    private fun current(): Int = synchronized(lock) { decision }

    /** 결정을 기다린다. 너무 오래 답이 없으면 버린다. */
    private fun await(deadline: Long): Int = synchronized(lock) {
        while (decision == PENDING) {
            val left = deadline - System.currentTimeMillis()
            if (left <= 0) { decision = REJECTED; break }
            lock.wait(left)
        }
        decision
    }

    internal fun start() = pool.execute {
        // 작업 스레드의 예외가 앱을 끝내지 않게 한다
        try { run() } catch (t: Throwable) { Log.w(TAG, "held download: " + t); resp.close() }
    }

    private fun run() {
        val dir = File(app.cacheDir, "dl-hold").apply { mkdirs() }
        val tmp = File.createTempFile("held", ".part", dir)
        var out: OutputStream? = null
        var sink: Downloads.PageSink? = null
        val deadline = System.currentTimeMillis() + DECIDE_MS
        var buffered = 0L

        /** 확인을 받은 뒤: 기록을 만들고 임시 파일에 받아 둔 앞부분을 옮긴다. */
        fun promote(): Downloads.PageSink? {
            try { out?.close() } catch (_: Throwable) { }
            out = null
            val s = Downloads.openPageSink(app, name, mime, total, host, incognito, url = url, referer = referer, userAgent = userAgent) {
                canceled = true
                resp.close()
            } ?: return null
            try {
                val buf = ByteArray(64 * 1024)
                FileInputStream(tmp).use { i ->
                    while (true) { val n = i.read(buf); if (n < 0) break; s.write(buf, 0, n) }
                }
            } catch (t: Throwable) { s.fail("file"); return null }
            tmp.delete()
            return s
        }

        try {
            out = FileOutputStream(tmp)
            val input = resp.body
            val buf = ByteArray(64 * 1024)
            while (true) {
                var d = current()
                // 답이 없는데 받아 둔 것이 너무 크면 더 받지 않고 기다린다
                if (d == PENDING && buffered >= MAX_PENDING) d = await(deadline)
                if (d == REJECTED) return
                if (d == ACCEPTED && sink == null) sink = promote() ?: return
                val n = input.read(buf)
                if (n < 0) break
                val s = sink
                if (s != null) s.write(buf, 0, n) else { out!!.write(buf, 0, n); buffered += n }
            }
            if (sink == null) {
                if (await(deadline) != ACCEPTED) return
                sink = promote() ?: return
            }
            sink!!.finish()
        } catch (t: Throwable) {
            if (BuildConfig.DEBUG) Log.i(TAG, "held download failed: " + t)
            val s = sink
            when {
                s != null -> s.fail(if (canceled) "canceled" else "network")
                // 확인 전에 끊겼다: 받기로 하면 실패로 남긴다
                current() != REJECTED && await(deadline) == ACCEPTED ->
                    Downloads.noteFailed(app, name, mime, host, incognito, "network", url = url, referer = referer, userAgent = userAgent)
            }
        } finally {
            try { out?.close() } catch (_: Throwable) { }
            tmp.delete()
            resp.close()
        }
    }

    private companion object {
        const val TAG = "OrbitDl"
        const val PENDING = 0
        const val ACCEPTED = 1
        const val REJECTED = 2
        const val DECIDE_MS = 5 * 60_000L
        const val MAX_PENDING = 64L * 1024 * 1024
        val pool = Executors.newCachedThreadPool { r -> Thread(r, "dl-hold").apply { isDaemon = true } }
    }
}
