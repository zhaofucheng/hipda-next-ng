package net.jejer.hipda.feature.forum

import java.time.LocalDate
import net.jejer.hipda.data.settings.ThreadListTime
import net.jejer.hipda.data.threadlist.withAbsoluteDates
import net.jejer.hipda.parser.threadlist.ThreadSummary
import org.junit.Assert.assertEquals
import org.junit.Test

class ThreadTimeFormatterTest {
    @Test
    fun fullCreationDate_keepsYearPadsFieldsAndPreservesUnknownValues() {
        assertEquals("2026-03-05 07:06", formatFullThreadDate("2026-3-5 07:06"))
        assertEquals("2024-02-29", formatFullThreadDate(" 2024-2-29 "))
        assertEquals("2025-2-29", formatFullThreadDate("2025-2-29"))
        assertEquals("昨天", formatFullThreadDate("昨天"))
        assertEquals("2025-12-31 18:00", formatFullThreadDate("昨天 18:00", LocalDate.of(2026, 1, 1)))
        assertEquals("2026-11-28 08:05", formatFullThreadDate("今天 8:05:32", refDate))
        assertEquals("2026-1-1 27:00", formatFullThreadDate("2026-1-1 27:00"))
        assertEquals("前天 25:10", formatFullThreadDate("前天 25:10", refDate))
    }

    @Test
    fun creationTime_usesFirstPostWithoutConfusingLastReplyWithPublication() {
        val thread = ThreadSummary("1", "帖子", null, null, false, false, false, "作者", "7", null,
            "2026-3-5", "2026-3-5 19:30", "作者", "2", "8", false, 1)
        assertEquals("2026-03-05 07:06", thread.creationTime("2026-3-5 7:06:20", refDate))
        assertEquals("2026-03-05", thread.creationTime(null, refDate))
        assertEquals("2026-03-05", thread.creationTime("2026-03-04 22:30", refDate))
        assertEquals("2026-03-05", thread.creationTime("2026-03-05 25:00", refDate))
        assertEquals("2026-03-05 00:00", thread.creationTime("2026-03-05 0:00", refDate))
        val single = thread.copy(replyCountText = "0")
        assertEquals("2026-03-05 19:30", single.creationTime(null, refDate))
        assertEquals("2026-03-05", single.copy(lastPostAuthor = "他人").creationTime(null, refDate))
        assertEquals("2026-03-05 10:20", single.copy(timeCreate = "2026-3-5 10:20").creationTime("2026-3-5 07:00", refDate))
    }

    @Test
    fun listTime_usesSelectedFieldAndFallsBackWhenReplyTimeIsUnavailable() {
        val thread = ThreadSummary("1", "帖子", null, null, false, false, false, "作者", "7", null,
            "2026-3-5", "昨天 16:32:55", "其他人", "2", "8", false, 1)
        val first = "2026-3-5 08:10"
        assertEquals("2026-11-27 16:32", thread.listTime(ThreadListTime.LAST_REPLY, first, refDate))
        assertEquals("2026-03-05 08:10", thread.listTime(ThreadListTime.CREATED, first, refDate))
        for (missing in listOf(null, " ")) {
            assertEquals("2026-03-05", thread.copy(timeUpdate = missing).listTime(ThreadListTime.LAST_REPLY, null, refDate))
        }
    }

    @Test
    fun todayLabel_respectsTimeModePrecisionAndCalendarBoundaries() {
        val date = LocalDate.of(2026, 12, 31)
        val thread = ThreadSummary("1", "帖子", null, null, false, false, false, "作者", "7", null,
            "今天", "今天 9:06:57", "其他人", "2", "8", false, 1).withAbsoluteDates(date)
        fun display(mode: ThreadListTime, first: String? = null, day: LocalDate = date) =
            thread.listTime(mode, first, day, "今天")
        assertEquals("今天 09:06", display(ThreadListTime.LAST_REPLY))
        assertEquals("今天", display(ThreadListTime.CREATED))
        assertEquals("今天 00:00", display(ThreadListTime.CREATED, "2026-12-31 00:00"))
        assertEquals("今天", display(ThreadListTime.CREATED, "2026-12-30 23:59"))
        assertEquals("2026-12-31 09:06", thread.listTime(ThreadListTime.LAST_REPLY, null, date))
        assertEquals("2026-12-31 09:06", display(ThreadListTime.LAST_REPLY, day = date.plusDays(1)))
        assertEquals("2026-12-31", display(ThreadListTime.CREATED, day = date.plusDays(1)))
        assertEquals("2026-12-31 9:06:57", thread.timeUpdate)
        assertEquals("今天 25:05", thread.copy(timeUpdate = "今天 25:05").withAbsoluteDates(date).timeUpdate)
        assertEquals("2026-12-31 23:59", thread.copy(timeUpdate = "昨天 23:59").withAbsoluteDates(date.plusDays(1)).timeUpdate)
        assertEquals("2026-12-30", thread.copy(timeUpdate = "前天").withAbsoluteDates(date.plusDays(1)).timeUpdate)
    }

