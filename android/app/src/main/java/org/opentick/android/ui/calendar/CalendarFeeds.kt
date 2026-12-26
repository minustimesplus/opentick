package org.opentick.android.ui.calendar

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.opentick.android.data.AccountMode
import org.opentick.android.data.Api
import org.opentick.android.data.ApiCalendarEvent
import org.opentick.android.data.ApiCalendarEvents
import org.opentick.android.data.ApiCalendarSubscription
import org.opentick.android.data.ApiException
import org.opentick.android.data.Prefs
import org.opentick.android.ui.theme.parseHex
import java.io.File
import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.withContext

/** Color of subscriptions without one, same as the web app. */
const val DEFAULT_CALENDAR_COLOR = "12B886"

/** A read-only event occurrence from a subscribed calendar, in local time. [end] is exclusive. */
data class ExtEvent(
    val key: String,
    val subscriptionId: Long,
    val calendar: String,
    val title: String,
    val description: String,
    val location: String,
    val url: String,
    val start: LocalDateTime,
    val end: LocalDateTime,
    val allDay: Boolean,
    val recurring: Boolean,
    val hexColor: String,
)

/** Turns an event from the API into local time; null if its dates don't parse. */
fun ApiCalendarEvent.toExtEvent(sub: ApiCalendarSubscription, zone: ZoneId = ZoneId.systemDefault()): ExtEvent? {
    fun local(s: String) = runCatching { OffsetDateTime.parse(s).atZoneSameInstant(zone).toLocalDateTime() }.getOrNull()
    val s = local(start) ?: return null
    val e = local(end)?.takeIf { it >= s } ?: s
    return ExtEvent(
        key = "${sub.id}:$id", subscriptionId = sub.id, calendar = sub.title,
        title = title, description = description, location = location, url = url,
        start = s, end = e, allDay = allDay, recurring = recurring,
        hexColor = sub.hexColor.removePrefix("#").ifBlank { DEFAULT_CALENDAR_COLOR },
    )
}

/** Where [CalendarFeeds] gets subscriptions and events from; the [Api], or a fake in tests. */
interface FeedSource {
    fun subscriptions(): List<ApiCalendarSubscription>
    fun events(id: Long, from: Instant, to: Instant, timezone: String): ApiCalendarEvents
}

fun Api.asFeedSource() = object : FeedSource {
    override fun subscriptions() = calendarSubscriptions()
    override fun events(id: Long, from: Instant, to: Instant, timezone: String) = calendarEvents(id, from, to, timezone)
}

/**
 * Where [CalendarFeeds] keeps what it loaded, so subscribed calendars still
 * show after the app restarts without a connection. [write] null forgets it.
 */
interface FeedStore {
    fun read(): String?
    fun write(text: String?)

    companion object {
        /** Keeps nothing (tests). */
        val NONE = object : FeedStore {
            override fun read(): String? = null
            override fun write(text: String?) {}
        }

        fun file(dir: File): FeedStore = FileFeedStore(File(dir, "calendar_feeds.json"))
    }
}

private class FileFeedStore(private val file: File) : FeedStore {
    override fun read(): String? = runCatching { file.takeIf { it.exists() }?.readText() }.getOrNull()

    override fun write(text: String?) {
        if (text == null) {
            file.delete()
            return
        }
        // Write a copy and swap it in, so a crash midway never leaves half a file.
        val tmp = File(file.parentFile, file.name + ".tmp")
        runCatching {
            tmp.writeText(text)
            if (!tmp.renameTo(file)) {
                file.delete()
                tmp.renameTo(file)
            }
        }
    }
}

/** What [FeedStore] keeps: the subscriptions and the months of events last loaded from [server]. */
@Serializable
internal data class FeedSnapshot(
    val server: String = "",
    val subscriptions: List<ApiCalendarSubscription> = emptyList(),
    val months: List<FeedMonth> = emptyList(),
)

@Serializable
internal data class FeedMonth(
    val subscriptionId: Long = 0,
    val url: String = "",
    /** The month, as `2026-12`. */
    val month: String = "",
    val loadedAt: Long = 0,
    val response: ApiCalendarEvents = ApiCalendarEvents(),
)

/** Why a subscription's events on screen are not current. */
sealed interface FeedProblem {
    /** No connection; [cached] when older events are still shown. */
    data class Offline(val cached: Boolean) : FeedProblem
    /** The server couldn't refresh the feed and sent its last good copy from [fetchedAt]. */
    data class Stale(val reason: String, val fetchedAt: Instant?) : FeedProblem
    /** The feed couldn't be loaded at all. */
    data class Failed(val reason: String) : FeedProblem
}

