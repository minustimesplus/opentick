package org.opentick.android.ui.focus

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
import org.opentick.android.data.ApiException
import org.opentick.android.data.ApiFocusDay
import org.opentick.android.data.ApiFocusSession
import org.opentick.android.data.ApiFocusStats
import org.opentick.android.data.Prefs
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

enum class FocusMode(val key: String, val label: String) {
    POMO("pomo", "Pomo"),
    STOPWATCH("stopwatch", "Stopwatch");
}

enum class FocusPhase { IDLE, FOCUS, BREAK }

enum class BreakKind(val label: String) { SHORT("Short Break"), LONG("Long Break") }

/** A finished focus span ready to persist to `/api/v2/focus-sessions`. */
data class CompletedFocusSession(
    val mode: FocusMode,
    val taskServerId: Long,
    val startTimeMs: Long,
    val endTimeMs: Long,
    val durationSeconds: Long,
    val note: String,
)

/**
 * Complete state of the process-wide focus timer.
 * All time math is pure and takes [nowMs], making every transition unit-testable.
 */
data class FocusTimerState(
    val mode: FocusMode = FocusMode.POMO,
    val phase: FocusPhase = FocusPhase.IDLE,
    val breakKind: BreakKind = BreakKind.SHORT,
    val running: Boolean = false,
    /** Completed pomos in the current cycle toward long break (0 until reset). */
    val pomoCount: Int = 0,
    /** Local task id linked to the session (0 = none). */
    val taskLocalId: Long = 0,
    /** Server task id sent to /api/v2/focus-sessions (0 = none). */
    val taskServerId: Long = 0,
    val taskTitle: String = "",
    val note: String = "",
    /** Wall-clock timestamp when the current focus session began. */
    val startedAtMs: Long = 0L,
    /** Wall-clock timestamp when the current active running segment began (null when paused/idle). */
    val segmentStartMs: Long? = null,
    /** Focused/break ms accumulated before the current running segment. */
    val accumulatedMs: Long = 0L,
    /** Target duration in ms for countdown phases (Pomo focus or break); 0 for Stopwatch. */
    val targetDurationMs: Long = 25 * 60_000L,
) {
    /** Elapsed active (non-paused) milliseconds in the current phase. */
    fun elapsedMs(nowMs: Long): Long {
        val seg = if (running && segmentStartMs != null) (nowMs - segmentStartMs).coerceAtLeast(0L) else 0L
        return accumulatedMs + seg
    }

    /** Remaining milliseconds for countdown phases; null for Stopwatch focus. */
    fun remainingMs(nowMs: Long, defaultPomoMs: Long): Long? = when {
        phase == FocusPhase.IDLE && mode == FocusMode.POMO -> defaultPomoMs
        phase == FocusPhase.IDLE && mode == FocusMode.STOPWATCH -> null
        phase == FocusPhase.FOCUS && mode == FocusMode.STOPWATCH -> null
        else -> (targetDurationMs - elapsedMs(nowMs)).coerceAtLeast(0L)
    }

    /** Progress fraction in 0f..1f for the ring. */
    fun progress(nowMs: Long, defaultPomoMs: Long): Float = when {
        phase == FocusPhase.IDLE -> if (mode == FocusMode.POMO) 1f else 0f
        phase == FocusPhase.FOCUS && mode == FocusMode.STOPWATCH -> {
            // Smooth 60-second sweep per minute on stopwatch
            ((elapsedMs(nowMs) % 60_000L) / 60_000f).coerceIn(0f, 1f)
        }
        else -> {
            val rem = remainingMs(nowMs, defaultPomoMs) ?: 0L
            (rem.toFloat() / targetDurationMs.coerceAtLeast(1L).toFloat()).coerceIn(0f, 1f)
        }
    }

    /** Wall-clock time when a running countdown will hit 0, or null if paused/stopwatch/idle. */
    fun countdownEndAtMs(nowMs: Long, defaultPomoMs: Long): Long? {
        if (!running || phase == FocusPhase.IDLE) return null
        val rem = remainingMs(nowMs, defaultPomoMs) ?: return null
        return nowMs + rem
    }

    fun canAdjust(deltaMinutes: Int, nowMs: Long, defaultPomoMs: Long): Boolean {
        if (mode == FocusMode.STOPWATCH && phase != FocusPhase.BREAK) return false
        val base = if (phase == FocusPhase.IDLE) defaultPomoMs else targetDurationMs
        val next = base + deltaMinutes * 60_000L
        val minAllowed = if (phase == FocusPhase.IDLE) 60_000L else maxOf(60_000L, elapsedMs(nowMs) + 60_000L)
        return next in minAllowed..(180 * 60_000L)
    }

    fun startFocus(nowMs: Long, pomoDurationMs: Long): FocusTimerState = copy(
        phase = FocusPhase.FOCUS,
        running = true,
        startedAtMs = nowMs,
        segmentStartMs = nowMs,
        accumulatedMs = 0L,
        targetDurationMs = if (mode == FocusMode.POMO) pomoDurationMs else 0L,
    )

    fun pause(nowMs: Long): FocusTimerState = if (!running) this else copy(
        running = false,
        accumulatedMs = elapsedMs(nowMs),
        segmentStartMs = null,
    )

    fun resume(nowMs: Long): FocusTimerState = if (running || phase == FocusPhase.IDLE) this else copy(
        running = true,
        segmentStartMs = nowMs,
    )

    fun adjust(deltaMinutes: Int, nowMs: Long, defaultPomoMs: Long): FocusTimerState {
        if (!canAdjust(deltaMinutes, nowMs, defaultPomoMs)) return this
        val next = ((if (phase == FocusPhase.IDLE) defaultPomoMs else targetDurationMs) + deltaMinutes * 60_000L)
            .coerceIn(60_000L, 180 * 60_000L)
        return copy(targetDurationMs = next)
    }

    /**
     * Ends the current focus session. Returns the next timer state AND a
     * [CompletedFocusSession] if at least [minRecordSeconds] of focused time elapsed.
     */
    fun endFocus(
        nowMs: Long,
        shortBreakMs: Long,
        longBreakMs: Long,
        longBreakEvery: Int,
        enterBreak: Boolean,
        minRecordSeconds: Long = 60L,
    ): Pair<FocusTimerState, CompletedFocusSession?> {
        val elapsed = elapsedMs(nowMs)
        val spanSec = ((nowMs - startedAtMs).coerceAtLeast(0L)) / 1000L
        val durSec = (elapsed / 1000L).coerceAtMost(spanSec.coerceAtLeast(0L))
        val completed = if (phase == FocusPhase.FOCUS && startedAtMs > 0L && durSec >= minRecordSeconds) {
            CompletedFocusSession(
                mode = mode,
                taskServerId = taskServerId,
                startTimeMs = startedAtMs,
                endTimeMs = maxOf(nowMs, startedAtMs + durSec * 1000L),
                durationSeconds = durSec,
                note = note.trim(),
            )
        } else {
            null
        }

        val cycle = longBreakEvery.coerceIn(1, 12)
        val nextPomoCount = if (mode == FocusMode.POMO && completed != null) {
            if (pomoCount + 1 >= cycle) 0 else pomoCount + 1
        } else {
            pomoCount
        }
        val isLongBreak = mode == FocusMode.POMO && completed != null && (pomoCount + 1) >= cycle
        val nextState = if (enterBreak && mode == FocusMode.POMO) {
            val bk = if (isLongBreak) BreakKind.LONG else BreakKind.SHORT
            copy(
                phase = FocusPhase.BREAK,
                breakKind = bk,
                running = false,
                pomoCount = nextPomoCount,
                note = "",
                startedAtMs = 0L,
                segmentStartMs = null,
                accumulatedMs = 0L,
                targetDurationMs = if (bk == BreakKind.LONG) longBreakMs else shortBreakMs,
            )
        } else {
            copy(
                phase = FocusPhase.IDLE,
                running = false,
                pomoCount = nextPomoCount,
                note = "",
                startedAtMs = 0L,
                segmentStartMs = null,
                accumulatedMs = 0L,
            )
        }
        return nextState to completed
    }

    fun finishBreak(): FocusTimerState = copy(
        phase = FocusPhase.IDLE,
        running = false,
        startedAtMs = 0L,
        segmentStartMs = null,
        accumulatedMs = 0L,
    )
}

