package org.opentick.android.ui.calendar

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * How close (in days) a swipe has to coast to a week start for the Week view to
 * lock onto that week instead of the nearest day.
 */
const val WEEK_PULL = 1.5f

/**
 * The day, counted from the strip's base, that a swipe settles on: the whole day
 * nearest to where it would coast to ([coast], in days). In the Week view, week
 * starts (multiples of 7) pull it in from up to [WEEK_PULL] days away.
 *
 * One swipe never moves more than a page from where it started ([from]), however
 * hard the fling: in the Week view at most 7 days (a fling that would go further
 * stops at the week start it passes), in the 3 Day view 3 days, in the Day view one.
 */
fun settleDay(from: Float, coast: Float, columns: Int, weekPull: Boolean): Int {
    var target = coast.roundToInt()
    if (weekPull) {
        val week = (coast / 7f).roundToInt() * 7
        if (abs(coast - week) <= WEEK_PULL) target = week
    }
    val start = from.roundToInt()
    if (!weekPull) return target.coerceIn(start - columns, start + columns)
    // A fling past a week from the start lands on the last week start before that.
    return when {
        target > start + 7 -> Math.floorDiv(start + 7, 7) * 7
        target < start - 7 -> -Math.floorDiv(7 - start, 7) * 7
        else -> target
    }
}

/**
 * The sideways position of the Week, 3 Day and Day views. Days scroll freely, so
 * the end of one week and the start of the next can be on screen together, and
 * a swipe settles on a whole day (or locks onto a week, see [settleDay]).
 *
 * [base] is position 0; in the Week view it is a week start, so week starts are
 * multiples of 7.
 */
@Stable
class DayStrip(val base: LocalDate, val columns: Int, val weekPull: Boolean) {
    /** The first column, in days from [base]; fractional while scrolling. */
    var pos by mutableFloatStateOf(0f)
        private set

    /** Whether it is gliding to a day after a swipe; a touch then catches it at once. */
    var settling by mutableStateOf(false)
        private set

    /** The first column's whole day; the columns rendered start here. */
    val firstIndex: Int by derivedStateOf { floor(pos).toInt() }

    /** The day that is mostly in the first column: the title, + button and view switches use it. */
    val leading: LocalDate by derivedStateOf { base.plusDays(pos.roundToInt().toLong()) }

    fun dayAt(index: Int): LocalDate = base.plusDays(index.toLong())

    private var dragFrom = 0f
    private var glide: Job? = null

    fun startDrag() {
        glide?.cancel()
        glide = null
        settling = false
        dragFrom = pos
    }

    /** Moves by [days]; positive shows later days. */
    fun dragBy(days: Float) {
        pos += days
    }

    /**
     * Glides to the day the swipe settles on. [coast] is where the fling would
     * stop on its own and [velocity] its speed, both in days.
     */
    suspend fun settle(coast: Float, velocity: Float) {
        glide = currentCoroutineContext()[Job]
        val target = settleDay(dragFrom, coast, columns, weekPull).toFloat()
        settling = true
        try {
            animate(pos, target, velocity, spring(stiffness = Spring.StiffnessMediumLow)) { v, _ -> pos = v }
        } finally {
            settling = false
        }
    }
}
