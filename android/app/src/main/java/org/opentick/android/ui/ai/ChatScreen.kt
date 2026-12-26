package org.opentick.android.ui.ai

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.EventAvailable
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.max
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import org.opentick.android.ai.Answer
import org.opentick.android.ai.AnswerEnd
import org.opentick.android.ai.Approval
import org.opentick.android.ai.ApprovalState
import org.opentick.android.ai.Backend
import org.opentick.android.ai.Change
import org.opentick.android.ai.ChangeType
import org.opentick.android.ai.ChatMessage
import org.opentick.android.ai.Plan
import org.opentick.android.ai.PlanCard
import org.opentick.android.ai.ReplyBlock
import org.opentick.android.ai.ReplyPart
import org.opentick.android.ai.ReplyPart.Mention
import org.opentick.android.ai.ReplyPart.Words
import org.opentick.android.ai.readReply
import org.opentick.android.data.AgentChat
import org.opentick.android.data.TaskEntity
import org.opentick.android.data.chat
import org.opentick.android.data.deleteChat
import org.opentick.android.data.filter
import org.opentick.android.data.parseServerDate
import org.opentick.android.ui.Data
import org.opentick.android.ui.MainViewModel
import org.opentick.android.ui.Page
import org.opentick.android.ui.components.ConfirmDialog
import org.opentick.android.ui.components.OtButton
import org.opentick.android.ui.components.OtCard
import org.opentick.android.ui.components.PageHeader
import org.opentick.android.ui.components.TaskRowContent
import org.opentick.android.ui.tasks.DatePatch
import org.opentick.android.ui.theme.Accent
import org.opentick.android.ui.theme.LocalExtra
import org.opentick.android.ui.theme.PrioHigh
import org.opentick.android.util.formatDay
import org.opentick.android.util.formatSchedule
import org.opentick.android.util.formatTime
import org.opentick.android.util.splitEmoji
import org.opentick.android.util.toLocalDate

/** Priority names as the settings and pickers show them. */
private fun priorityName(priority: Int) = when {
    priority >= 3 -> "High"
    priority == 2 -> "Medium"
    priority == 1 -> "Low"
    else -> "None"
}

/** The chat with Hermes or Gemini. A page with [onBack], or a tab without. */
@Composable
fun ChatScreen(vm: MainViewModel, onBack: (() -> Unit)? = null) {
    val ai = vm.ai
    val p = LocalExtra.current
    val messages by ai.messages.collectAsState()
    val answering by ai.answering.collectAsState()
    val error by ai.error.collectAsState()
    val backend by ai.backend.collectAsState()
    val hermesOn by ai.hermesOn.collectAsState()
    val hasKey by ai.hasKey.collectAsState()
    val chats by ai.chats.collectAsState()
    val list = rememberLazyListState()
    var past by remember { mutableStateOf(false) }
    var partnerMenu by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) { vm.checkChats() }
    val answer = messages.lastOrNull()?.answer
    val nearEnd by remember { derivedStateOf { list.layoutInfo.run { (visibleItemsInfo.lastOrNull()?.index ?: 0) >= totalItemsCount - 1 } } }
    LaunchedEffect(messages.size, answering, error) { if (messages.isNotEmpty()) list.animateScrollToItem(messages.size) }
    // While an answer grows, only follow it if the user has not scrolled up to read.
    LaunchedEffect(answer?.text?.length, answer?.approvals?.size) { if (nearEnd && messages.isNotEmpty()) list.scrollToItem(messages.size) }

    Column(Modifier.fillMaxSize().background(p.page).then(if (onBack != null) Modifier.navigationBarsPadding() else Modifier).imePadding()) {
        PageHeader("Chat", onBack = onBack, titleExtra = {
            if (hermesOn && hasKey) Box {
                TextButton(onClick = { partnerMenu = true }) { Text(if (backend == Backend.HERMES) "Hermes ▾" else "Gemini ▾", color = Accent) }
                DropdownMenu(partnerMenu, { partnerMenu = false }, containerColor = p.card) {
                    DropdownMenuItem(text = { Text("Hermes") }, onClick = { partnerMenu = false; ai.setChatWith(Backend.HERMES) })
                    DropdownMenuItem(text = { Text("Gemini") }, onClick = { partnerMenu = false; ai.setChatWith(Backend.GEMINI) })
                }
            }
        }) {
            IconButton(onClick = { vm.open(Page.PLAN) }) { Icon(Icons.Outlined.EventAvailable, "Plan my day", tint = p.icon) }
            if (backend == Backend.HERMES) IconButton(onClick = { past = true; vm.attempt { ai.loadChats() } }) { Icon(Icons.Outlined.History, "Past conversations", tint = p.icon) }
            IconButton(enabled = messages.isNotEmpty(), onClick = ai::clearChat) {
                Icon(Icons.Outlined.EditNote, "New chat", tint = if (messages.isNotEmpty()) p.icon else p.count, modifier = Modifier.size(28.dp))
            }
        }
        if (messages.isEmpty() && !answering && error.isEmpty()) {
            Box(Modifier.weight(1f)) { EmptyChat(vm, backend, canChat = hermesOn || hasKey, unread = chats.filter { it.unread }) }
        } else {
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), list, contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)) {
                items(messages, key = { it.id }) { m -> Message(vm, m) }
                item("status") {
                    val status = if (answering) statusOf(answer) else ""
                    if (status.isNotEmpty()) Text(status, fontSize = 13.sp, color = p.textTertiary, modifier = Modifier.padding(vertical = 8.dp))
                    if (error.isNotEmpty()) {
                        Text(error, fontSize = 14.sp, color = PrioHigh, modifier = Modifier.padding(top = 8.dp))
                        if (!hermesOn && !hasKey) TextButton(onClick = { vm.open(Page.AI_SETTINGS) }) { Text("Set up the chat", color = Accent) }
                        else if (messages.isNotEmpty()) TextButton(onClick = ai::retry) { Text("Try again", color = Accent) }
                    }
                }
            }
        }
        Compose(vm, answering)
    }
    if (past) PastChats(vm, chats) { past = false }
}

