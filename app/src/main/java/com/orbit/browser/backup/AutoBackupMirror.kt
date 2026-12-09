package com.orbit.browser.backup

import android.content.Context
import android.util.Log
import com.orbit.browser.BuildConfig
import com.orbit.browser.data.BrowserDb
import com.orbit.browser.data.Prefs
import com.orbit.browser.data.store.BookmarkNode
import com.orbit.browser.data.store.LocalItem
import java.io.File
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Android 자동 백업·기기 이전에 북마크와 로컬 페이지 항목을 싣기 위한 사본 (W35, 명세 9.4).
 *
 * 북마크와 로컬 페이지 항목은 방문 기록·탭과 같은 DB 파일(orbit.db)에 있어 백업 규칙으로 따로 고를 수 없다.
 * 그래서 두 가지만 백업 파일과 같은 형식(9.1)으로 `files/autobackup/library.json`에 적어 두고, 백업 규칙
 * (res/xml/backup_rules.xml, data_extraction_rules.xml)에는 이 파일만 더한다. 방문 기록·열린 탭·쿠키는 여전히 빠진다.
 *
 * - 쓰기: 앱 전체가 화면에서 가려질 때([refresh]). 내용이 그대로면 다시 쓰지 않는다.
 * - 복원: 사본은 있는데 이 설치가 쓴 것이 아니면(표시는 백업되지 않는 orbit_session.xml에 둔다) Android가 다른 설치의
 *   사본을 되돌려 놓은 것이다. 첫 실행 때 한 번 가져온다([restoreIfNeeded]). 가져오기는 백업 파일과 같은 검사
 *   (BackupValidator)를 거치므로 DB 구조가 달라져도 형식 판(schemaVersion)만 맞으면 된다.
 */
object AutoBackupMirror {
    private const val TAG = "OrbitMirror"
    const val DIR = "autobackup"
    const val FILE = "library.json"

    fun file(context: Context): File = File(File(context.filesDir, DIR), FILE)

    /** 사본 파일이 있는데 이 설치가 쓴 것이 아니면 가져온다. */
    internal fun shouldRestore(fileExists: Boolean, ownedHere: Boolean): Boolean = fileExists && !ownedHere

    /** 내용이 같으면 다시 쓰지 않으려고 보는 값. 내보낸 시각은 넣지 않는다. */
    internal fun fingerprint(local: List<LocalItem>, bookmarks: List<BookmarkNode>): String {
        val md = MessageDigest.getInstance("SHA-256")
        md.update(local.toString().toByteArray(Charsets.UTF_8))
        md.update(0)
        md.update(bookmarks.toString().toByteArray(Charsets.UTF_8))
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    fun needsRestore(context: Context, prefs: Prefs): Boolean = shouldRestore(file(context).isFile, prefs.mirrorOwned)

    /**
     * 되돌려진 사본을 가져온다. 이미 항목이 있는 쪽(북마크, 로컬 페이지)은 건드리지 않는다.
     * 성공하든 실패하든 한 번만 한다(읽지 못하는 사본을 실행 때마다 다시 읽지 않는다).
     */
    @Synchronized
    fun restoreIfNeeded(context: Context, prefs: Prefs, db: BrowserDb): String {
        val f = file(context)
        if (!shouldRestore(f.isFile, prefs.mirrorOwned)) return "skip"
        val result = try {
            val svc = BackupService.create(context, prefs, db.localItemStore, db.bookmarkStore, BuildConfig.VERSION_NAME)
            val preview = svc.inspectText(f.readText(Charsets.UTF_8))
            val want = HashSet<BackupCategory>()
            if (db.localItemStore.all().isEmpty()) want += BackupCategory.LOCAL_ITEMS
            if (db.bookmarkStore.all().isEmpty()) want += BackupCategory.BOOKMARKS
            val applied = svc.apply(preview, want).applied
            // 로컬 페이지 항목을 되돌렸으면 새 설치용 기본 항목은 넣지 않는다
            if (BackupCategory.LOCAL_ITEMS in applied) prefs.seedLocalPending = false
            "restored " + applied.map { it.key }.sorted().joinToString(",") +
                " local=" + (preview.data.localItems?.size ?: 0) + " bookmarks=" + (preview.data.bookmarks?.size ?: 0)
        } catch (t: Throwable) {
            "failed " + t.javaClass.simpleName
        }
        prefs.mirrorOwned = true
        prefs.mirrorHash = ""
        Log.i(TAG, result)
        return result
    }

    /** 지금의 북마크·로컬 페이지 항목으로 사본을 맞춘다. 작업 스레드에서 부른다. */
    @Synchronized
    fun refresh(context: Context, prefs: Prefs, db: BrowserDb, nowMs: Long = System.currentTimeMillis()): String {
        val f = file(context)
        // 되돌려진 사본을 아직 가져오지 않았으면 덮어쓰지 않는다
        if (shouldRestore(f.isFile, prefs.mirrorOwned)) return "pending-restore"
        val local = db.localItemStore.all()
        val bookmarks = db.bookmarkStore.all()
        val fp = fingerprint(local, bookmarks)
        if (f.isFile && prefs.mirrorOwned && prefs.mirrorHash == fp) return "same"
        val iso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(nowMs))
        val text = BackupCodec.encode(BackupData(localItems = local, bookmarks = bookmarks), BuildConfig.VERSION_NAME, iso)
        val dir = f.parentFile ?: return "failed"
        dir.mkdirs()
        val tmp = File(dir, "$FILE.tmp")
        tmp.writeText(text, Charsets.UTF_8)
        if (!tmp.renameTo(f)) { f.delete(); if (!tmp.renameTo(f)) return "failed" }
        prefs.mirrorOwned = true
        prefs.mirrorHash = fp
        return "written " + f.length()
    }
}
