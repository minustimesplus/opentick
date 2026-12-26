package org.opentick.android

import java.time.LocalDate
import java.time.LocalDateTime
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.opentick.android.ai.Answer
import org.opentick.android.ai.AnswerEnd
import org.opentick.android.ai.ApprovalState
import org.opentick.android.ai.Block
import org.opentick.android.ai.Busy
import org.opentick.android.ai.Change
import org.opentick.android.ai.ChangeType
import org.opentick.android.ai.Hours
import org.opentick.android.ai.Plan
import org.opentick.android.ai.PlanAnswer
import org.opentick.android.ai.PlanCommand
import org.opentick.android.ai.PlanItem
import org.opentick.android.ai.ReplyBlock
import org.opentick.android.ai.ReplyPart.Mention
import org.opentick.android.ai.ReplyPart.Words
import org.opentick.android.ai.Span
import org.opentick.android.ai.byImportance
import org.opentick.android.ai.conflicts
import org.opentick.android.ai.freeMinutes
import org.opentick.android.ai.hoursLeft
import org.opentick.android.ai.mayChange
import org.opentick.android.ai.needsPlace
import org.opentick.android.ai.place
import org.opentick.android.ai.planPatches
import org.opentick.android.ai.readChat
import org.opentick.android.ai.readPlan
import org.opentick.android.ai.readPlanCommand
import org.opentick.android.ai.readReply
import org.opentick.android.ai.reflow
import org.opentick.android.ai.spanOn
import org.opentick.android.ai.timedTasks
import org.opentick.android.data.ChatEvent
import org.opentick.android.data.McpInfo
import org.opentick.android.data.TaskEntity
import org.opentick.android.ui.tasks.DatePatch
import org.opentick.android.util.toMillis

/** The logic behind the chat and Plan my day, with the cases of the web app's tests (web/src/lib/ai). */
class AiTest {
    private val day = LocalDate.of(2026, 6, 10)
    private val now = day.atTime(12, 0)
    private fun dt(d: Int, h: Int, m: Int = 0): LocalDateTime = LocalDateTime.of(2026, 6, 1, h, m).plusDays(d - 1L)
    private fun at(d: Int, h: Int, m: Int = 0) = dt(d, h, m).toMillis()
    private fun allDay(d: Int) = at(d, 23, 59)
    private fun task(id: Long, due: Long? = null, start: Long? = null, end: Long? = null, done: Boolean = false, priority: Int = 0, title: String = "Task $id") =
        TaskEntity(id = id, projectId = 1, title = title, dueDate = due, startDate = start, endDate = end, done = done, priority = priority)

    // ─── Hermes ───────────────────────────────────────────────────────

    private val approval = ChatEvent("approval", id = "p1", tool = "tasks_create", arguments = Json.parseToJsonElement("""{"title":"Buy milk"}"""))
    private fun answerOf(vararg events: ChatEvent) = events.fold(Answer()) { a, e -> a.apply(e) }

    @Test
    fun answerCollectsTextAndEndsWithTheWholeAnswer() {
        val answer = answerOf(ChatEvent("text", "Let me see. "), ChatEvent("text", "Two"))
        assertEquals("Let me see. Two", answer.text)
        val done = answer.apply(ChatEvent("done", "Two tasks."))
        assertEquals("Two tasks.", done.text)
        assertEquals(AnswerEnd.DONE, done.end)
    }

    @Test
    fun answerShowsAToolOnlyWhileItRuns() {
        val answer = answerOf(ChatEvent("tool", tool = "tasks_list", state = "started"))
        assertEquals("tasks_list", answer.tool)
        assertEquals("", answer.apply(ChatEvent("tool", tool = "tasks_list", state = "done")).tool)
    }

    @Test
    fun approvalsNobodyAnsweredClose() {
        assertEquals(ApprovalState.WAITING, answerOf(approval).approvals[0].state)
        assertEquals(ApprovalState.CLOSED, answerOf(approval, ChatEvent("approval_settled", id = "p1")).approvals[0].state)
        assertEquals(ApprovalState.CLOSED, answerOf(approval, ChatEvent("stopped")).approvals[0].state)
    }