private val TASK_TOOL = Regex("^(tasks|projects|labels|task_comments)_")

/** What the partner is doing, "" when there is nothing to say. */
internal fun statusOf(answer: Answer?): String {
    val tool = answer?.tool.orEmpty()
    return when {
        tool.isEmpty() -> if (answer?.text.isNullOrEmpty()) "Thinking…" else ""
        // The card asks; nothing goes on until it is answered.
        answer!!.approvals.any { it.state == ApprovalState.WAITING } -> ""
        TASK_TOOL.containsMatchIn(tool) -> "Looking at your tasks…"
        tool.startsWith("web_") -> "Searching the web…"
        else -> "Using ${tool.replace('_', ' ')}…"
    }
}

@Composable
private fun EmptyChat(vm: MainViewModel, backend: Backend, canChat: Boolean, unread: List<AgentChat>) {
    val p = LocalExtra.current
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        if (!canChat) {
            Heading("Chat needs Hermes or a Gemini key")
            Hint("Connect your own Hermes agent, or create a key in Google AI Studio. Plan my day also works without them.")
            OtButton("Set up the chat") { vm.open(Page.AI_SETTINGS) }
            Example("Plan my day") { vm.ai.send("Plan my day") }
            return@Column
        }
        if (unread.isNotEmpty()) {
            Heading("New from Hermes")
            for (c in unread) Example(c.title) { vm.ai.openChat(c.id) }
            Spacer(Modifier.height(24.dp))
        }
        Heading("What would you like to know or change?")
        Hint(
            if (backend == Backend.HERMES) "I can read your tasks, lists and contacts and search the web. You approve every change to your tasks."
            else "I can see your open tasks and this week's events. You approve every change.",
        )
        val examples = listOf(
            "Plan my day", "What should I do first today?", "Move my overdue tasks to tomorrow",
            // Hermes sees no calendar, and Gemini can't search the web.
            if (backend == Backend.HERMES) "Look up the opening hours of the town hall and add a task" else "When am I free for two hours this week?",
        )
        for (e in examples) Example(e) { vm.ai.send(e) }
    }
}

@Composable
private fun Heading(text: String) = Text(text, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = LocalExtra.current.text, textAlign = TextAlign.Center)

@Composable
private fun Hint(text: String) =
    Text(text, fontSize = 14.sp, lineHeight = 20.sp, color = LocalExtra.current.textSecondary, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 8.dp, bottom = 16.dp))

@Composable
private fun Example(text: String, onClick: () -> Unit) {
    val p = LocalExtra.current
    Text(
        text, fontSize = 15.sp, color = p.text, textAlign = TextAlign.Center,
        modifier = Modifier.padding(top = 8.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(p.card).clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 13.dp),
    )
}

