package org.opentick.android.ui.matrix

import org.opentick.android.data.DateBucket
import org.opentick.android.data.LabelEntity
import org.opentick.android.data.MatrixGroup
import org.opentick.android.data.MatrixSort
import org.opentick.android.data.QuadrantRule
import org.opentick.android.data.TaskEntity
import org.opentick.android.data.Views
import org.opentick.android.data.viewKey
import org.opentick.android.ui.Data
import org.opentick.android.util.splitEmoji
import org.opentick.android.util.toLocalDate
import org.opentick.android.util.toLocalDateTime
import org.opentick.android.util.toMillis
import java.text.Collator
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** A quadrant: [id] is the web app's quadrant id (1-4), the key of its synced settings; [title] the default name. */
data class Quadrant(val id: Int, val roman: String, val title: String)

// TickTick's layout: I and III on top, II and IV below.
val QUADRANT_ROWS = listOf(
    listOf(Quadrant(1, "I", "Urgent & Important"), Quadrant(3, "III", "Urgent & Unimportant")),
    listOf(Quadrant(2, "II", "Not Urgent & Important"), Quadrant(4, "IV", "Not Urgent & Unimportant")),
)

val QUADRANTS: List<Quadrant> = QUADRANT_ROWS.flatten().sortedBy { it.id }

/** The quadrant's custom name from its rule, else the default one. */
fun quadrantTitle(q: Quadrant, views: Views): String = views.matrixRule(q.id).name?.takeIf { it.isNotBlank() } ?: q.title

/** [emoji] is the list's leading emoji when grouped by list. */
data class MatrixTaskGroup(val key: String, val title: String, val header: Boolean, val tasks: List<TaskEntity>, val emoji: String? = null)

fun level(priority: Int) = priority.coerceIn(0, 3)

private val PRIORITY_NAMES = listOf("None", "Low", "Medium", "High")
private val CREATED_GROUPS = listOf("today" to "Today", "yesterday" to "Yesterday", "week" to "This Week", "earlier" to "Earlier")

private fun scheduled(t: TaskEntity): Long? = t.dueDate ?: t.startDate

/** Start-of-day compare of the task's date with [today]. A done task dated in the past counts as today. */
fun dateBucket(t: TaskEntity, today: LocalDate): DateBucket {
    val day = scheduled(t)?.toLocalDate() ?: return DateBucket.NO_DATE
    val diff = ChronoUnit.DAYS.between(today, day)
    return when {
        diff < 0 -> if (t.done) DateBucket.TODAY else DateBucket.OVERDUE
        diff == 0L -> DateBucket.TODAY
        diff == 1L -> DateBucket.TOMORROW
        diff < 7 -> DateBucket.NEXT7
        else -> DateBucket.LATER
    }
}

/** The task's labels in label order (the order of [Data.labels]). */
private fun orderedLabels(t: TaskEntity, d: Data, labelIndex: Map<Long, Int>): List<LabelEntity> =
    t.labelIdList.mapNotNull { d.labelMap[it] }.sortedBy { labelIndex[it.id] ?: Int.MAX_VALUE }

/** Whether [t] meets every condition of [rule]. Empty conditions match anything. */
fun matchesRule(t: TaskEntity, rule: QuadrantRule, d: Data, today: LocalDate): Boolean {
    if (rule.priorities.isNotEmpty() && level(t.priority) !in rule.priorities) return false
    if (rule.dates.isNotEmpty() && dateBucket(t, today) !in rule.dates) return false
    if (rule.lists.isNotEmpty() && d.projectMap[t.projectId]?.viewKey() !in rule.lists) return false
    if (rule.tags.isNotEmpty() && t.labelIdList.none { d.labelMap[it]?.viewKey() in rule.tags }) return false
    return true
}