/** What the calendars sheet says about a subscription with a [FeedProblem]. */
fun FeedProblem.describe(zone: ZoneId = ZoneId.systemDefault(), locale: Locale = Locale.getDefault()): String = when (this) {
    is FeedProblem.Offline -> if (cached) "You're offline. Showing the events loaded last time." else "You're offline. The events load once you're back online."
    is FeedProblem.Failed -> "Couldn't load this calendar: $reason. Trying again automatically."
    is FeedProblem.Stale -> {
        val why = reason.ifBlank { "the calendar server didn't answer" }
        fetchedAt?.let {
            val time = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT).withLocale(locale).format(it.atZone(zone))
            "Couldn't refresh this calendar ($why). Showing the copy from $time; the server keeps trying."
        } ?: "Couldn't refresh this calendar ($why). Showing the last copy that loaded; the server keeps trying."
    }
}

/** The problem with a response the server sent, null when it is current. */
fun ApiCalendarEvents.problem(): FeedProblem? =
    if (!stale) null else FeedProblem.Stale(staleReason, runCatching { OffsetDateTime.parse(fetchedAt).toInstant() }.getOrNull())

/** The problem a failed request means; [cached] when older events are still shown. */
fun problemOf(e: Exception, cached: Boolean): FeedProblem = when (e) {
    is ApiException -> FeedProblem.Failed(e.message?.removePrefix("Could not load the calendar: ") ?: "unknown error")
    is java.io.IOException -> FeedProblem.Offline(cached)
    else -> FeedProblem.Failed(e.message ?: "unknown error")
}

/**
 * Loads the events of the user's subscribed calendars (web: Calendar → Subscribe)
 * for the months the calendar tab shows. Feeds are read-only. Events are asked
 * for again after a few minutes (the server caches feeds too), and what loaded
 * is kept on the phone ([FeedStore]), so the calendars still show offline,
 * also after the app restarted; they are marked as the copy from last time.
 * What failed is retried on its own, waiting longer each time, and right away
 * via [retryNow] (app back in front, connection back). An old copy is checked
 * once a minute, as the server keeps refreshing it in the background.
 */
