package net.jejer.hipda.feature.forum

import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit
import net.jejer.hipda.data.settings.ThreadListTime
import net.jejer.hipda.data.threadlist.ThreadDate
import net.jejer.hipda.data.threadlist.parseThreadDate
import net.jejer.hipda.parser.threadlist.ThreadSummary

private val ThreadDate.minutes: String? get() = time?.withSecond(0)?.toString()

private fun ThreadDate.fullText(referenceDate: LocalDate? = null, todayLabel: String? = null): String {
    val day = if (todayLabel != null && date == referenceDate) todayLabel else date.toString()
    return if (time == null) day else "$day $minutes"
}

/** 按站点精度显示时间。只有日期时不补午夜，未知格式原样保留。 */
fun formatFullThreadDate(raw: String, referenceDate: LocalDate? = null): String =
    parseThreadDate(raw, referenceDate)?.fullText() ?: raw.trim()

internal fun ThreadSummary.listTime(
    mode: ThreadListTime,
    firstPostTime: String?,
    referenceDate: LocalDate?,
    todayLabel: String? = null,
): String {
    val last = timeUpdate
    return if (mode == ThreadListTime.LAST_REPLY && !last.isNullOrBlank()) {
        parseThreadDate(last, referenceDate)?.fullText(referenceDate, todayLabel) ?: last.trim()
    } else {
        creationTime(firstPostTime, referenceDate, todayLabel)
    }
}

/** 版块只给日期时复用首楼。仅当楼主为唯一发言人且日期一致时，末帖才是首帖。 */
internal fun ThreadSummary.creationTime(firstPostTime: String?, referenceDate: LocalDate?, todayLabel: String? = null): String {
    val listed = parseThreadDate(timeCreate, referenceDate)
    if (listed?.time != null) return listed.fullText(referenceDate, todayLabel)
    val first = firstPostTime?.let { parseThreadDate(it, referenceDate) }
    if (first?.time != null && (listed == null || first.date == listed.date)) return first.fullText(referenceDate, todayLabel)
    if (listed != null && replyCount == 0 && author.isNotBlank() && lastPostAuthor == author) {
        val last = timeUpdate?.let { parseThreadDate(it, referenceDate) }
        if (last?.date == listed.date && last.time != null) return last.fullText(referenceDate, todayLabel)
    }
    return listed?.fullText(referenceDate, todayLabel) ?: timeCreate.trim()
}

/** 论坛列表精简绝对时间（今日 `HH:mm`、昨日 [yesterdayLabel]、前日 [dayBeforeYesterdayLabel]、当年 `MM-dd`、跨年 `yyyy-MM-dd`；无法解析原文透传）。 */
fun formatThreadTime(
    raw: String,
    referenceDate: LocalDate,
    yesterdayLabel: String,
    dayBeforeYesterdayLabel: String = "前天",
): String {
    val parsed = parseThreadDate(raw) ?: return raw.trim()
    val date = parsed.date
    return when {
        date == referenceDate -> parsed.minutes ?: raw.trim()
        date == referenceDate.minusDays(1) -> yesterdayLabel
        date == referenceDate.minusDays(2) -> dayBeforeYesterdayLabel
        date.year == referenceDate.year -> date.toString().substring(5)
        else -> date.toString()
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
    val parsed = parseThreadDate(raw) ?: return raw.trim()
    val date = parsed.date
    val today = now.toLocalDate()

    if (parsed.time != null) {
        val postDateTime = date.atTime(parsed.time)
        val diffMinutes = Duration.between(postDateTime, now).toMinutes()
        if (diffMinutes < 1L && date >= today) return justNowLabel
        if (diffMinutes in 1L..59L) return "${diffMinutes}分钟前"
        val diffHours = diffMinutes / 60L
        if (diffHours in 1L..23L && date >= today.minusDays(1)) {
            if (date == today) return "${diffHours}小时前"
            if (diffHours <= 12L) return "${diffHours}小时前"
        }
    }

    val hhMm = parsed.minutes?.let { " $it" }.orEmpty()
    if (date == today.minusDays(1)) return "$yesterdayLabel$hhMm"
    if (date == today.minusDays(2)) return "$dayBeforeYesterdayLabel$hhMm"

    val daysBetween = ChronoUnit.DAYS.between(date, today)
    return when {
        daysBetween <= 0L -> parsed.minutes ?: justNowLabel
        daysBetween < 30L -> "${daysBetween}天前"
        daysBetween < 365L -> "${(daysBetween / 30L).coerceAtLeast(1L)}个月前"
        else -> "${(daysBetween / 365L).coerceAtLeast(1L)}年前"
    }
}
