package org.opentick.android.util

import org.opentick.android.ui.tasks.DatePatch
import org.opentick.android.ui.tasks.schedulePatch
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.temporal.TemporalAdjusters

/**
 * TickTick-style smart recognition for the quick add bar, in English and
 * French, ported from web/src/lib/parse.ts:
 *   dates     today, tomorrow, monday..sunday, next week, in 3 days, 26/10, 26 oct, oct 26
 *   times     3pm, 3:30pm, 15:00, 15h, 15h30, at 15:00, 14:00-16:00, 2pm-4pm
 *   priority  !high !medium !low  (!h !m !l, !3 !2 !1, !!! !! !, !haute !moyenne !faible)
 *   tags      #tag
 *   list      ~List or ^List
 *   assignee  @username (@ followed by a digit is a time: @3pm)
 *   repeat    every day, every 2 weeks, every other monday, every mon and thu, every 15th, tous les lundis
 */
data class Parsed(
    val title: String,
    val date: LocalDate?,
    val time: LocalTime?,
    val priority: Int?,
    val labels: List<String>,
    val list: String?,
    val matches: List<String>,
    val endTime: LocalTime? = null,
    /** Usernames after @. */
    val assignees: List<String> = emptyList(),
    val repeat: RepeatSpec? = null,
    /** Whether a date or time was typed, and not only a repeat. */
    val dated: Boolean = date != null,
    /** For repeats: the first day on or after a day that the repeat falls on. */
    val repeatStart: ((LocalDate) -> LocalDate)? = null,
)

/** The dates and repeat a new task gets. */
data class TypedDates(val dates: DatePatch, val repeat: RepeatFields?)

/**
 * What was typed, over the date [chosen] elsewhere. A chosen date stays when
 * only a repeat was typed (moved to a day it falls on), or always when it was
 * [picked] by hand.
 */
fun Parsed.typedDates(chosen: Long?, picked: Boolean): TypedDates {
    if (chosen != null && (picked || !dated)) {
        val day = chosen.toLocalDate()
        val first = repeatStart?.invoke(day) ?: day
        val due = chosen.toLocalDateTime().toLocalTime().let { if (isAllDay(chosen)) allDayMillis(first) else atTimeMillis(first, it) }
        return TypedDates(DatePatch(due, null, null), repeat?.let { repeatFields(it, first) })
    }
    if (date == null) return TypedDates(DatePatch(null, null, null), null)
    return TypedDates(schedulePatch(date.atTime(time ?: LocalTime.MIDNIGHT), time == null, endTime?.let { date.atTime(it) }), repeat?.let { repeatFields(it, date) })
}

object QuickAddParser {
    private val WEEKDAYS = listOf("monday lundi", "tuesday mardi", "wednesday mercredi", "thursday jeudi", "friday vendredi", "saturday samedi", "sunday dimanche").words { DayOfWeek.of(it + 1) }
    private val SHORT_WEEKDAYS = listOf("mon", "tue tues", "wed", "thu thur thurs", "fri", "sat", "sun").words { DayOfWeek.of(it + 1) }
    private val MONTHS = listOf(
        "jan january janvier janv", "feb february fevrier février fev fév févr", "mar march mars", "apr april avril avr", "may mai", "jun june juin",
        "jul july juillet juil", "aug august aout août", "sep sept september septembre", "oct october octobre", "nov november novembre", "dec december decembre décembre déc",
    ).words { it + 1 }
    private val NUMBERS = listOf("", "", "other second two deux", "three third trois", "four quatre").words { it }

    private fun <T> List<String>.words(value: (Int) -> T): Map<String, T> =
        flatMapIndexed { i, names -> names.split(' ').filter { it.isNotEmpty() }.map { it to value(i) } }.toMap()

    private fun Collection<String>.alternatives() = sortedByDescending { it.length }.joinToString("|")

