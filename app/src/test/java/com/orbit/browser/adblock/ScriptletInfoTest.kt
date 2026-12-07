package com.orbit.browser.adblock

import org.junit.Assert.assertEquals
import org.junit.Test

class ScriptletInfoTest {
    @Test fun countsCalls() {
        val s = "function jsonPruneFetchResponse(){}\ntry {\njsonPruneFetchResponse('a');\n} catch (e) {}\n" +
            "try { jsonPruneFetchResponse('b') } catch(e){}\ntry {\nsetConstant('x', 1);\n} catch (e) {}"
        assertEquals(listOf("json-prune-fetch-response" to 2, "set-constant" to 1), ScriptletInfo.calls(s))
        assertEquals("json-prune-fetch-response ×2, set-constant", ScriptletInfo.summary(s))
    }
}
