package org.opentick.android.ui.tasks

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.launch
import org.opentick.android.data.AccountMode
import org.opentick.android.data.AgentConfig
import org.opentick.android.data.ApiProject
import org.opentick.android.data.ApiTask
import org.opentick.android.data.ProjectAgentSettings
import org.opentick.android.data.ProjectEntity
import org.opentick.android.data.SavedFilter
import org.opentick.android.data.filter
import org.opentick.android.ui.ListSel
import org.opentick.android.ui.ListSheet
import org.opentick.android.ui.MainViewModel
import org.opentick.android.ui.components.AGENTS
import org.opentick.android.ui.components.ConfirmDialog
import org.opentick.android.ui.components.EditSheet
import org.opentick.android.ui.components.OtButton
import org.opentick.android.ui.components.PRIORITIES
import org.opentick.android.ui.components.PickChip
import org.opentick.android.ui.components.SWATCHES
import org.opentick.android.ui.components.Segments
import org.opentick.android.ui.components.Swatches
import org.opentick.android.ui.components.agentName
import org.opentick.android.ui.habits.HabitsStore.Companion.errorText
import org.opentick.android.ui.settings.FieldRow
import org.opentick.android.ui.settings.Label
import org.opentick.android.ui.settings.Note
import org.opentick.android.ui.settings.SelectRow
import org.opentick.android.ui.settings.SettingsCard
import org.opentick.android.ui.settings.SettingsPage
import org.opentick.android.ui.share.ShareSheet
import org.opentick.android.ui.tasks.ArchivedPage
import org.opentick.android.ui.tasks.ListSheets
import org.opentick.android.ui.theme.Accent
import org.opentick.android.ui.theme.LocalExtra
import org.opentick.android.util.splitEmoji

private val LIST_EMOJIS = listOf("", "📚", "✍️", "💻", "🏃", "🛒", "📅", "💼", "🏠", "💡", "🎯", "📒", "✈️", "❤️", "🎓", "🧪")

/** Shows [MainViewModel.listSheet]. */
@Composable
fun ListSheets(vm: MainViewModel, onNewList: () -> Unit) {
    val sheet by vm.listSheet.collectAsState()
    fun close() { vm.listSheet.value = null }
    when (val s = sheet) {
        null -> {}
        is ListSheet.Edit -> ListEditor(vm, s.list, onNewList, ::close)
        is ListSheet.Share -> ShareSheet(vm, s.list, ::close)
        is ListSheet.EditFilter -> FilterEditor(vm, s.filter, ::close)
        is ListSheet.Delete -> ConfirmDialog("Delete list", "Delete \"${splitEmoji(s.list.title).second}\" and all its tasks?", "Delete", ::close) { vm.deleteProject(s.list.id) }
        is ListSheet.DeleteFilter -> ConfirmDialog("Delete filter", "Delete the filter \"${s.filter.title}\"? Its tasks stay.", "Delete", ::close) { vm.deleteFilter(s.filter.projectId) }
    }
}

