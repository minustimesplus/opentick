package org.opentick.android.ui.focus

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import kotlin.concurrent.thread
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.opentick.android.data.AccountMode
import org.opentick.android.data.Api
import org.opentick.android.data.ApiException
import org.opentick.android.data.FocusDay
import org.opentick.android.data.FocusSession
import org.opentick.android.data.FocusStats
import org.opentick.android.data.Prefs
import org.opentick.android.data.createFocusSession
import org.opentick.android.data.deleteFocusSession
import org.opentick.android.data.filter
import org.opentick.android.data.focusSessions
import org.opentick.android.data.focusStats
import org.opentick.android.data.setFocusNote
import org.opentick.android.data.setFocusSpan
import org.opentick.android.ui.habits.HabitsStore.Companion.errorText
import org.opentick.android.util.atTimeMillis
import org.opentick.android.util.toLocalDate
import org.opentick.android.util.today
import org.opentick.android.util.zone

private const val MINUTE = 60_000L
/** A pomo ended early is only worth a record after this long (TickTick's limit). */
private const val MIN_EARLY_POMO = 5 * MINUTE
private const val MIN_ADJUSTED = 5 * MINUTE
private const val MAX_ADJUSTED = 180 * MINUTE

/** What ending a pomo before its time offers. */
enum class EarlyEnd { COMPLETE, SAVE_OR_ABANDON, ABANDON }

/** A finished session that isn't on the server yet. [taskId] is the local one. */
@Serializable
data class FocusRecord(val taskId: Long, val type: String, val start: Long, val end: Long, val duration: Long, val note: String = "")

/** The record of the pomo that just finished, so the pop-up can amend it. [id] is 0 while it is queued. */
@Serializable
data class LastRecord(val id: Long, val start: Long, val end: Long, val duration: Long)

/** The timer. Times are epoch milliseconds; durations of records are seconds, as on the server. */
@Serializable
data class FocusState(
    /** "pomo" or "stopwatch" */
    val mode: String = "pomo",
    /** "idle", "focus" or "break" */
    val phase: String = "idle",
    val longBreak: Boolean = false,
    val running: Boolean = false,
    val startedAt: Long = 0,
    /** Start of the running stretch; null while paused. */
    val segmentStart: Long? = null,
    /** Time spent in this phase before the running stretch. */
    val accumulated: Long = 0,
    val taskId: Long = 0,
    /** Pomos finished since the last long break. */
    val pomoCount: Int = 0,
    /** What -/+ added to this countdown. */
    val adjustMs: Long = 0,
    val note: String = "",
    /** The phase that just ended on its own, for the pop-up: "pomoDone" or "breakDone". */
    val prompt: String? = null,
    val last: LastRecord? = null,
    val pending: List<FocusRecord> = emptyList(),
) {
    val idle get() = phase == "idle"
    fun elapsed(now: Long) = accumulated + if (running && segmentStart != null) (now - segmentStart).coerceAtLeast(0) else 0
}

/** What the phone does when the timer changes: alarms, notifications and sound. */
interface FocusSignals {
    /** [endsAt] is when the running countdown ends, if one runs. */
    fun changed(state: FocusState, endsAt: Long?)
    fun phaseEnded(title: String, body: String)
}

/** The requests the timer makes; replaced in tests. */
interface FocusServer {
    fun create(s: FocusSession): FocusSession
    fun amend(id: Long, end: String, duration: Long): FocusSession
    fun note(id: Long, note: String): FocusSession
    fun delete(id: Long)
    fun sessions(from: Long): List<FocusSession>
    fun stats(): FocusStats
}

private fun Api.asFocusServer() = object : FocusServer {
    override fun create(s: FocusSession) = createFocusSession(s)
    override fun amend(id: Long, end: String, duration: Long) = setFocusSpan(id, end, duration)
    override fun note(id: Long, note: String) = setFocusNote(id, note)
    override fun delete(id: Long) = deleteFocusSession(id)
    override fun sessions(from: Long) = focusSessions(from)
    override fun stats() = focusStats(YEAR_DAYS, zone.id)
}

const val YEAR_DAYS = 366

/**
 * The Pomodoro timer and stopwatch with TickTick's rules (web stores/focus.ts).
 * It lives with the app process and is kept in the settings, so it survives
 * restarts. Sessions go to the server, or stay on the phone without an account.
 */
