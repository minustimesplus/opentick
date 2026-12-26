package org.opentick.android.data

import android.content.Context
import java.net.URLEncoder
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

// Requests and shapes of the features that live on the server only: the Hermes
// chat, countdowns, statistics, focus sessions, sharing, filters and MCP tokens.

private fun enc(v: String) = URLEncoder.encode(v, "UTF-8").replace("+", "%20")

private inline fun <reified T> Api.request(method: String, path: String, body: JsonElement? = null): T =
    json.decodeFromString(send(method, path, body, method == "PATCH"))

// ─── Hermes chat ──────────────────────────────────────────────────────

@Serializable
data class AgentChat(
    val id: Long = 0,
    @SerialName("run_id") val runId: String = "",
    val title: String = "",
    /** Hermes started it and the user has not opened it yet. */
    val unread: Boolean = false,
    val updated: String = "",
)

@Serializable
data class AgentChatMessage(val role: String = "", val text: String = "")

@Serializable
data class AgentChatWithMessages(
    val id: Long = 0,
    @SerialName("run_id") val runId: String = "",
    val title: String = "",
    /** Whether the last message is still being answered. */
    val running: Boolean = false,
    val messages: List<AgentChatMessage>? = null,
)

/** One step of an answer: text, tool, approval, approval_settled, done, stopped or error. */
@Serializable
data class ChatEvent(
    val type: String = "",
    val text: String = "",
    val id: String = "",
    val tool: String = "",
    val state: String = "",
    val arguments: JsonElement? = null,
    val detail: String = "",
)

fun Api.startChatRun(message: String, chatId: Long?, timezone: String): AgentChat = request(
    "POST", "/agents/chat/runs",
    buildJsonObject {
        put("message", message)
        if (chatId != null) put("session_id", chatId)
        put("timezone", timezone)
    },
)

fun Api.chatEvents(runId: String): Flow<ChatEvent> =
    events("/agents/chat/runs/${enc(runId)}/events").mapNotNull { runCatching { json.decodeFromString<ChatEvent>(it) }.getOrNull() }

fun Api.answerApproval(runId: String, id: String, approve: Boolean) {
    send("POST", "/agents/chat/runs/${enc(runId)}/approval", buildJsonObject { put("id", id); put("approve", approve) }, false)
}

fun Api.stopChatRun(runId: String) {
    send("POST", "/agents/chat/runs/${enc(runId)}/stop", null, false)
}

fun Api.chats(): List<AgentChat> = getAll("/agents/chat/sessions", maxPages = 2)
fun Api.chat(id: Long): AgentChatWithMessages = request("GET", "/agents/chat/sessions/$id")
fun Api.deleteChat(id: Long) { send("DELETE", "/agents/chat/sessions/$id", null, false) }

/** The server tries the connection before it saves it. An empty [url] removes it. */
fun Api.saveHermes(url: String, enabled: Boolean, key: String?, watchMail: Boolean?): AgentConfig = request(
    "PUT", "/agents/chat/config",
    buildJsonObject {
        put("url", url)
        put("enabled", enabled)
        if (key != null) put("key", key)
        if (watchMail != null) put("watch_mail", watchMail)
    },
)

// ─── Other agents ─────────────────────────────────────────────────────

/** Saves the Claude, Instinct and mail settings. [token] is only sent when it changes. */
fun Api.saveAgentConfig(c: AgentConfig, token: String?): AgentConfig = request(
    "PUT", "/agents/config",
    buildJsonObject {
        put("claude_fire_url", c.claudeFireUrl)
        if (token != null) put("claude_token", token)
        put("instinct_email", c.instinctEmail)
        put("system_prompt", c.systemPrompt)
        put("inbound_senders", c.inboundSenders)
        put("inbound_project_id", c.inboundProjectId)
    },
)

fun Api.rotateInboundAddress(): AgentConfig = request("POST", "/agents/inbound-address")

