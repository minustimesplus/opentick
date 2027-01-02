package org.opentick.android.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import org.opentick.android.data.AccountMode
import org.opentick.android.data.ApiAgentChat
import org.opentick.android.data.TaskEntity
import org.opentick.android.ui.Data
import org.opentick.android.ui.MainViewModel
import org.opentick.android.ui.components.PRIORITIES
import org.opentick.android.ui.components.PageHeader
import org.opentick.android.ui.components.TaskRowContent
import org.opentick.android.ui.components.VoiceButton
import org.opentick.android.ui.components.rememberVoiceField
import org.opentick.android.ui.theme.Accent
import org.opentick.android.ui.theme.LocalExtra
import org.opentick.android.ui.theme.PrioHigh
import org.opentick.android.util.formatDueLong
import org.opentick.android.util.splitEmoji
import java.time.OffsetDateTime

/** How often the open chat looks for messages written elsewhere, like the web. */
private const val SYNC_EVERY = 4000L

private val EXAMPLES = listOf(
    "What's due today?",
    "What should I do first?",
    "Look up the opening hours of the town hall and add a task",
)

/**
 * The chat with the user's Hermes agent, like the web's AI chat: one lasting
 * conversation, answers streaming in, approval cards for changes to tasks,
 * and tasks Hermes mentions as rows you can tick off and open.
 */
@Composable
fun ChatScreen(vm: MainViewModel) {
    val chat = vm.chat
    val p = LocalExtra.current
    val scope = rememberCoroutineScope()
    val mode by vm.prefs.mode.collectAsState()
    val setup by chat.setup.collectAsState()
    val messages by chat.messages.collectAsState()
    val answering by chat.answering.collectAsState()
    val error by chat.error.collectAsState()
    val data by vm.data.collectAsState()
    val byServerId = remember(data) { data.tasks.filter { it.serverId != null && !it.deleted }.associateBy { it.serverId!! } }
    var pastOpen by remember { mutableStateOf(false) }
    val server = mode == AccountMode.SERVER
    val ready = server && setup == HermesSetup.READY

    LaunchedEffect(mode) { if (server) chat.start() }
    LaunchedEffect(Unit) { chat.message.collect { if (it != null) { vm.message.value = it; chat.message.value = null } } }
    // Picks up what Hermes wrote elsewhere while the chat is on screen.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(ready) {
        if (!ready) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                delay(SYNC_EVERY)
                try {
                    chat.sync()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // Offline for now; the next look may work.
                }
            }
        }
    }

    Column(Modifier.fillMaxSize().imePadding()) {
        PageHeader("Hermes", actions = {
            if (ready) IconButton(onClick = {
                pastOpen = true
                scope.launch { runCatching { chat.loadChats() }.onFailure { if (it is Exception) vm.message.value = ChatStore.errorText(it) } }
            }) { Icon(Icons.Outlined.History, "Past conversations", tint = p.icon) }
        })
        Box(Modifier.weight(1f)) {
            when {
                !server -> Hint("Chat with Hermes", "Hermes needs a server account. Sign in under Settings → Account.")
                setup == HermesSetup.NOT_SET_UP -> Hint(
                    "Hermes isn't connected",
                    "Connect your Hermes agent in the web app under Settings → AI features → Hermes, then come back here.",
                    "Check again",
                ) { chat.start() }
                setup == HermesSetup.UNKNOWN -> Hint("Chat with Hermes", "Connect to the internet to see whether Hermes is set up.", "Try again") { chat.start() }
                else -> Messages(vm, messages, answering, error, byServerId, data)
            }
        }
        if (ready) Composer(vm, byServerId)
    }

    if (pastOpen) PastSheet(vm) { pastOpen = false }
}

