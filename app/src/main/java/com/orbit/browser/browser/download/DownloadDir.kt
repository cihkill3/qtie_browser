package com.orbit.browser.browser.download

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.webkit.MimeTypeMap
import com.orbit.browser.data.Prefs

/**
 * 다운로드 저장 위치 (W31, 명세 5.10). 기본은 공용 Download 폴더이고, 사용자가 폴더를 고르면(SAF) 그 폴더에 저장한다.
 * 저장 권한 없이 쓰는 방식이라 폴더는 시스템의 폴더 고르기 화면에서만 정할 수 있다.
 */
object DownloadDir {
    /** 폴더 고르기 화면이 처음 보일 위치: 공용 Download. */
    val initial: Uri get() = DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:Download")

    /** 사용자가 고른 저장 폴더(tree URI). 고르지 않았거나 쓰기 권한이 사라졌으면 null → 공용 Download. */
    fun tree(context: Context): Uri? {
        val s = Prefs(context).dlDir
        if (s.isEmpty()) return null
        return try {
            val uri = Uri.parse(s)
            if (context.contentResolver.persistedUriPermissions.any { it.uri == uri && it.isWritePermission }) uri else null
        } catch (_: Throwable) { null }
    }

    /**
     * 고른 폴더를 저장한다(null이면 기본 폴더로). 앞서 고른 폴더의 권한은 돌려주지 않는다: 그 폴더에 받은 파일을 목록에서 계속 열 수 있어야 한다.
     * 권한을 받지 못하면 예외.
     */
    fun set(context: Context, uri: Uri?) {
        if (uri != null) {
            context.contentResolver.takePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        }
        Prefs(context).dlDir = uri?.toString().orEmpty()
    }

    /** 화면에 보일 폴더 이름: "Download/Files" 꼴. */
    fun label(uri: Uri): String = try {
        val id = DocumentsContract.getTreeDocumentId(uri)
        id.substringAfter(':').ifEmpty { id }
    } catch (_: Throwable) { uri.lastPathSegment.orEmpty() }

    /** 폴더 안에 새 파일을 만든다. 같은 이름이 있으면 제공자가 "이름 (1)"로 바꾼다. */
    fun create(context: Context, tree: Uri, name: String): Uri? {
        val parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        // 이름의 확장자와 맞지 않는 종류를 주면 제공자가 확장자를 덧붙인다: 확장자에서 종류를 정하고, 모르면 일반 종류로 둔다
        val type = MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase())
            ?: "application/octet-stream"
        return DocumentsContract.createDocument(context.contentResolver, parent, type, name)
    }

    fun isDocument(context: Context, uri: Uri): Boolean = try { DocumentsContract.isDocumentUri(context, uri) } catch (_: Throwable) { false }

    /** MediaStore 항목이든 고른 폴더의 문서든 지운다. */
    fun delete(context: Context, uri: Uri) {
        if (isDocument(context, uri)) DocumentsContract.deleteDocument(context.contentResolver, uri)
        else context.contentResolver.delete(uri, null, null)
    }

    fun displayName(context: Context, uri: Uri): String? = try {
        context.contentResolver.query(uri, arrayOf("_display_name"), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
    } catch (_: Throwable) { null }
}
