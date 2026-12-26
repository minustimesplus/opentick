package org.opentick.android

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.opentick.android.data.AccountMode
import org.opentick.android.data.ApiException
import org.opentick.android.data.FocusSession
import org.opentick.android.data.FocusStats
import org.opentick.android.data.Prefs
import org.opentick.android.reminders.AMBIENT_SOUNDS
import org.opentick.android.reminders.ambientLoop
import org.opentick.android.ui.focus.EarlyEnd
import org.opentick.android.ui.focus.FocusServer
import org.opentick.android.ui.focus.FocusSignals
import org.opentick.android.ui.focus.FocusState
import org.opentick.android.ui.focus.FocusStore
import org.opentick.android.ui.focus.focusClock
import org.opentick.android.ui.focus.focusMinutes
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant
import kotlin.math.abs

/** The cases of web/src/stores/focus.test.ts, and what only the phone has. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class FocusStoreTest {
    private val ctx = ApplicationProvider.getApplicationContext<Application>()
    private val min = 60_000L
    private val t0 = Instant.parse("2026-10-22T09:00:00Z").toEpochMilli()
    private var now = t0
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private lateinit var prefs: Prefs
    private lateinit var focus: FocusStore

    private val posted = mutableListOf<FocusSession>()
    private val amended = mutableListOf<Triple<Long, String, Long>>()
    private var refuse: (FocusSession) -> Int = { 0 }
    private val server = object : FocusServer {
        override fun create(s: FocusSession): FocusSession {
            posted += s
            refuse(s).let { if (it != 0) throw ApiException(it, "refused") }
            return s.copy(id = posted.size.toLong())
        }
        override fun amend(id: Long, end: String, duration: Long): FocusSession {
            amended += Triple(id, end, duration)
            return FocusSession(id, endTime = end, duration = duration)
        }
        override fun note(id: Long, note: String) = FocusSession(id, note = note)
        override fun delete(id: Long) {}
        override fun sessions(from: Long) = emptyList<FocusSession>()
        override fun stats() = FocusStats(totalPomos = 10, totalFocusMinutes = 250)
    }
    private var endsAt: Long? = null
    private val told = mutableListOf<String>()
    private val signals = object : FocusSignals {
        override fun changed(state: FocusState, endsAt: Long?) { this@FocusStoreTest.endsAt = endsAt }
        override fun phaseEnded(title: String, body: String) { told += title }
    }

    private fun open() = FocusStore(prefs, server, { it }, signals, scope, Dispatchers.Unconfined) { now }

    private fun pass(ms: Long) {
        now += ms
        focus.tick()
    }

    private val state get() = focus.state.value
    private val display get() = focusClock((focus.remaining() ?: focus.elapsed()) / 1000)

    @Before
    fun setUp() {
        ctx.getSharedPreferences("opentick", 0).edit().clear().commit()
        prefs = Prefs(ctx)
        prefs.setMode(AccountMode.SERVER)
        focus = open()
    }

    @After
    fun tearDown() = scope.cancel()

    private fun change(edit: (Prefs.FocusSettings) -> Prefs.FocusSettings) = prefs.setFocusSettings(edit(prefs.focusSettings.value))

    @Test
    fun formats() {
        assertEquals(listOf("00:00", "25:00", "01:05", "1:01:01"), listOf(0L, 1500L, 65L, 3661L).map(::focusClock))
        assertEquals(listOf("25m", "2h", "1h 25m"), listOf(25, 120, 85).map(::focusMinutes))
    }

    @Test
    fun recordsAPomoAndStartsTheBreak() {
        focus.setTask(7)
        focus.start()
        assertEquals(t0 + 25 * min, endsAt)
        pass(10 * min)
        assertEquals("15:00", display)
        pass(15 * min)
        assertEquals(listOf(FocusSession(0, 7, "pomo", "2026-10-22T09:00:00Z", "2026-10-22T09:25:00Z", 1500)), posted)
        assertEquals("break", state.phase)
        assertTrue(state.running && !state.longBreak)
        assertEquals(1, state.pomoCount)
        assertEquals("pomoDone", state.prompt)
        assertEquals(listOf("Pomo complete"), told)
        assertTrue(state.pending.isEmpty())
    }

    @Test
    fun pausedTimeDoesNotCount() {
        focus.start()
        pass(5 * min)
        focus.pause()
        assertNull(endsAt)
        pass(10 * min)
        assertEquals("20:00", display)
        focus.resume()
        pass(20 * min)
        assertEquals("2026-10-22T09:35:00Z" to 1500L, posted[0].endTime to posted[0].duration)
    }

    @Test
    fun everyFourthBreakIsLong() {
        repeat(4) { i ->
            focus.start()
            pass(25 * min)
            assertEquals(i == 3, state.longBreak)
            if (i < 3) focus.stop()
        }
        assertEquals(0, state.pomoCount)
        pass(15 * min)
        assertTrue(state.idle)
        assertEquals("breakDone", state.prompt)
        assertEquals(4, posted.size)
    }

    @Test
    fun catchesUpAfterTheAppWasClosed() {
        focus.start()
        now += 120 * min
        focus = open()
        assertEquals("2026-10-22T09:25:00Z", posted[0].endTime)
        assertTrue("The break ended at 09:30 too", state.idle)
    }

    @Test
    fun restoresARunningTimer() {
        focus.start()
        now += 5 * min
        focus = open()
        assertEquals("focus" to "20:00", state.phase to display)
    }

    @Test
    fun nextPomoCanStartByItself() {
        change { it.copy(autoStartPomo = true) }
        focus.start()
        pass(25 * min)
        pass(6 * min)
        assertEquals("focus" to "24:00", state.phase to display)
    }

    @Test
    fun stopwatch() {
        focus.setMode("stopwatch")
        focus.start()
        assertNull(endsAt)
        assertFalse(focus.canAdjust(5))
        assertNull(focus.earlyEnd())
        focus.setMode("pomo")
        assertEquals("Can't switch while it runs", "stopwatch", state.mode)
        pass(42 * min)
        assertEquals("42:00", display)
        focus.stop()
        assertEquals(listOf("stopwatch" to 42 * 60L), posted.map { it.type to it.duration })

        focus.start()
        pass(30_000)
        focus.stop()
        assertEquals("Too short to keep", 1, posted.size)
    }

    @Test
    fun recordsOutliveTheirTaskAndTheConnection() {
        refuse = { if (it.taskId != 0L) 404 else 0 }
        focus.setTask(99)
        focus.setMode("stopwatch")
        focus.start()
        pass(5 * min)
        focus.stop()
        assertEquals(listOf(99L, 0L), posted.map { it.taskId })
        assertTrue(state.pending.isEmpty())

        refuse = { 500 }
        focus.start()
        pass(5 * min)
        focus.stop()
        assertEquals(1, state.pending.size)
        assertEquals("It counts already", 255, focus.stats.value.totalFocusMinutes)
        refuse = { 0 }
        focus.load()
        assertTrue(state.pending.isEmpty())
    }

    @Test
    fun withoutAnAccountRecordsStayHere() {
        prefs.setMode(AccountMode.LOCAL)
        focus.start()
        pass(25 * min)
        assertTrue(posted.isEmpty())
        assertEquals(1 to 25, focus.stats.value.todayPomos to focus.stats.value.todayFocusMinutes)
    }

    @Test
    fun adjusts() {
        focus.adjust(10)
        assertEquals("Also the next pomo", 35 * min, focus.length())
        focus.start()
        focus.adjust(-5)
        focus.adjust(-5)
        focus.adjust(-5)
        assertEquals("20:00", display)
        pass(18 * min)
        focus.adjust(-5)
        assertEquals("Never below what ran plus a minute", 19 * min, focus.length())
        assertFalse(focus.canAdjust(-5))
        pass(min)
        assertEquals(19 * 60L, posted[0].duration)
        assertEquals("The break isn't affected", "05:00", display)
    }

    @Test
    fun endingEarly() {
        focus.start()
        pass(4 * min)
        assertEquals(EarlyEnd.ABANDON, focus.earlyEnd())
        focus.endEarly(save = true)
        assertTrue(posted.isEmpty() && state.idle)

        focus.setTask(7)
        focus.start()
        pass(12 * min)
        assertEquals(EarlyEnd.SAVE_OR_ABANDON, focus.earlyEnd())
        focus.endEarly(save = true)
        assertEquals(listOf(Triple("stopwatch", 7L, 720L)), posted.map { Triple(it.type, it.taskId, it.duration) })
        assertTrue(state.idle && state.pomoCount == 0)

        focus.start()
        pass(22 * min)
        assertEquals(EarlyEnd.COMPLETE, focus.earlyEnd())
        focus.endEarly(complete = true)
        assertEquals("pomo" to 22 * 60L, posted.last().type to posted.last().duration)
        assertEquals("break" to null, state.phase to state.prompt)
    }

    @Test
    fun notesGoWithTheRecord() {
        focus.start()
        focus.setNote("  drafted the intro ")
        pass(25 * min)
        assertEquals("drafted the intro" to "", posted[0].note to state.note)
    }

    @Test
    fun amendsThePomoThatJustEnded() = runBlocking {
        change { it.copy(autoStartBreak = false) }
        focus.start()
        pass(25 * min)
        now += 7 * min
        assertTrue(focus.addExtraTime())
        assertEquals(listOf(Triple(1L, "2026-10-22T09:32:00Z", 32 * 60L)), amended)
        assertEquals(32 * 60L, state.last?.duration)
        assertFalse("Only once", focus.addExtraTime())
        focus.resume()
        assertNull(state.prompt)

        refuse = { 500 }
        focus.stop()
        val began = now
        focus.start()
        pass(25 * min)
        assertTrue(focus.editLastDuration(20))
        assertEquals(20 * 60L to began + 20 * min, state.pending[0].duration to state.pending[0].end)
    }

    @Test
    fun startsFromATask() {
        assertTrue(focus.startForTask(7, "stopwatch"))
        assertEquals(Triple("focus", "stopwatch", 7L), Triple(state.phase, state.mode, state.taskId))
        assertTrue(focus.startForTask(7, "pomo"))
        assertFalse("Asks first", focus.startForTask(8, "pomo"))
        assertEquals(7L, state.taskId)
    }

    @Test
    fun soundsLoopWithoutAJump() {
        for ((sound, _) in AMBIENT_SOUNDS.drop(1)) {
            val loop = ambientLoop(sound, 22_050)
            val loudest = loop.maxOf { abs(it.toInt()) }
            assertTrue("$sound is $loudest loud", loudest in 3000..Short.MAX_VALUE.toInt())
            if (sound == "brown" || sound == "ocean") {
                val step = loop.toList().zipWithNext { a, b -> abs(a - b) }.max()
                assertTrue("$sound jumps", abs(loop.first() - loop.last()) <= step * 3)
            }
        }
    }
}