@Composable
private fun Compose(vm: MainViewModel, answering: Boolean) {
    val ai = vm.ai
    val p = LocalExtra.current
    val runId by ai.runId.collectAsState()
    val stopping by ai.stopping.collectAsState()
    var text by rememberSaveable { mutableStateOf("") }
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.Bottom) {
        TextField(
            text, { text = it.take(4000) },
            placeholder = { Text("Ask about your tasks, or say what to change", color = p.textTertiary, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            maxLines = 6,
            shape = RoundedCornerShape(22.dp),
            colors = TextFieldDefaults.colors(
                focusedContainerColor = p.card, unfocusedContainerColor = p.card,
                focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
            ),
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(8.dp))
        val stop = answering && runId.isNotEmpty()
        val enabled = if (stop) !stopping else text.isNotBlank() && !answering
        IconButton(
            enabled = enabled,
            onClick = {
                if (stop) vm.attempt { ai.stopAnswer() }
                else { ai.send(text); text = "" }
            },
            modifier = Modifier.padding(bottom = 4.dp).size(48.dp).clip(CircleShape).background(if (enabled) Accent else p.divider),
        ) {
            Icon(if (stop) Icons.Rounded.Stop else Icons.Rounded.ArrowUpward, if (stop) "Stop" else "Send", tint = Color.White)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PastChats(vm: MainViewModel, chats: List<AgentChat>, onDismiss: () -> Unit) {
    val p = LocalExtra.current
    val current by vm.ai.chatId.collectAsState()
    var deleting by remember { mutableStateOf<AgentChat?>(null) }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = p.card) {
        LazyColumn(Modifier.navigationBarsPadding().padding(bottom = 12.dp)) {
            item { Text("Past conversations", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = p.text, modifier = Modifier.padding(horizontal = 22.dp, vertical = 8.dp)) }
            if (chats.isEmpty()) item { Text("No conversations yet", color = p.textTertiary, modifier = Modifier.padding(22.dp)) }
            items(chats, key = { it.id }) { c ->
                Row(
                    Modifier.fillMaxWidth().background(if (c.id == current) p.selected else Color.Transparent)
                        .clickable { onDismiss(); vm.ai.openChat(c.id) }.padding(start = 22.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(c.title, fontSize = 15.sp, color = p.text, fontWeight = if (c.unread) FontWeight.Bold else null, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        parseServerDate(c.updated)?.let { Text(formatDay(it.toLocalDate()), fontSize = 12.sp, color = p.textTertiary) }
                    }
                    if (c.unread) Box(Modifier.size(8.dp).clip(CircleShape).background(Accent))
                    IconButton(onClick = { deleting = c }) { Icon(Icons.Outlined.Delete, "Delete", tint = p.count) }
                }
            }
        }
    }
    deleting?.let { c ->
        ConfirmDialog("Delete conversation?", "“${c.title}” is deleted in Hermes too.", "Delete", { deleting = null }) { vm.attempt { vm.ai.deleteChat(c.id) } }
    }
}

// ─── Messages ─────────────────────────────────────────────────────────

@Composable
private fun Message(vm: MainViewModel, m: ChatMessage) {
    val p = LocalExtra.current
    if (m.fromUser) {
        Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.CenterEnd) {
            SelectionContainer {
                Text(
                    m.text, fontSize = 15.sp, lineHeight = 21.sp, color = Color.White,
                    modifier = Modifier.widthIn(max = 300.dp).clip(RoundedCornerShape(18.dp, 18.dp, 4.dp, 18.dp)).background(Accent).padding(horizontal = 14.dp, vertical = 10.dp),
                )
            }
        }
        return
    }
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (a in m.answer?.approvals.orEmpty()) ApprovalCard(vm, m.id, a)
        Reply(vm, m)
        if (m.answer?.end == AnswerEnd.STOPPED) Text("Stopped", fontSize = 13.sp, color = p.textTertiary)
        m.plan?.let { PlanCardView(vm, m, it) }
        if (m.changes.isNotEmpty()) Changes(vm, m)
    }
}

@Composable
private fun Reply(vm: MainViewModel, m: ChatMessage) {
    val p = LocalExtra.current
    val data by vm.data.collectAsState()
    val text = m.answer?.shownText ?: m.text
    val blocks = remember(text) { readReply(text) }
    val byId = remember(data.tasks, m.serverIds) { if (m.serverIds) data.tasks.filter { it.serverId != null }.associateBy { it.serverId!! } else data.tasks.associateBy { it.id } }
    for (b in blocks) when (b) {
        is ReplyBlock.Text -> SelectionContainer {
            Text(
                buildAnnotatedString {
                    for (part in b.parts) when (part) {
                        is ReplyPart.Words -> append(part.text)
                        is ReplyPart.Mention -> {
                            val task = byId[part.id]
                            if (task == null) append(part.title)
                            else withLink(LinkAnnotation.Clickable("task", TextLinkStyles(SpanStyle(color = Accent, fontWeight = FontWeight.Medium))) { vm.openTaskId.value = task.id }) { append(task.title) }
                        }
                    }
                },
                fontSize = 15.sp, lineHeight = 22.sp, color = p.text,
            )
        }
        is ReplyBlock.Tasks -> OtCard {
            for (mention in b.tasks) {
                val task = byId[mention.id]
                if (task != null) TaskRowContent(
                    task, data.projectMap[task.projectId], task.labelIdList.mapNotNull { data.labelMap[it] }, showProject = true,
                    onToggle = { vm.toggleDone(task) }, onClick = { vm.openTaskId.value = task.id }, onLongClick = { vm.actionsTaskId.value = task.id },
                ) else if (mention.title.isNotEmpty()) Text(mention.title, fontSize = 15.sp, color = p.textTertiary, modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp))
            }
        }
    }
}

private val ISO_TIME = Regex("""^[1-9]\d{3}-\d\d-\d\dT[\d:.]+(Z|[+-]\d\d:\d\d)$""")

/** An argument of a change Hermes asks for, in words: ids become names where that is certain. */
internal fun showArgument(tool: String, key: String, value: JsonElement, data: Data): String {
    val primitive = value as? JsonPrimitive ?: return value.toString()
    val id = primitive.longOrNull
    if (key in setOf("project", "project_id", "projectid")) {
        data.projects.firstOrNull { it.serverId != null && it.serverId == id }?.let { return splitEmoji(it.title).second }
    }
    if (tool == "tasks_update" && key in setOf("id", "task", "task_id", "projecttask")) {
        data.tasks.firstOrNull { it.serverId != null && it.serverId == id }?.let { return it.title }
    }
    if (!primitive.isString) return if (key == "priority" && id != null) priorityName(id.toInt()) else primitive.content
    val time = if (ISO_TIME.matches(primitive.content)) parseServerDate(primitive.content) else null
    return if (time != null) "${formatDay(time.toLocalDate())} ${formatTime(time)}" else primitive.content
}

@Composable
internal fun ApprovalCard(vm: MainViewModel, messageId: Long, a: Approval) {
    val p = LocalExtra.current
    val data by vm.data.collectAsState()
    var busy by remember { mutableStateOf(false) }
    fun decide(approve: Boolean) {
        if (busy) return
        busy = true
        vm.attempt { try { vm.ai.decide(messageId, a, approve) } finally { busy = false } }
    }
    OtCard {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val title = when (a.tool) {
                "tasks_create" -> "Create a task"
                "tasks_update" -> "Change a task"
                "" -> ""
                else -> "Wants to use ${a.tool.replace('_', ' ')}"
            }
            if (title.isNotEmpty()) Text(title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = p.text)
            // Every argument, also unknown ones: the user has to see all they allow.
            if (a.arguments != null) for ((key, value) in a.arguments) Row {
                Text(key.replace('_', ' '), fontSize = 13.sp, color = p.textTertiary, modifier = Modifier.width(100.dp))
                Text(showArgument(a.tool, key, value, data), fontSize = 14.sp, color = p.text, modifier = Modifier.weight(1f))
            } else Text(a.detail, fontSize = 13.sp, fontFamily = FontFamily.Monospace, color = p.text)
            when (a.state) {
                ApprovalState.WAITING -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OtButton("Approve", enabled = !busy) { decide(true) }
                    OtButton("Deny", primary = false, enabled = !busy) { decide(false) }
                }
                ApprovalState.APPROVED -> Text("Approved", fontSize = 13.sp, color = p.textTertiary)
                ApprovalState.DENIED -> Text("Denied", fontSize = 13.sp, color = p.textTertiary)
                ApprovalState.CLOSED -> Text("No longer open", fontSize = 13.sp, color = p.textTertiary)
            }
        }
    }
}

