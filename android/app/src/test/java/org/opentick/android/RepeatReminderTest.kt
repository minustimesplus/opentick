package org.opentick.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.opentick.android.data.ApiReminder
import org.opentick.android.data.TaskEntity
import org.opentick.android.data.encodeReminders
import org.opentick.android.data.parseReminders
import org.opentick.android.data.toApiFields
import org.opentick.android.util.MonthMode
import org.opentick.android.util.RepeatFreq
import org.opentick.android.util.RepeatPreset
import org.opentick.android.util.RepeatSpec
import org.opentick.android.util.ReminderPreset
import org.opentick.android.util.allDayMillis
import org.opentick.android.util.atTimeMillis
import org.opentick.android.util.buildRule
import org.opentick.android.util.firstReminderPreset
import org.opentick.android.util.matchPreset
import org.opentick.android.util.notificationTimes
import org.opentick.android.util.parseRepeat
import org.opentick.android.util.parseRule
import org.opentick.android.util.repeatFields
import org.opentick.android.util.weekdayOrdinal
import org.opentick.android.util.withFirstReminder
import java.time.LocalDate
import java.time.LocalTime

/** Repeat rules (web lib/repeat.ts) and reminders (web DatePicker.vue). */
class RepeatReminderTest {
    private val mon = LocalDate.of(2026, 12, 14)

    @Test
    fun rulesRoundTripLikeTheWeb() {
        assertEquals("FREQ=WEEKLY;BYDAY=MO,WE,FR", buildRule(RepeatSpec(RepeatFreq.WEEKLY, weekdays = setOf(5, 1, 3)), mon))
        assertEquals("FREQ=MONTHLY;BYDAY=2MO", buildRule(RepeatSpec(RepeatFreq.MONTHLY, monthMode = MonthMode.NTH), mon))
        assertEquals("FREQ=MONTHLY;BYMONTHDAY=-1", buildRule(RepeatSpec(RepeatFreq.MONTHLY, monthMode = MonthMode.LAST), mon))
        assertEquals("FREQ=DAILY;INTERVAL=3;COUNT=5", buildRule(RepeatSpec(RepeatFreq.DAILY, interval = 3, count = 5), mon))
        assertEquals("FREQ=YEARLY;UNTIL=20271231", buildRule(RepeatSpec(RepeatFreq.YEARLY, until = LocalDate.of(2027, 12, 31)), mon))
        // After completion ignores weekdays, as on the web.
        assertEquals("FREQ=WEEKLY", buildRule(RepeatSpec(RepeatFreq.WEEKLY, weekdays = setOf(1), afterCompletion = true), mon))

        val spec = parseRule("FREQ=WEEKLY;INTERVAL=2;BYDAY=TU,TH;UNTIL=20270101T000000Z")!!
        assertEquals(2, spec.interval)
        assertEquals(setOf(2, 4), spec.weekdays)
        assertEquals(LocalDate.of(2027, 1, 1), spec.until)
        assertNull(spec.raw)
        assertEquals(MonthMode.NTH, parseRule("FREQ=MONTHLY;BYDAY=-1FR")!!.monthMode)
        // Rules the editor can't show are kept as they are.
        val raw = parseRule("FREQ=YEARLY;BYMONTH=3;BYMONTHDAY=1,15")!!
        assertNotNull(raw.raw)
        assertEquals("FREQ=YEARLY;BYMONTH=3;BYMONTHDAY=1,15", repeatFields(raw, mon).rule)
        assertNull(parseRule("FREQ=HOURLY"))
    }

    @Test
    fun legacyIntervalsAndModes() {
        assertEquals(RepeatSpec(RepeatFreq.WEEKLY, interval = 2), parseRepeat("", 14 * 86400L, 0))
        assertEquals(RepeatSpec(RepeatFreq.DAILY, interval = 3, afterCompletion = true), parseRepeat("", 3 * 86400L, 2))
        assertEquals(RepeatFreq.MONTHLY, parseRepeat("", 0, 1)!!.freq)
        assertNotNull(parseRepeat("", 3600, 0)!!.raw)
        assertNull(parseRepeat("", 0, 0))
        assertTrue(parseRepeat("FREQ=DAILY", 0, 2)!!.afterCompletion)
    }

