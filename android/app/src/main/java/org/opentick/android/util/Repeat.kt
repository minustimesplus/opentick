package org.opentick.android.util

import org.opentick.android.data.TaskEntity
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale

// Repeats, ported from the web's lib/repeat.ts. They are stored as an RFC 5545
// RRULE in repeat_rule (the server evaluates it); repeat_mode 2 makes the next
// date count from the completion day. Tasks from before repeat rules use
// repeat_after/repeat_mode, which parseRepeat reads too.

enum class RepeatFreq(val unit: String) { DAILY("day"), WEEKLY("week"), MONTHLY("month"), YEARLY("year") }

/** Monthly: on the due date's day, on its nth weekday, or on the last day. */
enum class MonthMode { DAY, NTH, LAST }

data class RepeatSpec(
    val freq: RepeatFreq,
    val interval: Int = 1,
    /** Weekly: ISO weekdays (1 = Monday … 7 = Sunday); empty means the due date's weekday. */
    val weekdays: Set<Int> = emptySet(),
    val monthMode: MonthMode = MonthMode.DAY,
    val afterCompletion: Boolean = false,
    val until: LocalDate? = null,
    val count: Int? = null,
    /** A rule the editor can't show (BYMONTH, several BYMONTHDAYs, ...); kept as is. */
    val raw: String? = null,
)

/** The task fields a repeat is stored in. */
data class RepeatFields(val rule: String, val after: Long, val mode: Int)

private val DAY_CODES = listOf("MO", "TU", "WE", "TH", "FR", "SA", "SU") // index = ISO weekday - 1
val WORKDAYS = setOf(1, 2, 3, 4, 5)

private fun parseUntil(v: String): LocalDate? {
    val m = Regex("^(\\d{4})(\\d{2})(\\d{2})").find(v) ?: return null
    return runCatching { LocalDate.of(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt()) }.getOrNull()
}

/** The nth occurrence of [anchor]'s weekday in its month, or -1 when it is the last one. */
fun weekdayOrdinal(anchor: LocalDate): Int {
    val n = (anchor.dayOfMonth - 1) / 7 + 1
    return if (n >= 4 && anchor.dayOfMonth + 7 > anchor.lengthOfMonth()) -1 else n
}

fun parseRule(rule: String, afterCompletion: Boolean = false): RepeatSpec? {
    val parts = LinkedHashMap<String, String>()
    for (p in rule.replace(Regex("^RRULE:", RegexOption.IGNORE_CASE), "").uppercase().split(';')) {
        val kv = p.split('=')
        if (kv.size == 2 && kv[0].isNotBlank() && kv[1].isNotBlank()) parts[kv[0]] = kv[1]
    }
    val freq = runCatching { RepeatFreq.valueOf(parts["FREQ"] ?: "") }.getOrNull() ?: return null
    var spec = RepeatSpec(
        freq = freq,
        interval = parts["INTERVAL"]?.toIntOrNull()?.takeIf { it > 0 } ?: 1,
        afterCompletion = afterCompletion,
        count = parts["COUNT"]?.toIntOrNull()?.takeIf { it > 0 },
        until = parts["UNTIL"]?.let(::parseUntil),
    )
    var editable = parts.keys.all { it in setOf("FREQ", "INTERVAL", "COUNT", "UNTIL", "BYDAY", "BYMONTHDAY", "WKST") }
    val byDay = parts["BYDAY"]
    val byMonthDay = parts["BYMONTHDAY"]
    when {
        freq == RepeatFreq.WEEKLY && byDay != null -> {
            val days = byDay.split(',').map { DAY_CODES.indexOf(it) }
            if (days.any { it < 0 }) editable = false
            spec = spec.copy(weekdays = days.filter { it >= 0 }.map { it + 1 }.toSortedSet())
        }
        freq == RepeatFreq.MONTHLY && byDay != null && byMonthDay == null && Regex("^-?\\d[A-Z]{2}$").matches(byDay) -> spec = spec.copy(monthMode = MonthMode.NTH)
        freq == RepeatFreq.MONTHLY && byMonthDay == "-1" && byDay == null -> spec = spec.copy(monthMode = MonthMode.LAST)
        byDay != null || byMonthDay != null -> editable = false
    }
    return if (editable) spec else spec.copy(raw = rule)
}