    private val refDate = LocalDate.of(2026, 11, 28)

    @Test
    fun formatThreadTime_todayWithHourMinute_outputsZeroPaddedTime() {
        assertEquals("09:05", formatThreadTime("2026-11-28 09:05", refDate, "昨天"))
        assertEquals("08:05", formatThreadTime("2026-11-28 8:05", refDate, "昨天"))
        assertEquals("23:59", formatThreadTime("2026-11-28 23:59:12", refDate, "昨天"))
        assertEquals("09:05", formatThreadTime("  2026-11-28 09:05  ", refDate, "昨天"))
    }

    @Test
    fun formatThreadTime_todayWithoutTime_fallsBackToOriginal() {
        assertEquals("2026-11-28", formatThreadTime("2026-11-28", refDate, "昨天"))
    }

    @Test
    fun formatThreadTime_yesterday_outputsYesterdayLabelIncludingCrossYear() {
        assertEquals("昨天", formatThreadTime("2026-11-27 22:15", refDate, "昨天"))
        assertEquals("昨天", formatThreadTime("2026-11-27", refDate, "昨天"))
        assertEquals("昨天", formatThreadTime("2025-12-31 23:58", LocalDate.of(2026, 1, 1), "昨天"))
    }

    @Test
    fun formatThreadTime_dayBeforeYesterday_outputsLabelIncludingCrossYear() {
        assertEquals("前天", formatThreadTime("2026-11-26 22:15", refDate, "昨天", "前天"))
        assertEquals("前天", formatThreadTime("2026-11-26", refDate, "昨天", "前天"))
        assertEquals("前天", formatThreadTime("2025-12-30 23:58", LocalDate.of(2026, 1, 1), "昨天", "前天"))
    }

    @Test
    fun formatThreadTime_sameYear_outputsZeroPaddedMonthDay() {
        assertEquals("06-03", formatThreadTime("2026-6-3 14:20", refDate, "昨天"))
        assertEquals("11-01", formatThreadTime("2026-11-01", refDate, "昨天"))
        assertEquals("01-09", formatThreadTime("2026-1-9 0:00", refDate, "昨天"))
    }

    @Test
    fun formatThreadTime_crossYear_outputsZeroPaddedYearMonthDay() {
        assertEquals("2022-06-13", formatThreadTime("2022-6-13 22:57", refDate, "昨天"))
        assertEquals("2025-12-31", formatThreadTime("2025-12-31 18:00", refDate, "昨天"))
        assertEquals("2021-01-05", formatThreadTime("2021-1-5", refDate, "昨天"))
    }

    @Test
    fun formatThreadTime_nonStandardOrInvalid_passesThroughUnchanged() {
        assertEquals("5分钟前", formatThreadTime("5分钟前", refDate, "昨天"))
        assertEquals("刚刚", formatThreadTime("刚刚", refDate, "昨天"))
        assertEquals("昨天", formatThreadTime("昨天", refDate, "昨天"))
        assertEquals("", formatThreadTime("", refDate, "昨天"))
        assertEquals("", formatThreadTime("   ", refDate, "昨天"))
        assertEquals("2026-02-30 12:00", formatThreadTime("2026-02-30 12:00", refDate, "昨天"))
        assertEquals("2026-11-28 25:00", formatThreadTime("2026-11-28 25:00", refDate, "昨天"))
    }
}
