package com.orbit.browser.browser.download

import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import android.util.Log
import android.webkit.CookieManager
import androidx.core.content.ContextCompat
import com.orbit.browser.R
import com.orbit.browser.browser.DownloadPolicy
import com.orbit.browser.browser.IncognitoProfiles
import java.io.OutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * 다운로드 시작·기록·파일 작업을 한곳에 모은 창구 (W20).
 *
 * - http(s) GET: 시스템 DownloadManager (탭의 쿠키·Referer·User-Agent를 넘긴다). 백그라운드에서도 이어지고 알림이 뜬다.
 * - blob:, POST 폼 응답: 페이지 안에서 다시 받아 넘겨 준 바이트를 MediaStore(공용 Download 폴더)에 쓴다 ([PageDownloads]).
 * - data: 주소를 풀어 MediaStore에 쓴다.
 * - 앱이 먼저 받아 쥔 응답([HeldDownload], W20-5): 다운로드일 것 같은 요청은 앱이 직접 보내고, 파일이면 그대로 MediaStore에 쓴다.
 * 저장소 권한은 쓰지 않는다(명세 5.6).
 */
object Downloads {
    private const val TAG = "OrbitDl"

    /** 파일 쓰기·시스템 다운로드 조회용. 한 줄로 순서를 지킨다. */
    val io: ExecutorService = Executors.newSingleThreadExecutor()

    fun store(context: Context): DownloadStore = DownloadStore.get(context)

    sealed class Result {
        data class Started(val record: DownloadRecord) : Result()
        data class Failed(val reason: String) : Result()
    }

    // ------------------------------------------------------------------ 앱 시작

    private var receiver: BroadcastReceiver? = null

