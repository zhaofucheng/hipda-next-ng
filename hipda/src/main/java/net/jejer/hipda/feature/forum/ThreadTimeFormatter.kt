package net.jejer.hipda.feature.forum

import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit
import java.util.Locale

private val DISCUZ_DATE_TIME_REGEX = Regex("""^(\d{4})-(\d{1,2})-(\d{1,2})(?:\s+(\d{1,2}):(\d{2})(?::(\d{2}))?)?$""")

/** Forum rows always show the original publication date. Preserve unknown site labels. */
fun formatFullThreadDate(raw: String, referenceDate: LocalDate? = null): String {
    val text = raw.trim()
    if (referenceDate != null) {
        when (text.substringBefore(' ')) {
            "今天" -> return referenceDate.toString()
            "昨天" -> return referenceDate.minusDays(1).toString()
            "前天" -> return referenceDate.minusDays(2).toString()
        }
    }
    val match = DISCUZ_DATE_TIME_REGEX.matchEntire(text) ?: return text
    val (year, month, day) = match.destructured
    return try {
        LocalDate.of(year.toInt(), month.toInt(), day.toInt()).toString()
    } catch (_: java.time.DateTimeException) {
        text
    }
}

/** 论坛列表精简绝对时间（今日 `HH:mm`、昨日 [yesterdayLabel]、前日 [dayBeforeYesterdayLabel]、当年 `MM-dd`、跨年 `yyyy-MM-dd`；无法解析原文透传）。 */
fun formatThreadTime(
    raw: String,
    referenceDate: LocalDate,
    yesterdayLabel: String,
    dayBeforeYesterdayLabel: String = "前天",
): String {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return ""
    val m = DISCUZ_DATE_TIME_REGEX.matchEntire(trimmed) ?: return trimmed
    val date = runCatching { LocalDate.of(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt()) }.getOrNull() ?: return trimmed
    val timeText = if (m.groupValues[4].isNotEmpty() && m.groupValues[5].isNotEmpty()) {
        val hour = m.groupValues[4].toIntOrNull() ?: return trimmed
        val minute = m.groupValues[5].toIntOrNull() ?: return trimmed
        val secOk = m.groupValues[6].isEmpty() || (m.groupValues[6].toIntOrNull() in 0..59)
        if (hour !in 0..23 || minute !in 0..59 || !secOk) return trimmed
        String.format(Locale.US, "%02d:%02d", hour, minute)
    } else null
    return when {
        date == referenceDate -> timeText ?: trimmed
        date == referenceDate.minusDays(1) -> yesterdayLabel
        date == referenceDate.minusDays(2) -> dayBeforeYesterdayLabel
        date.year == referenceDate.year -> String.format(Locale.US, "%02d-%02d", date.monthValue, date.dayOfMonth)
        else -> String.format(Locale.US, "%04d-%02d-%02d", date.year, date.monthValue, date.dayOfMonth)
    }
}

/**
 * 帖子楼层人性化相对时间格式化：
 * - `< 1 分钟` -> `刚刚`；`< 1 小时` -> `N分钟前`；`< 24 小时` -> `N小时前`；
 * - `昨天 HH:mm` / `前天 HH:mm`；`3–29 天` -> `N天前`；`1–11 个月` -> `N个月前`；`≥ 1 年` -> `N年前`。
 */
fun formatRelativePostTime(
    raw: String,
    now: LocalDateTime = LocalDateTime.now(),
    justNowLabel: String = "刚刚",
    yesterdayLabel: String = "昨天",
    dayBeforeYesterdayLabel: String = "前天",
): String {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return ""
    val m = DISCUZ_DATE_TIME_REGEX.matchEntire(trimmed) ?: return trimmed
    val date = runCatching {
        LocalDate.of(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt())
    }.getOrNull() ?: return trimmed

    val hasTime = m.groupValues[4].isNotEmpty() && m.groupValues[5].isNotEmpty()
    val hour = if (hasTime) m.groupValues[4].toIntOrNull() ?: return trimmed else 0
    val minute = if (hasTime) m.groupValues[5].toIntOrNull() ?: return trimmed else 0
    val second = if (m.groupValues[6].isNotEmpty()) m.groupValues[6].toIntOrNull() ?: return trimmed else 0
    if (hour !in 0..23 || minute !in 0..59 || second !in 0..59) return trimmed

    val postDateTime = date.atTime(hour, minute, second)
    val today = now.toLocalDate()

    if (hasTime) {
        val diffMinutes = Duration.between(postDateTime, now).toMinutes()
        if (diffMinutes < 1L && date >= today) return justNowLabel
        if (diffMinutes in 1L..59L) return "${diffMinutes}分钟前"
        val diffHours = diffMinutes / 60L
        if (diffHours in 1L..23L && date >= today.minusDays(1)) {
            if (date == today) return "${diffHours}小时前"
            if (diffHours <= 12L) return "${diffHours}小时前"
        }
    }

    val hhMm = if (hasTime) String.format(Locale.US, " %02d:%02d", hour, minute) else ""
    if (date == today.minusDays(1)) return "$yesterdayLabel$hhMm"
    if (date == today.minusDays(2)) return "$dayBeforeYesterdayLabel$hhMm"

    val daysBetween = ChronoUnit.DAYS.between(date, today)
    return when {
        daysBetween <= 0L -> if (hasTime) String.format(Locale.US, "%02d:%02d", hour, minute) else justNowLabel
        daysBetween < 30L -> "${daysBetween}天前"
        daysBetween < 365L -> "${(daysBetween / 30L).coerceAtLeast(1L)}个月前"
        else -> "${(daysBetween / 365L).coerceAtLeast(1L)}年前"
    }
}
