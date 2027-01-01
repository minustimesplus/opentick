package org.opentick.android.ui.tasks

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.outlined.CalendarToday
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.PersonAdd
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.automirrored.outlined.Comment
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material.icons.outlined.Repeat
import androidx.compose.material.icons.outlined.Sell
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DoNotDisturbOn
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.SmartToy
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import org.opentick.android.ui.components.VoiceButton
import org.opentick.android.ui.components.rememberVoiceField
import org.opentick.android.ui.components.AGENTS
import org.opentick.android.ui.components.agentName
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import org.opentick.android.ui.MainViewModel
import org.opentick.android.ui.components.DueDateSheet
import org.opentick.android.ui.components.LabelChip
import org.opentick.android.ui.components.LabelMenu
import org.opentick.android.ui.components.PriorityMenu
import org.opentick.android.ui.components.ProjectMenu
import org.opentick.android.ui.components.TaskCheckbox
import org.opentick.android.ui.theme.Accent
import org.opentick.android.ui.theme.LocalExtra
import org.opentick.android.ui.theme.PrioHigh
import org.opentick.android.ui.theme.priorityColor
import org.opentick.android.util.formatDue
import org.opentick.android.data.encodeReminders
import org.opentick.android.data.parseReminders
import org.opentick.android.ui.components.DateDetail
import org.opentick.android.ui.components.MarkdownText
import org.opentick.android.util.RepeatFields
import org.opentick.android.util.describeRepeat
import org.opentick.android.util.reminderLabel
import org.opentick.android.util.repeatSpec
import org.opentick.android.util.toLocalDate
import org.opentick.android.util.toggleCheck
import androidx.compose.material.icons.outlined.Alarm
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.SubdirectoryArrowLeft
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import org.opentick.android.util.isOverdue

/** The server-only parts of a task that open from the ⋮ menu instead of crowding the page. */
private enum class DetailSheet(val title: String, val icon: ImageVector) {
    ASSIGNEES("Assignees", Icons.Outlined.PersonAdd),
    ATTACHMENTS("Attachments", Icons.Outlined.AttachFile),
    COMMENTS("Comments", Icons.AutoMirrored.Outlined.Comment),
}

@Composable
private fun SectionHeaderSmall(title: String) {
    Text(title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = LocalExtra.current.textSecondary, modifier = Modifier.padding(start = 16.dp, top = 14.dp))
}