@Composable
private fun Hint(title: String, text: String, action: String? = null, onAction: () -> Unit = {}) {
    val p = LocalExtra.current
    Column(Modifier.fillMaxSize().padding(28.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(Icons.Rounded.AutoAwesome, null, tint = Accent, modifier = Modifier.size(40.dp))
        Spacer(Modifier.size(14.dp))
        Text(title, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = p.text)
        Spacer(Modifier.size(6.dp))
        Text(text, fontSize = 14.sp, color = p.textSecondary, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        if (action != null) TextButton(onClick = onAction, modifier = Modifier.padding(top = 8.dp)) { Text(action, color = Accent) }
    }
}

@Composable
private fun Messages(
    vm: MainViewModel,
    messages: List<ChatMessage>,
    answering: Boolean,
    error: String?,
    byServerId: Map<Long, TaskEntity>,
    data: Data,
) {
    val p = LocalExtra.current
    val chat = vm.chat
    val chats by chat.chats.collectAsState()
    val runId by chat.runId.collectAsState()
    if (messages.isEmpty() && !answering && error == null) {
        Column(Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 24.dp), verticalArrangement = Arrangement.Bottom) {
            val unread = chats.filter { it.unread }
            if (unread.isNotEmpty()) {
                Text("New from Hermes", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = p.text)
                for (c in unread) Example(c.title.ifBlank { "Your conversation" }) { chat.open(c.id) }
                Spacer(Modifier.size(16.dp))
            }
            Text("What would you like to know or change?", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = p.text)
            Text(
                "I can read your tasks, lists and contacts and search the web. You approve every change to your tasks.",
                fontSize = 14.sp, color = p.textSecondary, modifier = Modifier.padding(top = 4.dp, bottom = 8.dp),
            )
            for (e in EXAMPLES) Example(e) { chat.send(e) }
        }
        return
    }
    val list = rememberLazyListState()
    // Newest at the bottom; the list stays there while an answer grows, unless scrolled up to read.
    LazyColumn(
        Modifier.fillMaxSize(),
        state = list,
        reverseLayout = true,
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 12.dp),
    ) {
        if (error != null) item(key = "error") {
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(error, fontSize = 14.sp, color = PrioHigh, modifier = Modifier.weight(1f, fill = false))
                if (messages.isNotEmpty()) TextButton(onClick = { chat.retry() }) { Text("Try again", color = Accent) }
            }
        }
        if (answering) {
            val status = ChatStore.status(messages.lastOrNull()?.answer)
            if (status.isNotEmpty()) item(key = "status") {
                Text(status, fontSize = 13.sp, color = p.textTertiary, modifier = Modifier.padding(vertical = 6.dp))
            }
        }
        items(messages.indices.reversed().toList(), key = { it }) { i ->
            Message(vm, messages[i], runId, byServerId, data)
        }
    }
    // A new message, or the start of an answer, shows the end.
    LaunchedEffect(messages.size, answering, error) { list.animateScrollToItem(0) }
}

@Composable
private fun Example(text: String, onClick: () -> Unit) {
    val p = LocalExtra.current
    Text(
        text, fontSize = 14.sp, color = p.text,
        modifier = Modifier.padding(vertical = 4.dp).clip(RoundedCornerShape(10.dp))
            .border(1.dp, p.divider, RoundedCornerShape(10.dp)).clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 9.dp),
    )
}

@Composable
private fun Message(vm: MainViewModel, m: ChatMessage, runId: String, byServerId: Map<Long, TaskEntity>, data: Data) {
    val p = LocalExtra.current
    val blocks = remember(m.shown) { readReply(m.shown) }
    val user = m.role == Role.USER
    Column(
        Modifier.fillMaxWidth().padding(vertical = 8.dp),
        horizontalAlignment = if (user) Alignment.End else Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        m.answer?.approvals?.forEach { ApprovalCard(vm, it, runId, byServerId, data) }
        for (b in blocks) when (b) {
            is ReplyBlock.Paragraph -> {
                val text = paragraph(vm, b.parts, byServerId)
                val modifier = if (user) Modifier.widthIn(max = 300.dp).clip(RoundedCornerShape(14.dp)).background(Accent.copy(alpha = 0.14f)).padding(horizontal = 12.dp, vertical = 8.dp)
                else Modifier
                SelectionContainer(modifier) { Text(text, fontSize = 15.sp, lineHeight = 22.sp, color = p.text) }
            }
            is ReplyBlock.Tasks -> Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(p.card)) {
                for (mention in b.tasks) {
                    val t = byServerId[mention.id]
                    if (t != null) TaskRowContent(
                        t, data.projectMap[t.projectId], t.labelIdList.mapNotNull { data.labelMap[it] }, true,
                        { vm.toggleDone(t) }, { vm.openTaskId.value = t.id }, { vm.actionsTaskId.value = t.id },
                    ) else if (mention.title.isNotEmpty()) Text(
                        mention.title, fontSize = 15.sp, color = p.textTertiary,
                        modifier = Modifier.padding(start = 44.dp, end = 12.dp, top = 12.dp, bottom = 12.dp),
                    )
                }
            }
        }
        if (m.answer?.end == AnswerEnd.STOPPED) Text("Stopped", fontSize = 12.sp, color = p.textTertiary)
    }
}

