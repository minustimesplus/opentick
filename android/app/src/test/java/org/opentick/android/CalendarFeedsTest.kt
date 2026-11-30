package org.opentick.android

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.opentick.android.data.AccountMode
import org.opentick.android.data.ApiCalendarEvent
import org.opentick.android.data.ApiCalendarEvents
import org.opentick.android.data.ApiCalendarSubscription
import org.opentick.android.data.ApiException
import org.opentick.android.data.Prefs
import org.opentick.android.ui.calendar.CalendarFeeds
import org.opentick.android.ui.calendar.FeedProblem
import org.opentick.android.ui.calendar.FeedSource
import org.opentick.android.ui.calendar.describe
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneOffset
import java.util.Locale

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class CalendarFeedsTest {
    private val sub = ApiCalendarSubscription(id = 1, title = "Work", url = "https://example.com/work.ics")
    private val month = YearMonth.of(2026, 12)

    /** A server whose answers the test scripts; each call takes the next one, the last one repeats. */
    private class FakeSource : FeedSource {
        var subs: () -> List<ApiCalendarSubscription> = { emptyList() }
        val answers = ArrayDeque<() -> ApiCalendarEvents>()
        var calls = 0
        override fun subscriptions() = subs()
        override fun events(id: Long, from: Instant, to: Instant, timezone: String): ApiCalendarEvents {
            calls++
            val next = if (answers.size > 1) answers.removeFirst() else answers.first()
            return next()
        }
    }

    private fun events(title: String, stale: Boolean = false) = ApiCalendarEvents(
        events = listOf(ApiCalendarEvent(id = "e1", title = title, start = "2026-12-03T09:00:00Z", end = "2026-12-03T10:00:00Z")),
        stale = stale, staleReason = if (stale) "timed out" else "", fetchedAt = "2026-12-02T08:00:00Z",
    )

    private lateinit var prefs: Prefs
    private val dispatcher = StandardTestDispatcher()
    private val test = TestScope(dispatcher)
    private val source = FakeSource()
    private lateinit var feeds: CalendarFeeds

    @Before
    fun setUp() {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        ctx.getSharedPreferences("opentick", 0).edit().clear().commit()
        prefs = Prefs(ctx)
        prefs.serverUrl = "https://tasks.example.com"
        prefs.setMode(AccountMode.SERVER)
        source.subs = { listOf(sub) }
        feeds = CalendarFeeds(source, prefs, test, dispatcher) { test.testScheduler.currentTime }
    }

    private fun titles() = feeds.events.value.map { it.title }

    @Test
    fun retriesAFailedCalendarAndClearsTheProblem() = with(test) {
        source.answers += { throw ApiException(502, "Could not load the calendar: the calendar server responded with 503") }
        source.answers += { events("Standup") }
        feeds.show(setOf(month))
        runCurrent()
        assertEquals(FeedProblem.Failed("the calendar server responded with 503"), feeds.problems.value[1])
        assertEquals(1, source.calls)

        advanceTimeBy(CalendarFeeds.RETRY_DELAYS_MS[0] + 1)
        assertTrue(feeds.problems.value.isEmpty())
        assertEquals(listOf("Standup"), titles())
        assertEquals(2, source.calls)

        // Nothing left to retry.
        advanceTimeBy(10 * 60_000)
        assertEquals(2, source.calls)
    }

    @Test
    fun waitsLongerBetweenEachRetry() = with(test) {
        source.answers += { throw ApiException(502, "down") }
        feeds.show(setOf(month))
        runCurrent()
        for ((i, delay) in CalendarFeeds.RETRY_DELAYS_MS.withIndex()) {
            advanceTimeBy(delay - 1)
            assertEquals(i + 1, source.calls)
            advanceTimeBy(1)
            runCurrent()
            assertEquals(i + 2, source.calls)
        }
        // The last gap repeats.
        advanceTimeBy(CalendarFeeds.RETRY_DELAYS_MS.last())
        runCurrent()
        assertEquals(CalendarFeeds.RETRY_DELAYS_MS.size + 2, source.calls)
        // Back to the shortest gap after a fresh start.
        feeds.retryNow()
        runCurrent()
        val calls = source.calls
        advanceTimeBy(CalendarFeeds.RETRY_DELAYS_MS[0] + 1)
        assertEquals(calls + 1, source.calls)
    }

    @Test
    fun showsTheServersLastGoodCopyAndAsksAgain() = with(test) {
        source.answers += { events("Old standup", stale = true) }
        source.answers += { events("Standup") }
        feeds.show(setOf(month))
        runCurrent()
        assertEquals(listOf("Old standup"), titles())
        val problem = feeds.problems.value[1] as FeedProblem.Stale
        assertEquals("timed out", problem.reason)
        assertEquals(Instant.parse("2026-12-02T08:00:00Z"), problem.fetchedAt)

        // The server keeps refreshing it: no quick retries, a check a minute later.
        advanceTimeBy(CalendarFeeds.RETRY_DELAYS_MS[1] + 1)
        assertEquals(1, source.calls)
        advanceTimeBy(CalendarFeeds.STALE_TTL_MS)
        assertEquals(2, source.calls)
        assertTrue(feeds.problems.value.isEmpty())
        assertEquals(listOf("Standup"), titles())
    }

    @Test
    fun offlineKeepsTheEventsAndReloadsWhenBack() = with(test) {
        source.answers += { events("Standup") }
        feeds.show(setOf(month))
        runCurrent()
        assertEquals(listOf("Standup"), titles())

        // The cached copy expires while the phone is offline.
        advanceTimeBy(CalendarFeeds.TTL_MS + 1)
        source.answers.clear()
        source.answers += { throw IOException("no network") }
        source.subs = { throw IOException("no network") }
        feeds.show(setOf(month))
        runCurrent()
        assertEquals(FeedProblem.Offline(cached = true), feeds.listProblem.value)
        assertEquals(listOf("Standup"), titles())

        // Connection back.
        source.subs = { listOf(sub) }
        source.answers.clear()
        source.answers += { events("Moved standup") }
        feeds.retryNow()
        runCurrent()
        assertNull(feeds.listProblem.value)
        assertTrue(feeds.problems.value.isEmpty())
        assertEquals(listOf("Moved standup"), titles())
    }

    @Test
    fun describesProblems() {
        val stale = FeedProblem.Stale("timed out", Instant.parse("2026-12-02T08:00:00Z"))
        val text = stale.describe(ZoneOffset.UTC, Locale.US)
        assertTrue(text, text.startsWith("Couldn't refresh this calendar (timed out). Showing the copy from 12/2/26"))
        assertTrue(text.endsWith("the server keeps trying."))
        assertEquals("You're offline. Showing the events loaded last time.", FeedProblem.Offline(true).describe())
        assertEquals("Couldn't load this calendar: 404. Trying again automatically.", FeedProblem.Failed("404").describe())
    }
}
