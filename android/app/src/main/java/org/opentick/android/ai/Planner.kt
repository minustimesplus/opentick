package org.opentick.android.ai

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import org.opentick.android.data.TaskEntity
import org.opentick.android.ui.tasks.DatePatch
import org.opentick.android.ui.tasks.scheduleOf
import org.opentick.android.ui.tasks.schedulePatch
import org.opentick.android.util.toLocalDate
import org.opentick.android.util.toMillis

// "Plan my day", ported from web/src/lib/ai/planner.ts: fits a day's tasks into
// the time its calendar leaves free. Everything here is a proposal; the tasks
// change when the plan is accepted (planPatches()). All times are minutes since
// midnight of the planned day, and tasks go by their local id.

const val PLAN_STEP = 15
const val MIN_LENGTH = 15
const val MAX_LENGTH = 480
private const val DEFAULT_LENGTH = 30
private const val HIGH_PRIORITY_LENGTH = 60
const val DAY_MINUTES = 24 * 60

data class Span(val start: Int, val end: Int) {
    fun overlaps(o: Span) = start < o.end && o.start < end
}

/** Something already in the calendar, which the plan works around. [taskId] is set for the user's own tasks. */
data class Busy(val key: String, val title: String, val start: Int, val end: Int, val hexColor: String? = null, val taskId: Long? = null) {
    val span get() = Span(start, end)
}

/** [locked] blocks were placed by hand: replanning leaves them where they are. */
data class Block(val taskId: Long, val start: Int, val length: Int, val locked: Boolean = false, val reason: String = "") {
    val end get() = start + length
    val span get() = Span(start, end)
}

/** [left] are the tasks for this day that are not in the plan. */
data class Plan(val blocks: List<Block> = emptyList(), val left: List<Long> = emptyList())

/** [gap] minutes are kept free between two tasks. */
data class Hours(val start: Int, val end: Int, val gap: Int)

/** A task as something to place, in order of importance. [from] is the start to try first. */
data class PlanItem(val taskId: Long, val length: Int, val reason: String = "", val from: Int? = null)

fun roundUp(minutes: Int): Int = (minutes + PLAN_STEP - 1).floorDiv(PLAN_STEP) * PLAN_STEP

fun clampLength(minutes: Double): Int {
    if (minutes.isNaN()) return DEFAULT_LENGTH
    val rounded = (minutes.coerceIn(0.0, 1e6) / PLAN_STEP).roundToInt() * PLAN_STEP
    return (if (rounded == 0) DEFAULT_LENGTH else rounded).coerceIn(MIN_LENGTH, MAX_LENGTH)
}

fun lengthOf(t: TaskEntity): Int {
    val s = scheduleOf(t)
    if (s?.end != null && !s.allDay) return clampLength(ChronoUnit.SECONDS.between(s.start, s.end) / 60.0)
    return if (t.priority >= 3) HIGH_PRIORITY_LENGTH else DEFAULT_LENGTH
}

fun minutesOfDay(t: LocalDateTime): Int = t.hour * 60 + t.minute

/** The part of [start]–[end] that falls on [day], or null. */
fun spanOn(day: LocalDate, start: LocalDateTime, end: LocalDateTime): Span? {
    val from = day.atStartOfDay()
    val to = from.plusDays(1)
    if (start >= to || end <= from) return null
    return Span(if (start <= from) 0 else minutesOfDay(start), if (end >= to) DAY_MINUTES else minutesOfDay(end))
}

/** Tasks that already have a time on this day keep it. */
fun timedTasks(tasks: List<TaskEntity>, day: LocalDate, now: LocalDateTime): List<Busy> = tasks.mapNotNull { t ->
    val s = scheduleOf(t)
    if (t.done || s == null || s.allDay || needsPlace(t, day, now)) return@mapNotNull null
    val span = spanOn(day, s.start, s.end ?: s.start.plusMinutes(lengthOf(t).toLong())) ?: return@mapNotNull null
    Busy("t${t.id}", t.title, span.start, span.end, taskId = t.id)
}

