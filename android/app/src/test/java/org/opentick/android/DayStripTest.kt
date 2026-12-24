package org.opentick.android

import org.junit.Assert.assertEquals
import org.junit.Test
import org.opentick.android.ui.calendar.settleDay

/** Where a sideways swipe in the Week, 3 Day and Day views comes to rest. */
class DayStripTest {
    @Test
    fun weekViewSettlesOnAnyDay() {
        // Coasting to Wednesday of the next week shows Wednesday to Tuesday.
        assertEquals(9, settleDay(from = 0f, coast = 9.2f, columns = 7, weekPull = true))
        assertEquals(-4, settleDay(from = 0f, coast = -3.6f, columns = 7, weekPull = true))
    }

    @Test
    fun weekViewLocksOntoNearbyWeeks() {
        assertEquals(7, settleDay(from = 0f, coast = 5.6f, columns = 7, weekPull = true))
        assertEquals(7, settleDay(from = 0f, coast = 8.4f, columns = 7, weekPull = true))
        assertEquals(0, settleDay(from = 3f, coast = 1.2f, columns = 7, weekPull = true))
        assertEquals(-7, settleDay(from = 0f, coast = -6.2f, columns = 7, weekPull = true))
    }

    @Test
    fun threeDayViewHasNoWeekPull() {
        assertEquals(6, settleDay(from = 0f, coast = 5.6f, columns = 3, weekPull = false))
        assertEquals(1, settleDay(from = 0f, coast = 1.2f, columns = 3, weekPull = false))
    }

    @Test
    fun dayViewMovesOneDayAtMost() {
        assertEquals(1, settleDay(from = 0f, coast = 4.8f, columns = 1, weekPull = false))
        assertEquals(-1, settleDay(from = 0f, coast = -0.7f, columns = 1, weekPull = false))
        assertEquals(0, settleDay(from = 0f, coast = 0.3f, columns = 1, weekPull = false))
    }
}
