package org.opentick.android.ai

import java.time.LocalDate
import java.time.LocalDateTime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.opentick.android.data.AccountMode
import org.opentick.android.data.AgentChat
import org.opentick.android.data.AgentConfig
import org.opentick.android.data.Api
import org.opentick.android.data.ApiException
import org.opentick.android.data.AuthExpiredException
import org.opentick.android.data.Prefs
import org.opentick.android.data.Repository
import org.opentick.android.data.TaskEntity
import org.opentick.android.data.answerApproval
import org.opentick.android.data.chat
import org.opentick.android.data.chatEvents
import org.opentick.android.data.deleteChat
import org.opentick.android.data.saveHermes
import org.opentick.android.data.startChatRun
import org.opentick.android.data.stopChatRun
import org.opentick.android.ui.Data
import org.opentick.android.ui.calendar.CalendarFeeds
import org.opentick.android.ui.calendar.ExtEvent
import org.opentick.android.ui.habits.HabitsStore.Companion.errorText
import org.opentick.android.ui.tasks.DatePatch
import org.opentick.android.ui.tasks.schedulePatch
import org.opentick.android.ui.tasks.withDates
import org.opentick.android.util.splitEmoji
import org.opentick.android.util.zone

/** Also the limit of the planner's own field. */
const val MAX_WISH = 500

/** Connections to a running answer that may break in a row before the chat gives up. */
private const val MAX_LOST = 5
/** A connection that lasted this long worked, so later losses count from zero. */
private const val STABLE_AFTER_MS = 20_000L

enum class Backend { HERMES, GEMINI }

data class ProposedChange(val change: Change, val picked: Boolean = true)

/** A plan drafted in the chat. It follows the planner while it is current, then keeps its last state. */
data class PlanCard(
    val day: LocalDate,
    val plan: Plan,
    val summary: String = "",
    /** Why the wish in the command had no effect, or "". */
    val note: String = "",
    val accepted: Boolean = false,
)

data class ChatMessage(
    val id: Long,
    val fromUser: Boolean,
    val text: String = "",
    val changes: List<ProposedChange> = emptyList(),
    val applied: Boolean = false,
    val plan: PlanCard? = null,
    /** Set on an answer Hermes writes right now, instead of [text]. */
    val answer: Answer? = null,
    /** The tasks in it go by the server's ids, as Hermes knows them. */
    val serverIds: Boolean = false,
)

/** What the user and Gemini did to the plan of one day. */
data class PlanState(
    /** Days from today: 0 or 1. */
    val offset: Int = 0,
    val now: LocalDateTime = LocalDateTime.now(),
    val blocks: List<Block> = emptyList(),
    /** Tasks the user added that aren't due that day. */
    val added: Set<Long> = emptySet(),
    /** Tasks the user took out, so planning again doesn't bring them back. */
    val skipped: Set<Long> = emptySet(),
    val wish: String = "",
    val summary: String = "",
    val error: String = "",
    val planning: Boolean = false,
    /** The day [blocks] were made for. */
    val drafted: LocalDate? = null,
) {
    val day: LocalDate get() = now.toLocalDate().plusDays(offset.toLong())
}

/** The plan as it stands with the tasks and events of right now. */
data class PlanView(
    val state: PlanState,
    val plan: Plan,
    val busy: List<Busy>,
    val candidates: List<TaskEntity>,
    val hours: Hours,
    val free: Int,
) {
    val plannedMinutes = plan.blocks.sumOf { it.length }
}