private fun comparator(sort: MatrixSort, desc: Boolean, order: List<Long>, tagTitle: (TaskEntity) -> String?): Comparator<TaskEntity> {
    val byKey = compareBy<TaskEntity> { it.viewKey() }
    val collator = Collator.getInstance().apply { strength = Collator.SECONDARY }
    val cmp: Comparator<TaskEntity> = when (sort) {
        MatrixSort.DATE -> compareBy<TaskEntity> { scheduled(it) ?: Long.MAX_VALUE }.then(byKey)
        MatrixSort.PRIORITY -> compareByDescending<TaskEntity> { level(it.priority) }.thenBy { scheduled(it) ?: Long.MAX_VALUE }.then(byKey)
        MatrixSort.TITLE -> Comparator<TaskEntity> { a, b -> collator.compare(a.title, b.title) }.then(byKey)
        MatrixSort.CREATED -> compareByDescending<TaskEntity> { it.created }.thenByDescending { it.viewKey() }
        MatrixSort.MODIFIED -> compareByDescending<TaskEntity> { it.updated }.thenByDescending { it.viewKey() }
        // Untagged tasks go last either way.
        MatrixSort.TAG -> return compareBy<TaskEntity> { tagTitle(it) == null }.then(
            Comparator<TaskEntity> { a, b -> collator.compare(tagTitle(a).orEmpty(), tagTitle(b).orEmpty()) }.let { if (desc) it.reversed() else it },
        ).then(byKey)
        MatrixSort.CUSTOM -> {
            // Tasks not placed yet (new ones) go on top, newest first, like the web app.
            val index = order.withIndex().associate { (i, id) -> id to i }
            return compareBy<TaskEntity> { if (index[it.viewKey()] == null) 0 else 1 }
                .thenByDescending { if (index[it.viewKey()] == null) it.created else 0L }
                .thenBy { index[it.viewKey()] ?: 0 }
        }
    }
    return if (desc) cmp.reversed() else cmp
}

/** Tasks of a quadrant before grouping: in the matrix's lists, matching the rule, completed ones if shown. */
fun quadrantTasks(q: Quadrant, d: Data, views: Views, today: LocalDate, now: Long = System.currentTimeMillis()): List<TaskEntity> {
    val rule = views.matrixRule(q.id)
    val lists = views.matrixLists.toSet()
    val showDone = views.matrixShowDone
    return d.tasks.filter { t ->
        val project = d.projectMap[t.projectId] ?: return@filter false
        (!t.done || showDone && t.doneAt != null && now - t.doneAt < 7 * 86_400_000L) &&
            (lists.isEmpty() || project.viewKey() in lists) &&
            matchesRule(t, rule, d, today)
    }
}

/**
 * The tasks of a quadrant, grouped and sorted by its synced settings. A task can
 * be in several quadrants when their rules overlap. Mirrors web MatrixView.vue.
 */
fun matrixGroups(q: Quadrant, d: Data, views: Views, today: LocalDate, now: Long = System.currentTimeMillis()): List<MatrixTaskGroup> {
    val view = views.quadrant(q.id)
    val labelIndex = d.labels.withIndex().associate { (i, l) -> l.id to i }
    val firstTag = { t: TaskEntity -> orderedLabels(t, d, labelIndex).firstOrNull() }
    val source = quadrantTasks(q, d, views, today, now)

    class G(val title: String, val header: Boolean, val emoji: String?, val rank: Double) { val tasks = mutableListOf<TaskEntity>() }
    val groups = LinkedHashMap<String, G>()
    fun add(key: String, t: TaskEntity, make: () -> G) { groups.getOrPut(key, make).tasks += t }

    val projectIndex = d.projects.withIndex().associate { (i, p) -> p.id to i }
    for (t in source) {
        when (view.group) {
            MatrixGroup.PRIORITY -> level(t.priority).let { p -> add("p$p", t) { G(PRIORITY_NAMES[p], true, null, -p.toDouble()) } }
            MatrixGroup.LIST -> add("l${t.projectId}", t) {
                val p = d.projectMap[t.projectId]
                val (emoji, name) = splitEmoji(if (p?.isInbox == true) "Inbox" else p?.title.orEmpty())
                // The inbox first, then the lists in drawer order.
                G(name, true, emoji, if (p?.isInbox == true) -1.0 else (projectIndex[t.projectId] ?: Int.MAX_VALUE).toDouble())
            }
            MatrixGroup.DATE -> dateBucket(t, today).let { b -> add("d${b.key}", t) { G(b.label, true, null, b.ordinal.toDouble()) } }
            MatrixGroup.TAG -> {
                val l = firstTag(t)
                if (l == null) add("tnone", t) { G("No Tags", true, null, Double.MAX_VALUE) }
                else add("t${l.id}", t) { G(l.title, true, null, (labelIndex[l.id] ?: 0).toDouble()) }
            }
            MatrixGroup.CREATED -> {
                val days = ChronoUnit.DAYS.between(t.created.toLocalDate(), today)
                val i = when { days <= 0 -> 0; days == 1L -> 1; days < 7 -> 2; else -> 3 }
                add("c${CREATED_GROUPS[i].first}", t) { G(CREATED_GROUPS[i].second, true, null, i.toDouble()) }
            }
            MatrixGroup.NONE -> add("all", t) { G("", false, null, 0.0) }
        }
    }
    val cmp = compareBy<TaskEntity> { it.done }.then(comparator(view.sort, view.desc, views.matrixOrder(q.id)) { firstTag(it)?.title })
    return groups.entries
        .sortedBy { it.value.rank }
        .map { (key, g) -> MatrixTaskGroup(key, g.title, g.header, g.tasks.sortedWith(cmp), g.emoji) }
}