/** Lives for the whole process, so switching tabs doesn't stop the timer. */
object FocusTimer {
    val state = MutableStateFlow(FocusTimerState())
}

fun formatFocusClock(ms: Long, roundUp: Boolean): String {
    val totalSec = if (roundUp) ((ms.coerceAtLeast(0L) + 999L) / 1000L) else (ms.coerceAtLeast(0L) / 1000L)
    val h = totalSec / 3600
    val m = (totalSec % 3600) / 60
    val s = totalSec % 60
    return if (h > 0) "%d:%02d:%02d".format(Locale.US, h, m, s) else "%02d:%02d".format(Locale.US, m, s)
}

fun formatFocusMinutes(minutes: Long): String {
    val m = minutes.coerceAtLeast(0L)
    val h = m / 60
    val rem = m % 60
    return when {
        h > 0 && rem > 0 -> "${h}h ${rem}m"
        h > 0 -> "${h}h"
        else -> "${rem}m"
    }
}

class FocusStore(
    private val api: Api,
    private val prefs: Prefs,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    private val _sessions = MutableStateFlow<List<ApiFocusSession>>(emptyList())
    val sessions: StateFlow<List<ApiFocusSession>> = _sessions

    private val _stats = MutableStateFlow<ApiFocusStats?>(null)
    val stats: StateFlow<ApiFocusStats?> = _stats

    private val _historyDays = MutableStateFlow(7)
    val historyDays: StateFlow<Int> = _historyDays

    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error

    private var localIdSeq = -1L

    fun load(days: Int = _historyDays.value) {
        _historyDays.value = days
        if (prefs.mode.value != AccountMode.SERVER) {
            _stats.value = computeLocalStats(_sessions.value, days)
            _error.value = null
            _loading.value = false
            return
        }
        scope.launch {
            _loading.value = true
            _error.value = null
            try {
                val tz = ZoneId.systemDefault().id
                val (st, list) = withContext(io) {
                    api.focusStats(days = days, timezone = tz) to api.focusSessions(maxPages = 3)
                }
                _stats.value = st
                _sessions.value = list
            } catch (e: Exception) {
                _error.value = if (e is IOException && e !is ApiException) {
                    "Connect to the internet to sync focus records."
                } else {
                    e.message ?: "Couldn't load focus records."
                }
            } finally {
                _loading.value = false
            }
        }
    }

    fun recordSession(session: CompletedFocusSession, onDone: (Boolean) -> Unit = {}) {
        val startIso = Instant.ofEpochMilli(session.startTimeMs).toString()
        val endIso = Instant.ofEpochMilli(session.endTimeMs).toString()
        if (prefs.mode.value != AccountMode.SERVER) {
            val local = ApiFocusSession(
                id = localIdSeq--,
                taskId = session.taskServerId,
                type = session.mode.key,
                startTime = startIso,
                endTime = endIso,
                duration = session.durationSeconds,
                note = session.note,
            )
            _sessions.value = listOf(local) + _sessions.value
            _stats.value = computeLocalStats(_sessions.value, _historyDays.value)
            onDone(true)
            return
        }
        val body = buildJsonObject {
            put("type", session.mode.key)
            if (session.taskServerId > 0) put("task_id", session.taskServerId)
            put("start_time", startIso)
            put("end_time", endIso)
            put("duration", session.durationSeconds)
            if (session.note.isNotBlank()) put("note", session.note)
        }
        scope.launch {
            try {
                val created = withContext(io) { api.createFocusSession(body) }
                _sessions.value = listOf(created) + _sessions.value
                _error.value = null
                load(_historyDays.value)
                onDone(true)
            } catch (e: Exception) {
                _error.value = if (e is IOException && e !is ApiException) {
                    "Couldn't save focus session while offline."
                } else {
                    e.message ?: "Couldn't save focus session."
                }
                onDone(false)
            }
        }
    }

    fun updateNote(id: Long, note: String, onDone: (Boolean) -> Unit = {}) {
        if (prefs.mode.value != AccountMode.SERVER) {
            _sessions.value = _sessions.value.map { if (it.id == id) it.copy(note = note) else it }
            onDone(true)
            return
        }
        scope.launch {
            try {
                val updated = withContext(io) {
                    api.updateFocusSession(id, buildJsonObject { put("note", note) })
                }
                _sessions.value = _sessions.value.map { if (it.id == id) updated else it }
                onDone(true)
            } catch (e: Exception) {
                _error.value = e.message ?: "Couldn't update note."
                onDone(false)
            }
        }
    }

    fun deleteSession(id: Long, onDone: (Boolean) -> Unit = {}) {
        if (prefs.mode.value != AccountMode.SERVER) {
            _sessions.value = _sessions.value.filterNot { it.id == id }
            _stats.value = computeLocalStats(_sessions.value, _historyDays.value)
            onDone(true)
            return
        }
        scope.launch {
            try {
                withContext(io) { api.deleteFocusSession(id) }
                _sessions.value = _sessions.value.filterNot { it.id == id }
                load(_historyDays.value)
                onDone(true)
            } catch (e: Exception) {
                _error.value = e.message ?: "Couldn't delete record."
                onDone(false)
            }
        }
    }

    fun clear() {
        _sessions.value = emptyList()
        _stats.value = null
        _error.value = null
    }

    private fun computeLocalStats(list: List<ApiFocusSession>, days: Int): ApiFocusStats {
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val first = today.minusDays((days - 1).toLong())
        val pomosByDay = HashMap<String, Long>()
        val secsByDay = HashMap<String, Long>()
        var totalPomos = 0L
        var totalSecs = 0L
        for (s in list) {
            if (s.type == FocusMode.POMO.key) totalPomos++
            totalSecs += s.duration
            val d = runCatching { Instant.parse(s.startTime).atZone(zone).toLocalDate() }.getOrNull() ?: continue
            if (!d.isBefore(first) && !d.isAfter(today)) {
                val key = d.toString()
                if (s.type == FocusMode.POMO.key) pomosByDay[key] = (pomosByDay[key] ?: 0L) + 1L
                secsByDay[key] = (secsByDay[key] ?: 0L) + s.duration
            }
        }
        val history = (0 until days).map { i ->
            val key = first.plusDays(i.toLong()).toString()
            ApiFocusDay(date = key, pomos = pomosByDay[key] ?: 0L, focusMinutes = (secsByDay[key] ?: 0L) / 60L)
        }
        val todayRow = history.lastOrNull()
        return ApiFocusStats(
            todayPomos = todayRow?.pomos ?: 0L,
            todayFocusMinutes = todayRow?.focusMinutes ?: 0L,
            totalPomos = totalPomos,
            totalFocusMinutes = totalSecs / 60L,
            history = history,
        )
    }
}
