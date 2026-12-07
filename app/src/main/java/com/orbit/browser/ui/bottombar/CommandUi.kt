package com.orbit.browser.ui.bottombar

import android.content.Context
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import com.orbit.browser.R
import com.orbit.browser.browser.command.Command

/** Command to icon and name mapping (spec 4.2, 5.6). Shared by the bar, config screen and menu. */
object CommandUi {

    /** Material Symbols name (spec 4.2 table). The drawable is `ic_<name>`. */
    fun symbolName(c: Command, loading: Boolean = false): String = when (c) {
        Command.BACK -> "arrow_back"
        Command.FORWARD -> "arrow_forward"
        Command.NEW_TAB -> "add"
        Command.RELOAD -> if (loading) "close" else "refresh"
        Command.CLOSE_TAB -> "close"
        Command.CLOSE_OTHER_TABS -> "tab_close"
        Command.BOOKMARKS -> "bookmarks"
        Command.ADD_BOOKMARK -> "bookmark"
        Command.TAB_LIST -> "tab"
        Command.BROWSER_FULLSCREEN -> "fullscreen"
        Command.FIND_IN_PAGE -> "search"
        Command.FOCUS_ADDRESS -> "edit_square"
        Command.SETTINGS -> "settings"
        Command.MENU -> "more_vert"
        Command.SWITCH_BAR_ROW -> "swap_vert"
        Command.EXIT -> "logout"
        Command.PREVIOUS_TAB -> "tab_previous"   // W6: Material Symbols reply
        Command.NEXT_TAB -> "tab_next"           // W6: Material Symbols forward
        Command.CAPTURE_VIEWPORT -> "screenshot"
        Command.SCROLL_TOP -> "vertical_align_top"
        Command.SCROLL_BOTTOM -> "vertical_align_bottom"
        Command.HOME -> "home"
        Command.SHARE -> "share"
        // W8: 홈 화면에 추가와 로컬 페이지에 추가가 같은 아이콘이던 것을 구분
        Command.PIN_SHORTCUT -> "add_to_home_screen"
        Command.ADD_TO_LOCAL -> "dashboard_customize"
        Command.OPEN_EXTERNALLY -> "open_in_new"
        Command.COPY_URL -> "content_copy"
        Command.PAGE_UP -> "keyboard_arrow_up"
        Command.PAGE_DOWN -> "keyboard_arrow_down"
        Command.FAST_BACK -> "fast_rewind"
        Command.DESKTOP_SITE -> "desktop_windows"
        Command.SITE_SETTINGS -> "tune"
        Command.PRINT -> "print"
        Command.HISTORY -> "history"
        Command.DOWNLOADS -> "download"
        Command.TOGGLE_DARK_WEB -> "dark_mode"
        Command.GESTURE_DRAW -> "gesture"
        Command.NEW_PRIVATE_TAB -> "visibility_off"
    }

    // Fallback to the old icons until THEME's new ones land. Looked up by name so the build never breaks.
    private val legacy = mapOf(
        "arrow_back" to "ic_back", "arrow_forward" to "ic_forward", "add" to "ic_add",
        "refresh" to "ic_refresh", "close" to "ic_close", "bookmark" to "ic_bookmark",
        "tab" to "ic_tabs", "search" to "ic_search", "settings" to "ic_settings",
        "more_vert" to "ic_more", "logout" to "ic_exit", "home" to "ic_home",
        "share" to "ic_share", "desktop_windows" to "ic_desktop", "print" to "ic_print",
        "history" to "ic_history", "visibility_off" to "ic_incognito",
    )

    @DrawableRes
    fun icon(context: Context, c: Command, loading: Boolean = false): Int {
        val name = symbolName(c, loading)
        val res = context.resources
        val pkg = context.packageName
        for (n in listOfNotNull("ic_$name", legacy[name], "ic_more")) {
            val id = res.getIdentifier(n, "drawable", pkg)
            if (id != 0) return id
        }
        return 0
    }

    @StringRes
    fun label(c: Command, loading: Boolean = false): Int = when (c) {
        Command.BACK -> R.string.bar_cmd_back
        Command.FORWARD -> R.string.bar_cmd_forward
        Command.NEW_TAB -> R.string.bar_cmd_new_tab
        Command.RELOAD -> if (loading) R.string.bar_cmd_stop else R.string.bar_cmd_reload
        Command.CLOSE_TAB -> R.string.bar_cmd_close_tab
        Command.BOOKMARKS -> R.string.bar_cmd_bookmarks
        Command.TAB_LIST -> R.string.bar_cmd_tab_list
        Command.BROWSER_FULLSCREEN -> R.string.bar_cmd_fullscreen
        Command.FIND_IN_PAGE -> R.string.bar_cmd_find
        Command.SETTINGS -> R.string.bar_cmd_settings
        Command.MENU -> R.string.bar_cmd_menu
        Command.FOCUS_ADDRESS -> R.string.bar_cmd_focus_address
        Command.EXIT -> R.string.bar_cmd_exit
        Command.PREVIOUS_TAB -> R.string.bar_cmd_previous_tab
        Command.NEXT_TAB -> R.string.bar_cmd_next_tab
        Command.CAPTURE_VIEWPORT -> R.string.bar_cmd_capture
        Command.SCROLL_TOP -> R.string.bar_cmd_scroll_top
        Command.SCROLL_BOTTOM -> R.string.bar_cmd_scroll_bottom
        Command.HOME -> R.string.bar_cmd_home
        Command.SHARE -> R.string.bar_cmd_share
        Command.PIN_SHORTCUT -> R.string.bar_cmd_pin_shortcut
        Command.OPEN_EXTERNALLY -> R.string.bar_cmd_open_externally
        Command.COPY_URL -> R.string.bar_cmd_copy_url
        Command.CLOSE_OTHER_TABS -> R.string.bar_cmd_close_other_tabs
        Command.PAGE_UP -> R.string.bar_cmd_page_up
        Command.PAGE_DOWN -> R.string.bar_cmd_page_down
        Command.FAST_BACK -> R.string.bar_cmd_fast_back
        Command.ADD_TO_LOCAL -> R.string.bar_cmd_add_to_local
        Command.ADD_BOOKMARK -> R.string.bar_cmd_add_bookmark
        Command.DESKTOP_SITE -> R.string.bar_cmd_desktop_site
        Command.SITE_SETTINGS -> R.string.bar_cmd_site_settings
        Command.PRINT -> R.string.bar_cmd_print
        Command.HISTORY -> R.string.bar_cmd_history
        Command.DOWNLOADS -> R.string.bar_cmd_downloads
        Command.TOGGLE_DARK_WEB -> R.string.bar_cmd_dark_web
        Command.GESTURE_DRAW -> R.string.bar_cmd_gesture_draw
        Command.NEW_PRIVATE_TAB -> R.string.bar_cmd_new_private_tab
        Command.SWITCH_BAR_ROW -> R.string.bar_cmd_switch_row
    }
}
