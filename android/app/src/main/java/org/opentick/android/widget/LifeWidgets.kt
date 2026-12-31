package org.opentick.android.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.datastore.preferences.core.Preferences
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.LocalSize
import androidx.glance.action.ActionParameters
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.currentState
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxHeight
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.state.GlanceStateDefinition
import androidx.glance.state.PreferencesGlanceStateDefinition
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextAlign
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.opentick.android.OpenTickApp
import org.opentick.android.data.AccountMode
import org.opentick.android.data.ApiCountdown
import org.opentick.android.data.ApiFocusStats
import org.opentick.android.ui.countdowns.CountdownType
import org.opentick.android.ui.countdowns.compareCountdowns
import org.opentick.android.ui.countdowns.countdownDetail
import org.opentick.android.ui.countdowns.countdownState
import org.opentick.android.ui.theme.parseHex
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs

// ─── Pure presentation helpers (JVM-testable) ────────────────────────────

data class WidgetCountdownItem(
    val id: Long,
    val title: String,
    val icon: String,
    val hexColor: String,
    val days: Int,
    val detail: String,
    val badgeText: String,
    val isToday: Boolean,
    val isPast: Boolean,
)

/** Sorts countdowns upcoming-soonest-first and formats them for the home screen widget. */
fun widgetCountdowns(countdowns: List<ApiCountdown>, today: LocalDate): List<WidgetCountdownItem> =
    countdowns
        .map { it to countdownState(it, today) }
        .sortedWith { a, b -> compareCountdowns(a.second, b.second) }
        .map { (c, s) ->
            val badge = when {
                s.days == 0 -> "Today"
                s.days > 0 -> "${s.days}d"
                else -> "${abs(s.days)}d ago"
            }
            WidgetCountdownItem(
                id = c.id,
                title = c.title.ifBlank { "Countdown" },
                icon = c.icon.ifBlank { CountdownType.of(c.type).defaultIcon },
                hexColor = c.hexColor.removePrefix("#").ifBlank { "4772fa" },
                days = s.days,
                detail = countdownDetail(c, s),
                badgeText = badge,
                isToday = s.days == 0,
                isPast = s.days < 0,
            )
        }

fun formatFocusWidgetTime(minutes: Long): String {
    val m = minutes.coerceAtLeast(0L)
    val h = m / 60
    val rem = m % 60
    return when {
        h > 0 && rem > 0 -> "${h}h ${rem}m"
        h > 0 -> "${h}h"
        else -> "${rem}m"
    }
}

// ─── Countdowns snapshot store ───────────────────────────────────────────

@Serializable
data class CountdownsSnapshot(
    val server: String = "",
    val countdowns: List<ApiCountdown> = emptyList(),
    val loadedAt: Long = 0L,
)

class CountdownsWidgetStore(private val app: OpenTickApp) {
    private val sp = app.getSharedPreferences("widget_countdowns", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }
    private val mutex = Mutex()

    private val _snapshot = MutableStateFlow(read())
    val snapshot: StateFlow<CountdownsSnapshot> = _snapshot

    private fun read(): CountdownsSnapshot =
        runCatching { json.decodeFromString<CountdownsSnapshot>(sp.getString("snapshot", null) ?: "") }
            .getOrDefault(CountdownsSnapshot())

    private fun save(s: CountdownsSnapshot) {
        sp.edit().putString("snapshot", json.encodeToString(CountdownsSnapshot.serializer(), s)).apply()
        _snapshot.value = s
    }

    fun publish(countdowns: List<ApiCountdown>) {
        if (app.prefs.mode.value != AccountMode.SERVER) return
        save(CountdownsSnapshot(app.prefs.serverUrl, countdowns, System.currentTimeMillis()))
        app.scope.launch { Widgets.updateLife(app) }
    }

    suspend fun refresh(force: Boolean = false) {
        if (app.prefs.mode.value != AccountMode.SERVER) return
        val s = _snapshot.value
        val fresh = s.server == app.prefs.serverUrl && System.currentTimeMillis() - s.loadedAt < 5 * 60_000
        if (fresh && !force) return
        mutex.withLock {
            runCatching {
                val list = withContext(Dispatchers.IO) { app.api.countdowns() }
                save(CountdownsSnapshot(app.prefs.serverUrl, list, System.currentTimeMillis()))
            }
        }
    }

    fun clear() {
        sp.edit().clear().apply()
        _snapshot.value = CountdownsSnapshot()
    }
}

// ─── Focus snapshot store ────────────────────────────────────────────────

