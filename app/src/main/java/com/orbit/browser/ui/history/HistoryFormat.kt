package com.orbit.browser.ui.history

import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** 방문 기록의 날짜·시간 표시. Android에 의존하지 않아 단위 시험이 된다. */
object HistoryFormat {

    /** 오늘/어제/올해/그 밖. time<=0이면 빈 문자열. */
    fun date(
        time: Long, now: Long, locale: Locale,
        today: String, yesterday: String, tz: TimeZone = TimeZone.getDefault()
    ): String {
        if (time <= 0L) return ""
        val t = cal(time, locale, tz)
        val n = cal(now, locale, tz)
        val diffDays = dayNumber(n) - dayNumber(t)
        return when {
            diffDays == 0L -> today
            diffDays == 1L -> yesterday
            t.get(Calendar.YEAR) == n.get(Calendar.YEAR) -> fmt(monthDay(locale), locale, tz, time)
            else -> fullDate(time, locale, tz)
        }
    }

    /** 로케일 짧은 시간. time<=0이면 빈 문자열. */
    fun time(time: Long, locale: Locale, tz: TimeZone = TimeZone.getDefault()): String {
        if (time <= 0L) return ""
        val f = DateFormat.getTimeInstance(DateFormat.SHORT, locale)
        f.timeZone = tz
        return f.format(Date(time))
    }

    private fun monthDay(locale: Locale) = if (locale.language == "ko") "M월 d일" else "MMM d"

    private fun fullDate(time: Long, locale: Locale, tz: TimeZone): String =
        if (locale.language == "ko") fmt("yyyy. M. d.", locale, tz, time)
        else DateFormat.getDateInstance(DateFormat.SHORT, locale).also { it.timeZone = tz }.format(Date(time))

    private fun fmt(pattern: String, locale: Locale, tz: TimeZone, time: Long): String =
        SimpleDateFormat(pattern, locale).also { it.timeZone = tz }.format(Date(time))

    private fun cal(ms: Long, locale: Locale, tz: TimeZone): Calendar =
        Calendar.getInstance(tz, locale).also { it.timeInMillis = ms }

    /** 연·월·일을 하루 단위 순번으로 바꿔 날짜 차이를 센다(서머타임에도 안전). */
    private fun dayNumber(c: Calendar): Long {
        val utc = Calendar.getInstance(TimeZone.getTimeZone("UTC"))
        utc.clear()
        utc.set(c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH))
        return utc.timeInMillis / 86_400_000L
    }
}
