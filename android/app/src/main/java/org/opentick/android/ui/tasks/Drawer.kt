package org.opentick.android.ui.tasks

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DisabledByDefault
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Inbox
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.LocalOffer
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material.icons.outlined.AddBox
import androidx.compose.material.icons.outlined.AllInbox
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.AssignmentInd
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.EventAvailable
import androidx.compose.material.icons.outlined.FilterAlt
import androidx.compose.material.icons.outlined.HourglassBottom
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.SmartToy
import androidx.compose.material.icons.outlined.Summarize
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.ViewWeek
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.serialization.json.add
import org.opentick.android.data.AccountMode
import org.opentick.android.data.ProjectEntity
import org.opentick.android.data.SyncState
import org.opentick.android.data.chat
import org.opentick.android.data.countdowns
import org.opentick.android.data.statistics
import org.opentick.android.ui.ListSel
import org.opentick.android.ui.ListSheet
import org.opentick.android.ui.MainViewModel
import org.opentick.android.ui.Page
import org.opentick.android.ui.SmartList
import org.opentick.android.ui.components.Avatar
import org.opentick.android.ui.components.CalendarDayIcon
import org.opentick.android.ui.components.ListIcon
import org.opentick.android.ui.settings.Label
import org.opentick.android.ui.theme.Accent
import org.opentick.android.ui.theme.Cyan
import org.opentick.android.ui.theme.Green
import org.opentick.android.ui.theme.LocalExtra
import org.opentick.android.ui.theme.Orange
import org.opentick.android.ui.theme.PrioHigh
import org.opentick.android.ui.theme.parseHex
import org.opentick.android.util.splitEmoji

