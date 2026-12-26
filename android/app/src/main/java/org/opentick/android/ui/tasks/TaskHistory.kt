package org.opentick.android.ui.tasks

import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Replay
import androidx.compose.material.icons.outlined.SmartToy
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.opentick.android.data.AccountMode
import org.opentick.android.data.AgentDispatch
import org.opentick.android.data.FocusSession
import org.opentick.android.data.TaskEntity
import org.opentick.android.data.agentDispatches
import org.opentick.android.data.focusSessionsOf
import org.opentick.android.data.parseServerDate
import org.opentick.android.ui.MainViewModel
import org.opentick.android.ui.Page
import org.opentick.android.ui.components.agentName
import org.opentick.android.ui.focus.focusMinutes
import org.opentick.android.ui.settings.openLink
import org.opentick.android.ui.theme.Accent
import org.opentick.android.ui.theme.LocalExtra
import org.opentick.android.ui.theme.PrioHigh

/** Pomos and time focused on a task; opens the timer. */
@Composable
fun FocusedChip(vm: MainViewModel, task: TaskEntity) {
    val sid = task.serverId ?: return
    val state by vm.focus.state.collectAsState()
    var sessions by remember(sid) { mutableStateOf<List<FocusSession>>(emptyList()) }
    // A session that just ended may belong to this task.
    LaunchedEffect(sid, state.idle) {
        if (vm.prefs.mode.value == AccountMode.SERVER) runCatching { vm.server { it.focusSessionsOf(sid) } }.onSuccess { sessions = it }
    }
    if (sessions.isEmpty()) return
    val pomos = sessions.count { it.type == "pomo" }
    val minutes = (sessions.sumOf { it.duration } / 60).toInt()
    Row(
        Modifier.padding(horizontal = 16.dp, vertical = 8.dp).clip(RoundedCornerShape(14.dp)).background(LocalExtra.current.page)
            .clickable { vm.openTaskId.value = null; vm.open(Page.FOCUS) }.padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Outlined.Timer, null, tint = Accent, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        Text("Focused: ${if (pomos == 1) "1 pomo" else "$pomos pomos"} · ${focusMinutes(minutes)}", fontSize = 13.sp, color = LocalExtra.current.textSecondary)
    }
}

/** When the task went to an AI agent, and what came of it. */
@Composable
fun AgentPanel(vm: MainViewModel, task: TaskEntity) {
    val sid = task.serverId ?: return
    if (!vm.agentsAvailable()) return
    val p = LocalExtra.current
    val context = LocalContext.current
    val sending by vm.agentSend.collectAsState()
    var items by remember(sid) { mutableStateOf<List<AgentDispatch>>(emptyList()) }
    var all by remember(sid) { mutableStateOf(false) }
    // Again once the send sheet closes.
    LaunchedEffect(sid, sending == null) { runCatching { vm.server { it.agentDispatches(sid) } }.onSuccess { items = it } }
    if (items.isEmpty()) return
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(p.page).padding(vertical = 4.dp)) {
        for (d in if (all) items else items.take(1)) Row(Modifier.fillMaxWidth().padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.SmartToy, null, tint = if (d.status == "failed") PrioHigh else Accent, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                Text(if (d.status == "failed") "Could not send to ${agentName(d.agent)}" else "Sent to ${agentName(d.agent)}", fontSize = 14.sp, color = p.text)
                val at = parseServerDate(d.created)?.let { DateUtils.getRelativeTimeSpanString(it).toString() }
                Text(listOfNotNull(at, "agent list".takeIf { d.automatic }).joinToString(" · "), fontSize = 12.sp, color = p.textTertiary)
                if (d.status == "failed" && d.error.isNotBlank()) Text(d.error, fontSize = 12.sp, color = PrioHigh)
                if (d.extraPrompt.isNotBlank()) Text("“${d.extraPrompt}”", fontSize = 13.sp, color = p.textSecondary)
            }
            if (d.sessionUrl.isNotBlank()) IconButton({ openLink(context, d.sessionUrl) }) { Icon(Icons.AutoMirrored.Outlined.OpenInNew, "Open session", tint = p.icon, modifier = Modifier.size(18.dp)) }
            IconButton({ vm.agentSend.value = task.id to d.agent }) { Icon(Icons.Outlined.Replay, "Send again", tint = p.icon, modifier = Modifier.size(18.dp)) }
        }
        if (items.size > 1) TextButton({ all = !all }) { Text(if (all) "Show less" else "Show all ${items.size}", color = Accent, fontSize = 13.sp) }
    }
}
