package org.opentick.android

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.opentick.android.data.ApiReminder
import org.opentick.android.data.TaskEntity
import org.opentick.android.data.Views
import org.opentick.android.data.encodeReminders
import org.opentick.android.data.toApiFields
import org.opentick.android.util.allDayMillis
import org.opentick.android.util.atTimeMillis
import org.opentick.android.util.deadlineOf
import org.opentick.android.util.deadlineOpenOn
import org.opentick.android.util.notificationTimes
import org.opentick.android.util.reminderRelation
import org.opentick.android.util.shownTime
import java.time.LocalDate
import java.time.LocalTime

/** Events at their start or end, the default reminder and deadline mode (web lib/dates.ts, reminderNotifier.ts). */
class ScheduleTest {
    private val day = LocalDate.of(2026, 12, 22)
    private fun at(h: Int, m: Int) = atTimeMillis(day, LocalTime.of(h, m))

    // A train ride as CalDAV and other apps store it: due at its end.
    private val train = TaskEntity(projectId = 1, title = "Train", startDate = at(6, 36), endDate = at(8, 41), dueDate = at(8, 41))

    @Test
    fun eventsShowAtTheirStartUnlessEndTimeIsOn() {
        assertEquals(at(6, 36), shownTime(train, endTime = false))
        assertEquals(at(8, 41), shownTime(train, endTime = true))
        assertEquals(at(8, 41), deadlineOf(train))
        val plain = TaskEntity(projectId = 1, title = "x", dueDate = at(10, 0))
        assertEquals(at(10, 0), shownTime(plain, endTime = true))
    }

    @Test
    fun allDayRangesShowOnTheirFirstDay() {
        val trip = TaskEntity(projectId = 1, title = "Trip", startDate = atTimeMillis(day, LocalTime.MIDNIGHT), endDate = atTimeMillis(day.plusDays(2), LocalTime.of(23, 59, 59)))
        assertEquals(allDayMillis(day), shownTime(trip, endTime = false))
    }

    @Test
    fun defaultReminderIsBeforeTheStart() {
        assertEquals(listOf(at(6, 36)), notificationTimes(train, leadMinutes = 0, endTime = false))
        assertEquals(listOf(at(6, 26)), notificationTimes(train, leadMinutes = 10, endTime = false))
        assertEquals(listOf(at(8, 31)), notificationTimes(train, leadMinutes = 10, endTime = true))
        val allDay = TaskEntity(projectId = 1, title = "x", dueDate = allDayMillis(day))
        assertEquals(listOf(at(9, 0)), notificationTimes(allDay, leadMinutes = 10, endTime = false))
    }

    @Test
    fun ownRemindersOverrideTheDefault() {
        val reminded = train.copy(reminders = encodeReminders(listOf(ApiReminder(relativeTo = "start_date", relativePeriod = -300))))
        assertEquals(listOf(at(6, 31)), notificationTimes(reminded, leadMinutes = 10, endTime = true))
    }

    @Test
    fun eventRemindersAreRelativeToStartOrEnd() {
        assertEquals("start_date", reminderRelation(train, endTime = false))
        assertEquals("end_date", reminderRelation(train, endTime = true))
        assertEquals("due_date", reminderRelation(TaskEntity(projectId = 1, title = "x", dueDate = at(9, 0)), endTime = true))
    }

    @Test
    fun deadlineModeListsATaskUntilItIsDue() {
        val inFourDays = TaskEntity(projectId = 1, title = "Essay", dueDate = allDayMillis(day.plusDays(4)))
        assertFalse(deadlineOpenOn(inFourDays, day, global = false))
        assertTrue(deadlineOpenOn(inFourDays, day, global = true))
        assertTrue(deadlineOpenOn(inFourDays.copy(deadlineMode = true), day, global = false))
        assertFalse(deadlineOpenOn(inFourDays.copy(deadlineMode = false), day, global = true))
        assertTrue(deadlineOpenOn(inFourDays, day.plusDays(4), global = true))
        assertFalse(deadlineOpenOn(inFourDays, day.plusDays(5), global = true))
        assertFalse(deadlineOpenOn(inFourDays.copy(done = true), day, global = true))
        assertFalse(deadlineOpenOn(TaskEntity(projectId = 1, title = "No date"), day, global = true))
    }

    @Test
    fun settingsComeFromTheSyncedViews() {
        val v = Views(JsonObject(mapOf("showEndTime" to JsonPrimitive(true), "reminderLeadMinutes" to JsonPrimitive(10), "deadlineMode" to JsonPrimitive(true))))
        assertTrue(v.showEndTime)
        assertEquals(10, v.reminderLeadMinutes)
        assertTrue(v.deadlineMode)
        assertFalse(Views().showEndTime)
        assertEquals(0, Views().reminderLeadMinutes)
        assertEquals(15, Views().withReminderLeadMinutes(15).reminderLeadMinutes)
    }

    @Test
    fun deadlineModeIsSentAndClearedOnPush() {
        assertEquals(JsonPrimitive(true), train.copy(deadlineMode = true).toApiFields(1)["deadline_mode"])
        assertEquals(JsonNull, train.toApiFields(1)["deadline_mode"])
    }
}
