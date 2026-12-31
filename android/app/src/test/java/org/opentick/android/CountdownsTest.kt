package org.opentick.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.opentick.android.data.ApiCountdown
import org.opentick.android.ui.countdowns.compareCountdowns
import org.opentick.android.ui.countdowns.countdownDate
import org.opentick.android.ui.countdowns.countdownDateValue
import org.opentick.android.ui.countdowns.countdownDetail
import org.opentick.android.ui.countdowns.countdownSince
import org.opentick.android.ui.countdowns.countdownState
import org.opentick.android.ui.countdowns.countdownUnit
import org.opentick.android.ui.stats.apiWeekStart
import java.time.LocalDate

class CountdownsTest {

    @Test
    fun parsesAndFormatsUtcMidnightDates() {
        val d = countdownDate("2026-12-24T00:00:00Z")
        assertEquals(LocalDate.of(2026, 12, 24), d)
        assertEquals("2026-12-24T00:00:00Z", countdownDateValue(d))
    }

    @Test
    fun oneOffCountdownFutureTodayAndPast() {
        val today = LocalDate.of(2026, 6, 15)

        val future = countdownState(ApiCountdown(id = 1, title = "Trip", date = "2026-06-20T00:00:00Z"), today)
        assertEquals(5, future.days)
        assertNull(future.years)
        assertEquals("days left", countdownUnit(future))

        val now = countdownState(ApiCountdown(id = 2, title = "Launch", date = "2026-06-15T00:00:00Z"), today)
        assertEquals(0, now.days)
        assertNull(now.years)

        val past = countdownState(ApiCountdown(id = 3, title = "Old", date = "2026-06-14T00:00:00Z"), today)
        assertEquals(-1, past.days)
        assertEquals("day ago", countdownUnit(past))
    }

    @Test
    fun repeatingBirthdayAndLeapDayHandling() {
        // Born Feb 29, 2000; on Feb 20, 2026 (non-leap year), next occurrence is Feb 28, 2026.
        val c = ApiCountdown(
            id = 10,
            title = "Alex",
            date = "2000-02-29T00:00:00Z",
            type = "birthday",
            repeatYearly = true,
        )
        val s = countdownState(c, LocalDate.of(2026, 2, 20))
        assertEquals(LocalDate.of(2026, 2, 28), s.target)
        assertEquals(8, s.days)
        assertEquals(26, s.years)
        assertTrue(countdownDetail(c, s).startsWith("Turns 26"))
        assertNull(countdownSince(c, s))

        // After Feb 28 in 2026, rolls over to Feb 28, 2027 (turns 27).
        val after = countdownState(c, LocalDate.of(2026, 3, 1))
        assertEquals(LocalDate.of(2027, 2, 28), after.target)
        assertEquals(27, after.years)
    }

    @Test
    fun repeatingAnniversaryShowsDaysSince() {
        val c = ApiCountdown(
            id = 11,
            title = "Wedding",
            date = "2020-06-15T00:00:00Z",
            type = "anniversary",
            repeatYearly = true,
        )
        val s = countdownState(c, LocalDate.of(2026, 6, 15))
        assertEquals(0, s.days)
        assertEquals(6, s.years)
        assertTrue((s.daysSince ?: 0) > 2000)
        assertTrue(countdownSince(c, s)!!.endsWith("days since"))
    }

    @Test
    fun sortOrderUpcomingSoonestThenPassedMostRecent() {
        val today = LocalDate.of(2026, 6, 15)
        val list = listOf(
            countdownState(ApiCountdown(id = 1, date = "2026-06-01T00:00:00Z"), today), // -14
            countdownState(ApiCountdown(id = 2, date = "2026-06-25T00:00:00Z"), today), // +10
            countdownState(ApiCountdown(id = 3, date = "2026-06-14T00:00:00Z"), today), // -1
            countdownState(ApiCountdown(id = 4, date = "2026-06-15T00:00:00Z"), today), // 0
            countdownState(ApiCountdown(id = 5, date = "2026-06-17T00:00:00Z"), today), // +2
        ).sortedWith(::compareCountdowns)

        assertEquals(listOf(0, 2, 10, -1, -14), list.map { it.days })
    }

    @Test
    fun apiWeekStartMapsJavaDayOfWeekToGoWeekday() {
        assertEquals(1, apiWeekStart(1)) // Monday -> 1
        assertEquals(6, apiWeekStart(6)) // Saturday -> 6
        assertEquals(0, apiWeekStart(7)) // Sunday -> 0
    }
}