@Serializable
data class ProjectAgentSettings(
    @SerialName("project_id") val projectId: Long = 0,
    /** Context sent with every task of the list, e.g. the language to write in. */
    @SerialName("ai_context") val aiContext: String = "",
    /** Every new task in the list goes to this agent; empty for none. */
    val agent: String = "",
)

fun Api.projectAgentSettings(): List<ProjectAgentSettings> = getAll("/agents/projects")

fun Api.saveProjectAgentSettings(projectId: Long, aiContext: String, agent: String) {
    send("PUT", "/projects/$projectId/agent-settings", buildJsonObject { put("ai_context", aiContext); put("agent", agent) }, false)
}

fun Api.agentDispatches(taskId: Long): List<AgentDispatch> = getAll("/tasks/$taskId/agent-dispatches", maxPages = 2)

@Serializable
data class ApiToken(
    val id: Long = 0,
    val title: String = "",
    /** Only in the response that created it. */
    val token: String = "",
    val permissions: Map<String, List<String>>? = null,
    @SerialName("expires_at") val expiresAt: String = "",
)

@Serializable
data class McpPresets(
    @SerialName("read_only") val readOnly: JsonObject = JsonObject(emptyMap()),
    val typed: JsonObject = JsonObject(emptyMap()),
    val full: JsonObject = JsonObject(emptyMap()),
)

@Serializable
data class McpInfo(
    val endpoint: String = "",
    /** Permissions MCP tools can use: group → permission → route. */
    val routes: Map<String, JsonObject>? = null,
    val presets: McpPresets = McpPresets(),
) {
    /** Resolves a preset against [routes]; group `*` and permission `*` stand for all of them. */
    fun permissions(preset: JsonObject): Map<String, List<String>> {
        val all = routes.orEmpty()
        val out = LinkedHashMap<String, List<String>>()
        for ((group, wanted) in preset) {
            for (target in if (group == "*") all.keys else setOf(group)) {
                val available = all[target]?.keys.orEmpty()
                val picked = if (wanted is JsonArray) {
                    val names = wanted.mapNotNull { (it as? JsonPrimitive)?.content }
                    available.filter { it in names }
                } else if ((wanted as? JsonPrimitive)?.content == "*") available.toList() else emptyList()
                if (picked.isNotEmpty()) out[target] = (out[target].orEmpty() + picked).distinct()
            }
        }
        out["mcp"] = listOf("access")
        return out
    }
}

fun Api.mcpInfo(): McpInfo = request("GET", "/mcp/info")
fun Api.tokens(): List<ApiToken> = getAll("/tokens")

fun Api.createToken(title: String, permissions: Map<String, List<String>>, expiresAt: Long): ApiToken = request(
    "POST", "/tokens",
    buildJsonObject {
        put("title", title)
        putJsonObject("permissions") { for ((k, v) in permissions) put(k, JsonArray(v.map(::JsonPrimitive))) }
        put("expires_at", formatServerDate(expiresAt))
    },
)

fun Api.deleteToken(id: Long) { send("DELETE", "/tokens/$id", null, false) }

// ─── Countdowns ───────────────────────────────────────────────────────

@Serializable
data class ApiCountdown(
    val id: Long = 0,
    val title: String = "",
    /** Midnight UTC of the counted date; only its UTC calendar date matters. */
    val date: String = "",
    /** countdown, anniversary or birthday */
    val type: String = "countdown",
    @SerialName("repeat_yearly") val repeatYearly: Boolean = false,
    val icon: String = "",
    @SerialName("hex_color") val hexColor: String = "",
)

fun Api.countdowns(): List<ApiCountdown> = getAll("/countdowns")

