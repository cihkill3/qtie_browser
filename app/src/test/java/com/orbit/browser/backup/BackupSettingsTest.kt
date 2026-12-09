package com.orbit.browser.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 설정 허용 목록: 표와 검사기가 같은 정의를 쓰는지, 왕복에서 값이 보존되는지. */
class BackupSettingsTest {

    /** 키마다 표준 아닌 값(기본값과 다른 값). */
    private val sample: Map<String, Any?> = linkedMapOf<String, Any?>().apply {
        for ((k, t) in BackupSettings.defs) {
            put(k, when (t) {
                is SettingType.Bool -> true
                is SettingType.IntRange -> t.range.last
                is SettingType.Str -> when (k) {
                    "searchEngine" -> "https://s.example/?q=%s"
                    "homePage" -> "https://home.example/"
                    "protectMode" -> "SPLIT"
                    "protectDoh" -> "quad9"
                    "protectDohUrl" -> "https://dns.example/dns-query"
                    "protectUpstream" -> "socks5://127.0.0.1:1080"
                    "clearExitItems" -> "history,cache"
                    else -> "KO"
                }
                is SettingType.Commands -> listOf("BACK", "RELOAD", "NEW_TAB")
                is SettingType.GestureMap -> mapOf("DR" to "CLOSE_TAB", "U" to "RELOAD")
                is SettingType.StrList -> listOf("example.com", "*.example.org")
                is SettingType.AddressBarItems -> listOf("URL", "PROTECT", "MENU")
            })
        }
    }

    @Test fun tableAndValidatorShareKeys() {
        assertEquals(BackupSettings.defs.keys, PrefsBackupPort.KEYS)
        for (k in listOf("blockThirdPartyCookies", "gestureMap", "bottomSizeLevel", "topSizeLevel", "textZoom", "bottomMainActions")) {
            assertTrue(k, k in PrefsBackupPort.KEYS)
        }
    }

    @Test fun everySampleSurvivesValidator() {
        val p = BackupValidator.validateData(BackupSource.NATIVE, BackupData(settings = sample))
        assertEquals(emptyList<ExcludedItem>(), p.excluded)
        assertEquals(sample, p.data.settings)
    }

    @Test fun exportImportKeepsEverythingExceptMapThroughJson() {
        // gestureMap(객체)의 JSON 쓰기는 BackupCodec 담당이라 여기서는 나머지 키로 왕복을 본다.
        val flat = sample - BackupSettings.GESTURE_MAP
        val text = BackupCodec.encode(BackupData(settings = flat), "0.1.0", "2026-01-01T00:00:00Z")
        val p = BackupValidator.validate(BackupCodec.decode(text))
        assertEquals(emptyList<ExcludedItem>(), p.excluded)
        assertEquals(flat, p.data.settings)
        assertEquals(true, p.data.settings!!["blockThirdPartyCookies"])
        assertEquals(200, p.data.settings!!["textZoom"])
    }

    @Test fun gestureMapImportsAsObject() {
        val text = """{"format":"browser-backup","schemaVersion":1,"sections":["settings"],
            "settings":{"gestureMap":{"DR":"CLOSE_TAB","U":"RELOAD"}}}"""
        val p = BackupValidator.validate(BackupCodec.decode(text))
        assertEquals(emptyList<ExcludedItem>(), p.excluded)
        assertEquals(mapOf("DR" to "CLOSE_TAB", "U" to "RELOAD"), p.data.settings!!["gestureMap"])
    }

    @Test fun badGestureMapsExcluded() {
        for (bad in listOf(
            """{"X":"BACK"}""", """{"UDLR":"BACK"}""", """{"U":"NOPE"}""", """{"":"BACK"}""", """{"U":1}""",
        )) {
            val text = """{"format":"browser-backup","schemaVersion":1,"sections":["settings"],"settings":{"gestureMap":$bad}}"""
            val p = BackupValidator.validate(BackupCodec.decode(text))
            assertTrue(bad, p.data.settings!!.isEmpty())
            assertEquals(bad, 1, p.excluded.size)
        }
    }

    @Test fun wrongTypeAndRangeExcluded() {
        val d = BackupData(settings = mapOf(
            "textZoom" to 500, "bottomSizeLevel" to -1, "localColumns" to 2, "theme" to 3,
            "blockThirdPartyCookies" to "yes", "searchEngine" to "javascript:alert(1)", "homePage" to "ftp://x/",
            "bottomMainActions" to listOf("BACK", "NOPE"), "bottomSubActions" to List(9) { "BACK" },
            "pieActions" to emptyList<String>(), "appLanguage" to "xx", "unknownKey" to true,
            "cookieJar" to "x", "textZoom2" to 1,
        ))
        val p = BackupValidator.validateData(BackupSource.NATIVE, d)
        assertTrue(p.data.settings!!.isEmpty())
        assertEquals(14, p.excluded.size)
    }

    @Test fun boundariesAccepted() {
        val d = BackupData(settings = mapOf(
            "textZoom" to 50, "minFontSize" to 24, "bottomSizeLevel" to 0, "localColumns" to 6,
            "bottomSubActions" to emptyList<String>(), "homePage" to "orbit://home", "textZoom3" to 1,
        ))
        val p = BackupValidator.validateData(BackupSource.NATIVE, d)
        assertEquals(6, p.data.settings!!.size)
        assertEquals(1, p.excluded.size)
    }

    @Test fun integerValuedDoubleIsNormalized() {
        assertEquals(120, BackupSettings.normalize("textZoom", 120.0))
        assertEquals(null, BackupSettings.normalize("textZoom", 120.5))
    }
}
