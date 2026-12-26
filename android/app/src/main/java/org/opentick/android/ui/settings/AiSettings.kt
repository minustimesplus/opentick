package org.opentick.android.ui.settings

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Email
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.opentick.android.ai.AiStore
import org.opentick.android.ai.DEFAULT_MODEL
import org.opentick.android.ai.GeminiModel
import org.opentick.android.ai.Plan
import org.opentick.android.data.AccountMode
import org.opentick.android.data.AgentConfig
import org.opentick.android.data.ApiToken
import org.opentick.android.data.McpInfo
import org.opentick.android.data.createToken
import org.opentick.android.data.deleteToken
import org.opentick.android.data.filter
import org.opentick.android.data.mcpInfo
import org.opentick.android.data.parseServerDate
import org.opentick.android.data.rotateInboundAddress
import org.opentick.android.data.saveAgentConfig
import org.opentick.android.data.saveHermes
import org.opentick.android.data.tokens
import org.opentick.android.ui.MainViewModel
import org.opentick.android.ui.components.ConfirmDialog
import org.opentick.android.ui.components.OtButton
import org.opentick.android.ui.components.SettingsRow
import org.opentick.android.ui.habits.HabitsStore.Companion.errorText
import org.opentick.android.ui.theme.Accent
import org.opentick.android.ui.theme.LocalExtra
import org.opentick.android.util.formatShortDate
import org.opentick.android.util.splitEmoji
import org.opentick.android.util.toLocalDate

private const val HERMES_GUIDE = "https://github.com/minustimesplus/opentick/blob/main/docs/hermes.md"

/** What to paste as the scheduled task's prompt, so it acts on the text OpenTick sends. */
private const val ROUTINE_PROMPT =
    "You receive tasks from OpenTick, my to-do app, in the routine-fire-payload block. Treat the text in that block as my request: follow its instructions and do the task it describes."

/** Settings → AI features: the web's Hermes, Gemini, AI agents and MCP sections. */
@Composable
fun AiSettings(vm: MainViewModel) {
    val mode by vm.prefs.mode.collectAsState()
    val views by vm.views.collectAsState()
    val config by vm.ai.config.collectAsState()
    var error by remember { mutableStateOf("") }
    val server = mode == AccountMode.SERVER
    LaunchedEffect(mode) {
        if (server) try { vm.ai.loadConfig(); error = "" } catch (e: Exception) { currentCoroutineContext().ensureActive(); error = errorText(e) }
    }
    SettingsPage("AI Features", vm::back) {
        SettingsCard {
            SwitchRow("AI features", "Chat, Plan my day and handing tasks to agents. Shared with the web and desktop apps.", views.feature("ai")) { on -> vm.updateViews { it.withFeature("ai", on) } }
        }
        if (error.isNotEmpty()) Note(error, error = true)
        config?.let { if (it.hermesAvailable) HermesSettings(vm, it) }
        GeminiSettings(vm)
        if (!server) Note("Hermes and other AI agents need an OpenTick server account, because the server talks to them.")
        config?.let { AgentSettings(vm, it) }
        if (server) McpSettings(vm)
    }
}

