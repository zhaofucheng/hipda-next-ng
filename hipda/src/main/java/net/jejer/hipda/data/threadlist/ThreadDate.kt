package net.jejer.hipda.data.threadlist

import java.time.LocalDate
import java.time.LocalTime
import net.jejer.hipda.parser.threadlist.ThreadSummary

private val DISCUZ_DATE_TIME_REGEX = Regex("""(?:(\d{4})-(\d{1,2})-(\d{1,2})|(今天|昨天|前天))(?:\s+(\d{1,2}):(\d{2})(?::(\d{2}))?)?""")

internal data class ThreadDate(val date: LocalDate, val time: LocalTime?)

internal fun parseThreadDate(text: String, referenceDate: LocalDate? = null): ThreadDate? {
    val match = DISCUZ_DATE_TIME_REGEX.matchEntire(text.trim()) ?: return null
    val (year, month, day, relative, hour, minute, second) = match.destructured
    return try {
        val date = when (relative) {
            "今天" -> referenceDate ?: return null
            "昨天" -> referenceDate?.minusDays(1) ?: return null
            "前天" -> referenceDate?.minusDays(2) ?: return null
            else -> LocalDate.of(year.toInt(), month.toInt(), day.toInt())
        }
        val time = if (hour.isEmpty()) null else LocalTime.of(hour.toInt(), minute.toInt(), second.toIntOrNull() ?: 0)
        ThreadDate(date, time)
    } catch (_: java.time.DateTimeException) {
        null
    }
}

/** 在入缓存时锚定站点相对日期，翻页或跨天后不重新解释旧页的「今天」。 */
internal fun String.withAbsoluteDate(receivedOn: LocalDate): String {
    val raw = trim()
    if (!raw.startsWith("今天") && !raw.startsWith("昨天") && !raw.startsWith("前天")) return this
    val parsed = parseThreadDate(raw, receivedOn) ?: return this
    return parsed.date.toString() + raw.drop(2)
}

internal fun ThreadSummary.withAbsoluteDates(receivedOn: LocalDate): ThreadSummary {
    val created = timeCreate.withAbsoluteDate(receivedOn)
    val updated = timeUpdate?.withAbsoluteDate(receivedOn)
    return if (created == timeCreate && updated == timeUpdate) this else copy(timeCreate = created, timeUpdate = updated)
}
