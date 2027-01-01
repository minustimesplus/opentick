package org.opentick.android.ui.chat

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.opentick.android.data.AccountMode
import org.opentick.android.data.Api
import org.opentick.android.data.ApiAgentChat
import org.opentick.android.data.ApiAgentChatMessage
import org.opentick.android.data.ApiChatEvent
import org.opentick.android.data.ApiException
import org.opentick.android.data.AuthExpiredException
import org.opentick.android.data.Prefs
import java.io.IOException
import java.time.ZoneId

/** Connections to a running answer that may break in a row before the chat gives up. */
private const val MAX_LOST = 5
/** A connection that lasted this long worked, so later losses count from zero. */
private const val STABLE_AFTER = 20_000L

enum class Role { USER, MODEL }

/** A message in the chat. Hermes' answers that are followed live carry an [answer] instead of [text]. */
data class ChatMessage(val role: Role, val text: String, val answer: Answer? = null) {
    /** What to show: the answer so far, or the text. */
    val shown get() = answer?.shownText() ?: text
}

/** Whether this account can chat with Hermes. */
enum class HermesSetup { UNKNOWN, READY, NOT_SET_UP }

/**
 * The chat with the user's Hermes agent, like the web's AI chat with Hermes:
 * one lasting conversation, answers that stream in, approvals for changes to
 * tasks, older conversations. Online only; the server talks to Hermes.
 */