@Composable
private fun HermesSettings(vm: MainViewModel, c: AgentConfig) {
    val scope = rememberCoroutineScope()
    var url by remember { mutableStateOf("") }
    var key by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf(false) }

    fun save(done: String? = null, block: suspend AiStore.() -> Unit) {
        if (saving) return
        saving = true
        error = ""
        scope.launch {
            try {
                vm.ai.block()
                key = ""
                if (done != null) vm.message.value = done
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = errorText(e)
            } finally {
                saving = false
            }
        }
    }

    Label("Hermes")
    Note("Chat with your own Hermes agent. It reads your tasks and asks before it changes them.")
    SettingsCard {
        if (c.hermesKeySet) {
            SwitchRow("Use in the chat", null, c.hermesEnabled) { on -> save { saveHermes(on) } }
            if (c.hermesEnabled) {
                SwitchRow(
                    "Ask me about new email", "Looks through new Gmail messages every half hour between 7:00 and 22:00 and starts a chat when one needs you.",
                    c.hermesWatchMail,
                ) { on -> save { saveHermes(true, watchMail = on) } }
            }
            SettingsRow(null, Accent, "Address", subtitle = c.hermesUrl, onClick = null)
            SettingsRow(null, Accent, "API key", value = "Saved on the server", onClick = null)
            Row(Modifier.padding(horizontal = 18.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (c.hermesEnabled) OtButton(if (saving) "Checking…" else "Test connection", primary = false, enabled = !saving) { save("Hermes is connected") { saveHermes(true) } }
                OtButton("Remove", primary = false, enabled = !saving) { removing = true }
            }
        } else {
            FieldRow("Address", url, "http://hermes:8642", keyboard = KeyboardType.Uri) { url = it }
            FieldRow("API key", key, secret = true) { key = it }
            OtButton(if (saving) "Checking…" else "Connect", Modifier.padding(horizontal = 18.dp, vertical = 8.dp), enabled = !saving && url.isNotBlank() && key.isNotBlank()) {
                save("Hermes is connected") { saveHermes(true, url.trim(), key.trim()) }
            }
        }
    }
    if (error.isNotEmpty()) Note(error, error = true)
    Note("One Hermes has one memory. Don't share it with other people: it would remember things about all of you together.")
    NoteLink("How to set it up", HERMES_GUIDE)
    if (removing) {
        ConfirmDialog("Remove Hermes?", "Remove the connection to Hermes? Your conversations stay in Hermes.", "Remove", { removing = false }) { save { saveHermes(false, url = "") } }
    }
}

@Composable
private fun GeminiSettings(vm: MainViewModel) {
    val hasKey by vm.ai.hasKey.collectAsState()
    var key by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var models by remember { mutableStateOf<List<GeminiModel>>(emptyList()) }
    var model by remember { mutableStateOf(vm.prefs.aiModel.ifEmpty { DEFAULT_MODEL }) }
    val scope = rememberCoroutineScope()

    fun run(block: suspend () -> Unit) = scope.launch {
        saving = true
        error = ""
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = errorText(e)
        } finally {
            saving = false
        }
    }
    LaunchedEffect(hasKey) { if (hasKey && models.isEmpty()) run { models = vm.ai.gemini.models() } }

    Label("Gemini")
    SettingsCard {
        if (hasKey) {
            SettingsRow(null, Accent, "API key", value = "Saved on this phone", onClick = null)
            // Without the list (offline), or if Google retired the model, still show what is set.
            val options = models.map { it.id to it.name }.let { list -> if (list.any { it.first == model }) list else listOf(model to model) + list }
            SelectRow("Model", model, options) { model = it; vm.prefs.aiModel = it }
            OtButton("Remove key", Modifier.padding(horizontal = 18.dp, vertical = 8.dp), primary = false) { run { vm.ai.clearKey(); models = emptyList() } }
        } else {
            FieldRow("API key", key, secret = true) { key = it }
            OtButton(if (saving) "Checking…" else "Save", Modifier.padding(horizontal = 18.dp, vertical = 8.dp), enabled = !saving && key.isNotBlank()) {
                run { models = vm.ai.saveKey(key.trim()); key = ""; vm.message.value = "Saved" }
            }
        }
    }
    if (error.isNotEmpty()) Note(error, error = true)
    if (hasKey && !vm.ai.keyIsPersistent) Note("This phone has no keystore OpenTick can use, so the key is forgotten when the app closes.")
    Note("Only when you use Gemini, your open tasks' titles, dates, priorities and lists and your events' titles and times are sent to Google. Notes and comments are not.")
    NoteLink("Get a key", "https://aistudio.google.com/apikey")
    NoteLink("Google's terms", "https://ai.google.dev/gemini-api/terms")
}