/** All tasks of a quadrant in one sorted list, for the small cards (TickTick mobile shows no group headers there). */
fun matrixFlat(q: Quadrant, d: Data, views: Views, today: LocalDate, now: Long = System.currentTimeMillis()): List<TaskEntity> =
    matrixGroups(q, d, views.withQuadrant(q.id, views.quadrant(q.id).copy(group = MatrixGroup.NONE)), today, now).flatMap { it.tasks }

// ─── Making a task fit a quadrant (drop, add) ──────────────────────────

/** New due/start/end of a task. */
data class DateChange(val due: Long?, val start: Long?, val end: Long?)

/** What [conformToRule] changes; null fields stay as they are. [projectId] and [labelId] are local ids. */
data class RulePatch(
    val priority: Int? = null,
    val date: DateChange? = null,
    val projectId: Long? = null,
    val labelId: Long? = null,
) {
    val isEmpty: Boolean get() = this == RulePatch()

    fun applyTo(t: TaskEntity): TaskEntity {
        var out = t
        if (priority != null) out = out.copy(priority = priority)
        if (date != null) out = out.copy(dueDate = date.due, startDate = date.start, endDate = date.end)
        if (projectId != null) out = out.copy(projectId = projectId)
        if (labelId != null && labelId !in out.labelIdList) out = out.copy(labelIds = org.opentick.android.data.joinIds(out.labelIdList + labelId))
        return out
    }
}

private val TARGET_BUCKETS = listOf(DateBucket.TODAY, DateBucket.TOMORROW, DateBucket.NEXT7, DateBucket.LATER, DateBucket.NO_DATE)

/** Moves a task's dates to [day], keeping its time of day and duration. Undated tasks become all-day. */
private fun shiftTo(t: TaskEntity, day: LocalDate?): DateChange {
    if (day == null) return DateChange(null, null, null)
    val current = scheduled(t)?.toLocalDate() ?: return DateChange(day.atTime(23, 59).toMillis(), null, null)
    val days = ChronoUnit.DAYS.between(current, day)
    fun shift(ms: Long?) = ms?.toLocalDateTime()?.plusDays(days)?.toMillis()
    return DateChange(shift(t.dueDate), shift(t.startDate), shift(t.endDate))
}

/**
 * The changes that make [t] match [rule] (spec: TickTick "dragging a task into a
 * quadrant changes it so it matches"). Empty when it already matches. Same
 * function as the web app's conformToRule. A list or tag of the rule that isn't
 * on this phone is skipped; the caller tells the user if the task still doesn't match.
 */
fun conformToRule(t: TaskEntity, rule: QuadrantRule, d: Data, today: LocalDate): RulePatch {
    var patch = RulePatch()
    if (rule.priorities.isNotEmpty() && level(t.priority) !in rule.priorities) {
        patch = patch.copy(priority = rule.priorities.max())
    }
    if (rule.dates.isNotEmpty() && dateBucket(t, today) !in rule.dates) {
        val target = TARGET_BUCKETS.firstOrNull { it in rule.dates }
        if (target != null) {
            val day = when (target) {
                DateBucket.TODAY -> today
                DateBucket.TOMORROW -> today.plusDays(1)
                DateBucket.NEXT7 -> today.plusDays(2)
                DateBucket.LATER -> today.plusDays(7)
                else -> null
            }
            // "Today" for an undated task means today, all day.
            patch = patch.copy(date = shiftTo(t, day))
        }
    }
    if (rule.lists.isNotEmpty() && d.projectMap[t.projectId]?.viewKey() !in rule.lists) {
        d.projects.firstOrNull { it.viewKey() == rule.lists[0] && !it.deleted }?.let { patch = patch.copy(projectId = it.id) }
    }
    if (rule.tags.isNotEmpty() && t.labelIdList.none { d.labelMap[it]?.viewKey() in rule.tags }) {
        d.labels.firstOrNull { it.viewKey() == rule.tags[0] }?.let { patch = patch.copy(labelId = it.id) }
    }
    return patch
}
