package org.opentick.android

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.opentick.android.data.ApiTask
import org.opentick.android.data.ProjectEntity
import org.opentick.android.data.TaskEntity
import org.opentick.android.ui.tasks.SummaryRange
import org.opentick.android.ui.tasks.SummaryStatus
import org.opentick.android.ui.tasks.movedTo
import org.opentick.android.ui.tasks.movedToDay
import org.opentick.android.ui.tasks.summaryGroups
import org.opentick.android.ui.tasks.summaryItems
import org.opentick.android.ui.tasks.summaryMarkdown
import org.opentick.android.util.allDayMillis
import org.opentick.android.util.toMillis
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class SummaryTest {
    private val monday = LocalDate.of(2026, 6, 1)
    private val work = ProjectEntity(id = 1, serverId = 11, title = "💼 Work")
    private val home = ProjectEntity(id = 2, serverId = 12, title = "Home")

    private fun at(day: Int, hour: Int) = monday.plusDays(day.toLong()).atTime(hour, 0).toMillis()

    @Test
    fun rangesOfDays() {
        val today = LocalDate.of(2026, 3, 11)
        val week = LocalDate.of(2026, 3, 9)
        fun days(r: SummaryRange) = r.days(today, week).let { "${it.first} ${it.second}" }
        assertEquals("2026-03-11 2026-03-12", days(SummaryRange.TODAY))
        assertEquals("2026-03-10 2026-03-11", days(SummaryRange.YESTERDAY))
        assertEquals("2026-03-09 2026-03-16", days(SummaryRange.THIS_WEEK))
        assertEquals("2026-03-02 2026-03-09", days(SummaryRange.LAST_WEEK))
        assertEquals("2026-03-01 2026-04-01", days(SummaryRange.THIS_MONTH))
        assertEquals("2026-02-01 2026-03-01", days(SummaryRange.LAST_MONTH))
    }

    @Test
    fun markdownOfPhoneAndServerTasks() {
        val tasks = listOf(
            TaskEntity(id = 1, serverId = 101, projectId = 1, title = "Report", done = true, doneAt = at(0, 9)),
            TaskEntity(id = 2, serverId = 102, projectId = 2, title = "Paint", done = true, wontDo = true, doneAt = at(1, 9)),
            TaskEntity(id = 3, projectId = 2, title = "Clean", dueDate = allDayMillis(monday.plusDays(1))),
            TaskEntity(id = 4, projectId = 2, title = "Next week", done = true, doneAt = at(7, 0)),
        )
        val closed = listOf(
            // Also on the phone, so it counts once.
            ApiTask(id = 101, title = "Report", done = true, doneAt = "2026-06-01T09:00:00Z", projectId = 11),
            ApiTask(id = 200, title = "Old one", done = true, doneAt = "2026-06-01T12:00:00Z", projectId = 12),
            ApiTask(id = 201, title = "In an unknown list", done = true, doneAt = "2026-06-01T12:00:00Z", projectId = 99),
        )
        val items = summaryItems(tasks, closed, listOf(work, home), monday, monday.plusDays(7), SummaryStatus.entries.toSet())
        assertEquals(listOf("Report", "Old one", "Paint", "Clean").toSet(), items.map { it.title }.toSet())
        assertNull(items.single { it.title == "Old one" }.localId)
        assertEquals(
            "# Summary · This Week\n\n## Home\n- [x] Old one\n${items.filter { it.title in setOf("Paint", "Clean") }.joinToString("") { "- ${it.status.mark} ${it.title}\n" }}\n## 💼 Work\n- [x] Report\n",
            summaryMarkdown(SummaryRange.THIS_WEEK, summaryGroups(items, true), true),
        )
        val doneOnly = summaryItems(tasks, emptyList(), listOf(work, home), monday, monday.plusDays(1), setOf(SummaryStatus.COMPLETED))
        val text = summaryMarkdown(SummaryRange.TODAY, summaryGroups(doneOnly, false), false)
        assertEquals("- [x] Report (Work)", text.trim().lines().last())
    }

    @Test
    fun movingATaskKeepsItsTimeAndLength() {
        val day = monday.plusDays(10)
        assertEquals(allDayMillis(day), TaskEntity(projectId = 1, title = "").movedToDay(day).dueDate)
        assertEquals(day.atTime(9, 0).toMillis(), TaskEntity(projectId = 1, title = "", dueDate = at(0, 9)).movedToDay(day).dueDate)
        val range = TaskEntity(projectId = 1, title = "", dueDate = at(0, 9), startDate = at(0, 9), endDate = at(0, 11)).movedToDay(day)
        assertEquals(day.atTime(11, 0).toMillis(), range.endDate)
        val none = range.movedTo(null)
        assertNull(none.dueDate ?: none.startDate ?: none.endDate)
    }
}
