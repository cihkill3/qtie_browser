package com.orbit.browser.media

/**
 * 자동 다크(forceDarkWeb)가 영상 기본 제어부 위치바를 반전시켜 안 보이게 하는 문제의 보정 (명세 5.8).
 * 자동 다크가 걸렸고 페이지가 자체 다크가 아닐 때만 위치바에 반전을 한 번 더 건다.
 */
object DarkControlsFix {

    const val STYLE_ID = "orbit-media-dark-fix"

    private const val CSS =
        "video::-webkit-media-controls-timeline{filter:invert(1) hue-rotate(180deg)!important}"

    /** 자동 다크가 걸려 있을 때만 보정 CSS, 아니면 빈 문자열. */
    fun cssFor(darkActive: Boolean): String = if (darkActive) CSS else ""

    /**
     * 페이지에서 실행할 JS. 영상이 있고 페이지가 스스로 다크(color-scheme: dark)가 아닐 때만
     * 스타일을 넣고, darkActive가 false면 넣었던 스타일을 뺀다.
     * 페이지 자체 다크는 자동 다크가 걸리지 않으므로 보정하면 오히려 반전된다.
     */
    fun scriptFor(darkActive: Boolean): String {
        val css = cssFor(darkActive)
        val body = if (css.isEmpty()) {
            "if(s)s.remove();"
        } else {
            "if(s||!document.querySelector('video'))return;" +
                "var d=document.documentElement;if(!d)return;" +
                "var m=document.querySelector('meta[name=color-scheme]');" +
                "var cs=(getComputedStyle(d).colorScheme||'')+' '+(m?m.content:'');" +
                "if(/dark/.test(cs))return;" +
                "s=document.createElement('style');s.id='$STYLE_ID';" +
                "s.textContent='$css';(document.head||d).appendChild(s);"
        }
        return "(function(){try{var s=document.getElementById('$STYLE_ID');$body}catch(e){}})()"
    }
}
