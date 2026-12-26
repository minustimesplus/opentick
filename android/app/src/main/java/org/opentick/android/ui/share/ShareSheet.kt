package org.opentick.android.ui.share

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Email
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.IOException
import kotlin.math.min
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.opentick.android.data.ApiException
import org.opentick.android.data.ApiInvitation
import org.opentick.android.data.ApiMember
import org.opentick.android.data.ERR_ALREADY_HAS_ACCESS
import org.opentick.android.data.ERR_INVITATION_EXISTS
import org.opentick.android.data.ProjectEntity
import org.opentick.android.data.filter
import org.opentick.android.data.invitations
import org.opentick.android.data.invite
import org.opentick.android.data.members
import org.opentick.android.data.projectOwner
import org.opentick.android.data.removeMember
import org.opentick.android.data.revokeInvitation
import org.opentick.android.data.setMemberPermission
import org.opentick.android.ui.MainViewModel
import org.opentick.android.ui.components.Avatar
import org.opentick.android.ui.components.EditSheet
import org.opentick.android.ui.components.OtButton
import org.opentick.android.ui.habits.HabitsStore.Companion.errorText
import org.opentick.android.ui.settings.Label
import org.opentick.android.ui.settings.Note
import org.opentick.android.ui.settings.SelectRow
import org.opentick.android.ui.share.ShareSheet
import org.opentick.android.ui.share.permissionLabel
import org.opentick.android.ui.theme.Accent
import org.opentick.android.ui.theme.LocalExtra
import org.opentick.android.ui.theme.PrioHigh
import org.opentick.android.util.splitEmoji

private val PERMISSION_OPTIONS = PERMISSIONS

private fun inviteError(e: Exception, who: String): String = when {
    e is ApiException && e.code == ERR_INVITATION_EXISTS -> "This person already has a pending invitation."
    e is ApiException && e.code == ERR_ALREADY_HAS_ACCESS -> "This person already has access to this list."
    e is ApiException && e.status == 404 -> "No user named \"$who\""
    else -> errorText(e)
}

