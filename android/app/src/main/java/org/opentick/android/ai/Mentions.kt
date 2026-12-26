package org.opentick.android.ai


// Tasks in an answer, ported from web/src/lib/ai/mentions.ts.

/** A piece of a reply's text: words, or a task it refers to. */
sealed interface ReplyPart {
    data class Words(val text: String) : ReplyPart
    /** The [title] is the answer's own copy, shown when the task is gone. */
    data class Mention(val id: Long, val title: String) : ReplyPart
}

sealed interface ReplyBlock {
    data class Text(val parts: List<ReplyPart>) : ReplyBlock
    data class Tasks(val tasks: List<ReplyPart.Mention>) : ReplyBlock
}

// The title stays in the marker so that later turns still say which task was meant,
// even once it is completed and no longer among the open tasks sent along.
const val MENTION_RULE =
    "In the reply, always write a task as [[id|title]], with its id and exact title from openTasks, for example [[12|Buy milk]]. " +
        "The app turns this into a card the user can click, check off and edit. " +
        "When you list tasks, put each one alone on its own line, without a bullet, date, list or priority: the card shows those. " +
        "Never write [[...]] for events, new tasks or titles in changes."

// Android's regex engine needs the closing brackets escaped.
private const val MENTION = """\[\[(\d{1,18})(?:\|((?:(?!\[\[).)*?))?\]\](?!\])"""
private val INLINE = Regex(MENTION)
private val ALONE = Regex("""^\s*(?:[-*•]\s+|\d+[.)]\s+)?$MENTION\s*[.,;]?\s*$""")

private fun mention(m: MatchResult) = ReplyPart.Mention(m.groupValues[1].toLong(), m.groupValues[2].trim())

private fun inline(text: String): List<ReplyPart> = buildList {
    var from = 0
    for (m in INLINE.findAll(text)) {
        if (m.range.first > from) add(ReplyPart.Words(text.substring(from, m.range.first)))
        add(mention(m))
        from = m.range.last + 1
    }
    if (from < text.length) add(ReplyPart.Words(text.substring(from)))
}

/** Splits a reply into text with tasks in it, and runs of tasks alone on their lines. */
fun readReply(reply: String): List<ReplyBlock> {
    val blocks = mutableListOf<ReplyBlock>()
    val lines = mutableListOf<String>()

    fun endText() {
        val text = lines.joinToString("\n").trim()
        lines.clear()
        if (text.isNotEmpty()) blocks += ReplyBlock.Text(inline(text))
    }

    for (line in reply.split(Regex("""\r?\n"""))) {
        val m = ALONE.find(line)
        if (m == null) {
            lines += line
            continue
        }
        endText()
        val last = blocks.lastOrNull()
        if (last is ReplyBlock.Tasks) blocks[blocks.lastIndex] = ReplyBlock.Tasks(last.tasks + mention(m))
        else blocks += ReplyBlock.Tasks(listOf(mention(m)))
    }
    endText()
    return blocks
}
