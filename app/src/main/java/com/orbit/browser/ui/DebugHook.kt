package com.orbit.browser.ui

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.util.Log
import androidx.core.content.ContextCompat
import com.orbit.browser.BuildConfig
import com.orbit.browser.browser.command.Command
import org.json.JSONArray
import org.json.JSONObject

/**
 * 인수 시험 자동화용 통로 (VERIFY, debug 빌드에서만 등록).
 *
 *   adb shell am broadcast -a <패키지>.DEBUG --es cmd NEW_TAB      명령 실행 → logcat "OrbitDbg: cmd NEW_TAB=true"
 *   adb shell am broadcast -a <패키지>.DEBUG --es state 1          상태 JSON → logcat "OrbitDbg: state {...}"
 *   adb shell am broadcast -a <패키지>.DEBUG --es select <탭 id>   탭 선택 → "select <id>=true ms=<첫 화면까지>"
 *   adb shell am broadcast -a <패키지>.DEBUG --es close <탭 id>    탭 닫기
 *   adb shell am broadcast -a <패키지>.DEBUG --es load <주소>      현재 탭에서 열기
 *
 * release 빌드에는 등록하지 않는다.
 */
class DebugHook(
    private val run: (Command) -> Boolean,
    private val select: (Long) -> Boolean,
    private val state: () -> JSONObject,
    private val close: (Long) -> Boolean = { false },
    private val load: (String) -> Boolean = { false },
    /** 나머지 키(pref, backup, restore, update, blocks, rules, allow) 처리. 결과 한 줄을 돌려준다(비동기면 null, 직접 기록). */
    private val extra: (String, String) -> String? = { _, _ -> null },
) {
    private var receiver: BroadcastReceiver? = null

    fun register(context: Context) {
        if (!BuildConfig.DEBUG || receiver != null) return
        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                try {
                    i.getStringExtra("cmd")?.let { id ->
                        val cmd = Command.fromId(id)
                        val ok = cmd != null && run(cmd)
                        Log.i(TAG, "cmd $id=$ok")
                    }
                    i.getStringExtra("select")?.toLongOrNull()?.let { id ->
                        // 선택부터 다음 두 번째 프레임까지 (첫 화면이 그려진 뒤).
                        val t0 = android.os.SystemClock.elapsedRealtimeNanos()
                        val ok = select(id)
                        android.view.Choreographer.getInstance().postFrameCallback {
                            android.view.Choreographer.getInstance().postFrameCallback {
                                val ms = (android.os.SystemClock.elapsedRealtimeNanos() - t0) / 1_000_000.0
                                Log.i(TAG, "select $id=$ok ms=" + String.format(java.util.Locale.US, "%.1f", ms))
                            }
                        }
                    }
                    i.getStringExtra("close")?.toLongOrNull()?.let { Log.i(TAG, "close $it=${close(it)}") }
                    i.getStringExtra("load")?.let { Log.i(TAG, "load=${load(it)}") }
                    for (k in EXTRA_KEYS) i.getStringExtra(k)?.let { v -> extra(k, v)?.let { Log.i(TAG, "$k $it") } }
                    // logcat 한 줄은 약 4KB에서 잘린다: 상태는 파일로 쓰고 경로만 남긴다.
                    if (i.hasExtra("state")) {
                        val f = java.io.File(c.filesDir, "dbg_state.json")
                        f.writeText(state().toString())
                        Log.i(TAG, "state @" + f.name)
                    }
                } catch (t: Throwable) {
                    Log.w(TAG, "error ${t.message}", t)
                }
            }
        }
        ContextCompat.registerReceiver(
            context, r, IntentFilter(context.packageName + ".DEBUG"), ContextCompat.RECEIVER_EXPORTED
        )
        receiver = r
    }

    fun unregister(context: Context) {
        receiver?.let { try { context.unregisterReceiver(it) } catch (_: Throwable) { } }
        receiver = null
    }

    companion object {
        const val TAG = "OrbitDbg"
        val EXTRA_KEYS = listOf("mirror", "hffallback", "dsmetered", "hfmap", "pref", "backup", "restore", "inspect", "update", "blocks", "rules", "allow", "webapp", "lists", "scriptlets", "cosmetic", "textzoom", "crash", "blockedlist", "protect", "spa", "dl", "js", "gesture")

        /** "이름=값"을 Prefs의 자바 setter로 넣는다(타입은 setter에 맞춤). */
        fun setPref(target: Any, spec: String): String {
            val k = spec.substringBefore('='); val v = spec.substringAfter('=', "")
            val name = "set" + k.replaceFirstChar { it.uppercase() }
            val m = target.javaClass.methods.firstOrNull { it.name == name && it.parameterTypes.size == 1 } ?: return "$k=NO_SETTER"
            val arg: Any = when (m.parameterTypes[0]) {
                Int::class.javaPrimitiveType -> v.toInt()
                Long::class.javaPrimitiveType -> v.toLong()
                Boolean::class.javaPrimitiveType -> v.toBoolean()
                java.util.List::class.java -> v.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                else -> v
            }
            m.invoke(target, arg)
            return "$k=ok"
        }
        fun arr(xs: Iterable<Any?>): JSONArray = JSONArray().also { a -> xs.forEach { a.put(it) } }
    }
}
