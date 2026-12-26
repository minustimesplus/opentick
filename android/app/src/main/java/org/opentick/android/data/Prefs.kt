package org.opentick.android.data

import android.content.Context
import androidx.compose.material.icons.outlined.Phone
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.People
import androidx.compose.runtime.getValue
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.opentick.android.ui.Tab
import org.opentick.android.ui.focus.FocusStore
import org.opentick.android.ui.people.PhoneSuggestion

/** What the app is signed in to. */
enum class AccountMode { NONE, LOCAL, SERVER }

/**
 * Small key-value settings: the server, tokens and display preferences.
 * Kept in app-private SharedPreferences, which only this app can read.
 */
class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("opentick", Context.MODE_PRIVATE)

    private val _mode = MutableStateFlow(readMode())
    val mode: StateFlow<AccountMode> = _mode

    private fun readMode() = runCatching { AccountMode.valueOf(sp.getString("mode", null) ?: "NONE") }
        .getOrDefault(AccountMode.NONE)

    fun setMode(mode: AccountMode) {
        sp.edit().putString("mode", mode.name).apply()
        _mode.value = mode
    }

    /** Server base URL without trailing slash, e.g. https://opentick.example.com */
    var serverUrl: String
        get() = sp.getString("server_url", "") ?: ""
        set(v) = sp.edit().putString("server_url", v).apply()

    var accessToken: String?
        get() = sp.getString("access_token", null)
        set(v) = sp.edit().putString("access_token", v).apply()

    var refreshToken: String?
        get() = sp.getString("refresh_token", null)
        set(v) = sp.edit().putString("refresh_token", v).apply()

    var username: String
        get() = sp.getString("username", "") ?: ""
        set(v) = sp.edit().putString("username", v).apply()

    var displayName: String
        get() = sp.getString("display_name", "") ?: ""
        set(v) = sp.edit().putString("display_name", v).apply()

    var lastSync: Long
        get() = sp.getLong("last_sync", 0)
        set(v) = sp.edit().putLong("last_sync", v).apply()

    /** 0 = follow system, 1 = light, 2 = dark */
    private val _theme = MutableStateFlow(sp.getInt("theme", 0))
    val theme: StateFlow<Int> = _theme

    private val _pendingInvite = MutableStateFlow(sp.getString("pending_invite", null))
    /** An invitation link opened but not answered yet; signing in may leave the app in between. */
    val pendingInvite: StateFlow<String?> = _pendingInvite
    fun setPendingInvite(link: String?) {
        sp.edit().putString("pending_invite", link).apply()
        _pendingInvite.value = link
    }

    fun setTheme(v: Int) {
        sp.edit().putInt("theme", v).apply()
        _theme.value = v
    }

    private val _showCompleted = MutableStateFlow(sp.getBoolean("show_completed", false))
    val showCompleted: StateFlow<Boolean> = _showCompleted
    fun setShowCompleted(v: Boolean) {
        sp.edit().putBoolean("show_completed", v).apply()
        _showCompleted.value = v
    }

    var remindersEnabled: Boolean
        get() = sp.getBoolean("reminders", true)
        set(v) = sp.edit().putBoolean("reminders", v).apply()

    /** Minutes, and a long break after every [longBreakEvery] pomos. A goal of 0 is none. */
    data class FocusSettings(
        val pomo: Int = 25,
        val shortBreak: Int = 5,
        val longBreak: Int = 15,
        val longBreakEvery: Int = 4,
        val autoStartBreak: Boolean = true,
        val autoStartPomo: Boolean = false,
        val goalPomos: Int = 4,
        val goalMinutes: Int = 0,
        /** What plays while focusing (see AmbientSound), or "none". */
        val sound: String = "none",
        val soundVolume: Float = 0.5f,
    )

    private val _focusSettings = MutableStateFlow(
        FocusSettings().let { d ->
            FocusSettings(
                sp.getInt("focus_minutes", d.pomo), sp.getInt("break_minutes", d.shortBreak), sp.getInt("long_break_minutes", d.longBreak),
                sp.getInt("long_break_every", d.longBreakEvery), sp.getBoolean("auto_start_break", d.autoStartBreak), sp.getBoolean("auto_start_pomo", d.autoStartPomo),
                sp.getInt("goal_pomos", d.goalPomos), sp.getInt("goal_minutes", d.goalMinutes), sp.getString("focus_sound", d.sound) ?: d.sound, sp.getFloat("focus_volume", d.soundVolume),
            )
        },
    )
    val focusSettings: StateFlow<FocusSettings> = _focusSettings
    fun setFocusSettings(v: FocusSettings) {
        sp.edit().putInt("focus_minutes", v.pomo).putInt("break_minutes", v.shortBreak).putInt("long_break_minutes", v.longBreak)
            .putInt("long_break_every", v.longBreakEvery).putBoolean("auto_start_break", v.autoStartBreak).putBoolean("auto_start_pomo", v.autoStartPomo)
            .putInt("goal_pomos", v.goalPomos).putInt("goal_minutes", v.goalMinutes).putString("focus_sound", v.sound).putFloat("focus_volume", v.soundVolume).apply()
        _focusSettings.value = v
    }

    /** The focus timer and its unsaved records, as JSON (FocusStore). */
    var focusState: String?
        get() = sp.getString("focus_state", null)
        set(v) = sp.edit().putString("focus_state", v).apply()

    /** The hours "Plan my day" fills, in minutes of the day, and the pause between tasks. */
    data class PlanHours(val start: Int, val end: Int, val gap: Int)

    private val _planHours = MutableStateFlow(PlanHours(sp.getInt("plan_start", 540), sp.getInt("plan_end", 1080), sp.getInt("plan_gap", 0)))
    val planHours: StateFlow<PlanHours> = _planHours
    fun setPlanHours(v: PlanHours) {
        sp.edit().putInt("plan_start", v.start).putInt("plan_end", v.end).putInt("plan_gap", v.gap).apply()
        _planHours.value = v
    }

    /** Gemini model for the chat and the planner; empty for the default. */
    var aiModel: String
        get() = sp.getString("ai_model", "") ?: ""
        set(v) = sp.edit().putString("ai_model", v).apply()

    /** "gemini" to chat with Gemini although Hermes is set up. */
    var aiChatWith: String
        get() = sp.getString("ai_chat_with", "") ?: ""
        set(v) = sp.edit().putString("ai_chat_with", v).apply()

    /** Whether the account chats with a Hermes agent, as of the last look at its settings. */
    var hermesOn: Boolean
        get() = sp.getBoolean("hermes_on", false)
        set(v) = sp.edit().putBoolean("hermes_on", v).apply()

    /** Unread chats Hermes started that the user was told about; null before the first look. */
    var knownUnreadChats: Set<Long>?
        get() = sp.getString("known_unread_chats", null)?.let(::parseIds)
        set(v) = sp.edit().putString("known_unread_chats", v?.joinToString(",")).apply()

    /** Install app updates in the background when Android allows it (Settings → About). */
    var autoUpdate: Boolean
        get() = sp.getBoolean("auto_update", true)
        set(v) = sp.edit().putBoolean("auto_update", v).apply()

    var lastUpdateCheck: Long
        get() = sp.getLong("last_update_check", 0)
        set(v) = sp.edit().putLong("last_update_check", v).apply()

    /** versionCode of the last "update available" notification, so each version notifies once. */
    var notifiedUpdate: Int
        get() = sp.getInt("notified_update", 0)
        set(v) = sp.edit().putInt("notified_update", v).apply()

    private fun stringFlow(key: String, default: String): MutableStateFlow<String> =
        MutableStateFlow(sp.getString(key, default) ?: default)

    /** Bottom tabs in order, e.g. "TASKS,MATRIX,CALENDAR,HABITS,PEOPLE" (Settings → Tab Bar). */
    private val _tabs = MutableStateFlow(migrateTabs())
    val tabs: StateFlow<String> = _tabs
    fun setTabs(v: String) { sp.edit().putString("tabs", v).apply(); _tabs.value = v }

    /**
     * Habits and People came later: add them to a tab bar set up before, as
     * far as the 5 tabs allow. The old default makes way for them entirely.
     */
    private fun migrateTabs(): String {
        val stored = sp.getString("tabs", null) ?: return DEFAULT_TABS
        if (sp.getBoolean("tabs_habits_people", false)) return stored
        val next = if (stored == OLD_DEFAULT_TABS) DEFAULT_TABS else {
            val tabs = stored.split(',').map { it.trim() }.filter { it.isNotEmpty() }.toMutableList()
            for (t in listOf("HABITS", "PEOPLE")) if (t !in tabs && tabs.size < 5) tabs += t
            tabs.joinToString(",")
        }
        sp.edit().putString("tabs", next).putBoolean("tabs_habits_people", true).apply()
        return next
    }

    /** Whether the Habits tab shows the weight panel. */
    private val _habitWeightOpen = MutableStateFlow(sp.getBoolean("habit_weight_open", false))
    val habitWeightOpen: StateFlow<Boolean> = _habitWeightOpen
    fun setHabitWeightOpen(v: Boolean) { sp.edit().putBoolean("habit_weight_open", v).apply(); _habitWeightOpen.value = v }

    /** LIST, YEAR, MONTH, WEEK, THREE_DAY or DAY */
    private val _calendarView = stringFlow("calendar_view", "WEEK")
    val calendarView: StateFlow<String> = _calendarView
    fun setCalendarView(v: String) { sp.edit().putString("calendar_view", v).apply(); _calendarView.value = v }

    /**
     * Whether the Week, 3 Day and Day views show the night hours in full.
     * Collapsed by default, like the web app; this phone's own setting.
     */
    private val _calendarExpandNight = MutableStateFlow(sp.getBoolean("calendar_expand_night", false))
    val calendarExpandNight: StateFlow<Boolean> = _calendarExpandNight
    fun setCalendarExpandNight(v: Boolean) { sp.edit().putBoolean("calendar_expand_night", v).apply(); _calendarExpandNight.value = v }

    /** Subscribed calendars hidden from the calendar tab, by subscription id. */
    private val _hiddenCalendars = MutableStateFlow(parseIds(sp.getString("hidden_calendars", "")))
    val hiddenCalendars: StateFlow<Set<Long>> = _hiddenCalendars
    fun setCalendarHidden(id: Long, hidden: Boolean) {
        val next = if (hidden) _hiddenCalendars.value + id else _hiddenCalendars.value - id
        sp.edit().putString("hidden_calendars", next.joinToString(",")).apply()
        _hiddenCalendars.value = next
    }
    private fun parseIds(s: String?): Set<Long> = s.orEmpty().split(',').mapNotNull { it.trim().toLongOrNull() }.toSet()

    /** 0 = from the locale, otherwise java.time.DayOfWeek value (1 Monday … 7 Sunday). */
    private val _weekStart = MutableStateFlow(sp.getInt("week_start", 0))
    val weekStart: StateFlow<Int> = _weekStart
    fun setWeekStart(v: Int) { sp.edit().putInt("week_start", v).apply(); _weekStart.value = v }

    /** Smart lists shown in the drawer (Settings → General). */
    private val _smartLists = MutableStateFlow(sp.getStringSet("smart_lists", null) ?: DEFAULT_SMART_LISTS)
    val smartLists: StateFlow<Set<String>> = _smartLists
    fun setSmartLists(v: Set<String>) { sp.edit().putStringSet("smart_lists", v).apply(); _smartLists.value = v }

    /** View settings shared with the other devices (see [ViewSync]). */
    private val _views = MutableStateFlow(Views(readJson("views") ?: JsonObject(emptyMap())))
    val views: StateFlow<Views> = _views
    fun setViews(v: Views) { sp.edit().putString("views", v.json.toString()).apply(); _views.value = v }

    /** The server's views as of the last sync, to tell local edits from remote ones. */
    var viewsSnapshot: JsonObject?
        get() = readJson("views_snapshot")
        set(v) = sp.edit().putString("views_snapshot", v?.toString()).apply()

    private fun readJson(key: String): JsonObject? =
        sp.getString(key, null)?.let { runCatching { Json.parseToJsonElement(it) as JsonObject }.getOrNull() }

    /** Phone contact suggestions the user ignored in People (see PhoneSuggestion.key). */
    var ignoredPhoneMatches: Set<String>
        get() = sp.getStringSet("ignored_phone_matches", emptySet()) ?: emptySet()
        set(v) = sp.edit().putStringSet("ignored_phone_matches", v).apply()

    /** Ids of reminder alarms currently scheduled, so they can be cancelled. */
    var scheduledReminders: Set<String>
        get() = sp.getStringSet("scheduled_reminders", emptySet()) ?: emptySet()
        set(v) = sp.edit().putStringSet("scheduled_reminders", v).apply()

    companion object {
        val DEFAULT_SMART_LISTS = setOf("TODAY", "INBOX", "TAGS", "COMPLETED", "TRASH")
        const val DEFAULT_TABS = "TASKS,MATRIX,CALENDAR,HABITS,PEOPLE"
        private const val OLD_DEFAULT_TABS = "TASKS,MATRIX,CALENDAR,POMO"
    }

    fun clearAccount() {
        sp.edit()
            .remove("server_url").remove("access_token").remove("refresh_token")
            .remove("username").remove("display_name").remove("last_sync")
            .remove("views").remove("views_snapshot").remove("hidden_calendars")
            .remove("ignored_phone_matches").remove("ai_chat_with").remove("hermes_on").remove("known_unread_chats")
            .apply()
        _views.value = Views()
        _hiddenCalendars.value = emptySet()
        setMode(AccountMode.NONE)
    }

    /** Saved filters from the last sync (JSON, see Repository.savedFilters). */
    var savedFiltersJson: String
        get() = sp.getString("saved_filters", "[]") ?: "[]"
        set(v) = sp.edit().putString("saved_filters", v).apply()

    /** Parent tasks whose subtasks are folded away in lists ("t<local id>"), like the web's collapsed. */
    private val _collapsedTasks = MutableStateFlow(sp.getStringSet("collapsed_tasks", emptySet()) ?: emptySet())
    val collapsedTasks: StateFlow<Set<String>> = _collapsedTasks
    fun setCollapsedTasks(v: Set<String>) { sp.edit().putStringSet("collapsed_tasks", v).apply(); _collapsedTasks.value = v }
}