@Serializable
data class FocusSnapshot(
    val server: String = "",
    val day: String = "",
    val todayPomos: Long = 0L,
    val todayFocusMinutes: Long = 0L,
    val totalPomos: Long = 0L,
    val loadedAt: Long = 0L,
)

class FocusWidgetStore(private val app: OpenTickApp) {
    private val sp = app.getSharedPreferences("widget_focus", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }
    private val mutex = Mutex()

    private val _snapshot = MutableStateFlow(read())
    val snapshot: StateFlow<FocusSnapshot> = _snapshot

    private fun read(): FocusSnapshot =
        runCatching { json.decodeFromString<FocusSnapshot>(sp.getString("snapshot", null) ?: "") }
            .getOrDefault(FocusSnapshot())

    private fun save(s: FocusSnapshot) {
        sp.edit().putString("snapshot", json.encodeToString(FocusSnapshot.serializer(), s)).apply()
        _snapshot.value = s
    }

    fun publish(stats: ApiFocusStats) {
        val server = if (app.prefs.mode.value == AccountMode.SERVER) app.prefs.serverUrl else "local"
        save(
            FocusSnapshot(
                server = server,
                day = LocalDate.now().toString(),
                todayPomos = stats.todayPomos,
                todayFocusMinutes = stats.todayFocusMinutes,
                totalPomos = stats.totalPomos,
                loadedAt = System.currentTimeMillis(),
            ),
        )
        app.scope.launch { Widgets.updateLife(app) }
    }

    suspend fun refresh(force: Boolean = false) {
        if (app.prefs.mode.value != AccountMode.SERVER) return
        val s = _snapshot.value
        val today = LocalDate.now().toString()
        val fresh = s.server == app.prefs.serverUrl && s.day == today && System.currentTimeMillis() - s.loadedAt < 5 * 60_000
        if (fresh && !force) return
        mutex.withLock {
            runCatching {
                val stats = withContext(Dispatchers.IO) { app.api.focusStats(days = 7, timezone = ZoneId.systemDefault().id) }
                save(
                    FocusSnapshot(
                        server = app.prefs.serverUrl,
                        day = today,
                        todayPomos = stats.todayPomos,
                        todayFocusMinutes = stats.todayFocusMinutes,
                        totalPomos = stats.totalPomos,
                        loadedAt = System.currentTimeMillis(),
                    ),
                )
            }
        }
    }

    fun clear() {
        sp.edit().clear().apply()
        _snapshot.value = FocusSnapshot()
    }
}

private fun Context.app() = applicationContext as OpenTickApp

class CountdownsRefreshAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        context.app().countdownWidgets.refresh(force = true)
        Widgets.updateLife(context)
    }
}

// ─── Countdowns Widget ───────────────────────────────────────────────────

class CountdownWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Exact
    override val stateDefinition: GlanceStateDefinition<*> = PreferencesGlanceStateDefinition

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val app = context.app()
        val store = app.countdownWidgets
        app.scope.launch {
            if (store.snapshot.value.loadedAt < System.currentTimeMillis() - 5 * 60_000) {
                store.refresh()
                Widgets.updateLife(app)
            }
        }
        val settings = openSettings(context, id)
        provideContent {
            val snap by store.snapshot.collectAsState()
            val mode by app.prefs.mode.collectAsState()
            val prefs = currentState<Preferences>()
            val style = WidgetStyle.of(prefs)
            val openCountdowns = openPage(context, "countdowns")
            WidgetCard(style) {
                WidgetHeader(
                    style = style,
                    title = "Countdowns",
                    titleAction = openCountdowns,
                    addAction = if (mode == AccountMode.SERVER) openCountdowns else null,
                    moreAction = settings,
                )
                val mine = mode == AccountMode.SERVER && snap.server == app.prefs.serverUrl && snap.loadedAt > 0L
                when {
                    mode != AccountMode.SERVER -> WidgetMessage(style, "Sign in to a server to see countdowns", openCountdowns)
                    !mine -> WidgetMessage(style, "Tap to load countdowns", actionRunCallback<CountdownsRefreshAction>())
                    else -> {
                        val items = widgetCountdowns(snap.countdowns, LocalDate.now())
                        if (items.isEmpty()) {
                            WidgetMessage(style, "No countdowns yet", openCountdowns)
                        } else {
                            val avail = LocalSize.current.height.value - 54f
                            val pages = Pages.fit(items.size, avail, 46f, prefs[WidgetKeys.PAGE] ?: 0)
                            Column(GlanceModifier.fillMaxWidth().defaultWeight().padding(horizontal = 10.dp)) {
                                for (item in pages.of(items)) {
                                    CountdownWidgetRow(style, item, openCountdowns)
                                }
                            }
                            PageFooter(style, pages)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CountdownWidgetRow(style: WidgetStyle, item: WidgetCountdownItem, action: androidx.glance.action.Action) {
    val accent = parseHex(item.hexColor)
    Row(
        GlanceModifier.fillMaxWidth().height(44.dp).padding(vertical = 3.dp).clickable(action),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(GlanceModifier.width(3.dp).fillMaxHeight().cornerRadius(2.dp).background(ColorProvider(accent))) {}
        Spacer(GlanceModifier.width(8.dp))
        Box(
            GlanceModifier.size(28.dp).cornerRadius(14.dp).background(ColorProvider(accent.copy(alpha = 0.16f))),
            contentAlignment = Alignment.Center,
        ) {
            Text(item.icon, style = TextStyle(fontSize = 14.sp, textAlign = TextAlign.Center))
        }
        Spacer(GlanceModifier.width(8.dp))
        Column(GlanceModifier.defaultWeight()) {
            Text(item.title, style = TextStyle(color = style.text, fontSize = 14.sp, fontWeight = FontWeight.Medium), maxLines = 1)
            Text(item.detail, style = TextStyle(color = style.secondary, fontSize = 11.sp), maxLines = 1)
        }
        Spacer(GlanceModifier.width(6.dp))
        Box(
            GlanceModifier.cornerRadius(8.dp).background(
                if (item.isToday) ColorProvider(accent) else style.faint,
            ).padding(horizontal = 8.dp, vertical = 4.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                item.badgeText,
                style = TextStyle(
                    color = if (item.isToday) style.white else if (item.isPast) style.tertiary else ColorProvider(accent),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                ),
                maxLines = 1,
            )
        }
    }
}

// ─── Focus / Pomodoro Widget ─────────────────────────────────────────────

class FocusWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Exact
    override val stateDefinition: GlanceStateDefinition<*> = PreferencesGlanceStateDefinition

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val app = context.app()
        val store = app.focusWidgets
        app.scope.launch {
            if (store.snapshot.value.loadedAt < System.currentTimeMillis() - 5 * 60_000) {
                store.refresh()
                Widgets.updateLife(app)
            }
        }
        val settings = openSettings(context, id)
        provideContent {
            val snap by store.snapshot.collectAsState()
            val mode by app.prefs.mode.collectAsState()
            val pomoMin = app.prefs.focusMinutes
            val prefs = currentState<Preferences>()
            val style = WidgetStyle.of(prefs)
            val openFocus = openTab(context, "focus")
            val today = LocalDate.now().toString()
            val sameDay = snap.day == today
            val todayPomos = if (sameDay) snap.todayPomos else 0L
            val todayMin = if (sameDay) snap.todayFocusMinutes else 0L

            WidgetCard(style) {
                WidgetHeader(
                    style = style,
                    title = "Focus",
                    titleAction = openFocus,
                    addAction = null,
                    moreAction = settings,
                )
                if (mode == AccountMode.NONE) {
                    WidgetMessage(style, "Sign in to OpenTick", openFocus)
                } else {
                    Column(
                        GlanceModifier.fillMaxSize().padding(start = 14.dp, end = 14.dp, bottom = 12.dp).clickable(openFocus),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(GlanceModifier.defaultWeight()) {
                                Text("Today's Pomos", style = TextStyle(color = style.secondary, fontSize = 11.sp), maxLines = 1)
                                Text(
                                    "$todayPomos",
                                    style = TextStyle(color = style.text, fontSize = 22.sp, fontWeight = FontWeight.Bold),
                                    maxLines = 1,
                                )
                            }
                            Column(GlanceModifier.defaultWeight()) {
                                Text("Focus Time", style = TextStyle(color = style.secondary, fontSize = 11.sp), maxLines = 1)
                                Text(
                                    formatFocusWidgetTime(todayMin),
                                    style = TextStyle(color = style.text, fontSize = 22.sp, fontWeight = FontWeight.Bold),
                                    maxLines = 1,
                                )
                            }
                        }
                        Spacer(GlanceModifier.height(10.dp))
                        Box(
                            GlanceModifier.fillMaxWidth().height(34.dp).cornerRadius(10.dp).background(style.accent).clickable(openFocus),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                "Start Focus · ${pomoMin}m",
                                style = TextStyle(color = style.white, fontSize = 13.sp, fontWeight = FontWeight.Bold),
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
    }
}

class CountdownWidgetReceiver : GlanceAppWidgetReceiver() { override val glanceAppWidget: GlanceAppWidget = CountdownWidget() }
class FocusWidgetReceiver : GlanceAppWidgetReceiver() { override val glanceAppWidget: GlanceAppWidget = FocusWidget() }
