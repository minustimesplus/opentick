package org.opentick.android

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.opentick.android.data.ApiAgentChat
import org.opentick.android.data.ApiChatEvent
import org.opentick.android.data.ChatEventStream
import org.opentick.android.data.ProjectEntity
import org.opentick.android.data.TaskEntity
import org.opentick.android.reminders.HermesNotifier
import org.opentick.android.ui.Data
import org.opentick.android.ui.chat.Answer
import org.opentick.android.ui.chat.AnswerEnd
import org.opentick.android.ui.chat.ApprovalState
import org.opentick.android.ui.chat.ChatStore
import org.opentick.android.ui.chat.ReplyBlock
import org.opentick.android.ui.chat.ReplyPart
import org.opentick.android.ui.chat.argument
import org.opentick.android.ui.chat.mayChange
import org.opentick.android.ui.chat.readLinks
import org.opentick.android.ui.chat.readReply

/** The chat with Hermes, the same cases as web/src/lib/ai/hermes.test.ts and mentions.test.ts. */
class HermesChatTest {
    private val approval = ApiChatEvent(type = "approval", id = "p1", tool = "tasks_create", arguments = buildJsonObject { put("title", "Buy milk") })

    private fun answerOf(vararg events: ApiChatEvent) = events.fold(Answer()) { a, e -> a.apply(e) }
    private fun text(t: String) = ApiChatEvent(type = "text", text = t)

    @Test
    fun collectsTheTextAndEndsWithTheWholeAnswer() {
        val answer = answerOf(text("Let me see. "), text("Two"))
        assertEquals("Let me see. Two", answer.text)
        val done = answer.apply(ApiChatEvent(type = "done", text = "Two tasks."))
        assertEquals("Two tasks.", done.text)
        assertEquals(AnswerEnd.DONE, done.end)
        // A done without text keeps what came in.
        assertEquals("Two", answerOf(text("Two"), ApiChatEvent(type = "done")).text)
    }

    @Test
    fun showsAToolOnlyWhileItRuns() {
        val running = answerOf(ApiChatEvent(type = "tool", tool = "tasks_list", state = "started"))
        assertEquals("tasks_list", running.tool)
        assertEquals("", running.apply(ApiChatEvent(type = "tool", tool = "tasks_list", state = "done")).tool)
    }

    @Test
    fun closesRequestsNobodyAnswered() {
        assertEquals(ApprovalState.WAITING, answerOf(approval).approvals.single().state)
        assertEquals("Buy milk", (answerOf(approval).approvals.single().arguments!!["title"] as JsonPrimitive).content)
        assertEquals(ApprovalState.CLOSED, answerOf(approval, ApiChatEvent(type = "approval_settled", id = "p1")).approvals.single().state)
        assertEquals(ApprovalState.CLOSED, answerOf(approval, ApiChatEvent(type = "stopped")).approvals.single().state)
    }

    @Test
    fun keepsTheDecisionWhenTheAnswerIsRepeatedAfterALostConnection() {
        var answer = answerOf(text("Sure. "), approval).withApproval("p1", ApprovalState.APPROVED).restart()
        for (e in listOf(text("Sure. "), approval, ApiChatEvent(type = "approval_settled", id = "p1"))) answer = answer.apply(e)
        assertEquals("Sure. ", answer.text)
        assertEquals(ApprovalState.APPROVED, answer.approvals.single().state)
    }

    @Test
    fun hidesATaskUntilItIsComplete() {
        for (t in listOf("Start with [", "Start with [[", "Start with [[12|Buy mi", "Start with [[12|Buy milk]")) {
            assertEquals(t, "Start with ", answerOf(text(t)).shownText())
        }
        assertEquals("Start with [[12|Buy milk]]", answerOf(text("Start with [[12|Buy milk]]")).shownText())
        assertEquals("An array: [[", answerOf(ApiChatEvent(type = "done", text = "An array: [[")).shownText())
    }

    @Test
    fun tellsReadingFromChanging() {
        fun done(tool: String) = mayChange(ApiChatEvent(type = "tool", tool = tool, state = "done"))
        assertTrue(listOf("tasks_create", "tasks_update", "do_action").all(::done))
        assertFalse(listOf("tasks_list", "tasks_read", "get_contact", "web_search", "find_action").any(::done))
        assertFalse(mayChange(ApiChatEvent(type = "tool", tool = "tasks_create", state = "failed")))
    }

    @Test
    fun saysWhatHermesIsDoing() {
        assertEquals("Thinking…", ChatStore.status(null))
        assertEquals("", ChatStore.status(answerOf(text("Hi"))))
        assertEquals("Looking at your tasks…", ChatStore.status(answerOf(ApiChatEvent(type = "tool", tool = "tasks_list", state = "started"))))
        assertEquals("Searching the web…", ChatStore.status(answerOf(ApiChatEvent(type = "tool", tool = "web_search", state = "started"))))
        assertEquals("Using session search…", ChatStore.status(answerOf(ApiChatEvent(type = "tool", tool = "session_search", state = "started"))))
    }

    private val milk = ReplyPart.Mention(1, "Buy milk")
    private val taxes = ReplyPart.Mention(2, "Taxes")
    private fun t(s: String) = ReplyPart.Text(s)
    private fun link(href: String, label: String = href) = ReplyPart.Link(href, label)

