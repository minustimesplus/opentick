package org.opentick.android.ui.calendar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.opentick.android.data.TaskEntity
import org.opentick.android.util.allDayMillis
import org.opentick.android.util.atTimeMillis
import org.opentick.android.util.toLocalDate
import org.opentick.android.util.toLocalDateTime
import java.time.LocalDate
import java.time.LocalTime

class CalendarArrangeTest {
    private val today = LocalDate.of(2026, 6, 15)

    private fun task(
        id: Long,
        title: String,
        dueDate: Long? = null,
        startDate: Long? = null,
        priority: Int = 0,
        done: Boolean = false,
    ) = TaskEntity(
        id = id,
        projectId = 1L,
        title = title,
        dueDate = dueDate,
        startDate = startDate,
        priority = priority,
        done = done,
    )

    @Test
    fun splitsOverdueAndUnscheduledIgnoringDoneAndFuture() {
        val tasks = listOf(
            task(1, "Past urgent", dueDate = allDayMillis(today.minusDays(2)), priority = 3),
            task(2, "Yesterday", dueDate = allDayMillis(today.minusDays(1)), priority = 1),
            task(3, "Today task", dueDate = allDayMillis(today)),
            task(4, "Tomorrow task", dueDate = allDayMillis(today.plusDays(1))),
            task(5, "Unscheduled high", priority = 3),
            task(6, "Unscheduled low", priority = 0),
            task(7, "Done unscheduled", done = true),
            task(8, "Has start only", startDate = allDayMillis(today.plusDays(2))),
        )
        val res = arrangeTaskLists(tasks, today)
        assertEquals(listOf(1L, 2L), res.overdue.map { it.id })
        assertEquals(listOf(5L, 6L), res.unscheduled.map { it.id })
        assertEquals(4, res.total)
    }

    @Test
    fun filtersBySearchQueryCaseInsensitively() {
        val tasks = listOf(
            task(1, "Buy groceries"),
            task(2, "Write report"),
            task(3, "Groceries overdue", dueDate = allDayMillis(today.minusDays(1))),
        )
        val res = arrangeTaskLists(tasks, today, query = "GROCERIES")
        assertEquals(listOf(3L), res.overdue.map { it.id })
        assertEquals(listOf(1L), res.unscheduled.map { it.id })
    }

    @Test
    fun scheduleTaskBlockAllDayClearsStartAndEnd() {
        val block = scheduleTaskBlock(today, startTime = null, durationMinutes = null)
        assertNull(block.startDate)
        assertNull(block.endDate)
        assertEquals(today, block.dueDate.toLocalDate())
    }

    @Test
    fun scheduleTaskBlockTimedSetsStartEndAndClampsMidnight() {
        val normal = scheduleTaskBlock(today, LocalTime.of(9, 30), 60)
        assertEquals(atTimeMillis(today, LocalTime.of(9, 30)), normal.startDate)
        assertEquals(atTimeMillis(today, LocalTime.of(10, 30)), normal.endDate)
        assertEquals(normal.startDate, normal.dueDate)

        val late = scheduleTaskBlock(today, LocalTime.of(23, 30), 120)
        assertEquals(LocalTime.of(23, 59), late.endDate!!.toLocalDateTime().toLocalTime())
    }
}
