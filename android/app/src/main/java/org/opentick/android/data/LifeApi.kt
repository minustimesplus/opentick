package org.opentick.android.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

// API shapes of Habits, weights and People, the features the web app shows
// under Habits and People. They live on the server only; the app reads and
// writes them online, like the kanban board and subscribed calendars.

@Serializable
data class ApiHabit(
    val id: Long = 0,
    val title: String = "",
    val icon: String = "",
    @SerialName("hex_color") val hexColor: String = "",
    /** daily or weekdays */
    val frequency: String = "daily",
    /** Bit 0 is Sunday, bit 6 Saturday. */
    val weekdays: Int = 127,
    val goal: Int = 1,
    val unit: String = "",
    val archived: Boolean = false,
    @SerialName("tracks_weight") val tracksWeight: Boolean = false,
    val position: Double = 0.0,
    @SerialName("today_value") val todayValue: Int = 0,
    @SerialName("current_streak") val currentStreak: Int = 0,
    @SerialName("recent_checkins") val recentCheckins: List<ApiHabitCheckin>? = null,
)

@Serializable
data class ApiHabitCheckin(
    val date: String = "",
    val value: Int = 0,
)

@Serializable
data class ApiHabitStats(
    @SerialName("current_streak") val currentStreak: Int = 0,
    @SerialName("longest_streak") val longestStreak: Int = 0,
    @SerialName("completed_days") val completedDays: Int = 0,
    @SerialName("due_days") val dueDays: Int = 0,
    @SerialName("completion_rate") val completionRate: Double = 0.0,
    @SerialName("total_checkins") val totalCheckins: Int = 0,
    @SerialName("total_value") val totalValue: Int = 0,
    val month: String = "",
    val days: List<ApiHabitStatsDay>? = null,
)

@Serializable
data class ApiHabitStatsDay(
    val date: String = "",
    val value: Int = 0,
    val due: Boolean = false,
    val completed: Boolean = false,
)

/** A day's body weight in kg. */
@Serializable
data class ApiWeight(
    val date: String = "",
    val weight: Double = 0.0,
)

/** A contact as the People list shows it. */
@Serializable
data class ApiContactRow(
    val id: Long = 0,
    val name: String = "",
    val headline: String = "",
    val company: String = "",
    val title: String = "",
    val location: String = "",
    val email: String = "",
    val phone: String = "",
    @SerialName("linkedin_url") val linkedinUrl: String = "",
    val birthday: String = "",
    @SerialName("has_photo") val hasPhoto: Boolean = false,
    @SerialName("tag_ids") val tagIds: List<Long>? = null,
    @SerialName("group_ids") val groupIds: List<Long>? = null,
    val schools: List<String>? = null,
    @SerialName("search_text") val searchText: String = "",
    val updated: String = "",
)

@Serializable
data class ApiContactGroup(
    val id: Long = 0,
    val name: String = "",
    @SerialName("hex_color") val hexColor: String = "",
    val description: String = "",
    val members: Long = 0,
)

@Serializable
data class ApiContactTag(
    val id: Long = 0,
    val name: String = "",
    @SerialName("hex_color") val hexColor: String = "",
    val contacts: Long = 0,
)

@Serializable
data class ApiContactOverview(
    val contacts: List<ApiContactRow>? = null,
    val groups: List<ApiContactGroup>? = null,
    val tags: List<ApiContactTag>? = null,
)

@Serializable
data class ApiContactExperience(
    val id: Long = 0,
    val company: String = "",
    val title: String = "",
    val location: String = "",
    @SerialName("start_date") val startDate: String = "",
    @SerialName("end_date") val endDate: String = "",
    val description: String = "",
)

@Serializable
data class ApiContactEducation(
    val id: Long = 0,
    val school: String = "",
    val degree: String = "",
    @SerialName("field_of_study") val fieldOfStudy: String = "",
    @SerialName("start_year") val startYear: String = "",
    @SerialName("end_year") val endYear: String = "",
)

@Serializable
data class ApiContactNote(
    val id: Long = 0,
    val body: String = "",
    val created: String = "",
    val updated: String = "",
)

/** A contact with its history and notes. */
@Serializable
data class ApiContact(
    val id: Long = 0,
    val name: String = "",
    @SerialName("full_name") val fullName: String = "",
    val headline: String = "",
    val company: String = "",
    val title: String = "",
    val location: String = "",
    val email: String = "",
    val phone: String = "",
    @SerialName("linkedin_url") val linkedinUrl: String = "",
    val birthday: String = "",
    val about: String = "",
    val source: String = "",
    @SerialName("locked_fields") val lockedFields: List<String>? = null,
    @SerialName("has_photo") val hasPhoto: Boolean = false,
    val experiences: List<ApiContactExperience>? = null,
    val educations: List<ApiContactEducation>? = null,
    val notes: List<ApiContactNote>? = null,
    @SerialName("tag_ids") val tagIds: List<Long>? = null,
    @SerialName("group_ids") val groupIds: List<Long>? = null,
    val updated: String = "",
) {
    /** The value of an editable field by its API name. */
    fun field(key: String): String = when (key) {
        "full_name" -> fullName
        "headline" -> headline
        "company" -> company
        "title" -> title
        "location" -> location
        "email" -> email
        "phone" -> phone
        "linkedin_url" -> linkedinUrl
        "birthday" -> birthday
        "about" -> about
        else -> ""
    }

    /** What the list shows, after reading or editing the full contact. */
    fun toRow(): ApiContactRow = ApiContactRow(
        id = id, name = name, headline = headline, company = company, title = title, location = location,
        email = email, phone = phone, linkedinUrl = linkedinUrl, birthday = birthday, hasPhoto = hasPhoto,
        tagIds = tagIds.orEmpty(), groupIds = groupIds.orEmpty(),
        schools = educations.orEmpty().map { it.school }.filter { it.isNotBlank() }.distinct(),
        searchText = (listOf(about) + educations.orEmpty().flatMap { listOf(it.degree, it.fieldOfStudy) } +
            experiences.orEmpty().flatMap { listOf(it.company, it.title) } +
            notes.orEmpty().map { it.body }).filter { it.isNotBlank() }.joinToString(" "),
        updated = updated,
    )
}

