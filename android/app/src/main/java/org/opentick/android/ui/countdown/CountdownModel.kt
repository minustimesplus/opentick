package org.opentick.android.ui.countdown

import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.opentick.android.data.AccountMode
import org.opentick.android.data.Api
import org.opentick.android.data.ApiCountdown
import org.opentick.android.data.Prefs
import org.opentick.android.data.countdowns
import org.opentick.android.data.deleteCountdown
import org.opentick.android.data.saveCountdown
import org.opentick.android.ui.habits.HabitsStore.Companion.errorText

/** Where a countdown stands on a day (web lib/countdowns.ts). */
data class CountdownState(
    val date: LocalDate,
    /** The date counted to: the next yearly return for repeating countdowns. */
    val target: LocalDate,
    /** Days until [target]: 0 today, negative passed. */
    val days: Int,
    /** Days since the original date, when it has passed. */
    val daysSince: Int?,
    /** Full years from the original date to [target], for repeating countdowns. */
    val years: Int?,
)

/** The calendar date of an API date. Only its UTC date counts. */
fun countdownDate(value: String): LocalDate = OffsetDateTime.parse(value).withOffsetSameInstant(ZoneOffset.UTC).toLocalDate()

fun countdownDateValue(date: LocalDate): String = "${date}T00:00:00Z"

fun countdownState(c: ApiCountdown, today: LocalDate = LocalDate.now()): CountdownState {
    val date = countdownDate(c.date)
    val since = if (date <= today) ChronoUnit.DAYS.between(date, today).toInt() else null
    var target = date
    var years: Int? = null
    if (c.repeatYearly && date < today) {
        // Feb 29 falls on Feb 28 in other years.
        target = date.withYear(today.year)
        if (target < today) target = date.withYear(today.year + 1)
        years = target.year - date.year
    }
    return CountdownState(date, target, ChronoUnit.DAYS.between(today, target).toInt(), since, years)
}

/** Upcoming countdowns soonest first, then passed ones most recent first. */
val byCountdown: Comparator<CountdownState> = compareBy<CountdownState> { it.days < 0 }.thenBy { abs(it.days) }

fun defaultIcon(type: String) = when (type) {
    "anniversary" -> "💝"
    "birthday" -> "🎂"
    else -> "⏳"
}

/** The account's countdowns. Online only, like habits. */
class CountdownStore(private val api: Api, private val prefs: Prefs, private val scope: CoroutineScope) {
    private val _items = MutableStateFlow<List<ApiCountdown>>(emptyList())
    val items: StateFlow<List<ApiCountdown>> = _items
    private val _loaded = MutableStateFlow(false)
    val loaded: StateFlow<Boolean> = _loaded
    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error

    fun load() = scope.launch {
        if (prefs.mode.value != AccountMode.SERVER) {
            clear()
            return@launch
        }
        try {
            _items.value = withContext(Dispatchers.IO) { api.countdowns() }
            _loaded.value = true
            _error.value = null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _error.value = errorText(e)
        }
    }

    /** Throws what went wrong, as does [remove]. */
    suspend fun save(c: ApiCountdown) {
        val saved = withContext(Dispatchers.IO) { api.saveCountdown(c) }
        _items.value = _items.value.filter { it.id != saved.id } + saved
    }

    suspend fun remove(id: Long) {
        withContext(Dispatchers.IO) { api.deleteCountdown(id) }
        _items.value = _items.value.filter { it.id != id }
    }

    fun clear() {
        _items.value = emptyList()
        _loaded.value = false
        _error.value = null
    }
}