/** TickTick's sidebar: profile, smart lists, tags, lists and folders, Completed and Trash. */
@Composable
fun ListDrawer(vm: MainViewModel, onPicked: () -> Unit) {
    val data by vm.data.collectAsState()
    val sel by vm.selection.collectAsState()
    // Re-read when the synced or the phone's own smart list settings change.
    val views by vm.views.collectAsState()
    val legacy by vm.prefs.smartLists.collectAsState()
    val trashFull by vm.trashNonEmpty.collectAsState()
    val filters by vm.extras.savedFilters.collectAsState()
    val archived by vm.lists.archived.collectAsState()
    val agents by vm.lists.agents.collectAsState()
    val invitations by vm.sharing.invitations.collectAsState()
    val notifications by vm.sharing.notifications.collectAsState()
    val mode by vm.prefs.mode.collectAsState()
    val sync by vm.syncState.collectAsState()
    val p = LocalExtra.current
    val counts = vm.counts(data)
    val smart = remember(views, legacy, data, counts, trashFull, filters) { vm.visibleSmartLists(data, counts, trashFull) }
    LaunchedEffect(views, legacy) { vm.probeTrash() }
    LaunchedEffect(mode, sync is SyncState.Idle) { if (sync is SyncState.Idle) vm.refreshLists() }
    var creatingTag by remember { mutableStateOf(false) }
    var addMenu by remember { mutableStateOf(false) }
    var menuFor by remember { mutableStateOf<Any?>(null) }
    var tagsOpen by rememberSaveable { mutableStateOf(false) }
    val openFolders = remember { androidx.compose.runtime.mutableStateMapOf<Long, Boolean>() }

    fun pick(s: ListSel) {
        vm.selection.value = s
        onPicked()
    }

    fun page(page: Page) {
        onPicked()
        vm.open(page)
    }

    Box(
        Modifier.fillMaxHeight().width(331.dp)
            .background(Brush.verticalGradient(0f to p.drawerTop, 0.16f to p.card, 1f to p.card)),
    ) {
        Column(Modifier.fillMaxSize()) {
            // Profile row with search, notifications and settings.
            Row(Modifier.statusBarsPadding().padding(start = 22.dp, end = 10.dp, top = 22.dp, bottom = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                val name = vm.prefs.displayName.ifBlank { vm.prefs.username }.ifBlank { "OpenTick" }
                Avatar(name, 40.dp)
                Spacer(Modifier.width(22.dp))
                Text(name, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = p.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                if (mode == AccountMode.SERVER) Box {
                    IconButton(onClick = { page(Page.ALERTS) }) { Icon(Icons.Outlined.Notifications, "Notifications", tint = p.icon, modifier = Modifier.size(25.dp)) }
                    val unread = invitations.isNotEmpty() || withoutOpenInvitations(notifications, invitations).any { !it.read }
                    if (unread) Box(Modifier.align(Alignment.TopEnd).padding(top = 11.dp, end = 11.dp).size(8.dp).clip(CircleShape).background(PrioHigh))
                }
                IconButton(onClick = { page(Page.SEARCH) }) { Icon(Icons.Outlined.Search, "Search", tint = p.icon, modifier = Modifier.size(25.dp)) }
                IconButton(onClick = { page(Page.SETTINGS) }) { Icon(Icons.Outlined.Settings, "Settings", tint = p.icon, modifier = Modifier.size(25.dp)) }
            }

            Shortcuts(vm, ::page)
            LazyColumn(Modifier.weight(1f)) {
                if ("today" in smart) item {
                    DrawerItem({ CalendarDayIcon(Orange, size = 22.dp) }, "Today", counts[SmartList.TODAY], sel == ListSel.Smart(SmartList.TODAY)) { pick(ListSel.Smart(SmartList.TODAY)) }
                }
                if ("tomorrow" in smart) item {
                    DrawerItem({ Icon(Icons.Filled.WbSunny, null, tint = Orange, modifier = Modifier.size(23.dp)) }, "Tomorrow", counts[SmartList.TOMORROW], sel == ListSel.Smart(SmartList.TOMORROW)) { pick(ListSel.Smart(SmartList.TOMORROW)) }
                }
                if ("next7" in smart) item {
                    DrawerItem({ Icon(Icons.Outlined.ViewWeek, null, tint = Color(0xFF9B6CFF), modifier = Modifier.size(23.dp)) }, "Next 7 Days", counts[SmartList.NEXT7], sel == ListSel.Smart(SmartList.NEXT7)) { pick(ListSel.Smart(SmartList.NEXT7)) }
                }
                if ("inbox" in smart) item {
                    DrawerItem({ Icon(Icons.Filled.Inbox, null, tint = Orange, modifier = Modifier.size(24.dp)) }, "Inbox", counts[SmartList.INBOX], sel == ListSel.Smart(SmartList.INBOX)) { pick(ListSel.Smart(SmartList.INBOX)) }
                }
                if ("all" in smart) item {
                    DrawerItem({ Icon(Icons.Outlined.AllInbox, null, tint = Accent, modifier = Modifier.size(23.dp)) }, "All", counts[SmartList.ALL], sel == ListSel.Smart(SmartList.ALL)) { pick(ListSel.Smart(SmartList.ALL)) }
                }
                if ("assigned" in smart) item {
                    DrawerItem({ Icon(Icons.Outlined.AssignmentInd, null, tint = Accent, modifier = Modifier.size(23.dp)) }, "Assigned to Me", counts[SmartList.ASSIGNED], sel == ListSel.Smart(SmartList.ASSIGNED)) { pick(ListSel.Smart(SmartList.ASSIGNED)) }
                }
                if ("summary" in smart) item {
                    DrawerItem({ Icon(Icons.Outlined.Summarize, null, tint = Color(0xFF9B6CFF), modifier = Modifier.size(23.dp)) }, "Summary", null, false) { page(Page.SUMMARY) }
                }
                if ("tags" in smart) {
                    item {
                        DrawerItem(
                            { Icon(Icons.Filled.LocalOffer, null, tint = Cyan, modifier = Modifier.size(23.dp)) }, "Tags", null, false,
                            trailing = { Chevron(tagsOpen) },
                            onLongClick = { creatingTag = true },
                        ) { tagsOpen = !tagsOpen }
                    }
                    if (tagsOpen) {
                        items(data.labels, key = { "l${it.id}" }) { l ->
                            Box {
                                DrawerItem(
                                    { Icon(Icons.Filled.LocalOffer, null, tint = if (l.hexColor.isNotBlank()) parseHex(l.hexColor) else p.count, modifier = Modifier.size(18.dp)) },
                                    l.title, counts["l${l.id}"], sel == ListSel.Label(l.id), indent = true, onLongClick = { menuFor = l },
                                ) { pick(ListSel.Label(l.id)) }
                                DropdownMenu(menuFor == l, { menuFor = null }) {
                                    DropdownMenuItem(text = { Text("Delete tag", color = MaterialTheme.colorScheme.error) }, onClick = { vm.deleteLabel(l.id); menuFor = null })
                                }
                            }
                        }
                        item { DrawerItem({ Icon(Icons.Outlined.AddBox, null, tint = p.count, modifier = Modifier.size(18.dp)) }, "Add Tag", null, false, indent = true, muted = true) { creatingTag = true } }
                    }
                }
                item { DrawerDivider() }
                for (proj in data.topLevel) {
                    val kids = data.children[proj.id].orEmpty()
                    if (kids.isNotEmpty()) {
                        val open = openFolders[proj.id] == true
                        item(key = "f${proj.id}") {
                            Box {
                                DrawerItem(
                                    { Icon(Icons.Filled.Folder, null, tint = p.icon.copy(alpha = 0.85f), modifier = Modifier.size(24.dp)) },
                                    splitEmoji(proj.title).second, counts[proj.id], sel == ListSel.Project(proj.id),
                                    trailing = { Chevron(open) }, onLongClick = { menuFor = proj },
                                ) { openFolders[proj.id] = !open }
                                ListMenu(vm, proj, data.topLevel, menuFor == proj) { menuFor = null }
                            }
                        }
                        if (open) items(kids, key = { "p${it.id}" }) { kid -> ProjectItem(kid, kids, counts, sel, true, agents[kid.serverId]?.agent, menuFor, { menuFor = it }, vm, ::pick) }
                    } else {
                        item(key = "p${proj.id}") { ProjectItem(proj, data.topLevel, counts, sel, false, agents[proj.serverId]?.agent, menuFor, { menuFor = it }, vm, ::pick) }
                    }
                }
                // Saved filters; the server evaluates them, so they need a connection.
                if ("filters" in smart && filters.isNotEmpty()) {
                    item { DrawerDivider() }
                    items(filters, key = { "f${it.projectId}" }) { f ->
                        Box {
                            DrawerItem(
                                { Icon(Icons.Outlined.FilterAlt, null, tint = p.icon.copy(alpha = 0.85f), modifier = Modifier.size(23.dp)) },
                                f.title, null, sel == ListSel.Filter(f.projectId), onLongClick = { menuFor = f },
                            ) { pick(ListSel.Filter(f.projectId)) }
                            DropdownMenu(menuFor == f, { menuFor = null }) {
                                DropdownMenuItem(text = { Text("Edit") }, onClick = { menuFor = null; vm.listSheet.value = ListSheet.EditFilter(f) })
                                DropdownMenuItem(text = { Text("Delete", color = MaterialTheme.colorScheme.error) }, onClick = { menuFor = null; vm.listSheet.value = ListSheet.DeleteFilter(f) })
                            }
                        }
                    }
                }
                if ("completed" in smart || "wontDo" in smart || "trash" in smart || archived.isNotEmpty()) item { DrawerDivider() }
                if ("completed" in smart) item {
                    DrawerItem({ Icon(Icons.Filled.CheckBox, null, tint = Green, modifier = Modifier.size(25.dp)) }, "Completed", null, sel == ListSel.Smart(SmartList.COMPLETED)) { pick(ListSel.Smart(SmartList.COMPLETED)) }
                }
                if ("wontDo" in smart) item {
                    DrawerItem({ Icon(Icons.Filled.DisabledByDefault, null, tint = p.count, modifier = Modifier.size(25.dp)) }, "Won't Do", null, sel == ListSel.Smart(SmartList.WONT_DO)) { pick(ListSel.Smart(SmartList.WONT_DO)) }
                }
                if ("trash" in smart) item {
                    DrawerItem({ Icon(Icons.Filled.Delete, null, tint = Accent, modifier = Modifier.size(25.dp)) }, "Trash", null, false) { page(Page.TRASH) }
                }
                if (archived.isNotEmpty()) item {
                    DrawerItem({ Icon(Icons.Outlined.Archive, null, tint = p.icon.copy(alpha = 0.85f), modifier = Modifier.size(23.dp)) }, "Archived Lists", null, false) { page(Page.ARCHIVED) }
                }
                item { Spacer(Modifier.height(12.dp)) }
            }

            Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 8.dp, end = 10.dp, top = 4.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Box {
                    Row(
                        Modifier.clip(RoundedCornerShape(12.dp)).clickable { addMenu = true }.padding(horizontal = 20.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Outlined.AddBox, null, tint = p.icon, modifier = Modifier.size(24.dp))
                        Spacer(Modifier.width(16.dp))
                        Text("Add", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = p.text)
                    }
                    DropdownMenu(addMenu, { addMenu = false }, shape = RoundedCornerShape(16.dp), containerColor = p.card) {
                        DropdownMenuItem(text = { Text("List") }, onClick = { addMenu = false; vm.listSheet.value = ListSheet.Edit(null) })
                        if (mode == AccountMode.SERVER) DropdownMenuItem(text = { Text("Filter") }, onClick = { addMenu = false; vm.listSheet.value = ListSheet.EditFilter(null) })
                        DropdownMenuItem(text = { Text("Tag") }, onClick = { addMenu = false; creatingTag = true })
                    }
                }
                Spacer(Modifier.weight(1f))
                IconButton(onClick = { page(Page.GENERAL) }) { Icon(Icons.Outlined.Tune, "Manage lists", tint = p.icon) }
            }
        }
    }

    if (creatingTag) {
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { creatingTag = false },
            title = { Text("Add Tag") },
            text = { OutlinedTextField(name, { name = it.replace(" ", "") }, singleLine = true, placeholder = { Text("Tag name") }) },
            confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = { vm.createLabel(name); creatingTag = false; tagsOpen = true }) { Text("Add") } },
            dismissButton = { TextButton(onClick = { creatingTag = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun ProjectItem(
    proj: ProjectEntity,
    siblings: List<ProjectEntity>,
    counts: Map<Any, Int>,
    sel: ListSel,
    indent: Boolean,
    /** The AI agent new tasks of the list go to, if any. */
    agent: String?,
    menuFor: Any?,
    setMenu: (Any?) -> Unit,
    vm: MainViewModel,
    pick: (ListSel) -> Unit,
) {
    val p = LocalExtra.current
    Box {
        DrawerItem(
            { ListIcon(proj.title, tint = if (proj.hexColor.isNotBlank()) parseHex(proj.hexColor) else p.icon.copy(alpha = 0.8f)) },
            splitEmoji(proj.title).second, counts[proj.id], sel == ListSel.Project(proj.id), indent = indent,
            onLongClick = { setMenu(proj) },
            trailing = if (agent.isNullOrEmpty()) null else ({ Icon(Icons.Outlined.SmartToy, "New tasks go to ${agentName(agent)}", tint = p.count, modifier = Modifier.size(16.dp)) }),
        ) { pick(ListSel.Project(proj.id)) }
        ListMenu(vm, proj, siblings, menuFor == proj) { setMenu(null) }
    }
}

/** What a long press on a list offers. [siblings] are the lists next to it, to move it among. */
@Composable
private fun ListMenu(vm: MainViewModel, list: ProjectEntity, siblings: List<ProjectEntity>, open: Boolean, onDismiss: () -> Unit) {
    val mode by vm.prefs.mode.collectAsState()
    @Composable
    fun Item(title: String, color: Color = Color.Unspecified, onClick: () -> Unit) = DropdownMenuItem(text = { Text(title, color = color) }, onClick = { onDismiss(); onClick() })
    val i = siblings.indexOfFirst { it.id == list.id }
    DropdownMenu(open, onDismiss) {
        Item("Edit") { vm.listSheet.value = ListSheet.Edit(list) }
        if (mode == AccountMode.SERVER) Item("Share") { vm.listSheet.value = ListSheet.Share(list) }
        if (i > 0) Item("Move up") { vm.attempt { vm.lists.move(list, siblings, -1) } }
        if (i in 0 until siblings.lastIndex) Item("Move down") { vm.attempt { vm.lists.move(list, siblings, 1) } }
        if (mode == AccountMode.SERVER) Item("Archive") { vm.archive(list) }
        Item("Delete", MaterialTheme.colorScheme.error) { vm.listSheet.value = ListSheet.Delete(list) }
    }
}

/** The pages that are no list: the chat, the day planner, countdowns and statistics. */
@Composable
private fun Shortcuts(vm: MainViewModel, open: (Page) -> Unit) {
    val p = LocalExtra.current
    val views by vm.views.collectAsState()
    val mode by vm.prefs.mode.collectAsState()
    val chats by vm.ai.chats.collectAsState()
    val pages = buildList {
        if (views.feature("ai")) {
            add(Triple(Page.CHAT, Icons.Outlined.AutoAwesome, "Chat"))
            add(Triple(Page.PLAN, Icons.Outlined.EventAvailable, "Plan"))
        }
        add(Triple(Page.FOCUS, Icons.Outlined.Timer, "Focus"))
        if (mode == AccountMode.SERVER) {
            if (views.feature("countdown")) add(Triple(Page.COUNTDOWNS, Icons.Outlined.HourglassBottom, "Countdown"))
            add(Triple(Page.STATISTICS, Icons.Outlined.BarChart, "Statistics"))
        }
    }
    if (pages.isEmpty()) return
    Row(Modifier.fillMaxWidth().padding(start = 6.dp, end = 6.dp, bottom = 10.dp)) {
        for ((page, icon, name) in pages) {
            Column(
                Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).clickable { open(page) }.padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box {
                    Icon(icon, null, tint = Accent, modifier = Modifier.size(24.dp))
                    if (page == Page.CHAT && chats.any { it.unread }) Box(Modifier.align(Alignment.TopEnd).size(8.dp).clip(CircleShape).background(PrioHigh))
                }
                Spacer(Modifier.height(4.dp))
                Text(name, fontSize = 11.sp, color = p.textSecondary, maxLines = 1)
            }
        }
    }
}

@Composable
private fun Chevron(open: Boolean) {
    Icon(
        if (open) Icons.Filled.KeyboardArrowDown else Icons.AutoMirrored.Filled.KeyboardArrowRight, null,
        tint = LocalExtra.current.count, modifier = Modifier.size(24.dp),
    )
}

@Composable
private fun DrawerDivider() {
    HorizontalDivider(Modifier.padding(horizontal = 30.dp, vertical = 10.dp), color = LocalExtra.current.divider)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DrawerItem(
    icon: @Composable () -> Unit,
    title: String,
    count: Int?,
    selected: Boolean,
    indent: Boolean = false,
    muted: Boolean = false,
    trailing: (@Composable () -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    val p = LocalExtra.current
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 13.dp)
            .height(50.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(if (selected) p.selected else Color.Transparent)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(start = if (indent) 44.dp else 15.dp, end = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(24.dp).graphicsLayer(scaleX = 0.9f, scaleY = 0.9f), contentAlignment = Alignment.Center) { icon() }
        Spacer(Modifier.width(15.dp))
        Text(
            title, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold, color = if (muted) p.textTertiary else p.text,
        )
        if (count != null && count > 0) Text("$count", fontSize = 14.sp, color = p.count)
        if (trailing != null) {
            if (count != null && count > 0) Spacer(Modifier.width(6.dp))
            trailing()
        }
    }
}
