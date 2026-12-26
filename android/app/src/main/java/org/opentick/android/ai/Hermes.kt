package org.opentick.android.ai

import kotlinx.serialization.json.JsonObject
import org.opentick.android.data.ChatEvent

// An answer from Hermes as it comes in, ported from web/src/lib/ai/hermes.ts.

/** [CLOSED] means it was answered elsewhere or expired. */
enum class ApprovalState { WAITING, APPROVED, DENIED, CLOSED }

/** A change Hermes asks for. [arguments] are missing when only [detail], the request in Hermes' words, is known. */
data class Approval(
    val id: String,
    val tool: String,
    val arguments: JsonObject?,
    val detail: String,
    val state: ApprovalState = ApprovalState.WAITING,
)

enum class AnswerEnd { DONE, STOPPED, ERROR }

/** [tool] is the one running right now, or "". [end] is null while the answer is being written. */
data class Answer(
    val text: String = "",
    val tool: String = "",
    val approvals: List<Approval> = emptyList(),
    val end: AnswerEnd? = null,
) {
    /** The server repeats an answer from its start on every connection. What the user approved is kept. */
    fun restart() = copy(text = "", tool = "")

    fun apply(e: ChatEvent): Answer = when (e.type) {
        "text" -> copy(text = text + e.text, tool = "")
        "tool" -> copy(tool = if (e.state == "started") e.tool else "")
        "approval" -> if (approvals.any { it.id == e.id }) this else copy(approvals = approvals + Approval(e.id, e.tool, e.arguments as? JsonObject, e.detail.ifEmpty { e.arguments?.takeIf { it !is JsonObject }?.toString().orEmpty() }))
        "approval_settled" -> withApproval(e.id) { if (it.state == ApprovalState.WAITING) it.copy(state = ApprovalState.CLOSED) else it }
        // The whole answer, without what was said between the steps.
        "done" -> copy(text = e.text.ifEmpty { text }).finish(AnswerEnd.DONE)
        "stopped" -> finish(AnswerEnd.STOPPED)
        "error" -> finish(AnswerEnd.ERROR)
        else -> this
    }

    fun withApproval(id: String, edit: (Approval) -> Approval) = copy(approvals = approvals.map { if (it.id == id) edit(it) else it })

    private fun finish(how: AnswerEnd) = copy(
        end = how,
        tool = "",
        approvals = approvals.map { if (it.state == ApprovalState.WAITING) it.copy(state = ApprovalState.CLOSED) else it },
    )

    /** The text so far, without a [[task]] whose end has not arrived yet. */
    val shownText: String
        get() = text.trimStart().let { if (end != null) it else it.replace(UNFINISHED, "") }
}

private val UNFINISHED = Regex("""\[(?:\[(?:(?!\]\]).)*)?\z""")
private val READS = Regex("""(^|_)(list|read|get|search|find|extract|view)(_|$)""")

/** Whether a finished step may have changed tasks. Unknown tools count, since looking again is harmless. */
fun mayChange(e: ChatEvent): Boolean = e.type == "tool" && e.state == "done" && !READS.containsMatchIn(e.tool)
