package com.orbit.browser.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 파일 올리기의 accept 해석과 결과 정리 (W22). */
class FileAcceptTest {

    private val ext: (String) -> String? = { mapOf("jpg" to "image/jpeg", "png" to "image/png", "pdf" to "application/pdf", "mp4" to "video/mp4")[it] }
    private fun types(vararg a: String) = FileAccept.mimeTypes(arrayOf(*a), ext)

    @Test fun accept_없으면_제한없음() {
        assertEquals(emptyList<String>(), FileAccept.mimeTypes(null, ext))
        assertEquals(emptyList<String>(), types())
        assertEquals(emptyList<String>(), types(""))
        assertEquals(emptyList<String>(), types("*/*"))
    }

    @Test fun mime과_확장자를_섞어_받는다() {
        assertEquals(listOf("image/*"), types("image/*"))
        assertEquals(listOf("image/png", "image/jpeg"), types("image/png", "image/jpeg"))
        assertEquals(listOf("image/jpeg", "image/png"), types(".jpg", ".PNG"))
        assertEquals(listOf("image/jpeg", "image/png"), types(".jpg, .png"))          // 한 칸에 쉼표로
        assertEquals(listOf("image/*", "application/pdf"), types("image/*", ".pdf"))
        assertEquals(listOf("image/jpeg"), types(".jpg", "image/jpeg"))               // 겹치면 하나
    }

    @Test fun 모르는_항목이_있으면_제한하지_않는다() {
        assertEquals(emptyList<String>(), types(".jpg", ".hwp"))
        assertEquals(emptyList<String>(), types("image"))
        assertEquals(emptyList<String>(), types("image/"))
    }

    @Test fun 종류_판정() {
        assertTrue(FileAccept.wants(emptyList(), "image"))
        assertTrue(FileAccept.wants(listOf("image/*", "application/pdf"), "image"))
        assertFalse(FileAccept.wants(listOf("application/pdf"), "image"))
        assertTrue(FileAccept.only(listOf("image/png", "image/jpeg"), "image"))
        assertFalse(FileAccept.only(listOf("image/*", "video/*"), "image"))
        assertFalse(FileAccept.only(emptyList(), "image"))
    }

    @Test fun 선택_화면에_넘길_종류() {
        assertEquals("*/*", FileAccept.pickType(emptyList()))
        assertEquals("image/*", FileAccept.pickType(listOf("image/*")))
        assertEquals("application/pdf", FileAccept.pickType(listOf("application/pdf")))
        assertEquals("image/*", FileAccept.pickType(listOf("image/png", "image/jpeg")))
        assertEquals("*/*", FileAccept.pickType(listOf("image/*", "video/*")))
    }

    @Test fun 결과_여러개와_하나() {
        // 여러 개 입력: 고른 것 전부 (W22: 예전에는 여러 개 결과를 읽지 못해 취소로 전달됐다)
        assertEquals(listOf("a", "b"), FileAccept.result(true, listOf("a", "b"), null, true))
        // 선택 화면이 같은 것을 두 군데(ClipData와 data)에 넣어 준 경우
        assertEquals(listOf("a"), FileAccept.result(true, listOf("a", "a"), null, true))
        // 하나만 받는 입력에는 하나만
        assertEquals(listOf("a"), FileAccept.result(true, listOf("a", "b"), null, false))
    }

    @Test fun 결과_카메라와_취소() {
        // 카메라는 돌려주는 주소 없이 우리 파일에 찍는다
        assertEquals(listOf("shot"), FileAccept.result(true, emptyList(), "shot", false))
        // 선택 화면에서 골랐으면 그쪽이 우선(카메라 파일은 비어 있다)
        assertEquals(listOf("a"), FileAccept.result(true, listOf("a"), null, false))
        assertNull(FileAccept.result(false, listOf("a"), "shot", true))
        assertNull(FileAccept.result(true, emptyList<String>(), null, true))
    }

    @Test fun 복사할_파일_이름() {
        val ext: (String) -> String? = { mapOf("image/jpeg" to "jpg", "application/pdf" to "pdf")[it] }
        assertEquals("453.jpg", FileAccept.safeName("453.jpg", "image/jpeg", ext))
        assertEquals("사진 (1).JPG", FileAccept.safeName("사진 (1).JPG", "image/jpeg", ext))
        // 확장자가 없으면 종류에 맞게 붙인다
        assertEquals("IMG_0001.jpg", FileAccept.safeName("IMG_0001", "image/jpeg", ext))
        assertEquals("file.jpg", FileAccept.safeName(null, "image/jpeg", ext))
        assertEquals("file", FileAccept.safeName("", null, ext))
        assertEquals("data", FileAccept.safeName("data", "application/octet-stream", ext))
        // 경로로 읽힐 수 있는 글자는 바꾼다
        assertEquals("_.._etc_passwd", FileAccept.safeName("/../etc/passwd", null, ext))
        assertEquals("a_b_c.pdf", FileAccept.safeName("a/b\\c.pdf", "application/pdf", ext))
        val long = FileAccept.safeName("x".repeat(300) + ".jpg", "image/jpeg", ext)
        assertEquals(120, long.length)
        assertTrue(long.endsWith(".jpg"))
    }
}
