package org.opentick.android.ui.tasks

import org.opentick.android.data.TaskEntity
import org.opentick.android.ui.Data
import org.opentick.android.util.splitEmoji
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

enum class SummaryRange(val label: String) {
    TODAY("Today"),
    YESTERDAY("Yesterday"),
    THIS_WEEK("This Week"),
    LAST_WEEK("Last Week"),
    THIS_MONTH("This Month"),
    LAST_MONTH("Last Month"),
}

enum class SummaryStatus(val label: String) {
    COMPLETED("Completed"),
    WONT_DO("Won't Do"),
    UNDONE("Undone"),
}

enum class SummaryGroupBy(val label: String) {
    DATE("Date"),
    LIST("List"),
}

data class SummaryEntry(
    val task: TaskEntity,
    val status: SummaryStatus,
    val day: LocalDate,
)

data class SummaryGroup(
    val key: String,
    val title: String,
    val emoji: String? = null,
    val hexColor: String? = null,
    val entries: List<SummaryEntry>,
)

/** Inclusive [start, end] local dates for [range] relative to [today] and [weekStart]. */
fun summaryRangeBounds(range: SummaryRange, today: LocalDate, weekStart: DayOfWeek): Pair<LocalDate, LocalDate> {
    fun startOfWeek(d: LocalDate): LocalDate {
        val diff = (d.dayOfWeek.value - weekStart.value + 7) % 7
        return d.minusDays(diff.toLong())
    }
    return when (range) {
        SummaryRange.TODAY -> today to today
        SummaryRange.YESTERDAY -> today.minusDays(1).let { it to it }
        SummaryRange.THIS_WEEK -> startOfWeek(today).let { it to it.plusDays(6) }
        SummaryRange.LAST_WEEK -> startOfWeek(today).minusDays(7).let { it to it.plusDays(6) }
        SummaryRange.THIS_MONTH -> today.withDayOfMonth(1) to today.withDayOfMonth(today.lengthOfMonth())
        SummaryRange.LAST_MONTH -> today.minusMonths(1).let { m -> m.withDayOfMonth(1) to m.withDayOfMonth(m.lengthOfMonth()) }
    }
}

private val rangeDayFmt = DateTimeFormatter.ofPattern("MMM d", Locale.getDefault())
private val rangeFullFmt = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.getDefault())
private val summaryGroupDayFmt = DateTimeFormatter.ofPattern("EEE, MMM d, yyyy", Locale.getDefault())

fun formatSummaryRangeDates(start: LocalDate, end: LocalDate): String = when {
    start == end -> start.format(rangeFullFmt)
    start.year == end.year -> "${start.format(rangeDayFmt)} – ${end.format(rangeFullFmt)}"
    else -> "${start.format(rangeFullFmt)} – ${end.format(rangeFullFmt)}"
}

/**
 * Selects tasks matching [statuses] whose relevant date falls in [start]..[end]:
 * - Completed / Won't Do: completion day (`doneAt ?: updated`)
 * - Undone: scheduled day (`dueDate ?: startDate`)
 */
fun summaryEntries(
    tasks: List<TaskEntity>,
    start: LocalDate,
    end: LocalDate,
    statuses: Set<SummaryStatus>,
    zone: ZoneId = ZoneId.systemDefault(),
): List<SummaryEntry> {
    if (statuses.isEmpty()) return emptyList()
    val out = ArrayList<SummaryEntry>()
    for (t in tasks) {
        val status = when {
            t.done && !t.wontDo -> SummaryStatus.COMPLETED
            t.done && t.wontDo -> SummaryStatus.WONT_DO
            else -> SummaryStatus.UNDONE
        }
        if (status !in statuses) continue
        val ms = if (t.done) (t.doneAt ?: t.updated) else (t.dueDate ?: t.startDate)
        if (ms == null || ms <= 0L) continue
        val day = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()
        if (!day.isBefore(start) && !day.isAfter(end)) {
            out += SummaryEntry(t, status, day)
        }
    }
    return out.sortedWith(
        compareByDescending<SummaryEntry> { it.day }
            .thenBy { it.status.ordinal }
            .thenByDescending { it.task.doneAt ?: it.task.dueDate ?: it.task.updated },
    )
}

fun groupSummaryEntries(entries: List<SummaryEntry>, groupBy: SummaryGroupBy, data: Data): List<SummaryGroup> = when (groupBy) {
    SummaryGroupBy.DATE -> entries.groupBy { it.day }
        .entries.sortedByDescending { it.key }
        .map { (day, list) -> SummaryGroup("d$day", day.format(summaryGroupDayFmt), entries = list) }
    SummaryGroupBy.LIST -> entries.groupBy { it.task.projectId }
        .entries.sortedBy { (pid, _) -> data.projectMap[pid]?.let { if (it.isInbox) -1.0 else it.position } ?: Double.MAX_VALUE }
        .map { (pid, list) ->
            val proj = data.projectMap[pid]
            val (emoji, name) = splitEmoji(proj?.title ?: "Inbox")
            SummaryGroup("p$pid", name, emoji = emoji, hexColor = proj?.hexColor, entries = list)
        }
}

/** Generates a clean Markdown report matching web/src/components/SummaryView.vue. */
fun formatSummaryMarkdown(
    range: SummaryRange,
    start: LocalDate,
    end: LocalDate,
    groups: List<SummaryGroup>,
    groupBy: SummaryGroupBy,
    data: Data,
): String = buildString {
    append("# Summary — ").append(range.label).append(" (").append(formatSummaryRangeDates(start, end)).append(")\n")
    if (groups.isEmpty()) {
        append("\n_No tasks in this period._\n")
        return@buildString
    }
    for (g in groups) {
        append("\n## ").append(g.title).append('\n')
        for (e in g.entries) {
            val box = when (e.status) {
                SummaryStatus.COMPLETED -> "- [x] "
                SummaryStatus.WONT_DO -> "- [-] "
                SummaryStatus.UNDONE -> "- [ ] "
            }
            append(box).append(e.task.title)
            if (groupBy == SummaryGroupBy.DATE) {
                val projName = data.projectMap[e.task.projectId]?.let { splitEmoji(it.title).second }
                if (!projName.isNullOrBlank()) append(" (").append(projName).append(')')
            }
            append('\n')
        }
    }
}