class ChatStore(
    private val api: Api,
    private val prefs: Prefs,
    private val scope: CoroutineScope,
    /** Hermes may have changed tasks: sync them. */
    private val onTasksChanged: () -> Unit,
) {
    private val _setup = MutableStateFlow(if (prefs.hermesReady.value) HermesSetup.READY else HermesSetup.UNKNOWN)
    val setup: StateFlow<HermesSetup> = _setup

    private val _messages = MutableStateFlow<List<ChatMessage>>(emptyList())
    val messages: StateFlow<List<ChatMessage>> = _messages

    private val _answering = MutableStateFlow(false)
    val answering: StateFlow<Boolean> = _answering

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error

    /** The conversation in Hermes, or 0 until the lasting one is opened or has its first message. */
    private val _chatId = MutableStateFlow(0L)
    val chatId: StateFlow<Long> = _chatId

    /** The run writing the last answer, or "" when there is none to follow or stop. */
    private val _runId = MutableStateFlow("")
    val runId: StateFlow<String> = _runId

    private val _stopping = MutableStateFlow(false)
    val stopping: StateFlow<Boolean> = _stopping

    private val _chats = MutableStateFlow<List<ApiAgentChat>>(emptyList())
    val chats: StateFlow<List<ApiAgentChat>> = _chats

    /** The task (local id) the next message is about, from "Ask Hermes". */
    val about = MutableStateFlow<Long?>(null)

    /** Shown in a snackbar: what went wrong with an approval, stop or delete. */
    val message = MutableStateFlow<String?>(null)

    /** Counts conversations, so work for one that was left does nothing. */
    private var conversation = 0
    private var job: Job? = null
    /** The last message in Hermes that is shown, or -1 when that has to be found out after an answer. */
    private var lastShown = 0L

    init {
        // Another account must not see this one's conversation.
        scope.launch {
            prefs.mode.drop(1).collect {
                clear()
                _chats.value = emptyList()
                _setup.value = if (it == AccountMode.SERVER && prefs.hermesReady.value) HermesSetup.READY else HermesSetup.UNKNOWN
            }
        }
    }

    private suspend fun <T> io(block: () -> T): T = withContext(Dispatchers.IO) { block() }

    /** Asks the server whether Hermes is connected. Keeps the last answer when offline. */
    suspend fun checkSetup() {
        if (prefs.mode.value != AccountMode.SERVER) return
        val ready = try {
            io { api.agentConfig() }.hermesReady
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return
        }
        prefs.setHermesReady(ready)
        _setup.value = if (ready) HermesSetup.READY else HermesSetup.NOT_SET_UP
    }

    /** Checks the setup and goes on with the lasting conversation, unless one is open. */
    fun start() {
        scope.launch {
            checkSetup()
            if (_setup.value == HermesSetup.READY) openMainChat()
        }
    }

    private suspend fun openMainChat() {
        if (_chatId.value != 0L || _messages.value.isNotEmpty() || _answering.value) return
        val mine = conversation
        _answering.value = true
        try {
            loadChats()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (mine == conversation) _error.value = errorText(e)
        } finally {
            if (mine == conversation) _answering.value = false
        }
        val main = _chats.value.firstOrNull { it.main }
        if (main != null && mine == conversation) openChat(main.id)
    }

    suspend fun loadChats() {
        _chats.value = io { api.chatSessions() }.sortedByDescending { it.main }
    }

    /** Opens a conversation, and follows its answer if one is being written. */
    fun open(id: Long) {
        job?.cancel()
        job = scope.launch { openChat(id) }
    }

    private suspend fun openChat(id: Long) {
        reset()
        val mine = conversation
        _answering.value = true
        try {
            val past = io { api.chatSession(id) }
            if (mine != conversation) return
            _chatId.value = past.id
            _chats.value = _chats.value.map { if (it.id == id) it.copy(unread = false) else it }
            val messages = past.messages.orEmpty()
            _messages.value = messages.map(::fromHermes)
            lastShown = messages.lastOrNull()?.id ?: 0
            if (!past.running) return
            _runId.value = past.runId
            _messages.value += ChatMessage(Role.MODEL, "", Answer())
            answerWithHermes("")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (mine == conversation) _error.value = errorText(e)
        } finally {
            if (mine == conversation) _answering.value = false
        }
    }

    fun send(text: String) {
        val value = text.trim()
        if (value.isEmpty() || _answering.value) return
        // A new message gives up on an answer whose connection was lost.
        _runId.value = ""
        _messages.value += ChatMessage(Role.USER, value)
        job = scope.launch { answerWithHermes(value) }
    }

    /** Answers the last message again, after an error. */
    fun retry() {
        if (_answering.value) return
        val text = _messages.value.lastOrNull { it.role == Role.USER }?.text ?: return
        job = scope.launch { answerWithHermes(text) }
    }

    private suspend fun answerWithHermes(text: String) {
        _answering.value = true
        _error.value = null
        val mine = conversation
        try {
            // After a lost connection the answer may still be on its way: sending again would do things twice.
            if (_runId.value.isEmpty()) {
                val run = io { api.sendChatMessage(text, _chatId.value, ZoneId.systemDefault().id) }
                if (mine != conversation) return
                _chatId.value = run.id
                _runId.value = run.runId
                _messages.value += ChatMessage(Role.MODEL, "", Answer())
            }
            follow(_runId.value, mine)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (mine == conversation) _error.value = errorText(e)
        } finally {
            if (mine == conversation) {
                lastShown = -1
                _answering.value = false
                _stopping.value = false
            }
        }
    }

    private fun updateAnswer(f: (Answer) -> Answer) {
        val list = _messages.value
        val last = list.lastOrNull()?.takeIf { it.answer != null } ?: return
        _messages.value = list.dropLast(1) + last.copy(answer = f(last.answer!!))
    }

    private fun events(runId: String): Flow<ApiChatEvent> = callbackFlow {
        val stream = withContext(Dispatchers.IO) { api.chatEvents(runId) }
        launch(Dispatchers.IO) {
            try {
                while (true) send(stream.next() ?: break)
                close()
            } catch (e: Exception) {
                close(e)
            }
        }
        // Closing the stream also ends the blocking read above.
        awaitClose { runCatching { stream.close() } }
    }

    /** Shows an answer while it is written, through lost connections. */
    private suspend fun follow(id: String, mine: Int) {
        var lost = 0
        while (true) {
            val start = System.currentTimeMillis()
            var first = true
            try {
                events(id).collect { e ->
                    if (mine != conversation) throw CancellationException()
                    if (first) updateAnswer { it.restart() }
                    first = false
                    updateAnswer { it.apply(e) }
                    if (mayChange(e)) onTasksChanged()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: AuthExpiredException) {
                throw e
            } catch (e: ApiException) {
                // The server refused: trying again won't help.
                if (e.status < 500) {
                    _runId.value = ""
                    throw e
                }
            } catch (_: IOException) {
                // Lost the connection: below.
            }
            if (mine != conversation) return
            when (_messages.value.lastOrNull()?.answer?.end) {
                AnswerEnd.DONE, AnswerEnd.STOPPED -> { _runId.value = ""; return }
                AnswerEnd.ERROR -> { _runId.value = ""; throw IOException(HERMES_FAILED) }
                else -> {}
            }
            lost = if (System.currentTimeMillis() - start > STABLE_AFTER) 1 else lost + 1
            if (lost > MAX_LOST) throw IOException(HERMES_LOST)
            delay(500L shl lost)
        }
    }

    /** Allows or denies one change. What goes wrong shows in [message]. */
    fun decide(approval: Approval, approve: Boolean) {
        if (approval.state != ApprovalState.WAITING) return
        val run = _runId.value
        // Before the request, so the event that closes the card finds the decision.
        updateAnswer { it.withApproval(approval.id, if (approve) ApprovalState.APPROVED else ApprovalState.DENIED) }
        scope.launch {
            try {
                io { api.answerApproval(run, approval.id, approve) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                updateAnswer { it.withApproval(approval.id, if (e is ApiException && e.status == 409) ApprovalState.CLOSED else ApprovalState.WAITING) }
                message.value = errorText(e)
            }
        }
    }

    /** The answer ends with an event of its own. */
    fun stop() {
        val run = _runId.value
        if (run.isEmpty() || _stopping.value) return
        _stopping.value = true
        scope.launch {
            try {
                io { api.stopChat(run) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _stopping.value = false
                message.value = errorText(e)
            }
        }
    }

    fun delete(id: Long) = scope.launch {
        try {
            io { api.deleteChatSession(id) }
            _chats.value = _chats.value.filter { it.id != id }
            if (_chatId.value == id) clear()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            message.value = errorText(e)
        }
    }

    /** Shows what was written elsewhere since: in a messenger, on another device or by Hermes on its own. */
    suspend fun sync() {
        val id = _chatId.value
        if (id == 0L || _answering.value || _error.value != null) return
        val mine = conversation
        val shown = _messages.value.size
        val past = io { api.chatSession(id) }
        if (mine != conversation || _answering.value || _messages.value.size != shown) return
        if (past.running) {
            open(past.id)
            return
        }
        val messages = past.messages.orEmpty()
        val last = messages.lastOrNull()?.id ?: 0
        if (last == lastShown) return
        var from = messages.indexOfFirst { it.id == lastShown } + 1
        if (lastShown == -1L) {
            // Everything up to the user's last message here is shown, with the answer to it.
            val asked = _messages.value.lastOrNull { it.role == Role.USER }?.text ?: ""
            from = messages.map { if (it.role == "user") it.text else null }.lastIndexOf(asked) + 1
            while (from != 0 && messages.getOrNull(from)?.role == "assistant") from++
        }
        lastShown = last
        // Not found: the conversation was compressed, so it is shown anew.
        when {
            from == 0 -> _messages.value = messages.map(::fromHermes)
            from < messages.size -> _messages.value += messages.drop(from).map(::fromHermes)
            else -> return
        }
        onTasksChanged()
    }

    /** Leaves the conversation. Hermes goes on with an answer that was started. */
    fun clear() {
        job?.cancel()
        job = null
        reset()
    }

    private fun reset() {
        conversation++
        _chatId.value = 0
        lastShown = 0
        _runId.value = ""
        _stopping.value = false
        _messages.value = emptyList()
        _error.value = null
        _answering.value = false
    }

    companion object {
        const val HERMES_FAILED = "Hermes could not finish the answer."
        const val HERMES_LOST = "The connection to the answer was lost."

        fun fromHermes(m: ApiAgentChatMessage) = ChatMessage(if (m.role == "user") Role.USER else Role.MODEL, m.text)

        fun errorText(e: Exception): String = when (e) {
            is AuthExpiredException -> e.message ?: "Sign in again."
            is ApiException -> e.message ?: "Something went wrong"
            is IOException -> e.message?.takeIf { it == HERMES_FAILED || it == HERMES_LOST } ?: "Connect to the internet to chat with Hermes."
            else -> e.message ?: "Something went wrong"
        }

        /** What Hermes is doing while there is no text to show, or "". */
        fun status(answer: Answer?): String {
            val tool = answer?.tool.orEmpty()
            if (tool.isEmpty()) return if (answer?.text.isNullOrEmpty()) "Thinking…" else ""
            if (answer!!.approvals.any { it.state == ApprovalState.WAITING }) return ""
            if (Regex("^(tasks|projects|labels|task_comments)_").containsMatchIn(tool)) return "Looking at your tasks…"
            return if (tool.startsWith("web_")) "Searching the web…" else "Using ${tool.replace('_', ' ')}…"
        }
    }
}
