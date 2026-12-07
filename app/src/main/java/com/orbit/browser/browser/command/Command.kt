package com.orbit.browser.browser.command

/**
 * 하단바·메뉴가 실행하는 명령 (명세 5.6).
 *
 * [id]는 설정(`bottomMainActions`, `bottomSubActions`)과 백업에 저장되는 문자열이다.
 * 바꾸면 저장된 값이 깨지므로 이름을 바꾸지 않는다.
 * [modNumber]는 TF Mod 내보내기의 숫자 ID (가져오기 변환용). 0이면 Mod에 없는 새 명령.
 */
enum class Command(val id: String, val modNumber: Int = 0) {
    BACK("BACK", 1),
    FORWARD("FORWARD", 2),
    NEW_TAB("NEW_TAB", 3),
    RELOAD("RELOAD", 4),
    CLOSE_TAB("CLOSE_TAB", 5),
    BOOKMARKS("BOOKMARKS", 6),
    TAB_LIST("TAB_LIST", 7),
    BROWSER_FULLSCREEN("BROWSER_FULLSCREEN", 8),
    FIND_IN_PAGE("FIND_IN_PAGE", 9),
    SETTINGS("SETTINGS", 11),
    MENU("MENU", 12),
    FOCUS_ADDRESS("FOCUS_ADDRESS", 15),
    EXIT("EXIT", 16),
    PREVIOUS_TAB("PREVIOUS_TAB", 17),
    NEXT_TAB("NEXT_TAB", 18),
    CAPTURE_VIEWPORT("CAPTURE_VIEWPORT", 20),
    SCROLL_TOP("SCROLL_TOP", 21),
    SCROLL_BOTTOM("SCROLL_BOTTOM", 22),
    HOME("HOME", 23),
    SHARE("SHARE", 24),
    PIN_SHORTCUT("PIN_SHORTCUT", 25),
    OPEN_EXTERNALLY("OPEN_EXTERNALLY", 26),
    COPY_URL("COPY_URL", 27),
    CLOSE_OTHER_TABS("CLOSE_OTHER_TABS", 28),
    PAGE_UP("PAGE_UP", 29),
    PAGE_DOWN("PAGE_DOWN", 30),
    FAST_BACK("FAST_BACK", 31),
    ADD_TO_LOCAL("ADD_TO_LOCAL", 101),
    ADD_BOOKMARK("ADD_BOOKMARK"),
    DESKTOP_SITE("DESKTOP_SITE"),
    SITE_SETTINGS("SITE_SETTINGS"),
    PRINT("PRINT"),
    HISTORY("HISTORY"),
    /** 다운로드 목록 (메뉴 5.9). */
    DOWNLOADS("DOWNLOADS"),
    NEW_PRIVATE_TAB("NEW_PRIVATE_TAB"),
    /** 메뉴의 `하단바 줄 바꾸기` (5.6). 하단바 줄에는 넣지 않는다. */
    SWITCH_BAR_ROW("SWITCH_BAR_ROW"),
    /** 웹 페이지 다크 모드 켜고 끄기 (W4, 메뉴·하단바). */
    TOGGLE_DARK_WEB("TOGGLE_DARK_WEB"),
    /** 그리기 제스처 한 획 모드 (D-30 보조 방식): 누른 뒤 웹 영역 어디서나 한 획. */
    GESTURE_DRAW("GESTURE_DRAW");

    companion object {
        private val byId = entries.associateBy { it.id }
        private val byMod = entries.filter { it.modNumber != 0 }.associateBy { it.modNumber }

        fun fromId(id: String): Command? = byId[id]

        /** Mod 숫자 → 명령. 넣지 않는 10·13·14·19번과 모르는 숫자는 null. */
        fun fromModNumber(n: Int): Command? = byMod[n]

        /** 하단바 기본 메인 줄 (5.6, W26 배포판 기본값). 서브 줄은 비어 있다. */
        val DEFAULT_MAIN_ROW: List<Command> =
            listOf(PREVIOUS_TAB, NEXT_TAB, BACK, FORWARD, TAB_LIST, FIND_IN_PAGE, CLOSE_TAB, SETTINGS)

        /** 한 줄에 놓을 수 있는 명령 수 (5.6). */
        const val MAX_PER_ROW = 8
    }
}

/**
 * 명령을 실제로 실행하는 쪽(INTEG에서 MainActivity가 구현).
 * 하단바·메뉴는 이 인터페이스만 보고 탭 목록이나 WebView를 직접 만지지 않는다 (6장).
 * 모든 메서드는 메인 스레드에서 부른다.
 */
interface CommandSink {
    /** 실행했으면 true. 비활성이거나 실패하면 false (실패를 성공으로 표시하지 않는다). */
    fun execute(c: Command): Boolean

    /** 지금 실행할 수 있는지 (예: 첫 탭에서 PREVIOUS_TAB은 false). */
    fun isEnabled(c: Command): Boolean

    /** 활성 상태가 바뀔 수 있을 때(탭 전환, 이동, 불러오기 시작·끝) 불린다. */
    fun addListener(l: () -> Unit)
}
