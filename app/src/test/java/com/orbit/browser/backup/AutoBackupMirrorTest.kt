package com.orbit.browser.backup

import com.orbit.browser.data.store.LocalItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoBackupMirrorTest {
    @Test
    fun restoreOnlyWhenFileCameFromAnotherInstall() {
        assertTrue(AutoBackupMirror.shouldRestore(fileExists = true, ownedHere = false))
        // 이 설치가 쓴 사본은 다시 가져오지 않는다
        assertFalse(AutoBackupMirror.shouldRestore(fileExists = true, ownedHere = true))
        // 사본이 없으면(예전 판에서 올라온 설치, 새 설치) 할 일이 없다
        assertFalse(AutoBackupMirror.shouldRestore(fileExists = false, ownedHere = false))
        assertFalse(AutoBackupMirror.shouldRestore(fileExists = false, ownedHere = true))
    }

    @Test
    fun fingerprintFollowsContent() {
        val a = AutoBackupMirror.fingerprint(emptyList(), emptyList())
        assertEquals(a, AutoBackupMirror.fingerprint(emptyList(), emptyList()))
        assertEquals(64, a.length)
        val one = listOf(LocalItem("i1", "제목", "https://example.com/", 0))
        assertNotEquals(a, AutoBackupMirror.fingerprint(one, emptyList()))
        assertNotEquals(AutoBackupMirror.fingerprint(one, emptyList()), AutoBackupMirror.fingerprint(listOf(one[0].copy(title = "다른 제목")), emptyList()))
    }

    @Test
    fun mirrorFileRoundTripsThroughBackupFormat() {
        // 사본은 백업 파일과 같은 형식이고 북마크·로컬 페이지 항목 두 범주만 담는다
        val text = BackupCodec.encode(BackupData(localItems = emptyList(), bookmarks = emptyList()), "1.0.0", "2026-12-09T00:00:00Z")
        val preview = BackupValidator.validate(BackupCodec.decode(text))
        assertEquals(setOf(BackupCategory.LOCAL_ITEMS, BackupCategory.BOOKMARKS), preview.categories)
        assertNotEquals(null, preview.data.bookmarks)
        assertEquals(null, preview.data.settings)
    }
}
