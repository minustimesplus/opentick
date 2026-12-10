package org.opentick.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.opentick.android.data.TaskEntity
import org.opentick.android.data.joinIds
import org.opentick.android.reminders.MAX_REMINDER_ALARMS
import org.opentick.android.reminders.REMINDER_HORIZON
import org.opentick.android.reminders.ReminderSlot
import org.opentick.android.reminders.dueReminderTime
import org.opentick.android.reminders.reminderSlots
import org.opentick.android.util.allDayMillis
import org.opentick.android.util.atTimeMillis
import java.time.LocalDate
import java.time.LocalTime

class RemindersTest {
    private val day = LocalDate.of(2026, 3, 4)
    private val now = atTimeMillis(day, LocalTime.of(8, 0))

    private fun task(
        id: Long,
        reminders: List<Long> = emptyList(),
        dueDate: Long? = null,
        done: Boolean = false,
        deleted: Boolean = false,
    ) = TaskEntity(
        id = id,
        projectId = 1,
        title = "task $id",
        dueDate = dueDate,
        reminders = joinIds(reminders),
        done = done,
        deleted = deleted,
    )

    private fun keys(slots: List<ReminderSlot>) = slots.map { it.key }

    @Test
    fun nothingWhenRemindersAreOff() {
        val t = task(1, reminders = listOf(atTimeMillis(day, LocalTime.of(9, 0))))
        assertTrue(reminderSlots(listOf(t), enabled = false, now = now).isEmpty())
    }

    @Test
    fun firesAtEveryReminderTime() {
        val nine = atTimeMillis(day, LocalTime.of(9, 0))
        val noon = atTimeMillis(day, LocalTime.of(12, 0))
        val slots = reminderSlots(listOf(task(1, reminders = listOf(noon, nine))), enabled = true, now = now)
        assertEquals(listOf("1@$nine", "1@$noon"), keys(slots))
    }

    @Test
    fun fallsBackToTheDueTimeWithoutReminders() {
        val due = atTimeMillis(day, LocalTime.of(17, 30))
        val slots = reminderSlots(listOf(task(1, dueDate = due)), enabled = true, now = now)
        assertEquals(listOf("1@$due"), keys(slots))
    }

    @Test
    fun remindsAtNineForAllDayTasks() {
        val allDay = allDayMillis(day)
        val slots = reminderSlots(listOf(task(1, dueDate = allDay)), enabled = true, now = now)
        assertEquals(listOf("1@${atTimeMillis(day, LocalTime.of(9, 0))}"), keys(slots))
    }

    @Test
    fun remindersWinOverTheDueTime() {
        val nine = atTimeMillis(day, LocalTime.of(9, 0))
        val due = atTimeMillis(day, LocalTime.of(17, 30))
        val slots = reminderSlots(listOf(task(1, reminders = listOf(nine), dueDate = due)), enabled = true, now = now)
        assertEquals(listOf("1@$nine"), keys(slots))
    }

    @Test
    fun dropsPastRemindersAndOnesBeyondTheHorizon() {
        val past = now - 60_000
        val near = now + 60_000
        val far = now + REMINDER_HORIZON + 60_000
        val slots = reminderSlots(listOf(task(1, reminders = listOf(past, far, near))), enabled = true, now = now)
        assertEquals(listOf("1@$near"), keys(slots))
    }

    @Test
    fun dropsDoneAndDeletedTasks() {
        val at = now + 60_000
        val tasks = listOf(
            task(1, reminders = listOf(at), done = true),
            task(2, reminders = listOf(at), deleted = true),
            task(3, reminders = listOf(at)),
        )
        assertEquals(listOf("3@$at"), keys(reminderSlots(tasks, enabled = true, now = now)))
    }

    @Test
    fun keepsTheNearestAlarmsWhenThereAreTooMany() {
        val start = now + 60_000
        val tasks = (1..MAX_REMINDER_ALARMS + 5L).map { task(it, reminders = listOf(start + it * 1000)) }
        val slots = reminderSlots(tasks, enabled = true, now = now)
        assertEquals(MAX_REMINDER_ALARMS, slots.size)
        assertEquals(start + 1000, slots.first().at)
        assertTrue(slots.zipWithNext().all { (a, b) -> a.at <= b.at })
    }

    @Test
    fun allDayDueTimeIsNineOClock() {
        assertEquals(atTimeMillis(day, LocalTime.of(9, 0)), dueReminderTime(allDayMillis(day)))
        val timed = atTimeMillis(day, LocalTime.of(17, 0))
        assertEquals(timed, dueReminderTime(timed))
    }
}
