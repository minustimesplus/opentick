package org.opentick.android.ui.chat

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import org.opentick.android.data.ApiChatEvent

// How an answer of Hermes is built from its events. Mirrors web/src/lib/ai/hermes.ts.

enum class ApprovalState { WAITING, APPROVED, DENIED, CLOSED }

/** A change Hermes asks to make. */
data class Approval(
    val id: String,
    val tool: String,
    /** What the tool would be called with; null when only [detail] is known. */
    val arguments: Map<String, JsonElement>?,
    /** The request in Hermes' words. */
    val detail: String,
    /** CLOSED means it was answered elsewhere or expired. */
    val state: ApprovalState = ApprovalState.WAITING,
)

enum class AnswerEnd { NONE, DONE, STOPPED, ERROR }

/** An answer as it comes in. */
data class Answer(
    val text: String = "",
    /** The tool running right now, or "". */
    val tool: String = "",
    val approvals: List<Approval> = emptyList(),
    /** How it ended, or NONE while it is being written. */
    val end: AnswerEnd = AnswerEnd.NONE,
) {
    /** The server repeats an answer from its start on every connection. What the user approved is kept. */
    fun restart() = copy(text = "", tool = "")

    fun apply(e: ApiChatEvent): Answer = when (e.type) {
        "text" -> copy(text = text + e.text.orEmpty(), tool = "")
        "tool" -> copy(tool = if (e.state == "started") e.tool.orEmpty() else "")
        "approval" -> if (approvals.any { it.id == e.id }) this else copy(
            approvals = approvals + Approval(e.id.orEmpty(), e.tool.orEmpty(), (e.arguments as? JsonObject)?.toMap(), e.detail.orEmpty()),
        )
        "approval_settled" -> copy(approvals = approvals.map { if (it.id == e.id && it.state == ApprovalState.WAITING) it.copy(state = ApprovalState.CLOSED) else it })
        // The whole answer, without what was said between the steps.
        "done" -> copy(text = e.text?.takeIf { it.isNotEmpty() } ?: text).finish(AnswerEnd.DONE)
        "stopped" -> finish(AnswerEnd.STOPPED)
        "error" -> finish(AnswerEnd.ERROR)
        else -> this
    }

    private fun finish(how: AnswerEnd) = copy(
        end = how,
        tool = "",
        approvals = approvals.map { if (it.state == ApprovalState.WAITING) it.copy(state = ApprovalState.CLOSED) else it },
    )

    fun withApproval(id: String, state: ApprovalState) = copy(approvals = approvals.map { if (it.id == id) it.copy(state = state) else it })

    /** The text so far, without a [[task]] whose end has not arrived yet. */
    fun shownText(): String {
        val t = text.trimStart()
        return if (end != AnswerEnd.NONE) t else t.replace(UNFINISHED_MENTION, "")
    }
}

private val UNFINISHED_MENTION = Regex("""\[(?:\[(?:(?!]]).)*)?$""")
private val READ_ONLY = Regex("""(^|_)(list|read|get|search|find|extract|view)(_|$)""")

/** Whether a finished step may have changed tasks. Unknown tools count, since looking again is harmless. */
fun mayChange(e: ApiChatEvent): Boolean = e.type == "tool" && e.state == "done" && !READ_ONLY.containsMatchIn(e.tool.orEmpty())
