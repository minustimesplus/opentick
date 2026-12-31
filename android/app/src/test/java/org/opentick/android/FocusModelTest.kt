package org.opentick.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.opentick.android.ui.focus.BreakKind
import org.opentick.android.ui.focus.FocusMode
import org.opentick.android.ui.focus.FocusPhase
import org.opentick.android.ui.focus.FocusSound
import org.opentick.android.ui.focus.FocusTimerState
import org.opentick.android.ui.focus.formatFocusClock
import org.opentick.android.ui.focus.formatFocusMinutes

class FocusModelTest {

    private val pomo25 = 25 * 60_000L
    private val short5 = 5 * 60_000L
    private val long15 = 15 * 60_000L

    @Test
    fun pomoPauseResumeExcludesPausedTimeFromDuration() {
        val t0 = 1_000_000L
        var s = FocusTimerState(mode = FocusMode.POMO, taskServerId = 42L, note = "Write tests")
            .startFocus(t0, pomo25)

        // Focus 10 min, pause 5 min, focus 15 min -> total focused = 25 min, span = 30 min.
        val tPause = t0 + 10 * 60_000L
        s = s.pause(tPause)
        assertFalse(s.running)
        assertEquals(10 * 60_000L, s.elapsedMs(tPause + 5 * 60_000L))

        val tResume = tPause + 5 * 60_000L
        s = s.resume(tResume)
        assertTrue(s.running)

        val tEnd = tResume + 15 * 60_000L
        assertEquals(0L, s.remainingMs(tEnd, pomo25))

        val (next, completed) = s.endFocus(
            nowMs = tEnd,
            shortBreakMs = short5,
            longBreakMs = long15,
            longBreakEvery = 4,
            enterBreak = true,
        )
        assertNotNull(completed)
        assertEquals(FocusMode.POMO, completed!!.mode)
        assertEquals(42L, completed.taskServerId)
        assertEquals(25 * 60L, completed.durationSeconds)
        assertEquals("Write tests", completed.note)
        assertEquals(FocusPhase.BREAK, next.phase)
        assertEquals(BreakKind.SHORT, next.breakKind)
        assertEquals(1, next.pomoCount)
        assertEquals(short5, next.targetDurationMs)
    }

    @Test
    fun longBreakTriggersAtCycleBoundary() {
        val t0 = 2_000_000L
        val s = FocusTimerState(mode = FocusMode.POMO, pomoCount = 3).startFocus(t0, pomo25)
        val (next, completed) = s.endFocus(
            nowMs = t0 + pomo25,
            shortBreakMs = short5,
            longBreakMs = long15,
            longBreakEvery = 4,
            enterBreak = true,
        )
        assertNotNull(completed)
        assertEquals(FocusPhase.BREAK, next.phase)
        assertEquals(BreakKind.LONG, next.breakKind)
        assertEquals(0, next.pomoCount)
        assertEquals(long15, next.targetDurationMs)
    }

    @Test
    fun stopwatchCountsUpAndDiscardsUnder60Seconds() {
        val t0 = 3_000_000L
        val sw = FocusTimerState(mode = FocusMode.STOPWATCH).startFocus(t0, pomo25)
        assertNull(sw.remainingMs(t0 + 10_000L, pomo25))
        assertEquals(10_000L, sw.elapsedMs(t0 + 10_000L))

        val (afterShort, shortSession) = sw.endFocus(
            nowMs = t0 + 30_000L,
            shortBreakMs = short5,
            longBreakMs = long15,
            longBreakEvery = 4,
            enterBreak = false,
        )
        assertNull(shortSession)
        assertEquals(FocusPhase.IDLE, afterShort.phase)

        val (afterLong, longSession) = sw.endFocus(
            nowMs = t0 + 125_000L,
            shortBreakMs = short5,
            longBreakMs = long15,
            longBreakEvery = 4,
            enterBreak = false,
        )
        assertNotNull(longSession)
        assertEquals(FocusMode.STOPWATCH, longSession!!.mode)
        assertEquals(125L, longSession.durationSeconds)
        assertEquals(FocusPhase.IDLE, afterLong.phase)
    }

    @Test
    fun adjustRespectsBoundsAndClockFormatting() {
        val t0 = 4_000_000L
        var s = FocusTimerState(mode = FocusMode.POMO)
        assertTrue(s.canAdjust(5, t0, pomo25))
        s = s.adjust(5, t0, pomo25)
        assertEquals(30 * 60_000L, s.targetDurationMs)

        assertEquals("25:00", formatFocusClock(25 * 60_000L, roundUp = true))
        assertEquals("1:05:00", formatFocusClock(65 * 60_000L, roundUp = false))
        assertEquals("1h 20m", formatFocusMinutes(80))
        assertEquals("2h", formatFocusMinutes(120))
        assertEquals("45m", formatFocusMinutes(45))
        assertEquals(FocusSound.RAIN, FocusSound.of("rain"))
        assertEquals(FocusSound.NONE, FocusSound.of("unknown"))
    }
}
