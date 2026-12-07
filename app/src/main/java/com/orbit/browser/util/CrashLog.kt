package com.orbit.browser.util

import android.content.Context
import android.os.Build
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 잡히지 않은 예외를 files/crash.txt에 남긴다 (W11). 휴대폰이 adb에 연결돼 있지 않아도 다음 실행에서
 * 설정 화면으로 보거나 공유할 수 있다. 최근 것이 위, 최대 [MAX_BYTES].
 */
object CrashLog {
    private const val FILE = "crash.txt"
    private const val MAX_BYTES = 64 * 1024

    fun install(ctx: Context) {
        val app = ctx.applicationContext
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try { write(app, t, e) } catch (_: Throwable) { }
            prev?.uncaughtException(t, e)
        }
    }

    fun file(ctx: Context): File = File(ctx.filesDir, FILE)

    fun read(ctx: Context): String? = file(ctx).takeIf { it.isFile && it.length() > 0 }?.readText()

    fun clear(ctx: Context) { file(ctx).delete() }

    /** 앱을 죽이지는 않았지만 남겨 둘 예외(예: startForeground 실패). '마지막 충돌 기록'으로 공유된다. */
    fun warn(ctx: Context, e: Throwable) {
        try { write(ctx, Thread.currentThread(), e) } catch (_: Throwable) {}
    }

    internal fun format(t: Thread, e: Throwable, version: String, now: Long): String {
        val sw = StringWriter()
        e.printStackTrace(PrintWriter(sw))
        val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(now))
        return "=== $time · $version · Android ${Build.VERSION.RELEASE} (${Build.MODEL}) · thread ${t.name}\n$sw\n"
    }

    private fun write(ctx: Context, t: Thread, e: Throwable) {
        val version = runCatching {
            ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName
        }.getOrNull() ?: "?"
        val f = file(ctx)
        val old = if (f.isFile) f.readText() else ""
        val next = (format(t, e, version, System.currentTimeMillis()) + old).take(MAX_BYTES)
        val tmp = File(f.parentFile, "$FILE.tmp")
        tmp.writeText(next)
        tmp.renameTo(f)
    }
}