    @Test
    fun readsReplies() {
        assertEquals(listOf(ReplyBlock.Paragraph(listOf(t("Hello\n\nthere")))), readReply("Hello\n\nthere"))
        assertEquals(emptyList<ReplyBlock>(), readReply(""))
        assertEquals(listOf(ReplyBlock.Paragraph(listOf(t("Do "), milk, t(" before "), taxes, t(".")))), readReply("Do [[1|Buy milk]] before [[2|Taxes]]."))
        assertEquals(
            listOf(ReplyBlock.Paragraph(listOf(t("Today:"))), ReplyBlock.Tasks(listOf(milk, taxes)), ReplyBlock.Paragraph(listOf(t("Good luck")))),
            readReply("Today:\n- [[1|Buy milk]]\n\n2. [[2|Taxes]]\nGood luck"),
        )
        assertEquals(
            listOf(ReplyBlock.Paragraph(listOf(t("Overdue:"))), ReplyBlock.Tasks(listOf(milk, taxes))),
            readReply("Overdue:\n[[1|Buy milk]] (22 Dec)\n[[2|Taxes]] (6 Jan, 08:00)."),
        )
        assertEquals(listOf(ReplyBlock.Paragraph(listOf(milk, t(" "), taxes))), readReply("[[1|Buy milk]] [[2|Taxes]]"))
        assertEquals(listOf(ReplyBlock.Tasks(listOf(ReplyPart.Mention(1, "Fix [bug]")))), readReply("[[1|Fix [bug]]]"))
        assertEquals(listOf(ReplyBlock.Tasks(listOf(ReplyPart.Mention(2, "")))), readReply("[[2]]"))
        assertEquals(listOf(ReplyBlock.Paragraph(listOf(t("See [[notes]] and [1]")))), readReply("See [[notes]] and [1]"))
        assertEquals(
            listOf(ReplyBlock.Paragraph(listOf(t("Check "), ReplyPart.Mention(1, "Docs https://example.com"), t(" and "), link("https://portal.nousresearch.com/")))),
            readReply("Check [[1|Docs https://example.com]] and https://portal.nousresearch.com/"),
        )
    }

    @Test
    fun readsLinks() {
        assertEquals(
            listOf(t("Docs: "), link("https://hermes-agent.nousresearch.com/docs"), t("\nPortal: "), link("https://portal.nousresearch.com/")),
            readLinks("Docs: https://hermes-agent.nousresearch.com/docs\nPortal: https://portal.nousresearch.com/"),
        )
        assertEquals(
            listOf(t("See ("), link("https://en.wikipedia.org/wiki/Foo_(bar)"), t("). And "), link("https://example.com"), t(", ok?")),
            readLinks("See (https://en.wikipedia.org/wiki/Foo_(bar)). And https://example.com, ok?"),
        )
        assertEquals(
            listOf(t("Open "), link("https://portal.nousresearch.com/", "Nous Portal"), t(" or [bad](javascript:alert(1)).")),
            readLinks("Open [Nous Portal](https://portal.nousresearch.com/) or [bad](javascript:alert(1))."),
        )
        assertEquals(listOf(t("Use https:// or foohttps://example.com")), readLinks("Use https:// or foohttps://example.com"))
    }

    @Test
    fun readsServerSentEvents() {
        val json = Json { ignoreUnknownKeys = true }
        val lines = ArrayDeque(listOf(": open", "", "data: {\"type\":\"text\",\"text\":\"Hi\"}", "", ": ping", "data: {\"type\":\"done\",", "data: \"text\":\"Hi!\"}\r", "", "data: {\"type\":\"text\"}"))
        val stream = ChatEventStream({ lines.removeFirstOrNull() }, { json.decodeFromString(ApiChatEvent.serializer(), it) })
        assertEquals(ApiChatEvent(type = "text", text = "Hi"), stream.next())
        assertEquals(ApiChatEvent(type = "done", text = "Hi!"), stream.next())
        // Cut off before its empty line: dropped.
        assertNull(stream.next())
    }

    @Test
    fun describesApprovalArguments() {
        val data = Data(
            projects = listOf(ProjectEntity(id = 5, serverId = 50, title = "🏠 Home")),
            tasks = emptyList(),
        )
        val task = TaskEntity(id = 7, serverId = 70, title = "Buy milk", projectId = 5)
        val byServerId = mapOf(70L to task)
        assertEquals("Home", argument("tasks_create", "project_id", JsonPrimitive(50), byServerId, data))
        assertEquals("Buy milk", argument("tasks_update", "id", JsonPrimitive(70), byServerId, data))
        assertEquals("70", argument("tasks_create", "id", JsonPrimitive(70), byServerId, data))
        assertEquals("High", argument("tasks_update", "priority", JsonPrimitive(4), byServerId, data))
        assertEquals("Call mom", argument("tasks_create", "title", JsonPrimitive("Call mom"), byServerId, data))
        assertEquals("[1,2]", argument("tasks_create", "labels", kotlinx.serialization.json.JsonArray(listOf(JsonPrimitive(1), JsonPrimitive(2))), byServerId, data))
        assertTrue(argument("tasks_create", "due_date", JsonPrimitive("2030-01-02T09:30:00Z"), byServerId, data).isNotEmpty())
    }

    @Test
    fun notifiesEachUnreadMessageOnce() {
        val chats = listOf(
            ApiAgentChat(id = 1, main = true, unread = true, updated = "2026-12-31T10:00:00Z"),
            ApiAgentChat(id = 2, unread = false, updated = "2026-12-30T10:00:00Z"),
        )
        assertEquals(setOf("1@2026-12-31T10:00:00Z"), HermesNotifier.keys(chats).keys)
        // A new message in the same conversation is new again.
        assertEquals(setOf("1@2026-12-31T11:00:00Z"), HermesNotifier.keys(listOf(chats[0].copy(updated = "2026-12-31T11:00:00Z"))).keys)
    }
}
