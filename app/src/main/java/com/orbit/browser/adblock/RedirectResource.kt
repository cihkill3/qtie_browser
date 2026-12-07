package com.orbit.browser.adblock

/**
 * 엔진이 돌려준 redirect 리소스 (W14). 엔진 형식은 `data:<mime>;base64,<본문>`.
 * 예: 광고 SDK 대신 빈 함수만 가진 google-ima.js, 1x1.gif, noop.js.
 */
class RedirectResource(val mime: String, val body: ByteArray) {
    companion object {
        fun parse(dataUrl: String?): RedirectResource? {
            if (dataUrl == null || !dataUrl.startsWith("data:")) return null
            val comma = dataUrl.indexOf(',')
            if (comma < 0) return null
            val meta = dataUrl.substring(5, comma)
            val payload = dataUrl.substring(comma + 1)
            val base64 = meta.endsWith(";base64")
            val mime = (if (base64) meta.removeSuffix(";base64") else meta).substringBefore(';').ifEmpty { "text/plain" }
            val body = try {
                if (base64) java.util.Base64.getDecoder().decode(payload)
                else java.net.URLDecoder.decode(payload, "UTF-8").toByteArray()
            } catch (_: IllegalArgumentException) { return null }
            return RedirectResource(mime, body)
        }
    }
}
