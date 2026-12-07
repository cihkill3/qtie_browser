package com.orbit.browser.browser

import java.net.URI
import java.net.URLEncoder

/**
 * 길게 누르기 메뉴의 순수 로직(W17-LPMENU, W15-제안 1.3). Android 클래스에 의존하지 않아 JVM 시험이 가능하다.
 */
object LongPressItems {

    /** 누른 곳의 링크·이미지 정보. 둘 다 비면 메뉴를 만들지 않는다. */
    data class Target(
        val linkUrl: String? = null,
        val linkText: String? = null,
        val imageUrl: String? = null,
        val imageAlt: String? = null,
    ) {
        val isEmpty: Boolean get() = linkUrl.isNullOrEmpty() && imageUrl.isNullOrEmpty()
    }

    enum class Item {
        NEW_TAB, BACKGROUND_TAB, INCOGNITO_TAB, OPEN_EXTERNAL, COPY_LINK, COPY_LINK_TEXT, SHARE_LINK,
        OPEN_IMAGE, SAVE_IMAGE, SEARCH_IMAGE, COPY_IMAGE_URL, SHARE_IMAGE,
        BLOCK,
    }

    fun isHttp(url: String?): Boolean {
        val u = url?.trim()?.lowercase() ?: return false
        return u.startsWith("http://") || u.startsWith("https://")
    }

    /** 묶음 목록(묶음 사이는 구분선). 시크릿이면 "새 탭"이 시크릿으로 열리므로 "시크릿 탭에서 열기"를 뺀다. */
    fun groups(t: Target, incognito: Boolean): List<List<Item>> {
        val out = ArrayList<List<Item>>()
        val link = t.linkUrl?.takeIf { it.isNotEmpty() }
        val image = t.imageUrl?.takeIf { it.isNotEmpty() }
        if (link != null) {
            if (isHttp(link)) {
                val g = ArrayList<Item>()
                g += Item.NEW_TAB
                g += Item.BACKGROUND_TAB
                if (!incognito) g += Item.INCOGNITO_TAB
                g += Item.OPEN_EXTERNAL
                g += Item.COPY_LINK
                if (!t.linkText.isNullOrBlank()) g += Item.COPY_LINK_TEXT
                g += Item.SHARE_LINK
                out += g
            } else {
                // tel:, mailto: 등은 다른 앱으로 열기·주소 복사·공유만
                out += listOf(Item.OPEN_EXTERNAL, Item.COPY_LINK, Item.SHARE_LINK)
            }
        }
        if (image != null) {
            if (isHttp(image)) {
                out += listOf(Item.OPEN_IMAGE, Item.SAVE_IMAGE, Item.SEARCH_IMAGE, Item.COPY_IMAGE_URL, Item.SHARE_IMAGE)
            } else {
                // data: 등은 저장·검색을 못 하므로 주소 복사만
                out += listOf(Item.COPY_IMAGE_URL)
            }
        }
        if ((link != null && isHttp(link)) || (image != null && isHttp(image))) out += listOf(Item.BLOCK)
        return out
    }

    // ---------------------------------------------------------------- 이미지 검색 (Q3)

    const val LENS = "https://lens.google.com/uploadbyurl?url="
    const val BING = "https://www.bing.com/images/search?view=detailv2&iss=sbi&q=imgurl:"
    const val YANDEX = "https://yandex.com/images/search?rpt=imageview&url="

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    /** 설정된 검색 엔진 주소(템플릿)가 이미지 주소 검색을 지원하면 그것, 아니면 Google Lens. */
    fun imageSearchUrl(engineTemplate: String?, imageUrl: String): String {
        val host = hostOf(engineTemplate?.replace("%s", "x") ?: "")?.lowercase().orEmpty()
        val base = when {
            host.contains("bing.com") -> BING
            host.startsWith("yandex.") || host.contains(".yandex.") -> YANDEX
            else -> LENS // Google 포함. 나머지 엔진은 주소 검색 미지원
        }
        return base + enc(imageUrl)
    }

    // ---------------------------------------------------------------- 규칙 후보 (Q2)

    data class RuleCandidates(val address: String, val domain: String, val element: String?)