private fun shownDates(t: DatePatch) = formatSchedule(t.due, t.start, t.end) ?: "No date"

/** What a change does, compared with the task as it is now. */
private fun details(c: Change, task: TaskEntity?, applied: Boolean): String {
    if (c.type == ChangeType.COMPLETE) return "Mark as done"
    return buildList {
        if (c.type == ChangeType.CREATE) add("New task")
        if (c.type == ChangeType.UPDATE && c.title != null && !applied) add("→ ${c.title}")
        if (c.schedule != null) {
            val next = shownDates(c.schedule)
            add(if (c.type == ChangeType.UPDATE && task != null && !applied) "${shownDates(DatePatch(task.dueDate, task.startDate, task.endDate))} → $next" else next)
        }
        if (c.priority != null) add("Priority: ${priorityName(c.priority)}")
    }.joinToString(" · ")
}

@Composable
private fun Changes(vm: MainViewModel, m: ChatMessage) {
    val p = LocalExtra.current
    val data by vm.data.collectAsState()
    OtCard {
        m.changes.forEachIndexed { i, (c, picked) ->
            val task = c.taskId?.let { id -> data.tasks.firstOrNull { it.id == id } }
            Row(Modifier.fillMaxWidth().clickable(enabled = !m.applied) { vm.ai.pick(m.id, i, !picked) }.padding(end = 16.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Checkbox(picked, { vm.ai.pick(m.id, i, it) }, enabled = !m.applied, colors = CheckboxDefaults.colors(checkedColor = Accent))
                Column(Modifier.weight(1f)) {
                    Text(
                        task?.title ?: c.title.orEmpty(), fontSize = 15.sp, color = p.text,
                        modifier = if (task != null) Modifier.clickable { vm.openTaskId.value = task.id } else Modifier,
                    )
                    Text(details(c, task, m.applied), fontSize = 13.sp, color = p.textTertiary)
                }
            }
        }
        Box(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp, top = 4.dp)) {
            if (m.applied) Text("Applied", fontSize = 13.sp, color = p.textTertiary)
            else OtButton("Apply changes", enabled = m.changes.any { it.picked }) {
                vm.attempt { vm.message.value = changesText(vm.ai.applyChanges(m.id)) }
            }
        }
    }
}

