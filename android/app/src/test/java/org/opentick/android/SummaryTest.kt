package org.opentick.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.opentick.android.data.ProjectEntity
import org.opentick.android.data.TaskEntity
import org.opentick.android.ui.Data
import org.opentick.android.ui.tasks.SummaryGroupBy
import org.opentick.android.ui.tasks.SummaryRange
import org.opentick.android.ui.tasks.SummaryStatus
import org.opentick.android.ui.tasks.formatSummaryMarkdown
import org.opentick.android.ui.tasks.groupSummaryEntries
import org.opentick.android.ui.tasks.summaryEntries
import org.opentick.android.ui.tasks.summaryRangeBounds
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneOffset

class SummaryTest {

    private fun utcMillis(y: Int, m: Int, d: Int, h: Int = 12): Long =
        LocalDate.of(y, m, d).atTime(h, 0).toInstant(ZoneOffset.UTC).toEpochMilli()

    @Test
    fun rangeBoundsRespectWeekStart() {
        // 2026-06-17 is a Wednesday.
        val wed = LocalDate.of(2026, 6, 17)

        val (monStart, monEnd) = summaryRangeBounds(SummaryRange.THIS_WEEK, wed, DayOfWeek.MONDAY)
        assertEquals(LocalDate.of(2026, 6, 15), monStart)
        assertEquals(LocalDate.of(2026, 6, 21), monEnd)

        val (sunStart, sunEnd) = summaryRangeBounds(SummaryRange.THIS_WEEK, wed, DayOfWeek.SUNDAY)
        assertEquals(LocalDate.of(2026, 6, 14), sunStart)
        assertEquals(LocalDate.of(2026, 6, 20), sunEnd)

        val (lmStart, lmEnd) = summaryRangeBounds(SummaryRange.LAST_MONTH, wed, DayOfWeek.MONDAY)
        assertEquals(LocalDate.of(2026, 5, 1), lmStart)
        assertEquals(LocalDate.of(2026, 5, 31), lmEnd)
    }

    @Test
    fun filtersStatusesAndGeneratesMarkdown() {
        val work = ProjectEntity(id = 1, title = "💼 Work", position = 1.0)
        val home = ProjectEntity(id = 2, title = "Home", position = 2.0)
        val tasks = listOf(
            TaskEntity(id = 10, projectId = 1, title = "Ship Phase 2", done = true, doneAt = utcMillis(2026, 6, 17)),
            TaskEntity(id = 11, projectId = 1, title = "Skip legacy API", done = true, wontDo = true, doneAt = utcMillis(2026, 6, 17)),
            TaskEntity(id = 12, projectId = 2, title = "Buy groceries", done = false, dueDate = utcMillis(2026, 6, 17)),
            TaskEntity(id = 13, projectId = 2, title = "Old task", done = true, doneAt = utcMillis(2026, 6, 10)),
        )
        val data = Data(projects = listOf(work, home), tasks = tasks)
        val day = LocalDate.of(2026, 6, 17)

        val entries = summaryEntries(
            tasks = tasks,
            start = day,
            end = day,
            statuses = setOf(SummaryStatus.COMPLETED, SummaryStatus.WONT_DO, SummaryStatus.UNDONE),
            zone = ZoneOffset.UTC,
        )
        assertEquals(3, entries.size)

        val byDate = groupSummaryEntries(entries, SummaryGroupBy.DATE, data)
        assertEquals(1, byDate.size)

        val md = formatSummaryMarkdown(SummaryRange.TODAY, day, day, byDate, SummaryGroupBy.DATE, data)
        assertTrue(md.contains("# Summary — Today"))
        assertTrue(md.contains("- [x] Ship Phase 2 (Work)"))
        assertTrue(md.contains("- [-] Skip legacy API (Work)"))
        assertTrue(md.contains("- [ ] Buy groceries (Home)"))

        val byList = groupSummaryEntries(entries, SummaryGroupBy.LIST, data)
        assertEquals(listOf("Work", "Home"), byList.map { it.title })
    }
}