fun planView(state: PlanState, open: List<TaskEntity>, events: List<ExtEvent>, hours: Hours): PlanView {
    val day = state.day
    val candidates = open.filter { needsPlace(it, day, state.now) || it.id in state.added }.sortedWith(byImportance)
    val busy = events.filter { !it.allDay }
        .mapNotNull { e -> spanOn(day, e.start, e.end)?.let { Busy("e${e.key}", e.title, it.start, it.end, e.hexColor) } }
        .plus(timedTasks(open.filter { it.id !in state.added }, day, state.now))
        .sortedBy { it.start }
    // Tasks completed, deleted or given a time elsewhere leave the plan.
    val ids = candidates.mapTo(HashSet()) { it.id }
    val kept = state.blocks.filter { it.taskId in ids }
    val planned = kept.mapTo(HashSet()) { it.taskId }
    val plan = Plan(kept, candidates.map { it.id }.filter { it !in planned })
    return PlanView(state, plan, busy, candidates, hours, freeMinutes(busy, hoursLeft(hours, day, state.now)))
}

/** Plan my day and the chat. Both only propose; the user applies. Runs on the main thread. */
class AiStore(
    private val api: Api,
    private val prefs: Prefs,
    private val repo: Repository,
    private val data: StateFlow<Data>,
    private val feeds: CalendarFeeds,
    private val keys: KeyVault,
    private val news: ChatNews,
    private val scope: CoroutineScope,
    val gemini: GeminiClient = GeminiClient(keys::read, { prefs.aiModel.ifEmpty { DEFAULT_MODEL } }),
    private val ask: GeminiAsk = gemini,
    private val retryMs: Long = 500,
) {
    // ─── Setup ────────────────────────────────────────────────────────

    private val _hasKey = MutableStateFlow(false)
    val hasKey: StateFlow<Boolean> = _hasKey
    private val _config = MutableStateFlow<AgentConfig?>(null)
    /** The account's agent settings; null until loaded. */
    val config: StateFlow<AgentConfig?> = _config
    private val _hermesOn = MutableStateFlow(prefs.hermesOn)
    val hermesOn: StateFlow<Boolean> = _hermesOn
    private val _backend = MutableStateFlow(pickBackend())
    val backend: StateFlow<Backend> = _backend

    val keyIsPersistent get() = keys.persistent

    private fun pickBackend() =
        if (_hermesOn.value && (prefs.aiChatWith != "gemini" || !_hasKey.value)) Backend.HERMES else Backend.GEMINI

    private fun updateBackend() {
        val next = pickBackend()
        if (next == _backend.value) return
        _backend.value = next
        // Neither knows what was said to the other.
        clearChat()
    }

    fun setChatWith(backend: Backend) {
        prefs.aiChatWith = if (backend == Backend.GEMINI) "gemini" else "hermes"
        updateBackend()
    }

    fun takeConfig(c: AgentConfig) {
        _config.value = c
        _hermesOn.value = c.hermesOn
        prefs.hermesOn = c.hermesOn
        updateBackend()
    }

    suspend fun loadConfig(): AgentConfig? {
        if (prefs.mode.value != AccountMode.SERVER) return null
        return io { api.agentConfig() }.also(::takeConfig)
    }

    /** Throws what went wrong. The server tries the connection before it saves it. */
    suspend fun saveHermes(enabled: Boolean, url: String? = null, key: String? = null, watchMail: Boolean? = null) =
        takeConfig(io { api.saveHermes(url ?: _config.value?.hermesUrl.orEmpty(), enabled, key, watchMail) })

    suspend fun loadKey() {
        _hasKey.value = io { keys.read() }.isNotEmpty()
        updateBackend()
    }

    /** Google lists its models only for a valid key, so this checks it too. */
    suspend fun saveKey(key: String): List<GeminiModel> {
        val models = gemini.models(key)
        io { keys.write(key) }
        loadKey()
        return models
    }

    suspend fun clearKey() {
        io { keys.clear() }
        loadKey()
    }

    // ─── Plan my day ──────────────────────────────────────────────────

    private val _plan = MutableStateFlow(PlanState())
    private var planRun = 0
    private var asking: Job? = null

    private fun hours() = prefs.planHours.value.let { Hours(it.start, it.end, it.gap) }
    private fun view(state: PlanState = _plan.value) = planView(state, data.value.open, feeds.events.value, hours())

    val plan: StateFlow<PlanView> = combine(_plan, data, feeds.events, prefs.planHours) { s, d, e, h -> planView(s, d.open, e, Hours(h.start, h.end, h.gap)) }
        .stateIn(scope, SharingStarted.Eagerly, view())

    private fun task(id: Long) = data.value.tasks.firstOrNull { it.id == id }
    private fun listName(projectId: Long) = splitEmoji(data.value.projectMap[projectId]?.title.orEmpty()).second

    private fun reasonFor(t: TaskEntity): String = when {
        isLate(t, _plan.value.now) -> "Overdue"
        t.priority >= 3 -> "High priority"
        t.dueDate != null -> "Due"
        else -> ""
    }

    /** Edits the plan and keeps the chat's current card in step with it. */
    private fun edit(change: (PlanState) -> PlanState) {
        _plan.value = change(_plan.value)
        followPlan()
    }

    private fun fill(items: List<PlanItem>) {
        val v = view()
        val locked = v.plan.blocks.filter { it.locked }
        val taken = locked.mapTo(HashSet()) { it.taskId } + v.state.skipped
        val placed = place(items.filter { it.taskId !in taken }, locked, v.busy, hoursLeft(v.hours, v.state.day, v.state.now))
        edit { it.copy(blocks = placed.blocks, drafted = it.day) }
    }

    fun setWish(text: String) = edit { it.copy(wish = text.take(MAX_WISH)) }

    /** Once a minute while the planner shows, for its line and what still fits. */
    fun tick() {
        val today = _plan.value.now.toLocalDate()
        edit { it.copy(now = LocalDateTime.now()) }
        if (today != LocalDate.now()) scope.launch { openPlan() }
    }

    /** Plans by the built-in rules: important and late tasks first. */
    fun planByRules() {
        stopAsking()
        edit { it.copy(summary = "", error = "") }
        val v = view()
        // Lengths set by hand survive planning again.
        val lengths = v.plan.blocks.associate { it.taskId to it.length }
        fill(v.candidates.map { PlanItem(it.id, lengths[it.id] ?: lengthOf(it), reasonFor(it)) })
    }

    // An answer still on its way would replace a newer plan.
    private fun stopAsking() {
        planRun++
        asking?.cancel()
        asking = null
        if (_plan.value.planning) edit { it.copy(planning = false) }
    }

    fun askGemini() {
        if (_plan.value.planning) return
        asking = scope.launch { planWithGemini() }
    }

    /** Returns whether the plan now follows Gemini's answer. */
    private suspend fun planWithGemini(): Boolean {
        if (_plan.value.planning) return false
        val run = ++planRun
        edit { it.copy(planning = true, error = "") }
        val day = _plan.value.day
        try {
            val v = view()
            val locked = v.plan.blocks.filter { it.locked }
            val fixed = locked.map { Busy("b${it.taskId}", task(it.taskId)?.title.orEmpty(), it.start, it.end) }
            val out = locked.mapTo(HashSet()) { it.taskId } + v.state.skipped
            val res = suggestPlan(
                ask,
                PlanRequest(day, v.candidates.filter { it.id !in out }, v.busy + fixed, hoursLeft(v.hours, day, v.state.now), v.state.wish.trim(), ::listName),
            )
            // Switched to the other day while waiting: the answer is for the wrong one.
            if (run != planRun || _plan.value.day != day) return false
            fill(res.items)
            edit { it.copy(summary = res.summary) }
            return true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (run == planRun) edit { it.copy(error = errorText(e)) }
            return false
        } finally {
            if (run == planRun) edit { it.copy(planning = false) }
        }
    }

    /** Loads the day's events and drafts a plan unless one is already open. */
    suspend fun openPlan() {
        edit { it.copy(now = LocalDateTime.now()) }
        val day = _plan.value.day
        if (_plan.value.drafted != null && _plan.value.drafted != day) resetPlan()
        feeds.ensure(listOf(day))
        if (_plan.value.day == day && _plan.value.drafted != day) planByRules()
    }

    private fun resetPlan() {
        stopAsking()
        edit { PlanState(offset = it.offset, now = it.now, wish = it.wish) }
    }

    suspend fun setOffset(offset: Int) {
        if (_plan.value.offset == offset) return
        edit { it.copy(offset = offset) }
        resetPlan()
        openPlan()
    }

    /** Changes a block by hand: it stays put from now on and the others make room. */
    fun change(taskId: Long, edit: (Block) -> Block) {
        val v = view()
        val next = v.plan.blocks.map { if (it.taskId == taskId) edit(it.copy(locked = true)) else it }
        edit { it.copy(blocks = reflow(Plan(next), v.busy, hoursLeft(v.hours, v.state.day, v.state.now)).blocks) }
    }

    fun takeOut(taskId: Long) = edit { s -> s.copy(blocks = view(s).plan.blocks.filter { it.taskId != taskId }, skipped = s.skipped + taskId) }

    /** Puts a task in the first free time; false when nothing is free. */
    fun putIn(taskId: Long): Boolean {
        val t = task(taskId) ?: return false
        edit { s -> s.copy(added = if (view(s).candidates.any { it.id == taskId }) s.added else s.added + taskId, skipped = s.skipped - taskId) }
        val v = view()
        val res = place(listOf(PlanItem(taskId, lengthOf(t), reasonFor(t))), v.plan.blocks, v.busy, hoursLeft(v.hours, v.state.day, v.state.now))
        edit { it.copy(blocks = res.blocks) }
        return res.left.isEmpty()
    }

    /** Dates before and after a change, to undo it. */
    class Moved(val taskId: Long, val before: DatePatch, val after: DatePatch)

    private suspend fun setDates(patches: Map<Long, DatePatch>): List<Moved> = patches.mapNotNull { (id, after) ->
        val t = repo.getTask(id) ?: return@mapNotNull null
        repo.updateTask(id) { it.withDates(after) }
        Moved(id, DatePatch(t.dueDate, t.startDate, t.endDate), after)
    }

    /** Puts dates back, except where they were changed again since. */
    suspend fun undo(moved: List<Moved>) {
        for (m in moved) repo.updateTask(m.taskId) {
            if (DatePatch(it.dueDate, it.startDate, it.endDate) == m.after) it.withDates(m.before) else it
        }
    }

    /** Writes the plan to the tasks and returns what it changed. */
    suspend fun acceptPlan(): List<Moved> {
        stopAsking()
        val v = view()
        // Before the tasks change, so the card keeps the plan as it was accepted.
        editCard { it.copy(plan = v.plan, accepted = true) }
        val moved = setDates(planPatches(v.plan, v.state.day))
        val saved = moved.mapTo(HashSet()) { it.taskId }
        edit { s -> s.copy(blocks = s.blocks.filter { it.taskId !in saved }, added = s.added - saved, summary = "") }
        return moved
    }

    /** Moves what isn't in today's plan to tomorrow, without a time. */
    suspend fun postponeLeft(): List<Moved> {
        val v = view()
        val tomorrow = schedulePatch(v.state.now.toLocalDate().plusDays(1).atStartOfDay(), true)
        return setDates(v.plan.left.associateWith { tomorrow })
    }

    // ─── Chat ─────────────────────────────────────────────────────────

    private val _messages = MutableStateFlow<List<ChatMessage>>(emptyList())
    val messages: StateFlow<List<ChatMessage>> = _messages
    private val _answering = MutableStateFlow(false)
    val answering: StateFlow<Boolean> = _answering
    private val _error = MutableStateFlow("")
    val error: StateFlow<String> = _error
    private var nextId = 1L
    private var conversation = 0
    private var job: Job? = null

    private fun add(m: ChatMessage) { _messages.value += m }
    private fun editMessage(id: Long, change: (ChatMessage) -> ChatMessage) {
        _messages.value = _messages.value.map { if (it.id == id) change(it) else it }
    }

    /** The message whose card shows the planner's draft; older cards and other days are history. */
    private fun currentCard(list: List<ChatMessage> = _messages.value, day: LocalDate = _plan.value.day): ChatMessage? =
        list.lastOrNull { it.plan != null }?.takeIf { !it.plan!!.accepted && it.plan.day == day }

    fun isCurrent(m: ChatMessage, view: PlanView): Boolean = currentCard(_messages.value, view.state.day)?.id == m.id

    private fun editCard(change: (PlanCard) -> PlanCard) {
        val id = currentCard()?.id ?: return
        editMessage(id) { it.copy(plan = change(it.plan!!)) }
    }

    private fun followPlan() {
        if (currentCard() == null) return
        val v = view()
        editCard { it.copy(plan = v.plan, summary = v.state.summary) }
    }

    init {
        scope.launch { loadKey() }
        // Tasks and events that change elsewhere change the draft on the card.
        scope.launch { plan.collect { followPlan() } }
    }

    /** Runs what answers a message, unless the chat is cleared meanwhile. */
    private fun answering(block: suspend () -> Unit) {
        val mine = conversation
        _answering.value = true
        _error.value = ""
        job = scope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (mine == conversation) _error.value = errorText(e)
            } finally {
                if (mine == conversation) {
                    _answering.value = false
                    _stopping.value = false
                }
            }
        }
    }

    fun send(text: String) {
        val value = text.trim()
        if (value.isEmpty() || _answering.value) return
        // A new message gives up on an answer whose connection was lost.
        _runId.value = ""
        add(ChatMessage(nextId++, fromUser = true, text = value))
        respond()
    }

    fun retry() {
        if (!_answering.value) respond()
    }

    /** Answers the last message: a plan command by the planner, anything else by Hermes or Gemini. */
    private fun respond() {
        val text = _messages.value.lastOrNull { it.fromUser }?.text.orEmpty()
        val command = readPlanCommand(text)
        when {
            _runId.value.isNotEmpty() -> answering { follow(_runId.value) }
            command != null -> answering { planInChat(command) }
            _backend.value == Backend.HERMES -> answering { answerWithHermes(text) }
            _hasKey.value -> answering { answerWithGemini() }
            else -> _error.value = GeminiError.NO_KEY.text
        }
    }

    /** Drafts the day in the planner and answers with a card of it. */
    private suspend fun planInChat(command: PlanCommand) {
        stopAsking()
        edit { it.copy(offset = command.offset, wish = command.wish.take(MAX_WISH)) }
        openPlan()
        planByRules()
        val v = view()
        val asks = command.wish.isNotEmpty() && _hasKey.value
        val note = if (command.wish.isNotEmpty() && !asks) "What you added was not used. That needs a Gemini key." else ""
        val id = nextId++
        add(ChatMessage(id, fromUser = false, plan = PlanCard(v.state.day, v.plan, note = note)))
        if (!asks || planWithGemini()) return
        val why = listOf("What you added could not be used, so this plan puts important and late tasks first.", _plan.value.error)
        editMessage(id) { m -> m.copy(plan = m.plan!!.copy(note = why.filter { it.isNotEmpty() }.joinToString(" "))) }
    }

    /** A plan card in words, so Gemini knows what was proposed. */
    private fun describe(card: PlanCard): String {
        fun mention(id: Long) = "[[$id|${task(id)?.title.orEmpty()}]]"
        return buildList {
            add("${if (card.accepted) "Accepted" else "Proposed"} plan for ${card.day}:")
            card.plan.blocks.forEach { add("${clock(it.start)}–${clock(it.end)} ${mention(it.taskId)}") }
            if (card.plan.left.isNotEmpty()) add("Not in the plan:")
            card.plan.left.forEach { add(mention(it)) }
        }.joinToString("\n")
    }

    /** Shows the day of a card in the planner, if it can still be planned. */
    fun showCardDay(card: PlanCard) {
        val days = (card.day.toEpochDay() - LocalDate.now().toEpochDay()).toInt()
        if (days in 0..1 && _plan.value.offset != days) edit { it.copy(offset = days) }
    }

    private suspend fun answerWithGemini() {
        val now = LocalDateTime.now()
        val week = (0L..6L).map { now.toLocalDate().plusDays(it) }
        feeds.ensure(week)
        val from = week.first().atStartOfDay()
        val to = week.last().plusDays(1).atStartOfDay()
        val events = feeds.events.value.filter { it.start < to && it.end > from }.sortedBy { it.start }
            .map { ChatEventInfo(it.title, it.start, it.end, it.allDay) }
        val history = _messages.value.map { GeminiMessage(it.fromUser, it.plan?.let(::describe) ?: it.text) }
        // Soonest first, so the limit on tasks cuts the far and undated ones.
        val res = askChat(ask, history, ChatContext(now, data.value.open.sortedWith(bySoonest), events, ::listName))
        add(ChatMessage(nextId++, fromUser = false, text = res.reply, changes = res.changes.map { ProposedChange(it) }))
    }

    fun pick(messageId: Long, index: Int, picked: Boolean) = editMessage(messageId) { m ->
        if (m.applied) m else m.copy(changes = m.changes.mapIndexed { i, c -> if (i == index) c.copy(picked = picked) else c })
    }

    /** Applies the picked changes of an answer. Returns how many were saved. */
    suspend fun applyChanges(messageId: Long): Int {
        val m = _messages.value.firstOrNull { it.id == messageId }
        if (m == null || m.applied) return 0
        editMessage(messageId) { it.copy(applied = true) }
        var saved = 0
        m.changes.forEachIndexed { index, (c, picked) ->
            if (!picked) return@forEachIndexed
            when (c.type) {
                ChangeType.UPDATE -> {
                    if (task(c.taskId!!) == null) return@forEachIndexed
                    repo.updateTask(c.taskId) { t ->
                        t.copy(title = c.title ?: t.title, priority = c.priority ?: t.priority).let { n -> c.schedule?.let(n::withDates) ?: n }
                    }
                }
                ChangeType.COMPLETE -> {
                    if (repo.getTask(c.taskId!!)?.done != false) return@forEachIndexed
                    repo.setDone(c.taskId, true)
                }
                ChangeType.CREATE -> {
                    val id = repo.createTask(c.title!!, null, c.schedule?.due, c.priority ?: 0)
                    if (c.schedule?.end != null) repo.updateTask(id) { it.withDates(c.schedule) }
                    editMessage(messageId) { n -> n.copy(changes = n.changes.mapIndexed { i, p -> if (i == index) p.copy(change = c.copy(taskId = id)) else p }) }
                }
            }
            saved++
        }
        return saved
    }

    // ─── Hermes ───────────────────────────────────────────────────────

    private val _chatId = MutableStateFlow<Long?>(null)
    /** The conversation in Hermes, or null before its first message. */
    val chatId: StateFlow<Long?> = _chatId
    private val _runId = MutableStateFlow("")
    /** The run writing the last answer, or "" when there is none to follow or stop. */
    val runId: StateFlow<String> = _runId
    private val _stopping = MutableStateFlow(false)
    val stopping: StateFlow<Boolean> = _stopping
    val chats: StateFlow<List<AgentChat>> = news.chats

    private suspend fun answerWithHermes(text: String) {
        val run = io { api.startChatRun(text, _chatId.value, zone.id) }
        _chatId.value = run.id
        _runId.value = run.runId
        addAnswer()
        follow(run.runId)
    }

    private fun addAnswer() = add(ChatMessage(nextId++, fromUser = false, answer = Answer(), serverIds = true))

    /** Shows the last answer while it is written, through lost connections. */
    private suspend fun follow(id: String) {
        val message = _messages.value.last { it.answer != null }.id
        fun editAnswer(change: (Answer) -> Answer) = editMessage(message) { it.copy(answer = change(it.answer!!)) }
        var lost = 0
        while (true) {
            val start = System.nanoTime()
            var first = true
            try {
                api.chatEvents(id).transformWhile { emit(it); it.type !in ENDS }.collect { e ->
                    if (first) editAnswer { it.restart() }
                    first = false
                    editAnswer { it.apply(e) }
                    if (mayChange(e)) scope.launch { repo.sync() }
                }
            } catch (e: AuthExpiredException) {
                throw e
            } catch (e: ApiException) {
                // The server refused: trying again won't help.
                if (e.status < 500) {
                    _runId.value = ""
                    throw e
                }
            } catch (_: java.io.IOException) {
                // Lost; connect again below.
            }
            val end = _messages.value.firstOrNull { it.id == message }?.answer?.end
            if (end != null) {
                _runId.value = ""
                if (end == AnswerEnd.ERROR) throw IllegalStateException("Hermes could not finish the answer.")
                return
            }
            lost = if (System.nanoTime() - start > STABLE_AFTER_MS * 1_000_000) 1 else lost + 1
            if (lost > MAX_LOST) throw IllegalStateException("The connection to the answer was lost.")
            delay(retryMs shl lost)
        }
    }

    /** The app is back in front: goes on with an answer whose connection Android cut meanwhile. */
    fun resume() {
        if (_runId.value.isNotEmpty() && !_answering.value) retry()
    }

    /** Allows or denies one change. Throws what went wrong. */
    suspend fun decide(messageId: Long, approval: Approval, approve: Boolean) {
        fun set(state: ApprovalState) = editMessage(messageId) { m -> m.copy(answer = m.answer?.withApproval(approval.id) { it.copy(state = state) }) }
        val now = _messages.value.firstOrNull { it.id == messageId }?.answer?.approvals?.firstOrNull { it.id == approval.id }
        if (now?.state != ApprovalState.WAITING) return
        // Before the request, so the event that closes the card finds the decision.
        set(if (approve) ApprovalState.APPROVED else ApprovalState.DENIED)
        try {
            io { api.answerApproval(_runId.value, approval.id, approve) }
        } catch (e: Exception) {
            set(if (e is ApiException && e.status == 409) ApprovalState.CLOSED else ApprovalState.WAITING)
            throw e
        }
    }

    /** Throws what went wrong. The answer ends with an event of its own. */
    suspend fun stopAnswer() {
        val run = _runId.value
        if (run.isEmpty() || _stopping.value) return
        _stopping.value = true
        try {
            io { api.stopChatRun(run) }
        } catch (e: Exception) {
            _stopping.value = false
            throw e
        }
    }

    suspend fun loadChats() = news.load()

    fun openChat(id: Long) {
        // The other partner may be picked, but this conversation is Hermes'.
        if (_hermesOn.value && _backend.value != Backend.HERMES) setChatWith(Backend.HERMES)
        clearChat()
        answering {
            val past = io { api.chat(id) }
            _chatId.value = past.id
            news.markRead(id)
            _messages.value = past.messages.orEmpty().map { ChatMessage(nextId++, it.role == "user", it.text, serverIds = true) }
            if (past.running) {
                _runId.value = past.runId
                addAnswer()
                follow(past.runId)
            }
        }
    }

    suspend fun deleteChat(id: Long) {
        io { api.deleteChat(id) }
        news.forget(id)
        if (_chatId.value == id) clearChat()
    }

    fun clearChat() {
        conversation++
        // Hermes goes on with an answer that was started; it is in the past conversations.
        job?.cancel()
        job = null
        _chatId.value = null
        _runId.value = ""
        _stopping.value = false
        _messages.value = emptyList()
        _error.value = ""
        _answering.value = false
    }

    /** Another account must not see this one's plan, conversation or key. */
    suspend fun signedOut() {
        clearChat()
        _config.value = null
        _hermesOn.value = false
        news.clear()
        resetPlan()
        setWish("")
        clearKey()
    }

    private suspend fun <T> io(block: () -> T): T = withContext(Dispatchers.IO) { block() }

    private companion object {
        val ENDS = setOf("done", "stopped", "error")
    }
}
