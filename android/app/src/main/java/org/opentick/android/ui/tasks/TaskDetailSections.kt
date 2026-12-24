package org.opentick.android.ui.tasks

import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.InsertDriveFile
import androidx.compose.material.icons.outlined.PersonAdd
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.opentick.android.data.AccountMode
import org.opentick.android.data.ApiAssignee
import org.opentick.android.data.TaskEntity
import org.opentick.android.data.parseAssignees
import org.opentick.android.data.parseServerDate
import org.opentick.android.ui.Data
import org.opentick.android.ui.MainViewModel
import org.opentick.android.ui.components.MarkdownText
import org.opentick.android.ui.theme.Accent
import org.opentick.android.ui.theme.LocalExtra
import org.opentick.android.util.formatDueLong

private val plainField
    @Composable get() = TextFieldDefaults.colors(
        focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
        focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
    )

@Composable
private fun SectionTitle(title: String, extra: String? = null, trailing: @Composable (() -> Unit)? = null) {
    val p = LocalExtra.current
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 14.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = p.textSecondary)
        if (extra != null) {
            Spacer(Modifier.width(6.dp))
            Text(extra, fontSize = 13.sp, color = p.textTertiary)
        }
        Spacer(Modifier.weight(1f))
        trailing?.invoke()
    }
}

/** Every subtask below [parentId], at any depth. */
fun descendants(parentId: Long, tasks: List<TaskEntity>): List<TaskEntity> {
    val byParent = tasks.filter { !it.deleted && it.parentId != null }.groupBy { it.parentId!! }
    val out = ArrayList<TaskEntity>()
    val seen = HashSet<Long>()
    fun walk(id: Long) {
        for (c in byParent[id].orEmpty()) if (seen.add(c.id)) { out += c; walk(c.id) }
    }
    walk(parentId)
    return out
}

/**
 * Subtasks of a task (web SubtaskList.vue): tick them off, open them, swipe to
 * delete, and long press and drag to reorder (the list's manual order). Shows
 * nothing when there are none; [SubtaskAddRow] at the bottom of the screen adds them.
 */
@Composable
fun SubtaskSection(vm: MainViewModel, parent: TaskEntity, data: Data) {
    val positions = vm.positions.collectAsState().value[parent.projectId].orEmpty()
    LaunchedEffect(parent.projectId) { vm.loadPositions(parent.projectId) }
    val subs = descendants(parent.id, data.tasks).sortedWith(
        compareBy<TaskEntity> { it.done }.thenBy { t -> t.serverId?.let { positions[it] } ?: Double.MAX_VALUE }.thenBy { it.created }.thenBy { it.id },
    )
    if (subs.isEmpty()) return
    val direct = subs.filter { it.parentId == parent.id }
    SectionTitle("Subtasks", "${direct.count { it.done }}/${direct.size}")
    val server = vm.prefs.mode.collectAsState().value == AccountMode.SERVER
    TaskRows(
        subs, vm, data, showProject = false, onDelete = { vm.delete(it) },
        onDrop = if (!server) null else RowDrop { d, t, z ->
            vm.extras.drop(parent.projectId, data.projectMap[parent.projectId]?.serverId, subs.filter { !it.done }, d, t, z, custom = true, toCustom = {})
        },
    )
}

