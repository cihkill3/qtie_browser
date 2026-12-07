package com.orbit.browser.adblock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RedirectResourceTest {
    @Test fun parsesBase64() {
        val r = RedirectResource.parse("data:application/javascript;base64,KGZ1bmN0aW9uKCl7fSkoKTs=")!!
        assertEquals("application/javascript", r.mime)
        assertEquals("(function(){})();", String(r.body))
    }

    @Test fun parsesPlain() {
        val r = RedirectResource.parse("data:text/plain,")!!
        assertEquals("text/plain", r.mime)
        assertEquals(0, r.body.size)
    }

    @Test fun rejectsBad() {
        assertNull(RedirectResource.parse(null))
        assertNull(RedirectResource.parse("http://x"))
        assertNull(RedirectResource.parse("data:text/plain;base64,@@@"))
    }
}
