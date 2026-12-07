package com.orbit.browser.ui

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 페이지의 파일 올리기(<input type=file>): 파일·사진 선택 화면이나 카메라를 띄우고 결과를 페이지에 돌려준다.
 * 탭 화면과 웹앱 창이 같이 쓴다 (W20-8: 웹앱 창에서는 눌러도 아무 일이 없었다).
 * Activity의 필드로 만들어야 한다(결과 수신 등록은 화면이 시작되기 전에만 된다).
 * [onClosed]: 선택 화면이 닫혔다(고름·취소·띄우지 못함).
 *
 * W22:
 * - 선택 intent와 결과 해석을 직접 한다. WebView의 createIntent()/parseResult()는 판에 따라 여러 개 선택을 켜 놓고도
 *   결과는 하나짜리(Intent.data)만 읽어, multiple 입력에서 고른 사진이 페이지에 취소로 전달됐다(WebView 133에서 확인).
 * - 사진·영상을 받는 입력에는 카메라도 고를 수 있게 한다. capture 속성이 있고 한 종류만 받으면 바로 촬영으로 간다.
 *   찍은 사진은 앱 캐시(cache/capture)에 두고 FileProvider 주소로 넘긴다. 다음 실행 때 지운다.
 * - W22-2: 고른 파일은 앱 캐시(cache/capture)에 복사해 앱의 FileProvider 주소로 넘긴다. 휴대폰에서 사진 선택기가 돌려준
 *   주소(content://media/picker…)의 평범한 JPEG가 사이트 업로드에서 실패했고, 같은 사이트·같은 휴대폰에서 카메라 촬영본
 *   (앱 캐시 파일)은 성공했다. 에뮬레이터(WebView 133)에서는 재현되지 않아, 성공이 확인된 경로로 맞춘다.
 *   큰 파일([COPY_MAX] 초과)이나 복사에 실패한 파일은 받은 주소를 그대로 넘긴다.
 * - 매니페스트에 CAMERA 권한이 없으므로 카메라 앱을 부르는 데 런타임 권한 요청이 필요 없다.
 *   (CAMERA 권한을 매니페스트에 넣게 되면, 허용받지 않은 상태의 촬영 intent는 SecurityException이 된다. 그때는 요청을 넣어야 한다.)
 */
class FilePick(private val activity: ComponentActivity, private val onClosed: () -> Unit = {}) {

    private var callback: ValueCallback<Array<Uri>>? = null
    private var multiple = false
    /** 이번 요청에서 카메라가 쓸 파일과 그 주소 */
    private var photo: File? = null
    private var photoUri: Uri? = null
    private var swept = false

    private val launcher = activity.registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        // 프로세스가 다시 만들어진 뒤 도착한 결과는 받을 페이지가 없다(콜백도 사라졌다)
        val cb = callback ?: return@registerForActivityResult
        callback = null
        val file = photo
        val shot = photoUri?.takeIf { file != null && file.length() > 0 }
        photo = null; photoUri = null
        onClosed()
        val out = FileAccept.result(result.resultCode == Activity.RESULT_OK, uris(result.data), shot, multiple)
        if (shot == null || out?.contains(shot) != true) drop(file)
        if (out == null || out.all { it == shot }) {
            cb.onReceiveValue(out?.toTypedArray())
            return@registerForActivityResult
        }
        // 고른 파일을 앱 캐시로 옮겨 담는다(파일 입출력이라 작업 스레드에서). 그동안 페이지는 선택 결과를 기다린다.
        val app = activity.applicationContext
        val authority = activity.packageName + AUTHORITY
        Thread {
            val ready = out.map { if (it == shot) it else copy(app, authority, it) ?: it }
            activity.runOnUiThread {
                try { cb.onReceiveValue(ready.toTypedArray()) } catch (_: Throwable) { }
            }
        }.start()
    }

    /** 앞선 요청이 답 없이 남아 있으면 취소로 답한다. 선택 화면을 띄우지 못하면 false. */
    fun show(cb: ValueCallback<Array<Uri>>, params: WebChromeClient.FileChooserParams): Boolean {
        callback?.onReceiveValue(null)
        drop(photo); photo = null; photoUri = null
        if (!swept) { swept = true; sweep(activity.applicationContext) }
        callback = cb
        multiple = params.mode == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE
        val types = FileAccept.mimeTypes(params.acceptTypes) { MimeTypeMap.getSingleton().getMimeTypeFromExtension(it) }
        val camera = if (FileAccept.wants(types, "image")) cameraIntent() else null
        val video = if (FileAccept.wants(types, "video")) Intent(MediaStore.ACTION_VIDEO_CAPTURE) else null
        val sound = if (FileAccept.only(types, "audio")) Intent(MediaStore.Audio.Media.RECORD_SOUND_ACTION) else null
        if (params.isCaptureEnabled) {
            val direct = when {
                FileAccept.only(types, "image") -> camera
                FileAccept.only(types, "video") -> video
                FileAccept.only(types, "audio") -> sound
                else -> null
            }
            if (direct != null && launch(direct)) return true
        }
        val pick = Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE).setType(FileAccept.pickType(types))
        if (types.size > 1) pick.putExtra(Intent.EXTRA_MIME_TYPES, types.toTypedArray())
        if (multiple) pick.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        val extra = listOfNotNull(camera, video, sound)
        val intent = if (extra.isEmpty()) pick
        else Intent.createChooser(pick, null).putExtra(Intent.EXTRA_INITIAL_INTENTS, extra.toTypedArray())
        if (launch(intent) || (intent !== pick && launch(pick))) return true
        callback = null
        drop(photo); photo = null; photoUri = null
        onClosed()
        return false
    }

    private fun launch(intent: Intent): Boolean = try {
        launcher.launch(intent)
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }

    /** 카메라 앱이 사진을 써 넣을 파일을 정하고 촬영 intent를 만든다. 만들지 못하면 null(카메라 없이 진행). */
    private fun cameraIntent(): Intent? = try {
        val dir = File(activity.cacheDir, DIR).apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        var f = File(dir, "IMG_$stamp.jpg")
        var n = 1
        while (f.exists()) f = File(dir, "IMG_" + stamp + "_" + (n++) + ".jpg")
        val uri = FileProvider.getUriForFile(activity, activity.packageName + AUTHORITY, f)
        photo = f; photoUri = uri
        Intent(MediaStore.ACTION_IMAGE_CAPTURE).putExtra(MediaStore.EXTRA_OUTPUT, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            .apply { clipData = ClipData.newRawUri("", uri) }
    } catch (_: Throwable) {
        photo = null; photoUri = null
        null
    }

    /** 여러 개는 ClipData로, 하나는 data로 온다. 둘 다 본다. */
    private fun uris(data: Intent?): List<Uri> {
        val out = ArrayList<Uri>()
        if (data == null) return out
        try {
            data.clipData?.let { c -> for (i in 0 until c.itemCount) c.getItemAt(i).uri?.let(out::add) }
            data.data?.let(out::add)
        } catch (_: Throwable) {
            // 다른 앱이 준 Intent라 풀다가 실패할 수 있다: 읽은 데까지만 쓴다
        }
        return out
    }

    private fun drop(f: File?) {
        try { f?.delete() } catch (_: Throwable) { }
    }

    companion object {
        private const val DIR = "capture"
        private const val AUTHORITY = ".capture"
        /** 이보다 큰 파일은 복사하지 않고 받은 주소를 그대로 넘긴다. */
        const val COPY_MAX = 512L * 1024 * 1024
        private val seq = java.util.concurrent.atomic.AtomicInteger()

        /**
         * [uri]의 내용을 cache/capture/<번호>/<이름>에 복사하고 그 파일의 FileProvider 주소를 돌려준다.
         * 이름은 제공자가 알려 준 표시 이름을 쓴다(없으면 종류에 맞는 확장자를 붙여 만든다).
         * 크기가 [COPY_MAX]를 넘거나, 빈 공간이 모자라거나, 읽지 못하면 null.
         */
        private fun copy(context: Context, authority: String, uri: Uri): Uri? {
            var target: File? = null
            return try {
                val cr = context.contentResolver
                var name: String? = null
                var size = -1L
                cr.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME, android.provider.OpenableColumns.SIZE), null, null, null)?.use { c ->
                    if (c.moveToFirst()) {
                        val ni = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                        val si = c.getColumnIndex(android.provider.OpenableColumns.SIZE)
                        if (ni >= 0 && !c.isNull(ni)) name = c.getString(ni)
                        if (si >= 0 && !c.isNull(si)) size = c.getLong(si)
                    }
                }
                if (size > COPY_MAX) return null
                val root = File(context.cacheDir, DIR)
                if (size > 0 && root.apply { mkdirs() }.usableSpace < size + 64L * 1024 * 1024) return null
                val mime = cr.getType(uri)
                val safe = FileAccept.safeName(name, mime) { MimeTypeMap.getSingleton().getExtensionFromMimeType(it) }
                val dir = File(root, "p" + System.currentTimeMillis().toString(36) + "_" + seq.incrementAndGet()).apply { mkdirs() }
                val f = File(dir, safe)
                target = f
                var total = 0L
                (cr.openInputStream(uri) ?: return null).use { input ->
                    f.outputStream().use { output ->
                        val buf = ByteArray(1 shl 16)
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            total += n
                            if (total > COPY_MAX) throw java.io.IOException("too large")
                            output.write(buf, 0, n)
                        }
                    }
                }
                FileProvider.getUriForFile(context, authority, f)
            } catch (_: Throwable) {
                try { target?.let { it.delete(); it.parentFile?.delete() } } catch (_: Throwable) { }
                null
            }
        }

        /**
         * 지난 실행에서 찍은 사진과 복사해 둔 파일을 지운다. 페이지가 고른 파일을 기억하는 것은 그 프로세스가 사는 동안뿐이다
         * (다시 실행하면 페이지를 새로 불러온다). 화면이 만들어진 뒤에 부른다(필드 초기화 때는 Context가 아직 없다).
         */
        fun sweep(context: Context) {
            Thread {
                try {
                    val procStart = System.currentTimeMillis() -
                        (android.os.SystemClock.elapsedRealtime() - android.os.Process.getStartElapsedRealtime())
                    File(context.cacheDir, DIR).listFiles()?.forEach { if (it.lastModified() < procStart) it.deleteRecursively() }
                } catch (_: Throwable) { }
            }.start()
        }
    }
}