/** "Add subtask" for the bottom of the task screen, styled like the tags row; tap it to type one. */
@Composable
fun SubtaskAddRow(vm: MainViewModel, parent: TaskEntity) {
    val p = LocalExtra.current
    var adding by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()

    fun add() {
        val title = draft.trim()
        if (title.isEmpty()) return
        draft = ""
        scope.launch { vm.repo.createTask(title = title, projectId = parent.projectId, parentId = parent.id) }
    }

    if (adding) {
        val focus = remember { FocusRequester() }
        TextField(
            draft, { draft = it.replace("\n", "") },
            placeholder = { Text("Add subtask", fontSize = 13.sp, color = p.textTertiary) },
            singleLine = true, colors = plainField,
            textStyle = TextStyle(fontSize = 14.sp, color = p.text),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { if (draft.isBlank()) adding = false else add() }),
            leadingIcon = { Icon(Icons.Outlined.Checklist, null, tint = p.textTertiary, modifier = Modifier.size(18.dp)) },
            trailingIcon = { IconButton(onClick = { add(); adding = false }) { Icon(Icons.Outlined.Check, "Add", tint = Accent) } },
            modifier = Modifier.fillMaxWidth().focusRequester(focus),
        )
        LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    } else {
        Row(Modifier.fillMaxWidth().clickable { adding = true }.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.Checklist, null, tint = p.textTertiary, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("Add subtask", fontSize = 13.sp, color = p.textTertiary)
        }
    }
}

@Composable
private fun Initial(name: String) {
    Box(Modifier.size(22.dp).clip(CircleShape).background(Accent.copy(alpha = 0.15f)), contentAlignment = Alignment.Center) {
        Text(name.take(1).uppercase(), fontSize = 11.sp, color = Accent, fontWeight = FontWeight.SemiBold)
    }
}

/** Who the task is assigned to; tap + to assign the list's members (online). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AssigneeSection(vm: MainViewModel, task: TaskEntity, data: Data) {
    val p = LocalExtra.current
    val assigned = remember(task.assignees) { parseAssignees(task.assignees) }
    val members by vm.extras.members.collectAsState()
    var open by remember { mutableStateOf(false) }
    Row(Modifier.padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (assigned.isEmpty()) Text("No assignees", fontSize = 13.sp, color = p.textTertiary)
            for (a in assigned) Row(
                Modifier.clip(RoundedCornerShape(12.dp)).background(p.page).padding(start = 3.dp, end = 8.dp, top = 3.dp, bottom = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Initial(a.display)
                Spacer(Modifier.width(5.dp))
                Text(a.display, fontSize = 13.sp, color = p.text)
            }
        }
        Box {
            IconButton(onClick = { open = true; vm.extras.loadMembers(data.projectMap[task.projectId]?.serverId) }) {
                Icon(Icons.Outlined.PersonAdd, "Assign", tint = p.textTertiary)
            }
            DropdownMenu(open, { open = false }, containerColor = p.card) {
                if (members.isEmpty()) DropdownMenuItem(text = { Text("Loading…", color = p.textTertiary) }, onClick = {}, enabled = false)
                for (m in members) {
                    val on = assigned.any { it.id == m.id }
                    DropdownMenuItem(
                        text = { Text(m.display) },
                        leadingIcon = { Initial(m.display) },
                        trailingIcon = { if (on) Icon(Icons.Outlined.Check, null, tint = Accent) },
                        onClick = { vm.extras.setAssigned(task.id, m, !on); open = false },
                    )
                }
            }
        }
    }
}

private fun sizeLabel(bytes: Long): String = when {
    bytes >= 1 shl 20 -> "%.1f MB".format(bytes / 1048576.0)
    bytes >= 1024 -> "${bytes / 1024} KB"
    else -> "$bytes B"
}

/** The task's files (web TaskAttachments.vue): open, add and delete them (online). */
@Composable
fun AttachmentSection(vm: MainViewModel, task: TaskEntity) {
    val p = LocalExtra.current
    val ctx = LocalContext.current
    val state by vm.extras.attachments.collectAsState()
    val scope = rememberCoroutineScope()
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val loaded = withContext(Dispatchers.IO) {
                runCatching {
                    val name = ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                        if (c.moveToFirst()) c.getString(0) else null
                    } ?: "file"
                    val bytes = ctx.contentResolver.openInputStream(uri)!!.use { it.readBytes() }
                    Triple(name, bytes, ctx.contentResolver.getType(uri) ?: "application/octet-stream")
                }.getOrNull()
            }
            if (loaded == null) vm.message.value = "Couldn't read that file" else vm.extras.upload(task.id, loaded.first, loaded.second, loaded.third)
        }
    }
    SectionTitle("Attachments", state.items.size.takeIf { it > 0 }?.toString()) {
        if (state.error == null) IconButton(onClick = { pick.launch("*/*") }) { Icon(Icons.Outlined.AttachFile, "Add attachment", tint = p.textTertiary) }
    }
    when {
        state.loading -> CircularProgressIndicator(Modifier.padding(16.dp).size(18.dp), strokeWidth = 2.dp, color = p.textTertiary)
        state.error != null -> Text(state.error!!, fontSize = 13.sp, color = p.textTertiary, modifier = Modifier.padding(horizontal = 16.dp))
        state.items.isEmpty() -> Text("No attachments", fontSize = 13.sp, color = p.textTertiary, modifier = Modifier.padding(horizontal = 16.dp))
    }
    for (a in state.items) {
        Row(
            Modifier.fillMaxWidth().clickable {
                vm.extras.download(task.id, a, ctx.cacheDir) { file, mime ->
                    val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", file)
                    val view = Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    runCatching { ctx.startActivity(Intent.createChooser(view, a.file?.name ?: "Open")) }
                        .onFailure { vm.message.value = "No app can open this file" }
                }
            }.padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Outlined.InsertDriveFile, null, tint = Accent, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(a.file?.name ?: "File", fontSize = 14.sp, color = p.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(sizeLabel(a.file?.size ?: 0), fontSize = 12.sp, color = p.textTertiary)
            }
            IconButton(onClick = { vm.extras.deleteAttachment(task.id, a) }) { Icon(Icons.Outlined.Close, "Delete attachment", tint = p.textTertiary, modifier = Modifier.size(18.dp)) }
        }
    }
}