/** Who a list is shared with: invite people, change what they may do, and a link anyone can join with. */
@Composable
fun ShareSheet(vm: MainViewModel, list: ProjectEntity, onDismiss: () -> Unit) {
    val p = LocalExtra.current
    val scope = rememberCoroutineScope()
    var members by remember { mutableStateOf<List<ApiMember>>(emptyList()) }
    var invitations by remember { mutableStateOf<List<ApiInvitation>>(emptyList()) }
    var owner by remember { mutableStateOf<ApiMember?>(null) }
    var loading by remember { mutableStateOf(true) }
    var canManage by remember { mutableStateOf(true) }
    var query by remember { mutableStateOf("") }
    var permission by remember { mutableIntStateOf(1) }
    var linkPermission by remember { mutableIntStateOf(1) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    // The link of an email invitation just sent, to pass on by hand if the mail doesn't arrive.
    var sent by remember { mutableStateOf<ApiInvitation?>(null) }

    suspend fun load(id: Long) {
        owner = vm.server { it.projectOwner(id) }
        members = vm.server { it.members(id) }
        try {
            invitations = vm.server { it.invitations(id) }
        } catch (e: ApiException) {
            // Only admins of the list may see and send invitations.
            if (e.status == 403) canManage = false else throw e
        }
    }

    fun run(who: String = "", block: suspend (Long) -> Unit) {
        scope.launch {
            busy = true
            error = null
            try {
                block(vm.repo.getProject(list.id)?.serverId ?: throw IOException("offline"))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = inviteError(e, who)
            } finally {
                busy = false
                loading = false
            }
        }
    }

    fun invite() {
        val who = query.trim()
        if (who.isEmpty() || busy) return
        sent = null
        run(who) { id ->
            val res = vm.server { it.invite(id, who, permission) }
            query = ""
            val name = res.email.ifBlank { res.invitee?.shownName ?: who }
            vm.message.value = if (res.status == "accepted") "$name can now access this list" else "Invitation sent to $name"
            if (res.status != "accepted" && res.kind == "email" && res.inviteUrl.isNotBlank()) sent = res
            load(id)
        }
    }

    LaunchedEffect(list.id) { run { load(it) } }

    EditSheet("Share \"${splitEmoji(list.title).second}\"", onDismiss) {
        if (canManage) {
            Row(Modifier.padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    query, { query = it }, Modifier.weight(1f), placeholder = { Text("Username or email") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Email, imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { invite() }),
                )
                Spacer(Modifier.width(10.dp))
                OtButton("Invite", enabled = query.isNotBlank() && !busy) { invite() }
            }
            SelectRow("They can", permission, PERMISSION_OPTIONS) { permission = it }
        } else {
            Note("Only list admins can change who this list is shared with.")
        }
        error?.let { Note(it, error = true) }
        sent?.let {
            Note("If the email doesn't arrive, send them this link:")
            LinkRow(vm, it.inviteUrl)
        }
        if (loading) CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally).padding(16.dp).size(24.dp), color = Accent, strokeWidth = 2.dp)
        owner?.let { Person(it.shownName + if (it.username == vm.prefs.username) " (you)" else "", "@${it.username}") { Text("Owner", fontSize = 13.sp, color = p.textTertiary) } }
        for (m in members) {
            Person(m.shownName + if (m.username == vm.prefs.username) " (you)" else "", "@${m.username}") {
                if (!canManage) Text(permissionLabel(m.permission), fontSize = 13.sp, color = p.textTertiary)
                else {
                    PermissionPicker(m.permission) { value ->
                        run { id ->
                            vm.server { it.setMemberPermission(id, m.username, value) }
                            members = members.map { if (it.id == m.id) it.copy(permission = value) else it }
                        }
                    }
                    IconButton({
                        run { id ->
                            vm.server { it.removeMember(id, m.username) }
                            members = members.filter { it.id != m.id }
                        }
                    }) { Icon(Icons.Outlined.Close, "Remove ${m.shownName}", tint = p.icon, modifier = Modifier.size(18.dp)) }
                }
            }
        }
        fun revoke(inv: ApiInvitation) = run { id ->
            vm.server { it.revokeInvitation(id, inv.id) }
            invitations = invitations.filter { it.id != inv.id }
            if (sent?.id == inv.id) sent = null
        }
        for (inv in invitations.filter { it.kind != "link" }) {
            val name = inv.invitee?.shownName ?: inv.email
            Person(name, "Invited · ${permissionLabel(inv.permission)}") {
                IconButton({ revoke(inv) }) { Icon(Icons.Outlined.Close, "Revoke invitation", tint = p.icon, modifier = Modifier.size(18.dp)) }
            }
        }
        if (!loading && members.isEmpty() && invitations.none { it.kind != "link" }) Note("Invite friends to start collaborating.")
        if (canManage && !loading) {
            HorizontalDivider(Modifier.padding(horizontal = 18.dp, vertical = 10.dp), color = p.divider)
            Label("Invite via link")
            Note("Anyone with an account who opens this link can join the list.")
            val link = invitations.firstOrNull { it.kind == "link" }
            if (link != null) {
                LinkRow(vm, link.inviteUrl)
                Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("${permissionLabel(link.permission)} · ${link.uses} joined", fontSize = 13.sp, color = p.textTertiary, modifier = Modifier.weight(1f))
                    TextButton({ revoke(link) }) { Text("Disable link", color = PrioHigh) }
                }
            } else {
                SelectRow("People who join can", linkPermission, PERMISSION_OPTIONS) { linkPermission = it }
                OtButton("Create link", Modifier.padding(horizontal = 18.dp, vertical = 6.dp), primary = false, enabled = !busy) {
                    run { id -> invitations = invitations + vm.server { it.invite(id, null, linkPermission) } }
                }
            }
        }
    }
}

@Composable
private fun PermissionPicker(value: Int, onChange: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        Text(permissionLabel(value), fontSize = 13.sp, color = Accent, modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { open = true }.padding(8.dp))
        DropdownMenu(open, { open = false }) {
            for ((v, name) in PERMISSIONS) DropdownMenuItem(
                text = { Text(name, color = if (v == value) Accent else LocalExtra.current.text) },
                onClick = { open = false; if (v != value) onChange(v) },
            )
        }
    }
}

@Composable
private fun Person(name: String, detail: String, trailing: @Composable RowScope.() -> Unit) {
    val p = LocalExtra.current
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 18.dp, end = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Avatar(name, 34.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(name, fontSize = 15.sp, color = p.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(detail, fontSize = 12.sp, color = p.textTertiary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        trailing()
    }
}

/** A link with buttons to copy it and to send it with another app. */
@Composable
private fun LinkRow(vm: MainViewModel, url: String) {
    val p = LocalExtra.current
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 4.dp).clip(RoundedCornerShape(10.dp)).background(p.page).padding(start = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(url, fontSize = 13.sp, color = p.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        IconButton({
            clipboard.setText(AnnotatedString(url))
            vm.message.value = "Copied"
        }) { Icon(Icons.Outlined.ContentCopy, "Copy link", tint = p.icon, modifier = Modifier.size(18.dp)) }
        IconButton({
            val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, url)
            context.startActivity(Intent.createChooser(send, null))
        }) { Icon(Icons.Outlined.Share, "Send link", tint = p.icon, modifier = Modifier.size(18.dp)) }
    }
}