    private val MONTH = MONTHS.keys.alternatives()
    private val WEEKDAY = WEEKDAYS.keys.alternatives()
    // Weekdays after "every", where short and plural names are safe to read.
    private val REPEAT_DAY = "(?:${(WEEKDAYS.keys + SHORT_WEEKDAYS.keys).alternatives()})s?"
    private val REPEAT_DAYS = """$REPEAT_DAY(?:(?:\s*,\s*|\s+)(?:(?:and|et|&)\s+)?(?:(?:every|les)\s+)?$REPEAT_DAY)*"""
    private const val EVERY = """(?:every|each|chaque|tous\s+les|toutes\s+les)"""
    private val COUNT = """(?:(\d{1,2}|${NUMBERS.keys.alternatives()})\s+)?"""
    // 15:00, 15h, 15h30, 3pm, 3:30pm, 3 pm
    private const val TIME = """(\d{1,2})(?:(?::|h)(\d{2})?)?\s*(am|pm)?"""

    private fun re(pattern: String) = Regex(pattern, RegexOption.IGNORE_CASE)
    private fun every(rest: String) = re("""\s$EVERY\s+$rest(?=\s)""")

    private val PRIORITY = re("""\s(!{1,3}|!(?:high|haute|h|3|medium|moyenne|moyen|m|2|low|faible|basse|l|1|none|aucune|0))(?=\s)""")
    private val LABEL = Regex("""\s#([\p{L}\p{N}_\-/]+)(?=\s)""")
    private val ASSIGNEE = Regex("""\s@(\p{L}[\p{L}\p{N}_.\-]*)(?=\s)""")
    private val LIST = Regex("""\s[~^]([\p{L}\p{N}_\-]+)(?=\s)""")

    private val MONTHLY = every("""(?:month\s+on\s+the\s+(\d{1,2})(?:st|nd|rd|th)?|(\d{1,2})(?:st|nd|rd|th)(?:\s+of\s+the\s+month)?|(\d{1,2})\s+du\s+mois)""")
    private val MONTHLY_FR = re("""\sle\s+(\d{1,2})(?:er)?\s+de\s+chaque\s+mois(?=\s)""")
    private val EVERY_WORKDAY = every("""(?:weekdays?|workdays?|jours?\s+(?:ouvrés?|ouvrables?))""")
    private val EVERY_WEEKEND = every("(?:weekends?|week-ends?)")
    private val WEEKS_ON = every("""$COUNT(?:weeks?|semaines?)\s+(?:on\s+|le\s+|les\s+)($REPEAT_DAYS)""")
    private val EVERY_DAYS = every("$COUNT($REPEAT_DAYS)")
    private val EVERY_UNIT = every("$COUNT(days?|jours?|weeks?|semaines?|months?|mois|years?|années?|ans?)")

    private val AFTER_TOMORROW = re("""\s(day after tomorrow|après-demain|apres-demain|après demain)(?=\s)""")
    private val TODAY = re("""\s(today|tod|aujourd'hui|aujourd’hui|auj|tonight|ce soir)(?=\s)""")
    private val TOMORROW = re("""\s(tomorrow|tmr|tmrw|demain)(?=\s)""")
    private val NEXT_WEEK = re("""\s(next week|semaine prochaine|la semaine prochaine)(?=\s)""")
    private val IN_DAYS = re("""\s(?:in|dans)\s+(\d{1,3})\s*(days?|jours?|weeks?|semaines?)(?=\s)""")
    private val ON_WEEKDAY = re("""\s(?:(?:on|next|this|ce|le)\s+)?($WEEKDAY)(?:\s+(?:prochain|next))?(?=\s)""")
    // "mon" is also French for "my": it counts after a word like "next", or last or before a time.
    private val ON_SHORT_WEEKDAY = re("""\s(?:(?:on|next|this)\s+(${SHORT_WEEKDAYS.keys.alternatives()})|(${(SHORT_WEEKDAYS.keys - "mon").alternatives()})|(mon)(?=\s*$|\s+(?:at\s+)?\d))(?=\s)""")
    private val SLASHES = Regex("""\s(\d{1,2})/(\d{1,2})(?:/(\d{4}|\d{2}))?(?=\s)""")
    private val DAY_MONTH = re("""\s(\d{1,2})(?:st|nd|rd|th|er)?\s+($MONTH)\.?(?:\s+(\d{4}))?(?=\s)""")
    private val MONTH_DAY = re("""\s($MONTH)\.?\s+(\d{1,2})(?:st|nd|rd|th)?(?:,?\s+(\d{4}))?(?=\s)""")

