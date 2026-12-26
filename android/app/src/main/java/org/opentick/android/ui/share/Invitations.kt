package org.opentick.android.ui.share

import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DoneAll
import androidx.compose.material.icons.outlined.Group
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.opentick.android.data.AccountMode
import org.opentick.android.data.ApiException
import org.opentick.android.data.ApiInvitation
import org.opentick.android.data.ApiUserSettings
import org.opentick.android.data.InvitationPreview
import org.opentick.android.data.notifications
import org.opentick.android.data.parseServerDate
import org.opentick.android.data.patchUserSettings
import org.opentick.android.data.previewInvitation
import org.opentick.android.ui.MainViewModel
import org.opentick.android.ui.components.OtButton
import org.opentick.android.ui.components.PageHeader
import org.opentick.android.ui.habits.HabitsStore.Companion.errorText
import org.opentick.android.ui.settings.FieldRow
import org.opentick.android.ui.settings.Label
import org.opentick.android.ui.settings.Note
import org.opentick.android.ui.settings.SettingsCard
import org.opentick.android.ui.settings.SettingsPage
import org.opentick.android.ui.settings.SwitchRow
import org.opentick.android.ui.share.AlertsPage
import org.opentick.android.ui.share.CollaborateSettings
import org.opentick.android.ui.share.InviteLink
import org.opentick.android.ui.share.JoinDialog
import org.opentick.android.ui.share.permissionLabel
import org.opentick.android.ui.theme.Accent
import org.opentick.android.ui.theme.LocalExtra
import org.opentick.android.ui.theme.PrioHigh
import org.opentick.android.util.splitEmoji

/** The bell: invitations to answer, and what happened in shared lists. */
@Composable
fun AlertsPage(vm: MainViewModel) {
    val p = LocalExtra.current
    val invitations by vm.sharing.invitations.collectAsState()
    val all by vm.sharing.notifications.collectAsState()
    val shown = withoutOpenInvitations(all, invitations)
    var link by remember { mutableStateOf("") }
    LaunchedEffect(Unit) { vm.sharing.refresh() }
    Column(Modifier.fillMaxSize().background(p.page)) {
        PageHeader("Notifications", onBack = vm::back, actions = {
            if (shown.any { !it.read }) IconButton({ vm.attempt { vm.sharing.markRead() } }) { Icon(Icons.Outlined.DoneAll, "Mark all as read", tint = p.icon) }
        })
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).navigationBarsPadding().imePadding()) {
            if (invitations.isNotEmpty()) {
                Label("Invitations")
                SettingsCard { for (inv in invitations) InvitationRow(vm, inv) }
            }
            if (shown.isNotEmpty()) SettingsCard {
                for (n in shown) Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 10.dp)) {
                    Box(Modifier.padding(top = 7.dp).size(7.dp).clip(CircleShape).background(if (n.read) Color.Transparent else Accent))
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text(n.describe(), fontSize = 15.sp, color = if (n.read) p.textSecondary else p.text)
                        parseServerDate(n.created)?.let { Text(DateUtils.getRelativeTimeSpanString(it).toString(), fontSize = 12.sp, color = p.textTertiary) }
                    }
                }
            } else if (invitations.isEmpty()) Note("No notifications")
            Label("Join a list")
            SettingsCard {
                FieldRow("Invitation link", link, "https://…/invite/…", keyboard = KeyboardType.Uri) { link = it }
                OtButton("Open", Modifier.padding(horizontal = 18.dp, vertical = 6.dp), enabled = InviteLink.find(link) != null) {
                    vm.prefs.setPendingInvite(link.trim())
                    link = ""
                }
            }
        }
    }
}

@Composable
private fun InvitationRow(vm: MainViewModel, inv: ApiInvitation) {
    val p = LocalExtra.current
    Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 10.dp)) {
        val list = splitEmoji(inv.projectTitle).second
        Text("${inv.inviter?.shownName.orEmpty()} invited you to \"$list\"", fontSize = 15.sp, color = p.text)
        Text(permissionLabel(inv.permission), fontSize = 12.sp, color = p.textTertiary)
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OtButton("Accept") { vm.attempt { vm.joined(vm.sharing.accept(inv.id), list) } }
            OtButton("Decline", primary = false) { vm.attempt { vm.sharing.decline(inv.id) } }
        }
    }
}