@Composable
private fun ListEditor(vm: MainViewModel, list: ProjectEntity?, onNewList: () -> Unit, onDismiss: () -> Unit) {
    val data by vm.data.collectAsState()
    val mode by vm.prefs.mode.collectAsState()
    val (oldEmoji, oldName) = remember(list) { splitEmoji(list?.title.orEmpty()) }
    var emoji by remember { mutableStateOf(oldEmoji.orEmpty()) }
    var name by remember { mutableStateOf(oldName) }
    var color by remember { mutableStateOf(list?.hexColor.orEmpty().removePrefix("#")) }
    var folder by remember { mutableLongStateOf(list?.parentServerId ?: 0) }
    val had = remember(list) { list?.serverId?.let { vm.lists.agents.value[it] } ?: ProjectAgentSettings() }
    var context by remember { mutableStateOf(had.aiContext) }
    var agent by remember { mutableStateOf(had.agent) }
    var config by remember { mutableStateOf<AgentConfig?>(null) }
    val agents = vm.agentsAvailable()
    LaunchedEffect(Unit) { if (agents) config = runCatching { vm.agentConfig() }.getOrNull() }

    EditSheet(if (list == null) "Add List" else "Edit List", onDismiss) {
        FieldRow("Name", name) { name = it }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (e in (listOf("", oldEmoji.orEmpty()) + LIST_EMOJIS).distinct()) PickChip(e.ifEmpty { "☰" }, e == emoji) { emoji = e }
        }
        Column(Modifier.padding(horizontal = 18.dp, vertical = 6.dp)) { Swatches(color, SWATCHES) { color = it } }
        // Folders are one level deep, so a folder can't go into another one.
        if (mode == AccountMode.SERVER && data.children[list?.id].isNullOrEmpty()) {
            val folders = data.topLevel.filter { it.id != list?.id && it.serverId != null }
            SelectRow("Folder", folder, listOf(0L to "None") + folders.map { it.serverId!! to it.title }) { folder = it }
        }
        if (agents) {
            FieldRow("Context for AI bots", context, "e.g. Always write professionally in German.", lines = 3) { context = it.take(10_000) }
            SelectRow("Agent list", agent, listOf("" to "Off") + AGENTS.map { it to "Send new tasks to ${agentName(it)}" }) { agent = it }
            if (agent.isNotEmpty()) {
                if (config?.ready(agent) == false) Note("${agentName(agent)} isn't set up yet. Set it up under Settings → AI Features.", error = true)
                else Note("Every task added to this list is sent to ${agentName(agent)} automatically.")
            }
        }
        OtButton("Save", Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 10.dp), enabled = name.isNotBlank()) {
            val title = listOf(emoji, name.trim()).filter { it.isNotEmpty() }.joinToString(" ")
            // In the view model, so it goes on when the sheet is gone.
            vm.attempt {
                val id = vm.lists.save(list?.id, title, color, folder, if (agents) ProjectAgentSettings(aiContext = context, agent = agent) else null)
                if (list == null) vm.selection.value = ListSel.Project(id)
            }
            onDismiss()
            if (list == null) onNewList()
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FilterEditor(vm: MainViewModel, filter: SavedFilter?, onDismiss: () -> Unit) {
    val data by vm.data.collectAsState()
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf(filter?.title.orEmpty()) }
    var advanced by remember { mutableStateOf(false) }
    var rules by remember { mutableStateOf(FilterRules()) }
    var raw by remember { mutableStateOf("done = false") }
    var loading by remember { mutableStateOf(filter != null) }
    var preview by remember { mutableStateOf<Int?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val text = if (advanced) raw.trim() else toFilter(rules)

    fun run(block: suspend () -> Unit) = scope.launch {
        busy = true
        error = null
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = errorText(e)
        } finally {
            busy = false
        }
    }
    LaunchedEffect(filter) {
        if (filter == null) return@LaunchedEffect
        run {
            val f = vm.server { it.filter(filterIdOf(filter.projectId)) }
            name = f.title
            raw = f.filters.filter
            val known = fromFilter(raw)
            if (known != null) rules = known else advanced = true
            loading = false
        }
    }
    LaunchedEffect(text) { preview = null }

    EditSheet(if (filter == null) "Add Filter" else "Edit Filter", onDismiss) {
        FieldRow("Name", name) { name = it }
        if (loading) {
            if (error == null) CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally).padding(20.dp), color = Accent)
        } else {
            Segments(listOf(false to "Normal", true to "Advanced"), advanced, Modifier.padding(horizontal = 18.dp, vertical = 6.dp)) { to ->
                if (to && !advanced) raw = toFilter(rules)
                // Going back only works for filters the normal settings can show.
                val known = if (!to && advanced) fromFilter(raw) else null
                if (!to && advanced && known == null) error = "This filter can only be edited as text."
                else {
                    if (known != null) rules = known
                    advanced = to
                    error = null
                }
            }
            if (advanced) {
                FieldRow("Filter", raw, lines = 4) { raw = it }
                Note("Vikunja filter syntax, e.g. done = false && priority >= 3 && due_date < now/d+7d")
            } else {
                val lists = data.projects.mapNotNull { l -> l.serverId?.let { it to if (l.isInbox) "Inbox" else splitEmoji(l.title).second } }
                Choices("Lists", lists, rules.lists.toSet()) { rules = rules.copy(lists = it.toList()) }
                Choices("Tags", data.labels.mapNotNull { l -> l.serverId?.let { it to l.title } }, rules.labels.toSet()) { rules = rules.copy(labels = it.toList()) }
                SelectRow("Date", rules.date, FilterDate.entries.map { it to it.title }) { rules = rules.copy(date = it) }
                Choices("Priority", PRIORITIES, rules.priorities) { rules = rules.copy(priorities = it) }
                FieldRow("Include", rules.keyword, "Task keywords") { rules = rules.copy(keyword = it) }
            }
        }
        error?.let { Note(it, error = true) }
        Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton({ run { preview = vm.server { it.tasks(text, 2) }.size } }, enabled = !busy && !loading && text.isNotEmpty()) { Text("Preview", color = Accent) }
            Text(preview?.let { if (it == 1) "1 matching task" else "$it matching tasks" }.orEmpty(), fontSize = 13.sp, color = LocalExtra.current.textTertiary, modifier = Modifier.weight(1f))
            OtButton("Save", enabled = !busy && !loading && name.isNotBlank() && text.isNotEmpty()) {
                run {
                    val id = vm.lists.saveFilter(filter?.projectId, name.trim(), text)
                    vm.selection.value = ListSel.Filter(id)
                    vm.extras.loadFilter(id)
                    onDismiss()
                }
            }
        }
    }
}

/** Chips to pick any number of; none picked means all. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> Choices(title: String, options: List<Pair<T, String>>, picked: Set<T>, onChange: (Set<T>) -> Unit) {
    if (options.isEmpty()) return
    Label(title)
    FlowRow(Modifier.padding(horizontal = 18.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        PickChip("All", picked.isEmpty()) { onChange(emptySet()) }
        for ((value, name) in options) PickChip(name, value in picked) { onChange(if (value in picked) picked - value else picked + value) }
    }
}

/** Lists that were put away, to restore or delete. */
@Composable
fun ArchivedPage(vm: MainViewModel) {
    val p = LocalExtra.current
    val lists by vm.lists.archived.collectAsState()
    var deleting by remember { mutableStateOf<ApiProject?>(null) }
    LaunchedEffect(Unit) { vm.lists.refresh(vm.agentsAvailable()) }
    SettingsPage("Archived Lists", vm::back) {
        if (lists.isEmpty()) Note("No archived lists")
        for (l in lists) SettingsCard {
            Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(l.title, fontSize = 16.sp, color = p.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                TextButton({ vm.attempt { vm.lists.setArchived(l.id, false) } }) { Text("Unarchive", color = Accent) }
                IconButton({ deleting = l }) { Icon(Icons.Outlined.Delete, "Delete list", tint = p.icon, modifier = Modifier.size(20.dp)) }
            }
        }
    }
    deleting?.let { l ->
        ConfirmDialog("Delete list", "Delete \"${l.title}\" and all its tasks?", "Delete", { deleting = null }) { vm.attempt { vm.lists.deleteArchived(l.id) } }
    }
}
