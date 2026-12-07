package com.orbit.browser.ui.home

import com.orbit.browser.R

/**
 * 새 설치의 로컬 페이지 기본 항목 (W26, 사용자 결정). 제목(문자열 자원)과 주소, 이 순서로 넣는다.
 * 이미 쓰던 설치와 항목이 하나라도 있는 로컬 페이지에는 넣지 않는다. 아이콘은 다른 항목과 같이 파비콘 캐시에서 온다
 * (그 사이트를 한 번 열기 전에는 글자 이니셜).
 */
object HomeSeed {
    val items: List<Pair<Int, String>> = listOf(
        R.string.home_seed_naver to "https://m.naver.com/",
        R.string.home_seed_daum to "https://m.daum.net/",
        R.string.home_seed_google to "https://www.google.com/",
        R.string.home_seed_youtube to "https://m.youtube.com/",
        R.string.home_seed_weather to "https://www.weather.go.kr/",
        R.string.home_seed_gov24 to "https://plus.gov.kr/",
        R.string.home_seed_chatgpt to "https://chatgpt.com/",
        R.string.home_seed_gemini to "https://gemini.google.com/",
    )
}
