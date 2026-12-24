package org.opentick.android.util

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.opentick.android.data.TaskEntity
import org.opentick.android.data.Views
import java.time.LocalDate

// When a task is shown, sorted and notified at, and deadline mode. Ported from
// web/src/lib/dates.ts (anchorTime, deadlineOf, deadlineOpenOn).

/**
 * The settings shared with the web app (frontend_settings.views) that change
 * how tasks are dated. Compose state, so rows redraw when they change;
 * OpenTickApp keeps it in step with Prefs.views.
 */
object ScheduleSettings {
    /** Show, sort and notify about events at their end time instead of their start. */
    var showEndTime by mutableStateOf(false)
    /** Minutes before its time a task without reminders of its own notifies. */
    var reminderLeadMinutes by mutableIntStateOf(0)
    /** Today, Tomorrow and Next 7 Days show every dated task until it's past due. */
    var deadlineMode by mutableStateOf(false)

    fun update(v: Views) {
        showEndTime = v.showEndTime
        reminderLeadMinutes = v.reminderLeadMinutes
        deadlineMode = v.deadlineMode
    }
}

private fun hasRange(t: TaskEntity) = t.startDate != null && t.endDate != null && t.endDate > t.startDate

/**
 * The time a task is shown, sorted and notified at: the start of an event (a
 * start-end range), or its end with "Use end time for events"; otherwise its
 * due date. An event's due date may be its end (CalDAV and other apps store it
 * that way), so it isn't used for events. All-day ranges give 23:59 on the day.
 */
fun shownTime(t: TaskEntity, endTime: Boolean = ScheduleSettings.showEndTime): Long? {
    if (!hasRange(t)) return t.dueDate ?: t.startDate
    val start = t.startDate!!
    val end = t.endDate!!
    if (endTime) return end
    val s = start.toLocalDateTime()
    val allDay = s.hour == 0 && s.minute == 0 && isAllDay(end)
    return if (allDay) allDayMillis(s.toLocalDate()) else start
}

/** When a task is due: the end of its range, else its due date. Overdue counts from here. */
fun deadlineOf(t: TaskEntity): Long? = if (hasRange(t)) t.endDate else t.dueDate ?: t.startDate

/** Whether a task is in deadline mode: its own choice, else the setting. */
fun isDeadlineMode(t: TaskEntity, global: Boolean = ScheduleSettings.deadlineMode): Boolean = t.deadlineMode ?: global

/** A deadline-mode task is something to do on every day up to its deadline: open, dated, not due before [day]. */
fun deadlineOpenOn(t: TaskEntity, day: LocalDate, global: Boolean = ScheduleSettings.deadlineMode): Boolean {
    if (t.done || !isDeadlineMode(t, global)) return false
    val due = deadlineOf(t) ?: return false
    return !due.toLocalDate().isBefore(day)
}

/** "On time", "10 minutes early", "1 h early", "1 d early", like the web's leadLabel(). */
fun leadLabel(minutes: Int): String = when {
    minutes <= 0 -> "On time"
    minutes % 1440 == 0 -> "${minutes / 1440} d early"
    minutes % 60 == 0 -> "${minutes / 60} h early"
    else -> "$minutes minutes early"
}

/** Settings → Default reminder choices, like the web. */
val LEAD_OPTIONS = listOf(0, 5, 10, 15, 30, 60, 120, 1440)