class FocusStore(
    private val prefs: Prefs,
    private val server: FocusServer,
    /** The server's id of a local task: 0 when the task is gone, null when it isn't synced yet. */
    private val serverTaskId: suspend (Long) -> Long?,
    private val signals: FocusSignals,
    /** The app's main thread. */
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    constructor(prefs: Prefs, api: Api, serverTaskId: suspend (Long) -> Long?, signals: FocusSignals, scope: CoroutineScope) :
        this(prefs, api.asFocusServer(), serverTaskId, signals, scope)

    private val json = Json { ignoreUnknownKeys = true }
    private val _state = MutableStateFlow(prefs.focusState?.let { runCatching { json.decodeFromString<FocusState>(it) }.getOrNull() } ?: FocusState())
    val state: StateFlow<FocusState> = _state
    /** Sessions of the last 30 days on the server, newest first. */
    private val _sessions = MutableStateFlow<List<FocusSession>>(emptyList())
    val sessions: StateFlow<List<FocusSession>> = _sessions
    /** Totals and a year of days, including records that aren't saved yet. */
    private val serverStats = MutableStateFlow(FocusStats())
    private val _stats = MutableStateFlow(FocusStats())
    val stats: StateFlow<FocusStats> = _stats
    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error
    val settingsFlow get() = prefs.focusSettings

    private val s get() = _state.value
    private val settings get() = prefs.focusSettings.value
    private var waiting: Job? = null
    private var flushing = false
    private var signalled: List<Any?>? = null

    init {
        // A phase may have ended while the app was closed.
        tick()
        set(s)
        scope.launch { prefs.focusSettings.drop(1).collect { set(s) } }
    }

    private fun set(next: FocusState) {
        val stored = next != _state.value
        _state.value = next
        if (stored) prefs.focusState = json.encodeToString(FocusState.serializer(), next)
        _stats.value = withPending(serverStats.value, next.pending, clock().toLocalDate())
        val endsAt = length()?.let { l -> next.segmentStart?.takeIf { next.running }?.let { it + l - next.accumulated } }
        waiting?.cancel()
        waiting = endsAt?.let { end -> scope.launch { delay((end - clock()).coerceAtLeast(0)); tick() } }
        // Notes and records don't concern the notification or the sound.
        val signal = listOf(next.phase, next.running, next.segmentStart, next.accumulated, endsAt, settings.sound, settings.soundVolume)
        if (signal != signalled) signals.changed(next, endsAt)
        signalled = signal
    }

    private fun baseLength(): Long? = when {
        s.phase == "break" -> (if (s.longBreak) settings.longBreak else settings.shortBreak) * MINUTE
        s.mode == "stopwatch" -> null
        else -> settings.pomo * MINUTE
    }

    /** Length of this phase, or null for the open-ended stopwatch. */
    fun length(): Long? = baseLength()?.let { (it + s.adjustMs).coerceAtLeast(MINUTE) }
    fun elapsed(): Long = s.elapsed(clock())
    fun remaining(): Long? = length()?.let { (it - elapsed()).coerceAtLeast(0) }

    /** Ends what has run out. Several phases may have ended since the last look. */
    fun tick() {
        for (i in 0 until 3) if (s.running && remaining() == 0L) complete()
    }

    fun start(at: Long = clock()) = set(
        s.copy(phase = "focus", running = true, startedAt = at, segmentStart = at, accumulated = 0, adjustMs = if (s.idle) s.adjustMs else 0, prompt = null),
    )

    fun pause() {
        if (s.running) set(s.copy(accumulated = elapsed(), segmentStart = null, running = false))
    }

    fun resume() {
        if (!s.running && !s.idle) set(s.copy(segmentStart = clock(), running = true, prompt = null))
    }

    private fun FocusState.reset() = copy(phase = "idle", running = false, startedAt = 0, segmentStart = null, accumulated = 0, adjustMs = 0)

    private fun adjustFloor() = maxOf(MIN_ADJUSTED, if (s.idle) 0 else elapsed() + MINUTE)

    /** Lengthens or shortens this countdown, never below what has already run plus a minute. */
    fun adjust(minutes: Int) {
        val base = baseLength() ?: return
        val target = (length()!! + minutes * MINUTE).coerceAtLeast(adjustFloor()).coerceAtMost(MAX_ADJUSTED)
        set(s.copy(adjustMs = target - base))
    }

    fun canAdjust(minutes: Int): Boolean {
        val length = length() ?: return false
        return if (minutes > 0) length < MAX_ADJUSTED else length > adjustFloor()
    }

    private fun finishPomo(endAt: Long, focused: Long) {
        val count = s.pomoCount + 1
        val long = count >= settings.longBreakEvery.coerceAtLeast(1)
        val auto = settings.autoStartBreak
        set(
            record("pomo", s.startedAt, endAt, focused).copy(
                phase = "break", longBreak = long, pomoCount = if (long) 0 else count, accumulated = 0, adjustMs = 0,
                running = auto, segmentStart = if (auto) endAt else null, prompt = "pomoDone",
            ),
        )
        signals.phaseEnded("Pomo complete", if (long) "Great work! Time for a long break." else "Time for a short break.")
        flush()
    }

    private fun complete() {
        val length = length() ?: return
        val endAt = (s.segmentStart ?: return) + length - s.accumulated
        if (s.phase == "focus") return finishPomo(endAt, length)
        val auto = settings.autoStartPomo && s.mode == "pomo"
        if (auto) start(endAt) else set(s.reset())
        set(s.copy(prompt = "breakDone"))
        signals.phaseEnded("Break is over", if (auto) "Break ended. Starting the next pomo now." else "Ready for the next pomo?")
    }

    /** What ending the pomo now offers, or null when nothing needs asking. */
    fun earlyEnd(): EarlyEnd? {
        val left = remaining()
        if (s.phase != "focus" || s.mode != "pomo" || left == null) return null
        return if (left < MIN_EARLY_POMO) EarlyEnd.COMPLETE else if (elapsed() >= MIN_EARLY_POMO) EarlyEnd.SAVE_OR_ABANDON else EarlyEnd.ABANDON
    }

    /** Ends a pomo before its time: as a full pomo, or with the time focused so far kept or dropped. */
    fun endEarly(complete: Boolean = false, save: Boolean = false) {
        if (s.phase != "focus") return
        val focused = elapsed()
        if (complete) {
            finishPomo(clock(), focused)
            return dismissPrompt()
        }
        set((if (save && focused >= MIN_EARLY_POMO) record("stopwatch", s.startedAt, clock(), focused) else s).reset())
        flush()
    }

    /** Ends this phase: records a stopwatch of a minute or more, drops a pomo, skips a break. */
    fun stop() {
        val focused = elapsed()
        val next = if (s.phase == "focus" && s.mode == "stopwatch" && focused >= MINUTE) record("stopwatch", s.startedAt, clock(), focused) else s
        set(next.reset().copy(prompt = null))
        flush()
    }

    fun dismissPrompt() = set(s.copy(prompt = null))
    fun setNote(note: String) = set(s.copy(note = note.take(2000)))
    fun setTask(id: Long) = set(s.copy(taskId = id))
    fun setMode(mode: String) { if (s.idle) set(s.copy(mode = mode)) }

    /** Focuses on a task. False when another session runs: ask before moving it with [setTask]. */
    fun startForTask(taskId: Long, mode: String): Boolean {
        if (!s.idle) return s.taskId == taskId
        set(s.copy(mode = mode, taskId = taskId))
        start()
        return true
    }

    /** The state with a finished session queued. */
    private fun record(type: String, start: Long, end: Long, focused: Long): FocusState {
        // Whole seconds, widened outwards, so the stored span always holds the duration.
        val r = FocusRecord(s.taskId, type, start / 1000 * 1000, (end + 999) / 1000 * 1000, focused / 1000, s.note.trim())
        return s.copy(note = "", last = LastRecord(0, r.start, r.end, r.duration), pending = s.pending + r)
    }

    /** Changes the record of the pomo that just finished, queued or saved. */
    private suspend fun amendLast(end: Long, duration: Long): Boolean {
        val last = s.last ?: return false
        if (s.pending.any { it.start == last.start }) {
            set(s.copy(pending = s.pending.map { if (it.start == last.start) it.copy(end = end, duration = duration) else it }))
        } else {
            if (last.id == 0L) return false
            val saved = call { server.amend(last.id, iso(end), duration) } ?: return false
            _sessions.value = _sessions.value.map { if (it.id == saved.id) saved else it }
            loadStats()
        }
        if (s.last?.start == last.start) set(s.copy(last = s.last!!.copy(end = end, duration = duration)))
        return true
    }

    /** Adds the time since the pomo ended to its record; a break that started meanwhile starts over. */
    suspend fun addExtraTime(): Boolean {
        val last = s.last ?: return false
        val extra = (clock() - last.end) / 1000
        if (extra < 60 || !amendLast(last.end + extra * 1000, last.duration + extra)) return false
        if (s.phase == "break") set(s.copy(accumulated = 0, segmentStart = if (s.running) clock() else null))
        return true
    }

    /** Shortens the pomo that just finished to [minutes]; it ends that much earlier. */
    suspend fun editLastDuration(minutes: Int): Boolean {
        val last = s.last ?: return false
        val duration = (minutes * 60L).coerceAtMost(last.duration).coerceAtLeast(60)
        return amendLast(last.end - (last.duration - duration) * 1000, duration)
    }

    /** Records a session that wasn't timed here. */
    fun addRecord(taskId: Long, type: String, start: Long, end: Long, note: String) {
        set(s.copy(pending = s.pending + FocusRecord(taskId, type, start, end, (end - start) / 1000, note.trim())))
        flush()
    }

    fun setSessionNote(id: Long, note: String) = scope.launch {
        call { server.note(id, note.trim()) }?.let { n -> _sessions.value = _sessions.value.map { if (it.id == n.id) n else it } }
    }

    fun removeSession(id: Long) = scope.launch {
        call { server.delete(id) } ?: return@launch
        _sessions.value = _sessions.value.filter { it.id != id }
        loadStats()
    }

    fun removePending(r: FocusRecord) = set(s.copy(pending = s.pending - r))

    private suspend fun <T> call(block: () -> T): T? = try {
        withContext(io) { block() }.also { _error.value = null }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        _error.value = errorText(e)
        null
    }

    private suspend fun loadStats() {
        call { server.stats() }?.let { serverStats.value = it; set(s) }
    }

    /** Saves the queued records; what fails is tried again at the next [load]. */
    fun flush() = scope.launch {
        if (flushing || s.pending.isEmpty() || prefs.mode.value != AccountMode.SERVER) return@launch
        flushing = true
        try {
            while (s.pending.isNotEmpty() && prefs.mode.value == AccountMode.SERVER) {
                val r = s.pending.first()
                val task = if (r.taskId == 0L) 0L else withContext(io) { serverTaskId(r.taskId) } ?: break
                val saved = try {
                    withContext(io) { create(r, task) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    _error.value = errorText(e)
                    break
                }
                _sessions.value = listOf(saved) + _sessions.value
                // The record may have been amended or removed while it was sent.
                val now = s.pending.find { it.start == r.start && it.type == r.type }
                set(s.copy(pending = s.pending.filter { it != now }, last = s.last?.let { if (it.start == r.start) it.copy(id = saved.id) else it }))
                if (now == null) removeSession(saved.id)
                else if (now != r) call { server.amend(saved.id, iso(now.end), now.duration) }
                _error.value = null
            }
        } finally {
            flushing = false
        }
        loadStats()
    }

    private fun create(r: FocusRecord, task: Long): FocusSession {
        val body = FocusSession(taskId = task, type = r.type, startTime = iso(r.start), endTime = iso(r.end), duration = r.duration, note = r.note)
        return try {
            server.create(body)
        } catch (e: ApiException) {
            // A task that is gone or no longer shared must not block the record.
            if (task == 0L || e.status != 403 && e.status != 404) throw e
            server.create(body.copy(taskId = 0))
        }
    }

    fun load() = scope.launch {
        if (prefs.mode.value != AccountMode.SERVER) return@launch
        flush().join()
        val from = atTimeMillis(clock().toLocalDate().minusDays(29), LocalTime.MIDNIGHT)
        call { server.sessions(from) }?.let { l -> _sessions.value = l.sortedByDescending { it.startTime } }
        loadStats()
    }

    fun clear() {
        _sessions.value = emptyList()
        serverStats.value = FocusStats()
        _error.value = null
        set(FocusState())
    }

    private fun iso(ms: Long) = Instant.ofEpochMilli(ms).toString()
}

/** [stats] with the records that are still on the phone, for the year up to [today]. */
fun withPending(stats: FocusStats, pending: List<FocusRecord>, today: LocalDate): FocusStats {
    val days = stats.history.orEmpty().associateBy { it.date }.toMutableMap()
    for (r in pending) {
        val date = r.start.toLocalDate().toString()
        val d = days[date] ?: FocusDay(date)
        days[date] = d.copy(pomos = d.pomos + if (r.type == "pomo") 1 else 0, focusMinutes = d.focusMinutes + (r.duration / 60).toInt())
    }
    val history = List(YEAR_DAYS) { i -> today.minusDays((YEAR_DAYS - 1L - i)).toString().let { days[it] ?: FocusDay(it) } }
    return FocusStats(
        history.last().pomos, history.last().focusMinutes,
        stats.totalPomos + pending.count { it.type == "pomo" }, stats.totalFocusMinutes + (pending.sumOf { it.duration } / 60).toInt(), history,
    )
}

/** mm:ss, or h:mm:ss past an hour. */
fun focusClock(seconds: Long): String {
    val h = seconds / 3600
    val rest = "%02d:%02d".format(seconds % 3600 / 60, seconds % 60)
    return if (h > 0) "$h:$rest" else rest
}

/** 1h 25m, 25m or 2h. */
fun focusMinutes(minutes: Int): String {
    val h = minutes / 60
    val m = minutes % 60
    return if (h == 0) "${m}m" else if (m == 0) "${h}h" else "${h}h ${m}m"
}