@Serializable
data class ApiLinkedinMatch(
    @SerialName("contact_id") val contactId: Long = 0,
    val name: String = "",
    @SerialName("linkedin_url") val linkedinUrl: String = "",
    @SerialName("has_experience") val hasExperience: Boolean = false,
    @SerialName("has_education") val hasEducation: Boolean = false,
)

@Serializable
data class ApiLinkedinOutcome(
    @SerialName("contact_id") val contactId: Long = 0,
    val created: Boolean = false,
    val status: String = "",
    val experiences: Int = 0,
    val educations: Int = 0,
    @SerialName("experiences_written") val experiencesWritten: Boolean = false,
    @SerialName("educations_written") val educationsWritten: Boolean = false,
    @SerialName("photo_saved") val photoSaved: Boolean = false,
)

@Serializable
data class ApiLinkedinPreview(
    val previous: ApiContact? = null,
    val contact: ApiContact = ApiContact(),
    val outcome: ApiLinkedinOutcome = ApiLinkedinOutcome(),
)

@Serializable
data class ApiLinkedinQueue(
    val total: Int = 0,
)

@Serializable
data class ApiLinkedinCsvResult(
    val created: Int = 0,
    val updated: Int = 0,
    val skipped: Int = 0,
)

// ─── Countdowns ────────────────────────────────────────────────────────

@Serializable
data class ApiCountdown(
    val id: Long = 0,
    val title: String = "",
    val date: String = "",
    val type: String = "countdown",
    @SerialName("repeat_yearly") val repeatYearly: Boolean = false,
    val icon: String = "",
    @SerialName("hex_color") val hexColor: String = "",
    val created: String = "",
    val updated: String = "",
)

// ─── User statistics & achievement score ───────────────────────────────

@Serializable
data class ApiStatsBucket(
    val date: String = "",
    val count: Long = 0,
)

@Serializable
data class ApiStatsProject(
    @SerialName("project_id") val projectId: Long = 0,
    val title: String = "",
    @SerialName("hex_color") val hexColor: String = "",
    val count: Long = 0,
)

@Serializable
data class ApiStatsCompletionRate(
    @SerialName("on_time") val onTime: Long = 0,
    val late: Long = 0,
    @SerialName("no_due_date") val noDueDate: Long = 0,
    val rate: Double = 0.0,
)

@Serializable
data class ApiStatsScore(
    val score: Long = 0,
    val level: Long = 1,
    @SerialName("level_score") val levelScore: Long = 0,
    @SerialName("next_level_score") val nextLevelScore: Long = 50,
    @SerialName("completion_points") val completionPoints: Long = 0,
    @SerialName("on_time_points") val onTimePoints: Long = 0,
    @SerialName("late_penalty") val latePenalty: Long = 0,
    @SerialName("overdue_penalty") val overduePenalty: Long = 0,
)

@Serializable
data class ApiUserStatistics(
    val timezone: String = "",
    @SerialName("total_completed") val totalCompleted: Long = 0,
    @SerialName("completed_today") val completedToday: Long = 0,
    @SerialName("open_overdue") val openOverdue: Long = 0,
    val daily: List<ApiStatsBucket> = emptyList(),
    val weekly: List<ApiStatsBucket> = emptyList(),
    val monthly: List<ApiStatsBucket> = emptyList(),
    @SerialName("completion_rate") val completionRate: ApiStatsCompletionRate = ApiStatsCompletionRate(),
    val projects: List<ApiStatsProject> = emptyList(),
    val score: ApiStatsScore = ApiStatsScore(),
)

// ─── Focus / Pomodoro sessions ─────────────────────────────────────────

@Serializable
data class ApiFocusSession(
    val id: Long = 0,
    @SerialName("task_id") val taskId: Long = 0,
    val type: String = "pomo",
    @SerialName("start_time") val startTime: String = "",
    @SerialName("end_time") val endTime: String = "",
    val duration: Long = 0,
    val note: String = "",
    val created: String = "",
    val updated: String = "",
)

@Serializable
data class ApiFocusDay(
    val date: String = "",
    val pomos: Long = 0,
    @SerialName("focus_minutes") val focusMinutes: Long = 0,
)

@Serializable
data class ApiFocusStats(
    @SerialName("today_pomos") val todayPomos: Long = 0,
    @SerialName("today_focus_minutes") val todayFocusMinutes: Long = 0,
    @SerialName("total_pomos") val totalPomos: Long = 0,
    @SerialName("total_focus_minutes") val totalFocusMinutes: Long = 0,
    val history: List<ApiFocusDay> = emptyList(),
)