    fun hostOf(url: String): String? = try { URI(url.trim()).host } catch (_: Exception) { null }

    /**
     * 이 주소만(`||host/path`, 스킴·쿼리·조각 제거), 이 도메인(`||host^`), 이 요소 숨기기(`host##selector`).
     * 쿼리는 값이 매번 달라 규칙이 안 맞으므로 뺀다. 주소가 http가 아니면 null.
     */
    fun ruleCandidates(url: String, selector: String?, pageHost: String? = null): RuleCandidates? {
        if (!isHttp(url)) return null
        val uri = try { URI(url.trim()) } catch (_: Exception) { return null }
        val host = uri.host?.lowercase() ?: return null
        val path = uri.rawPath.orEmpty()
        val port = if (uri.port > 0) ":" + uri.port else ""
        val address = "||" + host + port + if (path.isEmpty() || path == "/") "^" else path
        // 요소 숨기기는 링크 주소가 아니라 지금 보고 있는 페이지의 도메인에 건다
        val elHost = pageHost?.lowercase()?.takeIf { it.isNotEmpty() } ?: host
        val el = selector?.takeIf { it.isNotBlank() }?.let { "$elHost##$it" }
        return RuleCandidates(address, "||$host^", el)
    }

    /** 규칙을 "내 규칙"(줄 단위) 끝에 덧붙인다. 이미 있으면 그대로. */
    fun appendRule(existing: String, rule: String): String {
        val r = rule.trim()
        if (r.isEmpty()) return existing
        if (existing.lines().any { it.trim() == r }) return existing
        return if (existing.isBlank()) r else existing.trimEnd('\n') + "\n" + r
    }

    /** 누른 요소를 찾아 안정적인 선택자를 돌려주는 페이지 스크립트(좌표는 CSS px). */
    fun selectorScript(cssX: Float, cssY: Float): String =
        "(function(){try{var vv=window.visualViewport;var e=document.elementFromPoint(" + cssX.toInt() + "+(vv?vv.offsetLeft:0)," + cssY.toInt() + "+(vv?vv.offsetTop:0));" +
            "if(!e)return '';var n=e.closest('a,img')||e;" +
            "if(n.id&&/^[A-Za-z][\\w-]*$/.test(n.id))return '#'+n.id;" +
            "var t=n.tagName.toLowerCase();var at=t=='a'?'href':'src';var v=n.getAttribute(at)||'';" +
            "if(!v&&t=='a'){var im=n.querySelector('img');if(im){t='img';at='src';v=im.getAttribute('src')||''}}" +
            "if(!v)return '';" +
            "v=v.split('#')[0].split('?')[0];if(v.length>80)v=v.substring(v.length-80);" +
            "return t+'['+at+'*=\"'+v.replace(/([\\\\\"])/g,'\\\\\$1')+'\"]'}catch(x){return ''}})()"

    /** 누른 지점의 가장 가까운 링크(a[href])와 글자를 "href
text"로 돌려주는 페이지 스크립트. requestFocusNodeHref가 비었을 때의 보완. */
    fun linkScript(cssX: Float, cssY: Float): String =
        "(function(){try{var vv=window.visualViewport;var e=document.elementFromPoint(" + cssX.toInt() + "+(vv?vv.offsetLeft:0)," +
            cssY.toInt() + "+(vv?vv.offsetTop:0));var a=e&&e.closest('a[href]');if(!a)return '';" +
            "return a.href+'\\n'+(a.innerText||a.title||'')}catch(x){return ''}})()"

    /** 스크립트가 선택자를 못 찾았을 때: 주소 끝 일부로 만든다. */
    fun fallbackSelector(t: Target): String? {
        fun tail(u: String) = u.substringBefore('#').substringBefore('?').takeLast(80)
        val img = t.imageUrl?.takeIf { isHttp(it) }
        if (img != null) return "img[src*=\"" + tail(img).replace("\"", "") + "\"]"
        val a = t.linkUrl?.takeIf { isHttp(it) } ?: return null
        return "a[href*=\"" + tail(a).replace("\"", "") + "\"]"
    }
}