/** The repeat a task has, or null when it doesn't repeat. */
fun parseRepeat(rule: String, after: Long, mode: Int): RepeatSpec? {
    if (rule.isNotBlank()) return parseRule(rule, mode == 2)
    if (mode == 1) return RepeatSpec(RepeatFreq.MONTHLY)
    if (after <= 0) return null
    val day = 86400L
    val ac = mode == 2
    return when {
        after % (7 * day) == 0L -> RepeatSpec(RepeatFreq.WEEKLY, interval = (after / (7 * day)).toInt(), afterCompletion = ac)
        after == 365 * day -> RepeatSpec(RepeatFreq.YEARLY, afterCompletion = ac)
        after % day == 0L -> RepeatSpec(RepeatFreq.DAILY, interval = (after / day).toInt(), afterCompletion = ac)
        // Sub-day intervals predate repeat rules; keep them as they are.
        else -> RepeatSpec(RepeatFreq.DAILY, afterCompletion = ac, raw = "repeat_after=$after")
    }
}

fun TaskEntity.repeatSpec(): RepeatSpec? = parseRepeat(repeatRule, repeatAfter, repeatMode)

/** The RRULE for a spec. Monthly nth-weekday rules are pinned to the anchor (the due date). */
fun buildRule(spec: RepeatSpec, anchor: LocalDate): String {
    val parts = mutableListOf("FREQ=${spec.freq.name}")
    if (spec.interval > 1) parts += "INTERVAL=${spec.interval}"
    if (!spec.afterCompletion) {
        if (spec.freq == RepeatFreq.WEEKLY && spec.weekdays.isNotEmpty()) {
            parts += "BYDAY=" + spec.weekdays.sorted().joinToString(",") { DAY_CODES[it - 1] }
        }
        if (spec.freq == RepeatFreq.MONTHLY && spec.monthMode == MonthMode.NTH) parts += "BYDAY=${weekdayOrdinal(anchor)}${DAY_CODES[anchor.dayOfWeek.value - 1]}"
        if (spec.freq == RepeatFreq.MONTHLY && spec.monthMode == MonthMode.LAST) parts += "BYMONTHDAY=-1"
    }
    if (spec.count != null) parts += "COUNT=${spec.count}"
    else if (spec.until != null) parts += "UNTIL=%04d%02d%02d".format(spec.until.year, spec.until.monthValue, spec.until.dayOfMonth)
    return parts.joinToString(";")
}

/** Task fields for a repeat; null clears it. A raw rule the editor can't show is kept as it is. */
fun repeatFields(spec: RepeatSpec?, anchor: LocalDate): RepeatFields = when {
    spec == null -> RepeatFields("", 0, 0)
    spec.raw != null && !spec.raw.startsWith("repeat_after=") -> RepeatFields(spec.raw, 0, if (spec.afterCompletion) 2 else 0)
    else -> RepeatFields(buildRule(spec.copy(raw = null), anchor), 0, if (spec.afterCompletion) 2 else 0)
}

// ─── Presets ───────────────────────────────────────────────────────────

enum class RepeatPreset { NONE, DAILY, WORKDAYS, WEEKLY, BIWEEKLY, MONTHLY, YEARLY }

