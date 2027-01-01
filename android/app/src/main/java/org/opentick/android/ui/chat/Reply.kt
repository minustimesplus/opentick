package org.opentick.android.ui.chat

// Reads the tasks and links in a chat message. Mirrors web/src/lib/ai/mentions.ts.

sealed interface ReplyPart {
    data class Text(val text: String) : ReplyPart
    /** A task, by its id on the server. The title is Hermes' copy, shown when the task is gone. */
    data class Mention(val id: Long, val title: String) : ReplyPart
    data class Link(val href: String, val label: String) : ReplyPart
}

sealed interface ReplyBlock {
    data class Paragraph(val parts: List<ReplyPart>) : ReplyBlock
    /** Tasks alone on their lines, shown as task rows. */
    data class Tasks(val tasks: List<ReplyPart.Mention>) : ReplyBlock
}

private const val MENTION = """\[\[(\d+)(?:\|((?:(?!\[\[).)*?))?\]\](?!\])"""
private val MENTION_RE = Regex(MENTION)

// A task alone on its line may carry a note in brackets, like its date: Hermes adds one
// for messengers, which show no card. The row shows the date, so the note is dropped.
private val ALONE = Regex("""^\s*(?:[-*•]\s+|\d+[.)]\s+)?$MENTION\s*(?:\([^()\n]*\))?\s*[.,;]?\s*$""")
private val LINK = Regex(
    """\[([^\]]+)\]\(((?:https?://|mailto:)(?:[^\s()<>]+|\([^\s()<>]*\))+)\)|(https?://[^\s<>"'`]+)""",
    RegexOption.IGNORE_CASE,
)
private val BARE_SCHEME = Regex("""^https?://$""", RegexOption.IGNORE_CASE)

private fun mention(id: String, title: String?) = ReplyPart.Mention(id.toLongOrNull() ?: 0, title.orEmpty().trim())

/** Strips sentence punctuation and unmatched closing brackets from the end of a bare URL. */
internal fun trimUrl(raw: String): String {
    var url = raw
    while (url.isNotEmpty()) {
        val last = url.last()
        val unmatched = when (last) {
            ')' -> url.count { it == ')' } > url.count { it == '(' }
            ']' -> url.count { it == ']' } > url.count { it == '[' }
            '}' -> url.count { it == '}' } > url.count { it == '{' }
            else -> last in ".,;:!?'\"`>»"
        }
        if (!unmatched) break
        url = url.dropLast(1)
    }
    return url
}

/** Splits text into plain strings and links (markdown links and bare http(s) URLs). */
fun readLinks(text: String): List<ReplyPart> {
    if (text.isEmpty()) return emptyList()
    val parts = mutableListOf<ReplyPart>()
    var from = 0
    for (m in LINK.findAll(text)) {
        val label = m.groups[1]?.value
        val href = m.groups[2]?.value
        val start = m.range.first
        if (label != null && href != null) {
            if (start > from) parts += ReplyPart.Text(text.substring(from, start))
            parts += ReplyPart.Link(href, label)
            from = m.range.last + 1
            continue
        }
        if (start > 0 && text[start - 1].isAsciiLetterOrDigit()) continue
        val url = trimUrl(m.groups[3]!!.value)
        if (BARE_SCHEME.matches(url)) continue
        if (start > from) parts += ReplyPart.Text(text.substring(from, start))
        parts += ReplyPart.Link(url, url)
        from = start + url.length
    }
    if (from < text.length) parts += ReplyPart.Text(text.substring(from))
    return parts
}

private fun Char.isAsciiLetterOrDigit() = this in 'a'..'z' || this in 'A'..'Z' || this in '0'..'9'

private fun inline(text: String): List<ReplyPart> {
    val parts = mutableListOf<ReplyPart>()
    var from = 0
    for (m in MENTION_RE.findAll(text)) {
        if (m.range.first > from) parts += readLinks(text.substring(from, m.range.first))
        parts += mention(m.groupValues[1], m.groups[2]?.value)
        from = m.range.last + 1
    }
    if (from < text.length) parts += readLinks(text.substring(from))
    return parts
}

/** Splits a message into text with tasks in it, and runs of tasks alone on their lines. */
fun readReply(reply: String): List<ReplyBlock> {
    val blocks = mutableListOf<ReplyBlock>()
    val lines = mutableListOf<String>()

    fun endText() {
        val text = lines.joinToString("\n").trim()
        lines.clear()
        if (text.isNotEmpty()) blocks += ReplyBlock.Paragraph(inline(text))
    }

    for (line in reply.split(Regex("\r?\n"))) {
        val m = ALONE.find(line)
        if (m == null) {
            lines += line
            continue
        }
        endText()
        val task = mention(m.groupValues[1], m.groups[2]?.value)
        val last = blocks.lastOrNull()
        if (last is ReplyBlock.Tasks) blocks[blocks.lastIndex] = ReplyBlock.Tasks(last.tasks + task)
        else blocks += ReplyBlock.Tasks(listOf(task))
    }
    endText()
    return blocks
}
