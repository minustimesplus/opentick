package org.opentick.android.util

// A small Markdown reader for task descriptions and comments: the parts the
// web editor writes (MarkdownEditor.vue): headings, lists, checklists
// ("- [ ] item"), quotes, code blocks, and inline bold, italic, strike, code
// and links. Pure, so it is unit tested; ui/components/Markdown.kt draws it.

sealed interface MdBlock {
    data class Heading(val level: Int, val text: String) : MdBlock
    data class Paragraph(val text: String) : MdBlock
    /** [line] is the line in the source, for ticking the item off. */
    data class Check(val checked: Boolean, val text: String, val indent: Int, val line: Int) : MdBlock
    data class Bullet(val marker: String, val text: String, val indent: Int) : MdBlock
    data class Quote(val text: String) : MdBlock
    data class Code(val text: String) : MdBlock
    data object Blank : MdBlock
}

private val CHECK = Regex("^(\\s*)[-*+] \\[([ xX])] (.*)$")
private val BULLET = Regex("^(\\s*)([-*+]|\\d+[.)]) (.*)$")
private val HEADING = Regex("^(#{1,6}) +(.*)$")

fun parseMarkdown(src: String): List<MdBlock> {
    val out = ArrayList<MdBlock>()
    val lines = src.replace("\r\n", "\n").split('\n')
    var i = 0
    val para = StringBuilder()
    fun flush() {
        if (para.isNotEmpty()) out += MdBlock.Paragraph(para.toString())
        para.clear()
    }
    while (i < lines.size) {
        val line = lines[i]
        if (line.trimStart().startsWith("```")) {
            flush()
            val code = ArrayList<String>()
            i++
            while (i < lines.size && !lines[i].trimStart().startsWith("```")) code += lines[i++]
            out += MdBlock.Code(code.joinToString("\n"))
            i++
            continue
        }
        val check = CHECK.matchEntire(line)
        val bullet = BULLET.matchEntire(line)
        val heading = HEADING.matchEntire(line)
        when {
            line.isBlank() -> { flush(); if (out.lastOrNull() != MdBlock.Blank && out.isNotEmpty()) out += MdBlock.Blank }
            check != null -> { flush(); out += MdBlock.Check(check.groupValues[2] != " ", check.groupValues[3], check.groupValues[1].length / 2, i) }
            bullet != null -> { flush(); out += MdBlock.Bullet(bullet.groupValues[2], bullet.groupValues[3], bullet.groupValues[1].length / 2) }
            heading != null -> { flush(); out += MdBlock.Heading(heading.groupValues[1].length, heading.groupValues[2]) }
            line.startsWith(">") -> { flush(); out += MdBlock.Quote(line.removePrefix(">").trimStart()) }
            else -> { if (para.isNotEmpty()) para.append('\n'); para.append(line) }
        }
        i++
    }
    flush()
    if (out.lastOrNull() == MdBlock.Blank) out.removeAt(out.lastIndex)
    return out
}

/** Ticks or unticks the checklist item on [line] of [src]. */
fun toggleCheck(src: String, line: Int): String {
    val lines = src.replace("\r\n", "\n").split('\n').toMutableList()
    val m = CHECK.matchEntire(lines.getOrNull(line) ?: return src) ?: return src
    val box = if (m.groupValues[2] == " ") "[x]" else "[ ]"
    lines[line] = lines[line].replaceFirst(Regex("\\[[ xX]]"), box)
    return lines.joinToString("\n")
}

/** A styled run of inline text. */
data class MdSpan(
    val text: String,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val strike: Boolean = false,
    val code: Boolean = false,
    val url: String? = null,
)

private val INLINE = Regex("""\*\*(.+?)\*\*|__(.+?)__|~~(.+?)~~|`([^`]+)`|\[([^\]]+)]\(([^)\s]+)\)|(?<![\w*])\*(?!\s)(.+?)(?<!\s)\*(?!\w)|(?<![\w_])_(?!\s)(.+?)(?<!\s)_(?!\w)|(https?://[^\s)]+)""")

/** Splits a line into styled runs. Nesting is one level deep, which is what task notes use. */
fun parseInline(text: String, base: MdSpan = MdSpan("")): List<MdSpan> {
    val out = ArrayList<MdSpan>()
    var at = 0
    for (m in INLINE.findAll(text)) {
        if (m.range.first > at) out += base.copy(text = text.substring(at, m.range.first))
        val g = m.groupValues
        out += when {
            g[1].isNotEmpty() -> parseInline(g[1], base.copy(bold = true))
            g[2].isNotEmpty() -> parseInline(g[2], base.copy(bold = true))
            g[3].isNotEmpty() -> parseInline(g[3], base.copy(strike = true))
            g[4].isNotEmpty() -> listOf(base.copy(text = g[4], code = true))
            g[5].isNotEmpty() -> listOf(base.copy(text = g[5], url = g[6]))
            g[7].isNotEmpty() -> parseInline(g[7], base.copy(italic = true))
            g[8].isNotEmpty() -> parseInline(g[8], base.copy(italic = true))
            else -> listOf(base.copy(text = g[9], url = g[9]))
        }
        at = m.range.last + 1
    }
    if (at < text.length) out += base.copy(text = text.substring(at))
    return out
}