    @Test
    fun decisionsSurviveALostConnection() {
        var answer = answerOf(ChatEvent("text", "Sure. "), approval).withApproval("p1") { it.copy(state = ApprovalState.APPROVED) }.restart()
        for (e in listOf(ChatEvent("text", "Sure. "), approval, ChatEvent("approval_settled", id = "p1"))) answer = answer.apply(e)
        assertEquals("Sure. ", answer.text)
        assertEquals(listOf(ApprovalState.APPROVED), answer.approvals.map { it.state })
    }

    @Test
    fun aMentionIsHiddenUntilItIsComplete() {
        for (text in listOf("Start with [", "Start with [[", "Start with [[12|Buy mi", "Start with [[12|Buy milk]")) {
            assertEquals(text, "Start with ", answerOf(ChatEvent("text", text)).shownText)
        }
        assertEquals("Start with [[12|Buy milk]]", answerOf(ChatEvent("text", "Start with [[12|Buy milk]]")).shownText)
        assertEquals("An array: [[", answerOf(ChatEvent("done", "An array: [[")).shownText)
    }

    @Test
    fun readingToolsChangeNothing() {
        fun done(tool: String) = mayChange(ChatEvent("tool", tool = tool, state = "done"))
        assertTrue(listOf("tasks_create", "tasks_update", "do_action").all(::done))
        assertFalse(listOf("tasks_list", "tasks_read", "get_contact", "web_search", "find_action").any(::done))
        assertFalse(mayChange(ChatEvent("tool", tool = "tasks_create", state = "failed")))
    }

    // ─── Tasks in a reply ─────────────────────────────────────────────

    private val milk = Mention(1, "Buy milk")
    private val taxes = Mention(2, "Taxes")
    private fun words(text: String) = ReplyBlock.Text(listOf(Words(text)))

    @Test
    fun repliesSplitIntoTextAndTasks() {
        assertEquals(listOf(words("Hello\n\nthere")), readReply("Hello\n\nthere"))
        assertEquals(emptyList<ReplyBlock>(), readReply(""))
        assertEquals(
            listOf(ReplyBlock.Text(listOf(Words("Do "), milk, Words(" before "), taxes, Words(".")))),
            readReply("Do [[1|Buy milk]] before [[2|Taxes]]."),
        )
        assertEquals(
            listOf(words("Today:"), ReplyBlock.Tasks(listOf(milk, taxes)), words("Good luck")),
            readReply("Today:\n- [[1|Buy milk]]\n\n2. [[2|Taxes]]\nGood luck"),
        )
        assertEquals(listOf(ReplyBlock.Text(listOf(milk, Words(" "), taxes))), readReply("[[1|Buy milk]] [[2|Taxes]]"))
        assertEquals(listOf(ReplyBlock.Tasks(listOf(Mention(1, "Fix [bug]")))), readReply("[[1|Fix [bug]]]"))
        assertEquals(listOf(ReplyBlock.Tasks(listOf(Mention(2, "")))), readReply("[[2]]"))
        assertEquals(listOf(words("See [[notes]] and [1]")), readReply("See [[notes]] and [1]"))
    }

    // ─── "plan my day" ────────────────────────────────────────────────

    @Test
    fun planCommands() {
        for (text in listOf(
            "plan my day", "Plan my day.", "  PLAN   MY DAY!! ", "Plan my day?", "plan today", "plan my day for today", "Please plan my day",
            "plan my day, please", "Can you plan my day for me?", "Planifier ma journée", "planifie ma journée !", "Planifiez ma journee",
            "planifie-moi ma journe\u0301e", "Organise ma journée", "Planifie aujourd’hui", "Planifie ma journée d'aujourd'hui",
            "Peux-tu planifier ma journée, s'il te plaît ?",
        )) assertEquals(text, PlanCommand(0), readPlanCommand(text))
        for (text in listOf(
            "plan tomorrow", "Plan tomorrow!", "plan my day tomorrow", "plan my day, tomorrow", "plan my day for tomorrow", "planifier demain",
            "Planifie ma journée de demain.", "planifie ma journée pour demain",
        )) assertEquals(text, PlanCommand(1), readPlanCommand(text))
    }