/** Comments (web TaskComments.vue): read them, write one, delete your own (online). */
@Composable
fun CommentSection(vm: MainViewModel, task: TaskEntity) {
    val p = LocalExtra.current
    val state by vm.extras.comments.collectAsState()
    var draft by remember { mutableStateOf("") }
    SectionTitle("Comments", state.items.size.takeIf { it > 0 }?.toString())
    when {
        state.loading -> CircularProgressIndicator(Modifier.padding(16.dp).size(18.dp), strokeWidth = 2.dp, color = p.textTertiary)
        state.error != null -> Text(state.error!!, fontSize = 13.sp, color = p.textTertiary, modifier = Modifier.padding(horizontal = 16.dp))
    }
    for (c in state.items) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp)) {
            Initial(c.author?.display ?: "?")
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(c.author?.display ?: "Someone", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = p.text)
                    Spacer(Modifier.width(8.dp))
                    parseServerDate(c.created)?.let { Text(formatDueLong(it), fontSize = 12.sp, color = p.textTertiary) }
                }
                MarkdownText(c.comment, fontSize = 14)
            }
            if (c.author?.username == vm.prefs.username) {
                IconButton(onClick = { vm.extras.deleteComment(task.id, c) }) { Icon(Icons.Outlined.Close, "Delete comment", tint = p.textTertiary, modifier = Modifier.size(16.dp)) }
            }
        }
    }
    if (state.error == null) {
        HorizontalDivider(color = p.divider, modifier = Modifier.padding(horizontal = 16.dp))
        TextField(
            draft, { draft = it },
            placeholder = { Text("Comment", color = p.textTertiary) },
            colors = plainField, maxLines = 5,
            trailingIcon = {
                IconButton(onClick = { vm.extras.addComment(task.id, draft); draft = "" }, enabled = draft.isNotBlank()) {
                    Icon(Icons.AutoMirrored.Filled.Send, "Send", tint = if (draft.isNotBlank()) Accent else p.textTertiary)
                }
            },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** Assignees from the task row, for quick display. */
fun assigneesOf(task: TaskEntity): List<ApiAssignee> = parseAssignees(task.assignees)