fun Api.saveCountdown(c: ApiCountdown): ApiCountdown {
    val body = buildJsonObject {
        put("title", c.title)
        put("date", c.date)
        put("type", c.type)
        put("repeat_yearly", c.repeatYearly)
        put("icon", c.icon)
        put("hex_color", c.hexColor)
    }
    return if (c.id == 0L) request("POST", "/countdowns", body) else request("PATCH", "/countdowns/${c.id}", body)
}

fun Api.deleteCountdown(id: Long) { send("DELETE", "/countdowns/$id", null, false) }

// ─── Statistics ───────────────────────────────────────────────────────

@Serializable
data class StatsBucket(val date: String = "", val count: Int = 0)

@Serializable
data class StatsProject(
    @SerialName("project_id") val projectId: Long = 0,
    val title: String = "",
    @SerialName("hex_color") val hexColor: String = "",
    val count: Int = 0,
)

@Serializable
data class CompletionRate(
    @SerialName("on_time") val onTime: Int = 0,
    val late: Int = 0,
    @SerialName("no_due_date") val noDueDate: Int = 0,
    /** Of the tasks with a due date, 0 to 1. */
    val rate: Double = 0.0,
)

@Serializable
data class StatsScore(
    val score: Int = 0,
    val level: Int = 1,
    @SerialName("level_score") val levelScore: Int = 0,
    @SerialName("next_level_score") val nextLevelScore: Int = 0,
    @SerialName("completion_points") val completionPoints: Int = 0,
    @SerialName("on_time_points") val onTimePoints: Int = 0,
    @SerialName("late_penalty") val latePenalty: Int = 0,
    @SerialName("overdue_penalty") val overduePenalty: Int = 0,
)

@Serializable
data class UserStatistics(
    @SerialName("total_completed") val totalCompleted: Int = 0,
    @SerialName("completed_today") val completedToday: Int = 0,
    @SerialName("open_overdue") val openOverdue: Int = 0,
    val daily: List<StatsBucket>? = null,
    val weekly: List<StatsBucket>? = null,
    val monthly: List<StatsBucket>? = null,
    @SerialName("completion_rate") val completionRate: CompletionRate = CompletionRate(),
    val projects: List<StatsProject>? = null,
    val score: StatsScore = StatsScore(),
)

/** [weekStart] is 0 for Sunday, 1 for Monday. */
fun Api.statistics(timezone: String, weekStart: Int): UserStatistics =
    request("GET", "/user/statistics?timezone=${enc(timezone)}&week_start=$weekStart&days=30&weeks=12&months=12")

// ─── Focus sessions ───────────────────────────────────────────────────

@Serializable
data class FocusSession(
    val id: Long = 0,
    /** 0 when the session is not linked to a task. */
    @SerialName("task_id") val taskId: Long = 0,
    /** pomo or stopwatch */
    val type: String = "pomo",
    @SerialName("start_time") val startTime: String = "",
    @SerialName("end_time") val endTime: String = "",
    /** Focused seconds, without pauses. */
    val duration: Long = 0,
    val note: String = "",
)

@Serializable
data class FocusDay(val date: String = "", val pomos: Int = 0, @SerialName("focus_minutes") val focusMinutes: Int = 0)

@Serializable
data class FocusStats(
    @SerialName("today_pomos") val todayPomos: Int = 0,
    @SerialName("today_focus_minutes") val todayFocusMinutes: Int = 0,
    @SerialName("total_pomos") val totalPomos: Int = 0,
    @SerialName("total_focus_minutes") val totalFocusMinutes: Int = 0,
    /** Oldest first, ending with today. */
    val history: List<FocusDay>? = null,
)

fun Api.focusSessions(from: Long): List<FocusSession> =
    getAll("/focus-sessions", "from=${enc((formatServerDate(from) as JsonPrimitive).content)}", maxPages = 4)

fun Api.focusStats(days: Int, timezone: String): FocusStats = request("GET", "/focus-sessions/stats?days=$days&timezone=${enc(timezone)}")

