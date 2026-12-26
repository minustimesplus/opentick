package org.opentick.android.ui.share

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import org.opentick.android.data.AccountMode
import org.opentick.android.data.Api
import org.opentick.android.data.ApiInvitation
import org.opentick.android.data.ApiNotification
import org.opentick.android.data.Prefs
import org.opentick.android.data.Repository
import org.opentick.android.data.acceptInvitation
import org.opentick.android.data.claimInvitation
import org.opentick.android.data.declineInvitation
import org.opentick.android.data.markNotificationsRead
import org.opentick.android.data.notifications
import org.opentick.android.data.receivedInvitations
import org.opentick.android.ui.share.InviteLink
import org.opentick.android.ui.share.SharingStore
import org.opentick.android.util.splitEmoji

/** An opened invitation link: `<server>/invite/<token>`. */
data class InviteLink(val server: String, val token: String) {
    companion object {
        private val PATTERN = Regex("""(https?://\S+?)/invite/([A-Za-z0-9]+)/?(?=\s|$)""")
        fun find(text: String): InviteLink? = PATTERN.find(text)?.let { InviteLink(it.groupValues[1], it.groupValues[2]) }
    }
}

val PERMISSIONS = listOf(0 to "Can view", 1 to "Can edit", 2 to "Admin")
fun permissionLabel(p: Int) = PERMISSIONS.firstOrNull { it.first == p }?.second ?: "Can view"

private fun JsonObject.text(vararg path: String): String {
    var at: JsonObject = this
    for (key in path.dropLast(1)) at = at[key] as? JsonObject ?: return ""
    return (at[path.last()] as? JsonPrimitive)?.contentOrNull.orEmpty()
}

private fun JsonObject.person(key: String) = text(key, "name").ifBlank { text(key, "username") }

/** What a notification says, in the web app's words. */
fun ApiNotification.describe(): String {
    val n = notification
    val who = n.person("doer")
    val list = splitEmoji(n.text("project", "title")).second
    val task = n.text("task", "title")
    return when (name) {
        "project.invitation" -> "$who invited you to \"$list\""
        "project.shared" -> "$who shared \"$list\" with you"
        "project.invitation.accepted" -> "${n.person("member")} joined \"$list\""
        "task.done" -> "$who completed \"$task\""
        else -> {
            val what = name.removePrefix("task.").removePrefix("project.").replace(Regex("[._]"), " ")
            listOf(who, what, if (task.isEmpty()) "" else "“$task”").filter { it.isNotBlank() }.joinToString(" · ")
        }
    }
}

/** Invitations and notifications the user received (online only). */
class SharingStore(private val api: Api, private val repo: Repository, private val prefs: Prefs) {
    private val _invitations = MutableStateFlow<List<ApiInvitation>>(emptyList())
    val invitations: StateFlow<List<ApiInvitation>> = _invitations
    private val _notifications = MutableStateFlow<List<ApiNotification>>(emptyList())
    val notifications: StateFlow<List<ApiNotification>> = _notifications

    private suspend fun <T> server(block: (Api) -> T): T = withContext(Dispatchers.IO) { block(api) }

    /** Keeps what it had when the server can't be reached. */
    suspend fun refresh() {
        if (prefs.mode.value != AccountMode.SERVER) {
            clear()
            return
        }
        try {
            _invitations.value = server { it.receivedInvitations() }
            _notifications.value = server { it.notifications() }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
    }

    fun clear() {
        _invitations.value = emptyList()
        _notifications.value = emptyList()
    }

    suspend fun markRead() {
        server { it.markNotificationsRead() }
        _notifications.value = server { it.notifications() }
    }

    /** Accepts an invitation and returns the id of its list on the phone. */
    suspend fun accept(id: Long): Long? = joined(server { it.acceptInvitation(id) }).also { drop(id) }

    suspend fun decline(id: Long) {
        server { it.declineInvitation(id) }
        drop(id)
    }

    suspend fun claim(token: String): Long? = joined(server { it.claimInvitation(token) })

    private fun drop(id: Long) {
        _invitations.value = _invitations.value.filter { it.id != id }
    }

    private suspend fun joined(serverId: Long): Long? {
        repo.sync()
        return repo.projectOf(serverId)?.id
    }
}

/** An invitation still waiting for an answer is listed with its buttons, so its notification would only repeat it. */
fun withoutOpenInvitations(notifications: List<ApiNotification>, invitations: List<ApiInvitation>): List<ApiNotification> {
    val open = invitations.map { it.id.toString() }.toSet()
    return notifications.filter { it.name != "project.invitation" || it.notification.text("invitation_id") !in open }
}
