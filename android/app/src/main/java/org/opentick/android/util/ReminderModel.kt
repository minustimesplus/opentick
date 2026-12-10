package org.opentick.android.util

import org.opentick.android.data.ApiReminder
import org.opentick.android.data.TaskEntity
import org.opentick.android.data.parseReminders
import org.opentick.android.data.parseServerDate

// Reminders like the web's date picker (DatePicker.vue): the first reminder is
// picked from presets relative to the due date; any further ones (set on the
// web) are kept. All-day tasks are due at 23:59, so "on the day at 9:00" is
// 14h59m before.

private const val ALL_DAY_9 = -(14 * 3600L + 59 * 60)

enum class ReminderPreset(val period: Long?, val label: String) {
    NONE(null, "None"),
    ON_TIME(0, "On time"),
    M5(-300, "5 minutes early"),
    M30(-1800, "30 minutes early"),
    H1(-3600, "1 hour early"),
    D1(-86400, "1 day early"),
    DAY9(ALL_DAY_9, "On the day (9:00)"),
    DAY_BEFORE9(ALL_DAY_9 - 86400, "1 day early (9:00)"),
    ;

    fun toReminder(): ApiReminder? = period?.let { ApiReminder(relativePeriod = it, relativeTo = "due_date") }
}

/** The presets offered for a task with or without a time, like the web. */
fun reminderPresets(allDay: Boolean): List<ReminderPreset> =
    if (allDay) listOf(ReminderPreset.NONE, ReminderPreset.DAY9, ReminderPreset.DAY_BEFORE9)
    else listOf(ReminderPreset.NONE, ReminderPreset.ON_TIME, ReminderPreset.M5, ReminderPreset.M30, ReminderPreset.H1, ReminderPreset.D1)

/** Which preset the task's first reminder is; NONE if it has none or one the presets don't cover. */
fun firstReminderPreset(reminders: List<ApiReminder>): ReminderPreset {
    val r = reminders.firstOrNull() ?: return ReminderPreset.NONE
    if (r.relativeTo != "due_date" && r.relativeTo != "start_date") return ReminderPreset.NONE
    return ReminderPreset.entries.firstOrNull { it.period == r.relativePeriod } ?: ReminderPreset.NONE
}

/**
 * The reminders after picking [preset] as the first one: the preset replaces
 * the first reminder, the rest stay. Without a date there are no reminders.
 */
fun withFirstReminder(current: List<ApiReminder>, preset: ReminderPreset, hasDate: Boolean): List<ApiReminder> {
    if (!hasDate) return emptyList()
    val extra = current.drop(1)
    return listOfNotNull(preset.toReminder()) + extra
}

/** A short label for a reminder, for the detail page. */
fun reminderLabel(r: ApiReminder): String {
    if (r.relativeTo.isBlank()) return parseServerDate(r.reminder)?.let { formatDueLong(it) } ?: "Reminder"
    ReminderPreset.entries.firstOrNull { it.period == r.relativePeriod && it != ReminderPreset.NONE }?.let { return it.label }
    val mins = -r.relativePeriod / 60
    val what = when (r.relativeTo) { "start_date" -> "start"; "end_date" -> "end"; else -> "due" }
    return when {
        mins == 0L -> "At $what"
        mins > 0 && mins % 1440 == 0L -> "${mins / 1440} d before $what"
        mins > 0 && mins % 60 == 0L -> "${mins / 60} h before $what"
        mins > 0 -> "$mins min before $what"
        else -> "${-mins} min after $what"
    }
}

/** When a reminder fires (epoch millis), or null if its date is not set. */
fun reminderTime(r: ApiReminder, task: TaskEntity): Long? {
    if (r.relativeTo.isBlank()) return parseServerDate(r.reminder)
    val base = when (r.relativeTo) {
        "start_date" -> task.startDate
        "end_date" -> task.endDate
        else -> task.dueDate
    } ?: return null
    return base + r.relativePeriod * 1000
}

/**
 * When the phone notifies about a task: at its reminders if it has any,
 * otherwise when it is due (9:00 for all-day tasks), as the app always did.
 */
fun notificationTimes(task: TaskEntity): List<Long> {
    val reminders = parseReminders(task.reminders)
    if (reminders.isNotEmpty()) return reminders.mapNotNull { reminderTime(it, task) }.sorted()
    val due = task.dueDate ?: return emptyList()
    return listOf(if (isAllDay(due)) due - (23 * 60 + 59 - 9 * 60) * 60_000L else due)
}
