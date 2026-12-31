package org.opentick.android.ui.countdowns

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.opentick.android.data.AccountMode
import org.opentick.android.data.Api
import org.opentick.android.data.ApiCountdown
import org.opentick.android.data.ApiException
import org.opentick.android.data.Prefs
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.abs

enum class CountdownType(val key: String, val label: String, val defaultIcon: String) {
    COUNTDOWN("countdown", "Countdown", "⏳"),
    ANNIVERSARY("anniversary", "Anniversary", "💝"),
    BIRTHDAY("birthday", "Birthday", "🎂");

    companion object {
        fun of(key: String?): CountdownType = entries.firstOrNull { it.key == key } ?: COUNTDOWN
    }
}

val COUNTDOWN_ICONS = listOf("⏳", "🎂", "💝", "💍", "✈️", "🏖️", "🎓", "🎉", "🎄", "🏠", "👶", "💼", "📚", "🏃", "⭐")

val COUNTDOWN_COLORS = listOf("4772fa", "e5484d", "f5a623", "f2c94c", "2bb673", "26a69a", "8e5cf7", "e86fb8", "8c8c8c")

/** Computed display state for a countdown on a given local calendar day. */
data class CountdownState(
    /** Days until [target]; positive = future, 0 = today, negative = past. */
    val days: Int,
    /** The occurrence being counted to (next occurrence for repeating past dates). */
    val target: LocalDate,
    /** Original calendar date stored on the countdown. */
    val date: LocalDate,
    /** Age / anniversary count on [target] for repeating dates in the past; null otherwise. */
    val years: Int?,
    /** Days elapsed since [date] for repeating dates in the past; null otherwise. */
    val daysSince: Int?,
)

/** Extracts the calendar date from the server's UTC midnight timestamp (e.g. "2026-12-24T00:00:00Z"). */
fun countdownDate(iso: String): LocalDate {
    val trimmed = iso.trim()
    if (trimmed.length >= 10) {
        runCatching { return LocalDate.parse(trimmed.substring(0, 10)) }
    }
    return runCatching { Instant.parse(trimmed).atZone(ZoneOffset.UTC).toLocalDate() }
        .getOrElse { LocalDate.now() }
}

/** Formats a local calendar date as midnight UTC for the server. */
fun countdownDateValue(d: LocalDate): String =
    "%04d-%02d-%02dT00:00:00Z".format(Locale.US, d.year, d.monthValue, d.dayOfMonth)

/**
 * Next occurrence of [orig] on or after [today].
 * Mirrors web/src/lib/countdowns.ts: Feb 29 falls on Feb 28 in non-leap years.
 */
fun nextOccurrence(orig: LocalDate, today: LocalDate): LocalDate {
    fun inYear(year: Int): LocalDate {
        val maxDay = YearMonth.of(year, orig.monthValue).lengthOfMonth()
        return LocalDate.of(year, orig.monthValue, minOf(orig.dayOfMonth, maxDay))
    }
    val thisYear = inYear(today.year)
    return if (thisYear.isBefore(today)) inYear(today.year + 1) else thisYear
}

fun countdownState(c: ApiCountdown, today: LocalDate = LocalDate.now()): CountdownState {
    val date = countdownDate(c.date)
    if (!c.repeatYearly || date.isAfter(today)) {
        val days = ChronoUnit.DAYS.between(today, date).toInt()
        return CountdownState(days = days, target = date, date = date, years = null, daysSince = null)
    }
    val target = nextOccurrence(date, today)
    val days = ChronoUnit.DAYS.between(today, target).toInt()
    val years = target.year - date.year
    val daysSince = ChronoUnit.DAYS.between(date, today).toInt()
    return CountdownState(days = days, target = target, date = date, years = years, daysSince = daysSince)
}

/** Upcoming soonest first, then passed most recently passed first. */
fun compareCountdowns(a: CountdownState, b: CountdownState): Int {
    val aPast = a.days < 0
    val bPast = b.days < 0
    if (aPast != bPast) return if (aPast) 1 else -1
    return if (aPast) b.days.compareTo(a.days) else a.days.compareTo(b.days)
}

private val dayMonthFmt = DateTimeFormatter.ofPattern("MMM d", Locale.getDefault())
private val fullDateFmt = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.getDefault())

