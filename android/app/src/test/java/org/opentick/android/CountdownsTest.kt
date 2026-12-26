package org.opentick.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.opentick.android.data.ApiCountdown
import org.opentick.android.ui.countdown.byCountdown
import org.opentick.android.ui.countdown.countdownDate
import org.opentick.android.ui.countdown.countdownDateValue
import org.opentick.android.ui.countdown.countdownState
import java.time.LocalDate

/** The cases of web/src/lib/countdowns.test.ts. */
class CountdownsTest {
    private val now = LocalDate.of(2026, 10, 22)
    private fun state(date: String, repeat: Boolean = false, today: LocalDate = now) =
        countdownState(ApiCountdown(title = "x", date = "${date}T00:00:00Z", repeatYearly = repeat), today)

    @Test
    fun countsOneOffDates() {
        val ahead = state("2026-12-24")
        assertEquals(63, ahead.days)
        assertNull(ahead.daysSince)
        assertNull(ahead.years)
        val passed = state("2026-09-01")
        assertEquals(-51 to 51, passed.days to passed.daysSince)
        assertEquals(0, state("2026-10-22").days)
    }

    @Test
    fun countsToTheNextYearlyReturn() {
        val birthday = state("1990-10-23", true)
        assertEquals(1 to 36, birthday.days to birthday.years)
        val anniversary = state("2018-06-02", true)
        assertEquals(LocalDate.of(2027, 6, 2), anniversary.target)
        assertEquals(Triple(223, 9, 3064), Triple(anniversary.days, anniversary.years, anniversary.daysSince))
        val future = state("2027-03-01", true)
        assertEquals(130, future.days)
        assertNull(future.years)
    }

    @Test
    fun leapDaysFallOnTheLastOfFebruary() {
        val common = state("2000-02-29", true)
        assertEquals(LocalDate.of(2027, 2, 28) to 27, common.target to common.years)
        val leap = state("2000-02-29", true, LocalDate.of(2027, 10, 1))
        assertEquals(LocalDate.of(2028, 2, 29) to 28, leap.target to leap.years)
    }

    @Test
    fun sortsUpcomingFirst() {
        val days = listOf("2026-01-01", "2026-12-24", "2026-10-01", "2026-10-22", "2026-11-01").map { state(it) }.sortedWith(byCountdown).map { it.days }
        assertEquals(listOf(0, 10, 63, -21, -294), days)
    }

    @Test
    fun onlyTheUtcDateCounts() {
        assertEquals(LocalDate.of(2026, 12, 24), countdownDate("2026-12-24T01:00:00+01:00"))
        assertEquals("2026-12-24T00:00:00Z", countdownDateValue(LocalDate.of(2026, 12, 24)))
    }
}