/** Full screen task editor, like TickTick's task detail page. Edits save as you type. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class, FlowPreview::class)
@Composable
fun TaskDetailScreen(vm: MainViewModel, taskId: Long, onClose: () -> Unit) {
    val task by remember(taskId) { vm.repo.task(taskId) }.collectAsState(null)
    val data by vm.data.collectAsState()
    val mode by vm.prefs.mode.collectAsState()
    val extra = LocalExtra.current
    var title by remember { mutableStateOf<String?>(null) }
    var desc by remember { mutableStateOf<String?>(null) }
    var showDate by remember { mutableStateOf(false) }
    var showPrio by remember { mutableStateOf(false) }
    var showList by remember { mutableStateOf(false) }
    var showTags by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    // Assignees, attachments and comments open from the ⋮ menu in a sheet.
    var extraSheet by remember { mutableStateOf<DetailSheet?>(null) }
    // The description shows as Markdown; tap it to edit the text.
    var editingDesc by remember(taskId) { mutableStateOf(false) }
    val clipboard = LocalClipboardManager.current
    val attachments by vm.extras.attachments.collectAsState()
    val comments by vm.extras.comments.collectAsState()

    BackHandler(onBack = onClose)

    // Load the text once, then write edits back after a short pause.
    LaunchedEffect(taskId) {
        val t = vm.repo.task(taskId).filterNotNull().first()
        title = t.title
        desc = t.description
    }
    // Comments and attachments live on the server.
    LaunchedEffect(taskId) { vm.extras.loadDetail(taskId) }
    LaunchedEffect(taskId) {
        androidx.compose.runtime.snapshotFlow { title to desc }.drop(1).debounce(400).collect { (ti, de) ->
            if (ti != null && de != null) vm.update(taskId) { it.copy(title = ti, description = de) }
        }
    }

    val t = task
    if (t == null || t.deleted) {
        // Loaded before and now gone: deleted here or by a sync.
        if (t?.deleted == true || title != null) LaunchedEffect(Unit) { onClose() }
        return
    }
    val project = data.projectMap[t.projectId]
    val tagTitles = t.labelIdList.mapNotNull { data.labelMap[it]?.title }
    val reminders = remember(t.reminders) { parseReminders(t.reminders) }

    Scaffold(
        containerColor = extra.card,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = extra.card),
                navigationIcon = { IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                title = {
                    Box {
                        Row(Modifier.clip(RoundedCornerShape(6.dp)).clickable { showList = true }.padding(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(project?.title ?: "Inbox", fontSize = 16.sp, color = extra.textSecondary, maxLines = 1)
                            Icon(Icons.Filled.KeyboardArrowDown, null, tint = extra.textTertiary)
                        }
                        ProjectMenu(showList, data.projects, t.projectId, { pid -> vm.update(taskId) { it.copy(projectId = pid) } }, { showList = false })
                    }
                },
                actions = {
                    Box {
                        IconButton(onClick = { menu = true }) { Icon(Icons.Outlined.MoreVert, "More") }
                        DropdownMenu(menu, { menu = false }, shape = RoundedCornerShape(20.dp), containerColor = extra.card) {
                            if (mode == org.opentick.android.data.AccountMode.SERVER) {
                                val counts = mapOf(
                                    DetailSheet.ASSIGNEES to assigneesOf(t).size,
                                    DetailSheet.ATTACHMENTS to attachments.items.size,
                                    DetailSheet.COMMENTS to comments.items.size,
                                )
                                for (s in DetailSheet.entries) DropdownMenuItem(
                                    text = { Text(s.title) },
                                    leadingIcon = { Icon(s.icon, null) },
                                    trailingIcon = { counts[s]?.takeIf { it > 0 }?.let { Text(it.toString(), color = extra.textTertiary) } },
                                    onClick = { menu = false; extraSheet = s },
                                )
                                HorizontalDivider(color = extra.divider)
                            }
                            DropdownMenuItem(
                                text = { Text(if (t.wontDo) "Reopen" else "Won't do") },
                                leadingIcon = { Icon(Icons.Outlined.DoNotDisturbOn, null) },
                                onClick = { menu = false; vm.toggleWontDo(t) },
                            )
                            DropdownMenuItem(
                                text = { Text(if (t.pinned) "Unpin" else "Pin") },
                                leadingIcon = { Icon(Icons.Outlined.PushPin, null) },
                                onClick = { menu = false; vm.update(taskId) { it.copy(isFavorite = !it.pinned) } },
                            )
                            DropdownMenuItem(
                                text = { Text("Duplicate") },
                                leadingIcon = { Icon(Icons.Outlined.ContentCopy, null) },
                                onClick = { menu = false; vm.duplicate(t) },
                            )
                            if (vm.hermesAvailable()) DropdownMenuItem(
                                text = { Text("Ask Hermes") },
                                leadingIcon = { Icon(Icons.Outlined.AutoAwesome, null) },
                                onClick = { menu = false; vm.askHermes(t.id) },
                            )
                            if (vm.agentsAvailable()) {
                                for (a in AGENTS) DropdownMenuItem(
                                    text = { Text("Send to ${agentName(a)}") },
                                    leadingIcon = { Icon(Icons.Outlined.SmartToy, null) },
                                    onClick = { menu = false; vm.agentSend.value = t.id to a },
                                )
                            }
                            vm.webLink(t)?.let { link ->
                                DropdownMenuItem(
                                    text = { Text("Copy link") },
                                    leadingIcon = { Icon(Icons.Outlined.Link, null) },
                                    onClick = {
                                        menu = false
                                        clipboard.setText(AnnotatedString(link))
                                        vm.message.value = "Link copied"
                                    },
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("Delete", color = PrioHigh) },
                                leadingIcon = { Icon(Icons.Outlined.Delete, null, tint = PrioHigh) },
                                onClick = { menu = false; vm.delete(t); onClose() },
                            )
                        }
                    }
                },
            )
        },
        // Tags and subtasks stay at the bottom of the screen, above the keyboard.
        bottomBar = {
            Column(Modifier.fillMaxWidth().background(extra.card).navigationBarsPadding().imePadding()) {
                HorizontalDivider(color = extra.divider)
                Box(Modifier.fillMaxWidth().clickable { showTags = true }.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Outlined.Sell, "Tags", tint = extra.textTertiary, modifier = Modifier.size(18.dp))
                        if (tagTitles.isEmpty()) Text("Add tags", fontSize = 13.sp, color = extra.textTertiary)
                        for (id in t.labelIdList) data.labelMap[id]?.let { LabelChip(it) }
                    }
                    LabelMenu(showTags, data.labels, tagTitles, { vm.setLabels(taskId, it) }, { showTags = false })
                }
                SubtaskAddRow(vm, t)
                Spacer(Modifier.size(4.dp))
            }
        },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState())) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                TaskCheckbox(t.done, t.priority, { vm.toggleDone(t) }, wontDo = t.wontDo)
                Row(
                    Modifier.clip(RoundedCornerShape(6.dp)).clickable { showDate = true }.padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val c = when {
                        t.dueDate == null -> extra.textTertiary
                        !t.done && org.opentick.android.util.deadlineOf(t)?.let { isOverdue(it) } == true -> org.opentick.android.ui.theme.Overdue
                        else -> Accent
                    }
                    Icon(Icons.Outlined.CalendarToday, null, tint = c, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(org.opentick.android.util.formatSchedule(t.dueDate, t.startDate, t.endDate) ?: "Date & Reminder", color = c, fontSize = 15.sp)
                    if (reminders.isNotEmpty()) {
                        Spacer(Modifier.width(6.dp))
                        Icon(Icons.Outlined.Alarm, "Reminder", tint = c, modifier = Modifier.size(16.dp))
                    }
                    if (t.isRepeating) {
                        Spacer(Modifier.width(6.dp))
                        Icon(Icons.Outlined.Repeat, "Repeats", tint = c, modifier = Modifier.size(16.dp))
                    }
                }
                Spacer(Modifier.weight(1f))
                Box {
                    IconButton(onClick = { showPrio = true }) {
                        Icon(if (t.priority > 0) Icons.Filled.Flag else Icons.Outlined.Flag, "Priority", tint = priorityColor(t.priority, extra.textTertiary))
                    }
                    PriorityMenu(showPrio, t.priority, { p -> vm.update(taskId) { it.copy(priority = p) } }, { showPrio = false })
                }
            }
            HorizontalDivider(color = extra.divider)
            // A subtask links back to its parent.
            t.parentId?.let { pid -> data.tasks.firstOrNull { it.id == pid && !it.deleted } }?.let { parent ->
                Row(
                    Modifier.fillMaxWidth().clickable { vm.openTaskId.value = parent.id }.padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Outlined.SubdirectoryArrowLeft, null, tint = extra.textTertiary, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(parent.title.ifBlank { "Untitled" }, fontSize = 13.sp, color = extra.textSecondary, maxLines = 1)
                }
            }
            val plain = TextFieldDefaults.colors(
                focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
                focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
            )
            var titleFocused by remember { mutableStateOf(false) }
            val titleField = rememberVoiceField(title ?: t.title) { title = it.replace("\n", " ") }
            TextField(
                value = titleField.value,
                onValueChange = titleField::update,
                trailingIcon = { VoiceButton(titleField, titleFocused) },
                textStyle = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = if (t.done) extra.textTertiary else MaterialTheme.colorScheme.onBackground),
                placeholder = { Text("What would you like to do?", fontSize = 20.sp) },
                colors = plain,
                modifier = Modifier.fillMaxWidth().onFocusChanged { titleFocused = it.isFocused },
            )
            val text = desc ?: t.description
            if (editingDesc || text.isBlank()) {
                val focus = remember { androidx.compose.ui.focus.FocusRequester() }
                var notesFocused by remember { mutableStateOf(false) }
                val notes = rememberVoiceField(text) { desc = it }
                TextField(
                    value = notes.value,
                    onValueChange = notes::update,
                    trailingIcon = { VoiceButton(notes, notesFocused) },
                    placeholder = { Text("Description", color = extra.textTertiary) },
                    colors = plain,
                    textStyle = TextStyle(fontSize = 15.sp, color = MaterialTheme.colorScheme.onBackground, lineHeight = 22.sp),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus).onFocusChanged { notesFocused = it.isFocused },
                    minLines = 4,
                )
                LaunchedEffect(editingDesc) { if (editingDesc) runCatching { focus.requestFocus() } }
            } else {
                MarkdownText(
                    text,
                    Modifier.fillMaxWidth().clickable { editingDesc = true }.padding(horizontal = 16.dp, vertical = 12.dp),
                    onToggleCheck = { line -> desc = toggleCheck(text, line) },
                )
            }
            if (t.isRepeating || reminders.isNotEmpty()) {
                val anchor = t.dueDate?.toLocalDate()
                Text(
                    listOfNotNull(
                        reminders.takeIf { it.isNotEmpty() }?.joinToString(", ") { reminderLabel(it) }?.let { "Reminder: $it" },
                        t.repeatSpec()?.let { "Repeats ${describeRepeat(it, anchor).replaceFirstChar { c -> c.lowercase() }}. Completing it moves it to the next date once synced." },
                    ).joinToString("\n"),
                    fontSize = 12.sp, color = extra.textTertiary,
                    modifier = Modifier.clickable { showDate = true }.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
            SubtaskSection(vm, t, data)
            Spacer(Modifier.size(24.dp))
            Text(
                when {
                    mode == org.opentick.android.data.AccountMode.LOCAL -> "Saved on this device"
                    t.serverId == null || t.dirty -> "Saved on this device, syncs when online"
                    else -> "Synced"
                },
                fontSize = 12.sp, color = extra.textTertiary,
                modifier = Modifier.padding(horizontal = 16.dp).background(Color.Transparent),
            )
        }
    }

    extraSheet?.let { sheet ->
        ModalBottomSheet(
            onDismissRequest = { extraSheet = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = extra.card,
            shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
        ) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().imePadding().padding(bottom = 16.dp)) {
                when (sheet) {
                    DetailSheet.ASSIGNEES -> {
                        SectionHeaderSmall("Assignees")
                        AssigneeSection(vm, t, data)
                    }
                    DetailSheet.ATTACHMENTS -> AttachmentSection(vm, t)
                    DetailSheet.COMMENTS -> CommentSection(vm, t)
                }
            }
        }
    }

    if (showDate) {
        DueDateSheet(
            t.dueDate, { d -> vm.update(taskId) { it.copy(dueDate = d) }; showDate = false }, { showDate = false },
            detail = DateDetail(
                reminders, t.repeatSpec(),
                reminderRelativeTo = org.opentick.android.util.reminderRelation(t),
                deadlineMode = org.opentick.android.util.isDeadlineMode(t),
                // Stored only when it differs from the setting, so the task follows later changes of it.
                onDeadlineMode = { on -> vm.update(taskId) { it.copy(deadlineMode = on.takeIf { v -> v != org.opentick.android.util.ScheduleSettings.deadlineMode }) } },
            ) { due, rem, rep ->
                vm.update(taskId) {
                    val r = rep ?: RepeatFields(it.repeatRule, it.repeatAfter, it.repeatMode)
                    it.copy(dueDate = due, reminders = encodeReminders(rem), repeatRule = r.rule, repeatAfter = r.after, repeatMode = r.mode)
                }
                showDate = false
            },
        )
    }
}