fun Api.createFocusSession(s: FocusSession): FocusSession = request(
    "POST", "/focus-sessions",
    buildJsonObject {
        put("task_id", s.taskId)
        put("type", s.type)
        put("start_time", s.startTime)
        put("end_time", s.endTime)
        put("duration", s.duration)
        if (s.note.isNotEmpty()) put("note", s.note)
    },
)

fun Api.setFocusNote(id: Long, note: String): FocusSession = request("PATCH", "/focus-sessions/$id", buildJsonObject { put("note", note) })
fun Api.setFocusSpan(id: Long, end: String, duration: Long): FocusSession =
    request("PATCH", "/focus-sessions/$id", buildJsonObject { put("end_time", end); put("duration", duration) })
/** The sessions of one task. */
fun Api.focusSessionsOf(taskId: Long): List<FocusSession> = getAll("/focus-sessions", "task_id=$taskId", maxPages = 10)
fun Api.deleteFocusSession(id: Long) { send("DELETE", "/focus-sessions/$id", null, false) }

// ─── Saved filters ────────────────────────────────────────────────────

@Serializable
data class FilterQuery(val filter: String = "")

@Serializable
data class ApiFilter(val id: Long = 0, val title: String = "", val filters: FilterQuery = FilterQuery())

fun Api.filter(id: Long): ApiFilter = request("GET", "/filters/$id")

fun Api.saveFilter(id: Long?, title: String, filter: String): ApiFilter {
    val body = buildJsonObject {
        put("title", title)
        putJsonObject("filters") { put("filter", filter); put("filter_include_nulls", false) }
    }
    return if (id == null) request("POST", "/filters", body) else request("PUT", "/filters/$id", body)
}

fun Api.deleteFilter(id: Long) { send("DELETE", "/filters/$id", null, false) }

// ─── Sharing ──────────────────────────────────────────────────────────

/** Permissions on a list: 0 read, 1 write, 2 manage. */
@Serializable
data class ApiMember(val id: Long = 0, val username: String = "", val name: String = "", val permission: Int = 0) {
    val shownName get() = name.ifBlank { username }
}

@Serializable
data class ApiInvitation(
    val id: Long = 0,
    @SerialName("project_id") val projectId: Long = 0,
    /** user, email or link */
    val kind: String = "user",
    val permission: Int = 0,
    val email: String = "",
    val uses: Int = 0,
    /** accepted: the user joined right away, nothing is pending. */
    val status: String = "pending",
    val invitee: ApiMember? = null,
    val inviter: ApiMember? = null,
    /** Set on invitations the current user received. */
    @SerialName("project_title") val projectTitle: String = "",
    @SerialName("invite_url") val inviteUrl: String = "",
)

@Serializable
data class InvitationPreview(
    @SerialName("project_title") val projectTitle: String = "",
    @SerialName("inviter_name") val inviterName: String = "",
    val permission: Int = 0,
)

const val ERR_ALREADY_HAS_ACCESS = 7002
const val ERR_INVITATION_EXISTS = 24002

fun Api.members(projectId: Long): List<ApiMember> = getAll("/projects/$projectId/users", maxPages = 5)

@Serializable
private data class ProjectOwner(val owner: ApiMember? = null)

/** Who made a list; not one of its [members]. */
fun Api.projectOwner(projectId: Long): ApiMember? = request<ProjectOwner>("GET", "/projects/$projectId").owner
fun Api.invitations(projectId: Long): List<ApiInvitation> = getAll("/projects/$projectId/invitations", maxPages = 5)

/** Invites an email address or a username, or makes a join link when [who] is null. */
fun Api.invite(projectId: Long, who: String?, permission: Int): ApiInvitation = request(
    "POST", "/projects/$projectId/invitations",
    buildJsonObject {
        when {
            who == null -> put("link", true)
            '@' in who.drop(1) -> put("email", who)
            else -> put("username", who.removePrefix("@"))
        }
        put("permission", permission)
    },
)