    private val RANGE = re("""\s(?:at\s+|à\s+|a\s+|de\s+|from\s+)?$TIME\s*(?:-|–|to|à|a)\s*$TIME(?=\s)""")
    private val AT = re("""\s(at\s+|à\s+|@)?$TIME(?=\s)""")
    private val TONIGHT = re("""\s(tonight|ce soir)\s""")

    private fun timeOf(h: String, m: String, ap: String, marked: Boolean): LocalTime? {
        if (!marked && ap.isEmpty() && m.isEmpty()) return null
        var hour = h.toInt()
        val min = m.ifEmpty { "0" }.toInt()
        if (ap.isNotEmpty()) {
            if (hour > 12) return null
            if (ap.equals("pm", true) && hour < 12) hour += 12
            if (ap.equals("am", true) && hour == 12) hour = 0
        }
        return if (hour > 23 || min > 59) null else LocalTime.of(hour, min)
    }

    /** A day of a month, next year when it has passed and no year was typed; null when there is none such. */
    private fun dayOf(day: String, month: Int, year: String, today: LocalDate): LocalDate? = runCatching {
        if (year.isNotEmpty()) return LocalDate.of(year.toInt() + if (year.length == 2) 2000 else 0, month, day.toInt())
        (0..8).firstNotNullOf { y -> runCatching { LocalDate.of(today.year + y, month, day.toInt()) }.getOrNull()?.takeIf { it >= today } }
    }.getOrNull()