/** Asks whether to join the list an opened invitation link leads to. */
@Composable
fun JoinDialog(vm: MainViewModel, link: InviteLink) {
    val mode by vm.prefs.mode.collectAsState()
    var preview by remember(link) { mutableStateOf<InvitationPreview?>(null) }
    var problem by remember(link) { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun close() = vm.prefs.setPendingInvite(null)
    val signedIn = mode == AccountMode.SERVER
    // One server can have several addresses, so the user's own is asked either way.
    val sameAddress = link.server.trimEnd('/').equals(vm.prefs.serverUrl.trimEnd('/'), true)
    val elsewhere = "This invitation is for an account on ${link.server.substringAfter("://")}. Sign in there to join."
    fun fail(e: Exception) {
        problem = when {
            e !is ApiException || e.status != 404 -> errorText(e)
            sameAddress -> "This invitation is invalid, has expired or was already used."
            else -> elsewhere
        }
    }

    LaunchedEffect(link, signedIn) {
        if (!signedIn) return@LaunchedEffect
        try {
            preview = vm.server { it.previewInvitation(link.token) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            fail(e)
        }
    }
    val list = splitEmoji(preview?.projectTitle.orEmpty()).second
    val p = LocalExtra.current
    AlertDialog(
        onDismissRequest = ::close,
        containerColor = p.card,
        icon = { Icon(Icons.Outlined.Group, null, tint = Accent) },
        title = { Text(if (preview != null) "Join \"$list\"" else "Invitation to a list") },
        text = {
            val about = preview
            Text(
                when {
                    problem != null -> problem!!
                    !signedIn -> elsewhere
                    about == null -> "Loading…"
                    else -> "${about.inviterName} invited you to collaborate on this list. ${permissionLabel(about.permission)}."
                },
                color = if (problem != null) PrioHigh else p.textSecondary,
            )
        },
        confirmButton = {
            if (preview != null) TextButton(enabled = !busy, onClick = {
                busy = true
                scope.launch {
                    try {
                        val id = vm.sharing.claim(link.token)
                        close()
                        vm.joined(id, list)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        fail(e)
                    } finally {
                        busy = false
                    }
                }
            }) { Text("Join list", color = Accent) }
        },
        dismissButton = { TextButton(::close) { Text(if (preview != null) "Decline" else "Close") } },
    )
}

/** Web Settings > Collaborate. The server applies these when someone invites the user and when tasks in shared lists change. */
@Composable
fun CollaborateSettings(vm: MainViewModel) {
    var settings by remember { mutableStateOf<ApiUserSettings?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        try {
            settings = vm.server { it.user() }.settings ?: ApiUserSettings()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = errorText(e)
        }
    }
    fun save(key: String, on: Boolean, next: ApiUserSettings) {
        val before = settings
        settings = next
        vm.attempt {
            try {
                vm.server { it.patchUserSettings(buildJsonObject { put(key, on) }) }
            } catch (e: Exception) {
                settings = before
                throw e
            }
        }
    }
    SettingsPage("Collaborate", vm::back) {
        error?.let { Note(it, error = true) }
        val s = settings ?: return@SettingsPage
        SettingsCard {
            SwitchRow("Accept invitations automatically", "You join a list right away when someone invites you by username. Otherwise the invitation waits for you. Invitations by email always wait.", !s.confirmProjectInvites) {
                save("confirm_project_invites", !it, s.copy(confirmProjectInvites = !it))
            }
        }
        Label("Notify me in shared lists when someone")
        SettingsCard {
            SwitchRow("Completes a task", null, s.notifySharedTaskDone) { save("notify_shared_task_done", it, s.copy(notifySharedTaskDone = it)) }
            SwitchRow("Adds a task", null, s.notifySharedTaskCreated) { save("notify_shared_task_created", it, s.copy(notifySharedTaskCreated = it)) }
            SwitchRow("Deletes a task", null, s.notifySharedTaskDeleted) { save("notify_shared_task_deleted", it, s.copy(notifySharedTaskDeleted = it)) }
        }
    }
}