fun countdownDetail(c: ApiCountdown, s: CountdownState): String {
    val years = s.years
    if (years != null) {
        val whenStr = s.target.format(dayMonthFmt)
        return when (CountdownType.of(c.type)) {
            CountdownType.BIRTHDAY -> "Turns $years on $whenStr"
            else -> "$years ${if (years == 1) "year" else "years"} on $whenStr"
        }
    }
    return s.date.format(fullDateFmt)
}

fun countdownSince(c: ApiCountdown, s: CountdownState): String? {
    if (CountdownType.of(c.type) != CountdownType.ANNIVERSARY || s.years == null || s.daysSince == null) return null
    val n = s.daysSince
    return "$n ${if (n == 1) "day" else "days"} since"
}

fun countdownUnit(s: CountdownState): String {
    val n = abs(s.days)
    return if (s.days > 0) {
        if (n == 1) "day left" else "days left"
    } else {
        if (n == 1) "day ago" else "days ago"
    }
}

class CountdownsStore(
    private val api: Api,
    private val prefs: Prefs,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    private val _countdowns = MutableStateFlow<List<ApiCountdown>>(emptyList())
    val countdowns: StateFlow<List<ApiCountdown>> = _countdowns

    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading

    private val _loaded = MutableStateFlow(false)
    val loaded: StateFlow<Boolean> = _loaded

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error

    fun load() {
        if (prefs.mode.value != AccountMode.SERVER) {
            _countdowns.value = emptyList()
            _loaded.value = true
            _loading.value = false
            _error.value = "Sign in to an OpenTick server to use Countdowns."
            return
        }
        scope.launch {
            _loading.value = true
            _error.value = null
            try {
                _countdowns.value = withContext(io) { api.countdowns() }
                _loaded.value = true
            } catch (e: Exception) {
                _error.value = friendlyError(e, "Couldn't load countdowns.")
            } finally {
                _loading.value = false
            }
        }
    }

    fun create(
        title: String,
        date: LocalDate,
        type: CountdownType,
        repeatYearly: Boolean,
        icon: String,
        hexColor: String,
        onDone: (Boolean) -> Unit = {},
    ) {
        val body = buildJsonObject {
            put("title", title.trim())
            put("date", countdownDateValue(date))
            put("type", type.key)
            put("repeat_yearly", repeatYearly)
            put("icon", icon)
            put("hex_color", hexColor.removePrefix("#"))
        }
        scope.launch {
            try {
                val created = withContext(io) { api.createCountdown(body) }
                _countdowns.value = _countdowns.value + created
                _error.value = null
                onDone(true)
            } catch (e: Exception) {
                _error.value = friendlyError(e, "Couldn't save countdown.")
                onDone(false)
            }
        }
    }

    fun update(
        id: Long,
        title: String,
        date: LocalDate,
        type: CountdownType,
        repeatYearly: Boolean,
        icon: String,
        hexColor: String,
        onDone: (Boolean) -> Unit = {},
    ) {
        val patch = buildJsonObject {
            put("title", title.trim())
            put("date", countdownDateValue(date))
            put("type", type.key)
            put("repeat_yearly", repeatYearly)
            put("icon", icon)
            put("hex_color", hexColor.removePrefix("#"))
        }
        scope.launch {
            try {
                val updated = withContext(io) { api.updateCountdown(id, patch) }
                _countdowns.value = _countdowns.value.map { if (it.id == id) updated else it }
                _error.value = null
                onDone(true)
            } catch (e: Exception) {
                _error.value = friendlyError(e, "Couldn't update countdown.")
                onDone(false)
            }
        }
    }

    fun delete(id: Long, onDone: (Boolean) -> Unit = {}) {
        scope.launch {
            try {
                withContext(io) { api.deleteCountdown(id) }
                _countdowns.value = _countdowns.value.filterNot { it.id == id }
                _error.value = null
                onDone(true)
            } catch (e: Exception) {
                _error.value = friendlyError(e, "Couldn't delete countdown.")
                onDone(false)
            }
        }
    }

    fun clear() {
        _countdowns.value = emptyList()
        _loaded.value = false
        _error.value = null
    }

    private fun friendlyError(e: Exception, fallback: String): String =
        if (e is IOException && e !is ApiException) "Connect to the internet to sync countdowns."
        else e.message ?: fallback
}