    @Test
    fun planCommandsKeepTheWish() {
        for ((text, wish) in listOf(
            "plan my day, gym at 6" to "gym at 6",
            "Plan my day: Gym at 6!" to "Gym at 6",
            "plan my day - gym at 6" to "gym at 6",
            "plan my day. I leave at 4" to "I leave at 4",
            "plan my day\ngym at 6\ncall Mum" to "gym at 6\ncall Mum",
            "plan my day around the gym" to "around the gym",
            "planifie ma journée, sport à 18 h" to "sport à 18 h",
            "planifie ma journée sans réunion après 16 h" to "sans réunion après 16 h",
        )) assertEquals(text, PlanCommand(0, wish), readPlanCommand(text))
        assertEquals(PlanCommand(1, "deep work first"), readPlanCommand("plan tomorrow, deep work first"))
        assertEquals(PlanCommand(1, "départ à 16 h"), readPlanCommand("Planifie demain : départ à 16 h"))
    }

    @Test
    fun otherMessagesGoToTheAi() {
        for (text in listOf(
            "", "plan", "How do I plan my day better?", "how should I plan tomorrow?", "Should you plan my day?", "Did you plan my day?",
            "plan my day better", "plan my days", "plan my daycare visit", "plan my day off", "plan my day-to-day tasks",
            "plan my day trip to Paris", "plan tomorrow's meeting", "plan tomorrow morning", "plan my week", "my plan: my day",
            "Comment planifier ma journée ?", "planifie ma journée de travail", "planifie ma semaine", "planifie la réunion de demain",
        )) assertNull(text, readPlanCommand(text))
    }

    // ─── Gemini's answers ─────────────────────────────────────────────

    private val timed = task(1, due = at(10, 14), start = at(10, 14), end = at(10, 16), title = "Slides")
    private val untimed = task(2, due = allDay(10), title = "Taxes")
    private fun change(json: String): Change? =
        readChat(Json.parseToJsonElement("""{"reply":"","changes":[$json]}"""), mapOf(1L to timed, 2L to untimed), now).changes.firstOrNull()

    @Test
    fun plansFromGeminiAreTamed() {
        val answer = """{"summary":"ok","blocks":[
            {"taskId":1,"start":"09:30","minutes":50,"reason":"Fresh"},
            {"taskId":1,"start":"10:30","minutes":50,"reason":""},
            {"taskId":99,"start":"10:30","minutes":50,"reason":""},
            {"taskId":2,"start":"soon","minutes":9999,"reason":""}]}"""
        assertEquals(PlanAnswer("ok", listOf(PlanItem(1, 45, "Fresh", 570), PlanItem(2, 480))), readPlan(Json.parseToJsonElement(answer), setOf(1, 2)))
        assertEquals(PlanAnswer("", emptyList()), readPlan(JsonNull, emptySet()))
        assertEquals(PlanAnswer("", emptyList()), readPlan(Json.parseToJsonElement("""{"blocks":"no"}"""), emptySet()))
    }

    @Test
    fun changesKeepWhatTheyDoNotMention() {
        assertEquals(DatePatch(at(11, 14), at(11, 14), at(11, 16)), change("""{"type":"update","taskId":1,"date":"2026-06-11"}""")!!.schedule)
        assertEquals(DatePatch(allDay(11), null, null), change("""{"type":"update","taskId":2,"date":"2026-06-11"}""")!!.schedule)
        assertEquals(DatePatch(at(10, 9), at(10, 9), at(10, 9, 30)), change("""{"type":"update","taskId":2,"time":"09:00","minutes":30}""")!!.schedule)
        assertEquals(DatePatch(null, null, null), change("""{"type":"update","taskId":1,"date":"none"}""")!!.schedule)
        assertEquals(Change(ChangeType.CREATE, title = "Buy milk", priority = 3), change("""{"type":"create","taskId":1,"title":"Buy milk","priority":"high"}"""))
    }

    @Test
    fun uselessChangesAreDropped() {
        for (c in listOf(
            """{"type":"complete","taskId":5}""", """{"type":"delete","taskId":1}""", """{"type":"update","taskId":1,"date":"2026-02-31"}""",
            """{"type":"update","taskId":1,"title":"Slides"}""", """{"type":"create","title":" "}""",
        )) assertNull(c, change(c))
    }

    // ─── Planner ──────────────────────────────────────────────────────

    private val hours = Hours(540, 1080, 0)
    private fun busy(start: Int, end: Int) = Busy("$start", "Meeting", start, end)
    private fun starts(p: Plan) = p.blocks.map { it.taskId to it.start }