    /** 앱 시작 때 한 번: 시스템 다운로드가 끝났다는 알림을 받아 기록을 맞춘다. */
    fun init(context: Context) {
        val app = context.applicationContext
        if (receiver != null) return
        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) { refreshAsync(app) }
        }
        try {
            ContextCompat.registerReceiver(
                app, r, IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE), ContextCompat.RECEIVER_EXPORTED
            )
            receiver = r
        } catch (t: Throwable) {
            Log.w(TAG, "완료 알림을 등록하지 못함: ${t.message}")
        }
        io.execute {
            val st = store(app)
            if (st.fresh) importSystem(app, st)
            refresh(app)
            sweepLeftovers(app)
        }
    }

    /** 이 기능이 생기기 전에 시스템 다운로드로 받은 것을 목록에 한 번 가져온다. */
    private fun importSystem(context: Context, st: DownloadStore) {
        try {
            val dm = dm(context)
            val rows = ArrayList<DownloadRecord>()
            dm.query(DownloadManager.Query().setFilterByStatus(DownloadManager.STATUS_SUCCESSFUL))?.use { c ->
                val iId = c.getColumnIndex(DownloadManager.COLUMN_ID)
                val iTitle = c.getColumnIndex(DownloadManager.COLUMN_TITLE)
                val iUri = c.getColumnIndex(DownloadManager.COLUMN_URI)
                val iLocal = c.getColumnIndex(DownloadManager.COLUMN_LOCAL_URI)
                val iMime = c.getColumnIndex(DownloadManager.COLUMN_MEDIA_TYPE)
                val iSize = c.getColumnIndex(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)
                val iTime = c.getColumnIndex(DownloadManager.COLUMN_LAST_MODIFIED_TIMESTAMP)
                while (c.moveToNext() && rows.size < 100) {
                    val url = c.getString(iUri).orEmpty()
                    val name = c.getString(iLocal)?.let { Uri.parse(it).lastPathSegment } ?: c.getString(iTitle) ?: continue
                    val size = c.getLong(iSize)
                    rows.add(DownloadRecord(
                        id = 0, name = name, url = url, host = hostOf(url), mime = c.getString(iMime), total = size, received = size,
                        startedAt = c.getLong(iTime), status = DownloadRecord.Status.DONE, kind = DownloadRecord.Kind.SYSTEM, dmId = c.getLong(iId),
                    ))
                }
            }
            for (r in rows.sortedBy { it.startedAt }) st.add { id -> r.copy(id = id) }
        } catch (t: Throwable) {
            Log.w(TAG, "예전 다운로드를 가져오지 못함: ${t.message}")
        }
    }

    // ------------------------------------------------------------------ 시스템 다운로드 (http GET)

    fun enqueueHttp(
        context: Context,
        url: String,
        userAgent: String?,
        contentDisposition: String?,
        mimeType: String?,
        cookies: String?,
        referer: String?,
        incognito: Boolean,
        nameOverride: String? = null,
    ): Result {
        val name = nameOverride ?: DownloadPolicy.fileName(url, contentDisposition, mimeType)
        return try {
            val request = DownloadManager.Request(Uri.parse(url)).apply {
                if (!mimeType.isNullOrBlank()) setMimeType(mimeType)
                setTitle(name)
                userAgent?.let { addRequestHeader("User-Agent", it) }
                if (!cookies.isNullOrBlank()) addRequestHeader("Cookie", cookies)
                if (!referer.isNullOrBlank()) addRequestHeader("Referer", referer)
                setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name)
            }
            val id = dm(context).enqueue(request)
            if (id < 0) return Result.Failed("enqueue returned $id")
            val rec = store(context).add { rid ->
                DownloadRecord(
                    id = rid, name = name, url = url, host = hostOf(url), mime = mimeType?.takeIf { it.isNotBlank() },
                    total = -1, received = 0, startedAt = System.currentTimeMillis(), status = DownloadRecord.Status.RUNNING,
                    kind = DownloadRecord.Kind.SYSTEM, dmId = id, referer = referer, userAgent = userAgent, incognito = incognito,
                    // 시스템 다운로드는 공용 폴더에만 받을 수 있다: 다 받은 뒤 고른 폴더로 옮긴다 (W31)
                    dest = DownloadDir.tree(context)?.toString(),
                )
            }
            Result.Started(rec)
        } catch (e: Exception) {
            Result.Failed(e.message ?: "error")
        }
    }

    /**
     * 시스템이 공용 Download에 받은 파일을 사용자가 고른 폴더로 옮긴다 (W31). [io] 스레드에서.
     * 옮기지 못하면(권한이 사라짐, 공간 부족) null: 파일은 Download에 그대로 둔다.
     */
    private fun moveToTree(context: Context, dm: DownloadManager, dmId: Long, tree: Uri, name: String): Pair<Uri, String?>? {
        val doc = try { DownloadDir.create(context, tree, name) } catch (t: Throwable) { Log.w(TAG, "고른 폴더에 파일을 만들지 못함: ${t.message}"); null }
            ?: return null
        return try {
            dm.openDownloadedFile(dmId).use { pfd ->
                java.io.FileInputStream(pfd.fileDescriptor).use { input ->
                    (context.contentResolver.openOutputStream(doc) ?: throw IllegalStateException("open")).use { out -> input.copyTo(out, 64 * 1024) }
                }
            }
            try { dm.remove(dmId) } catch (_: Throwable) { }
            if (com.orbit.browser.BuildConfig.DEBUG) Log.i(TAG, "moved to tree: $name")
            doc to DownloadDir.displayName(context, doc)
        } catch (t: Throwable) {
            Log.w(TAG, "고른 폴더로 옮기지 못함: ${t.message}")
            try { DownloadDir.delete(context, doc) } catch (_: Throwable) { }
            null
        }
    }

    fun refreshAsync(context: Context) {
        val app = context.applicationContext
        io.execute { refresh(app) }
    }

    /** 받는 중인 시스템 다운로드의 상태를 기록에 반영한다. [io] 스레드에서. */
    private fun refresh(context: Context) {
        val st = store(context)
        val running = st.list().filter {
            it.kind == DownloadRecord.Kind.SYSTEM && it.status == DownloadRecord.Status.RUNNING && it.dmId >= 0
        }
        if (running.isEmpty()) return
        try {
            val dm = dm(context)
            val seen = HashSet<Long>()
            dm.query(DownloadManager.Query().setFilterById(*running.map { it.dmId }.toLongArray()))?.use { c ->
                val iId = c.getColumnIndex(DownloadManager.COLUMN_ID)
                val iStatus = c.getColumnIndex(DownloadManager.COLUMN_STATUS)
                val iReason = c.getColumnIndex(DownloadManager.COLUMN_REASON)
                val iSoFar = c.getColumnIndex(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)
                val iTotal = c.getColumnIndex(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)
                val iMime = c.getColumnIndex(DownloadManager.COLUMN_MEDIA_TYPE)
                val iLocal = c.getColumnIndex(DownloadManager.COLUMN_LOCAL_URI)
                while (c.moveToNext()) {
                    val dmId = c.getLong(iId)
                    seen.add(dmId)
                    val rec = running.firstOrNull { it.dmId == dmId } ?: continue
                    val soFar = c.getLong(iSoFar)
                    val total = c.getLong(iTotal)
                    when (c.getInt(iStatus)) {
                        DownloadManager.STATUS_SUCCESSFUL -> {
                            val media = c.getString(iMime)
                            if (DownloadPolicy.looksLikeErrorPage(rec.name, rec.mime, media)) {
                                // 파일 대신 로그인·오류 페이지가 저장됐다: 성공으로 보이지 않게 지운다
                                try { dm.remove(dmId) } catch (_: Throwable) { }
                                st.update(rec.id) { it.copy(status = DownloadRecord.Status.FAILED, reason = "not_file", dmId = -1) }
                            } else {
                                val name = c.getString(iLocal)?.let { Uri.parse(it).lastPathSegment } ?: rec.name
                                val moved = rec.dest?.let { moveToTree(context, dm, dmId, Uri.parse(it), name) }
                                st.update(rec.id) {
                                    val done = it.copy(status = DownloadRecord.Status.DONE, name = name, mime = media ?: it.mime,
                                        total = if (total > 0) total else soFar, received = soFar)
                                    if (moved == null) done
                                    else done.copy(kind = DownloadRecord.Kind.PAGE, dmId = -1, uri = moved.first.toString(), name = moved.second ?: name)
                                }
                            }
                        }
                        DownloadManager.STATUS_FAILED -> {
                            val reason = reasonCode(c.getInt(iReason))
                            try { dm.remove(dmId) } catch (_: Throwable) { }
                            st.update(rec.id) { it.copy(status = DownloadRecord.Status.FAILED, reason = reason, dmId = -1) }
                        }
                        else -> st.update(rec.id, persist = false) { it.copy(received = soFar, total = if (total > 0) total else it.total) }
                    }
                }
            }
            // 시스템 쪽에서 지워진 것(알림에서 취소 등)
            for (r in running) if (r.dmId !in seen) {
                st.update(r.id) { it.copy(status = DownloadRecord.Status.CANCELED, dmId = -1) }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "상태를 읽지 못함: ${t.message}")
        }
    }

    private fun reasonCode(code: Int): String = when {
        code in 100..599 -> "http_$code"
        code == DownloadManager.ERROR_INSUFFICIENT_SPACE -> "space"
        code == DownloadManager.ERROR_HTTP_DATA_ERROR || code == DownloadManager.ERROR_CANNOT_RESUME ||
            code == DownloadManager.ERROR_TOO_MANY_REDIRECTS || code == DownloadManager.ERROR_UNHANDLED_HTTP_CODE -> "network"
        code == DownloadManager.ERROR_FILE_ERROR || code == DownloadManager.ERROR_DEVICE_NOT_FOUND ||
            code == DownloadManager.ERROR_FILE_ALREADY_EXISTS -> "file"
        else -> "unknown"
    }

    // ------------------------------------------------------------------ 앱이 직접 저장 (blob, POST, data)

    /** 받는 중인 PAGE 항목의 취소 함수 (기록 id → 취소). */
    private val pageCancels = ConcurrentHashMap<Long, () -> Unit>()

    /** 받는 중인 PAGE 항목이 쓰고 있는 파일 (기록 id → 파일). 앱을 끝낼 때 바로 닫고 지우는 데 쓴다 (W20-9). */
    private val pageSinks = ConcurrentHashMap<Long, PageSink>()

    /** 앱이 직접 받고 있는 다운로드: 앱 프로세스가 끝나면 이어받을 수 없다 (시스템 다운로드 관리자가 받는 것은 뺀다). */
    fun appRunning(context: Context): List<DownloadRecord> =
        store(context).list().filter { it.kind == DownloadRecord.Kind.PAGE && it.status == DownloadRecord.Status.RUNNING }

    /** 앱이 받고 있는 다운로드를 모두 중단하고 받던 조각을 지운다. 기록은 취소로 남는다 (W20-9). */
    fun cancelAppRunning(context: Context) {
        for (r in appRunning(context)) {
            pageCancels[r.id]?.invoke()
            // 취소 표시만으로는 다음 조각이 올 때까지 파일이 남는다(페이지가 닫히면 조각이 더 오지 않는다): 바로 닫는다
            pageSinks[r.id]?.fail("canceled")
        }
    }

    /**
     * 지난 실행에서 받다 만 조각을 지운다 (W20-9). 최근 앱 화면에서 밀어 닫거나 시스템이 앱을 끝내면 정리할 틈이 없다:
     * 공용 Download 폴더에 끝내지 못한 파일(IS_PENDING)과, 받을지 묻는 동안 모아 둔 임시 파일이 남는다.
     * 이 프로세스가 시작되기 전에 만든 것만 지운다.
     */
    private fun sweepLeftovers(app: Context) {
        val procStart = System.currentTimeMillis() -
            (android.os.SystemClock.elapsedRealtime() - android.os.Process.getStartElapsedRealtime())
        try {
            java.io.File(app.cacheDir, "dl-hold").listFiles()?.forEach { if (it.lastModified() < procStart) it.delete() }
        } catch (_: Throwable) { }
        try {
            val cr = app.contentResolver
            val base = MediaStore.Downloads.EXTERNAL_CONTENT_URI
            val sel = MediaStore.MediaColumns.IS_PENDING + "=1 AND " + MediaStore.MediaColumns.OWNER_PACKAGE_NAME + "=? AND " +
                MediaStore.MediaColumns.DATE_ADDED + "<?"
            val args = arrayOf(app.packageName, (procStart / 1000).toString())
            val cols = arrayOf(android.provider.BaseColumns._ID)
            val ids = ArrayList<Long>()
            val c = if (android.os.Build.VERSION.SDK_INT >= 30) {
                cr.query(base, cols, android.os.Bundle().apply {
                    putString(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION, sel)
                    putStringArray(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, args)
                    putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE)
                }, null)
            } else {
                @Suppress("DEPRECATION")
                cr.query(MediaStore.setIncludePending(base), cols, sel, args, null)
            }
            c?.use { while (it.moveToNext()) ids.add(it.getLong(0)) }
            for (id in ids) cr.delete(android.content.ContentUris.withAppendedId(base, id), null, null)
            if (ids.isNotEmpty()) Log.i(TAG, "받다 만 파일 " + ids.size + "개를 지움")
        } catch (t: Throwable) {
            Log.w(TAG, "받다 만 파일을 정리하지 못함: undefined")
        }
    }

    /**
     * 공용 Download 폴더에 새 파일을 열고 기록을 만든다. 쓰기는 [io] 스레드에서 순서대로 한다.
     * 같은 이름이 있으면 시스템이 "이름 (1)"로 바꾼다.
     */
    class PageSink internal constructor(
        private val context: Context,
        val recordId: Long,
        private val uri: Uri,
        private val out: OutputStream,
        /** 사용자가 고른 폴더의 문서(W31). MediaStore 항목이 아니다. */
        private val document: Boolean = false,
    ) {
        private var written = 0L
        private var lastNote = 0L
        @Volatile private var closed = false

        fun write(bytes: ByteArray) = write(bytes, 0, bytes.size)

        fun write(bytes: ByteArray, off: Int, len: Int) {
            if (closed) return
            out.write(bytes, off, len)
            written += len
            val now = System.currentTimeMillis()
            if (now - lastNote > 300) {
                lastNote = now
                store(context).update(recordId, persist = false) { it.copy(received = written) }
            }
        }

        /** 빈 파일은 성공으로 치지 않는다(명세 5.6). */
        @Synchronized
        fun finish() {
            if (closed) return
            if (written == 0L) { fail("empty"); return }
            closed = true
            pageCancels.remove(recordId)
            pageSinks.remove(recordId)
            try {
                out.close()
                val cr = context.contentResolver
                if (!document) cr.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
                var name: String? = null
                cr.query(uri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) name = c.getString(0)
                }
                store(context).update(recordId) {
                    it.copy(status = DownloadRecord.Status.DONE, name = name ?: it.name, total = written, received = written, uri = uri.toString())
                }
            } catch (t: Throwable) {
                Log.w(TAG, "파일을 마무리하지 못함: ${t.message}")
                discard("file")
            }
        }

        @Synchronized
        fun fail(reason: String) {
            if (closed) return
            closed = true
            pageCancels.remove(recordId)
            pageSinks.remove(recordId)
            try { out.close() } catch (_: Throwable) { }
            discard(reason)
        }

        private fun discard(reason: String) {
            try { DownloadDir.delete(context, uri) } catch (_: Throwable) { }
            store(context).update(recordId) {
                if (reason == "canceled") it.copy(status = DownloadRecord.Status.CANCELED, reason = null, uri = null)
                else it.copy(status = DownloadRecord.Status.FAILED, reason = reason, uri = null)
            }
        }
    }

    /**
     * 작업 스레드에서 부른다. 실패하면 null(기록은 실패로 남긴다). [onCancel]은 사용자가 목록에서 취소했을 때 불린다.
     * [url]을 주면(앱이 직접 받은 http 응답) 실패했을 때 그 주소로 다시 시도할 수 있다.
     */
    fun openPageSink(
        context: Context, name: String, mime: String?, total: Long, host: String, incognito: Boolean,
        url: String = "", referer: String? = null, userAgent: String? = null, onCancel: () -> Unit,
    ): PageSink? {
        val app = context.applicationContext
        val rec = store(app).add { id ->
            DownloadRecord(
                id = id, name = name, url = url, host = host, mime = mime?.takeIf { it.isNotBlank() }, total = total, received = 0,
                startedAt = System.currentTimeMillis(), status = DownloadRecord.Status.RUNNING, kind = DownloadRecord.Kind.PAGE, incognito = incognito,
                referer = referer, userAgent = userAgent,
            )
        }
        return try {
            val cr = app.contentResolver
            // 사용자가 고른 폴더 (W31). 만들지 못하면 공용 Download에 받는다
            val doc = DownloadDir.tree(app)?.let { tree ->
                try { DownloadDir.create(app, tree, name) } catch (t: Throwable) { Log.w(TAG, "고른 폴더에 파일을 만들지 못함: ${t.message}"); null }
            }
            val uri = doc ?: run {
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                    if (!mime.isNullOrBlank()) put(MediaStore.MediaColumns.MIME_TYPE, mime.substringBefore(';').trim())
                    put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
                cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: throw IllegalStateException("insert")
            }
            val out = cr.openOutputStream(uri) ?: throw IllegalStateException("open")
            pageCancels[rec.id] = onCancel
            PageSink(app, rec.id, uri, out, document = doc != null).also { pageSinks[rec.id] = it }
        } catch (t: Throwable) {
            Log.w(TAG, "파일을 만들지 못함: ${t.message}")
            store(app).update(rec.id) { it.copy(status = DownloadRecord.Status.FAILED, reason = "file") }
            null
        }
    }

    /** 받기 시작도 못 한 실패(폼을 못 찾음, 서버가 페이지를 보냄 등)를 목록에 남긴다. */
    fun noteFailed(
        context: Context, name: String, mime: String?, host: String, incognito: Boolean, reason: String,
        url: String = "", referer: String? = null, userAgent: String? = null,
    ) {
        val st = store(context.applicationContext)
        val rec = st.add { id ->
            DownloadRecord(
                id = id, name = name, url = url, host = host, mime = mime, total = -1, received = 0,
                startedAt = System.currentTimeMillis(), status = DownloadRecord.Status.RUNNING, kind = DownloadRecord.Kind.PAGE, incognito = incognito,
                referer = referer, userAgent = userAgent,
            )
        }
        st.update(rec.id) { it.copy(status = DownloadRecord.Status.FAILED, reason = reason) }
    }

    /** data: 주소의 내용을 파일로 저장한다. */
    fun saveData(context: Context, dataUrl: String, name: String, host: String, incognito: Boolean) {
        val app = context.applicationContext
        io.execute {
            val d = DownloadPolicy.parseDataUrl(dataUrl)
            val bytes = try {
                when {
                    d == null -> null
                    d.base64 -> Base64.decode(d.payload, Base64.DEFAULT)
                    else -> percentDecode(d.payload)
                }
            } catch (_: Throwable) { null }
            val sink = openPageSink(app, name, d?.mime, bytes?.size?.toLong() ?: -1, host, incognito) { }
                ?: return@execute
            if (bytes == null) { sink.fail("unsupported"); return@execute }
            try { sink.write(bytes); sink.finish() } catch (t: Throwable) { sink.fail("file") }
        }
    }

    private fun percentDecode(s: String): ByteArray {
        val out = java.io.ByteArrayOutputStream(s.length)
        val raw = s.toByteArray(Charsets.UTF_8)
        var i = 0
        while (i < raw.size) {
            val b = raw[i].toInt()
            if (b == '%'.code && i + 2 < raw.size) {
                val hi = Character.digit(raw[i + 1].toInt().toChar(), 16)
                val lo = Character.digit(raw[i + 2].toInt().toChar(), 16)
                if (hi >= 0 && lo >= 0) { out.write((hi shl 4) or lo); i += 3; continue }
            }
            out.write(b); i++
        }
        return out.toByteArray()
    }

    // ------------------------------------------------------------------ 목록 화면의 동작

    fun fileUri(context: Context, r: DownloadRecord): Uri? = try {
        when (r.kind) {
            DownloadRecord.Kind.SYSTEM -> if (r.dmId >= 0) dm(context).getUriForDownloadedFile(r.dmId) else null
            DownloadRecord.Kind.PAGE -> r.uri?.let { Uri.parse(it) }?.takeIf { u ->
                try { context.contentResolver.openFileDescriptor(u, "r")?.use { true } ?: false } catch (_: Throwable) { false }
            }
        }
    } catch (_: Throwable) { null }

    private fun mimeOf(context: Context, r: DownloadRecord, uri: Uri): String =
        r.mime?.substringBefore(';')?.trim()?.takeIf { it.isNotEmpty() && it != "application/octet-stream" }
            ?: context.contentResolver.getType(uri) ?: "*/*"

    /** @return 0 열림, 1 파일 없음, 2 열 앱 없음 */
    fun open(context: Context, r: DownloadRecord): Int {
        val uri = fileUri(context, r) ?: return 1
        val i = Intent(Intent.ACTION_VIEW).setDataAndType(uri, mimeOf(context, r, uri))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        return try { context.startActivity(i); 0 } catch (_: Exception) { 2 }
    }

    fun share(context: Context, r: DownloadRecord): Int {
        val uri = fileUri(context, r) ?: return 1
        val i = Intent(Intent.ACTION_SEND).setType(mimeOf(context, r, uri)).putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        return try {
            context.startActivity(Intent.createChooser(i, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); 0
        } catch (_: Exception) { 2 }
    }

    fun cancel(context: Context, r: DownloadRecord) {
        if (r.status != DownloadRecord.Status.RUNNING) return
        when (r.kind) {
            DownloadRecord.Kind.SYSTEM -> {
                try { if (r.dmId >= 0) dm(context).remove(r.dmId) } catch (_: Throwable) { }
                store(context).update(r.id) { it.copy(status = DownloadRecord.Status.CANCELED, dmId = -1) }
            }
            DownloadRecord.Kind.PAGE -> pageCancels[r.id]?.invoke()
        }
    }

    /** 목록에서 지운다. [withFile]이면 받은 파일도 지운다. 받는 중이면 먼저 취소한다. */
    fun remove(context: Context, r: DownloadRecord, withFile: Boolean) {
        if (r.status == DownloadRecord.Status.RUNNING) cancel(context, r)
        else if (withFile) {
            try {
                when (r.kind) {
                    DownloadRecord.Kind.SYSTEM -> if (r.dmId >= 0) dm(context).remove(r.dmId)
                    DownloadRecord.Kind.PAGE -> r.uri?.let { DownloadDir.delete(context, Uri.parse(it)) }
                }
            } catch (t: Throwable) {
                Log.w(TAG, "파일을 지우지 못함: ${t.message}")
            }
        }
        store(context).remove(r.id)
    }

    /** 실패·취소한 시스템 다운로드를 지금 쿠키로 다시 받는다. */
    fun retry(context: Context, r: DownloadRecord): Boolean {
        if (!r.retryable) return false
        val cm = if (r.incognito) IncognitoProfiles.sessionCookies() else CookieManager.getInstance()
        val cookies = try { cm?.getCookie(r.url) } catch (_: Throwable) { null }
        val res = enqueueHttp(context, r.url, r.userAgent, null, r.mime, cookies, r.referer, r.incognito, nameOverride = r.name)
        if (res is Result.Started) store(context).remove(r.id)
        return res is Result.Started
    }

    fun openFolder(context: Context): Boolean = try {
        context.startActivity(Intent(DownloadManager.ACTION_VIEW_DOWNLOADS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true
    } catch (_: Exception) { false }

    /** 실패 이유 코드를 사용자에게 보일 글로. */
    fun reasonText(context: Context, reason: String?): String = when {
        reason == null -> context.getString(R.string.dl_reason_unknown)
        reason == "not_file" || reason == "page" -> context.getString(R.string.dl_reason_not_file)
        reason.startsWith("http_") -> context.getString(R.string.dl_reason_http, reason.removePrefix("http_"))
        reason == "network" -> context.getString(R.string.dl_reason_network)
        reason == "space" -> context.getString(R.string.dl_reason_space)
        reason == "interrupted" -> context.getString(R.string.dl_reason_interrupted)
        reason == "page_gone" || reason == "timeout" -> context.getString(R.string.dl_reason_page_gone)
        reason == "unsupported" || reason == "noform" || reason == "gone" || reason == "cors" -> context.getString(R.string.dl_reason_unsupported)
        reason == "empty" -> context.getString(R.string.dl_reason_empty)
        reason == "file" -> context.getString(R.string.dl_reason_file)
        else -> context.getString(R.string.dl_reason_unknown)
    }

    private fun dm(context: Context) = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager

    private fun hostOf(url: String): String = try { Uri.parse(url).host.orEmpty() } catch (_: Throwable) { "" }
}