private fun changesText(n: Int) = if (n == 1) "1 change applied" else "$n changes applied"

@Composable
private fun PlanCardView(vm: MainViewModel, m: ChatMessage, card: PlanCard) {
    val p = LocalExtra.current
    val data by vm.data.collectAsState()
    val view by vm.ai.plan.collectAsState()
    val tasks = remember(data.tasks) { data.tasks.associateBy { it.id } }
    val blocks = card.plan.blocks.filter { it.taskId in tasks }
    val left = card.plan.left.filter { it in tasks }
    OtCard {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(formatDay(card.day), fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = p.text)
            if (card.summary.isNotEmpty()) Text(card.summary, fontSize = 14.sp, color = p.text)
            for (b in blocks) Row(Modifier.fillMaxWidth().clickable { vm.openTaskId.value = b.taskId }) {
                Text("${minuteText(b.start)} – ${minuteText(b.end)}", fontSize = 13.sp, color = p.textTertiary, modifier = Modifier.width(110.dp))
                Column(Modifier.weight(1f)) {
                    Text(tasks[b.taskId]!!.title, fontSize = 15.sp, color = p.text)
                    if (b.reason.isNotEmpty()) Text(b.reason, fontSize = 12.sp, color = p.textTertiary)
                }
            }
            if (blocks.isEmpty()) Text(if (left.isNotEmpty()) "There is no free time left for these tasks." else "Nothing left to plan for this day.", fontSize = 14.sp, color = p.textTertiary)
            if (left.isNotEmpty()) {
                Text("Not in the plan · ${left.size}", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = p.textSecondary)
                for (id in left) Text(tasks[id]!!.title, fontSize = 14.sp, color = p.textSecondary, modifier = Modifier.fillMaxWidth().clickable { vm.openTaskId.value = id })
            }
            if (card.note.isNotEmpty()) Text(card.note, fontSize = 13.sp, color = p.textTertiary)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (card.accepted) Text("Applied", fontSize = 13.sp, color = p.textTertiary)
                else if (blocks.isNotEmpty() && vm.ai.isCurrent(m, view)) OtButton("Accept plan", enabled = !view.state.planning) { vm.acceptPlan() }
                OtButton("Open planner", primary = false) {
                    vm.ai.showCardDay(card)
                    vm.open(Page.PLAN)
                }
            }
        }
    }
}
