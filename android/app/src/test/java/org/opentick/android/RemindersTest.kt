package org.opentick.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.opentick.android.data.ApiReminder
import org.opentick.android.data.TaskEntity
import org.opentick.android.data.encodeReminders
import org.opentick.android.reminders.MAX_REMINDER_ALARMS
import org.opentick.android.reminders.REMINDER_HORIZON
import org.opentick.android.reminders.reminderSlots
import org.opentick.android.util.allDayMillis
import org.opentick.android.util.atTimeMillis
import java.time.LocalDate
import java.time.LocalTime

class RemindersTest {
    private val day = LocalDate.of(2026, 3, 4)
    private val now = atTimeMillis(day, LocalTime.of(8, 0))
    private val ten = atTimeMillis(day, LocalTime.of(10, 0))

    /** A task due at [due] with one reminder per entry of [before], in seconds before it. */
    private fun task(id: Long, due: Long, vararg before: Long, done: Boolean = false, deleted: Boolean = false) = TaskEntity(
        id = id,
        projectId = 1,
        title = "task $id",
        dueDate = due,
        reminders = encodeReminders(before.map { ApiReminder(relativePeriod = -it, relativeTo = "due_date") }),
        done = done,
        deleted = deleted,
    )

    private fun keys(vararg tasks: TaskEntity, lead: Int = 0) = reminderSlots(tasks.toList(), now, lead, false).map { it.key }

    @Test
    fun firesAtEveryReminder() {
        assertEquals(listOf("1@${ten - 3600_000}", "1@$ten"), keys(task(1, ten, 0, 3600)))
    }

    @Test
    fun fallsBackToTheDefaultReminder() {
        assertEquals(listOf("1@${ten - 5 * 60_000}"), keys(task(1, ten), lead = 5))
        assertEquals(listOf("1@${atTimeMillis(day, LocalTime.of(9, 0))}"), keys(task(1, allDayMillis(day)), lead = 5))
    }

    @Test
    fun dropsPastRemindersAndOnesBeyondTheHorizon() {
        assertEquals(listOf("1@$ten"), keys(task(1, ten, 0, 3 * 3600)))
        assertTrue(keys(task(1, now + REMINDER_HORIZON + 60_000, 0)).isEmpty())
    }

    @Test
    fun dropsDoneAndDeletedTasksAndRepeatedTimes() {
        assertEquals(
            listOf("3@$ten"),
            keys(task(1, ten, 0, done = true), task(2, ten, 0, deleted = true), task(3, ten, 0, 0)),
        )
    }

    @Test
    fun keepsTheNearestAlarmsWhenThereAreTooMany() {
        val tasks = (MAX_REMINDER_ALARMS + 5L downTo 1L).map { task(it, ten + it * 1000, 0) }
        val slots = reminderSlots(tasks, now, 0, false)
        assertEquals((1L..MAX_REMINDER_ALARMS).toList(), slots.map { it.taskId })
    }
}