/** Whether a task should get a time on [day]: due that day without a time, or late. */
fun needsPlace(t: TaskEntity, day: LocalDate, now: LocalDateTime): Boolean {
    val s = scheduleOf(t)
    if (t.done || s == null) return false
    // Giving a task that spans several days one time slot would lose its range.
    if (s.end != null && s.end.toLocalDate() > s.start.toLocalDate()) return false
    if (!s.allDay) return (s.end ?: s.start) < now
    return s.start.toLocalDate() <= day
}

/** When a task is due for sorting; undated ones come last. */
private fun dateKey(t: TaskEntity): Long = scheduleOf(t)?.let { s ->
    if (s.allDay && s.end == null) s.start.toLocalDate().atTime(23, 59).toMillis() else s.start.toMillis()
} ?: Long.MAX_VALUE

/** Most important first: priority, then the oldest date. */
val byImportance: Comparator<TaskEntity> = compareByDescending<TaskEntity> { it.priority }.thenBy { dateKey(it) }.thenBy { it.id }

/** Soonest first, undated last. */
val bySoonest: Comparator<TaskEntity> = compareBy<TaskEntity> { dateKey(it) }.then(byImportance)

/** First start at or after [from] where [length] minutes fit, or null. */
private fun firstFree(length: Int, from: Int, until: Int, taken: List<Span>): Int? {
    var start = roundUp(from)
    while (start + length <= until) {
        val hit = taken.firstOrNull { Span(start, start + length).overlaps(it) } ?: return start
        start = roundUp(hit.end)
    }
    return null
}

/**
 * Places [items] in order around [busy] and the locked blocks. What doesn't fit
 * in the day's hours is left out instead of overfilling it.
 */
fun place(items: List<PlanItem>, locked: List<Block>, busy: List<Busy>, hours: Hours): Plan {
    fun pad(b: Block) = Span(b.start - hours.gap, b.end + hours.gap)
    val taken = (busy.map { it.span } + locked.map(::pad)).toMutableList()
    val blocks = locked.toMutableList()
    val left = mutableListOf<Long>()
    for (item in items) {
        val start = firstFree(item.length, max(hours.start, item.from ?: hours.start), hours.end, taken)
            ?: firstFree(item.length, hours.start, hours.end, taken)
        if (start == null) {
            left += item.taskId
            continue
        }
        val block = Block(item.taskId, start, item.length, reason = item.reason)
        blocks += block
        taken += pad(block)
    }
    return Plan(blocks.sortedBy { it.start }, left)
}

/** Moves the blocks that aren't locked out of the way after a change by hand. */
fun reflow(plan: Plan, busy: List<Busy>, hours: Hours): Plan {
    val items = plan.blocks.filter { !it.locked }.map { PlanItem(it.taskId, it.length, it.reason, it.start) }
    val next = place(items, plan.blocks.filter { it.locked }, busy, hours)
    return Plan(next.blocks, plan.left + next.left)
}

/** Whether a block runs into something else, which only happens when it was placed by hand. */
fun conflicts(block: Block, plan: Plan, busy: List<Busy>): Boolean =
    busy.any { block.span.overlaps(it.span) } || plan.blocks.any { it.taskId != block.taskId && block.span.overlaps(it.span) }

/** The hours still ahead on [day]. */
fun hoursLeft(hours: Hours, day: LocalDate, now: LocalDateTime): Hours {
    if (day != now.toLocalDate()) return hours
    return hours.copy(start = min(hours.end, max(hours.start, roundUp(minutesOfDay(now)))))
}

/** Free minutes in the day's hours, before any task is planned. */
fun freeMinutes(busy: List<Busy>, hours: Hours): Int {
    var free = 0
    var at = hours.start
    for (b in busy.sortedBy { it.start }) {
        free += max(0, min(b.start, hours.end) - at)
        at = max(at, b.end)
    }
    return free + max(0, hours.end - at)
}

fun atMinute(day: LocalDate, minutes: Int): LocalDateTime = day.atStartOfDay().plusMinutes(minutes.toLong())

/** What accepting the plan writes to each task. */
fun planPatches(plan: Plan, day: LocalDate): Map<Long, DatePatch> =
    plan.blocks.associate { it.taskId to schedulePatch(atMinute(day, it.start), false, atMinute(day, it.end)) }

fun isLate(t: TaskEntity, now: LocalDateTime): Boolean =
    (t.dueDate ?: t.startDate)?.let { it.toLocalDate() < now.toLocalDate() } ?: false
