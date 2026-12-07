package com.orbit.browser.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenedFilesTest {

    @Test
    fun kind_followsDeclaredTypeFirst() {
        assertEquals(OpenedFiles.Kind.HTML, OpenedFiles.kindOf("text/html", "a.bin"))
        assertEquals(OpenedFiles.Kind.HTML, OpenedFiles.kindOf("Text/HTML; charset=utf-8", null))
        assertEquals(OpenedFiles.Kind.XHTML, OpenedFiles.kindOf("application/xhtml+xml", null))
        assertEquals(OpenedFiles.Kind.TEXT, OpenedFiles.kindOf("text/plain", "page.html"))
    }

    @Test
    fun kind_fallsBackToNameOnlyWhenTypeSaysNothing() {
        assertEquals(OpenedFiles.Kind.HTML, OpenedFiles.kindOf(null, "report.HTM"))
        assertEquals(OpenedFiles.Kind.HTML, OpenedFiles.kindOf("application/octet-stream", "a.html"))
        assertEquals(OpenedFiles.Kind.TEXT, OpenedFiles.kindOf("*/*", "notes.txt"))
        assertNull(OpenedFiles.kindOf(null, "photo.jpg"))
        assertNull(OpenedFiles.kindOf(null, null))
        // 다른 형식이라고 적혀 있으면 이름이 html이어도 열지 않는다
        assertNull(OpenedFiles.kindOf("application/pdf", "a.html"))
        assertNull(OpenedFiles.kindOf("image/svg+xml", "a.html"))
    }

    @Test
    fun safeName_dropsPathAndOddCharacters() {
        assertEquals("b.html", OpenedFiles.safeName("../a/b.html", OpenedFiles.Kind.HTML))
        assertEquals("b.html", OpenedFiles.safeName("c:\\x\\b.html", OpenedFiles.Kind.HTML))
        assertEquals("ab.html", OpenedFiles.safeName("a?#%b.html", OpenedFiles.Kind.HTML))
        assertEquals("file.txt", OpenedFiles.safeName("", OpenedFiles.Kind.TEXT))
        assertEquals("file.html", OpenedFiles.safeName(null, OpenedFiles.Kind.HTML))
        assertEquals(80, OpenedFiles.safeName("x".repeat(300), OpenedFiles.Kind.HTML).length)
    }

    @Test
    fun url_roundTrip() {
        val id = "0123456789abcdef0123456789abcdef"
        val url = OpenedFiles.urlFor(id, "견적서 1+2.html")
        assertTrue(url.startsWith("https://f-$id.file.qtie.invalid/"))
        assertFalse(url.contains(' '))
        assertEquals(id, OpenedFiles.idOf(url))
        assertEquals("견적서 1+2.html", OpenedFiles.displayName(url))
        assertTrue(OpenedFiles.isOpenedFile(url))
    }

    @Test
    fun otherAddressesAreNotOurs() {
        assertNull(OpenedFiles.idOf(null))
        assertNull(OpenedFiles.idOf("https://example.com/a.html"))
        assertNull(OpenedFiles.idOf("http://f-0123456789abcdef0123456789abcdef.file.qtie.invalid/a"))
        assertNull(OpenedFiles.idOf("https://f-0123.file.qtie.invalid/a"))
        assertNull(OpenedFiles.idOf("https://f-0123456789abcdef0123456789abcdef.file.qtie.invalid.example.com/a"))
        assertNull(OpenedFiles.idOf("https://f-0123456789abcdef0123456789abcdeg.file.qtie.invalid/a"))
        assertNull(OpenedFiles.displayName("https://example.com/a.html"))
    }
}
