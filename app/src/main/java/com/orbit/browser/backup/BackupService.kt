package com.orbit.browser.backup

import android.content.Context
import android.net.Uri
import androidx.annotation.WorkerThread
import com.orbit.browser.data.Prefs
import com.orbit.browser.data.store.BookmarkStore
import com.orbit.browser.data.store.LocalItemStore
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** 설정·사이트 정책·구독처럼 Prefs에 있는 범주를 읽고 쓰는 통로. 시험에서는 가짜로 바꾼다. */
interface BackupSettingsPort {
    /** 백업에 넣을 설정. 쿠키·비밀번호·서명 키 같은 값은 넣지 않는다. */
    fun readSettings(): Map<String, Any?>
    /** 받은 키만 바꾼다. 모르는 키는 무시한다. */
    fun writeSettings(values: Map<String, Any?>)
    fun readSitePolicies(): List<SitePolicy>
    /** 사이트 정책(siteOverrides + allowlist)을 통째로 바꾼다. */
    fun writeSitePolicies(policies: List<SitePolicy>)
    fun readSubscriptions(): SubscriptionData
    /** 목록만 저장한다. 내려받기·컴파일·엔진 교체는 호출한 쪽이 한다(9.2-5). */
    fun writeSubscriptions(s: SubscriptionData)
}

/** 파일 입출력 통로. 실제로는 SAF Uri. */
interface BackupIo {
    @Throws(IOException::class) fun openInput(uri: Uri): InputStream
    @Throws(IOException::class) fun openOutput(uri: Uri): OutputStream
}

class ContentResolverIo(private val context: Context) : BackupIo {
    override fun openInput(uri: Uri): InputStream =
        context.contentResolver.openInputStream(uri) ?: throw IOException("cannot open input")

    override fun openOutput(uri: Uri): OutputStream =
        context.contentResolver.openOutputStream(uri, "wt") ?: throw IOException("cannot open output")
}

/** [BackupService.apply] 결과. [needsFilterRebuild]가 true면 호출한 쪽이 목록을 내려받아 컴파일하고 엔진을 바꾼다. */
data class ApplyResult(val applied: Set<BackupCategory>, val needsFilterRebuild: Boolean)

/**
 * 백업 내보내기·가져오기 (명세 9장). 모든 메서드는 작업 스레드에서 부른다.
 * 가져오기는 `inspect`로 미리보기를 받고, 사용자가 고른 범주로 `apply`를 부르는 두 단계다.
 */
class BackupService(
    private val io: BackupIo,
    private val localItems: LocalItemStore,
    private val bookmarks: BookmarkStore,
    private val settings: BackupSettingsPort,
    private val appVersion: String,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** 현재 데이터 전체를 백업 파일 글로 만든다. 방문 기록, 탭 세션, 쿠키, 시크릿 데이터는 넣지 않는다. */
    @WorkerThread
    fun exportToString(): String {
        val data = BackupData(
            settings = settings.readSettings(),
            localItems = localItems.all(),
            bookmarks = bookmarks.all(),
            sitePolicies = settings.readSitePolicies(),
            subscriptions = settings.readSubscriptions(),
        )
        return BackupCodec.encode(data, appVersion, isoUtc(clock()))
    }

    @WorkerThread
    fun export(uri: Uri) {
        val bytes = exportToString().toByteArray(Charsets.UTF_8)
        try {
            io.openOutput(uri).use { it.write(bytes); it.flush() }
        } catch (e: IOException) {
            throw BackupException(BackupError.IO, "write failed", e)
        }
    }

    @WorkerThread
    fun inspect(uri: Uri): ImportPreview = inspectText(readText(uri))

    /** 파일 글을 검사한다. 백업 파일이면 9.1 형식, `<tfaddon>` 줄이 있으면 Mod 파일로 본다. */
    fun inspectText(text: String): ImportPreview {
        val trimmed = text.trimStart('\uFEFF', ' ', '\n', '\r', '\t')
        return if (!trimmed.startsWith("{") && ModImporter.looksLikeMod(text)) ModImporter.parse(text)
        else BackupValidator.validate(BackupCodec.decode(text))
    }

    /**
     * 고른 범주를 통째로 바꾼다. 도중에 실패하면 이미 바꾼 범주를 적용 전 상태로 되돌리고 예외를 던진다.
     * 미리보기에 없는 범주는 고를 수 없다(무시).
     */
    @WorkerThread
    fun apply(preview: ImportPreview, categories: Set<BackupCategory>): ApplyResult {
        val chosen = BackupCategory.entries.filter { it in categories && it in preview.categories }
        val d = preview.data
        val before = snapshot(chosen)
        val done = ArrayList<BackupCategory>()
        try {
            for (c in chosen) {
                restore(c, d)
                done += c
            }
        } catch (t: Throwable) {
            val failed = rollback(done.asReversed() + listOfNotNull(chosen.getOrNull(done.size)), before)
            val msg = if (failed) "apply failed and rollback incomplete" else "apply failed, previous state restored"
            throw BackupException(BackupError.IO, msg, t)
        }
        return ApplyResult(done.toSet(), BackupCategory.SUBSCRIPTIONS in done)
    }

    private fun snapshot(cs: List<BackupCategory>): BackupData = BackupData(
        settings = if (BackupCategory.SETTINGS in cs) settings.readSettings() else null,
        localItems = if (BackupCategory.LOCAL_ITEMS in cs) localItems.all() else null,
        bookmarks = if (BackupCategory.BOOKMARKS in cs) bookmarks.all() else null,
        sitePolicies = if (BackupCategory.SITE_POLICIES in cs) settings.readSitePolicies() else null,
        subscriptions = if (BackupCategory.SUBSCRIPTIONS in cs) settings.readSubscriptions() else null,
    )

    private fun restore(c: BackupCategory, d: BackupData) {
        when (c) {
            BackupCategory.SETTINGS -> settings.writeSettings(d.settings ?: return)
            BackupCategory.LOCAL_ITEMS -> localItems.replaceAll(d.localItems ?: return)
            BackupCategory.BOOKMARKS -> bookmarks.replaceAll(d.bookmarks ?: return)
            BackupCategory.SITE_POLICIES -> settings.writeSitePolicies(d.sitePolicies ?: return)
            BackupCategory.SUBSCRIPTIONS -> settings.writeSubscriptions(d.subscriptions ?: return)
        }
    }

    /** 되돌리다 또 실패한 범주가 있으면 true. */
    private fun rollback(cs: List<BackupCategory>, before: BackupData): Boolean {
        var failed = false
        for (c in cs) {
            try { restore(c, before) } catch (_: Throwable) { failed = true }
        }
        return failed
    }

    private fun readText(uri: Uri): String {
        try {
            io.openInput(uri).use { ins ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                while (true) {
                    val n = ins.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    // 한도보다 크면 끝까지 읽지 않는다
                    if (out.size() > BackupLimits.MAX_FILE_BYTES) throw BackupException(BackupError.TOO_LARGE, "file too large")
                }
                return out.toString(Charsets.UTF_8.name())
            }
        } catch (e: IOException) {
            throw BackupException(BackupError.IO, "read failed", e)
        }
    }

    private fun isoUtc(ms: Long): String =
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(ms))

    companion object {
        /** 화면 쪽 편의: Prefs와 ContentResolver로 서비스를 만든다. */
        fun create(
            context: Context, prefs: Prefs, localItems: LocalItemStore, bookmarks: BookmarkStore, appVersion: String,
        ) = BackupService(ContentResolverIo(context), localItems, bookmarks, PrefsBackupPort(context, prefs), appVersion)
    }
}
