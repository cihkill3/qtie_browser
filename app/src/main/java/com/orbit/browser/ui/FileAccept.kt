package com.orbit.browser.ui

/**
 * 파일 올리기(<input type=file>)의 accept 해석과 선택 결과 정리. Android 클래스를 쓰지 않아 단위 시험이 된다 (W22).
 */
object FileAccept {

    /**
     * accept 속성 → MIME 종류 목록. 빈 목록은 "아무 파일".
     * 항목은 MIME("image/png"나 image 전체)이거나 확장자(".jpg")이고, 한 칸에 쉼표로 여럿 들어올 수도 있다.
     * 해석하지 못한 항목이 하나라도 있으면 제한하지 않는다: 좁혀서 원하는 파일이 흐리게 나오는 쪽이 더 나쁘다.
     */
    fun mimeTypes(accept: Array<String>?, extToMime: (String) -> String?): List<String> {
        val out = LinkedHashSet<String>()
        for (raw in accept.orEmpty()) for (part in raw.split(',')) {
            val t = part.trim().lowercase()
            if (t.isEmpty()) continue
            if (t == "*/*" || t == "*") return emptyList()
            val mime = when {
                t.startsWith(".") -> extToMime(t.substring(1))
                t.indexOf('/') in 1 until t.length - 1 -> t
                else -> null
            } ?: return emptyList()
            out.add(mime)
        }
        return out.toList()
    }

    /** 이 종류(image·video·audio)를 받을 수 있는가. 제한이 없으면 받는다. */
    fun wants(types: List<String>, top: String): Boolean = types.isEmpty() || types.any { it.startsWith("$top/") }

    /** 이 종류만 받는가. */
    fun only(types: List<String>, top: String): Boolean = types.isNotEmpty() && types.all { it.startsWith("$top/") }

    /** 선택 화면에 넘길 종류: 하나면 그것, 여럿이 같은 갈래(예: 모두 image)면 그 갈래 전체, 아니면 모든 파일. */
    fun pickType(types: List<String>): String = when {
        types.isEmpty() -> "*/*"
        types.size == 1 -> types[0]
        else -> types.map { it.substringBefore('/') }.distinct().singleOrNull()?.let { "$it/*" } ?: "*/*"
    }

    /**
     * 캐시에 복사할 파일의 이름. 제공자가 알려 준 표시 이름에서 경로 구분자·제어 문자를 빼고 길이를 줄인다.
     * 이름이 없으면 "file", 확장자가 없으면 종류([mime])에 맞는 확장자를 붙인다(페이지와 서버가 이름으로 형식을 보는 일이 많다).
     */
    fun safeName(display: String?, mime: String?, extOf: (String) -> String?): String {
        var name = display.orEmpty().map { if (it == '/' || it == '\\' || it == ':' || it.code < 0x20 || it.code == 0x7f) '_' else it }
            .joinToString("").trim().trim('.')
        if (name.length > 120) {
            val dot = name.lastIndexOf('.')
            val ext = if (dot > 0 && name.length - dot <= 12) name.substring(dot) else ""
            name = name.take(120 - ext.length) + ext
        }
        if (name.isEmpty()) name = "file"
        val dot = name.lastIndexOf('.')
        val hasExt = dot > 0 && dot < name.length - 1 && name.length - dot <= 12
        if (!hasExt) {
            val ext = mime?.lowercase()?.takeIf { it.isNotEmpty() && it != "application/octet-stream" }?.let(extOf)
            if (!ext.isNullOrEmpty()) name = "$name.$ext"
        }
        return name
    }

    /**
     * 페이지에 돌려줄 목록. [picked]: 선택 화면이 돌려준 것(여러 개는 ClipData, 하나는 data), [shot]: 카메라가 우리 파일에 찍은 사진.
     * 취소했거나 아무것도 없으면 null(페이지에는 취소로 간다). 하나만 받는 입력에는 하나만 준다.
     */
    fun <T> result(ok: Boolean, picked: List<T>, shot: T?, multiple: Boolean): List<T>? {
        if (!ok) return null
        var list = picked.distinct()
        if (list.isEmpty() && shot != null) list = listOf(shot)
        if (list.isEmpty()) return null
        return if (multiple) list else list.take(1)
    }
}