fun Api.revokeInvitation(projectId: Long, id: Long) { send("DELETE", "/projects/$projectId/invitations/$id", null, false) }

fun Api.setMemberPermission(projectId: Long, username: String, permission: Int) {
    send("PUT", "/projects/$projectId/users/${enc(username)}", buildJsonObject { put("permission", permission) }, false)
}

fun Api.removeMember(projectId: Long, username: String) { send("DELETE", "/projects/$projectId/users/${enc(username)}", null, false) }

// ─── Subscribed calendars ─────────────────────────────────────────────

fun Api.saveSubscription(id: Long?, title: String, url: String, hexColor: String): ApiCalendarSubscription {
    val body = buildJsonObject {
        put("title", title)
        put("url", url)
        put("hex_color", hexColor)
    }
    return if (id == null) request("POST", "/calendar-subscriptions", body) else request("PATCH", "/calendar-subscriptions/$id", body)
}

fun Api.deleteSubscription(id: Long) { send("DELETE", "/calendar-subscriptions/$id", null, false) }

// ─── Settings kept on the server ──────────────────────────────────────

fun Api.patchUserSettings(patch: JsonObject) { send("PATCH", "/user/settings/general", patch, true) }

// ─── Invitations the user received ────────────────────────────────────

@Serializable
private data class JoinedProject(@SerialName("project_id") val projectId: Long = 0)

fun Api.receivedInvitations(): List<ApiInvitation> = request("GET", "/project-invitations")

/** These return the server id of the list joined. */
fun Api.acceptInvitation(id: Long): Long = request<JoinedProject>("POST", "/project-invitations/$id/accept").projectId
fun Api.claimInvitation(token: String): Long =
    request<JoinedProject>("POST", "/project-invitations/claim", buildJsonObject { put("token", token) }).projectId

fun Api.declineInvitation(id: Long) { send("DELETE", "/project-invitations/$id", null, false) }

fun Api.previewInvitation(token: String): InvitationPreview =
    request("POST", "/project-invitations/preview", buildJsonObject { put("token", token) })

/** Tasks completed or given up in a period, also ones the phone no longer keeps. */
fun Api.closedTasks(from: Long, to: Long): List<ApiTask> {
    fun date(ms: Long) = (formatServerDate(ms) as JsonPrimitive).content
    return tasks("done = true && done_at >= \"${date(from)}\" && done_at < \"${date(to)}\"", maxPages = 10)
}

// ─── Notifications ────────────────────────────────────────────────────

@Serializable
data class ApiNotification(
    val id: Long = 0,
    /** What happened, e.g. task.done; [notification] holds who and what. */
    val name: String = "",
    val notification: JsonObject = JsonObject(emptyMap()),
    @SerialName("read_at") val readAt: String? = null,
    val created: String = "",
) {
    val read get() = parseServerDate(readAt) != null
}

fun Api.notifications(): List<ApiNotification> = getAll("/notifications", maxPages = 1)
fun Api.markNotificationsRead() { send("POST", "/notifications", null, false) }

// ─── Folders and the order of lists ───────────────────────────────────

/** Puts a list in a folder (another list), or at the top level for 0. */
fun Api.setParentProject(projectId: Long, parent: Long) {
    send("PATCH", "/projects/$projectId", buildJsonObject { put("parent_project_id", parent) }, true)
}

fun Api.setProjectPosition(projectId: Long, position: Double) {
    send("PATCH", "/projects/$projectId", buildJsonObject { put("position", position) }, true)
}

// ─── Archived lists ───────────────────────────────────────────────────

fun Api.archivedProjects(): List<ApiProject> = getAll<ApiProject>("/projects", "is_archived=true").filter { it.isArchived }

fun Api.setArchived(projectId: Long, archived: Boolean) {
    send("PATCH", "/projects/$projectId", buildJsonObject { put("is_archived", archived) }, true)
}