/** Text with its links and tasks clickable. A task that is gone shows Hermes' copy of its title. */
@Composable
private fun paragraph(vm: MainViewModel, parts: List<ReplyPart>, byServerId: Map<Long, TaskEntity>): AnnotatedString {
    val link = TextLinkStyles(SpanStyle(color = Accent, textDecoration = TextDecoration.Underline))
    val task = TextLinkStyles(SpanStyle(color = Accent, fontWeight = FontWeight.SemiBold))
    return buildAnnotatedString {
        for (part in parts) when (part) {
            is ReplyPart.Text -> append(part.text)
            is ReplyPart.Link -> withLink(LinkAnnotation.Url(part.href, link)) { append(part.label) }
            is ReplyPart.Mention -> {
                val t = byServerId[part.id]
                if (t == null) append(part.title)
                else withLink(LinkAnnotation.Clickable("task-${t.id}", task) { vm.openTaskId.value = t.id }) { append(t.title.ifBlank { part.title }) }
            }
        }
    }
}

@Composable
private fun ApprovalCard(vm: MainViewModel, a: Approval, runId: String, byServerId: Map<Long, TaskEntity>, data: Data) {
    val p = LocalExtra.current
    val title = when (a.tool) {
        "tasks_create" -> "Create a task"
        "tasks_update" -> "Change a task"
        "" -> ""
        else -> "Wants to use ${a.tool.replace('_', ' ')}"
    }
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(p.card).border(1.dp, p.divider, RoundedCornerShape(12.dp)).padding(14.dp),
    ) {
        if (title.isNotEmpty()) Text(title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = p.text, modifier = Modifier.padding(bottom = 8.dp))
        val args = a.arguments
        // Every argument, also unknown ones: the user has to see all they allow.
        if (args != null) for ((key, value) in args) {
            Row(Modifier.padding(vertical = 2.dp)) {
                Text(if (PROJECT_KEY.matches(key)) "List" else key.replace('_', ' ').replaceFirstChar { it.uppercase() }, fontSize = 13.sp, color = p.textTertiary, modifier = Modifier.width(96.dp))
                Text(argument(a.tool, key, value, byServerId, data), fontSize = 13.sp, color = p.text)
            }
        } else Text(a.detail, fontSize = 12.sp, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, color = p.text)
        Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            when (a.state) {
                ApprovalState.WAITING -> {
                    Button(onClick = { vm.chat.decide(a, true) }, enabled = runId.isNotEmpty(), colors = ButtonDefaults.buttonColors(containerColor = Accent)) { Text("Approve") }
                    Spacer(Modifier.width(8.dp))
                    OutlinedButton(onClick = { vm.chat.decide(a, false) }, enabled = runId.isNotEmpty()) { Text("Deny", color = p.text) }
                }
                ApprovalState.APPROVED -> Text("Approved", fontSize = 13.sp, color = p.textSecondary)
                ApprovalState.DENIED -> Text("Denied", fontSize = 13.sp, color = p.textSecondary)
                ApprovalState.CLOSED -> Text("No longer open", fontSize = 13.sp, color = p.textSecondary)
            }
        }
    }
}

private val PROJECT_KEY = Regex("^(project|project_id|projectid)$")
private val TASK_KEY = Regex("^(id|task|task_id|projecttask)$")
private val ISO_TIME = Regex("""^[1-9]\d{3}-\d\d-\d\dT[\d:.]+(Z|[+-]\d\d:\d\d)$""")

/** An argument of an approval in words: lists and tasks by name, priorities and dates as the app shows them. */
internal fun argument(tool: String, key: String, value: JsonElement, byServerId: Map<Long, TaskEntity>, data: Data): String {
    val primitive = value as? JsonPrimitive
    val number = primitive?.takeIf { !it.isString }?.longOrNull
    if (number != null && PROJECT_KEY.matches(key)) {
        data.projects.firstOrNull { it.serverId == number }?.let { return splitEmoji(it.title).second }
    }
    if (number != null && tool == "tasks_update" && TASK_KEY.matches(key)) byServerId[number]?.let { return it.title }
    if (key == "priority" && primitive?.isString == false && primitive.doubleOrNull != null) {
        val level = primitive.doubleOrNull!!.toInt().coerceIn(0, 3)
        return PRIORITIES.first { it.first == level }.second
    }
    if (primitive?.isString == true) {
        val s = primitive.content
        if (ISO_TIME.matches(s)) runCatching { return formatDueLong(OffsetDateTime.parse(s).toInstant().toEpochMilli()) }
        return s
    }
    return value.toString()
}