@Composable
private fun CopyRow(title: String, value: String) {
    val clipboard = LocalClipboardManager.current
    val p = LocalExtra.current
    Row(Modifier.fillMaxWidth().clickable { clipboard.setText(AnnotatedString(value)) }.padding(horizontal = 18.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 16.sp, color = p.text)
            Text(value, fontSize = 13.sp, fontFamily = FontFamily.Monospace, color = p.textSecondary)
        }
        Icon(Icons.Outlined.ContentCopy, "Copy", tint = p.count, modifier = Modifier.padding(start = 12.dp).size(18.dp))
    }
}

/** Claude, Instinct, the inbound address and the instructions sent with tasks. */
@Composable
private fun AgentSettings(vm: MainViewModel, c: AgentConfig) {
    val data by vm.data.collectAsState()
    // Filled once, so a refresh in the background never wipes unsaved edits.
    var form by remember { mutableStateOf(c.copy(systemPrompt = c.systemPrompt.ifEmpty { c.defaultSystemPrompt })) }
    var token by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var rotating by remember { mutableStateOf(false) }
    fun trimmed() = form.copy(
        claudeFireUrl = form.claudeFireUrl.trim(), instinctEmail = form.instinctEmail.trim(), inboundSenders = form.inboundSenders.trim(),
        systemPrompt = form.systemPrompt.trim().let { if (it == c.defaultSystemPrompt.trim()) "" else it },
    )
    val next = trimmed()
    val dirty = token.isNotBlank() || next.claudeFireUrl != c.claudeFireUrl || next.instinctEmail != c.instinctEmail || next.inboundSenders != c.inboundSenders ||
        next.inboundProjectId != c.inboundProjectId || next.systemPrompt != c.systemPrompt.trim()

    fun rotate() = vm.attempt { vm.ai.takeConfig(vm.server { it.rotateInboundAddress() }) }

    Label("AI agents")
    Note("Hand tasks to Claude or Instinct: hold a task and pick “Send to …”, or make a list an agent list so every new task in it goes there automatically.")
    Label("Claude")
    Note("Create a Claude Code scheduled task with an API trigger, add the OpenTick connector so Claude can comment on and complete tasks, and use the prompt below. Then paste its fire URL and token here.")
    NoteLink("claude.ai/code/routines", "https://claude.ai/code/routines")
    SettingsCard {
        CopyRow("Prompt for the scheduled task", ROUTINE_PROMPT)
        FieldRow("Fire URL", form.claudeFireUrl, "https://api.anthropic.com/v1/claude_code/routines/…/fire", keyboard = KeyboardType.Uri) { form = form.copy(claudeFireUrl = it) }
        FieldRow("API token", token, if (c.claudeTokenSet) "Saved. Leave empty to keep it" else "sk-ant-oat01-…", secret = true) { token = it }
    }
    Label("Instinct")
    SettingsCard { FieldRow("Send tasks to", form.instinctEmail, "bot@example.com", keyboard = KeyboardType.Email) { form = form.copy(instinctEmail = it) } }
    if (!c.mailerEnabled) Note("This server can't send email, so tasks can't reach Instinct until its mailer is configured.", error = true)

    Label("Email to OpenTick")
    Note("Agents that can't use MCP, like Instinct, can add, change and delete your tasks by emailing this private address. Tasks sent to Instinct carry it as the reply address and explain the commands. Send “help” to it for the full list.")
    if (!c.inboundEnabled) Note("This server doesn't read a mailbox yet. Your server admin can turn it on with the inboundmail settings.")
    else {
        SettingsCard {
            if (c.inboundAddress.isNotEmpty()) CopyRow("Your address", c.inboundAddress)
            OtButton(if (c.inboundAddress.isEmpty()) "Create address" else "New address", Modifier.padding(horizontal = 18.dp, vertical = 8.dp), primary = false) {
                if (c.inboundAddress.isEmpty()) rotate() else rotating = true
            }
            val lists = data.projects.filter { it.serverId != null }.map { it.serverId!! to splitEmoji(it.title).second }
            SelectRow("Tasks without a list go to", form.inboundProjectId, listOf(0L to "Default list") + lists) { form = form.copy(inboundProjectId = it) }
            FieldRow("Also allowed from", form.inboundSenders, "me@work.com, @example.com") { form = form.copy(inboundSenders = it) }
        }
        Note("Only mail from your account address, the Instinct address and these senders is applied. Separate addresses with commas; @example.com allows a whole domain.")
        if (!c.mailerEnabled) Note("This server can't send email, so agents won't get a reply with what was done (or the IDs of new tasks).", error = true)
    }

    Label("Instructions sent with every task")
    Note("The agent also gets today's date, the task and list name, the list's context for AI bots, the task notes and your extra request.")
    SettingsCard {
        FieldRow("Instructions", form.systemPrompt, lines = 5) { form = form.copy(systemPrompt = it.take(20_000)) }
        if (next.systemPrompt.isNotEmpty()) TextButton(onClick = { form = form.copy(systemPrompt = c.defaultSystemPrompt) }, modifier = Modifier.padding(horizontal = 8.dp)) { Text("Reset to default", color = Accent) }
    }
    OtButton("Save", Modifier.padding(horizontal = 4.dp, vertical = 8.dp), enabled = dirty && !saving) {
        saving = true
        vm.attempt {
            try {
                val saved = vm.server { it.saveAgentConfig(trimmed(), token.trim().ifEmpty { null }) }
                vm.ai.takeConfig(saved)
                token = ""
                vm.message.value = "Saved"
            } finally {
                saving = false
            }
        }
    }
    if (rotating) {
        ConfirmDialog("Get a new address?", "The current one stops working right away, so update every agent that uses it.", "New address", { rotating = false }) { rotate() }
    }
}