class CalendarFeeds(
    private val source: FeedSource,
    private val prefs: Prefs,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val store: FeedStore = FeedStore.NONE,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    constructor(api: Api, prefs: Prefs, scope: CoroutineScope, store: FeedStore) : this(api.asFeedSource(), prefs, scope, store = store)

    /** [raw] is what the server sent, kept on the phone by [save]. */
    private class Cached(
        val sub: ApiCalendarSubscription,
        val month: YearMonth,
        val at: Long,
        val ttl: Long,
        val events: List<ExtEvent>,
        val problem: FeedProblem?,
        val raw: ApiCalendarEvents,
    )

    private val _subscriptions = MutableStateFlow<List<ApiCalendarSubscription>>(emptyList())
    val subscriptions: StateFlow<List<ApiCalendarSubscription>> = _subscriptions

    /** Why a subscription's shown events are not current, by subscription id. */
    private val _problems = MutableStateFlow<Map<Long, FeedProblem>>(emptyMap())
    val problems: StateFlow<Map<Long, FeedProblem>> = _problems

    /** Why the list of subscriptions couldn't be loaded; null when it is current. */
    private val _listProblem = MutableStateFlow<FeedProblem?>(null)
    val listProblem: StateFlow<FeedProblem?> = _listProblem

    /** Events of the visible subscriptions in the months last asked for. */
    private val _events = MutableStateFlow<List<ExtEvent>>(emptyList())
    val events: StateFlow<List<ExtEvent>> = _events

    private val cache = ConcurrentHashMap<String, Cached>()
    private val lock = Mutex()
    @Volatile private var months: Set<YearMonth> = emptySet()
    /** When the subscription list was loaded; [NEVER] makes the next load fetch it. */
    @Volatile private var subsAt = NEVER
    @Volatile private var server = ""
    @Volatile private var shown = false
    /** Whether what [store] kept for [server] was read (or there was nothing to read). */
    @Volatile private var restored = false
    /** Something loaded since [store] was last written. */
    @Volatile private var dirty = false
    private var retryJob: Job? = null
    @Volatile private var retryStep = 0

    /** Shows the events of [want], loading what isn't cached yet. */
    fun show(want: Set<YearMonth>) {
        months = want
        shown = true
        if (!signedIn()) return
        retryStep = 0
        publish()
        launchLoad(force = false)
    }

    /**
     * Loads this month and the next in the background (app start), so the
     * calendar has them, also offline later, without being opened first.
     * Does nothing once the calendar tab asked for its own months.
     */
    fun preload(today: java.time.LocalDate = java.time.LocalDate.now()) {
        if (shown || !signedIn()) return
        val m = YearMonth.from(today)
        months = setOf(m, m.plusMonths(1))
        launchLoad(force = false)
    }

    /** Loads the events of [days] and returns once they are in [events], as far as they could be loaded. */
    suspend fun ensure(days: Iterable<java.time.LocalDate>) {
        if (!signedIn()) return
        months = months + monthsOf(days)
        shown = true
        withContext(io) { lock.withLock { load(force = false) } }
        publish()
        scheduleRetry()
    }

    /** Whether there is a server account; forgets another account's calendars. */
    private fun signedIn(): Boolean {
        if (prefs.mode.value != AccountMode.SERVER) {
            if (server.isNotEmpty() || _subscriptions.value.isNotEmpty()) forget()
            return false
        }
        if (server != prefs.serverUrl) {
            clear()
            server = prefs.serverUrl
            restored = false
        }
        return true
    }

    /** Signed out: drops the calendars, also those kept on the phone. */
    fun forget() {
        clear()
        server = ""
        restored = false
        scope.launch(io) { lock.withLock { store.write(null) } }
    }

    /**
     * Asks again for the subscription list and every month's events, e.g. to pick
     * up a new subscription. What was loaded stays on screen until the new copy
     * arrives, so offline nothing disappears.
     */
    fun refresh() {
        subsAt = NEVER
        for ((key, hit) in cache) cache[key] = hit.expired()
        show(months)
    }

    private fun Cached.expired() = Cached(sub, month, at, 0, events, problem, raw)

    /**
     * Loads again right away what failed or is only an old copy, and the list of
     * subscriptions: the app came back to the front or the connection came back.
     */
    fun retryNow() {
        if (!shown || prefs.mode.value != AccountMode.SERVER) return
        subsAt = NEVER
        retryStep = 0
        launchLoad(force = true)
    }

    private fun launchLoad(force: Boolean) {
        scope.launch(io) {
            lock.withLock { load(force) }
            if (shown) scheduleRetry()
        }
    }

    @Synchronized
    private fun scheduleRetry() {
        retryJob?.cancel()
        retryJob = null
        if (_problems.value.isEmpty() && _listProblem.value == null) {
            retryStep = 0
            return
        }
        // An old copy is only checked once a minute: the server keeps
        // refreshing the feed in the background and has the news first.
        val urgent = _listProblem.value != null || _problems.value.values.any { it !is FeedProblem.Stale }
        val wait = if (urgent) retryDelay(retryStep++) else STALE_TTL_MS
        retryJob = scope.launch(io) {
            delay(wait)
            if (_problems.value.isEmpty() && _listProblem.value == null) return@launch
            if (_listProblem.value != null) subsAt = NEVER
            lock.withLock { load(force = true) }
            scheduleRetry()
        }
    }

    /** Puts back what [store] kept for this server, as old copies to be asked for again. */
    private fun restore() {
        restored = true
        val snap = runCatching { store.read()?.let { json.decodeFromString<FeedSnapshot>(it) } }.getOrNull() ?: return
        if (snap.server != server || server.isEmpty()) return
        if (_subscriptions.value.isEmpty()) _subscriptions.value = snap.subscriptions
        val zone = ZoneId.systemDefault()
        for (m in snap.months) {
            val sub = snap.subscriptions.find { it.id == m.subscriptionId && it.url == m.url } ?: continue
            val month = runCatching { YearMonth.parse(m.month) }.getOrNull() ?: continue
            val key = cacheKey(sub, month)
            if (cache.containsKey(key)) continue
            // ttl 0: shown right away, but loaded again as soon as possible.
            cache[key] = Cached(sub, month, m.loadedAt, 0, m.response.events.orEmpty().mapNotNull { it.toExtEvent(sub, zone) }, m.response.problem(), m.response)
        }
    }

    /**
     * Writes what is loaded to [store]: the months around today and those on
     * screen, of the current subscriptions, so the file doesn't keep growing.
     */
    private fun save() {
        if (!dirty || server.isEmpty() || server != prefs.serverUrl || prefs.mode.value != AccountMode.SERVER) return
        dirty = false
        val subs = _subscriptions.value
        val now = YearMonth.from(Instant.ofEpochMilli(clock()).atZone(ZoneId.systemDefault()))
        val keep = { m: YearMonth -> m in months || (m >= now.minusMonths(KEEP_MONTHS_BEFORE) && m <= now.plusMonths(KEEP_MONTHS_AFTER)) }
        val kept = cache.values
            .filter { hit -> keep(hit.month) && subs.any { it.id == hit.sub.id && it.url == hit.sub.url } }
            .sortedWith(compareBy({ it.sub.id }, { it.month }))
            .map { FeedMonth(it.sub.id, it.sub.url, it.month.toString(), it.at, it.raw) }
        store.write(json.encodeToString(FeedSnapshot.serializer(), FeedSnapshot(server, subs, kept)))
    }

    private fun clear() {
        cache.clear()
        subsAt = NEVER
        dirty = false
        _subscriptions.value = emptyList()
        _problems.value = emptyMap()
        _listProblem.value = null
        _events.value = emptyList()
    }

    private fun cacheKey(sub: ApiCalendarSubscription, m: YearMonth) = "${sub.id}|${sub.url}|$m"

    /** [force] asks again for what has a problem, even if it was cached a moment ago. */
    private fun load(force: Boolean) {
        if (!restored) {
            restore()
            publish()
        }
        try {
            loadFromServer(force)
        } finally {
            save()
        }
    }

    private fun loadFromServer(force: Boolean) {
        val now = clock()
        if (subsAt == NEVER || now - subsAt > TTL_MS) {
            try {
                val subs = source.subscriptions()
                if (subs != _subscriptions.value) dirty = true
                _subscriptions.value = subs
                subsAt = now
                _listProblem.value = null
            } catch (e: Exception) {
                // Offline or signed out: keep what we have, and say so.
                _listProblem.value = problemOf(e, _subscriptions.value.isNotEmpty())
                return
            }
            publish()
        }
        val zone = ZoneId.systemDefault()
        val hidden = prefs.hiddenCalendars.value
        val problems = mutableMapOf<Long, FeedProblem>()
        for (sub in _subscriptions.value) {
            if (sub.id in hidden) continue
            val retry = force && sub.id in _problems.value
            for (m in months.sorted()) {
                // The user navigated on; don't load months nobody looks at anymore.
                if (m !in months) continue
                val key = cacheKey(sub, m)
                val hit = cache[key]
                if (hit != null && !retry && clock() - hit.at < hit.ttl) {
                    hit.problem?.let { problems.putIfAbsent(sub.id, it) }
                    continue
                }
                try {
                    val from = m.atDay(1).atStartOfDay(zone).toInstant()
                    val to = m.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant()
                    val res = source.events(sub.id, from, to, zone.id)
                    val problem = res.problem()
                    cache[key] = Cached(sub, m, clock(), if (problem == null) TTL_MS else STALE_TTL_MS, res.events.orEmpty().mapNotNull { it.toExtEvent(sub, zone) }, problem, res)
                    dirty = true
                    problem?.let { problems.putIfAbsent(sub.id, it) }
                } catch (e: Exception) {
                    problems[sub.id] = problemOf(e, hit != null)
                    break
                }
                publish()
            }
        }
        _problems.value = problems
        publish()
    }

    private fun publish() {
        val hidden = prefs.hiddenCalendars.value
        val want = months
        _events.value = _subscriptions.value
            .filter { it.id !in hidden }
            .flatMap { sub -> want.flatMap { m -> cache[cacheKey(sub, m)]?.events.orEmpty() } }
            .distinctBy { it.key }
    }

    companion object {
        /** The server caches feeds for 15 minutes; this only avoids refetching while paging. */
        const val TTL_MS = 5 * 60_000L
        private const val NEVER = Long.MIN_VALUE
        /** An old copy from the server is asked for again sooner. */
        const val STALE_TTL_MS = 60_000L
        /** Months kept on the phone around today, besides the ones on screen. */
        const val KEEP_MONTHS_BEFORE = 2L
        const val KEEP_MONTHS_AFTER = 6L

        private val json = Json { ignoreUnknownKeys = true; explicitNulls = false; coerceInputValues = true }
        /** Gaps between automatic retries; the last one repeats. Same as the web app. */
        val RETRY_DELAYS_MS = listOf(5_000L, 15_000L, 60_000L)

        fun retryDelay(step: Int) = RETRY_DELAYS_MS[step.coerceIn(0, RETRY_DELAYS_MS.lastIndex)]

        /** The months a calendar view needs, by the days it shows. */
        fun monthsOf(days: Iterable<java.time.LocalDate>): Set<YearMonth> = days.map { YearMonth.from(it) }.toSet()
    }
}

/** The color a subscription's events are drawn in. */
fun calendarColor(hex: String) = parseHex(hex.removePrefix("#").ifBlank { DEFAULT_CALENDAR_COLOR })