    /** [listNames], without emoji, let `~Home Renovation` match a list of several words. */
    fun parse(input: String, now: LocalDateTime = LocalDateTime.now(zone), listNames: List<String> = emptyList()): Parsed {
        // A star marks a date picked from the web's suggestions: *tomorrow is tomorrow.
        var text = " " + input.replace(Regex("""(^|\s)\*(?=[\p{L}\p{N}])"""), "$1") + " "
        val matches = mutableListOf<String>()
        val today = now.toLocalDate()

        fun drop(m: MatchResult) {
            matches += m.value.trim()
            text = text.replaceRange(m.range, " ")
        }
        fun take(re: Regex): List<String>? = re.find(text)?.let { drop(it); it.groupValues }
        fun all(re: Regex) = generateSequence { take(re)?.get(1) }.toList()

        val priority = take(PRIORITY)?.get(1)?.lowercase()?.let { v ->
            when (v) {
                "!high", "!haute", "!h", "!3", "!!!" -> 3
                "!medium", "!moyenne", "!moyen", "!m", "!2", "!!" -> 2
                "!low", "!faible", "!basse", "!l", "!1", "!" -> 1
                else -> 0
            }
        }
        val labels = all(LABEL)
        val assignees = all(ASSIGNEE)
        val list = listNames.filter { it.isNotBlank() }.sortedByDescending { it.length }.firstNotNullOfOrNull { take(re("""\s[~^](${Regex.escape(it)})(?=\s)"""))?.get(1) }
            ?: take(LIST)?.get(1)

        // Before the date: "every monday" is not just next Monday.
        var repeat: RepeatSpec? = null
        var monthDate: Int? = null
        fun interval(v: String) = if (v.isEmpty()) 1 else NUMBERS[v.lowercase()] ?: v.toInt().coerceAtLeast(1)
        fun weekdays(v: String) = Regex("""\p{L}+""").findAll(v.lowercase()).mapNotNull { w ->
            listOf(w.value, w.value.removeSuffix("s")).firstNotNullOfOrNull { WEEKDAYS[it] ?: SHORT_WEEKDAYS[it] }?.value
        }.toSet()
        (take(MONTHLY) ?: take(MONTHLY_FR))?.let { m ->
            repeat = RepeatSpec(RepeatFreq.MONTHLY)
            monthDate = m.drop(1).first { it.isNotEmpty() }.toInt().takeIf { it in 1..31 }
        } ?: take(EVERY_WORKDAY)?.let { repeat = RepeatSpec(RepeatFreq.WEEKLY, weekdays = WORKDAYS) }
            ?: take(EVERY_WEEKEND)?.let { repeat = RepeatSpec(RepeatFreq.WEEKLY, weekdays = setOf(6, 7)) }
            ?: (take(WEEKS_ON) ?: take(EVERY_DAYS))?.let { m -> repeat = RepeatSpec(RepeatFreq.WEEKLY, interval(m[1]), weekdays(m[2])) }
            ?: take(EVERY_UNIT)?.let { m ->
                val unit = m[2].lowercase()
                val freq = when {
                    unit.startsWith("day") || unit.startsWith("jour") -> RepeatFreq.DAILY
                    unit.startsWith("week") || unit.startsWith("semaine") -> RepeatFreq.WEEKLY
                    unit.startsWith("mo") -> RepeatFreq.MONTHLY
                    else -> RepeatFreq.YEARLY
                }
                repeat = RepeatSpec(freq, interval(m[1]))
            }
        val spec = repeat
        val onDay = monthDate
        val repeatStart = { from: LocalDate ->
            // Two months reach every day of the month, the 31st included.
            (0L until 62).map(from::plusDays).firstOrNull { d ->
                if (spec != null && spec.weekdays.isNotEmpty()) d.dayOfWeek.value in spec.weekdays else onDay == null || d.dayOfMonth == onDay
            } ?: from
        }

        var day: LocalDate? = null
        if (take(AFTER_TOMORROW) != null) day = today.plusDays(2)
        else if (take(TODAY) != null) day = today
        else if (take(TOMORROW) != null) day = today.plusDays(1)
        else if (take(NEXT_WEEK) != null) day = today.with(TemporalAdjusters.next(DayOfWeek.MONDAY))
        else take(IN_DAYS)?.let { m -> day = today.plusDays(m[1].toLong() * if (m[2][0].lowercaseChar() in "ws") 7 else 1) }
            ?: take(ON_WEEKDAY)?.let { m -> day = today.with(TemporalAdjusters.next(WEEKDAYS.getValue(m[1].lowercase()))) }
            ?: take(ON_SHORT_WEEKDAY)?.let { m -> day = today.with(TemporalAdjusters.next(SHORT_WEEKDAYS.getValue(m.drop(1).first { it.isNotEmpty() }.lowercase()))) }
            ?: (SLASHES.find(text)?.let { m -> dayOf(m.groupValues[1], m.groupValues[2].toInt(), m.groupValues[3], today)?.to(m) }
                ?: DAY_MONTH.find(text)?.let { m -> dayOf(m.groupValues[1], MONTHS.getValue(m.groupValues[2].lowercase()), m.groupValues[3], today)?.to(m) }
                ?: MONTH_DAY.find(text)?.let { m -> dayOf(m.groupValues[2], MONTHS.getValue(m.groupValues[1].lowercase()), m.groupValues[3], today)?.to(m) })
                ?.let { (d, m) -> day = d; drop(m) }

        var time: LocalTime? = null
        var end: LocalTime? = null
        RANGE.find(text)?.let { m ->
            val (h1, m1, a1, h2, m2, a2) = m.destructured
            val marked = m.value.contains(Regex("[hH:]")) || a2.isNotEmpty()
            val from = timeOf(h1, m1, a1.ifEmpty { a2 }, marked || a1.isNotEmpty())
            val to = timeOf(h2, m2, a2, marked)
            if (from != null && to != null && to > from) {
                time = from
                end = to
                drop(m)
            }
        }
        if (time == null) AT.find(text)?.let { m ->
            val (at, h, min, ap) = m.destructured
            timeOf(h, min, ap, at.isNotEmpty() || m.value.contains(Regex("[hH:]")))?.let { time = it; drop(m) }
        }
        if (time == null && TONIGHT.containsMatchIn(" $input ")) time = LocalTime.of(20, 0)

        val dated = day != null || time != null
        // A bare time that already passed today means tomorrow.
        val base = day ?: if (time?.isBefore(now.toLocalTime().withSecond(0).withNano(0)) == true) today.plusDays(1) else today
        // A repeat needs a date to count from.
        val date = if (spec != null) repeatStart(base) else base.takeIf { dated }
        val title = text.replace(Regex("\\s+"), " ").trim()
        return Parsed(title.ifEmpty { input.trim() }, date, time, priority, labels, list, matches, end, assignees, spec, dated, repeatStart.takeIf { spec != null })
    }
}