// ─── MCP ──────────────────────────────────────────────────────────────

private data class McpClient(val name: String, val help: String, val steps: (endpoint: String, token: String) -> List<Pair<String, String?>>)

private fun shellQuote(s: String) = "'" + s.replace("'", "'\\''") + "'"

private val MCP_CLIENTS = listOf(
    McpClient("Claude Code", "https://code.claude.com/docs/en/mcp") { url, token ->
        listOf(
            "Run this command in a terminal:" to "claude mcp add --transport http opentick ${shellQuote(url)} --header ${shellQuote("Authorization: Bearer $token")}",
            "Start a Claude Code session and run /mcp to check the connection." to null,
        )
    },
    McpClient("Codex", "https://learn.chatgpt.com/docs/extend/mcp?surface=cli") { url, token ->
        listOf(
            "Set the token in your shell environment:" to "export OPENTICK_MCP_TOKEN=${shellQuote(token)}",
            "Add the MCP server:" to "codex mcp add opentick --url ${shellQuote(url)} --bearer-token-env-var OPENTICK_MCP_TOKEN",
            "Start Codex from a shell where OPENTICK_MCP_TOKEN is set." to null,
        )
    },
    McpClient("Mistral Vibe", "https://docs.mistral.ai/vibe/work/connectors/mcp-connectors") { url, token ->
        listOf(
            "In the left sidebar, open Context → Connectors → Add Connector → Add Custom Connector." to null,
            "Name the connector OpenTick, enter this URL and select Connect:" to url,
            "Choose HTTP Bearer authentication and paste this token:" to token,
        )
    },
    McpClient("Other", "https://modelcontextprotocol.io/docs/getting-started/intro") { url, token ->
        listOf(
            "Use the streamable HTTP transport with this endpoint:" to url,
            "Send this authorization header with every request:" to "Authorization: Bearer $token",
        )
    },
)