    @Test
    fun plansTasksDueThatDayWithoutATime() {
        assertTrue(needsPlace(task(1, allDay(10)), day, now))
        assertTrue(needsPlace(task(2, allDay(8)), day, now))
        assertTrue(needsPlace(task(3, at(10, 9)), day, now))
        assertFalse(needsPlace(task(1, allDay(11)), day, now))
        assertFalse(needsPlace(task(2, at(10, 15)), day, now))
        assertFalse(needsPlace(task(3), day, now))
        assertFalse(needsPlace(task(4, allDay(10), done = true), day, now))
        assertFalse(needsPlace(task(5, allDay(9), start = at(9, 0), end = allDay(12)), day, now))
        val list = listOf(task(1, at(10, 14), at(10, 14), at(10, 15)), task(2, at(10, 9)))
        assertEquals(listOf(Triple(1L, 840, 900)), timedTasks(list, day, now).map { Triple(it.taskId, it.start, it.end) })
        assertEquals(
            listOf(3L, 2L, 1L),
            listOf(task(1, allDay(10)), task(2, allDay(8)), task(3, allDay(10), priority = 3)).sortedWith(byImportance).map { it.id },
        )
    }

    @Test
    fun placesTasksInTheFreeTime() {
        assertEquals(listOf(1L to 630, 2L to 690), starts(place(listOf(PlanItem(1, 60), PlanItem(2, 60)), emptyList(), listOf(busy(570, 630)), hours)))
        val full = place(listOf(PlanItem(1, 480), PlanItem(2, 120), PlanItem(3, 60)), emptyList(), emptyList(), hours)
        assertEquals(listOf(1L, 3L), full.blocks.map { it.taskId })
        assertEquals(listOf(2L), full.left)
        assertEquals(615, place(listOf(PlanItem(1, 60), PlanItem(2, 60)), emptyList(), emptyList(), hours.copy(gap = 10)).blocks[1].start)
        assertEquals(810, place(listOf(PlanItem(1, 60, from = 800)), emptyList(), emptyList(), hours).blocks[0].start)
        assertEquals(540, place(listOf(PlanItem(1, 60, from = 1050)), emptyList(), emptyList(), hours).blocks[0].start)
    }

    @Test
    fun lockedBlocksStay() {
        val plan = reflow(Plan(listOf(Block(1, 540, 60), Block(2, 540, 60, locked = true))), emptyList(), hours)
        assertEquals(listOf(2L to 540, 1L to 600), starts(plan))
        val b = Block(1, 540, 60, locked = true)
        assertTrue(conflicts(b, Plan(listOf(b)), listOf(busy(570, 600))))
        assertFalse(conflicts(b, Plan(listOf(b)), listOf(busy(600, 660))))
    }

    @Test
    fun theDay() {
        assertEquals(675, hoursLeft(hours, day, dt(10, 11, 5)).start)
        assertEquals(540, hoursLeft(hours, day, dt(9, 11, 5)).start)
        assertEquals(1080, hoursLeft(hours, day, dt(10, 22)).start)
        assertEquals(Span(0, 60), spanOn(day, dt(9, 22), dt(10, 1)))
        assertEquals(Span(1380, 1440), spanOn(day, dt(10, 23), dt(11, 1)))
        assertNull(spanOn(day, dt(11, 0), dt(12, 0)))
        assertEquals(360, freeMinutes(listOf(busy(540, 660), busy(600, 720)), hours))
        assertEquals(mapOf(7L to DatePatch(at(10, 10), at(10, 10), at(10, 10, 45))), planPatches(Plan(listOf(Block(7, 600, 45))), day))
    }

    // ─── MCP tokens ───────────────────────────────────────────────────

    @Test
    fun tokenPresetsFollowTheServersRoutes() {
        val info = Json { ignoreUnknownKeys = true }.decodeFromString<McpInfo>(
            """{"endpoint":"x","routes":{"tasks":{"read_all":{},"create":{}},"labels":{"read_all":{}}},
                "presets":{"read_only":{"*":["read_all"]},"typed":{"tasks":["create","gone"]},"full":{"*":"*"}}}""",
        )
        assertNotNull(info.routes)
        assertEquals(mapOf("tasks" to listOf("read_all"), "labels" to listOf("read_all"), "mcp" to listOf("access")), info.permissions(info.presets.readOnly))
        assertEquals(mapOf("tasks" to listOf("create"), "mcp" to listOf("access")), info.permissions(info.presets.typed))
        assertEquals(mapOf("tasks" to listOf("read_all", "create"), "labels" to listOf("read_all"), "mcp" to listOf("access")), info.permissions(info.presets.full))
    }
}