@Composable
private fun Composer(vm: MainViewModel, byServerId: Map<Long, TaskEntity>) {
    val p = LocalExtra.current
    val chat = vm.chat
    val scope = rememberCoroutineScope()
    val answering by chat.answering.collectAsState()
    val runId by chat.runId.collectAsState()
    val stopping by chat.stopping.collectAsState()
    val aboutId by chat.about.collectAsState()
    val data by vm.data.collectAsState()
    val about = aboutId?.let { id -> data.tasks.firstOrNull { it.id == id && !it.deleted } }
    var text by remember { mutableStateOf("") }
    var focused by remember { mutableStateOf(false) }
    var sending by remember { mutableStateOf(false) }
    val field = rememberVoiceField(text) { text = it }

    fun send(value: String = text) {
        if (value.isBlank() || answering || sending) return
        val task = about
        if (task == null) {
            text = ""
            chat.send(value)
            return
        }
        // The task goes along as [[id|title]], which needs it on the server.
        sending = true
        scope.launch {
            try {
                val mention = vm.chatMention(task.id)
                text = ""
                chat.about.value = null
                chat.send("$mention\n$value")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                vm.message.value = e.message ?: "Couldn't send"
            } finally {
                sending = false
            }
        }
    }

    // No navigation bar padding: the tab bar below has it, and the keyboard's padding covers it while the tab bar is hidden.
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(bottom = 8.dp)) {
        if (about != null) Row(
            Modifier.padding(bottom = 6.dp).clip(RoundedCornerShape(8.dp)).background(p.card).padding(start = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(about.title.ifBlank { "Untitled" }, fontSize = 13.sp, color = p.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 260.dp))
            IconButton(onClick = { chat.about.value = null }, modifier = Modifier.size(32.dp)) { Icon(Icons.Rounded.Close, "Remove", tint = p.icon, modifier = Modifier.size(16.dp)) }
        }
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(p.card).padding(start = 4.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextField(
                value = field.value,
                onValueChange = field::update,
                placeholder = { Text("Message Hermes", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                maxLines = 6,
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
                    focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
                ),
                modifier = Modifier.weight(1f).heightIn(min = 48.dp).onFocusChanged { focused = it.isFocused },
            )
            VoiceButton(field, focused, inChat = true) { if (vm.prefs.voiceSendAi) send(field.value.text) }
            if (answering && runId.isNotEmpty()) {
                SendButton(Icons.Rounded.Stop, "Stop", enabled = !stopping) { chat.stop() }
            } else {
                SendButton(Icons.Rounded.ArrowUpward, "Send", enabled = text.isNotBlank() && !answering && !sending) { send() }
            }
        }
    }
}

@Composable
private fun SendButton(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.size(36.dp).clip(CircleShape).background(if (enabled) Accent else Accent.copy(alpha = 0.4f)).clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, label, tint = Color.White, modifier = Modifier.size(20.dp)) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PastSheet(vm: MainViewModel, onDismiss: () -> Unit) {
    val p = LocalExtra.current
    val chat = vm.chat
    val chats by chat.chats.collectAsState()
    val current by chat.chatId.collectAsState()
    var deleting by remember { mutableStateOf<ApiAgentChat?>(null) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = p.card) {
        Column(Modifier.navigationBarsPadding().padding(bottom = 12.dp)) {
            Text("Past conversations", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = p.text, modifier = Modifier.padding(horizontal = 22.dp, vertical = 6.dp))
            if (chats.isEmpty()) Text("No conversations yet", fontSize = 14.sp, color = p.textTertiary, modifier = Modifier.padding(horizontal = 22.dp, vertical = 12.dp))
            LazyColumn(Modifier.heightIn(max = 480.dp)) {
                items(chats, key = { it.id }) { c ->
                    Row(
                        Modifier.fillMaxWidth().background(if (c.id == current) p.selected else Color.Transparent)
                            .clickable { onDismiss(); chat.open(c.id) }.padding(start = 22.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                if (c.main) "Your conversation" else c.title.ifBlank { "Untitled" }, fontSize = 15.sp, color = p.text,
                                fontWeight = if (c.unread) FontWeight.SemiBold else null, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                            updatedLabel(c.updated)?.let { Text(it, fontSize = 12.sp, color = p.textTertiary) }
                        }
                        IconButton(onClick = { deleting = c }) { Icon(Icons.Outlined.Delete, "Delete", tint = p.icon, modifier = Modifier.size(20.dp)) }
                    }
                    HorizontalDivider(color = p.divider, modifier = Modifier.padding(start = 22.dp))
                }
            }
        }
    }
    deleting?.let { c ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete conversation?") },
            text = { Text("“${if (c.main) "Your conversation" else c.title}” is deleted in Hermes too. What Hermes remembered from it stays in its memory.") },
            confirmButton = { TextButton(onClick = { chat.delete(c.id); deleting = null }) { Text("Delete", color = PrioHigh) } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } },
        )
    }
}

private fun updatedLabel(updated: String): String? = runCatching {
    formatDueLong(OffsetDateTime.parse(updated).toInstant().toEpochMilli())
}.getOrNull()