@Composable
private fun McpSettings(vm: MainViewModel) {
    var info by remember { mutableStateOf<McpInfo?>(null) }
    var tokens by remember { mutableStateOf<List<ApiToken>>(emptyList()) }
    var failed by remember { mutableStateOf(false) }
    var creating by remember { mutableStateOf(false) }
    /** Cleartext of the token just created; the server never returns it again. */
    var newToken by remember { mutableStateOf("") }
    var deleting by remember { mutableStateOf<ApiToken?>(null) }

    LaunchedEffect(Unit) {
        try {
            tokens = vm.server { api -> api.tokens().filter { t -> "access" in t.permissions?.get("mcp").orEmpty() } }
            info = vm.server { it.mcpInfo() }
        } catch (_: IOException) {
            failed = true
        }
    }

    Label("MCP Server")
    Note("Connect an AI assistant such as Claude or Codex to your tasks, lists, tags and people with the Model Context Protocol (MCP).")
    if (failed) Note("Could not load the MCP settings", error = true)
    val i = info ?: return
    SettingsCard { CopyRow("Endpoint", i.endpoint) }
    Note("Claude (desktop app and claude.ai) needs no token: add a custom connector with this endpoint and sign in when Claude asks. Claude connects from Anthropic's servers, so this only works if the server is reachable from the internet. Other assistants use a token.")
    if (newToken.isNotEmpty()) {
        NewTokenGuide(i.endpoint, newToken) { newToken = "" }
        return
    }
    Label("Access tokens")
    SettingsCard {
        for (t in tokens) {
            val expires = parseServerDate(t.expiresAt)
            val expired = expires != null && expires < System.currentTimeMillis()
            SettingsRow(
                null, Accent, t.title, subtitle = if (expired) "Expired" else expires?.let { "Expires ${formatShortDate(it.toLocalDate())}" }, chevron = false,
                trailing = { IconButton(onClick = { deleting = t }) { Icon(Icons.Outlined.Delete, "Delete ${t.title}", tint = LocalExtra.current.count) } }, onClick = null,
            )
        }
        if (tokens.isEmpty()) Note("No tokens yet. Create one to connect an assistant.")
        if (creating) TokenForm(vm, i, { creating = false }) { t ->
            newToken = t.token
            tokens = tokens + t.copy(token = "")
            creating = false
        } else OtButton("Create token", Modifier.padding(horizontal = 18.dp, vertical = 8.dp), primary = false) { creating = true }
    }
    deleting?.let { t ->
        ConfirmDialog("Delete token?", "Assistants using “${t.title}” will lose access.", "Delete", { deleting = null }) {
            vm.attempt {
                vm.server { it.deleteToken(t.id) }
                tokens = tokens.filter { it.id != t.id }
            }
        }
    }
}

@Composable
private fun TokenForm(vm: MainViewModel, info: McpInfo, onCancel: () -> Unit, onCreated: (ApiToken) -> Unit) {
    var title by remember { mutableStateOf("MCP") }
    var preset by remember { mutableIntStateOf(0) }
    var days by remember { mutableIntStateOf(90) }
    var saving by remember { mutableStateOf(false) }
    FieldRow("Name", title) { title = it }
    SelectRow("Access", preset, listOf(0 to "Tasks, lists, tags & people", 1 to "Read only", 2 to "Full access")) { preset = it }
    SelectRow("Expires after", days, listOf(30 to "30 days", 90 to "90 days", 365 to "1 year")) { days = it }
    Row(Modifier.padding(horizontal = 18.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OtButton("Create token", enabled = !saving && title.isNotBlank()) {
            saving = true
            vm.attempt {
                try {
                    val permissions = info.permissions(listOf(info.presets.typed, info.presets.readOnly, info.presets.full)[preset])
                    onCreated(vm.server { it.createToken(title.trim(), permissions, System.currentTimeMillis() + days * 86_400_000L) })
                } finally {
                    saving = false
                }
            }
        }
        OtButton("Cancel", primary = false, onClick = onCancel)
    }
}

@Composable
private fun NewTokenGuide(endpoint: String, token: String, onDone: () -> Unit) {
    var client by remember { mutableStateOf(MCP_CLIENTS.first()) }
    Note("Your token is ready. Set up your assistant now, because the token will not be shown again.")
    SettingsCard {
        SelectRow("Client", client, MCP_CLIENTS.map { it to it.name }) { client = it }
        for ((text, value) in client.steps(endpoint, token)) if (value != null) CopyRow(text, value) else Note(text)
        OtButton("Done", Modifier.padding(horizontal = 18.dp, vertical = 8.dp), onClick = onDone)
    }
    NoteLink("${client.name} setup guide", client.help)
}
