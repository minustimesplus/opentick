package org.opentick.android.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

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
    fun setTheme(v: Int) {
        sp.edit().putInt("theme", v).apply()
        _theme.value = v
    }

    /** Color Series key matching web/src/lib/theme.ts ("default", "sky", "turquoise", …). */
    private val _themeColor = MutableStateFlow(sp.getString("theme_color", "default") ?: "default")
    val themeColor: StateFlow<String> = _themeColor
    fun setThemeColor(v: String) {
        sp.edit().putString("theme_color", v).apply()
        _themeColor.value = v
    }

    /** Whether completed tasks show strikethrough text (Settings → Appearance). */
    private val _completedStrike = MutableStateFlow(sp.getBoolean("completed_strike", false))
    val completedStrike: StateFlow<Boolean> = _completedStrike
    fun setCompletedStrike(v: Boolean) {
        sp.edit().putBoolean("completed_strike", v).apply()
        _completedStrike.value = v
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

    /** Show the dictation microphone in task fields (Settings → General). */
    private val _voiceTasks = MutableStateFlow(sp.getBoolean("voice_tasks", true))
    val voiceTasks: StateFlow<Boolean> = _voiceTasks
    fun setVoiceTasks(v: Boolean) { sp.edit().putBoolean("voice_tasks", v).apply(); _voiceTasks.value = v }

    /** Show the dictation microphone in the Hermes chat (Settings → General), like the web's voiceAi. */
    private val _voiceAi = MutableStateFlow(sp.getBoolean("voice_ai", true))
    val voiceAi: StateFlow<Boolean> = _voiceAi
    fun setVoiceAi(v: Boolean) { sp.edit().putBoolean("voice_ai", v).apply(); _voiceAi.value = v }

    /** Add a new task as soon as its dictation is transcribed (Settings → General). */
    var voiceSendTasks: Boolean
        get() = sp.getBoolean("voice_send_tasks", true)
        set(v) = sp.edit().putBoolean("voice_send_tasks", v).apply()

    /** Send a dictated chat message as soon as it is transcribed (Settings → General), like the web's voiceSendAi. */
    var voiceSendAi: Boolean
        get() = sp.getBoolean("voice_send_ai", true)
        set(v) = sp.edit().putBoolean("voice_send_ai", v).apply()

    /** Whether the server account has a Hermes agent connected (set up on the web), as last seen. */
    private val _hermesReady = MutableStateFlow(sp.getBoolean("hermes_ready", false))
    val hermesReady: StateFlow<Boolean> = _hermesReady
    fun setHermesReady(v: Boolean) {
        if (v == _hermesReady.value) return
        sp.edit().putBoolean("hermes_ready", v).apply()
        _hermesReady.value = v
    }

    /** Unread Hermes conversations already notified about, so each one is only notified once; null before the first look. */
    var notifiedChats: Set<String>?
        get() = sp.getStringSet("notified_chats", null)
        set(v) = sp.edit().putStringSet("notified_chats", v).apply()

    var focusMinutes: Int
        get() = sp.getInt("focus_minutes", 25)
        set(v) = sp.edit().putInt("focus_minutes", v).apply()

    var breakMinutes: Int
        get() = sp.getInt("break_minutes", 5)
        set(v) = sp.edit().putInt("break_minutes", v).apply()

    var longBreakMinutes: Int
        get() = sp.getInt("long_break_minutes", 15)
        set(v) = sp.edit().putInt("long_break_minutes", v).apply()

    var longBreakEvery: Int
        get() = sp.getInt("long_break_every", 4)
        set(v) = sp.edit().putInt("long_break_every", v).apply()

    private val _focusSound = stringFlow("focus_sound", "none")
    val focusSound: StateFlow<String> = _focusSound
    fun setFocusSound(v: String) {
        sp.edit().putString("focus_sound", v).apply()
        _focusSound.value = v
    }

    private val _focusSoundVolume = MutableStateFlow(sp.getFloat("focus_sound_volume", 0.45f))
    val focusSoundVolume: StateFlow<Float> = _focusSoundVolume
    fun setFocusSoundVolume(v: Float) {
        val clamped = v.coerceIn(0f, 1f)
        sp.edit().putFloat("focus_sound_volume", clamped).apply()
        _focusSoundVolume.value = clamped
    }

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

    /** A shared LinkedIn profile URL waiting for login or 2FA restoration. */
    var pendingLinkedinUrl: String?
        get() = sp.getString("pending_linkedin_url", null)
        set(v) = sp.edit().putString("pending_linkedin_url", v).apply()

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
            .remove("ignored_phone_matches").remove("pending_linkedin_url")
            .remove("hermes_ready").remove("notified_chats")
            .apply()
        _hermesReady.value = false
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
