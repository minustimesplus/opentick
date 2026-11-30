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
import org.opentick.android.data.AccountMode
import org.opentick.android.data.Api
import org.opentick.android.data.ApiCalendarEvent
import org.opentick.android.data.ApiCalendarEvents
import org.opentick.android.data.ApiCalendarSubscription
import org.opentick.android.data.ApiException
import org.opentick.android.data.Prefs
import org.opentick.android.ui.theme.parseHex
import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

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
 * for the months the calendar tab shows. Feeds are read-only and online only:
 * events are kept in memory for a few minutes, the server caches feeds too.
 * What failed is retried on its own, waiting longer each time, and right away
 * via [retryNow] (app back in front, connection back). An old copy is checked
 * once a minute, as the server keeps refreshing it in the background.
 */
class CalendarFeeds(
    private val source: FeedSource,
    private val prefs: Prefs,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    constructor(api: Api, prefs: Prefs, scope: CoroutineScope) : this(api.asFeedSource(), prefs, scope)

    private class Cached(val at: Long, val ttl: Long, val events: List<ExtEvent>, val problem: FeedProblem?)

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
    private var retryJob: Job? = null
    @Volatile private var retryStep = 0

    /** Shows the events of [want], loading what isn't cached yet. */
    fun show(want: Set<YearMonth>) {
        months = want
        shown = true
        if (prefs.mode.value != AccountMode.SERVER) {
            clear()
            return
        }
        if (server != prefs.serverUrl) {
            clear()
            server = prefs.serverUrl
        }
        retryStep = 0
        publish()
        launchLoad(force = false)
    }

    /** Drops the subscription list and cached events, e.g. to pick up a new subscription. */
    fun refresh() {
        subsAt = NEVER
        cache.clear()
        show(months)
    }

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
            scheduleRetry()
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

    private fun clear() {
        cache.clear()
        subsAt = NEVER
        _subscriptions.value = emptyList()
        _problems.value = emptyMap()
        _listProblem.value = null
        _events.value = emptyList()
    }

    private fun cacheKey(sub: ApiCalendarSubscription, m: YearMonth) = "${sub.id}|${sub.url}|$m"

    /** [force] asks again for what has a problem, even if it was cached a moment ago. */
    private fun load(force: Boolean) {
        val now = clock()
        if (subsAt == NEVER || now - subsAt > TTL_MS) {
            try {
                _subscriptions.value = source.subscriptions()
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
                    cache[key] = Cached(clock(), if (problem == null) TTL_MS else STALE_TTL_MS, res.events.orEmpty().mapNotNull { it.toExtEvent(sub, zone) }, problem)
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
        /** Gaps between automatic retries; the last one repeats. Same as the web app. */
        val RETRY_DELAYS_MS = listOf(5_000L, 15_000L, 60_000L)

        fun retryDelay(step: Int) = RETRY_DELAYS_MS[step.coerceIn(0, RETRY_DELAYS_MS.lastIndex)]

        /** The months a calendar view needs, by the days it shows. */
        fun monthsOf(days: Iterable<java.time.LocalDate>): Set<YearMonth> = days.map { YearMonth.from(it) }.toSet()
    }
}

/** The color a subscription's events are drawn in. */
fun calendarColor(hex: String) = parseHex(hex.removePrefix("#").ifBlank { DEFAULT_CALENDAR_COLOR })