    @Test
    fun presetsAndFields() {
        assertEquals(RepeatPreset.WORKDAYS, matchPreset(parseRule("FREQ=WEEKLY;BYDAY=MO,TU,WE,TH,FR")))
        assertEquals(RepeatPreset.BIWEEKLY, matchPreset(parseRule("FREQ=WEEKLY;INTERVAL=2")))
        assertEquals(RepeatPreset.NONE, matchPreset(null))
        assertNull(matchPreset(RepeatSpec(RepeatFreq.DAILY, afterCompletion = true)))
        val f = repeatFields(RepeatSpec(RepeatFreq.DAILY, afterCompletion = true), mon)
        assertEquals(2, f.mode)
        assertEquals(0L, f.after)
        assertEquals("", repeatFields(null, mon).rule)
        assertEquals(-1, weekdayOrdinal(LocalDate.of(2026, 12, 28)))
        assertEquals(2, weekdayOrdinal(mon))
    }

    @Test
    fun firstReminderIsAPresetTheRestStay() {
        val web = listOf(ApiReminder(relativePeriod = -1800, relativeTo = "due_date"), ApiReminder(reminder = "2026-12-20T08:00:00Z"))
        assertEquals(ReminderPreset.M30, firstReminderPreset(web))
        val next = withFirstReminder(web, ReminderPreset.H1, hasDate = true)
        assertEquals(listOf(-3600L, 0L), next.map { it.relativePeriod })
        assertEquals("2026-12-20T08:00:00Z", next[1].reminder)
        assertEquals(1, withFirstReminder(web, ReminderPreset.NONE, hasDate = true).size)
        assertTrue(withFirstReminder(web, ReminderPreset.H1, hasDate = false).isEmpty())
    }

    @Test
    fun notificationsAtRemindersOrWhenDue() {
        val due = atTimeMillis(mon, LocalTime.of(10, 0))
        val plain = TaskEntity(projectId = 1, title = "x", dueDate = due)
        assertEquals(listOf(due), notificationTimes(plain))
        val reminded = plain.copy(reminders = encodeReminders(listOf(ApiReminder(relativePeriod = -1800, relativeTo = "due_date"))))
        assertEquals(listOf(due - 30 * 60_000L), notificationTimes(reminded))
        // All-day tasks are due at 23:59; "on the day (9:00)" lands at 9:00.
        val allDay = TaskEntity(projectId = 1, title = "x", dueDate = allDayMillis(mon), reminders = encodeReminders(listOfNotNull(ReminderPreset.DAY9.toReminder())))
        assertEquals(listOf(atTimeMillis(mon, LocalTime.of(9, 0))), notificationTimes(allDay))
        assertTrue(notificationTimes(TaskEntity(projectId = 1, title = "x")).isEmpty())
    }

    @Test
    fun pushSendsRelativeRemindersWithoutTheirTimeAndLeavesUnknownFieldsOut() {
        val t = TaskEntity(projectId = 1, title = "x", reminders = encodeReminders(listOf(ApiReminder(reminder = "2026-01-01T09:30:00Z", relativePeriod = -1800, relativeTo = "due_date"))), isFavorite = true, repeatRule = "FREQ=DAILY")
        val f = t.toApiFields(7)
        assertEquals("[{\"relative_to\":\"due_date\",\"relative_period\":-1800}]", f["reminders"].toString())
        assertEquals("true", f["is_favorite"].toString())
        assertEquals("\"FREQ=DAILY\"", f["repeat_rule"].toString())
        // Rows from before the upgrade don't know these yet: don't overwrite the server's.
        val old = TaskEntity(projectId = 1, title = "x").toApiFields(7)
        assertNull(old["reminders"])
        assertNull(old["is_favorite"])
        assertEquals(emptyList<ApiReminder>(), parseReminders("garbage"))
    }
}