fun presetSpec(p: RepeatPreset): RepeatSpec? = when (p) {
    RepeatPreset.NONE -> null
    RepeatPreset.DAILY -> RepeatSpec(RepeatFreq.DAILY)
    RepeatPreset.WORKDAYS -> RepeatSpec(RepeatFreq.WEEKLY, weekdays = WORKDAYS)
    RepeatPreset.WEEKLY -> RepeatSpec(RepeatFreq.WEEKLY)
    RepeatPreset.BIWEEKLY -> RepeatSpec(RepeatFreq.WEEKLY, interval = 2)
    RepeatPreset.MONTHLY -> RepeatSpec(RepeatFreq.MONTHLY)
    RepeatPreset.YEARLY -> RepeatSpec(RepeatFreq.YEARLY)
}

/** The preset a spec is, or null for anything custom. */
fun matchPreset(spec: RepeatSpec?): RepeatPreset? {
    if (spec == null) return RepeatPreset.NONE
    if (spec.raw != null || spec.afterCompletion) return null
    val ref = LocalDate.of(2000, 1, 3)
    return RepeatPreset.entries.firstOrNull { p -> presetSpec(p)?.let { buildRule(it, ref) == buildRule(spec, ref) } == true }
}

private fun weekdayShort(iso: Int) = DayOfWeek.of(iso).getDisplayName(TextStyle.SHORT, Locale.getDefault())
private fun weekdayLong(d: LocalDate) = d.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.getDefault())

fun presetLabel(p: RepeatPreset, anchor: LocalDate): String = when (p) {
    RepeatPreset.NONE -> "None"
    RepeatPreset.DAILY -> "Daily"
    RepeatPreset.WORKDAYS -> "Every weekday (Mon–Fri)"
    RepeatPreset.WEEKLY -> "Weekly (${weekdayLong(anchor)})"
    RepeatPreset.BIWEEKLY -> "Every 2 weeks"
    RepeatPreset.MONTHLY -> "Monthly (on day ${anchor.dayOfMonth})"
    RepeatPreset.YEARLY -> "Yearly (${anchor.month.getDisplayName(TextStyle.SHORT, Locale.getDefault())} ${anchor.dayOfMonth})"
}

fun unitLabel(freq: RepeatFreq, n: Int) = if (n == 1) freq.unit else freq.unit + "s"

private fun ordinalLabel(n: Int) = when (n) { -1 -> "last"; 1 -> "1st"; 2 -> "2nd"; 3 -> "3rd"; else -> "4th" }

fun nthLabel(anchor: LocalDate) = "On the ${ordinalLabel(weekdayOrdinal(anchor))} ${weekdayLong(anchor)}"

/** A one-line description of a repeat, e.g. "Every 2 weeks · Mon, Fri · 5 times". */
fun describeRepeat(spec: RepeatSpec?, anchor: LocalDate?): String {
    if (spec == null) return "None"
    val a = anchor ?: LocalDate.now()
    val preset = matchPreset(spec)
    var s = when {
        preset != null && preset != RepeatPreset.NONE && anchor != null -> presetLabel(preset, a)
        spec.raw != null -> "Custom"
        else -> {
            var x = if (spec.interval == 1) "Every ${unitLabel(spec.freq, 1)}" else "Every ${spec.interval} ${unitLabel(spec.freq, spec.interval)}"
            if (!spec.afterCompletion) {
                if (spec.freq == RepeatFreq.WEEKLY && spec.weekdays.isNotEmpty()) x += " · " + spec.weekdays.sorted().joinToString(", ") { weekdayShort(it) }
                if (spec.freq == RepeatFreq.MONTHLY) x += " · " + when (spec.monthMode) {
                    MonthMode.LAST -> "on the last day"
                    MonthMode.NTH -> nthLabel(a).replaceFirstChar { it.lowercase() }
                    MonthMode.DAY -> "on day ${a.dayOfMonth}"
                }
            }
            x
        }
    }
    if (spec.afterCompletion) s += " · after completion"
    if (spec.count != null) s += " · ${spec.count} times"
    else if (spec.until != null) s += " · until ${formatLongDay(spec.until)}"
    return s
}
