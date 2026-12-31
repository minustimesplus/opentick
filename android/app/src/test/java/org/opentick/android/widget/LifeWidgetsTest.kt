package org.opentick.android.widget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.opentick.android.data.ApiCountdown
import java.time.LocalDate

class LifeWidgetsTest {
    private val today = LocalDate.of(2026, 6, 15)

    @Test
    fun widgetCountdownsOrdersUpcomingSoonestFirstThenPast() {
        val items = widgetCountdowns(
            listOf(
                ApiCountdown(id = 1, title = "Past trip", date = "2026-06-10T00:00:00Z", type = "countdown", repeatYearly = false),
                ApiCountdown(id = 2, title = "Launch", date = "2026-06-25T00:00:00Z", type = "countdown", repeatYearly = false),
                ApiCountdown(id = 3, title = "Today Party", date = "2026-06-15T00:00:00Z", type = "countdown", repeatYearly = false),
                ApiCountdown(id = 4, title = "Birthday", date = "1995-06-18T00:00:00Z", type = "birthday", repeatYearly = true),
            ),
            today,
        )
        assertEquals(listOf(3L, 4L, 2L, 1L), items.map { it.id })
        assertEquals("Today", items[0].badgeText)
        assertTrue(items[0].isToday)
        assertEquals("3d", items[1].badgeText)
        assertEquals("🎂", items[1].icon)
        assertEquals("10d", items[2].badgeText)
        assertEquals("5d ago", items[3].badgeText)
        assertTrue(items[3].isPast)
        assertFalse(items[2].isPast)
    }

    @Test
    fun formatFocusWidgetTimeFormatsMinutesAndHours() {
        assertEquals("0m", formatFocusWidgetTime(0))
        assertEquals("25m", formatFocusWidgetTime(25))
        assertEquals("1h", formatFocusWidgetTime(60))
        assertEquals("2h 15m", formatFocusWidgetTime(135))
        assertEquals("0m", formatFocusWidgetTime(-5))
    }
}
